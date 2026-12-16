package app.codeg.android.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.codeg.android.core.data.ServerRepository
import app.codeg.android.core.model.AppUpdateCheckResult
import app.codeg.android.core.network.CodegClient
import app.codeg.android.core.network.displayMessage
import app.codeg.android.core.ota.OtaErrorKind
import app.codeg.android.core.ota.OtaException
import app.codeg.android.core.ota.OtaInstallPhase
import app.codeg.android.core.ota.OtaInstallRoute
import app.codeg.android.core.ota.OtaManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/**
 * System settings: HTTP proxy + server update check (the FORK SERVER's
 * version) + 批v208 app OTA (the APK's own version via GitHub Releases).
 */
@HiltViewModel
class SystemViewModel @Inject constructor(
    private val repository: ServerRepository,
    private val otaManager: OtaManager,
) : ViewModel() {

    private val _ui = MutableStateFlow(SystemUiState())
    val ui: StateFlow<SystemUiState> = _ui.asStateFlow()

    private var client: CodegClient? = null

    init {
        load()
        // 批v214: 两个入口共享 OtaManager 的安装状态，UI 只做映射；超时/通知/收口
        // 全在 OtaManager，避免 SESSION/SILENT/SYSTEM 三条路径状态漂移。
        viewModelScope.launch {
            otaManager.routeState.collect { state ->
                val active = state.installId >= 0
                _ui.update {
                    it.copy(
                        otaInstallPhase = state.phase,
                        otaInstallRoute = state.route,
                        otaApk = state.apk,
                        otaSubmitting = active && state.phase == OtaInstallPhase.Submitting,
                        otaSubmitted = active && state.phase != OtaInstallPhase.Idle &&
                            state.phase != OtaInstallPhase.Submitting,
                    )
                }
            }
        }
    }

    fun load() {
        _ui.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val profile = repository.selectedProfile.first() ?: throw IllegalStateException("No server selected")
                val c = repository.client(profile) ?: throw IllegalStateException("Missing token")
                client = c
                val proxy = c.getSystemProxySettings()
                _ui.update { it.copy(loading = false, proxyEnabled = proxy.enabled, proxyUrl = proxy.proxyUrl ?: "", error = null) }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, error = e.displayMessage()) }
            }
        }
    }

    fun setProxyEnabled(enabled: Boolean) = _ui.update { it.copy(proxyEnabled = enabled) }
    fun onProxyUrl(url: String) = _ui.update { it.copy(proxyUrl = url) }

    fun saveProxy() {
        val c = client ?: return
        val s = _ui.value
        _ui.update { it.copy(savingProxy = true) }
        viewModelScope.launch {
            try {
                c.updateSystemProxySettings(s.proxyEnabled, s.proxyUrl.trim().ifEmpty { null })
                _ui.update { it.copy(savingProxy = false) }
            } catch (e: Exception) {
                _ui.update { it.copy(savingProxy = false, error = e.displayMessage()) }
            }
        }
    }

    fun checkUpdate() {
        val c = client ?: return
        _ui.update { it.copy(checking = true, updateResult = null) }
        viewModelScope.launch {
            try {
                _ui.update { it.copy(checking = false, updateResult = c.checkAppUpdate()) }
            } catch (e: Exception) {
                _ui.update { it.copy(checking = false, error = e.displayMessage()) }
            }
        }
    }

    // ── 批v208: APK OTA ────────────────────────────────────────────────────

    /** One-off snapshot for the section header (version + grant state). */
    fun refreshOtaBaseline() {
        _ui.update {
            it.copy(otaCanInstall = otaManager.canInstall)
        }
    }

    fun checkOtaUpdate() {
        _ui.update { it.copy(otaChecking = true, otaErrorKind = null, otaErrorDetail = null, otaResult = null, otaSubmitted = false, otaApk = null) }
        viewModelScope.launch {
            try {
                val result = otaManager.checkForUpdate()
                _ui.update { it.copy(otaChecking = false, otaResult = result) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OtaException) {
                _ui.update { it.copy(otaChecking = false, otaErrorKind = e.kind, otaErrorDetail = e.message) }
            } catch (e: Exception) {
                _ui.update { it.copy(otaChecking = false, otaErrorKind = OtaErrorKind.fromThrowable(e), otaErrorDetail = e.displayMessage()) }
            }
        }
    }

    /** 下载 → 校验 → 选路 → 安装（统一在 OtaManager）。 */
    fun downloadAndInstall() {
        val release = _ui.value.otaResult?.available ?: return
        _ui.update { it.copy(otaStage = OtaStage.Downloading, otaProgress = 0, otaTotal = null, otaErrorKind = null, otaErrorDetail = null, otaSubmitted = false) }
        viewModelScope.launch {
            try {
                otaManager.installRelease(release) { written, total ->
                    _ui.update { it.copy(otaProgress = written, otaTotal = total) }
                }
                _ui.update { it.copy(otaStage = OtaStage.Idle) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OtaException) {
                _ui.update { it.copy(otaStage = OtaStage.Idle, otaErrorKind = e.kind, otaErrorDetail = e.message) }
            } catch (e: Exception) {
                _ui.update { it.copy(otaStage = OtaStage.Idle, otaErrorKind = OtaErrorKind.fromThrowable(e), otaErrorDetail = e.displayMessage()) }
            }
        }
    }

    /** MIUI fallback (批v208 审查 R2-P2): the verified APK is still in cache —
     *  hand it to the ROM's own installer instead of a PackageInstaller session. */
    fun installViaSystem() {
        val apk = _ui.value.otaApk ?: return
        otaManager.installViaSystem(apk)
    }

    /** GRANT 失败后的授权入口（保留原授权逃生门）。 */
    fun openGrantSettings() = otaManager.openUnknownSourceSettings()

    fun clearOtaError() = _ui.update { it.copy(otaErrorKind = null, otaErrorDetail = null) }
}

data class SystemUiState(
    val loading: Boolean = false,
    val proxyEnabled: Boolean = false,
    val proxyUrl: String = "",
    val savingProxy: Boolean = false,
    val checking: Boolean = false,
    val updateResult: AppUpdateCheckResult? = null,
    val error: String? = null,
    // 批v208 OTA.
    val otaChecking: Boolean = false,
    val otaResult: OtaManager.OtaCheckResult? = null,
    val otaStage: OtaStage = OtaStage.Idle,
    val otaProgress: Long = 0,
    val otaTotal: Long? = null,
    val otaSubmitting: Boolean = false,
    val otaSubmitted: Boolean = false,
    val otaInstallPhase: OtaInstallPhase = OtaInstallPhase.Idle,
    val otaInstallRoute: OtaInstallRoute? = null,
    val otaCanInstall: Boolean = true,
    /** 批v209: typed failure → localized message + optional technical detail. */
    val otaErrorKind: OtaErrorKind? = null,
    val otaErrorDetail: String? = null,
    /** Verified APK still in cache — the fallback installer's input. */
    val otaApk: File? = null,
)

/** OTA pipeline stage between "found update" and "system dialog is up". */
enum class OtaStage { Idle, Downloading, Verifying }
