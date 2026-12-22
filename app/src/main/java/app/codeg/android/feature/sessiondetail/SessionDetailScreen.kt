package app.codeg.android.feature.sessiondetail

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codeg.android.R
import app.codeg.android.core.common.RelativeTime
import app.codeg.android.core.data.HandoffSource
import app.codeg.android.core.datastore.ServerProfile
import app.codeg.android.core.datastore.SessionProject
import app.codeg.android.core.designsystem.component.AgentAvatar
import app.codeg.android.core.designsystem.component.AgentVisuals
import app.codeg.android.core.designsystem.component.EmptyState
import app.codeg.android.core.designsystem.component.FullscreenTextEditorDialog
import app.codeg.android.core.designsystem.component.ImageViewerDialog
import app.codeg.android.core.designsystem.component.ImageViewerSource
import app.codeg.android.core.designsystem.component.InlineError
import app.codeg.android.core.designsystem.component.OptionListSheet
import app.codeg.android.core.designsystem.component.sheetContentScrollLock
import app.codeg.android.core.designsystem.component.PickerOption
import app.codeg.android.core.designsystem.component.LivePulse
import app.codeg.android.core.designsystem.component.LoadingView
import app.codeg.android.core.designsystem.component.isOpenWithMediaType
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.model.FeedbackNote
import app.codeg.android.core.model.resolveContextWindowUsage
import app.codeg.android.core.model.PlanEntry
import app.codeg.android.core.model.TurnRole
import app.codeg.android.feature.handoff.HandoffSheet
import app.codeg.android.feature.handoff.HandoffViewModel
import app.codeg.android.feature.sessions.AddToProjectSheet
import app.codeg.android.feature.sessiondetail.interactive.AskQuestionCard
import app.codeg.android.feature.sessiondetail.interactive.FullscreenPlanUi
import app.codeg.android.feature.sessiondetail.interactive.PermissionRequestCard
import app.codeg.android.feature.sessiondetail.interactive.PlanApprovalCard
import app.codeg.android.feature.sessiondetail.interactive.PlanFullscreenDialog
import app.codeg.android.core.designsystem.component.DocPreviewDialog
import app.codeg.android.core.designsystem.component.rememberCameraCapture
import app.codeg.android.core.designsystem.markdown.LocalPathOpener
import app.codeg.android.feature.sessiondetail.timeline.LocalShareAssistantEnabled
import app.codeg.android.feature.sessiondetail.timeline.LocalSessionContext
import app.codeg.android.feature.sessiondetail.timeline.LocalTimelineScroll
import app.codeg.android.feature.sessiondetail.timeline.NodeBody
import app.codeg.android.feature.sessiondetail.timeline.NodeContent
import app.codeg.android.feature.sessiondetail.timeline.SessionContextUsage
import app.codeg.android.feature.sessiondetail.timeline.TimelineNode
import app.codeg.android.feature.sessiondetail.timeline.TimelineRow
import app.codeg.android.feature.sessiondetail.timeline.TranscriptTimeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.time.Instant

/** Rows past the last visible one beyond which [followToEnd] jumps rather than scrolls. */
private const val FOLLOW_SCROLL_MAX_ROWS = 20

/** Viewports [followToEnd] scrolls through before it gives up and jumps. */
private const val FOLLOW_SCROLL_MAX_STEPS = 12

/**
 * Bring the end of the list into view by SCROLLING to it, not by snapping to an index.
 *
 * In this Compose (foundation 1.7) a snap to an index resets the list's item animator to an
 * empty key map (`LazyLayoutItemAnimator.reset`), after which every row with an item animation
 * reads as newly inserted: following each streamed update that way faded the prompt, the reply
 * header, its thoughts and tool cards out and back in at every step. A scroll is not a jump.
 *
 * Far from the end (a long thread just opened, a send from well up the history) it jumps
 * instead: scrolling there would lay out every row in between.
 */
private suspend fun LazyListState.followToEnd() {
    val info = layoutInfo
    val last = info.totalItemsCount - 1
    val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: return
    if (last - lastVisible <= FOLLOW_SCROLL_MAX_ROWS) {
        val step = info.viewportSize.height.toFloat().coerceAtLeast(1f)
        scroll {
            var steps = 0
            while (canScrollForward && steps++ < FOLLOW_SCROLL_MAX_STEPS) {
                if (scrollBy(step) <= 0f) break
            }
        }
    }
    if (canScrollForward) scrollToItem(last)
}

/**
 * The session detail screen: the transcript rendered as a vertical **timeline**
 * (one rail, every event a node) over a pinned composer. Sending resolves/opens an
 * ACP connection, streams the reply, and reconciles against the server transcript
 * on completion. Port of the iOS `SessionDetailView`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionDetailScreen(
    onBack: () -> Unit,
    onOpenSession: (Int) -> Unit = {},
    /** Jump to the session's project (folder) detail screen — batch v125. */
    onOpenFolder: (Int) -> Unit = {},
    seedText: String? = null,
    /** Pairings for the composer's device switch (批v154) — a new task may be
     *  born on any device, not just the one it was launched from. */
    servers: List<ServerProfile> = emptyList(),
    /** Opens the project manager from the "add to project" sheet. */
    onOpenManageProjects: () -> Unit = {},
    /** 批v178: device sheet's 管理设备 entry — jump to the servers screen
     *  (a just-added device missing from the picker is managed there). */
    onManageServers: () -> Unit = {},
    viewModel: SessionDetailViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    // 批v195: the doc preview's remembered share format ("text"/"file"/first-use null).
    val docShareMode by viewModel.docShareMode.collectAsStateWithLifecycle()
    val htmlOpenMode by viewModel.htmlOpenMode.collectAsStateWithLifecycle()
    // v1.0.1-fengx.78: 产物卡默认展开（本地偏好，未设置 = 收起）。
    val artifactsDefaultExpanded by viewModel.sessionArtifactsExpandedDefault.collectAsStateWithLifecycle()
    val colors = CodegTheme.colors
    var draft by remember { mutableStateOf("") }
    // v141 cross-device handoff composer, opened from the top-bar overflow menu.
    var showHandoff by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var handoffSource: HandoffSource? by remember { mutableStateOf(null) }
    val noticeNoSource = stringResource(R.string.handoff_no_source)
    // 批v150 quick handoff: the ball's 会话交接 picker fired the bus right after
    // handing off to the owning device — if THIS session is the addressee, expand
    // the same sheet the overflow menu opens. Consume-on-match: a stale pending
    // (session closed before load) never haunts a later visit.
    val pendingHandoff by app.codeg.android.feature.handoff.HandoffAutoOpenBus.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingHandoff, ui.loading) {
        val key = pendingHandoff ?: return@LaunchedEffect
        if (ui.loading) return@LaunchedEffect
        // 过期意图不自动开门（审查轮1 M-1）：用户早已放弃的交接，几十分钟后
        // 偶然点开同一会话不应凭空弹出交接单——过期即清。
        if (!app.codeg.android.feature.handoff.HandoffAutoOpenBus.isFresh()) {
            app.codeg.android.feature.handoff.HandoffAutoOpenBus.consume()
            return@LaunchedEffect
        }
        if (key == viewModel.sessionKey) {
            app.codeg.android.feature.handoff.HandoffAutoOpenBus.consume()
            showHandoff = true
        }
    }
    // Rotation restores the open flag; re-resolve the source snapshot from the VM
    // (and bail with a notice when the session isn't server-linked).
    LaunchedEffect(showHandoff) {
        if (showHandoff && handoffSource == null) {
            val src = viewModel.handoffSource()
            if (src == null) {
                showHandoff = false
                viewModel.showNotice(noticeNoSource)
            } else handoffSource = src
        }
    }
    val openSource = handoffSource
    if (showHandoff && openSource != null) {
        val handoffViewModel: HandoffViewModel = hiltViewModel()
        HandoffSheet(
            source = openSource,
            viewModel = handoffViewModel,
            onClose = { showHandoff = false },
        )
    }
    // Draft memory: hydrate the composer from DataStore on entry — but only AFTER load()
    // has resolved the server profile, so the draft key is the real `<serverId>:<id>` and
    // not the pre-load "?" slot. Only fills an empty composer so a restoreDraft from a
    // failed send always wins. Read failures (IO, prefs file damage) degrade to "no
    // persisted draft" — the composer must never crash the screen over a draft.
    LaunchedEffect(ui.loading) {
        if (!ui.loading) {
            val persisted = runCatching { viewModel.loadPersistedDraft() }.getOrDefault("")
            if (draft.isEmpty() && persisted.isNotEmpty()) draft = persisted
        }
    }
    // Add-to-session seed («@ 添加到会话»): the serialized
    // `codeg://session/<id>` reference lands in the composer verbatim.
    // Appending, not replacing: whatever the composer already holds (typed this
    // session, or restored from DataStore) is the user's work, and the old
    // "only fill an empty composer" rule silently ATE the reference whenever a
    // draft happened to exist — the one outcome the gesture must never produce.
    var seedApplied by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(seedText) {
        if (seedText.isNullOrEmpty() || seedApplied) return@LaunchedEffect
        // 批v165 R1 (P1): one-shot per screen instance. `draft` is a plain
        // remember — on rotation it resets to "", the persisted copy may still
        // predate the debounced save, and the endsWith guard below then sees
        // "no seed yet" and appends the reference a second time. A consumed
        // flag survives rotation (rememberSaveable) and dies with the entry,
        // so a genuinely new seed (fresh navigation) still lands.
        seedApplied = true
        val persisted = runCatching { viewModel.loadPersistedDraft() }.getOrDefault("")
        val existing = draft.ifBlank { persisted }
        draft = when {
            existing.isBlank() -> seedText
            existing.trimEnd().endsWith(seedText) -> existing
            else -> existing.trimEnd() + "\n\n" + seedText
        }
    }
    var showInsert by remember { mutableStateOf(false) }
    var showAgentMention by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var showContextUsage by remember { mutableStateOf(false) }
    var showSessionDetails by remember { mutableStateOf(false) }
    var showPlanProgress by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // A failed send returns the user's typed text to the composer so it isn't lost — but only
    // when the composer is empty, so it never clobbers a fresh draft typed during the send.
    // Whether it was applied decides if the returned text is re-persisted (a stale copy
    // must not overwrite the fresher text the user typed during the flight).
    LaunchedEffect(ui.restoreDraft) {
        ui.restoreDraft?.let { restored ->
            val applied = draft.isBlank()
            if (applied) draft = restored
            viewModel.consumeRestoredDraft(applied)
        }
    }
    // 批v165 R5: the gate is the only path where the persisted draft survives
    // its own send (clearPersistedDraft runs in runSend, after the park). A
    // rotation re-hydrates that draft into the composer, and after Enable&send
    // it would sit there as a duplicate-send trap — clear it while the gate is
    // up; the cancel path restores through restoreDraft above.
    LaunchedEffect(ui.delegationGate) {
        if (ui.delegationGate) draft = ""
    }

    if (showOptions) AgentOptionsSheet(
        viewModel = viewModel,
        onOpenSession = onOpenSession,
        onDismiss = { showOptions = false },
    )
    if (showContextUsage) {
        ContextUsageSheet(ui = ui, onDismiss = { showContextUsage = false })
    }
    if (showSessionDetails) {
        SessionDetailsSheet(ui = ui, viewModel = viewModel, onDismiss = { showSessionDetails = false })
    }
    // The running turn's plan card. The chip that opens it only exists while a plan
    // is live AND the turn is in flight — when the turn ends (or the live state is
    // torn down), close the sheet rather than leaving it showing a stale plan.
    if (showPlanProgress) {
        val live = ui.live
        if (live != null && live.livePlan.isNotEmpty()) {
            PlanProgressSheet(live = live, onDismiss = { showPlanProgress = false })
        } else {
            showPlanProgress = false
        }
    }
    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(AttachmentPrep.MAX_COUNT),
    ) { uris -> if (uris.isNotEmpty()) viewModel.addAttachments(uris, context.contentResolver) }

    // System file manager for documents (Markdown/PRD/Plan/…)."*/*" keeps every
    // provider selectable; per-file caps live in the view model.
    val pickFiles = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> if (uris.isNotEmpty()) viewModel.addFileAttachments(uris, context.contentResolver) }

    // 批v178: the camera pill feeds the same base64 chain as picked images.
    val cameraCapture = rememberCameraCapture { uri ->
        viewModel.addAttachments(listOf(uri), context.contentResolver)
    }

    if (showInsert) {
        ComposeInsertSheet(
            viewModel = viewModel,
            onPickFiles = {
                showInsert = false
                pickFiles.launch(arrayOf("*/*"))
            },
            onInsert = { transform ->
                val next = transform(draft)
                draft = next
                viewModel.saveDraft(next)
            },
            onDismiss = { showInsert = false },
        )
    }

    // 批v165 @智能体: the composer's @ button opens the picker; picking inserts
    // the `[@名](codeg://agent/<slug>)` Markdown link at the END of the draft
    // (plain-String composer state until M-B's TextFieldValue chip work — no
    // cursor to honor). A space pads the seam so the link never glues onto the
    // previous word (a glued token wouldn't parse as a Markdown link).
    if (showAgentMention) {
        AgentMentionSheet(
            viewModel = viewModel,
            onPick = { agent ->
                showAgentMention = false
                val seam = when {
                    draft.isEmpty() -> ""
                    draft.last().isWhitespace() -> ""
                    else -> " "
                }
                val next = draft + seam + agentMentionMarkdown(agent) + " "
                draft = next
                viewModel.saveDraft(next)
            },
            onDismiss = { showAgentMention = false },
        )
    }

    // 批v165: the delegation gate — the draft carries an @ link but the server
    // confirmed delegation is off, so the send was parked before any optimistic
    // state landed. Primary action enables delegation and replays the send.
    if (ui.delegationGate) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDelegationGate,
            title = { Text(stringResource(R.string.mention_gate_title)) },
            text = { Text(stringResource(R.string.mention_gate_body)) },
            confirmButton = {
                TextButton(
                    onClick = viewModel::enableDelegationAndSend,
                    enabled = !ui.delegationGateBusy,
                ) {
                    Text(
                        if (ui.delegationGateBusy) stringResource(R.string.mention_gate_enabling)
                        else stringResource(R.string.mention_gate_enable),
                        color = colors.accent,
                    )
                }
            },
            dismissButton = {
                // 批v165 R3 (P2): cancel stays live during Enabling… — the VM's
                // stillOpen guard aborts the replay when the dialog closes. The
                // back key could already do this; the button used to lie.
                TextButton(onClick = viewModel::dismissDelegationGate) {
                    Text(stringResource(R.string.common_cancel), color = colors.textSecondary)
                }
            },
        )
    }

    // Flatten the transcript into timeline nodes. The persisted half is memoized on its
    // own so the ~50ms live stream only re-runs the cheap live append, not a full re-adapt.
    // On reattach the live turn (rebuilt from the snapshot) owns the in-flight reply, so
    // hide the partial copy the server persists into `turns` to avoid a doubled reply.
    val hideReattachDup = ui.liveFromReattach && ui.live != null
    // Cross-client viewer copies of the in-flight user prompt (attach-mid-turn mirror,
    // official parity): keep only those the transcript hasn't landed yet. Id dedup alone
    // can never retire a copy — the server persists the prompt under its transcript id
    // (`turn-N`, parser-assigned) while the copy carries the broadcast message id
    // (`optimistic-*` / `user-<conn>-<seq>`) — so once the turn is over the copy would
    // render forever as a ghost user turn below the reply. While the reply streams the
    // copy is the mid-turn parity view and stays (id dedup only); when it ends, copies
    // whose text content matches a landed USER turn are ghosts and drop out here. The
    // shared [userTurnTextSignature] (SessionDetailViewModel.kt) returns null for
    // image-only turns, which therefore never content-match and rely on the VM's
    // turn-end clears instead.
    // Keyed on the live/not-live transition, not the LiveTurnState instance (审查 R2):
    // a data-class live copy is emitted every stream tick, and keying on it would
    // re-run this filter at streaming frequency — and cascade into buildPersisted and
    // the nav-entry rebuild below. The filter result only changes when a copy is
    // planted/retired (viewerPendingUserTurns) or the transcript moves (turns /
    // pendingUserTurns) or the turn ends (liveActive flips, switching id-only dedup
    // into content dedup), so the boolean key is semantically equivalent.
    val liveActive = ui.live != null
    val viewerPending = remember(ui.viewerPendingUserTurns, ui.turns, ui.pendingUserTurns, liveActive) {
        val landedIds = (ui.turns.asSequence() + ui.pendingUserTurns.asSequence()).mapTo(HashSet()) { it.id }
        val landedUserTexts = if (ui.live == null) {
            ui.turns.asSequence()
                .filter { it.role == TurnRole.USER }
                .mapNotNullTo(HashSet()) { userTurnTextSignature(it.blocks) }
        } else {
            emptySet()
        }
        ui.viewerPendingUserTurns.filter { copy ->
            if (copy.id in landedIds) return@filter false
            if (ui.live != null) return@filter true
            val sig = userTurnTextSignature(copy.blocks)
            sig == null || sig !in landedUserTexts
        }
    }
    val persistedNodes = remember(ui.turns, ui.pendingUserTurns, viewerPending, ui.agent, hideReattachDup) {
        TranscriptTimeline.buildPersisted(ui.turns, ui.pendingUserTurns + viewerPending, ui.agent, hideReattachDup)
    }
    val nodes = remember(persistedNodes, ui.live, ui.agent) {
        TranscriptTimeline.withLive(persistedNodes, ui.live, ui.agent)
    }
    val hasContent = nodes.isNotEmpty()

    var showToc by remember { mutableStateOf(false) }
    var attachmentsExpandedState by rememberSaveable { mutableStateOf(true) }
    // Fullscreen editor survives rotation; the text itself stays in the shared [draft].
    var showFullscreenEditor by rememberSaveable { mutableStateOf(false) }
    // Set when the user jumps from the TOC; drives a 1s highlight flash on the target row.
    var highlightedNodeId by remember { mutableStateOf<String?>(null) }
    // 批v203 D7 (official MessageNav port): one entry per user message across the WHOLE
    // conversation, numbered 1..N like the web's 消息导航. The loaded tail window (120
    // turns) can hold none at all in a tool-heavy session (dell pi session 411: 1745
    // turns, 20 user messages, 19 of them above the window) — those come from the
    // server outline, fingerprint-proven against the window's seam before the
    // positions it names are trusted.
    val above = remember(ui.outline, ui.turnsOffset, ui.windowPrefixHash) {
        val ready = ui.outline as? OutlineState.Ready
        val offset = ui.turnsOffset
        if (ready != null && offset != null) {
            MessageNav.outlinePrefix(ready.outline, offset, ui.windowPrefixHash)
        } else {
            null
        }
    }
    val navEntries = remember(above, ui.turns, ui.pendingUserTurns, viewerPending) {
        MessageNav.entries(above.orEmpty(), ui.turns + ui.pendingUserTurns + viewerPending)
    }
    // 批v203 (D7, official MessageNavSheet): the entry the sheet marks as being read —
    // the last user message at or above the viewport's top, tracked live while the
    // sheet is open (a static viewport keeps it stable). Entries above the window are
    // not rendered yet, so they can never be the one being read.
    val currentTocNodeId by remember(showToc) {
        derivedStateOf {
            if (!showToc) return@derivedStateOf null
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key as? String
                ?: return@derivedStateOf null
            val firstIdx = nodes.indexOfFirst { it.id == first }
            if (firstIdx < 0) return@derivedStateOf null
            navEntries.lastOrNull { e ->
                val idx = nodes.indexOfFirst { it.id == e.turnId }
                idx in 0..firstIdx
            }?.turnId
        }
    }

    // Native stick-to-bottom: auto-follow only while the bottom anchor is in view.
    val isAtBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            last.index >= info.totalItemsCount - 1
        }
    }
    // isAtBottom is vacuously true before the first layout (no visible items), so it alone
    // would arm the older-pages sentinel on frame 1 and fire an unrequested older page —
    // the M1 regression this guard exists to stop. The bottom anchor must be REALLY visible.
    val bottomAnchorVisible by remember {
        derivedStateOf {
            listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key == "__timeline_bottom_anchor__"
        }
    }
    var stick by remember { mutableStateOf(true) }
    // An explicit ask for the bottom (a send, "jump to latest") that holds until the bottom is
    // reached or the user drags: a scroll already under way when it came — a fling, the jump's
    // own animation — mustn't unpin it as it settles short of the end.
    var repin by remember { mutableStateOf(false) }
    // M1 review: the older-pages sentinel must not compose on frame 1 — it sits
    // at index 0, so it would fire one unrequested 120-turn page fetch before
    // the initial pin-to-bottom ever ran. Armed once the first stick scroll has
    // actually landed. Port note: followToEnd reaches the bottom by scrolling, so arm only
    // when stick + bottom anchor laid out + a non-empty transcript — never before the first
    // layout, where isAtBottom is vacuously true on an empty visibleItemsInfo.
    var bottomPinnedOnce by remember { mutableStateOf(false) }
    // Re-evaluate "follow" only when a *user* scroll settles — programmatic scrolls
    // and streamed growth must not flip it (that would race the auto-follow off).
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { inProgress ->
            if (inProgress) return@collect
            val atBottom = isAtBottom
            stick = atBottom || repin
            if (atBottom) repin = false
        }
    }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) repin = false }
    }
    // A freshly sent message always re-pins to the bottom — stopping a fling still under way,
    // which the follow would otherwise wait out.
    LaunchedEffect(ui.pendingUserTurns.lastOrNull()?.id) {
        if (ui.pendingUserTurns.isEmpty()) return@LaunchedEffect
        stick = true
        repin = true
        if (listState.isScrollInProgress) listState.stopScroll()
    }
    // Follow while pinned: whenever the end of the list is out of view and no one is scrolling,
    // scroll to it. Driven by the layout, not by the update that grew it, so a card unfolding,
    // a diagram landing or the keyboard taking room is followed like a streamed word.
    LaunchedEffect(listState) {
        snapshotFlow { stick && listState.canScrollForward && !listState.isScrollInProgress }
            .collect { behind ->
                if (!behind) return@collect
                try {
                    listState.followToEnd()
                } catch (e: CancellationException) {
                    // A drag outranks the follow and interrupts it; only this effect ending
                    // ends the collection.
                    currentCoroutineContext().ensureActive()
                }
            }
    }
    // Arm the older-pages sentinel only AFTER a real pin-to-bottom landed on a non-empty
    // transcript — and after the bottom anchor is actually laid out (bottomAnchorVisible).
    // Kept separate from the follow collection so an already-at-bottom open (follow never had
    // to run) still arms it — the old effect did the same on first nodes.
    LaunchedEffect(stick, bottomAnchorVisible, nodes.isNotEmpty()) {
        if (stick && bottomAnchorVisible && nodes.isNotEmpty()) bottomPinnedOnce = true
    }
    val scrollToId: (String) -> Unit = remember(nodes) {
        { id ->
            val idx = nodes.indexOfFirst { it.id == id }
            if (idx >= 0) {
                stick = false // unpin so the stream doesn't immediately yank us back down
                repin = false
                scope.launch { listState.animateScrollToItem(idx) }
            }
        }
    }
    // TOC jump: scroll to the message, then flash-highlight its row for a second so the
    // target is unmistakable even in a long transcript.
    val jumpToMessage: (String) -> Unit = { id ->
        scrollToId(id)
        highlightedNodeId = id
    }
    LaunchedEffect(highlightedNodeId) {
        if (highlightedNodeId != null) {
            delay(1000)
            highlightedNodeId = null
        }
    }
    // The navigator's jump: scroll once the target row is drawn (after paging, if it had
    // to) and flash-highlight it like a direct jump. Not consumed until found — the
    // effect re-runs as nodes grow, so a jump whose rows are still materializing isn't
    // dropped.
    LaunchedEffect(ui.scrollToTurn, nodes.size) {
        val target = ui.scrollToTurn ?: return@LaunchedEffect
        val idx = nodes.indexOfFirst { it.id == target.turnId }
        if (idx < 0) return@LaunchedEffect
        stick = false
        repin = false
        scope.launch { listState.animateScrollToItem(idx) }
        highlightedNodeId = target.turnId
        viewModel.consumeScrollToTurn()
    }

    val title = when {
        ui.isNew -> stringResource(R.string.session_new_task)
        else -> ui.summary?.trimmedTitle ?: stringResource(R.string.session_title_fallback)
    }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = colors.textPrimary,
                        )
                    }
                },
                actions = {
                    // Batch v125: jump to the session's project (folder) detail — the
                    // transcript's inline file links only fire for absolute paths, so a
                    // bare filename in AI output has no anchor; this button gets the user
                    // to the workspace file browser in one tap instead.
                    ui.selectedFolderId?.let { folderId ->
                        IconButton(onClick = { onOpenFolder(folderId) }) {
                            Icon(
                                Icons.Rounded.FolderOpen,
                                contentDescription = stringResource(R.string.session_open_folder),
                                tint = colors.textSecondary,
                            )
                        }
                    }
                    // The agent avatar is the options button (mode / config / folder / branch).
                    // 批v188: hidden while loading/errored — ui.agent still holds the
                    // CLAUDE_CODE default then, and the wrong (often disabled) logo
                    // would flash in the top bar exactly like the chip row below.
                    if (!ui.loading && ui.error == null) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .clickable(
                                    onClickLabel = stringResource(R.string.session_agent_options),
                                    role = Role.Button,
                                ) { showOptions = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            AgentAvatar(ui.agent, size = 28.dp)
                        }
                    }
                    if (ui.summary != null) SessionActionsMenu(ui, viewModel, onDeleted = onBack, onHandoff = { showHandoff = true })
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    titleContentColor = colors.textPrimary,
                ),
            )
        },
        bottomBar = {
            Column(Modifier.imePadding()) {
                val screenHeight = LocalConfiguration.current.screenHeightDp.dp
                // 批v194 M3: the MindFS artifacts strip — a pure function over the
                // persisted turns (zero storage, zero server), so a doc the agent
                // just wrote sits one tap above the composer. D2: every file type
                // is collected, default expand at ≤3 rows, 「仅文档」 chip filters.
                val artifacts = remember(ui.turns, ui.folderPath) {
                    SessionArtifacts.derive(ui.turns, ui.folderPath)
                }
                if (artifacts.isNotEmpty()) {
                    SessionArtifactsCard(
                        artifacts = artifacts,
                        sessionKey = ui.externalId,
                        availableBodyHeight = screenHeight * 0.25f,
                        defaultExpanded = artifactsDefaultExpanded,
                        onOpen = { artifact ->
                            if (isOpenWithMediaType(artifact.name)) {
                                viewModel.openPathExternally(artifact.path)
                            } else {
                                viewModel.openPathPreview(artifact.path)
                            }
                        },
                        onCopyPath = { viewModel.copyArtifactPath(it.path) },
                        // fengx.81: html 产物行尾 ⋮ 菜单直达浏览器。
                        onOpenInBrowser = { viewModel.openDocPreviewInBrowser(it.path) },
                    )
                }
                // 批v160: the interactive cards live in a bounded, scrollable strip —
                // a tall card (expanded raw JSON, long plan, several questions) can
                // no longer push its option row off-screen under the IME (the
                // "only one button visible" report). The composer below stays pinned;
                // the strip scrolls instead of clipping.
                if (ui.pendingPermission != null || ui.pendingQuestion != null || ui.pendingPlanApproval != null) {
                    val stripMax = if (artifacts.isNotEmpty()) screenHeight * 0.35f else screenHeight * 0.60f
                    // Fullscreen plan reading (M7): the strip's 300/320dp cap is
                    // fine for options but crushes a long plan — the cards' header
                    // expand button swaps in PlanFullscreenDialog, read-only.
                    var fullscreenPlan by remember { mutableStateOf<FullscreenPlanUi?>(null) }
                    val permFallbackTitle = stringResource(R.string.perm_request_title)
                    val planApprovalTitle = stringResource(R.string.plan_approval_title)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = stripMax)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        ui.pendingPermission?.let { p ->
                            PermissionRequestCard(
                                parsed = p.parsed,
                                options = p.options,
                                onRespond = viewModel::respondPermission,
                                onExpandFullscreen = p.parsed.planMarkdown
                                    ?.takeIf { p.parsed.isPlan && it.isNotBlank() }
                                    ?.let { md -> { fullscreenPlan = FullscreenPlanUi(p.parsed.title.ifBlank { permFallbackTitle }, md) } },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        ui.pendingQuestion?.let { q ->
                            AskQuestionCard(
                                questions = q.questions,
                                onSubmit = viewModel::answerQuestion,
                                onSkip = viewModel::dismissQuestion,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                        ui.pendingPlanApproval?.let { p ->
                            PlanApprovalCard(
                                planMarkdown = p.planMarkdown,
                                onAnswer = viewModel::answerPlanApproval,
                                onExpandFullscreen = p.planMarkdown.trim()
                                    .takeIf { it.isNotBlank() }
                                    ?.let { md -> { fullscreenPlan = FullscreenPlanUi(planApprovalTitle, md) } },
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    fullscreenPlan?.let { plan ->
                        PlanFullscreenDialog(
                            title = plan.title,
                            markdown = plan.markdown,
                            onDismiss = { fullscreenPlan = null },
                        )
                    }
                }
                // Keep the last shown message so the exit animation has content to fade.
                var lastNotice by remember { mutableStateOf("") }
                LaunchedEffect(ui.notice) { ui.notice?.let { lastNotice = it } }
                AnimatedVisibility(
                    visible = ui.notice != null,
                    enter = expandVertically(tween(220)) + fadeIn(tween(220)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(180)),
                ) {
                    NoticeBanner(lastNotice, onDismiss = viewModel::dismissNotice)
                }
                val attachmentsExpandedValue = attachmentsExpandedState
                AnimatedVisibility(visible = attachmentsExpandedValue && ui.attachments.isNotEmpty()) {
                    AttachmentStrip(ui.attachments, onRemove = viewModel::removeAttachment)
                }
                AnimatedVisibility(visible = attachmentsExpandedValue && ui.fileAttachments.isNotEmpty()) {
                    FileAttachmentStrip(ui.fileAttachments, onRemove = viewModel::removeFileAttachment)
                }
                QueuedDraftsBar(
                    queue = ui.queue,
                    onInsert = viewModel::insertQueuedNow,
                    onEdit = viewModel::dequeueForEdit,
                    onDelete = viewModel::removeQueued,
                    canInsert = ui.steeringAvailable,
                    paused = ui.queuePaused,
                    onResume = viewModel::resumeQueue,
                )
                // Mid-turn steering notes sent while the turn runs — including ones
                // another client submitted. Hidden with the turn: notes are turn-scoped
                // and the next user message clears them server-side. A note already
                // drawn inline in the reply (native steering, [LiveSegment.Steer]) is
                // dropped from the strip so it shows once, in the conversation flow.
                val steeredInline = ui.live?.segments.orEmpty()
                    .mapNotNullTo(HashSet()) { (it as? LiveSegment.Steer)?.noteId }
                val stripNotes = ui.steeredNotes.filterNot { it.id in steeredInline }
                // BOTH conditions, neither redundant (official): noteTurnOpen is the
                // narrow server-confirmed window; isInFlight is the broad backstop for
                // turn-end paths that clear only that flag.
                if (stripNotes.isNotEmpty() && ui.noteTurnOpen && ui.isInFlight) {
                    SteeredNotesStrip(stripNotes)
                }
                ComposeBar(
                    text = draft,
                    onTextChange = {
                        draft = it
                        viewModel.saveDraft(it)
                    },
                    onSend = {
                        // 批v200 (R6 🟡6): clear only on an ACCEPTED send — a
                        // rejection (too-large, fork busy) must not leave the
                        // composer empty holding no copy of the text.
                        if (viewModel.send(draft)) draft = ""
                    },
                    isInFlight = ui.isInFlight,
                    onStop = viewModel::cancel,
                    onQueue = {
                        viewModel.enqueueDraft(draft)
                        draft = ""
                    },
                    // 官方 v1.3.0 同款 mid-run ⚡: the draft goes straight to the running
                    // turn as a steering note — no queue row, the strip above the composer
                    // tracks its delivery. Cleared only once the server has it AND the
                    // field still holds what was sent: a refusal (or an edit made while
                    // it was on the wire) leaves the text exactly where the user can see.
                    // Gate mirrors official: channel + the server-confirmed turn window
                    // (`user_message` … turn end) + the optimistic in-flight backstop.
                    onSendNote = if (ui.steeringAvailable && ui.noteTurnOpen && ui.isInFlight) {
                        {
                            val sent = draft
                            scope.launch {
                                if (viewModel.sendSteerNote(sent).await() && draft == sent) draft = ""
                            }
                        }
                    } else {
                        null
                    },
                    noteLandsInstantly = ui.steeringInstant,
                    sendingNote = ui.sendingNote,
                    onPlus = { showInsert = true },
                    onAttach = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onCamera = cameraCapture,
                    onMention = { showAgentMention = true },
                    onTocClick = if (navEntries.isNotEmpty() || ((ui.turnsOffset ?: 0) > 0 && ui.outlineSupported)) {
                        {
                            viewModel.loadOutline()
                            showToc = true
                        }
                    } else null,
                    onExpandClick = { showFullscreenEditor = true },
                    canSendOverride = ui.attachments.isNotEmpty() || ui.fileAttachments.isNotEmpty(),
                    sendBlocked = ui.forking,
                    statusBar = {
                        Column {
                            SessionStatusRow(ui = ui)
                            AttachmentToggleRow(
                                expanded = attachmentsExpandedValue,
                                hasAttachments = ui.attachments.isNotEmpty() || ui.fileAttachments.isNotEmpty(),
                                onToggle = { attachmentsExpandedState = !attachmentsExpandedValue },
                            )
                        }
                    },
                    contextBar = {
                        SessionContextChips(
                            ui = ui,
                            viewModel = viewModel,
                            servers = servers,
                            onOpenManageProjects = onOpenManageProjects,
                            onManageServers = onManageServers,
                            onOpenOptions = { showOptions = true },
                            onOpenContextUsage = { showContextUsage = true },
                            onOpenSessionDetails = { showSessionDetails = true },
                            onOpenPlanProgress = { showPlanProgress = true },
                        )
                    },
                    commandSuggestions = ui.availableCommands,
                    onPickCommand = { command ->
                        // Insert rather than send: the user reviews the command before firing,
                        // and a command that takes arguments keeps the cursor after the space.
                        val next = "/" + command.name.removePrefix("/") + " "
                        draft = next
                        viewModel.saveDraft(next)
                    },
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                ui.loading && !hasContent ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        LoadingView(message = stringResource(R.string.common_loading))
                    }

                ui.error != null && !hasContent ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        InlineError(
                            icon = Icons.Rounded.Forum,
                            title = stringResource(R.string.session_load_failed),
                            message = ui.error!!,
                            onRetry = { viewModel.load() },
                            retryLabel = stringResource(R.string.common_retry),
                        )
                    }

                !hasContent ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        EmptyState(
                            icon = Icons.Rounded.Forum,
                            title = if (ui.isNew) {
                                stringResource(R.string.session_new_task)
                            } else {
                                stringResource(R.string.session_empty_title)
                            },
                            message = stringResource(R.string.session_empty_message),
                        )
                    }

                else -> {
                    // The footer's context line: the session's live context-window
                    // occupancy (server `usage_update` → sessionStats), kept out of the
                    // timeline so it stays a pure renderer.
                    val sessionContext = remember(ui.sessionStats, ui.summary?.model) {
                        resolveContextWindowUsage(ui.sessionStats, ui.summary?.model).let {
                            SessionContextUsage(
                                usedTokens = it.usedTokens?.toLong(),
                                maxTokens = it.maxTokens?.toLong(),
                                percent = it.percent,
                            )
                        }
                    }
                    CompositionLocalProvider(
                        LocalTimelineScroll provides scrollToId,
                        LocalSessionContext provides sessionContext,
                        LocalShareAssistantEnabled provides viewModel.shareAssistantEnabled.collectAsStateWithLifecycle().value,
                        LocalPathOpener provides viewModel::openPathPreview,
                    ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                    ) {
                        // M1 reverse-infinite-scroll: composing this row (the user
                        // scrolled the window's top into view) fires the next older
                        // page; the VM single-flights and re-fires per offset, so
                        // holding the top keeps paging. Legacy servers (no window)
                        // never show it. The trigger stays unarmed until the initial
                        // pin-to-bottom has landed — on frame 1 this row composes at
                        // index 0, and firing then would fetch one unrequested page
                        // on every open (fleet M1 review).
                        if (ui.canLoadOlder) {
                            item(key = "__timeline_older__") {
                                LaunchedEffect(ui.turnsOffset, bottomPinnedOnce) {
                                    if (bottomPinnedOnce) viewModel.loadOlderTurns()
                                }
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (ui.loadingOlder) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    }
                                }
                            }
                        }
                        items(nodes, key = { it.id }, contentType = { it.contentTypeKey }) { node ->
                            // TOC-jump flash: the target row's background tweens up to a
                            // soft accent wash and back (keyed by node id so recycled rows
                            // never inherit a stale highlight).
                            val flashTarget = node.id == highlightedNodeId
                            val flashColor by animateColorAsState(
                                targetValue = if (flashTarget) colors.accent.copy(alpha = 0.14f) else Color.Transparent,
                                animationSpec = tween(if (flashTarget) 120 else 500),
                                label = "toc-flash-${node.id}",
                            )
                            Box(
                                Modifier
                                    // No item animation: every change lands at once. A fade blinked
                                    // a re-keyed row (live → saved, a pending prompt → the saved one)
                                    // out and back, left a removed row over its successor, and after
                                    // any index snap faded every row on screen in anew (followToEnd).
                                    .background(flashColor),
                            ) {
                                TimelineRow(
                                    marker = node.marker,
                                    connectTop = node.connectTop,
                                    connectBottom = node.connectBottom,
                                    startsGroup = node.startsGroup,
                                    rail = node.rail,
                                ) {
                                    NodeBody(
                                        node,
                                        // Fork entry rides the footer of every completed
                                        // assistant group; null hides it for non-Codex agents
                                        // and while a turn is in flight.
                                        onForkFromTurn = if (ui.forkSupported && !ui.isInFlight && !ui.forking) {
                                            viewModel::forkFromTurn
                                        } else null,
                                    )
                                }
                            }
                        }
                        item(key = "__timeline_bottom_anchor__") { Spacer(Modifier.height(1.dp)) }
                    }
                    }
                }
            }
            // Floating "jump to latest" — overlaid bottom-center OVER the transcript rather
            // than sitting in the composer stack, where its full-width row pushed the bottom
            // of the transcript up under a band. Shown only while scrolled up.
            AnimatedVisibility(
                visible = hasContent && !isAtBottom && !stick,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(150)),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
            ) {
                JumpToLatestButton {
                    stick = true
                    repin = true
                    scope.launch { listState.animateScrollToItem(nodes.size + if (ui.canLoadOlder) 1 else 0) }
                }
            }
        }
    }

    if (showToc) MessageTocSheet(
        entries = navEntries,
        numbered = !ui.canLoadOlder || above != null,
        outline = ui.outline,
        hasEarlier = ui.canLoadOlder && ui.outlineSupported,
        currentTurnId = currentTocNodeId,
        running = ui.isInFlight,
        onRetryEarlier = viewModel::loadOutline,
        onPick = { entry ->
            showToc = false
            viewModel.revealTurn(entry.turnId, entry.turnIndex)
        },
        onDismiss = { showToc = false },
    )
    ui.docPreview?.let { preview ->
        DocPreviewDialog(
            state = preview,
            onDismiss = viewModel::dismissDocPreview,
            shareMode = docShareMode,
            onShareModePicked = viewModel::setDocShareMode,
            // 批v201 (Bug B): binary kinds get real escape hatches — open-with
            // streams the workspace file to cache and hands it to Android; share
            // sends the actual bytes (the text preview content is garbage for PDF/DOC).
            onOpenExternally = { viewModel.openDocPreviewExternally(preview.path) },
            onShareFile = { viewModel.shareDocPreviewFile(preview.path) },
            // fengx.81: HTML 的打开方式弹卡（浏览器/文本/文件 + 记住选择）。
            htmlOpenMode = htmlOpenMode,
            onHtmlOpenModePicked = viewModel::setHtmlOpenMode,
            onOpenInBrowser = { viewModel.openDocPreviewInBrowser(preview.path) },
        )
    }
    if (showFullscreenEditor) FullscreenTextEditorDialog(
        text = draft,
        onTextChange = {
            draft = it
            viewModel.saveDraft(it)
        },
        onDismiss = { showFullscreenEditor = false },
        label = stringResource(R.string.compose_edit_fullscreen),
        onSend = {
            // 批v200 (R6 🟡6): same accepted-only clear as the compact composer.
            if (viewModel.send(draft)) {
                showFullscreenEditor = false
                draft = ""
            }
        },
        // Parity with the compact composer: no send while a turn is in flight or
        // a fork is being created (the dialog used to take these as separate flags).
        sendEnabled = (draft.isNotBlank() || ui.attachments.isNotEmpty()) && !ui.isInFlight && !ui.forking,
    )
}

/** Bottom sheet listing every user message in order, numbered across the whole
 *  conversation; tapping one takes the transcript there — paging the history in first
 *  for one above what's loaded — and flash-highlights the row. The message currently in
 *  view is marked (accent row wash + filled chip) and the sheet opens on it.
 *  批v203 (D7, official MessageNav port): rows above the loaded tail window come from
 *  the outline; while that's unproven the numbers would start in the wrong place, so
 *  rows show bullets and an "earlier messages" row stands in (spinner, or retry after a
 *  failed read). Fork keeps its right-corner entry, image-only fallback and the
 *  content-bound height official's sheet lacks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageTocSheet(
    entries: List<MessageNavEntry>,
    /** Ordinals are trusted: nothing sits above the loaded window, or the outline proved it. */
    numbered: Boolean,
    outline: OutlineState,
    /** Older history exists that the outline would add. */
    hasEarlier: Boolean,
    currentTurnId: String?,
    running: Boolean,
    onRetryEarlier: () -> Unit,
    onPick: (MessageNavEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = CodegTheme.colors
    val listState = rememberLazyListState()
    val earlierRow = hasEarlier && outline !is OutlineState.Ready
    LaunchedEffect(currentTurnId, entries.size, earlierRow) {
        // Open on the message being read (official behavior).
        val idx = entries.indexOfFirst { it.turnId == currentTurnId }.takeIf { it >= 0 } ?: entries.lastIndex
        if (idx > 0) listState.scrollToItem(idx + if (earlierRow) 1 else 0)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.session_toc_open),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            if (numbered) {
                Text(
                    stringResource(R.string.session_toc_total, entries.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textTertiary,
                )
            }
        }
        LazyColumn(
            // Content-bound height: a 2-entry TOC shouldn't stretch into a full-height sheet.
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).sheetContentScrollLock(),
            state = listState,
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            if (earlierRow) {
                item(key = "earlier") {
                    when (outline) {
                        OutlineState.Failed -> Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onRetryEarlier)
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                stringResource(R.string.session_toc_load_earlier),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.accent,
                            )
                        }
                        else -> Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                color = colors.accent,
                                strokeWidth = 1.5.dp,
                            )
                            Text(
                                stringResource(R.string.session_toc_loading_earlier),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary,
                            )
                        }
                    }
                }
            }
            items(entries, key = { it.turnId }) { entry ->
                val current = entry.turnId == currentTurnId
                val last = entry === entries.last()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (current) colors.accent.copy(alpha = 0.1f) else Color.Transparent)
                        .clickable { onPick(entry) }
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        if (numbered) "${entry.ordinal}" else "•",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (current) colors.onAccent else colors.textSecondary,
                        modifier = Modifier
                            .widthIn(min = 24.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (current) colors.accent else colors.surfaceStroke)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                    Text(
                        entry.label ?: stringResource(R.string.session_toc_image),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (entry.label != null) colors.textPrimary else colors.textTertiary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (running && last) stringResource(R.string.session_toc_running) else RelativeTime.compact(entry.sentAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (running && last) colors.accent else colors.textTertiary,
                    )
                }
            }
        }
    }
}

/** A circular "jump to latest" affordance, floated above the composer when scrolled up. */
@Composable
private fun JumpToLatestButton(onClick: () -> Unit) {
    val colors = CodegTheme.colors
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(colors.bgElevated.copy(alpha = 0.96f))
            .border(0.5.dp, colors.surfaceStroke, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.ArrowDownward,
            contentDescription = stringResource(R.string.session_jump_to_latest),
            tint = colors.accent,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun SessionStatusRow(ui: SessionDetailUiState) {
    val colors = CodegTheme.colors
    AnimatedVisibility(
        visible = ui.isInFlight,
        enter = fadeIn(tween(160)),
        exit = fadeOut(tween(160)),
    ) {
        // A 1s ticker drives the elapsed clock; it only exists while the row is visible,
        // so an idle session costs nothing.
        var now by remember { mutableStateOf(System.currentTimeMillis()) }
        LaunchedEffect(ui.runStartedAt, ui.isInFlight) {
            while (ui.isInFlight) {
                now = System.currentTimeMillis()
                delay(1000)
            }
        }
        val startedAt = ui.runStartedAt
        val elapsed = startedAt?.let {
            val parts = elapsedParts(now - it)
            when {
                parts.hours > 0 -> stringResource(
                    R.string.elapsed_hours_minutes,
                    parts.hours.toInt(),
                    parts.minutes.toInt(),
                )
                parts.minutes > 0 -> stringResource(
                    R.string.elapsed_minutes_seconds,
                    parts.minutes.toInt(),
                    parts.seconds.toInt(),
                )
                else -> stringResource(R.string.elapsed_seconds, parts.seconds.toInt())
            }
        }
        // The running model, from the session's config options — agents without a
        // model selector contribute nothing (never a fabricated name).
        val modelLabel = remember(ui.configOptions) { currentModelLabel(ui.configOptions) }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LivePulse(dotSize = 7.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = buildString {
                    append(stringResource(R.string.session_status_generating))
                    modelLabel?.let { append(" · ").append(it) }
                },
                fontSize = 12.sp,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            if (elapsed != null) {
                Text(elapsed, fontSize = 12.sp, color = colors.textTertiary)
            }
        }
    }
}

@Composable
private fun NoticeBanner(message: String, onDismiss: () -> Unit) {
    val colors = CodegTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.danger.copy(alpha = 0.14f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message,
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDismiss) {
            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_dismiss), tint = colors.textSecondary)
        }
    }
}

/** One-tap collapse for the staged image and file strips above the composer. */
@Composable
private fun AttachmentToggleRow(
    expanded: Boolean,
    hasAttachments: Boolean,
    onToggle: () -> Unit,
) {
    val colors = CodegTheme.colors
    AnimatedVisibility(visible = hasAttachments) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 10.dp, vertical = 2.dp),
        ) {
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = colors.textTertiary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                stringResource(
                    if (expanded) R.string.attachments_collapse else R.string.attachments_expand,
                ),
                fontSize = 11.sp,
                color = colors.textTertiary,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
    }
}

/** A horizontal strip of staged document attachments (name + size chips), each removable. */
@Composable
private fun FileAttachmentStrip(files: List<FileAttachment>, onRemove: (String) -> Unit) {
    val colors = CodegTheme.colors
    LazyRow(
        Modifier.fillMaxWidth().background(colors.bgElevated.copy(alpha = 0.92f)).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(files, key = { it.id }) { f ->
            Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.codeSurface)
                    .border(0.5.dp, colors.surfaceStroke, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.InsertDriveFile,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Column {
                    Text(f.name, fontSize = 13.sp, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
                    Text(
                        if (f.isInline) stringResource(R.string.file_attach_inline) else formatBytes(f.size),
                        fontSize = 11.sp,
                        color = colors.textTertiary,
                    )
                }
                Box(
                    Modifier.size(18.dp).clip(RoundedCornerShape(50)).background(colors.bg.copy(alpha = 0.7f)).clickable { onRemove(f.id) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_remove), tint = colors.textPrimary, modifier = Modifier.size(12.dp)) }
            }
        }
    }
}

/** Compact human-readable byte size for the file chips. */
private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000f)
    bytes >= 1_000 -> "${bytes / 1_000} KB"
    else -> "$bytes B"
}

/**
 * The steering notes sent into the running turn, listed just above the composer.
 * Read-only — a note can't be edited or withdrawn once the server has it. What each
 * row really carries is whether the note has *reached* the agent: delivery here is
 * cooperative (on the pull channel the agent picks notes up when it next checks), so
 * "sent" and "received" are different states, and only the second one can still
 * change the turn.
 */
@Composable
private fun SteeredNotesStrip(notes: List<FeedbackNote>) {
    val colors = CodegTheme.colors
    val scroll = rememberScrollState()
    // Past ~four rows the strip is capped and the newest note lands below the fold — where
    // the user would never see the note they just sent, nor its "received" flip. Follow the
    // tail on every append.
    LaunchedEffect(notes.size) { scroll.animateScrollTo(scroll.maxValue) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.bgElevated.copy(alpha = 0.92f))
            // A long turn can collect more notes than the composer should give up room for.
            .heightIn(max = 104.dp)
            .verticalScroll(scroll)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        notes.forEach { note ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.codeSurface)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Decorative: the trailing label already states the status in words, and
                // announcing it twice is worse than not at all.
                Icon(
                    imageVector = if (note.isDelivered) Icons.Rounded.Check else Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = if (note.isDelivered) colors.accent else colors.textTertiary,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    note.text,
                    fontSize = 12.sp,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(if (note.isDelivered) R.string.feedback_read else R.string.feedback_waiting),
                    fontSize = 11.sp,
                    color = colors.textTertiary,
                )
            }
        }
    }
}

/** A horizontal strip of pending image attachments, each removable.
 *  批v155 段3: tapping a thumbnail opens the fullscreen viewer across all
 *  images in the strip. */
@Composable
private fun AttachmentStrip(attachments: List<Attachment>, onRemove: (String) -> Unit) {
    val colors = CodegTheme.colors
    // rememberSaveable: rotation no longer closes the viewer (R2D#4).
    var viewerIndex by rememberSaveable { mutableStateOf<Int?>(null) }
    LazyRow(
        Modifier.fillMaxWidth().background(colors.bgElevated.copy(alpha = 0.92f)).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(attachments, key = { it.id }) { att ->
            // Decode off the main thread (batch v130): up to 10 base64 + bitmap decodes
            // inline in composition froze the first frame of the composer strip.
            val bitmap by produceState<ImageBitmap?>(null, att.id) {
                value = withContext(Dispatchers.Default) {
                    runCatching {
                        val bytes = android.util.Base64.decode(att.base64, android.util.Base64.DEFAULT)
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }.getOrNull()
                }
            }
            Box(Modifier.size(60.dp)) {
                val bmp = bitmap
            if (bmp != null) {
                    Image(bmp, contentDescription = stringResource(R.string.sessiondetail_attachment), contentScale = ContentScale.Crop, modifier = Modifier.size(60.dp).clip(RoundedCornerShape(10.dp)).clickable { viewerIndex = attachments.indexOfFirst { it.id == att.id }.takeIf { idx -> idx >= 0 } })
                } else {
                    Box(Modifier.size(60.dp).clip(RoundedCornerShape(10.dp)).background(colors.codeSurface))
                }
                Box(
                    Modifier.align(Alignment.TopEnd).padding(2.dp).size(18.dp).clip(RoundedCornerShape(50)).background(colors.bg.copy(alpha = 0.7f)).clickable { onRemove(att.id) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.common_remove), tint = colors.textPrimary, modifier = Modifier.size(12.dp)) }
            }
        }
    }
    viewerIndex?.let { idx ->
        ImageViewerDialog(
            images = attachments.map { ImageViewerSource.Base64(it.base64) },
            initialIndex = idx,
            onDismiss = { viewerIndex = null },
        )
    }
}

/**
 * The composer's context chips (① in the batch-v106 plan): device · folder · agent,
 * always visible so a new-task screen answers "where / what am I talking to" without a
 * trip to the top-right avatar. On a draft the folder and agent chips are tappable
 * pickers wired to the existing [SessionDetailViewModel.selectFolder]/[selectAgent].
 * Order (batch v122): the two "doors" — 会话信息 then the "⋯" options sheet — lead the
 * passive context; the agent avatar row opens a draft (live sessions show no agent
 * chip; the header avatar already names the agent). Everything the chips don't show
 * (branch, mode/config, full descriptions) stays in AgentOptionsSheet — the top-right
 * avatar remains the untouched fallback entry point.
 */
@Composable
private fun SessionContextChips(
    ui: SessionDetailUiState,
    viewModel: SessionDetailViewModel,
    servers: List<ServerProfile>,
    onOpenManageProjects: () -> Unit,
    /** 批v178: the device sheet's 管理设备 entry (hoisted from the shell). */
    onManageServers: () -> Unit,
    onOpenOptions: () -> Unit,
    onOpenContextUsage: () -> Unit,
    onOpenSessionDetails: () -> Unit,
    onOpenPlanProgress: () -> Unit,
) {
    val colors = CodegTheme.colors
    val editable = ui.isDraftEditable && !ui.isInFlight
    val agentDescription = stringResource(R.string.compose_ctx_agent)
    // 批v150：文件夹选择从锚定菜单换成统一 OptionListSheet（大列表可搜索）。
    var folderSheet by rememberSaveable { mutableStateOf(false) }
    // 批v154：设备切换（草稿专用）与「添加到项目」。
    var deviceSheet by rememberSaveable { mutableStateOf(false) }
    var projectSheet by rememberSaveable { mutableStateOf(false) }
    val projects by viewModel.sessionProjects.collectAsStateWithLifecycle()
    val projectMembers by viewModel.projectMembers.collectAsStateWithLifecycle()
    // 批v179: the sheet's grid/order prefs (persisted through this VM).
    val addToProjectPrefs by viewModel.addToProjectPrefs.collectAsStateWithLifecycle()

    LazyRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Agent picker — drafts only (it's the pick that starts the session). A live
        // session gets NO agent label chip: the header's avatar (top bar, also the
        // options entry) already identifies the agent, and a read-only name card
        // here spent row space without doing anything.
        if (editable && ui.availableAgents.isNotEmpty()) {
            item(key = "ctx-agent") {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.codeSurface)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        // One semantic control: "Agent — pick from these avatars".
                        .semantics { contentDescription = agentDescription },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ui.availableAgents.forEach { agent ->
                        val selected = agent == ui.agent
                        Box(
                            Modifier
                                .then(
                                    if (selected) Modifier.border(
                                        1.5.dp,
                                        AgentVisuals.accent(agent),
                                        CircleShape,
                                    ) else Modifier,
                                )
                                .clip(CircleShape)
                                .clickable { viewModel.selectAgent(agent) },
                        ) {
                            AgentAvatar(agent, size = 24.dp, modifier = Modifier.alpha(if (selected) 1f else 0.55f))
                        }
                    }
                }
            }
        } else if (!ui.loading && ui.error == null && !ui.isNew) {
            // Restored in v123 (v122 had dropped it with the options move): a live
            // session's row-leading agent label — the CLI logo before 会话信息.
            // 批v188: hidden while the session is still loading (or failed) — the
            // UiState's agent field defaults to CLAUDE_CODE and only becomes the
            // session's real agent once conversationDetail returns, so rendering
            // the label during that window flashed a wrong (often disabled) agent.
            // 批v188 审查P2-2: also gated to live sessions — a draft with no
            // availableAgents has no real agent to show either (same fallback risk).
            item(key = "ctx-agent-label") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AgentAvatar(ui.agent, size = 20.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        ui.agent.shortName,
                        fontSize = 11.sp,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
        // Context-window gauge (the web client's above-composer popup trigger).
        if (ui.sessionStats != null) {
            item(key = "ctx-usage") {
                ContextChip(
                    icon = Icons.Rounded.DataUsage,
                    label = stringResource(
                        R.string.context_usage_chip,
                        resolveContextWindowUsage(ui.sessionStats, ui.summary?.model)
                            .percent?.let(::formatPercent) ?: "—",
                    ),
                    contentDescription = stringResource(R.string.context_usage_title),
                    enabled = true,
                    onClick = onOpenContextUsage,
                )
            }
        }
        // Live plan progress (the web sidebar's stage card): "计划 x/y" while the running
        // turn has a plan. Gated on isInFlight so a failed turn's residual live state can't
        // leave the chip hanging after the round trip is over.
        val planEntries = ui.live?.livePlan.orEmpty()
        if (ui.isInFlight && planEntries.isNotEmpty()) {
            item(key = "ctx-plan") {
                ContextChip(
                    icon = Icons.Rounded.Checklist,
                    label = stringResource(
                        R.string.plan_progress_chip,
                        planEntries.count { it.normalizedStatus == PlanEntry.Status.COMPLETED },
                        planEntries.size,
                    ),
                    contentDescription = stringResource(R.string.plan_progress_title),
                    enabled = true,
                    onClick = onOpenPlanProgress,
                )
            }
        }
        // Session handoff card: working dir, CLI id, JSON export, reconnect.
        item(key = "ctx-session-info") {
            ContextChip(
                icon = Icons.Rounded.Info,
                label = stringResource(R.string.session_info_chip),
                contentDescription = stringResource(R.string.session_info_chip),
                enabled = true,
                onClick = onOpenSessionDetails,
            )
        }
        // Overflow chip → the full options sheet (mode/config/branch + the same
        // pickers). v133 (owner call): the draft's folder switcher moved up right
        // after this — model and folder are the two picks a new session needs,
        // so they lead the row together.
        item(key = "ctx-more") {
            ContextChip(
                icon = Icons.Rounded.MoreHoriz,
                label = null,
                contentDescription = stringResource(R.string.session_agent_options),
                enabled = true,
                onClick = onOpenOptions,
            )
        }
        // Folder chip: dropdown of the draft's available folders — placed right
        // after the options chip (v133 owner call: 新建会话时模型/目录都顺手可切).
        if (ui.folderName != null || editable) {
            item(key = "ctx-folder") {
                if (editable) {
                    ContextChip(
                        icon = Icons.Rounded.Folder,
                        label = ui.folderName ?: stringResource(R.string.agentopts_choose_folder),
                        contentDescription = stringResource(R.string.compose_ctx_folder),
                        enabled = ui.availableFolders.isNotEmpty(),
                        onClick = { folderSheet = true },
                    )
                } else {
                    ContextChip(
                        icon = Icons.Rounded.Folder,
                        label = ui.folderName ?: "—",
                        contentDescription = stringResource(R.string.compose_ctx_folder),
                        enabled = false,
                    )
                }
            }
        }
        // 添加到项目 (批v154): the same sheet the session list's long-press opens,
        // here in the composer — picks queue on the draft and land on creation;
        // a live session writes through immediately.
        item(key = "ctx-project") {
            ContextChip(
                icon = Icons.Rounded.FolderSpecial,
                label = projectChipLabel(ui.projectIds, projects),
                contentDescription = stringResource(R.string.compose_ctx_project),
                enabled = true,
                onClick = { projectSheet = true },
            )
        }
        // Device chip (批v154): a DRAFT can still move — the launch device used to be
        // baked into the composer, so every new task was born wherever its session
        // list lived. Once the conversation exists the id is server-local and the
        // chip goes read-only.
        if (ui.serverName != null) {
            item(key = "ctx-device") {
                ContextChip(
                    icon = Icons.Rounded.Dns,
                    label = ui.serverName,
                    contentDescription = stringResource(R.string.compose_ctx_device),
                    enabled = ui.isNew && ui.isDraftEditable && servers.size > 1,
                    onClick = { deviceSheet = true },
                )
            }
        }
        // Branch chip: shows the resolved branch; tapping opens the full sheet (which
        // hosts the worktree-aware branch picker — too heavy for a dropdown).
        if (ui.currentBranch != null) {
            item(key = "ctx-branch") {
                ContextChip(
                    icon = Icons.AutoMirrored.Rounded.AltRoute,
                    label = ui.currentBranch,
                    contentDescription = stringResource(R.string.agentopts_branch),
                    enabled = true,
                    onClick = onOpenOptions,
                )
            }
        }
    }

    // 批v150：与共享派发表单同款的项目选择 sheet——可搜索、路径作 note、高亮当前值。
    if (folderSheet) {
        OptionListSheet(
            title = stringResource(R.string.agentopts_choose_folder),
            options = ui.availableFolders.map { PickerOption(id = it.id.toString(), label = it.name, note = it.path) },
            selectedId = ui.selectedFolderId?.toString(),
            onSelect = { opt -> ui.availableFolders.firstOrNull { it.id.toString() == opt.id }?.let(viewModel::selectFolder) },
            onDismiss = { folderSheet = false },
        )
    }

    if (deviceSheet) {
        // Same visual language as the new-task form's device chips; the current
        // device is checked and tapping another moves the draft there.
        OptionListSheet(
            title = stringResource(R.string.session_switch_device),
            options = servers.map {
                PickerOption(
                    id = it.id,
                    label = it.name,
                    note = if (it.id == ui.serverId) stringResource(R.string.compose_ctx_device) else null,
                )
            },
            selectedId = ui.serverId,
            onSelect = { opt -> viewModel.selectDevice(opt.id) },
            onDismiss = { deviceSheet = false },
            // 批v178: the list comes from the local profiles store — a device
            // added elsewhere shows up after sync; manage strays here.
            footer = {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { deviceSheet = false; onManageServers() }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Rounded.Settings,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        stringResource(R.string.session_manage_devices),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textSecondary,
                    )
                }
            },
        )
    }

    if (projectSheet) {
        // A draft has no id yet, so membership only queues locally; created
        // sessions write straight through to the project store.
        AddToProjectSheet(
            targetTitle = ui.summary?.trimmedTitle ?: stringResource(R.string.session_new_task),
            projects = projects,
            memberOf = ui.projectIds,
            memberCount = { p -> projectMembers[p.id].orEmpty().size },
            columns = addToProjectPrefs.columns,
            sort = addToProjectPrefs.sort,
            onColumnsChange = viewModel::setAddToProjectColumns,
            onSortChange = viewModel::setAddToProjectSort,
            onToggle = viewModel::toggleDraftProject,
            onCreate = { name, onCreated -> viewModel.createDraftProject(name, onCreated) },
            onManage = {
                projectSheet = false
                onOpenManageProjects()
            },
            onDismiss = { projectSheet = false },
        )
    }
}

/** Chip label: the project's name when unambiguous, else a count. */
@Composable
private fun projectChipLabel(ids: Set<String>, projects: List<SessionProject>): String {
    val names = projects.filter { it.id in ids }.map { it.name }
    return when {
        names.isEmpty() -> stringResource(R.string.compose_ctx_project)
        names.size == 1 -> names.first()
        else -> names.first() + " +" + (names.size - 1)
    }
}

/**
 * One pill in the context row. Disabled = read-only context (device, a live session's
 * locked folder); enabled = opens a picker. Long labels ellipsize rather than wrap —
 * the row scrolls horizontally.
 */
@Composable
private fun ContextChip(
    icon: ImageVector,
    label: String?,
    contentDescription: String,
    enabled: Boolean,
    onClick: (() -> Unit)? = null,
) {
    val colors = CodegTheme.colors
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(colors.codeSurface)
            .then(if (enabled && onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .alpha(if (enabled) 1f else 0.7f),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = if (enabled) colors.accent else colors.textTertiary,
            modifier = Modifier.size(13.dp),
        )
        if (!label.isNullOrBlank()) {
            Text(
                label,
                fontSize = 11.sp,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 130.dp),
            )
        }
    }
}
