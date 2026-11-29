package app.codeg.android.core.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.codeg.android.core.datastore.AppSettingsStore
import app.codeg.android.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 批v199: a reboot wipes every foreground service, and START_STICKY only
 * restarts a service whose process still exists — a freshly booted device has
 * no process at all until the user happens to open the app. This receiver
 * restores the keep-alive service (「后台保持监听」) after boot so the
 * notification pipeline survives a phone restart without manual intervention.
 *
 * System delivery quirk: ACTION_BOOT_COMPLETED is a protected broadcast (only
 * the system can send it, even explicitly), so the receiver stays exportable
 * yet unspoofable. [goAsync] hands the DataStore read ~10 s of broadcast
 * lifetime; the FGS start itself is legal here — the platform whitelists
 * foreground-service starts out of BOOT_COMPLETED.
 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {

    @Inject
    lateinit var appSettingsStore: AppSettingsStore

    @Inject
    @ApplicationScope
    lateinit var appScope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        appScope.launch {
            try {
                if (appSettingsStore.settings.first().keepAliveEnabled) {
                    KeepAliveService.start(context)
                }
            } catch (_: Exception) {
                // A ROM refusing the boot-time FGS start (or a DataStore hiccup)
                // falls back to the existing contract: the next app open re-syncs
                // via CodegApplication's keepAliveEnabled collector.
            } finally {
                pending.finish()
            }
        }
    }
}
