package app.codeg.android.feature.server

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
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
    onShowMigrateQr: () -> Unit,
    onReorder: (List<String>) -> Unit,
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

    // 批v205 (fengx.76): drag-to-sort. The persisted store order stays the
    // single source of truth; an optimistic order only bridges the gap between
    // drop (onDragEnd) and the DataStore write landing.
    var optimisticOrder by remember { mutableStateOf<List<String>?>(null) }
    val orderedServers = remember(servers, optimisticOrder) {
        val order = optimisticOrder
        if (order == null) {
            servers
        } else {
            val byId = servers.associateBy { it.id }
            val seen = HashSet<String>(order.size * 2)
            val result = ArrayList<ServerProfile>(servers.size)
            for (id in order) {
                if (!seen.add(id)) continue
                byId[id]?.let(result::add)
            }
            for (server in servers) {
                if (server.id !in seen) result.add(server)
            }
            result
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val autoScrollThresholdPx = with(density) { 64.dp.toPx() }
    val autoScrollStepPx = with(density) { 14.dp.toPx() }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableStateOf(0f) }
    var dragTargetIndex by remember { mutableStateOf(-1) }
    // Suppress the click that can fire when a long-press drag releases.
    var lastDragEndId by remember { mutableStateOf<String?>(null) }
    var lastDragEndAt by remember { mutableStateOf(0L) }
    val autoScrollJob = remember { AtomicReference<Job?>(null) }
    val latestOnReorder by rememberUpdatedState(onReorder)

    fun updateDragTarget() {
        val id = draggingId ?: return
        val info = listState.layoutInfo
        val base = info.visibleItemsInfo.firstOrNull { it.key == id } ?: return
        val from = base.index
        val baseCenter = base.offset + base.size / 2f
        val itemCenter = baseCenter + dragOffsetY
        val others = info.visibleItemsInfo.filter { it.key != id }.sortedBy { it.index }
        var target = from
        if (itemCenter > baseCenter) {
            for (other in others) {
                if (other.index <= from) continue
                if (itemCenter > other.offset + other.size / 2f) target = other.index else break
            }
        } else if (itemCenter < baseCenter) {
            for (other in others.asReversed()) {
                if (other.index >= from) continue
                if (itemCenter < other.offset + other.size / 2f) target = other.index else break
            }
        }
        dragTargetIndex = target
    }

    fun startAutoScroll() {
        if (autoScrollJob.get()?.isActive == true) return
        autoScrollJob.set(scope.launch {
            while (true) {
                val id = draggingId ?: break
                val info = listState.layoutInfo
                val base = info.visibleItemsInfo.firstOrNull { it.key == id } ?: break
                val center = base.offset + base.size / 2f + dragOffsetY
                val top = info.viewportStartOffset.toFloat()
                val bottom = info.viewportEndOffset.toFloat()
                val delta = when {
                    center < top + autoScrollThresholdPx -> -autoScrollStepPx
                    center > bottom - autoScrollThresholdPx -> autoScrollStepPx
                    else -> break
                }
                val consumed = listState.scrollBy(delta)
                if (consumed == 0f) break
                // Keep the dragged card under the finger: scrolling shifts the
                // item's layout offset by -consumed, so add it to the offset.
                dragOffsetY += consumed
                updateDragTarget()
                delay(16)
            }
            autoScrollJob.set(null)
        })
    }

    fun cancelAutoScroll() {
        autoScrollJob.get()?.cancel()
        autoScrollJob.set(null)
    }

    fun beginDrag(id: String) {
        cancelAutoScroll()
        draggingId = id
        dragOffsetY = 0f
        dragTargetIndex = orderedServers.indexOfFirst { it.id == id }
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun dragBy(deltaY: Float) {
        val id = draggingId ?: return
        dragOffsetY += deltaY
        updateDragTarget()
        val info = listState.layoutInfo
        val base = info.visibleItemsInfo.firstOrNull { it.key == id } ?: return
        val center = base.offset + base.size / 2f + dragOffsetY
        val top = info.viewportStartOffset.toFloat()
        val bottom = info.viewportEndOffset.toFloat()
        if (center < top + autoScrollThresholdPx || center > bottom - autoScrollThresholdPx) {
            startAutoScroll()
        } else {
            cancelAutoScroll()
        }
    }

    fun finishDrag() {
        val id = draggingId ?: return
        cancelAutoScroll()
        val ids = orderedServers.map { it.id }.toMutableList()
        val from = ids.indexOf(id)
        val target = dragTargetIndex.coerceIn(0, (ids.size - 1).coerceAtLeast(0))
        if (from >= 0 && target != from) {
            ids.removeAt(from)
            ids.add(target.coerceIn(0, ids.size), id)
            val newOrder = ids.toList()
            optimisticOrder = newOrder
            latestOnReorder(newOrder)
        }
        lastDragEndId = id
        lastDragEndAt = android.os.SystemClock.elapsedRealtime()
        draggingId = null
        dragOffsetY = 0f
        dragTargetIndex = -1
    }

    fun cancelDrag() {
        cancelAutoScroll()
        draggingId = null
        dragOffsetY = 0f
        dragTargetIndex = -1
    }

    LaunchedEffect(servers) {
        val optimistic = optimisticOrder
        if (optimistic != null) {
            val ids = servers.map { it.id }
            if (ids == optimistic || ids.toSet() != optimistic.toSet()) {
                optimisticOrder = null
            }
        }
        val dragging = draggingId
        if (dragging != null && servers.none { it.id == dragging }) {
            cancelDrag()
        }
    }

    // The persist call is best-effort (launchPersist swallows disk errors), so
    // the optimistic order could otherwise stick forever if the write never
    // lands. Snap back to the stored order if no matching emission arrives.
    LaunchedEffect(optimisticOrder) {
        val pending = optimisticOrder ?: return@LaunchedEffect
        delay(1200)
        if (optimisticOrder == pending && servers.map { it.id } != pending) {
            optimisticOrder = null
        }
    }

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
                actions = {
                    IconButton(onClick = onScanImport) {
                        Icon(
                            Icons.Rounded.QrCodeScanner,
                            contentDescription = stringResource(R.string.migrate_scan_button),
                            tint = colors.textSecondary,
                        )
                    }
                    IconButton(onClick = onShowMigrateQr) {
                        Icon(
                            Icons.Rounded.QrCode2,
                            contentDescription = stringResource(R.string.servers_show_migration_qr),
                            tint = colors.textSecondary,
                        )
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
                state = listState,
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(orderedServers, key = { it.id }) { profile ->
                    val isDragging = draggingId == profile.id
                    ServerRow(
                        profile = profile,
                        selected = profile.id == selectedId,
                        dragging = isDragging,
                        dragOffsetY = dragOffsetY,
                        modifier = Modifier.animateItem(),
                        onDragStart = { beginDrag(profile.id) },
                        onDrag = { dragBy(it) },
                        onDragEnd = { finishDrag() },
                        onDragCancel = { cancelDrag() },
                        onClick = {
                            val recentlyDragged =
                                lastDragEndId == profile.id &&
                                    android.os.SystemClock.elapsedRealtime() - lastDragEndAt < 400L
                            if (recentlyDragged) {
                                lastDragEndId = null
                            } else {
                                // Selecting implies using — a hidden device can't be shown as
                                // selected in the device bar, so reveal it on selection.
                                if (!profile.visible) onToggleVisible(profile.id, true)
                                onSelect(profile.id)
                            }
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
        MigrateScanDialog(
            code = code,
            onDismiss = { pendingImportCode = null },
            onRescan = {
                pendingImportCode = null
                onScanImport()
            },
        )
    }

    pendingConnectServerId?.let { id ->
        ConnectQrScreen(serverId = id, onDismiss = { pendingConnectServerId = null })
    }
}

@Composable
private fun ServerRow(
    profile: ServerProfile,
    selected: Boolean,
    dragging: Boolean,
    dragOffsetY: Float,
    modifier: Modifier = Modifier,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToggleVisible: () -> Unit,
    onToggleIncludeInAll: () -> Unit,
    onShowConnectCode: () -> Unit,
) {
    val colors = CodegTheme.colors
    var menuOpen by remember { mutableStateOf(false) }
    // pointerInput keeps its first block for a given key, so route the gesture
    // callbacks through updated states or a long drag would capture stale lists.
    val latestDragStart by rememberUpdatedState(onDragStart)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    val latestDragCancel by rememberUpdatedState(onDragCancel)

    // The gesture detector lives on a stationary wrapper while graphicsLayer
    // translates the inner row: putting pointerInput on the translated node
    // would feed the drag its own movement back as local coordinates.
    Box(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(profile.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { latestDragStart() },
                    onDragEnd = { latestDragEnd() },
                    onDragCancel = { latestDragCancel() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        latestDrag(dragAmount.y)
                    },
                )
            },
    ) {
    GlassRow(
        selected = selected,
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                if (dragging) {
                    translationY = dragOffsetY
                    scaleX = 1.02f
                    scaleY = 1.02f
                }
            }
            .clickable(onClick = onClick),
    ) {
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
            Icon(
                Icons.Rounded.DragIndicator,
                contentDescription = stringResource(R.string.servers_reorder_handle),
                tint = if (dragging) colors.accent else colors.textTertiary,
                modifier = Modifier.size(20.dp),
            )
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
}
