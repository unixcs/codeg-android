package app.codeg.android.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.codeg.android.R
import app.codeg.android.core.data.ServerRepository
import app.codeg.android.core.datastore.AppSettingsStore
import app.codeg.android.core.datastore.IdeaEntry
import app.codeg.android.core.datastore.IdeaStore
import app.codeg.android.core.datastore.ServerProfile
import app.codeg.android.core.migrate.MigratePayload
import app.codeg.android.core.migrate.MigrateServer
import app.codeg.android.core.migrate.MigrationCode
import app.codeg.android.core.network.CodegClient
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 批v174-M2: the new phone's side of the QR migration — scans the old phone's
 * `codeg-migrate://v2` code, previews every server row with a per-row
 * use-imported choice (conflicts default to keep-local, mirroring the clipboard
 * sync), then lands servers + inbox cards + whitelisted settings in one apply.
 *
 * Inbox cards arrive WITHOUT their attachments (they can't travel in a QR —
 * see [app.codeg.android.core.migrate.MigrateIdea]); the preview says so
 * instead of letting the user discover it later. Cards whose id already exists
 * locally are kept as-is: the local copy may have been edited since the code
 * was made, and the export always carries the old phone's newest version.
 */
@HiltViewModel
class MigrateImportViewModel @Inject constructor(
    private val repository: ServerRepository,
    private val ideaStore: IdeaStore,
    private val appSettings: AppSettingsStore,
) : ViewModel() {

    data class Candidate(
        val server: MigrateServer,
        val existsLocally: Boolean,
        val localName: String?,
        /** Include in the import. New entries default YES, conflicts default
         *  NO (keep local) — both user-changeable, same as clipboard sync. */
        val useImported: Boolean,
    )

    data class Preview(
        val servers: List<Candidate>,
        val ideaCount: Int,
        val settingsCount: Int,
    )

    data class Result(
        val appliedServers: Int = 0,
        val ideasImported: Int = 0,
        val ideasKept: Int = 0,
        val settingsApplied: Int = 0,
        val writeFailed: Boolean = false,
        val overwroteSelected: Boolean = false,
    )

    data class Ui(
        val decoding: Boolean = false,
        val decodeFailed: Boolean = false,
        val preview: Preview? = null,
        val applying: Boolean = false,
        val result: Result? = null,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui = _ui.asStateFlow()

    /** The decoded payload behind the current preview; servers are re-read from
     *  the preview candidates (they carry the normalized URLs), inbox/settings
     *  only from here. */
    private var payload: MigratePayload? = null

    /** Decodes + validates the scanned code. Runs on every mount (the dialog
     *  host passes a fresh `code` per scan); re-scanning the same code re-runs
     *  because unmounting the dialog drops the LaunchedEffect. */
    fun preview(code: String) {
        if (_ui.value.decoding || _ui.value.applying) return
        payload = null
        _ui.value = Ui(decoding = true)
        viewModelScope.launch {
            try {
                val parsed = withContext(Dispatchers.Default) {
                    val p = MigrationCode.decodeMigrate(code)
                    // Schema + field validation BEFORE any local write — the
                    // same door the clipboard sync's previewImport uses (R14
                    // class): server_id lands in the editor nav route, so route
                    // metacharacters are rejected at the door; URL is
                    // normalized + scheme-checked so file:// fails with a clear
                    // message instead of an obscure scheme error at request time.
                    val idPattern = Regex("[A-Za-z0-9._-]{1,64}")
                    p.servers.forEach { s ->
                        require(s.server_id.isNotBlank() && s.base_url.isNotBlank() && s.token.isNotBlank()) { "缺少必要字段" }
                        require(idPattern.matches(s.server_id)) { "server_id 含非法字符" }
                        require(s.name.length <= 64) { "设备名过长" }
                    }
                    if (p.servers.size > MigrationCode.MAX_SERVERS) throw IllegalArgumentException("设备数量超出限制")
                    p.copy(servers = p.servers
                        .map { s ->
                            val url = CodegClient.normalizeBaseUrl(s.base_url)
                            require(url.startsWith("http://") || url.startsWith("https://")) {
                                "base_url 必须是 http(s) 地址"
                            }
                            s.copy(base_url = url)
                        }
                        .distinctBy { it.server_id })
                }
                payload = parsed
                val locals = repository.profiles.first().associateBy { it.id }
                _ui.value = Ui(preview = Preview(
                    servers = parsed.servers.map { s ->
                        val local = locals[s.server_id]
                        Candidate(s, local != null, local?.name, useImported = local == null)
                    },
                    ideaCount = parsed.inbox.size,
                    settingsCount = parsed.settings.size,
                ))
            } catch (e: Exception) {
                _ui.value = Ui(decodeFailed = true)
            }
        }
    }

    fun toggleUse(serverId: String) {
        val preview = _ui.value.preview ?: return
        _ui.value = _ui.value.copy(preview = preview.copy(servers = preview.servers.map {
            if (it.server.server_id == serverId) it.copy(useImported = !it.useImported) else it
        }))
    }

    /**
     * Applies the confirmed import. Servers go first (a failure there aborts
     * everything else — each write is a full upsert, so a mid-way failure may
     * have partially covered a token, same reporting contract as clipboard
     * sync); ideas and settings only land when all chosen servers did.
     */
    fun apply() {
        val current = payload ?: return
        val preview = _ui.value.preview ?: return
        if (_ui.value.applying) return
        val chosen = preview.servers.filter { it.useImported }
        _ui.value = _ui.value.copy(applying = true)
        viewModelScope.launch {
            var applied = 0
            var writeFailed = false
            for (c in chosen) {
                try {
                    repository.save(
                        ServerProfile(
                            id = c.server.server_id,
                            name = c.server.name,
                            baseUrl = c.server.base_url, // already normalized + scheme-checked at preview
                            visible = c.server.visible,
                            includeInAll = c.server.include_in_all,
                        ),
                        c.server.token,
                    )
                    applied++
                } catch (e: Exception) {
                    writeFailed = true
                    break
                }
            }
            // Warn when an imported entry replaced the currently selected device —
            // that device's URL/token silently changed.
            val selectedId = if (writeFailed) null else repository.selectedId.first()
            val overwroteSelected = selectedId != null && chosen.any { it.existsLocally && it.server.server_id == selectedId }

            var ideasImported = 0
            var ideasKept = 0
            var settingsApplied = 0
            if (!writeFailed) {
                try {
                    // Existing ids are kept (local edits win over a possibly
                    // older code); the rest upsert in exported order.
                    val existingIds = ideaStore.ideas.first().map { it.id }.toSet()
                    for (idea in current.inbox) {
                        if (idea.id in existingIds) {
                            ideasKept++
                            continue
                        }
                        ideaStore.upsert(
                            IdeaEntry(
                                id = idea.id,
                                title = idea.title,
                                description = idea.description,
                                createdAt = idea.created_at,
                                updatedAt = idea.updated_at,
                                sourceServerId = idea.source_server_id,
                                sourceProjectId = idea.source_project_id,
                                sourceSessionId = idea.source_session_id,
                            ),
                        )
                        ideasImported++
                    }
                    settingsApplied = appSettings.applySynced(current.settings)
                } catch (e: Exception) {
                    // Partial migration is still a migration — the result view
                    // reports whatever landed; failing the whole apply over a
                    // single bad card would strand the rest.
                }
            }
            _ui.value = _ui.value.copy(
                applying = false,
                preview = null,
                result = Result(applied, ideasImported, ideasKept, settingsApplied, writeFailed, overwroteSelected),
            )
        }
    }
}

/**
 * Launches the zxing QR scanner and hands a non-blank result to [onCode].
 * The capture activity manages the CAMERA runtime permission itself
 * (zxing-android-embedded CaptureManager). Callers keep their own pending-code
 * state and mount [MigrateImportScreen] for it.
 */
@Composable
fun rememberMigrateScan(onCode: (String) -> Unit): () -> Unit {
    val prompt = stringResource(R.string.migrate_scan_prompt)
    val launcher = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.takeIf { it.isNotBlank() }?.let(onCode)
    }
    return {
        launcher.launch(ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt(prompt)
            setBeepEnabled(false)
            setOrientationLocked(true)
        })
    }
}

@Composable
fun MigrateImportScreen(
    code: String,
    onDismiss: () -> Unit,
    viewModel: MigrateImportViewModel = hiltViewModel(),
) {
    LaunchedEffect(code) { viewModel.preview(code) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.migrate_import_title), style = MaterialTheme.typography.titleMedium)
                val preview = ui.preview
                val result = ui.result
                when {
                    result != null -> MigrateImportResult(result = result, onDone = onDismiss)
                    preview != null -> MigrateImportBody(
                        preview = preview,
                        applying = ui.applying,
                        onToggle = viewModel::toggleUse,
                        onApply = viewModel::apply,
                        onDismiss = onDismiss,
                    )
                    ui.decoding || ui.applying -> CircularProgressIndicator(Modifier.padding(32.dp))
                    ui.decodeFailed -> Text(
                        stringResource(R.string.migrate_import_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

/**
 * Routes a scanned code by its scheme: `codeg-migrate://v2` → the full
 * migration import, `codeg-connect://v1` → single-server connect, anything
 * else → the migration flow (its decode error is the generic guard — there is
 * no clipboard password layer on QR codes; format validation IS the guard).
 */
@Composable
fun MigrateScanDialog(code: String, onDismiss: () -> Unit) {
    if (code.startsWith(MigrationCode.CONNECT_PREFIX)) {
        ConnectImportScreen(code = code, onDismiss = onDismiss)
    } else {
        MigrateImportScreen(code = code, onDismiss = onDismiss)
    }
}

/**
 * 批v174-M3: scan side of the per-server connect code — adds exactly one
 * device (name + URL + token). No inbox/settings ride this code, so the flow
 * is a single confirm row instead of the migration preview.
 */
@HiltViewModel
class ConnectImportViewModel @Inject constructor(
    private val repository: ServerRepository,
) : ViewModel() {

    data class Preview(
        val payload: app.codeg.android.core.migrate.ConnectPayload,
        val existsLocally: Boolean,
        val localName: String?,
    )

    data class Ui(
        val decoding: Boolean = false,
        val decodeFailed: Boolean = false,
        val preview: Preview? = null,
        val applying: Boolean = false,
        val appliedName: String? = null,
        val writeFailed: Boolean = false,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui = _ui.asStateFlow()

    fun preview(code: String) {
        if (_ui.value.decoding || _ui.value.applying) return
        _ui.value = Ui(decoding = true)
        viewModelScope.launch {
            try {
                val parsed = withContext(Dispatchers.Default) {
                    val p = MigrationCode.decodeConnect(code)
                    // Same door as every other import path (R14 class): the id
                    // lands in the editor nav route, so charset is enforced;
                    // URL normalized + scheme-checked.
                    val idPattern = Regex("[A-Za-z0-9._-]{1,64}")
                    require(p.server_id.isNotBlank() && p.base_url.isNotBlank() && p.token.isNotBlank()) { "缺少必要字段" }
                    require(idPattern.matches(p.server_id)) { "server_id 含非法字符" }
                    require(p.name.length <= 64) { "设备名过长" }
                    val url = CodegClient.normalizeBaseUrl(p.base_url)
                    require(url.startsWith("http://") || url.startsWith("https://")) {
                        "base_url 必须是 http(s) 地址"
                    }
                    p.copy(base_url = url)
                }
                val local = repository.profiles.first().firstOrNull { it.id == parsed.server_id }
                _ui.value = Ui(preview = Preview(parsed, local != null, local?.name))
            } catch (e: Exception) {
                _ui.value = Ui(decodeFailed = true)
            }
        }
    }

    fun apply() {
        val preview = _ui.value.preview ?: return
        if (_ui.value.applying) return
        val p = preview.payload
        _ui.value = _ui.value.copy(applying = true)
        viewModelScope.launch {
            try {
                repository.save(
                    app.codeg.android.core.datastore.ServerProfile(
                        id = p.server_id,
                        name = p.name,
                        baseUrl = p.base_url,
                        visible = p.visible,
                        includeInAll = p.include_in_all,
                    ),
                    p.token,
                )
                _ui.value = _ui.value.copy(applying = false, preview = null, appliedName = p.name)
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(applying = false, preview = null, writeFailed = true)
            }
        }
    }
}

@Composable
fun ConnectImportScreen(
    code: String,
    onDismiss: () -> Unit,
    viewModel: ConnectImportViewModel = hiltViewModel(),
) {
    LaunchedEffect(code) { viewModel.preview(code) }
    val ui by viewModel.ui.collectAsStateWithLifecycle()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.connect_import_title), style = MaterialTheme.typography.titleMedium)
                val preview = ui.preview
                when {
                    preview != null -> {
                        Column(Modifier.fillMaxWidth()) {
                            Text(preview.payload.name, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                preview.payload.base_url,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                if (preview.existsLocally) {
                                    stringResource(R.string.configsync_conflict, preview.localName ?: "")
                                } else {
                                    stringResource(R.string.configsync_new_server)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Text(
                            stringResource(R.string.connect_import_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (ui.applying) CircularProgressIndicator(Modifier.padding(end = 12.dp).heightIn(max = 24.dp))
                            TextButton(onClick = onDismiss, enabled = !ui.applying) {
                                Text(stringResource(R.string.common_cancel))
                            }
                            TextButton(onClick = viewModel::apply, enabled = !ui.applying) {
                                Text(stringResource(R.string.connect_import_apply))
                            }
                        }
                    }
                    ui.appliedName != null -> {
                        Text(
                            stringResource(R.string.connect_import_done, ui.appliedName!!),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.common_close))
                        }
                    }
                    ui.writeFailed -> Text(
                        stringResource(R.string.connect_import_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    ui.decoding || ui.applying -> CircularProgressIndicator(Modifier.padding(32.dp))
                    ui.decodeFailed -> Text(
                        stringResource(R.string.migrate_import_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun MigrateImportBody(
    preview: MigrateImportViewModel.Preview,
    applying: Boolean,
    onToggle: (String) -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    Text(
        stringResource(R.string.migrate_qr_summary, preview.servers.size, preview.ideaCount, preview.settingsCount),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (preview.ideaCount > 0) {
        Text(
            stringResource(R.string.migrate_import_attachments_note, preview.ideaCount),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        for (c in preview.servers) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(c.server.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        c.server.base_url,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (c.existsLocally) {
                            stringResource(R.string.configsync_conflict, c.localName ?: "")
                        } else {
                            stringResource(R.string.configsync_new_server)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Checkbox(checked = c.useImported, onCheckedChange = { onToggle(c.server.server_id) })
            }
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (applying) CircularProgressIndicator(Modifier.padding(end = 12.dp).heightIn(max = 24.dp))
        TextButton(onClick = onDismiss, enabled = !applying) {
            Text(stringResource(R.string.common_cancel))
        }
        TextButton(onClick = onApply, enabled = !applying) {
            Text(stringResource(R.string.configsync_apply))
        }
    }
}

@Composable
private fun MigrateImportResult(result: MigrateImportViewModel.Result, onDone: () -> Unit) {
    Text(
        stringResource(R.string.migrate_import_result, result.appliedServers, result.ideasImported, result.settingsApplied),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
    )
    if (result.ideasImported > 0) {
        Text(
            stringResource(R.string.migrate_import_attachments_note, result.ideasImported),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (result.ideasKept > 0) {
        Text(
            stringResource(R.string.migrate_import_ideas_kept, result.ideasKept),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (result.writeFailed) {
        Text(
            stringResource(R.string.migrate_import_write_failed, result.appliedServers),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    if (result.overwroteSelected) {
        Text(
            stringResource(R.string.migrate_import_overwrote_selected),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    TextButton(onClick = onDone) {
        Text(stringResource(R.string.common_close))
    }
}
