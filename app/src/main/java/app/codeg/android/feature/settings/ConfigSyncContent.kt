package app.codeg.android.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codeg.android.R
import app.codeg.android.core.designsystem.theme.CodegTheme

/**
 * Config sync leaf (batch v142): export/import of the server list via the
 * system clipboard. fengx.76: plaintext JSON (no password) with per-server
 * selection on both sides, plus old encrypted envelopes still supported
 * through a one-time password prompt. Zero network by design — PRD §10.8.
 */
@Composable
fun ConfigSyncContent(viewModel: ConfigSyncViewModel) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showExportDialog by rememberSaveable { mutableStateOf(false) }
    var showImportDialog by rememberSaveable { mutableStateOf(false) }
    // 批v174: the QR migration dialog (own window; hiltViewModel inside).
    var showMigrateQr by rememberSaveable { mutableStateOf(false) }
    // fengx.76: scan a migration/connect QR straight from the config-sync card.
    var pendingScanCode by remember { mutableStateOf<String?>(null) }
    val scanMigration = rememberMigrateScan { pendingScanCode = it }
    // Servers skipped at export time (no token); shown in the copied dialog.
    var exportSkipped by rememberSaveable { mutableStateOf(0) }
    // Fresh state on entry: a stale exportText would drop the dialog into the
    // "copied" branch, and a stale preview keeps plaintext tokens in memory.
    LaunchedEffect(Unit) {
        viewModel.resetExport()
        viewModel.resetImport()
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.configsync_intro),
            style = MaterialTheme.typography.bodySmall,
            color = CodegTheme.colors.textSecondary,
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.configsync_export_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.configsync_export_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = CodegTheme.colors.textSecondary,
                )
                TextButton(onClick = { showExportDialog = true }) {
                    Text(stringResource(R.string.configsync_export_button))
                }
            }
        }
        // 批v174: the QR migration card — the same data as export/import, but
        // one code for the whole handoff instead of a clipboard round-trip.
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.configsync_qr_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.configsync_qr_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = CodegTheme.colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showMigrateQr = true }) {
                        Text(stringResource(R.string.configsync_qr_button))
                    }
                    TextButton(onClick = scanMigration) {
                        Text(stringResource(R.string.configsync_qr_scan_button))
                    }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.configsync_import_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    stringResource(R.string.configsync_import_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = CodegTheme.colors.textSecondary,
                )
                TextButton(onClick = { showImportDialog = true }) {
                    Text(stringResource(R.string.configsync_import_button))
                }
            }
        }
        Text(
            stringResource(R.string.configsync_clipboard_note),
            style = MaterialTheme.typography.labelSmall,
            color = CodegTheme.colors.textSecondary,
        )
    }

    if (showExportDialog) {
        // Process-death restore: the dialog comes back from rememberSaveable
        // with no candidates loaded — reload once; a click-open already kicked
        // beginExport so exportBusy/candidates guard against a double load.
        LaunchedEffect(Unit) {
            if (ui.exportCandidates == null && ui.exportText == null && !ui.exportBusy) {
                viewModel.beginExport()
            }
        }
        ExportDialog(
            ui = ui,
            onToggle = viewModel::toggleExport,
            onExport = { selected ->
                viewModel.export(selected) { text, skipped ->
                    val copied = copyToClipboard(context, text)
                    if (!copied) viewModel.copyFailed()
                    exportSkipped = skipped
                }
            },
            onDismiss = {
                showExportDialog = false
                exportSkipped = 0
                viewModel.resetExport()
            },
            copied = ui.exportText != null,
            skipped = exportSkipped,
        )
    }
    if (showMigrateQr) {
        MigrateQrScreen(onDismiss = { showMigrateQr = false })
    }
    if (showImportDialog) {
        ImportDialog(
            ui = ui,
            onPreview = { text, pw -> viewModel.previewImport(text, pw) },
            onToggle = viewModel::toggleUse,
            onApply = viewModel::applyImport,
            onDismiss = {
                showImportDialog = false
                viewModel.resetImport()
            },
        )
    }
    pendingScanCode?.let { code ->
        MigrateScanDialog(
            code = code,
            onDismiss = { pendingScanCode = null },
            onRescan = {
                pendingScanCode = null
                scanMigration()
            },
        )
    }
}

@Composable
private fun ExportDialog(
    ui: ConfigSyncViewModel.UiState,
    onToggle: (String) -> Unit,
    onExport: (Set<String>) -> Unit,
    copied: Boolean,
    skipped: Int,
    onDismiss: () -> Unit,
) {
    val colors = CodegTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.bgElevated,
        title = { Text(stringResource(R.string.configsync_export_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (copied) {
                    Text(stringResource(R.string.configsync_export_done), color = colors.textPrimary)
                    if (skipped > 0) {
                        Text(
                            stringResource(R.string.configsync_export_skipped, skipped),
                            color = colors.danger,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    // Clipboard may have failed (rare) — the success text alone
                    // would be a lie.
                    ui.exportError?.let {
                        Text(it, color = colors.danger, style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text(
                        stringResource(R.string.configsync_plain_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.danger,
                    )
                    val candidates = ui.exportCandidates
                    if (candidates == null) {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    } else if (candidates.isEmpty()) {
                        Text(
                            stringResource(R.string.configsync_export_no_token),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                        )
                    } else {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 300.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            for (c in candidates) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = c.id in ui.exportSelected,
                                        enabled = c.hasToken,
                                        onCheckedChange = { onToggle(c.id) },
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            c.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (c.hasToken) colors.textPrimary else colors.textTertiary,
                                        )
                                        Text(
                                            c.baseUrl,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (!c.hasToken) {
                                            Text(
                                                stringResource(R.string.configsync_export_no_token),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.textTertiary,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    ui.exportError?.let {
                        Text(it, color = colors.danger, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (copied) {
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (ui.exportBusy) {
                        CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp))
                    }
                    TextButton(
                        enabled = !ui.exportBusy && ui.exportSelected.isNotEmpty(),
                        onClick = { onExport(ui.exportSelected) },
                    ) { Text(stringResource(R.string.configsync_export_button)) }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun ImportDialog(
    ui: ConfigSyncViewModel.UiState,
    onPreview: (String, CharArray?) -> Unit,
    onToggle: (String) -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Plain `remember` (NOT saveable): the pasted blob and password are
    // credential-bearing secrets — they must never ride the saved-instance
    // Bundle.
    var text by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    val preview = ui.preview
    val colors = CodegTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.bgElevated,
        title = { Text(stringResource(R.string.configsync_import_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (preview == null) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it },
                        label = { Text(stringResource(R.string.configsync_paste_hint)) },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (ui.importNeedsPassword) {
                        Text(
                            stringResource(R.string.configsync_legacy_detected),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        OutlinedTextField(
                            value = pw, onValueChange = { pw = it },
                            label = { Text(stringResource(R.string.configsync_legacy_password)) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    ui.importError?.let {
                        Text(it, color = colors.danger, style = MaterialTheme.typography.bodySmall)
                    }
                    // applyImport returns here with preview=null: without this,
                    // the user sees the blank paste form again and cannot tell
                    // whether the import worked.
                    ui.importResult?.let {
                        Text(it, color = colors.accent, style = MaterialTheme.typography.bodySmall)
                    }
                } else {
                    Text(
                        stringResource(R.string.configsync_preview_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        for (c in preview) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(c.payload.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        c.payload.base_url,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary,
                                    )
                                    Text(
                                        if (c.existsLocally) {
                                            if (c.useImported) {
                                                stringResource(R.string.configsync_overwrite, c.localName ?: "")
                                            } else {
                                                stringResource(R.string.configsync_conflict, c.localName ?: "")
                                            }
                                        } else {
                                            stringResource(R.string.configsync_new_server)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (c.existsLocally && c.useImported) colors.danger else colors.accent,
                                    )
                                }
                                Checkbox(
                                    checked = c.useImported,
                                    onCheckedChange = { onToggle(c.payload.server_id) },
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ui.importBusy) {
                    CircularProgressIndicator(Modifier.padding(end = 8.dp).size(18.dp))
                }
                when {
                    ui.importResult != null -> TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
                    preview != null -> TextButton(enabled = !ui.importBusy, onClick = onApply) {
                        Text(stringResource(R.string.configsync_apply))
                    }
                    ui.importNeedsPassword -> TextButton(
                        enabled = text.isNotBlank() && pw.isNotEmpty() && !ui.importBusy,
                        onClick = {
                            val chars = pw.toCharArray()
                            pw = ""
                            onPreview(text, chars)
                        },
                    ) { Text(stringResource(R.string.configsync_decrypt)) }
                    else -> TextButton(
                        enabled = text.isNotBlank() && !ui.importBusy,
                        onClick = { onPreview(text, null) },
                    ) { Text(stringResource(R.string.configsync_parse)) }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    pw = ""
                    onDismiss()
                },
            ) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

private fun copyToClipboard(context: Context, text: String): Boolean {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
    val clip = ClipData.newPlainText("codeg-config-sync", text)
    // R14: keep the exported payload (plaintext JSON WITH device tokens since
    // fengx.76, formerly ciphertext) out of clipboard previews / cloud
    // clipboards. The extra is consumed by Android 13+; setting it on 12/12L
    // (minSdk 31) is a no-op for the OS but lets OEM clipboard UIs that
    // pre-read the flag honor it — previously two Android versions leaked the
    // payload head into the system preview bubble.
    if (android.os.Build.VERSION.SDK_INT >= 31) {
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    manager.setPrimaryClip(clip)
    return true
}
