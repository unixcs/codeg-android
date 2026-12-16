package app.codeg.android.core.ota

import app.codeg.android.di.ApplicationScope
import kotlinx.coroutines.flow.distinctUntilChanged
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
    /** route 决定提示文案（静默/确认通知/系统安装器）。 */
    data class Submitted(val route: OtaInstallRoute) : OtaPromptPhase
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

    init {
        // 批v214: 安装终态由共享 OtaManager 发出，弹窗跟随收口，杜绝 Submitted 死胡同。
        appScope.launch {
            otaManager.routeState
                .distinctUntilChanged { a, b ->
                    a.installId == b.installId && a.phase == b.phase
                }
                .collect { state ->
                    val prompt = _prompt.value ?: return@collect
                    if (state.installId < 0) return@collect
                    // 只处理已进入 Submitted 的本次安装；下载阶段的迟到事件忽略。
                    if (prompt.phase !is OtaPromptPhase.Submitted) return@collect
                    when (state.phase) {
                        OtaInstallPhase.Installed -> _prompt.value = null
                        OtaInstallPhase.Failed ->
                            update(prompt.release, OtaPromptPhase.Failed(OtaErrorKind.INSTALL, state.message))
                        OtaInstallPhase.Unknown ->
                            update(prompt.release, OtaPromptPhase.Failed(OtaErrorKind.INSTALL, null))
                        OtaInstallPhase.AwaitingConfirm ->
                            update(prompt.release, OtaPromptPhase.Submitted(state.route ?: OtaInstallRoute.SESSION))
                        else -> Unit
                    }
                }
        }
    }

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
        job?.cancel()
        job = appScope.launch {
            update(release, OtaPromptPhase.Downloading(0, release.sizeBytes.takeIf { it > 0 }))
            try {
                val route = otaManager.installRelease(release) { written, total ->
                    update(release, OtaPromptPhase.Downloading(written, total))
                }
                // 安装可能比 suspend 返回更快结束；先消费已到达的终态，再落 Submitted。
                when (otaManager.routeState.value.phase) {
                    OtaInstallPhase.Installed -> _prompt.value = null
                    OtaInstallPhase.Failed -> update(release, OtaPromptPhase.Failed(OtaErrorKind.INSTALL, otaManager.routeState.value.message))
                    else -> update(release, OtaPromptPhase.Submitted(route))
                }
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
