package app.codeg.android.core.ota

import app.codeg.android.core.datastore.AppSettingsStore
import app.codeg.android.core.notify.AppForeground
import app.codeg.android.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 批v209: the update check must not depend on process restarts. 批v208 only
 * checked at cold start — but this app is keep-alive resident, so the process
 * can outlive many releases and a fresh build is never announced (实测:
 * fengx.67 shipped while a running fengx.66 sat quiet for hours). Two
 * triggers, both routed through the same throttled check:
 *
 * 1. foreground edge — every time the app comes back to the front (throttled
 *    to 30 min): the "open the app, get asked" beat, per the NewPipe lesson;
 * 2. a 6h cadence while the process lives (the M2 slice, pulled forward).
 *
 * On a new release: notify once per tag (works from the background) and — if
 * the app is on screen right now — pop the in-app update dialog directly
 * ([OtaPromptController]); nothing for the user to dig for.
 */
@Singleton
class OtaAutoChecker @Inject constructor(
    private val otaManager: OtaManager,
    private val promptController: OtaPromptController,
    private val appForeground: AppForeground,
    private val appSettingsStore: AppSettingsStore,
    @ApplicationScope private val appScope: CoroutineScope,
) {

    private val lastCheckAt = AtomicLong(0)

    /** Wire both triggers; called once from Application.onCreate. */
    fun start() {
        appScope.launch {
            appForeground.fg.collectLatest { fg ->
                if (fg) maybeCheck()
            }
        }
        appScope.launch {
            while (true) {
                delay(PERIODIC_MS)
                maybeCheck()
            }
        }
    }

    suspend fun maybeCheck(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastCheckAt.get() < THROTTLE_MS) return
        lastCheckAt.set(now)
        try {
            val release = otaManager.checkForUpdate().available ?: return
            otaManager.notifyOnce(release)
            if (appForeground.fg.value) promptController.show(release)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline / rate-limited: a background check never surfaces errors;
            // the next edge or cadence tick retries.
        }
    }

    companion object {
        private const val THROTTLE_MS = 30 * 60_000L
        private const val PERIODIC_MS = 6 * 60 * 60_000L
    }
}
