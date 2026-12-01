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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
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
    // 批v200 (R10 #1): save-in-flight gate — canSave alone let rapid double-taps
    // launch TWO saves, each minting its own UUID, upserting two identical
    // devices (watchers/aggregate/notifications then each build a connection).
    var saving by mutableStateOf(false)
        private set
    /** 批v200 (R10 #5): the in-flight probe — a newer tap cancels it. */
    private var testJob: Job? = null
    // 批v200 (R10 #4): the async backfill must not race the user's typing — a
    // cold-start editor whose DataStore read lands late would otherwise clobber
    // fields the user already filled. A touched field is never overwritten.
    private var nameDirty = false
    private var urlDirty = false
    private var tokenDirty = false
    // 批v200 (R10 #4): editing an existing device stays read-only until the
    // profile actually lands (or is confirmed gone) — saving from the default
    // state would resurrect a hidden device with visible=true.
    private var loadedExisting = editingId == null
    // Editing must not resurrect a hidden device: remember the saved visibility and
    // write it back verbatim (the visibility toggle lives on the Servers screen).
    private var savedVisible: Boolean = true
    // Same rule for the v137 "Skip in All" flag: a rename or URL edit must not
    // silently put a deliberately skipped device back into every aggregate fetch.
    private var savedIncludeInAll: Boolean = true

    init {
        if (editingId != null) loadExisting(editingId)
    }

    fun onNameChange(value: String) { nameDirty = true; name = value }
    fun onUrlChange(value: String) { urlDirty = true; url = value }
    fun onTokenChange(value: String) { tokenDirty = true; token = value }

    val canSave: Boolean
        get() = name.isNotBlank() && url.isNotBlank() && token.isNotBlank() && loadedExisting && !saving

    private fun loadExisting(id: String) {
        viewModelScope.launch {
            // Missing row (deleted while editing, or a corrupt read): still let
            // the editor save — it recreates the device — but stop blocking.
            val profile = repository.profiles.first().firstOrNull { it.id == id }
                ?: run { loadedExisting = true; return@launch }
            if (!nameDirty) name = profile.name
            if (!urlDirty) url = profile.baseUrl
            if (!tokenDirty) token = repository.token(id).orEmpty()
            savedVisible = profile.visible
            savedIncludeInAll = profile.includeInAll
            loadedExisting = true
        }
    }

    fun testConnection() {
        // 批v200 (R10 #5): only the LATEST probe may write the banner — the old
        // probe used to stay in flight and flip Success back to Failure (a slow
        // probe on the previous URL "proving" the new URL dead).
        testJob?.cancel()
        testJob = viewModelScope.launch {
            test = TestState.Testing
            test = try {
                val health = repository.transientClient(url.trim(), token.trim()).health()
                TestState.Success(health.version)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                TestState.Failure(e.displayMessage())
            }
        }
    }

    fun save(onDone: () -> Unit) {
        // 批v200 (R10 #1): the second tap of a double-click exits here even if
        // the UI hasn't recomposed yet — only one save can mint its UUID.
        if (saving) return
        saving = true
        viewModelScope.launch {
            try {
                val id = editingId ?: UUID.randomUUID().toString()
                // 批v200 (R7 🟡): the two flags are edited OUTSIDE this editor
                // (Servers screen toggle, aggregate skip). loadExisting captured them
                // once at open; saving stale values over a concurrent toggle is the
                // classic lost update — read the CURRENT row back instead.
                val current = repository.profiles.first().firstOrNull { it.id == id }
                val profile = ServerProfile(
                    id = id,
                    name = name.trim(),
                    baseUrl = CodegClient.normalizeBaseUrl(url),
                    visible = current?.visible ?: savedVisible,
                    includeInAll = current?.includeInAll ?: savedIncludeInAll,
                )
                // 批v200 (R4 F1): Keystore writes (vendor-ROM key gen failures) and
                // DataStore IOExceptions both throw out of repository.save — the
                // bare launch used to crash the process mid-save. Surface it in the
                // test banner instead (the screen already renders Failure) and stay
                // on the editor, same shape as ConfigSyncViewModel's import path.
                try {
                    repository.save(profile, token.trim())
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    test = TestState.Failure(e.displayMessage())
                    return@launch
                }
                if (editingId == null) repository.select(id)
                onDone()
            } finally {
                saving = false
            }
        }
    }
}

sealed interface TestState {
    data object Idle : TestState
    data object Testing : TestState
    data class Success(val version: String) : TestState
    data class Failure(val message: String) : TestState
}
