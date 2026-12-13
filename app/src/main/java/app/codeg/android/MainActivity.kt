package app.codeg.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import app.codeg.android.app.CodegApp
import app.codeg.android.core.common.DeepLinkBus
import app.codeg.android.core.common.LocaleManager
import app.codeg.android.core.ota.OtaNotifier
import app.codeg.android.core.ota.OtaPromptController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Single-activity host. The whole UI is Compose; this activity enables
 * edge-to-edge and hosts the [CodegApp] root. [attachBaseContext] applies the
 * user-chosen app language (see [LocaleManager]); changing it calls `recreate()`.
 * Incoming `codeg://` deep links are dispatched to [DeepLinkBus].
 *
 * 系统级通知体系: cold start asks for POST_NOTIFICATIONS once (33+). The ask is
 * unconditional on the settings toggles — reading DataStore on the main thread
 * is not an option and the default is ON anyway; a user who turned notifications
 * off re-grants (harmlessly) through the Settings page's own request flow.
 * A denial does nothing here — the Settings toggle stays the retry entry point.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var otaPromptController: OtaPromptController

    /** Registered as a field (must happen before RESUMED); the callback is
     *  deliberately empty — grant/deny changes nothing in this activity. */
    private val requestNotificationsPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleManager.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { CodegApp() }
        // 批v200 (R6 🟠1): dispatch only on a genuinely fresh start. A recreation
        // (rotation, locale change → LocaleManager recreate()) carries the ORIGINAL
        // launch intent — re-dispatching it yanked the user out of whatever screen
        // they were on and back to the deep-linked session. onNewIntent covers
        // real new links.
        if (savedInstanceState == null) {
            DeepLinkBus.dispatch(intent?.data)
            // 批v209: update notification tap → app opens with the update dialog
            // already up (extra consumed once; recreation re-dispatch suppressed
            // by the savedInstanceState guard, same as deep links).
            if (intent?.getBooleanExtra(OtaNotifier.EXTRA_OPEN_OTA, false) == true) {
                otaPromptController.showForLatest()
            }
        }
        maybeRequestNotificationPermission()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DeepLinkBus.dispatch(intent.data)
        if (intent.getBooleanExtra(OtaNotifier.EXTRA_OPEN_OTA, false) == true) {
            otaPromptController.showForLatest()
        }
    }

    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) return
        runCatching { requestNotificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }
}
