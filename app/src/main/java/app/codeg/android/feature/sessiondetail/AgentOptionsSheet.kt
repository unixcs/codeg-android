package app.codeg.android.feature.sessiondetail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AltRoute
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codeg.android.R
import app.codeg.android.core.designsystem.component.AgentAvatar
import app.codeg.android.core.designsystem.component.AgentVisuals
import app.codeg.android.core.designsystem.component.OptionListSheet
import app.codeg.android.core.designsystem.component.PickerOption
import app.codeg.android.core.designsystem.component.CodegTextField
import app.codeg.android.core.designsystem.component.sheetContentScrollLock
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.model.AgentType
import app.codeg.android.core.model.FolderDetail
import app.codeg.android.core.model.GitBranchList
import app.codeg.android.core.model.SessionConfigOption
import app.codeg.android.core.model.SessionConfigSelectOption
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class SheetPage { Main, Branch }

/** A flattened config-option value rendered as a compact chip or segment. */
internal data class ConfigOptionChoice(
    val value: String,
    val label: String,
    val description: String?,
    val selected: Boolean,
)

/** Flatten server config groups into the values the compact selector can apply. */
internal fun flattenChoiceValues(option: SessionConfigOption): List<SessionConfigSelectOption> =
    if (option.kind.groups.isNotEmpty()) option.kind.groups.flatMap { it.options } else option.kind.options

/** The `applying` key for the mode selector (config options key by their own id). Keying by
 *  the logical selector — not the specific value — lets us lock every row of that selector
 *  while one apply is in flight, so a late-returning apply can't clobber a newer pick. */
private const val MODE_APPLY = "mode"

/**
 * The agent options sheet. For a new-session draft it hosts an **Agent picker**
 * and a switchable **Workspace** (folder + branch); for an existing session the
 * folder is read-only and only the branch is switchable. Below that sit the
 * agent's Mode / Config selectors. The branch picker is an in-sheet page swap
 * (back via the system back gesture). Mirrors iOS `AgentOptionsButton`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentOptionsSheet(
    viewModel: SessionDetailViewModel,
    onOpenSession: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val modelColumns by viewModel.agentOptionsModelColumns.collectAsStateWithLifecycle()
    val configColumns by viewModel.agentOptionsConfigColumns.collectAsStateWithLifecycle()
    val colors = CodegTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(SheetPage.Main) }

    var loading by remember { mutableStateOf(true) }
    var data by remember { mutableStateOf(AgentOptionsData()) }
    var currentMode by remember { mutableStateOf<String?>(null) }
    var currentValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // One-line notice under the selectors. [noteStamp] re-arms the auto-dismiss for a
    // REPEATED identical failure (same string, new attempt); a stale apply must not
    // write here at all — see the epoch/seq guards on the pick handlers.
    var noteText by remember { mutableStateOf<String?>(null) }
    var noteStamp by remember { mutableStateOf(0L) }
    // Which selector the visible notice belongs to. A success for another selector must
    // not retract a failure the user still needs to read; only the owner clears it.
    var noteKey by remember { mutableStateOf<String?>(null) }
    // Keyed by the LOGICAL selector ("mode" / config-option id), as a set — several config
    // options can be applying at once, and each must clear only its own lock (iOS Set<String>).
    var applying by remember { mutableStateOf<Set<String>>(emptySet()) }
    // A reload while an apply is in flight invalidates that apply's completion: the rows
    // now belong to another context (draft agent/folder switch), so neither the value nor
    // the note may be written into it. [applySeq] additionally lets only the LATEST
    // attempt own the notice, so a slow earlier failure can't resurrect a cleared message.
    var applyEpoch by remember { mutableStateOf(0L) }
    var applySeq by remember { mutableStateOf(0L) }
    // Latest attempt per LOGICAL selector. A global seq alone suppresses a late failure of
    // selector A whenever the user picked selector B afterwards — the pick then reverts
    // with no explanation. Gating notices per selector keeps "the pick I just made failed"
    // attached to that pick.
    val applySeqByKey = remember { mutableMapOf<String, Long>() }
    // 批v211: the in-flight post-pick re-probe. A newer model pick cancels the older
    // probe's adoption (its Job); the store-level probe itself still completes and
    // warms the cache — only the UI write is discarded.
    var reprobeJob by remember { mutableStateOf<Job?>(null) }
    val applyFailedNote = stringResource(R.string.agentopts_apply_failed)
    val applyBusyNote = stringResource(R.string.agentopts_apply_busy)
    fun applyConfig(option: SessionConfigOption, valueId: String) {
        val key = option.id
        val previous = currentValues[key]
        currentValues = currentValues + (key to valueId)
        applying = applying + key
        noteText = null
        noteKey = null
        val epoch = applyEpoch
        val seq = ++applySeq
        applySeqByKey[key] = seq
        scope.launch {
            val outcome = viewModel.applyConfig(key, valueId)
            if (epoch != applyEpoch) return@launch
            val latest = applySeqByKey[key] == seq
            if (latest) applying = applying - key
            when (outcome) {
                is OptionApplyOutcome.Applied -> if (latest) {
                    currentValues = currentValues + (key to outcome.value)
                    if (noteKey == key) {
                        noteText = null
                        noteKey = null
                    }
                    // 批v211: a model pick can change OTHER options' choices (CodeBuddy's
                    // per-model thought_level list: glm-5.3-flash → low/high/max, hy4std
                    // → high/enabled). Re-probe and swap the rows in: a live session is
                    // served from its authoritative snapshot, a draft from a per-model
                    // catalog probe. Silent on failure: the old rows stay usable
                    // (DispatchForm 批v166 policy).
                    val modelOptionId = data.configOptions.firstOrNull {
                        it.id == "model" || it.category == "model" || it.name.equals("Model", ignoreCase = true)
                    }?.id
                    if (key == modelOptionId) {
                        reprobeJob?.cancel()
                        val probeSeq = applySeq
                        reprobeJob = viewModel.refreshAgentOptions(force = false) { fresh ->
                            // Only the latest pick owns the rows: the pick above bumped
                            // applySeq, so a superseded probe's late result is dropped
                            // instead of resurrecting an older model's effort list.
                            if (applySeq != probeSeq) return@refreshAgentOptions
                            data = fresh
                            // Adopt the per-model resolution without clobbering in-flight
                            // applies. Keep the just-picked model only if the fresh catalog
                            // still offers it — a dropped model must not linger selected.
                            val stillOffered = fresh.configOptions.firstOrNull {
                                it.id == "model" || it.category == "model" || it.name.equals("Model", ignoreCase = true)
                            }?.let { opt -> flattenChoiceValues(opt).any { it.value == outcome.value } } ?: true
                            currentValues = fresh.initialConfig +
                                currentValues.filterKeys { it in applying || (it == key && stillOffered) }
                        }
                    }
                }
                OptionApplyOutcome.Busy -> if (latest) {
                    currentValues = if (previous != null) currentValues + (key to previous) else currentValues - key
                    noteText = applyBusyNote
                    noteKey = key
                    noteStamp += 1
                }
                OptionApplyOutcome.Failed -> if (latest) {
                    currentValues = if (previous != null) currentValues + (key to previous) else currentValues - key
                    noteText = applyFailedNote
                    noteKey = key
                    noteStamp += 1
                }
            }
        }
    }
    // Every notice self-clears: a failure two taps ago must not linger over a pick that
    // has since applied (the reported "switched fine but still warned" symptom).
    LaunchedEffect(noteStamp) {
        if (noteText == null) return@LaunchedEffect
        delay(4_000)
        noteText = null
        noteKey = null
    }

    // Reload the agent's options whenever the (draft) agent or folder changes, then
    // revalidate. A cached catalog (see SessionDetailViewModel) makes the initial
    // resolve near-instant; the refresh re-probes in the background and swaps in
    // fresh rows. First open for this agent+workspace still blocks on the spinner —
    // the probe spawns a real agent CLI server-side — but the common reopen case
    // (close sheet → reopen) renders immediately from cache instead of spinning.
    LaunchedEffect(ui.agent, ui.selectedFolderId) {
        loading = true
        // New context: invalidate every completion still in flight (it belongs to the old
        // rows) and drop any notice it left behind.
        applyEpoch += 1
        applySeq += 1
        applySeqByKey.clear()
        noteText = null
        noteKey = null
        // Clear any in-flight apply lock: a switch cancels the old-context options connect, which
        // cancels the awaiting apply before it can release its own lock. Resetting here (the switch
        // is the trigger) keeps the new agent's rows tappable.
        applying = emptySet()
        data = viewModel.loadAgentOptions()
        currentMode = data.initialModeId
        currentValues = data.initialConfig
        loading = false
        // Stale-while-revalidate: the sheet is showing last-known options; re-probe
        // (this also re-seeds the VM cache for the next open) and adopt the fresh
        // resolution. The probe runs in viewModelScope — awaiting it here only ties this
        // effect's lifetime to it (a context switch cancels the awaiter, not the probe);
        // adoption stays safe because the VM skips the callback when its context moved on,
        // and the seq guard below keeps a pre-pick selection from visually undoing a pick
        // that was made while the probe was in flight.
        val seqAtLoad = applySeq
        viewModel.refreshAgentOptions { fresh ->
            // Same seq contract as the post-pick re-probe: a pick while this
            // revalidate was in flight bumped applySeq — the pick's own re-probe
            // owns the rows now, adopting this stale-seed result would roll the
            // effort list back to the pre-pick model (批v211 review P1).
            if (applySeq != seqAtLoad) return@refreshAgentOptions
            data = fresh
            currentMode = fresh.initialModeId
            currentValues = fresh.initialConfig
        }.join()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.bgElevated,
        // Disable the sheet's own back-to-dismiss so our handler can route back:
        // the branch page returns to the main page, the main page dismisses.
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
    ) {
        BackHandler { if (page == SheetPage.Branch) page = SheetPage.Main else onDismiss() }
        when (page) {
            SheetPage.Branch -> BranchPickerContent(
                viewModel = viewModel,
                onBack = { page = SheetPage.Main },
                onOpenSession = { folderId -> onDismiss(); onOpenSession(folderId) },
            )

            SheetPage.Main -> {
                // An empty config option must not suppress Mode (the server can
                // advertise a placeholder while its catalog is loading).
                val modelOption = data.configOptions.firstOrNull {
                    it.id == "model" || it.category == "model" || it.name.equals("Model", ignoreCase = true)
                }?.takeIf { flattenChoiceValues(it).isNotEmpty() }
                val configSections = data.configOptions.filter { option ->
                    option != modelOption && flattenChoiceValues(option).isNotEmpty()
                }
                val hasConfig = modelOption != null || configSections.isNotEmpty()
                val showModes = data.modes?.availableModes?.isNotEmpty() == true && !hasConfig
                // Keyed to the context: a query typed for Codex must not hide
                // CodeBuddy's models after a switch.
                var modelQuery by rememberSaveable(ui.agent.wire, ui.selectedFolderId) {
                    mutableStateOf("")
                }
                // The notice is pinned to the bottom of the sheet, OUTSIDE the scroll
                // container: with a long selector list it used to sit above the fold, so
                // a failed pick on a row further down produced a warning the user never
                // saw. Two lines fit "…please check the network and retry" without
                // ellipsizing it (one line cut the message off mid-sentence).
                // 批v151 全锁 + 固定头：锁挂在 Box（盖住滚动区与 notice），标题行
                // 挪出滚动区作拖拽关闭把手；滚动体吃掉双向剩余拖拽。
                Box(Modifier.fillMaxWidth().heightIn(max = 560.dp).sheetContentScrollLock()) {
                    Column(Modifier.fillMaxWidth()) {
                        Text(
                            stringResource(if (ui.isDraftEditable) R.string.agentopts_new_session_title else R.string.agentopts_title),
                            fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
                            modifier = Modifier
                                .padding(horizontal = 16.dp)
                                .padding(top = 14.dp),
                        )
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp)
                                .padding(bottom = if (noteText != null) 48.dp else 28.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {

                        if (ui.isDraftEditable) AgentPickerSection(ui.availableAgents, ui.agent) { viewModel.selectAgent(it) }

                        if (ui.folderPath != null) {
                            WorkspaceSection(
                                ui = ui,
                                onSelectFolder = { viewModel.selectFolder(it) },
                                onOpenBranch = { page = SheetPage.Branch },
                            )
                        }

                        if (ui.isInFlight) {
                            Text(stringResource(R.string.agentopts_busy), fontSize = 12.sp, color = colors.textTertiary)
                        }

                        if (!loading && modelOption != null) {
                            val query = modelQuery.trim()
                            CompactOptionSection(
                                title = stringResource(R.string.agentopts_model),
                                option = modelOption,
                                currentValue = currentValues[modelOption.id],
                                busy = modelOption.id in applying,
                                locked = ui.isInFlight,
                                query = modelQuery,
                                onQueryChange = { modelQuery = it },
                                onClearQuery = { modelQuery = "" },
                                noMatchText = stringResource(R.string.agentopts_no_matching_model, query),
                                activeLabel = activeModelLabel(modelOption, currentValues[modelOption.id]),
                                showSearch = true,
                                modelColumns = modelColumns,
                            ) { valueId ->
                                applyConfig(modelOption, valueId)
                            }
                        }

                        when {
                            loading -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = colors.accent)
                            }
                            showModes -> {
                                Text(stringResource(R.string.agentopts_mode), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.textTertiary)
                                val modeApplying = MODE_APPLY in applying
                                val modes = data.modes!!.availableModes
                                // Lock every mode chip while a mode apply is in flight; also while a
                                // turn is running (options can't change mid-response — and an apply
                                // that failed then could null the live turn's connection). Spinner on
                                // the optimistically-selected chip.
                                CompactChoiceGrid(
                                    choices = modes.map { mode ->
                                        ConfigOptionChoice(
                                            value = mode.id,
                                            label = mode.name.ifEmpty { mode.id },
                                            description = mode.description,
                                            selected = currentMode == mode.id,
                                        )
                                    },
                                    busy = modeApplying,
                                    locked = ui.isInFlight,
                                    requestedColumns = configColumns,
                                ) { modeId ->
                                    val mode = modes.firstOrNull { it.id == modeId }
                                    if (mode != null) {
                                        // Move the checkmark instantly (iOS parity); the apply runs in the
                                        // background and reverts to the previous pick only on real failure.
                                        val previous = currentMode
                                        currentMode = mode.id
                                        applying = applying + MODE_APPLY
                                        noteText = null
                                        noteKey = null
                                        val epoch = applyEpoch
                                        val seq = ++applySeq
                                        applySeqByKey[MODE_APPLY] = seq
                                        scope.launch {
                                            val outcome = viewModel.applyMode(mode.id)
                                            // The sheet reloaded for another context while this ran. A
                                            // newer pick for THIS selector also owns the row now: its
                                            // own completion moves the value and releases the lock.
                                            if (epoch != applyEpoch) return@launch
                                            val latest = applySeqByKey[MODE_APPLY] == seq
                                            if (latest) applying = applying - MODE_APPLY
                                            when (outcome) {
                                                // Adopt the reconciled/normalized value.
                                                is OptionApplyOutcome.Applied -> if (latest) {
                                                    currentMode = outcome.value
                                                    // Retire only this selector's own stale notice.
                                                    if (noteKey == MODE_APPLY) {
                                                        noteText = null
                                                        noteKey = null
                                                    }
                                                }
                                                OptionApplyOutcome.Busy -> if (latest) {
                                                    currentMode = previous
                                                    noteText = applyBusyNote
                                                    noteKey = MODE_APPLY
                                                    noteStamp += 1
                                                }
                                                OptionApplyOutcome.Failed -> if (latest) {
                                                    currentMode = previous
                                                    noteText = applyFailedNote
                                                    noteKey = MODE_APPLY
                                                    noteStamp += 1
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            hasConfig -> configSections.forEach { option ->
                                ConfigOptionSection(
                                    option = option,
                                    currentValue = currentValues[option.id],
                                    optionApplying = option.id in applying,
                                    locked = ui.isInFlight,
                                    requestedColumns = configColumns,
                                ) { valueId ->
                                    applyConfig(option, valueId)
                                }
                            }
                            else -> Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.agentopts_no_options), fontSize = 13.sp, color = colors.textTertiary)
                            }
                        }
                        }
                    }
                    noteText?.let { message ->
                        Text(
                            message,
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(colors.bgElevated.copy(alpha = 0.96f))
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            fontSize = 12.sp,
                            color = colors.textTertiary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

// region Agent picker (draft only)

@Composable
private fun AgentPickerSection(agents: List<AgentType>, selected: AgentType, onSelect: (AgentType) -> Unit) {
    val colors = CodegTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.agentopts_agent_section), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.textTertiary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(agents, key = { it.wire }) { agent ->
                val isSelected = agent == selected
                Column(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelect(agent) }
                        .padding(vertical = 6.dp, horizontal = 6.dp)
                        .width(64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                        if (isSelected) {
                            Box(Modifier.size(54.dp).clip(CircleShape).border(2.dp, AgentVisuals.accent(agent), CircleShape))
                        }
                        AgentAvatar(agent, size = 46.dp, modifier = Modifier.alpha(if (isSelected) 1f else 0.75f))
                    }
                    Text(
                        agent.shortName,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// endregion

// region Workspace (folder + branch)

@Composable
private fun WorkspaceSection(
    ui: SessionDetailUiState,
    onSelectFolder: (FolderDetail) -> Unit,
    onOpenBranch: () -> Unit,
) {
    val colors = CodegTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.agentopts_workspace), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.textTertiary)
        OptionGroup {
            if (ui.isDraftEditable) FolderMenuRow(ui, onSelectFolder) else FolderReadOnlyRow(ui)
            GroupDivider()
            BranchRow(ui.currentBranch, isBusy = ui.isInFlight, onClick = onOpenBranch)
        }
    }
}

@Composable
private fun FolderMenuRow(ui: SessionDetailUiState, onSelectFolder: (FolderDetail) -> Unit) {
    val colors = CodegTheme.colors
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    // 批v150：锚定菜单换成统一 OptionListSheet——可搜索、路径作 note。
    Row(
        Modifier.fillMaxWidth().clickable { sheetOpen = true }.padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.Folder, null, tint = colors.accent, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(ui.folderName ?: stringResource(R.string.agentopts_choose_folder), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ui.folderPath?.let { PathLine(it) }
        }
        Icon(Icons.Rounded.UnfoldMore, null, tint = colors.textTertiary, modifier = Modifier.size(16.dp))
    }
    if (sheetOpen) {
        OptionListSheet(
            title = stringResource(R.string.agentopts_choose_folder),
            options = ui.availableFolders.map { PickerOption(id = it.id.toString(), label = it.name, note = it.path) },
            selectedId = ui.selectedFolderId?.toString(),
            onSelect = { opt -> ui.availableFolders.firstOrNull { it.id.toString() == opt.id }?.let(onSelectFolder) },
            onDismiss = { sheetOpen = false },
        )
    }
}

@Composable
private fun FolderReadOnlyRow(ui: SessionDetailUiState) {
    val colors = CodegTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.Folder, null, tint = colors.textTertiary, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(ui.folderName ?: "—", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ui.folderPath?.let { PathLine(it) }
        }
        Icon(Icons.Rounded.Lock, contentDescription = stringResource(R.string.agentopts_folder_readonly), tint = colors.textTertiary, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun BranchRow(current: String?, isBusy: Boolean, onClick: () -> Unit) {
    val colors = CodegTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = !isBusy) { onClick() }
            .alpha(if (isBusy) 0.5f else 1f)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.AutoMirrored.Rounded.AltRoute, null, tint = if (isBusy) colors.textTertiary else colors.accent, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(stringResource(R.string.agentopts_branch), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
            Text(
                current ?: stringResource(R.string.agentopts_select_branch),
                fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.textTertiary, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun PathLine(path: String) {
    Text(path, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = CodegTheme.colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

// endregion

// region Branch picker page

@Composable
private fun BranchPickerContent(
    viewModel: SessionDetailViewModel,
    onBack: () -> Unit,
    onOpenSession: (Int) -> Unit,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val colors = CodegTheme.colors
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var list by remember { mutableStateOf<GitBranchList?>(null) }
    var query by remember { mutableStateOf("") }
    var switching by remember { mutableStateOf<String?>(null) }
    var showNew by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    val isBusy = ui.isInFlight
    val current = ui.currentBranch

    LaunchedEffect(Unit) {
        list = viewModel.loadBranches()
        loading = false
    }

    fun pick(display: String, target: String, isRemote: Boolean) {
        if (switching != null) return
        switching = display
        scope.launch {
            val outcome = viewModel.switchBranch(target, isRemote)
            switching = null
            when (outcome) {
                BranchSwitchOutcome.Noop, BranchSwitchOutcome.SwitchedInPlace -> onBack()
                is BranchSwitchOutcome.OpenSession -> onOpenSession(outcome.folderId)
                BranchSwitchOutcome.Failed -> Unit // notice surfaced; stay on the page
            }
        }
    }

    val worktree = list?.worktreeBranches?.toSet() ?: emptySet()
    val locals = list?.local.orEmpty().filter { it.matches(query) }
    val remotes = list?.remote.orEmpty().filterNot { it.endsWith("/HEAD") }.filter { it.matches(query) }

    // 批v151 全锁 + 固定头：返回+标题行固定作拖拽关闭把手，分支列表进滚动体。
    Column(
        Modifier
            .fillMaxWidth()
            .sheetContentScrollLock()
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = colors.textPrimary)
            }
            Text(stringResource(R.string.agentopts_branch), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
        }
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 600.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ui.notice?.let { msg -> item("err") { Text(msg, fontSize = 12.sp, color = colors.danger) } }
            item("search") {
                CodegTextField(query, { query = it }, label = stringResource(R.string.branch_filter), mono = true)
            }
            item("new") {
                NewBranchInline(
                    show = showNew, name = newName, current = current, creating = creating,
                    onShow = { showNew = true }, onName = { newName = it },
                    onCancel = { showNew = false; newName = "" },
                    onCreate = {
                        creating = true
                        scope.launch {
                            val ok = viewModel.createBranch(newName, current)
                            creating = false
                            if (ok) onBack()
                        }
                    },
                )
            }

            if (loading) {
                item("loading") {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = colors.accent, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.branch_loading), fontSize = 12.sp, color = colors.textSecondary)
                    }
                }
            } else if (locals.isEmpty() && remotes.isEmpty()) {
                item("empty") { Text(stringResource(R.string.branch_none), fontSize = 12.sp, color = colors.textSecondary, modifier = Modifier.padding(start = 4.dp)) }
            } else {
                if (locals.isNotEmpty()) {
                    item("lh") { BranchSectionLabel(stringResource(R.string.branch_local)) }
                    items(locals, key = { "l-$it" }) { name ->
                        val occupied = worktree.contains(name) && name != current
                        BranchRowItem(display = name, target = name, isRemote = false, occupied = occupied, isCurrent = name == current, switching = switching == name, enabled = switching == null) {
                            pick(name, name, false)
                        }
                    }
                }
                if (remotes.isNotEmpty()) {
                    item("rh") { BranchSectionLabel(stringResource(R.string.branch_remote)) }
                    items(remotes, key = { "r-$it" }) { name ->
                        val target = name.substringAfter('/', name)
                        val occupied = worktree.contains(target) && target != current
                        BranchRowItem(display = name, target = target, isRemote = true, occupied = occupied, isCurrent = target == current, switching = switching == name, enabled = switching == null) {
                            pick(name, target, true)
                        }
                    }
                }
            }
        }
    }
}

private fun String.matches(query: String): Boolean {
    val q = query.trim().lowercase()
    return q.isEmpty() || lowercase().contains(q)
}

@Composable
private fun NewBranchInline(
    show: Boolean,
    name: String,
    current: String?,
    creating: Boolean,
    onShow: () -> Unit,
    onName: (String) -> Unit,
    onCancel: () -> Unit,
    onCreate: () -> Unit,
) {
    val colors = CodegTheme.colors
    if (!show) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onShow() }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Add, null, tint = colors.accent, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.branch_new_branch), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { CodegTextField(name, onName, label = stringResource(R.string.branch_new_branch), mono = true) }
                FilledIconButton(
                    onClick = onCreate,
                    enabled = name.isNotBlank() && !creating,
                    modifier = Modifier.size(48.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.accent.copy(alpha = 0.16f), contentColor = colors.accent),
                ) {
                    if (creating) CircularProgressIndicator(color = colors.accent, modifier = Modifier.size(18.dp))
                    else Icon(Icons.Rounded.Check, stringResource(R.string.branch_create_branch))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                current?.let { Text(stringResource(R.string.branch_from, it), fontSize = 11.sp, color = colors.textTertiary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis) } ?: Box(Modifier.weight(1f))
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel), color = colors.textSecondary) }
            }
        }
    }
}

@Composable
private fun BranchRowItem(
    display: String,
    target: String,
    isRemote: Boolean,
    occupied: Boolean,
    isCurrent: Boolean,
    switching: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = CodegTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled && !occupied && !isCurrent) { onClick() }
            .alpha(if (occupied) 0.5f else 1f)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.AutoMirrored.Rounded.AltRoute, null, tint = if (occupied) colors.textTertiary else colors.accent, modifier = Modifier.size(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(display, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (occupied) Text(stringResource(R.string.branch_occupied), fontSize = 11.sp, color = colors.textTertiary)
        }
        when {
            switching -> CircularProgressIndicator(color = colors.accent, modifier = Modifier.size(16.dp))
            isCurrent -> Icon(Icons.Rounded.Check, null, tint = colors.accent, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun BranchSectionLabel(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CodegTheme.colors.textTertiary, modifier = Modifier.padding(top = 6.dp, start = 4.dp, bottom = 2.dp))
}

// endregion

// region Mode / config selectors (shared)

internal fun SessionConfigOption.toChoices(currentValue: String?): List<ConfigOptionChoice> =
    flattenChoiceValues(this).map { option ->
        ConfigOptionChoice(
            value = option.value,
            label = option.name.ifEmpty { option.value },
            description = option.description,
            selected = option.value == currentValue,
        )
    }

@Composable
private fun CompactOptionSection(
    title: String,
    option: SessionConfigOption,
    currentValue: String?,
    busy: Boolean,
    locked: Boolean,
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    onClearQuery: () -> Unit = {},
    noMatchText: String? = null,
    activeLabel: String? = null,
    showSearch: Boolean = false,
    modelColumns: Int = 1,
    onSelect: (String) -> Unit,
) {
    val colors = CodegTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.textTertiary)
            activeLabel?.let {
                Text(
                    stringResource(R.string.agentopts_active_model, it),
                    modifier = Modifier.weight(1f),
                    fontSize = 11.sp,
                    color = colors.textSecondary,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showSearch) {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource(R.string.agentopts_search_model), color = colors.textTertiary) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = colors.textSecondary) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = onClearQuery) {
                            Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.search_clear), tint = colors.textSecondary)
                        }
                    }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = colors.codeSurface,
                    unfocusedContainerColor = colors.codeSurface,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = colors.accent,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val allChoices = option.toChoices(currentValue)
        val groups = filterModelGroups(modelGroups(option), query)
        val choicesById = allChoices.associateBy { it.value }
        val visibleGroups = groups.mapNotNull { group ->
            val options = group.options.filter { raw -> choicesById.containsKey(raw.value) }
            if (options.isEmpty()) null else group.copy(options = options)
        }
        val selectedGroup = visibleGroups.firstOrNull { group ->
            group.options.any { choicesById[it.value]?.selected == true }
        }
        val truncated = query.isEmpty() && visibleGroups.size > MAX_VISIBLE_MODEL_GROUPS
        val flattenedGroups = if (truncated) {
            val head = visibleGroups.take(MAX_VISIBLE_MODEL_GROUPS)
            // The picked row must stay visible: a cap that drops the current
            // provider leaves the user with no check mark anywhere in the list.
            if (selectedGroup != null && selectedGroup !in head) {
                head.dropLast(1) + selectedGroup
            } else {
                head
            }
        } else {
            visibleGroups
        }
        val visibleChoices = flattenedGroups.flatMap { group -> group.options }.mapNotNull { raw ->
            choicesById[raw.value]
        }
        if (visibleChoices.isEmpty()) {
            if (!noMatchText.isNullOrEmpty()) Text(noMatchText, fontSize = 12.sp, color = colors.textSecondary)
            return@Column
        }
        renderModelChoiceGroups(flattenedGroups, visibleChoices, busy, locked, modelColumns, onSelect)
        if (truncated) {
            Text(
                stringResource(R.string.agentopts_more_models_hint),
                fontSize = 11.sp,
                color = colors.textTertiary,
            )
        }
    }
}

private const val MAX_VISIBLE_MODEL_GROUPS = 24


@Composable
private fun ConfigOptionSection(
    option: SessionConfigOption,
    currentValue: String?,
    optionApplying: Boolean,
    locked: Boolean,
    requestedColumns: Int,
    onSelect: (String) -> Unit,
) {
    val colors = CodegTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(option.name.uppercase().ifEmpty { option.id.uppercase() }, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.textTertiary)
        val choices = option.toChoices(currentValue)
        CompactChoiceGrid(
            choices = choices,
            busy = optionApplying,
            locked = locked,
            requestedColumns = requestedColumns,
        ) { onSelect(it) }
    }
}

@Composable
private fun OptionGroup(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CodegTheme.colors.bg.copy(alpha = 0.4f))) { content() }
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(modifier = Modifier.padding(start = 14.dp), thickness = Dp.Hairline, color = CodegTheme.colors.textPrimary.copy(alpha = 0.06f))
}

@Composable
private fun CompactChoiceGrid(
    choices: List<ConfigOptionChoice>,
    busy: Boolean,
    locked: Boolean,
    requestedColumns: Int,
    onSelect: (String) -> Unit,
) {
    val effectiveColumns = requestedConfigColumns(choices, requestedColumns)
    if (effectiveColumns == 1) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            choices.forEach { choice ->
                CompactChoiceChip(
                    title = choice.label,
                    isSelected = choice.selected,
                    busy = busy && choice.selected,
                    enabled = !busy && !locked,
                    columns = 1,
                    onClick = { onSelect(choice.value) },
                )
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            gridRows(choices, effectiveColumns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { choice ->
                        Box(Modifier.weight(1f)) {
                            CompactChoiceChip(
                                title = choice.label,
                                isSelected = choice.selected,
                                busy = busy && choice.selected,
                                enabled = !busy && !locked,
                                columns = effectiveColumns,
                                onClick = { onSelect(choice.value) },
                            )
                        }
                    }
                    repeat(effectiveColumns - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun CompactChoiceChip(
    title: String,
    isSelected: Boolean,
    busy: Boolean,
    enabled: Boolean,
    columns: Int,
    onClick: () -> Unit,
) {
    val colors = CodegTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (isSelected) colors.selectedBg else colors.textPrimary.copy(alpha = 0.055f))
            .border(1.dp, if (isSelected) colors.selectedBorder else colors.hairline, shape)
            .clickable(enabled = enabled) { onClick() }
            .semantics { selected = isSelected }
            .alpha(if (enabled) 1f else 0.55f)
            .padding(horizontal = if (columns == 1) 12.dp else 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            title,
            modifier = Modifier.weight(1f),
            fontSize = if (columns == 1) 13.sp else 12.sp,
            color = if (isSelected) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (busy) {
            CircularProgressIndicator(color = colors.accent, modifier = Modifier.size(14.dp))
        } else if (isSelected) {
            Icon(Icons.Rounded.Check, null, tint = colors.accent, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun renderModelChoiceGroups(
    groups: List<AgentModelGroup>,
    choices: List<ConfigOptionChoice>,
    busy: Boolean,
    locked: Boolean,
    modelColumns: Int,
    onSelect: (String) -> Unit,
) {
    val choicesById = choices.associateBy { it.value }
    groups.forEach { group ->
        val groupChoices = group.options.mapNotNull { option ->
            choicesById[option.value]?.let { match -> option to match }
        }
        if (groupChoices.isEmpty()) return@forEach
        group.name?.let { header ->
            Text(header, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CodegTheme.colors.textTertiary)
        }
        // A single-model group should not render as a half-width cell just
        // because the global preference is two columns.
        val effectiveColumns = requestedModelColumns(modelColumns)
            .coerceAtMost(groupChoices.size)
        if (effectiveColumns == 1) {
            OptionGroup {
                groupChoices.forEachIndexed { index, pair ->
                    if (index > 0) GroupDivider()
                    val presentation = modelPresentation(pair.first, group)
                    ModelOptionRow(
                        title = presentation.shortLabel,
                        rate = presentation.rate,
                        isSelected = pair.second.selected,
                        busy = busy && pair.second.selected,
                        enabled = !busy && !locked,
                        columns = 1,
                        onClick = { onSelect(pair.second.value) },
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                gridRows(groupChoices, effectiveColumns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { pair ->
                            val presentation = modelPresentation(pair.first, group)
                            Box(Modifier.weight(1f)) {
                                ModelOptionRow(
                                    title = presentation.shortLabel,
                                    rate = presentation.rate,
                                    isSelected = pair.second.selected,
                                    busy = busy && pair.second.selected,
                                    enabled = !busy && !locked,
                                    columns = effectiveColumns,
                                    onClick = { onSelect(pair.second.value) },
                                )
                            }
                        }
                        repeat(effectiveColumns - row.size) { Box(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelOptionRow(
    title: String,
    rate: String?,
    isSelected: Boolean,
    busy: Boolean,
    enabled: Boolean,
    columns: Int,
    onClick: () -> Unit,
) {
    val colors = CodegTheme.colors
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (isSelected) colors.selectedBg else Color.Transparent)
            .clickable(enabled = enabled) { onClick() }
            .semantics { selected = isSelected }
            .alpha(if (enabled) 1f else 0.55f)
            .padding(
                horizontal = if (columns == 1) 14.dp else 9.dp,
                vertical = if (columns == 1) 7.dp else 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            title,
            modifier = Modifier.weight(1f),
            fontSize = if (columns == 1) 14.sp else 13.sp,
            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        rate?.takeIf { it.isNotEmpty() }?.let {
            Text(
                it,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                color = if (isSelected) colors.accent else colors.textTertiary,
                maxLines = 1,
            )
        }
        if (busy) {
            CircularProgressIndicator(color = colors.accent, modifier = Modifier.size(16.dp))
        } else if (isSelected) {
            Icon(Icons.Rounded.CheckCircle, null, tint = colors.accent, modifier = Modifier.size(18.dp))
        }
    }
}

// endregion
