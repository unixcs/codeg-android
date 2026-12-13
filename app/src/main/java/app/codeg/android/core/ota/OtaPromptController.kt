package app.codeg.android.core.ota

import app.codeg.android.di.ApplicationScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 批v209: the in-app update dialog's state machine — the Play In-App Updates
 * beat (prompt → in-place progress → install handoff) without Play. The dialog
 * composable lives in feature/settings and renders [prompt] from the root
 * composable, so it pops above whatever screen the user is on: the update
 * comes to the user, not the other way round (NewPipe issue #12484 lesson:
 * a dismissable notification alone gets ignored).
 *
 * Confirm → Downloading → Verifying → Submitted, or Failed anywhere. Dismissing
 * during a download cancels it (OtaManager cleans the partial file up).
 */
sealed interface OtaPromptPhase {
    data object Confirm : OtaPromptPhase
    data class Downloading(val written: Long, val total: Long?) : OtaPromptPhase
    data object Verifying : OtaPromptPhase
    data object Submitted : OtaPromptPhase
    data class Failed(val kind: OtaErrorKind, val detail: String?) : OtaPromptPhase
}

data class OtaPrompt(val release: OtaRelease, val phase: OtaPromptPhase)

@Singleton
class OtaPromptController @Inject constructor(
    private val otaManager: OtaManager,
    @ApplicationScope private val appScope: CoroutineScope,
) {

    private val _prompt = MutableStateFlow<OtaPrompt?>(null)
    val prompt: StateFlow<OtaPrompt?> = _prompt.asStateFlow()

    private var job: Job? = null

    /** Pop the dialog for [release] (restarts the flow if one was running). */
    fun show(release: OtaRelease) {
        job?.cancel()
        _prompt.value = OtaPrompt(release, OtaPromptPhase.Confirm)
    }

    /** Notification tap: fetch latest and pop the dialog; silent when current. */
    fun showForLatest() {
        job?.cancel()
        appScope.launch {
            try {
                otaManager.checkForUpdate().available?.let(::show)
            } catch (_: Exception) {
                // Notification-tap check failing silently is fine — the System
                // screen remains the manual fallback.
            }
        }
    }

    fun dismiss() {
        job?.cancel()
        _prompt.value = null
    }

    /** 「立即更新」/「重试」— full pipeline in-place with progress in the dialog. */
    fun confirm() {
        val release = _prompt.value?.release ?: return
        if (!otaManager.canInstall) {
            otaManager.openUnknownSourceSettings()
            _prompt.value = OtaPrompt(release, OtaPromptPhase.Failed(OtaErrorKind.GRANT, null))
            return
        }
        job?.cancel()
        job = appScope.launch {
            update(release, OtaPromptPhase.Downloading(0, release.sizeBytes.takeIf { it > 0 }))
            try {
                val apk = otaManager.downloadUpdate(release) { written, total ->
                    update(release, OtaPromptPhase.Downloading(written, total))
                }
                update(release, OtaPromptPhase.Verifying)
                otaManager.install(apk)
                update(release, OtaPromptPhase.Submitted)
            } catch (e: CancellationException) {
                _prompt.value = null
                throw e
            } catch (e: OtaException) {
                update(release, OtaPromptPhase.Failed(e.kind, e.message))
            } catch (e: Exception) {
                update(release, OtaPromptPhase.Failed(OtaErrorKind.fromThrowable(e), e.message))
            }
        }
    }

    /** ON_RESUME after the unknown-source grant: reset to Confirm. */
    fun retryGrant() {
        val p = _prompt.value ?: return
        val failed = p.phase as? OtaPromptPhase.Failed ?: return
        if (failed.kind == OtaErrorKind.GRANT && otaManager.canInstall) {
            _prompt.value = OtaPrompt(p.release, OtaPromptPhase.Confirm)
        }
    }

    /** Jump to「允许来自此来源的应用」(Failed(GRANT) retry button). */
    fun openGrantSettings() {
        otaManager.openUnknownSourceSettings()
    }

    private fun update(release: OtaRelease, phase: OtaPromptPhase) {
        _prompt.value = OtaPrompt(release, phase)
    }
}
