package app.codeg.android.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codeg.android.R
import app.codeg.android.core.datastore.applyAgentOrder
import app.codeg.android.core.designsystem.component.AgentAvatar
import app.codeg.android.core.designsystem.component.EmptyState
import app.codeg.android.core.designsystem.component.InlineError
import app.codeg.android.core.designsystem.component.LoadingView
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.model.AcpAgentInfo
import app.codeg.android.core.model.AgentType
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * v1.0.1-fengx.80: the agents screen doubles as a launcher tuning surface.
 * Beyond the two switches (per-row docs below) every card is a long-press drag
 * handle: THIS phone's ranking (DeviceAgentPrefsStore order) moves the favorite
 * agents to the top, and the same order renders on the new-session agent bar
 * and the experts quick panel. Two density toggles (compact rows, 1–2 columns)
 * keep every launch/visibility control one tap away without scrolling.
 */
@Composable
fun AgentsContent(onOpen: (AgentType) -> Unit, viewModel: AgentsViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()

    // Drag-to-sort, same optimistic pattern as ServerListScreen (fengx.76): the
    // persisted store order stays the single source of truth; an optimistic order
    // only bridges the gap between drop (onDragEnd) and the DataStore write.
    var optimisticOrder by remember { mutableStateOf<List<String>?>(null) }
    val orderedAgents = remember(ui.agents, optimisticOrder) {
        applyAgentOrder(ui.agents, optimisticOrder.orEmpty()) { it.agentType.wire }
    }

    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val autoScrollThresholdPx = with(density) { 64.dp.toPx() }
    val autoScrollStepPx = with(density) { 14.dp.toPx() }
    var draggingWire by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var dragTargetKey by remember { mutableStateOf<Any?>(null) }
    // Suppress the click that can fire when a long-press drag releases.
    var lastDragEndWire by remember { mutableStateOf<String?>(null) }
    var lastDragEndAt by remember { mutableStateOf(0L) }
    val autoScrollJob = remember { AtomicReference<Job?>(null) }
    val latestOnReorder by rememberUpdatedState(viewModel::reorderAgents)

    fun itemCenter(info: LazyGridItemInfo): Offset = Offset(
        info.offset.x + info.size.width / 2f,
        info.offset.y + info.size.height / 2f,
    )

    // Grid variant of ServerListScreen's index math: the nearest other item's
    // CENTER becomes the drop target (works for 1 and 2 columns alike). The
    // header is never a target.
    fun updateDragTarget() {
        val wire = draggingWire ?: return
        val info = gridState.layoutInfo
        val base = info.visibleItemsInfo.firstOrNull { it.key == wire } ?: return
        val draggedCenter = itemCenter(base) + dragOffset
        var bestKey: Any? = null
        var bestDist = Float.MAX_VALUE
        for (other in info.visibleItemsInfo) {
            if (other.key == wire || other.key == "agents-device-header") continue
            val d = (itemCenter(other) - draggedCenter).getDistance()
            if (d < bestDist) {
                bestDist = d
                bestKey = other.key
            }
        }
        dragTargetKey = bestKey
    }

    fun startAutoScroll() {
        if (autoScrollJob.get()?.isActive == true) return
        autoScrollJob.set(scope.launch {
            while (true) {
                val wire = draggingWire ?: break
                val info = gridState.layoutInfo
                val base = info.visibleItemsInfo.firstOrNull { it.key == wire } ?: break
                val center = itemCenter(base).y + dragOffset.y
                val top = info.viewportStartOffset.toFloat()
                val bottom = info.viewportEndOffset.toFloat()
                val delta = when {
                    center < top + autoScrollThresholdPx -> -autoScrollStepPx
                    center > bottom - autoScrollThresholdPx -> autoScrollStepPx
                    else -> break
                }
                val consumed = gridState.dispatchRawDelta(delta)
                if (consumed == 0f) break
                // Keep the dragged card under the finger: scrolling shifts the
                // item's layout offset by -consumed, so add it to the offset.
                dragOffset += Offset(0f, consumed)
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

    fun beginDrag(wire: String) {
        cancelAutoScroll()
        draggingWire = wire
        dragOffset = Offset.Zero
        dragTargetKey = wire
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    }

    fun dragBy(delta: Offset) {
        val wire = draggingWire ?: return
        dragOffset += delta
        updateDragTarget()
        // Vertical edge auto-scroll only — the grid doesn't scroll horizontally.
        val info = gridState.layoutInfo
        val base = info.visibleItemsInfo.firstOrNull { it.key == wire } ?: return
        val centerY = itemCenter(base).y + dragOffset.y
        val top = info.viewportStartOffset.toFloat()
        val bottom = info.viewportEndOffset.toFloat()
        if (centerY < top + autoScrollThresholdPx || centerY > bottom - autoScrollThresholdPx) {
            startAutoScroll()
        } else {
            cancelAutoScroll()
        }
    }

    fun finishDrag() {
        val wire = draggingWire ?: return
        cancelAutoScroll()
        val target = dragTargetKey as? String
        if (target != null && target != wire) {
            val wires = orderedAgents.map { it.agentType.wire }.toMutableList()
            val from = wires.indexOf(wire)
            val to = wires.indexOf(target)
            if (from >= 0 && to >= 0) {
                wires.removeAt(from)
                wires.add(to, wire)
                optimisticOrder = wires.toList()
                latestOnReorder(wires)
            }
        }
        lastDragEndWire = wire
        lastDragEndAt = android.os.SystemClock.elapsedRealtime()
        draggingWire = null
        dragOffset = Offset.Zero
        dragTargetKey = null
    }

    fun cancelDrag() {
        cancelAutoScroll()
        draggingWire = null
        dragOffset = Offset.Zero
        dragTargetKey = null
    }

    // The persist call is best-effort (reorderAgents swallows disk errors), so
    // the optimistic order could otherwise stick forever if the write never
    // lands. Snap back to the stored order if no matching emission arrives.
    LaunchedEffect(ui.agents) {
        val optimistic = optimisticOrder
        if (optimistic != null) {
            val wires = ui.agents.map { it.agentType.wire }
            if (wires == optimistic || wires.toSet() != optimistic.toSet()) {
                optimisticOrder = null
            }
        }
        val dragging = draggingWire
        if (dragging != null && ui.agents.none { it.agentType.wire == dragging }) {
            cancelDrag()
        }
    }
    LaunchedEffect(optimisticOrder) {
        val pending = optimisticOrder ?: return@LaunchedEffect
        delay(1200)
        if (optimisticOrder == pending && ui.agents.map { it.agentType.wire } != pending) {
            optimisticOrder = null
        }
    }

    Box(Modifier.fillMaxSize()) {
        when {
            ui.loading && ui.agents.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingView(stringResource(R.string.common_loading)) }
            // 批v165 R3 (P2): an error is not an empty state — retryable error page.
            ui.agents.isEmpty() && ui.error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                InlineError(Icons.Rounded.Person, stringResource(R.string.common_load_failed), ui.error ?: "", onRetry = { viewModel.load() })
            }
            ui.agents.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyState(Icons.Rounded.Person, stringResource(R.string.agents_empty_title), stringResource(R.string.agents_empty_subtitle)) }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(ui.columns.coerceIn(1, 2)),
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item(key = "agents-device-header", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
                        Text(
                            ui.serverName?.let { stringResource(R.string.agents_device_header, it) }
                                ?: stringResource(R.string.agents_device_header_plain),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors().textSecondary,
                        )
                        Text(
                            stringResource(R.string.agents_switch_legend),
                            fontSize = 11.sp,
                            color = colors().textTertiary,
                        )
                        // v1.0.1-fengx.80: drag hint + the density toggles. The icons
                        // read as the ACTION (like InboxScreen's column toggle): what
                        // pressing them switches TO.
                        Row(
                            Modifier.fillMaxWidth().padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.agents_drag_hint),
                                fontSize = 11.sp,
                                color = colors().textTertiary,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { viewModel.setCompact(!ui.compact) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (ui.compact) Icons.Rounded.UnfoldMore else Icons.Rounded.UnfoldLess,
                                    contentDescription = stringResource(
                                        if (ui.compact) R.string.agents_density_detailed else R.string.agents_density_compact,
                                    ),
                                    tint = colors().textSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            IconButton(onClick = { viewModel.setColumns(if (ui.columns >= 2) 1 else 2) }, modifier = Modifier.size(32.dp)) {
                                Icon(
                                    if (ui.columns >= 2) Icons.Rounded.ViewAgenda else Icons.Rounded.GridView,
                                    contentDescription = stringResource(
                                        if (ui.columns >= 2) R.string.agents_layout_one else R.string.agents_layout_two,
                                    ),
                                    tint = colors().textSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
                items(orderedAgents, key = { it.agentType.wire }) { agent ->
                    val wire = agent.agentType.wire
                    AgentCard(
                        agent = agent,
                        hiddenLocally = wire in ui.hidden,
                        compact = ui.compact,
                        narrow = ui.columns >= 2,
                        dragging = draggingWire == wire,
                        dragOffset = dragOffset,
                        modifier = Modifier.animateItem(),
                        onDragStart = { beginDrag(wire) },
                        onDrag = { dragBy(it) },
                        onDragEnd = { finishDrag() },
                        onDragCancel = { cancelDrag() },
                        onClick = {
                            val recentlyDragged =
                                lastDragEndWire == wire &&
                                    android.os.SystemClock.elapsedRealtime() - lastDragEndAt < 400L
                            if (recentlyDragged) {
                                lastDragEndWire = null
                            } else {
                                onOpen(agent.agentType)
                            }
                        },
                        onToggle = { viewModel.setEnabled(agent, it) },
                        onToggleLocalVisibility = { viewModel.toggleDeviceHidden(agent) },
                    )
                }
            }
        }
    }
}

@Composable
private fun colors() = CodegTheme.colors

/**
 * One agent card carries TWO deliberately different switches (batch v123):
 * - trailing [Switch]: the SERVER-side `enabled` (acp_update_agent_env — affects
 *   every client of that server);
 * - the eye [IconButton]: THIS phone's visibility (device-local DataStore).
 * A locally-hidden card dims like an unavailable one, so "hidden here" reads at
 * a glance even though the server switch stays on.
 *
 * The whole card is a long-press drag handle (v1.0.1-fengx.80): the gesture
 * detector lives on a stationary wrapper while graphicsLayer translates the
 * inner content — putting pointerInput on the translated node would feed the
 * drag its own movement back as local coordinates.
 */
@Composable
private fun AgentCard(
    agent: AcpAgentInfo,
    hiddenLocally: Boolean,
    compact: Boolean,
    narrow: Boolean,
    dragging: Boolean,
    dragOffset: Offset,
    modifier: Modifier = Modifier,
    onDragStart: () -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onToggleLocalVisibility: () -> Unit,
) {
    val dimmed = !agent.available || hiddenLocally
    // pointerInput keeps its first block for a given key, so route the gesture
    // callbacks through updated states or a long drag would capture stale lists.
    val latestDragStart by rememberUpdatedState(onDragStart)
    val latestDrag by rememberUpdatedState(onDrag)
    val latestDragEnd by rememberUpdatedState(onDragEnd)
    val latestDragCancel by rememberUpdatedState(onDragCancel)
    Box(
        modifier = modifier
            .pointerInput(agent.agentType) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { latestDragStart() },
                    onDragEnd = { latestDragEnd() },
                    onDragCancel = { latestDragCancel() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        latestDrag(dragAmount)
                    },
                )
            },
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    if (dragging) {
                        translationY = dragOffset.y
                        scaleX = 1.03f
                        scaleY = 1.03f
                    }
                }
                .alpha(if (dimmed) 0.5f else 1f),
        ) {
            when {
                compact && narrow -> NarrowCompactCard(agent, hiddenLocally, onClick, onToggle, onToggleLocalVisibility)
                compact -> WideCompactRow(agent, hiddenLocally, onClick, onToggle, onToggleLocalVisibility)
                narrow -> NarrowDetailedCard(agent, hiddenLocally, onClick, onToggle, onToggleLocalVisibility)
                else -> WideDetailedRow(agent, hiddenLocally, onClick, onToggle, onToggleLocalVisibility)
            }
        }
    }
}

/** Shared trailing controls so every variant keeps eye + server switch reachable. */
@Composable
private fun CardControls(
    agent: AcpAgentInfo,
    hiddenLocally: Boolean,
    onToggle: (Boolean) -> Unit,
    onToggleLocalVisibility: () -> Unit,
    eyeIconSize: Int = 20,
) {
    val colors = CodegTheme.colors
    IconButton(onClick = onToggleLocalVisibility, modifier = Modifier.size(30.dp)) {
        Icon(
            if (hiddenLocally) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
            contentDescription = stringResource(
                if (hiddenLocally) R.string.agents_show_on_device else R.string.agents_hide_on_device,
            ),
            tint = if (hiddenLocally) colors.textTertiary else colors.accent,
            modifier = Modifier.size(eyeIconSize.dp),
        )
    }
    Switch(
        checked = agent.enabled,
        onCheckedChange = onToggle,
        enabled = agent.available,
        colors = SwitchDefaults.colors(checkedTrackColor = colors.accent, checkedThumbColor = colors.onAccent),
    )
}

@Composable
private fun agentName(agent: AcpAgentInfo): String = agent.name.ifEmpty { agent.agentType.displayName }

/**
 * Compact, single column: one line — avatar, name, eye, switch. Description,
 * version and the chevron are dropped so the whole list fits without scrolling.
 */
@Composable
private fun WideCompactRow(
    agent: AcpAgentInfo,
    hiddenLocally: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onToggleLocalVisibility: () -> Unit,
) {
    val colors = CodegTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AgentAvatar(agent.agentType, size = 30.dp)
        Column(Modifier.weight(1f)) {
            Text(agentName(agent), fontSize = 14.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (hiddenLocally) {
                Text(stringResource(R.string.agents_hidden_on_device), fontSize = 10.sp, color = colors.textTertiary)
            }
        }
        CardControls(agent, hiddenLocally, onToggle, onToggleLocalVisibility, eyeIconSize = 18)
    }
}

/**
 * Compact, two columns: two stacked lines (avatar + name / eye + switch). The
 * narrow card can't fit a one-line layout — the switch alone is ~52dp wide.
 */
@Composable
private fun NarrowCompactCard(
    agent: AcpAgentInfo,
    hiddenLocally: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onToggleLocalVisibility: () -> Unit,
) {
    val colors = CodegTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.codeSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgentAvatar(agent.agentType, size = 24.dp)
            Text(agentName(agent), fontSize = 13.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            CardControls(agent, hiddenLocally, onToggle, onToggleLocalVisibility, eyeIconSize = 16)
        }
    }
}

/** Detailed, single column: the legacy three-line row, unchanged. */
@Composable
private fun WideDetailedRow(
    agent: AcpAgentInfo,
    hiddenLocally: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onToggleLocalVisibility: () -> Unit,
) {
    val colors = CodegTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AgentAvatar(agent.agentType, size = 38.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(agentName(agent), fontSize = 15.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                agent.installedVersion?.let { Text("v$it", fontSize = 11.sp, color = colors.textTertiary) }
            }
            if (hiddenLocally) {
                Text(stringResource(R.string.agents_hidden_on_device), fontSize = 11.sp, color = colors.textTertiary)
            } else if (agent.description.isNotEmpty()) {
                Text(agent.description, fontSize = 12.sp, color = colors.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        CardControls(agent, hiddenLocally, onToggle, onToggleLocalVisibility)
        Icon(
            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Detailed, two columns: surface card with name + version, description, controls. */
@Composable
private fun NarrowDetailedCard(
    agent: AcpAgentInfo,
    hiddenLocally: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onToggleLocalVisibility: () -> Unit,
) {
    val colors = CodegTheme.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.codeSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgentAvatar(agent.agentType, size = 28.dp)
            Text(agentName(agent), fontSize = 14.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Text(
            when {
                hiddenLocally -> stringResource(R.string.agents_hidden_on_device)
                agent.description.isNotEmpty() -> agent.description
                else -> " "
            },
            fontSize = 11.sp,
            color = colors.textTertiary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            CardControls(agent, hiddenLocally, onToggle, onToggleLocalVisibility, eyeIconSize = 16)
        }
    }
}
