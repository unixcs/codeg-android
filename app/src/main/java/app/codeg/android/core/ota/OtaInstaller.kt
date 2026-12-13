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
 * 批v208 install layer. Android hard-limit: a non-privileged app can never
 * install silently — even a perfect self-update ends in one system
 * confirmation tap. The goal is everything-before-that-tap being automatic.
 *
 * Primary path is a [PackageInstaller] session (clean, callbackable, API 31+
 * = minSdk, no version branching). Fallback for vendor ROMs that block
 * sessions (MIUI 纯净模式 etc.): open the downloaded APK through the system
 * installer intent, exactly the manual route minus GitHub/file-manager.
 */
object OtaInstaller {

    const val ACTION_INSTALL_STATUS = "app.codeg.android.ota.INSTALL_STATUS"

    fun canRequestInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** Deep link to「允许来自此来源的应用」for this app (API 26+; minSdk 31). */
    fun unknownSourceSettingsIntent(context: Context): Intent =
        Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Commit a session install of [apk]. Throws [OtaException] when the
     * platform refuses up front (missing install grant). The user-facing
     * outcome arrives asynchronously via [OtaInstallBus].
     */
    fun installApk(context: Context, apk: File) {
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
                // 批v208 CI: OutputStream has no fsync() and Session.fsync takes a
                // FileDescriptor — the AOSP sample skips fsync entirely; flush is
                // the durability boundary we keep.
                session.openWrite("codeg-ota.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { input -> input.copyTo(out) }
                    out.flush()
                }
                val statusIntent = Intent(ACTION_INSTALL_STATUS)
                    // 批v208 审查 R1-P0: the manifest receiver has no intent-filter
                    // (closed component), so an action+package implicit intent would
                    // never resolve — PackageInstaller's callback would be silently
                    // dropped and the confirm dialog would never appear. Explicit
                    // component only.
                    .setClass(context, OtaInstallReceiver::class.java)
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
            throw OtaException("install grant missing")
        } catch (e: Exception) {
            runCatching { packageInstaller.abandonSession(sessionId) }
            throw OtaException("install failed: ${e.message}")
        }
    }

    /**
     * Fallback: hand the APK to whatever the ROM calls its installer, via
     * FileProvider (`ota/` cache path, declared alongside the other cache dirs
     * since batch v123). Errors surface through the system UI, not here.
     */
    fun installViaSystemIntent(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK,
            )
        context.startActivity(intent)
    }
}

/** One install-session outcome, posted by [OtaInstallReceiver]. */
sealed interface OtaInstallOutcome {
    /** The system confirmation dialog is up (or about to be) — waiting on the user. */
    data object PendingUserAction : OtaInstallOutcome

    /** VersionCode went up on disk; the process will be replaced. */
    data object Success : OtaInstallOutcome

    data class Failure(val message: String?) : OtaInstallOutcome
}

/**
 * Receiver side of the install session. Broadcast receivers can't take Hilt
 * constructor injection cleanly here (a plain manifest receiver for the
 * PendingIntent), so outcomes ride a process-wide [SharedFlow] bus that
 * [OtaManager]/the System screen observe instead.
 */
class OtaInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != OtaInstaller.ACTION_INSTALL_STATUS) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm: Intent? =
                    // EXTRA_INTENT lives on Intent, not PackageInstaller (批v208 CI).
                    if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(
                            Intent.EXTRA_INTENT,
                            Intent::class.java,
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    }
                OtaInstallBus.post(OtaInstallOutcome.PendingUserAction)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    confirm?.let { context.startActivity(it) }
                } catch (_: Exception) {
                    // A dead confirm intent leaves the user on the update UI;
                    // the session times out on its own and reports failure.
                }
            }

            PackageInstaller.STATUS_SUCCESS -> OtaInstallBus.post(OtaInstallOutcome.Success)

            else -> OtaInstallBus.post(
                OtaInstallOutcome.Failure(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)),
            )
        }
    }
}

/** Process-wide install-outcome bus (see [OtaInstallReceiver]). */
object OtaInstallBus {

    /**
     * 批v208 审查 R1-P1: replay-0 SharedFlow, not StateFlow — a sticky value
     * would replay last install's Failure/submitted into the NEXT visit of the
     * System screen (phantom errors). The two consumers (Application notifier
     * + System screen VM) are both subscribed for the whole relevant window:
     * the Application collector from process start, the VM one for the screen's
     * lifetime, and install can only be triggered from that screen.
     */
    private val _events = MutableSharedFlow<OtaInstallOutcome>(
        replay = 0,
        extraBufferCapacity = 8,
    )
    val events: SharedFlow<OtaInstallOutcome> = _events.asSharedFlow()

    fun post(outcome: OtaInstallOutcome) {
        _events.tryEmit(outcome)
    }
}
