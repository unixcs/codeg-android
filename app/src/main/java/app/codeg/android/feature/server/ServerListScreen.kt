package app.codeg.android.feature.server

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.codeg.android.R
import app.codeg.android.core.datastore.ServerProfile
import app.codeg.android.core.designsystem.component.EmptyState
import app.codeg.android.core.designsystem.component.GlassRow
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.feature.settings.ConnectQrScreen
import app.codeg.android.feature.settings.MigrateScanDialog
import app.codeg.android.feature.settings.rememberMigrateScan

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerListScreen(
    servers: List<ServerProfile>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDelete: (String) -> Unit,
    onToggleVisible: (String, Boolean) -> Unit,
    onToggleIncludeInAll: (String, Boolean) -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onBack: () -> Unit,
) {
    val colors = CodegTheme.colors
    var pendingDelete by remember { mutableStateOf<ServerProfile?>(null) }
    // 批v174-M2: the scanned code rides only in composition state — like the
    // clipboard sync's ciphertext it must never ride the saved-instance Bundle.
    var pendingImportCode by remember { mutableStateOf<String?>(null) }
    val onScanImport = rememberMigrateScan { pendingImportCode = it }
    // 批v174-M3: per-server connect code display.
    var pendingConnectServerId by remember { mutableStateOf<String?>(null) }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.servers_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = colors.textSecondary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    titleContentColor = colors.textPrimary,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onAdd,
                containerColor = colors.accent,
                contentColor = colors.onAccent,
            ) {
                Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.server_add))
            }
        },
    ) { padding ->
        if (servers.isEmpty()) {
            // 批v174-M2: an emptied device list gets the same primary path a new
            // install does — scan the old phone's migration code; manual add
            // stays the ghost action. Centered to match the onboarding screen.
            Column(
                modifier = Modifier.padding(padding).fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                EmptyState(
                    icon = Icons.Rounded.Dns,
                    title = stringResource(R.string.servers_title),
                    message = stringResource(R.string.onboarding_footnote),
                )
                Button(
                    onClick = onScanImport,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                    ),
                ) {
                    Icon(Icons.Rounded.QrCode2, contentDescription = null)
                    Text(stringResource(R.string.migrate_scan_button), modifier = Modifier.padding(start = 8.dp))
                }
                TextButton(onClick = onAdd) {
                    Text(stringResource(R.string.server_add))
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(servers, key = { it.id }) { profile ->
                    ServerRow(
                        profile = profile,
                        selected = profile.id == selectedId,
                        onClick = {
                            // Selecting implies using — a hidden device can't be shown as
                            // selected in the device bar, so reveal it on selection.
                            if (!profile.visible) onToggleVisible(profile.id, true)
                            onSelect(profile.id)
                        },
                        onEdit = { onEdit(profile.id) },
                        onDelete = { pendingDelete = profile },
                        onToggleVisible = { onToggleVisible(profile.id, !profile.visible) },
                        onToggleIncludeInAll = { onToggleIncludeInAll(profile.id, !profile.includeInAll) },
                        onShowConnectCode = { pendingConnectServerId = profile.id },
                    )
                }
            }
        }
    }

    val toDelete = pendingDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.server_delete)) },
            text = { Text(toDelete.name) },
            confirmButton = {
                TextButton(onClick = { onDelete(toDelete.id); pendingDelete = null }) {
                    Text(stringResource(R.string.server_delete), color = colors.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    pendingImportCode?.let { code ->
        MigrateScanDialog(code = code, onDismiss = { pendingImportCode = null })
    }

    pendingConnectServerId?.let { id ->
        ConnectQrScreen(serverId = id, onDismiss = { pendingConnectServerId = null })
    }
}

@Composable
private fun ServerRow(
    profile: ServerProfile,
    selected: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggleVisible: () -> Unit,
    onToggleIncludeInAll: () -> Unit,
    onShowConnectCode: () -> Unit,
) {
    val colors = CodegTheme.colors
    var menuOpen by remember { mutableStateOf(false) }

    GlassRow(selected = selected, modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (selected) {
                        Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.selectedText, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        profile.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (selected) colors.selectedText else if (profile.visible) colors.textPrimary else colors.textTertiary,
                    )
                }
                Text(
                    profile.baseUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) colors.selectedSubText else colors.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 2.dp),
                )
                if (!profile.visible) {
                    Text(
                        stringResource(R.string.server_hidden_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                }
                // Batch v137: a device can stay visible yet sit out the All feed.
                if (!profile.includeInAll) {
                    Text(
                        stringResource(R.string.device_skipped_in_all_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                }
            }
            IconButton(onClick = { menuOpen = true }) {
                Icon(Icons.Rounded.MoreVert, contentDescription = null, tint = colors.textTertiary)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = {
                        Text(stringResource(if (profile.visible) R.string.server_hide else R.string.server_show))
                    },
                    leadingIcon = {
                        Icon(
                            if (profile.visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = null,
                        )
                    },
                    onClick = { menuOpen = false; onToggleVisible() },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                if (profile.includeInAll) R.string.device_skip_in_all
                                else R.string.device_include_in_all,
                            ),
                        )
                    },
                    leadingIcon = { Icon(Icons.Rounded.FilterAlt, contentDescription = null) },
                    onClick = { menuOpen = false; onToggleIncludeInAll() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.server_connect_qr)) },
                    leadingIcon = { Icon(Icons.Rounded.QrCode2, contentDescription = null) },
                    onClick = { menuOpen = false; onShowConnectCode() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.server_edit)) },
                    leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                    onClick = { menuOpen = false; onEdit() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.server_delete), color = colors.danger) },
                    leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = colors.danger) },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}
