package app.codeg.android.core.common

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * A parsed `codeg://` deep link. Mirrors the iOS `Route.from(url:)` cases:
 * `codeg://tab/<name>`, `codeg://conversation/<id>`, `codeg://project/<id>`,
 * `codeg://settings/<slug>`. Unknown hosts / unparseable ids yield null.
 */
sealed interface DeepLinkRoute {
    data class OpenTab(val tab: String) : DeepLinkRoute
    /** [serverId] = the owning device (批v160 W8 notification links); null for the
     *  legacy shape → the shell opens on the current selection. */
    data class OpenConversation(val id: Int, val serverId: String? = null) : DeepLinkRoute
    data class OpenProject(val id: Int) : DeepLinkRoute
    data class OpenSettings(val slug: String) : DeepLinkRoute

    companion object {
        fun parse(uri: Uri?): DeepLinkRoute? {
            if (uri == null || !uri.scheme.equals("codeg", ignoreCase = true)) return null
            val host = uri.host?.lowercase() ?: return null
            val seg = uri.pathSegments.firstOrNull()
            return when (host) {
                "tab" -> seg?.let { OpenTab(it.lowercase()) }
                // 批v200 (R6 🟡8): ids are server-assigned positives — "-5" parses
                // fine but can only route to a doomed load and a garbage read key.
                "conversation" -> seg?.toIntOrNull()?.takeIf { it > 0 }?.let {
                    OpenConversation(it, uri.getQueryParameter("serverId"))
                }
                "project", "folder" -> seg?.toIntOrNull()?.takeIf { it > 0 }?.let { OpenProject(it) }
                "settings" -> seg?.let { OpenSettings(it.lowercase()) }
                else -> null
            }
        }
    }
}

/**
 * Process-wide holder for the incoming deep links. [MainActivity] dispatches
 * parsed routes here from `onCreate`/`onNewIntent`; the navigation shell collects
 * [pending] and calls [consume] once it has navigated. A [StateFlow] (not a
 * replay-less SharedFlow) so a link dispatched in `onCreate` — before the shell's
 * collector subscribes — is still seen.
 *
 * R12: a FIFO QUEUE, not a single slot. Two notification taps land within the
 * shell's navigation window far more often than it seems (shade rows for two
 * different sessions), and the old single slot silently DROPPED the first
 * link — [consume]'s compareAndSet skipped it after the second dispatch had
 * overwritten the slot. The shell keys its effect on the HEAD, so a link that
 * arrives mid-navigation just queues; it is handled the moment the head is
 * consumed.
 */
object DeepLinkBus {
    private val _pending = MutableStateFlow<List<DeepLinkRoute>>(emptyList())
    val pending: StateFlow<List<DeepLinkRoute>> = _pending.asStateFlow()

    fun dispatch(uri: Uri?) {
        DeepLinkRoute.parse(uri)?.let { route -> _pending.update { it + route } }
    }

    /** Pop [route] off the head once it has been navigated (only the head the
     *  shell actually handled is removed; duplicate links queue as separate
     *  heads so each tap still navigates). */
    fun consume(route: DeepLinkRoute) {
        _pending.update { list -> list.filterIndexed { i, r -> !(i == 0 && r == route) } }
    }
}
