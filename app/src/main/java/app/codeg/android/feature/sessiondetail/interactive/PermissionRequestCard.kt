package app.codeg.android.feature.sessiondetail.interactive

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Assignment
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.codeg.android.R
import app.codeg.android.core.designsystem.component.CodeBlock
import app.codeg.android.core.designsystem.diff.DiffView
import app.codeg.android.core.designsystem.markdown.MarkdownContent
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.model.PermissionOption

/** A tool-permission approval card shown above the composer. Port of iOS `PermissionRequestCard`. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionRequestCard(
    parsed: ParsedPermission,
    options: List<PermissionOption>,
    onRespond: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** The plan branch passes this from the screen (批v160: a long plan is
     *  unreadable under the 300dp strip cap, and the screen has a markdown-only
     *  fullscreen dialog for it). When null — every general permission shape —
     *  the card expands itself in-place instead (fengx.65, below). */
    onExpandFullscreen: (() -> Unit)? = null,
) {
    val colors = CodegTheme.colors
    var submitting by remember(parsed.jsonPreview) { mutableStateOf<String?>(null) }
    // 批v160: the raw tool_call JSON starts as a 2-line summary — the owner reads
    // the question and the options first; the wire payload is noise until asked
    // for (web permission-dialog keeps its raw view behind the same principle).
    var rawExpanded by remember(parsed.jsonPreview) { mutableStateOf(false) }
    // fengx.65 (主人 2026-12-11 反馈): the ask card got fold + fullscreen in
    // fengx.60/.63, but the red-exclamation permission card never did — a long
    // request squeezed under the interactive strip's 35% cap with the body's own
    // 300dp cap and no escape. Same shape as the ask card: collapse to the
    // header row, or swap the whole card into a fullscreen dialog over the SAME
    // submitting state. `remember(jsonPreview)` doubles as the swap guard — a
    // replacement request is a NEW blocking prompt and renders fresh/expanded.
    var collapsed by remember(parsed.jsonPreview) { mutableStateOf(false) }
    var fullscreen by remember(parsed.jsonPreview) { mutableStateOf(false) }
    val respond: (PermissionOption) -> Unit = { option ->
        submitting = option.optionId
        fullscreen = false
        onRespond(option.optionId)
    }
    val accent = colors.accent
    // pi's `ctx.ui.select` riding the permission path is a QUESTION, not an
    // approval — the header drops the permission framing (danger shield,
    // "needs permission" copy, kind badge) and speaks in the ask card's voice
    // instead.
    val isAsk = parsed.isPiSelect

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.bgElevated.copy(alpha = 0.96f))
            .border(0.5.dp, colors.surfaceStroke, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                when {
                    parsed.isPlan -> Icons.AutoMirrored.Rounded.Assignment
                    isAsk -> Icons.Rounded.Forum
                    else -> Icons.Rounded.GppMaybe
                },
                contentDescription = null,
                tint = if (parsed.isPlan || isAsk) accent else colors.danger,
                modifier = Modifier.size(20.dp),
            )
            Column(Modifier.weight(1f)) {
                // The title is agent-authored and unbounded (claude puts the
                // whole shell command here; pi-ask the whole question). One
                // ellipsized line, like the web dialog's `truncate` — a long
                // title must not inflate the card the options have to fit in.
                Text(
                    parsed.title.ifBlank { stringResource(R.string.perm_request_title) },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!collapsed) {
                    Text(
                        when {
                            parsed.isPlan -> stringResource(R.string.perm_plan_subtitle)
                            isAsk -> stringResource(R.string.perm_pi_select_subtitle)
                            else -> stringResource(R.string.perm_permission_subtitle)
                        },
                        fontSize = 12.sp,
                        color = colors.textSecondary,
                    )
                }
            }
            // The kind badge names the PERMISSION kind; "other" (pi's synthetic
            // select) tells the user nothing and only squeezes the title, so the
            // ask path hides it.
            if (!parsed.isPlan && !isAsk) {
                Text(
                    parsed.kind,
                    fontSize = 10.sp,
                    color = colors.textTertiary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(colors.textPrimary.copy(alpha = 0.06f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            // Fullscreen expand (fengx.65, ask-card parity): offered collapsed or
            // not — from the shrunk card it's the direct way to see everything.
            // The plan branch keeps the screen's markdown-only dialog; the general
            // shapes expand in-place (PermissionFullscreenDialog below).
            val expandAction = onExpandFullscreen ?: { fullscreen = true }
            IconButton(onClick = expandAction, modifier = Modifier.size(28.dp)) {
                Icon(
                    Icons.Rounded.OpenInFull,
                    contentDescription = stringResource(R.string.interactive_expand_fullscreen),
                    tint = colors.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
            // Collapse/expand chevron (ask-card parity): expanded shows the down
            // arrow (tap to collapse), collapsed the up arrow (tap to expand).
            IconButton(onClick = { collapsed = !collapsed }, modifier = Modifier.size(28.dp)) {
                Icon(
                    if (collapsed) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(if (collapsed) R.string.perm_expand else R.string.perm_collapse),
                    tint = colors.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // Collapsed (fengx.65) shrinks to the header row — the request stays
        // pending and visible without squeezing the message list.
        if (!collapsed) {
            // Body. The structured shapes (command / diff / plan) render directly;
            // the raw-JSON fallback collapses to two lines until expanded. Whatever
            // shows here scrolls under a fixed cap so the options below can never
            // be pushed off-screen.
            // A pi select renders NO body at all: its choices ARE the option
            // pills below, so the synthetic tool-call JSON
            // (`{toolCallId: "pi-ui-…", rawInput: {method: "select", …}}`) is
            // pure noise — same suppression as the web dialog's `isPiSelect`.
            val scrolls = !parsed.isPiSelect &&
                (rawExpanded || parsed.diffFiles.isNotEmpty() || parsed.planMarkdown != null ||
                    parsed.planEntries.size > 4 || parsed.allowedPrompts.size > 4)
            Column(
                modifier = if (scrolls) Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()) else Modifier,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    parsed.isPiSelect -> {}
                    !parsed.hasStructuredBody -> {
                        if (rawExpanded) {
                            CodeBlock(code = parsed.jsonPreview, language = "json")
                            Text(
                                stringResource(R.string.perm_details_collapse),
                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                                color = accent,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { rawExpanded = false }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        } else {
                            RawJsonSummary(parsed.jsonPreview, onExpand = { rawExpanded = true })
                        }
                    }
                    else -> PermissionBody(parsed)
                }
            }

            // Option buttons — compact pills in a wrapping row (批v160): the old
            // full-width stack could overflow the bottomBar under the IME and leave
            // exactly one option visible.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (option in options) {
                    OptionPill(
                        option = option,
                        submitting = submitting == option.optionId,
                        enabled = submitting == null,
                        onClick = { respond(option) },
                    )
                }
            }
        }
    }

    if (fullscreen) {
        PermissionFullscreenDialog(
            parsed = parsed,
            options = options,
            submitting = submitting,
            onRespond = respond,
            onDismiss = { fullscreen = false },
        )
    }
}

/** Two-line monospace peek at the raw tool_call JSON, with an expand affordance. */
@Composable
private fun RawJsonSummary(jsonPreview: String, onExpand: () -> Unit) {
    val colors = CodegTheme.colors
    val peek = remember(jsonPreview) {
        val lines = jsonPreview.lines().filter { it.isNotBlank() }
        val joined = lines.take(2).joinToString("\n")
        when {
            joined.isEmpty() -> jsonPreview.take(120)
            lines.size > 2 || jsonPreview.length > 160 -> joined + " …"
            else -> joined
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.codeSurface)
            .border(0.5.dp, colors.hairline, RoundedCornerShape(8.dp))
            .clickable(onClick = onExpand)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            peek,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            color = colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Rounded.ExpandMore,
            contentDescription = stringResource(R.string.perm_details_expand),
            tint = colors.textTertiary,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun PermissionBody(parsed: ParsedPermission) {
    val colors = CodegTheme.colors
    parsed.command?.let { cmd ->
        CodeBlock(code = cmd, language = "bash")
        parsed.cwd?.let { Text("cwd: $it", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = colors.textTertiary) }
    }
    if (parsed.diffFiles.isNotEmpty()) DiffView(parsed.diffFiles)
    parsed.planMarkdown?.let { MarkdownContent(it) }
    if (parsed.planEntries.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for (entry in parsed.planEntries) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("•", color = colors.textTertiary, fontSize = 13.sp)
                    Text(entry.text, fontSize = 13.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    if (parsed.allowedPrompts.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (ap in parsed.allowedPrompts) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
                    if (ap.tool.isNotEmpty()) {
                        Text(
                            ap.tool,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.accent.copy(alpha = 0.12f))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    Text(ap.prompt, fontSize = 12.sp, color = colors.textSecondary, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    parsed.modeTarget?.let { Text("→ $it", fontSize = 12.sp, color = colors.textSecondary) }
    if (parsed.url != null || parsed.query != null || (parsed.prompt != null && parsed.command == null)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            parsed.url?.let { Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = colors.textSecondary) }
            parsed.query?.let { Text(it, fontSize = 12.sp, color = colors.textSecondary) }
            if (parsed.command == null) parsed.prompt?.let { Text(it, fontSize = 12.sp, color = colors.textSecondary) }
        }
    }
}

/** Compact pill option (批v160) — reject keeps the outlined treatment. */
@Composable
private fun OptionPill(option: PermissionOption, submitting: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = CodegTheme.colors
    val shape = RoundedCornerShape(20.dp)
    if (option.isReject) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            border = BorderStroke(0.5.dp, colors.surfaceStroke),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary),
        ) {
            if (submitting) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.textPrimary)
            } else {
                Text(option.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    } else {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = shape,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.accent,
                contentColor = colors.onAccent,
                disabledContainerColor = colors.accent.copy(alpha = 0.4f),
                disabledContentColor = colors.onAccent.copy(alpha = 0.8f),
            ),
        ) {
            if (submitting) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.onAccent)
            } else {
                Text(option.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * 全屏查看并作答（fengx.65，主人 2026-12-11 反馈；AskFullscreenDialog 范式）：
 * 交互条被产物卡压到约 35% 屏高、卡体又有 300dp 滚动帽时，长命令/长 diff/长
 * 选项集的底部够不着——右上角 ⤢ 把整张卡搬进全屏 Dialog，完整请求内容与全部
 * 选项一屏可见，并可直接在全屏里作答。与紧凑卡共用同一份 submitting 状态：
 * 提交即收起全屏，转圈交回紧凑卡的按钮。仅非计划类授权卡走这里（计划类沿用
 * 屏上的 markdown 全屏查看弹窗）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PermissionFullscreenDialog(
    parsed: ParsedPermission,
    options: List<PermissionOption>,
    submitting: String?,
    onRespond: (PermissionOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = CodegTheme.colors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = colors.bg) {
            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Icons.Rounded.CloseFullscreen,
                            contentDescription = stringResource(R.string.interactive_collapse_fullscreen),
                            tint = colors.textSecondary,
                        )
                    }
                    Icon(
                        when {
                            parsed.isPlan -> Icons.AutoMirrored.Rounded.Assignment
                            parsed.isPiSelect -> Icons.Rounded.Forum
                            else -> Icons.Rounded.GppMaybe
                        },
                        contentDescription = null,
                        tint = if (parsed.isPlan || parsed.isPiSelect) colors.accent else colors.danger,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            parsed.title.ifBlank { stringResource(R.string.perm_request_title) },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            when {
                                parsed.isPlan -> stringResource(R.string.perm_plan_subtitle)
                                parsed.isPiSelect -> stringResource(R.string.perm_pi_select_subtitle)
                                else -> stringResource(R.string.perm_permission_subtitle)
                            },
                            fontSize = 12.sp,
                            color = colors.textSecondary,
                        )
                    }
                }
                // Full body — no 300dp cap here. Raw-JSON shapes show the whole
                // payload directly: the peek/expand toggle only exists on the
                // compact card, where it saves strip space.
                // fengx.82 (主人 2026-12-23 反馈): fill=false — 内容短时（pi 提问的
                // 正文往往只有一句）列体收缩到内容高，选项紧随正文，不再把一句话
                // 撑满整屏、中间留大片空白；内容长时仍占满剩余空间、选项钉在底部。
                // AskBottomSheet 的 fill=false 同款范式。
                Column(
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        // A pi select has no body to show; the compact card
                        // ellipsizes the question, so the fullscreen escape
                        // shows it IN FULL instead of the synthetic JSON.
                        parsed.isPiSelect -> Text(
                            parsed.title.ifBlank { stringResource(R.string.perm_request_title) },
                            fontSize = 14.sp,
                            color = colors.textPrimary,
                        )
                        parsed.hasStructuredBody -> PermissionBody(parsed)
                        else -> CodeBlock(code = parsed.jsonPreview, language = "json")
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    for (option in options) {
                        OptionPill(
                            option = option,
                            submitting = submitting == option.optionId,
                            enabled = submitting == null,
                            onClick = { onRespond(option) },
                        )
                    }
                }
            }
        }
    }
}
