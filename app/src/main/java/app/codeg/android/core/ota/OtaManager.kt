package app.codeg.android.core.ota

import android.content.Context
import android.content.Intent
import app.codeg.android.BuildConfig
import app.codeg.android.core.datastore.AppSettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 批v208 OTA orchestrator (方案 A). Everything except the single system
 * confirm-tap is automated:
 *
 * 1. [checkForUpdate] — GitHub `releases/latest`, serial comparison.
 * 2. [downloadUpdate] — stream the flavor-matched APK into `cacheDir/ota/`,
 *    verify the release's `.sha256` asset before the file counts as real.
 * 3. [install] — PackageInstaller session (fallback: system installer intent).
 * 4. [notifyOnce] — announce a new release tag once (device-local memory);
 *    when to CHECK is [OtaAutoChecker]'s job (foreground edge + 6h cadence,
 *    批v209 — cold-start-only checks miss keep-alive processes entirely).
 *
 * Zero server involvement: the existing `check_app_update` RPC reports the
 * FORK SERVER's version, not the APK's — that path stays untouched.
 */
@Singleton
class OtaManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: OtaClient,
    private val notifier: OtaNotifier,
    private val appSettingsStore: AppSettingsStore,
) {

    /** Result of one explicit check (System screen). */
    data class OtaCheckResult(
        val currentVersion: String,
        val currentVersionCode: Long,
        val available: OtaRelease? = null,
    )

    val canInstall: Boolean get() = OtaInstaller.canRequestInstall(context)

    val unknownSourceIntent: Intent get() = OtaInstaller.unknownSourceSettingsIntent(context)

    /** Jump to「允许来自此来源的应用」; caller shows its own error if dead. */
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

    /** 批v208 审查 R2-P2: BuildConfig.FLAVOR instead of packageName sniffing —
     *  a debug build of the legacy flavor would otherwise pick modern assets. */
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

    /**
     * 批v209: notify about [release] once per tag (device-local memory). The
     * announcement decision moved to [OtaAutoChecker]; this is just the
     * bookkeeping so background checks stay "remind once, not nag".
     */
    suspend fun notifyOnce(release: OtaRelease) {
        if (appSettingsStore.settings.first().otaLastNotifiedTag == release.tag) return
        notifier.postUpdateAvailable(release.tag.removePrefix("v"), release.notes)
        appSettingsStore.setOtaLastNotifiedTag(release.tag)
    }

    /**
     * Download + verify the APK for [release] into `cacheDir/ota/`. Returns
     * the verified file; progress rides [onProgress] (also posted as a
     * notification so a backgrounded download stays visible).
     */
    suspend fun downloadUpdate(
        release: OtaRelease,
        onProgress: (written: Long, total: Long?) -> Unit = { _, _ -> },
    ): File = withContext(Dispatchers.IO) {
        // 批v209: the System screen and the in-app dialog share this pipeline —
        // a double-click must not interleave two writers on the same target file.
        downloadMutex.withLock {
        val dir = File(context.cacheDir, "ota").apply { mkdirs() }
        // One target name per release tag: a re-download overwrites cleanly,
        // and older tags get swept on every download (60s grace like 批v178).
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
            // 批v208 审查 R1-P1: fail-closed. A release without a .sha256 asset is
            // not verifiable, and "probably fine" bytes must never reach the
            // installer (GitHub edge caches have served stale assets before).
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

    /** Commit the install session for a verified [apk]. Session writes are
     *  blocking I/O (tens of MB) — kept off the main dispatcher (审查 R1-P1). */
    suspend fun install(apk: File) = withContext(Dispatchers.IO) {
        OtaInstaller.installApk(context, apk)
    }

    /** MIUI fallback: hand the APK to the ROM's own installer. */
    fun installViaSystem(apk: File) {
        runCatching { OtaInstaller.installViaSystemIntent(context, apk) }
    }
}
