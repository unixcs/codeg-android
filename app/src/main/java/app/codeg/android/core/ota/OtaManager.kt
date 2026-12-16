package app.codeg.android.core.ota

import android.content.Context
import android.content.Intent
import app.codeg.android.BuildConfig
import app.codeg.android.core.datastore.AppSettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 批v214 OTA 编排器。除「系统确认那一下」外全自动：
 *  1. [checkForUpdate] — GitHub releases/latest 序列比较。
 *  2. [downloadUpdate] — 按 flavor 下载 APK 并校验 SHA-256。
 *  3. [installRelease] — 唯一安装入口：选路 → 静默/会话/系统安装 → 监控收口。
 *  4. [notifyOnce] — 每个 tag 提醒一次。
 *
 * 过程无服务端参与（check_app_update RPC 报的是 fork server 版本，保持不动）。
 */
@Singleton
class OtaManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: OtaClient,
    private val notifier: OtaNotifier,
    private val appSettingsStore: AppSettingsStore,
    @app.codeg.android.di.ApplicationScope private val appScope: CoroutineScope,
) {

    data class OtaCheckResult(
        val currentVersion: String,
        val currentVersionCode: Long,
        val available: OtaRelease? = null,
    )

    /** 一次安装的共享状态——两个入口（设置页 / App 内弹窗）都渲染它。 */
    data class OtaInstallRouteState(
        val installId: Long = -1L,
        val route: OtaInstallRoute? = null,
        val phase: OtaInstallPhase = OtaInstallPhase.Idle,
        val baselineVersionCode: Long = 0L,
        val message: String? = null,
        /** 已校验的 APK——系统安装器兜底按钮的输入。 */
        val apk: File? = null,
    )

    private val _routeState = MutableStateFlow(OtaInstallRouteState())
    val routeState: StateFlow<OtaInstallRouteState> = _routeState.asStateFlow()

    private val installIdSeq = AtomicLong(System.currentTimeMillis())
    private val pendingOutcomes = ConcurrentHashMap<Long, CompletableDeferred<OtaInstallOutcome>>()

    init {
        // receiver 无法注入 Hilt，用静态桥把结果送回单例；Application.onCreate
        // 早于任何 receiver，进程重建后桥也已注册。
        OtaInstallBus.onOutcome = { outcome, id -> onOutcome(outcome, id) }
        OtaInstallBus.onPackageReplaced = { onPackageReplaced() }
    }

    val canInstall: Boolean get() = OtaInstaller.canRequestInstall(context)

    val unknownSourceIntent: Intent get() = OtaInstaller.unknownSourceSettingsIntent(context)

    fun openUnknownSourceSettings() {
        runCatching { context.startActivity(unknownSourceIntent) }
    }

    fun currentVersionName(): String {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return info.versionName ?: ""
    }

    fun currentVersionCode(): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }

    private val isLegacyFlavor: Boolean
        get() = BuildConfig.FLAVOR == "legacy"

    private val downloadMutex = Mutex()

    suspend fun checkForUpdate(): OtaCheckResult {
        val release = client.fetchLatestRelease()
        val current = currentVersionName()
        val available = if (OtaModels.isNewer(current, release.tagName)) {
            OtaModels.selectRelease(release, legacy = isLegacyFlavor)
                ?: throw OtaException(OtaErrorKind.PARSE, "release has no APK asset for this flavor")
        } else {
            null
        }
        return OtaCheckResult(
            currentVersion = current,
            currentVersionCode = currentVersionCode(),
            available = available,
        )
    }

    suspend fun notifyOnce(release: OtaRelease) {
        if (appSettingsStore.settings.first().otaLastNotifiedTag == release.tag) return
        notifier.postUpdateAvailable(release.tag.removePrefix("v"), release.notes)
        appSettingsStore.setOtaLastNotifiedTag(release.tag)
    }

    suspend fun downloadUpdate(
        release: OtaRelease,
        onProgress: (written: Long, total: Long?) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
        val dir = File(context.cacheDir, "ota").apply { mkdirs() }
        val apk = File(dir, release.apkName)
        val cutoff = System.currentTimeMillis() - 60_000
        dir.listFiles()?.forEach {
            if (it != apk && it.lastModified() < cutoff) it.deleteRecursively()
        }
        try {
            client.download(release.apkUrl, apk) { written, total ->
                onProgress(written, total)
                notifier.postProgress(release.tag.removePrefix("v"), written, total)
            }
            val expected = release.sha256Url?.let { client.fetchSha256(it) }
            if (expected == null) throw OtaException(OtaErrorKind.NO_SHA, "no sha256 asset for release")
            client.verifySha256(apk, expected)
            notifier.clearProgress()
            apk
        } catch (e: CancellationException) {
            apk.delete()
            notifier.clearProgress()
            throw e
        } catch (e: Exception) {
            apk.delete()
            notifier.clearProgress()
            throw e
        }
        }
    }

    /**
     * 唯一安装入口：下载 → 校验 → 选路 → 安装 → 启动监控。两个 UI 入口都调它，
     * 重复的分发/状态/通知逻辑全部收口在这里。返回实际采用的路由。
     */
    suspend fun installRelease(
        release: OtaRelease,
        onProgress: (written: Long, total: Long?) -> Unit = { _, _ -> },
    ): OtaInstallRoute = withContext(Dispatchers.IO) {
        val installId = installIdSeq.incrementAndGet()
        val baseline = currentVersionCode()
        _routeState.value = OtaInstallRouteState(
            installId = installId,
            phase = OtaInstallPhase.Submitting,
            baselineVersionCode = baseline,
        )

        val apk = downloadUpdate(release, onProgress)
        _routeState.value = _routeState.value.copy(apk = apk)
        val notificationsEnabled = androidx.core.app.NotificationManagerCompat.from(context)
            .areNotificationsEnabled()
        var route = OtaInstallPolicy.select(
            installLionPresent = OtaInstaller.isInstallLionInstalled(context),
            shizukuPresent = OtaInstaller.isShizukuInstalled(context),
            notificationsEnabled = notificationsEnabled,
        )
        _routeState.value = _routeState.value.copy(route = route)

        when (route) {
            OtaInstallRoute.SILENT_THIRD_PARTY -> {
                // 拉起安装狮 Shizuku 零点击；任何失败都降级，绝不静默卡死。
                if (!OtaInstaller.installViaInstallLion(context, apk)) {
                    route = if (notificationsEnabled) OtaInstallRoute.SESSION else OtaInstallRoute.SYSTEM
                    _routeState.value = _routeState.value.copy(route = route)
                    dispatch(apk, route, installId)
                }
            }
            OtaInstallRoute.SESSION, OtaInstallRoute.SYSTEM -> dispatch(apk, route, installId)
        }
        monitorInstall(installId, baseline)
        route
    }

    /** 手动兜底：系统安装器安装已校验的 APK（保留原逃生门）。 */
    fun installViaSystem(apk: File) {
        val installId = installIdSeq.incrementAndGet()
        val baseline = currentVersionCode()
        _routeState.value = OtaInstallRouteState(
            installId = installId,
            route = OtaInstallRoute.SYSTEM,
            phase = OtaInstallPhase.Submitting,
            baselineVersionCode = baseline,
        )
        runCatching { OtaInstaller.installViaSystemIntent(context, apk) }
        monitorInstall(installId, baseline)
    }

    private fun dispatch(apk: File, route: OtaInstallRoute, installId: Long) {
        when (route) {
            OtaInstallRoute.SESSION -> OtaInstaller.installApk(context, apk, installId)
            OtaInstallRoute.SYSTEM -> OtaInstaller.installViaSystemIntent(context, apk)
            OtaInstallRoute.SILENT_THIRD_PARTY -> Unit // 由 installRelease 直接处理
        }
    }

    /** receiver 回传（经静态桥）。installId 不符的迟到事件丢弃，避免串台。 */
    private fun onOutcome(outcome: OtaInstallOutcome, installId: Long) {
        if (installId != _routeState.value.installId) return
        when (outcome) {
            OtaInstallOutcome.PendingUserAction -> {
                _routeState.value = _routeState.value.copy(phase = OtaInstallPhase.AwaitingConfirm)
                // 用户正在弹窗前犹豫是正常流程，不能在 90s 后误报「安装失败」。
                // 先结束首轮监控，再给一段更长的确认等待窗口。
                pendingOutcomes[installId]?.complete(OtaInstallOutcome.PendingUserAction)
                monitorInstall(installId, _routeState.value.baselineVersionCode, 300_000)
            }
            OtaInstallOutcome.Success -> {
                _routeState.value = _routeState.value.copy(phase = OtaInstallPhase.Installed)
                pendingOutcomes[installId]?.complete(outcome)
            }
            is OtaInstallOutcome.Failure -> {
                _routeState.value = _routeState.value.copy(
                    phase = OtaInstallPhase.Failed,
                    message = outcome.message,
                )
                pendingOutcomes[installId]?.complete(outcome)
            }
        }
    }

    /** 新进程收到 MY_PACKAGE_REPLACED：把当前进行中的安装标记为完成。 */
    private fun onPackageReplaced() {
        val id = _routeState.value.installId
        if (id >= 0) {
            _routeState.value = _routeState.value.copy(phase = OtaInstallPhase.Installed)
            pendingOutcomes[id]?.complete(OtaInstallOutcome.Success)
        }
    }

    /**
     * 无回调路由（静默/系统）与 session 丢失回调的兜底：90s 内无终态则收口。
     * 超时若版本确实涨了（同进程场景）按成功处理；否则发一条可见的失败通知，
     * 让静默失败绝不可见——UI 的 Unknown 状态提供重试入口。
     */
    private fun monitorInstall(installId: Long, baseline: Long, timeoutMs: Long = 90_000) {
        // 同步装填，保证紧随其后的终态能完成到当前 deferred（无竞态空窗）。
        val deferred = CompletableDeferred<OtaInstallOutcome>()
        pendingOutcomes[installId] = deferred
        appScope.launch {
            val outcome = withTimeoutOrNull(timeoutMs) { deferred.await() }
            if (outcome == null && installId == _routeState.value.installId) {
                if (OtaInstallPolicy.shouldNotify(baseline, currentVersionCode())) {
                    _routeState.value = _routeState.value.copy(phase = OtaInstallPhase.Installed)
                } else {
                    _routeState.value = _routeState.value.copy(phase = OtaInstallPhase.Unknown)
                    OtaNotifier.postInstallIncomplete(context)
                }
            }
            pendingOutcomes.remove(installId)
        }
    }
}

/** 安装阶段。Idle/Submitting/AwaitingConfirm 非终态；其余终态。 */
enum class OtaInstallPhase {
    Idle, Submitting, AwaitingConfirm, Installed, Failed, Unknown,
}
