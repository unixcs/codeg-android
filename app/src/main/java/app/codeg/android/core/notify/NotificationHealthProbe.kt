package app.codeg.android.core.notify

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * 批v200 (R8 🟠2): shared per-process notification health probe, extracted from
 * TaskResultNotifier so the P0 approval channel is covered too. A revoked
 * POST_NOTIFICATIONS grant or a user-deleted/demoted channel turns notify()
 * into a silent no-op on some ROMs — the runCatching posts around it never see
 * a failure and a 「收不到通知」 report becomes undiagnosable. The app-level
 * grant is checked once per process, each distinct channel id once per process;
 * a notifier that switches channels at runtime (the heads-up twin) gets its own
 * probe entry. Logs only — the Settings page's channel-guide row is the
 * actionable fix.
 */
object NotificationHealthProbe {
    private const val TAG = "NotifyHealth"
    private val appChecked = ConcurrentHashMap.newKeySet<String>()
    private val channelsChecked = ConcurrentHashMap.newKeySet<String>()

    fun probe(context: Context, channelId: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (appChecked.add("app") && !nm.areNotificationsEnabled()) {
                Log.w(TAG, "notification health: POST_NOTIFICATIONS revoked — every alert class stays silent until re-granted")
                return
            }
            if (channelsChecked.add(channelId)) {
                val channel = nm.getNotificationChannel(channelId)
                if (channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE) {
                    Log.w(TAG, "notification health: channel $channelId deleted/demoted by the user — posts on it are silent")
                }
            }
        } catch (_: Exception) {
            // A probe must never break a post.
        }
    }
}
