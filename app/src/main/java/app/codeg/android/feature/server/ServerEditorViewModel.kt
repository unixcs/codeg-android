package app.codeg.android.feature.server

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.codeg.android.core.data.ServerRepository
import app.codeg.android.core.datastore.ServerProfile
import app.codeg.android.core.network.CodegClient
import app.codeg.android.core.network.displayMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/** Add/edit form state for a server profile, plus the Test Connection probe. */
@HiltViewModel
class ServerEditorViewModel @Inject constructor(
    private val repository: ServerRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val editingId: String? = savedStateHandle["serverId"]
    val isEditing: Boolean = editingId != null

    var name by mutableStateOf("")
        private set
    var url by mutableStateOf("")
        private set
    var token by mutableStateOf("")
        private set
    var test by mutableStateOf<TestState>(TestState.Idle)
        private set
    // Editing must not resurrect a hidden device: remember the saved visibility and
    // write it back verbatim (the visibility toggle lives on the Servers screen).
    private var savedVisible: Boolean = true
    // Same rule for the v137 "Skip in All" flag: a rename or URL edit must not
    // silently put a deliberately skipped device back into every aggregate fetch.
    private var savedIncludeInAll: Boolean = true

    init {
        if (editingId != null) loadExisting(editingId)
    }

    fun onNameChange(value: String) { name = value }
    fun onUrlChange(value: String) { url = value }
    fun onTokenChange(value: String) { token = value }

    val canSave: Boolean
        get() = name.isNotBlank() && url.isNotBlank() && token.isNotBlank()

    private fun loadExisting(id: String) {
        viewModelScope.launch {
            val profile = repository.profiles.first().firstOrNull { it.id == id } ?: return@launch
            name = profile.name
            url = profile.baseUrl
            token = repository.token(id).orEmpty()
            savedVisible = profile.visible
            savedIncludeInAll = profile.includeInAll
        }
    }

    fun testConnection() {
        viewModelScope.launch {
            test = TestState.Testing
            test = try {
                val health = repository.transientClient(url.trim(), token.trim()).health()
                TestState.Success(health.version)
            } catch (e: Exception) {
                TestState.Failure(e.displayMessage())
            }
        }
    }

    fun save(onDone: () -> Unit) {
        viewModelScope.launch {
            val id = editingId ?: UUID.randomUUID().toString()
            val profile = ServerProfile(
                id = id,
                name = name.trim(),
                baseUrl = CodegClient.normalizeBaseUrl(url),
                visible = savedVisible,
                includeInAll = savedIncludeInAll,
            )
            // 批v200 (R4 F1): Keystore writes (vendor-ROM key gen failures) and
            // DataStore IOExceptions both throw out of repository.save — the
            // bare launch used to crash the process mid-save. Surface it in the
            // test banner instead (the screen already renders Failure) and stay
            // on the editor, same shape as ConfigSyncViewModel's import path.
            try {
                repository.save(profile, token.trim())
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                test = TestState.Failure(e.displayMessage())
                return@launch
            }
            if (editingId == null) repository.select(id)
            onDone()
        }
    }
}

sealed interface TestState {
    data object Idle : TestState
    data object Testing : TestState
    data class Success(val version: String) : TestState
    data class Failure(val message: String) : TestState
}
