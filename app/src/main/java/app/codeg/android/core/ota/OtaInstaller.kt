package app.codeg.android.core.ota

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

/**
 * 批v214 OTA 安装层。三层降级（路由见 [OtaInstallPolicy]）：
 *  1. SILENT_THIRD_PARTY — 安装狮 Shizuku 零点击（needconfirm=false，无回调）。
 *  2. SESSION           — PackageInstaller session，有状态回调，确认走通知。
 *  3. SYSTEM            — 系统安装器 intent，系统自己弹 UI，无回调。
 *
 * Android 硬限制：普通应用无法静默安装；本方案用 Shizuku（已授权 ADB/shell）
 * 绕开，用户已就绪。SESSION 路径的确认弹窗不能再从后台 receiver 直接
 * startActivity（Android 12+ 拦截 → INSTALL_FAILED_ABORTED），改为高优先级通知。
 */
object OtaInstaller {

    const val ACTION_INSTALL_STATUS = "app.codeg.android.ota.INSTALL_STATUS"

    /** 把 coordinator 的 installId 随 callback 传回 receiver（base intent extra 会保留）。 */
    const val EXTRA_INSTALL_ID = "app.codeg.android.ota.EXTRA_INSTALL_ID"

    private const val INSTALL_LION_PACKAGE = "com.modosa.apkinstaller"
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val APK_MIME = "application/vnd.android.package-archive"

    fun canRequestInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** 安装狮是否安装（targetSdk 36 需要 manifest <queries> 才可见）。 */
    fun isInstallLionInstalled(context: Context): Boolean = packagePresent(context, INSTALL_LION_PACKAGE)

    /** Shizuku 本体是否安装——SILENT 路由的可用性门槛，避免静默失败不可见。 */
    fun isShizukuInstalled(context: Context): Boolean = packagePresent(context, SHIZUKU_PACKAGE)

    private fun packagePresent(context: Context, pkg: String): Boolean = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: Exception) {
        false
    }

    /** Deep link to「允许来自此来源的应用」for this app (API 26+; minSdk 31). */
    fun unknownSourceSettingsIntent(context: Context): Intent =
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * 提交 session 安装。platform  upfront 拒绝时抛 [OtaException]；异步结果经
     * [OtaInstallBus] 回传。[installId] 用于把结果对应到发起方。
     */
    fun installApk(context: Context, apk: File, installId: Long) {
        val packageInstaller = context.packageManager.packageInstaller
        val sessionParams = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL,
        )
        val sessionId = try {
            packageInstaller.createSession(sessionParams)
        } catch (e: SecurityException) {
            throw OtaException(OtaErrorKind.GRANT, "install grant missing")
        } catch (e: Exception) {
            throw OtaException(OtaErrorKind.INSTALL, "session create failed: ${e.message}")
        }
        try {
            packageInstaller.openSession(sessionId).use { session ->
                session.openWrite("codeg-ota.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { input -> input.copyTo(out) }
                    out.flush()
                }
                val statusIntent = Intent(ACTION_INSTALL_STATUS)
                    .setClass(context, OtaInstallReceiver::class.java)
                    .putExtra(EXTRA_INSTALL_ID, installId)
                val pi = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    statusIntent,
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                session.commit(pi.intentSender)
            }
        } catch (e: SecurityException) {
            runCatching { packageInstaller.abandonSession(sessionId) }
            // 授权检查也可能落在 openSession/commit 而非 createSession——必须保留
            // GRANT 类型，否则 UI 的「去授权安装」按钮消失（对抗审查发现）。
            throw OtaException(OtaErrorKind.GRANT, "install grant missing")
        } catch (e: Exception) {
            runCatching { packageInstaller.abandonSession(sessionId) }
            throw OtaException("install failed: ${e.message}")
        }
    }

    /**
     * 交给安装狮的 Shizuku 安装器（Install3Activity）零点击安装。
     * 显式组件优先，失败退回 setPackage 的 ACTION_VIEW；任何异常都吞掉并
     * 返回 false，让调用方降级到 SESSION/SYSTEM。返回 true 仅代表 Activity
     * 拉起成功，不代表安装成功——收口靠 MY_PACKAGE_REPLACED / 超时。
     */
    fun installViaInstallLion(context: Context, apk: File): Boolean {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        runCatching {
            context.grantUriPermission(
                INSTALL_LION_PACKAGE,
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        val explicit = Intent(Intent.ACTION_VIEW)
            .setClassName(INSTALL_LION_PACKAGE, "$INSTALL_LION_PACKAGE.activity.Install3Activity")
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(explicit) }.isSuccess) return true

        val generic = Intent(Intent.ACTION_VIEW)
            .setPackage(INSTALL_LION_PACKAGE)
            .setDataAndType(uri, APK_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(generic) }.isSuccess
    }

    /** 兜底：把 APK 交给 ROM 自带安装器。错误在系统 UI 显现，不在此处。 */
    fun installViaSystemIntent(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK,
            )
        context.startActivity(intent)
    }
}

/** 一次安装会话的结果。 */
sealed interface OtaInstallOutcome {
    /** 系统确认弹窗已起——等待用户。 */
    data object PendingUserAction : OtaInstallOutcome

    /** 磁盘上版本上涨（本进程通常已被替换）。 */
    data object Success : OtaInstallOutcome

    data class Failure(val message: String?) : OtaInstallOutcome
}

/**
 * receiver → coordinator 的静态桥。coordinator 在 @Singleton init 里注册；
 * Application.onCreate 早于任何 receiver.onReceive，进程被杀重建后桥也非空。
 * 保留 events 流以兼容任何遗留消费者（现仅 coordinator 用回调）。
 */
object OtaInstallBus {

    @Volatile
    var onOutcome: ((OtaInstallOutcome, Long) -> Unit)? = null

    @Volatile
    var onPackageReplaced: (() -> Unit)? = null

    private val _events = MutableSharedFlow<OtaInstallOutcome>(
        replay = 0,
        extraBufferCapacity = 8,
    )
    val events: SharedFlow<OtaInstallOutcome> = _events.asSharedFlow()

    fun post(outcome: OtaInstallOutcome, installId: Long = -1) {
        onOutcome?.invoke(outcome, installId)
        _events.tryEmit(outcome)
    }

    fun postPackageReplaced() {
        onPackageReplaced?.invoke()
    }
}

/** PackageInstaller session 状态回调。 */
class OtaInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != OtaInstaller.ACTION_INSTALL_STATUS) return
        val installId = intent.getLongExtra(OtaInstaller.EXTRA_INSTALL_ID, -1L)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? =
                    if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    }
                OtaInstallBus.post(OtaInstallOutcome.PendingUserAction, installId)
                // 后台 receiver 禁止直接 startActivity（Android 12+）→ 高优先级
                // 通知，用户点击时才拉起系统确认页。confirm 为 null 时给失败通知。
                OtaNotifier.postInstallConfirmation(context, confirm)
            }

            PackageInstaller.STATUS_SUCCESS -> {
                // 成功通知交给新进程的 OtaReplaceReceiver，避免重复。
                OtaInstallBus.post(OtaInstallOutcome.Success, installId)
            }

            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                OtaInstallBus.post(OtaInstallOutcome.Failure(message), installId)
                OtaNotifier.postInstallResultDirect(context, false, message)
            }
        }
    }
}

/** 本应用被替换（安装成功）——新进程里唯一可靠的成功信号。 */
class OtaReplaceReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        OtaNotifier.postInstalledDirect(context)
        OtaInstallBus.postPackageReplaced()
    }
}
