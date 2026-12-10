package app.codeg.android.feature.sessiondetail.interactive

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloseFullscreen
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.codeg.android.R
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.model.QuestionAnswer
import app.codeg.android.core.model.QuestionAnswerItem
import app.codeg.android.core.model.QuestionSpec

// The "other" marker label. ⚠️ The leading \x01 is part of the wire value the
// server expects — do not "fix" it away.
internal const val OTHER_KEY = "__codeg_other__"

/** A multiple-choice / free-text question card. Port of iOS `AskQuestionCard`. */
@Composable
fun AskQuestionCard(
    questions: List<QuestionSpec>,
    onSubmit: (QuestionAnswer) -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CodegTheme.colors
    val selections = remember(questions) { mutableStateMapOf<String, Set<String>>() }
    val otherText = remember(questions) { mutableStateMapOf<String, String>() }
    var submitting by remember(questions) { mutableStateOf(false) }
    // Panel-presence state (port of web ask-question-card's `collapsed`): shrink
    // the card to its header row so a long set stops squeezing the message list
    // while the question stays pending and visible. `remember(questions)` doubles
    // as the swap guard — a replacement set is a NEW blocking request and must be
    // seen, so it always renders expanded. A failed submit remounts the card (the
    // ViewModel re-seeds pendingQuestion after clearing it), which also
    // re-expands — same outcome as the web card's error-path setCollapsed(false).
    var collapsed by remember(questions) { mutableStateOf(false) }

    // Fullscreen expand (fengx.63): swap the whole card into a fullscreen dialog over
    // the SAME selection state — see AskFullscreenDialog. `remember(questions)` is the
    // same swap guard as `collapsed`: a replacement set renders fresh and expanded.
    var fullscreen by remember(questions) { mutableStateOf(false) }
    val canSubmit = questions.all { isAnswered(it, selections, otherText) } && !submitting

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.bgElevated.copy(alpha = 0.96f))
            .border(0.5.dp, colors.surfaceStroke, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.Forum, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ask_needs_input_title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                if (!collapsed) {
                    Text(stringResource(R.string.ask_needs_input_subtitle), fontSize = 12.sp, color = colors.textSecondary)
                }
            }
            // Fullscreen expand (fengx.63, artifacts-card parity): the bounded strip
            // (35% of the screen once artifacts show) plus the body's own 360dp scroll
            // cap make a long option set unreachable at the bottom — this opens a
            // fullscreen dialog over the same selection state. Offered collapsed or
            // not: from the shrunk card it's the direct way to see everything.
            IconButton(
                onClick = { fullscreen = true },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    Icons.Rounded.OpenInFull,
                    contentDescription = stringResource(R.string.ask_fullscreen),
                    tint = colors.textTertiary,
                    modifier = Modifier.size(16.dp),
                )
            }
            // Collapse/expand chevron (web parity): expanded shows the down arrow
            // (tap to collapse), collapsed shows the up arrow (tap to expand).
            IconButton(
                onClick = { collapsed = !collapsed },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    if (collapsed) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(if (collapsed) R.string.ask_expand else R.string.ask_collapse),
                    tint = colors.textTertiary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (!collapsed) {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                for (q in questions) {
                    QuestionBlock(
                        question = q,
                        showHeader = questions.size > 1,
                        selected = selections[q.id].orEmpty(),
                        otherText = otherText[q.id].orEmpty(),
                        onToggle = { label -> toggleSelection(q, selections, label) },
                        onOtherText = { otherText[q.id] = it },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onSkip, enabled = !submitting) {
                    Text(stringResource(R.string.ask_skip), color = colors.textSecondary)
                }
                Box(Modifier.weight(1f))
                Button(
                    onClick = {
                        submitting = true
                        onSubmit(buildAnswer(questions, selections, otherText))
                    },
                    enabled = canSubmit,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                        disabledContainerColor = colors.accent.copy(alpha = 0.4f),
                        disabledContentColor = colors.onAccent.copy(alpha = 0.8f),
                    ),
                ) {
                    if (submitting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.onAccent)
                    } else {
                        Text(stringResource(R.string.ask_submit), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (fullscreen) {
        AskFullscreenDialog(
            questions = questions,
            selections = selections,
            otherText = otherText,
            submitting = submitting,
            onAnswer = {
                fullscreen = false
                submitting = true
                onSubmit(buildAnswer(questions, selections, otherText))
            },
            onSkip = {
                fullscreen = false
                onSkip()
            },
            onDismiss = { fullscreen = false },
        )
    }
}

@Composable
private fun QuestionBlock(
    question: QuestionSpec,
    showHeader: Boolean,
    selected: Set<String>,
    otherText: String,
    onToggle: (String) -> Unit,
    onOtherText: (String) -> Unit,
) {
    val colors = CodegTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (question.multiSelect) stringResource(R.string.ask_badge_multiple) else stringResource(R.string.ask_badge_single),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textTertiary,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.textPrimary.copy(alpha = 0.06f))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
            if (showHeader && question.header.isNotEmpty()) {
                Text(question.header, fontSize = 11.sp, color = colors.textTertiary)
            }
        }
        Text(question.question, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.textPrimary)

        for (option in question.options) {
            OptionRow(
                label = option.label,
                description = option.description,
                checked = option.label in selected,
                multi = question.multiSelect,
                onClick = { onToggle(option.label) },
            )
        }
        // "Other" free-text row.
        OptionRow(
            label = stringResource(R.string.ask_other),
            description = "",
            checked = OTHER_KEY in selected,
            multi = question.multiSelect,
            onClick = { onToggle(OTHER_KEY) },
        )
        if (OTHER_KEY in selected) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.codeSurface)
                    .border(0.5.dp, colors.surfaceStroke, RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                if (otherText.isEmpty()) Text(stringResource(R.string.ask_other_placeholder), color = colors.textTertiary, fontSize = 13.sp)
                BasicTextField(
                    value = otherText,
                    onValueChange = onOtherText,
                    textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.sp),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun OptionRow(label: String, description: String, checked: Boolean, multi: Boolean, onClick: () -> Unit) {
    val colors = CodegTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (checked) colors.accent.copy(alpha = 0.12f) else colors.textPrimary.copy(alpha = 0.02f))
            .border(0.5.dp, if (checked) colors.accent.copy(alpha = 0.4f) else colors.hairline, RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Decorative control; the whole row handles the toggle.
        if (multi) {
            Checkbox(
                checked = checked,
                onCheckedChange = null,
                colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.textTertiary),
            )
        } else {
            RadioButton(
                selected = checked,
                onClick = null,
                colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.textTertiary),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 13.sp, color = colors.textPrimary)
            if (description.isNotEmpty()) Text(description, fontSize = 11.sp, color = colors.textTertiary)
        }
    }
}

internal fun buildAnswer(
    questions: List<QuestionSpec>,
    selections: Map<String, Set<String>>,
    otherText: Map<String, String>,
): QuestionAnswer {
    val items = questions.map { q ->
        val sel = selections[q.id].orEmpty()
        val labels = sel.filter { it != OTHER_KEY }.toMutableList()
        if (OTHER_KEY in sel) otherText[q.id]?.takeIf { it.isNotBlank() }?.let { labels.add(it.trim()) }
        QuestionAnswerItem(questionId = q.id, labels = labels)
    }
    return QuestionAnswer(answers = items, declined = false)
}

/** A question counts as answered once it has a real choice, or a non-blank "other" text. */
internal fun isAnswered(
    q: QuestionSpec,
    selections: Map<String, Set<String>>,
    otherText: Map<String, String>,
): Boolean {
    val sel = selections[q.id].orEmpty()
    val hasReal = sel.any { it != OTHER_KEY }
    val hasOther = sel.contains(OTHER_KEY) && otherText[q.id]?.isNotBlank() == true
    return hasReal || hasOther
}

/** Flip [label] within [q]'s selection (single-select holds at most one). */
internal fun toggleSelection(q: QuestionSpec, selections: MutableMap<String, Set<String>>, label: String) {
    val cur = selections[q.id].orEmpty()
    selections[q.id] = if (q.multiSelect) {
        if (label in cur) cur - label else cur + label
    } else {
        if (label in cur) emptySet() else setOf(label)
    }
}

/**
 * 全屏查看并作答（fengx.63，主人 2026-12-10 反馈；PlanFullscreenDialog 范式）：
 * 交互条有产物卡时只剩 35% 屏高，卡体内又有 360dp 滚动帽，双层嵌套滚动让长
 * 选项集的底部够不着——右上角 ⤢ 把整张卡搬进全屏 Dialog，所有问题与选项一眼
 * 可见。与紧凑卡共用同一份 selections/otherText（两边实时同步）；提交/跳过
 * 仍走原卡回调，提交即收起全屏，转圈交给原卡按钮。
 */
@Composable
private fun AskFullscreenDialog(
    questions: List<QuestionSpec>,
    selections: SnapshotStateMap<String, Set<String>>,
    otherText: SnapshotStateMap<String, String>,
    submitting: Boolean,
    onAnswer: () -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = CodegTheme.colors
    val canSubmit = questions.all { isAnswered(it, selections, otherText) } && !submitting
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
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.ask_needs_input_title),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            stringResource(R.string.ask_needs_input_subtitle),
                            fontSize = 12.sp,
                            color = colors.textSecondary,
                        )
                    }
                }
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (q in questions) {
                        QuestionBlock(
                            question = q,
                            showHeader = questions.size > 1,
                            selected = selections[q.id].orEmpty(),
                            otherText = otherText[q.id].orEmpty(),
                            onToggle = { label -> toggleSelection(q, selections, label) },
                            onOtherText = { otherText[q.id] = it },
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    TextButton(onClick = onSkip, enabled = !submitting) {
                        Text(stringResource(R.string.ask_skip), color = colors.textSecondary)
                    }
                    Box(Modifier.weight(1f))
                    Button(
                        onClick = onAnswer,
                        enabled = canSubmit,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent,
                            disabledContainerColor = colors.accent.copy(alpha = 0.4f),
                            disabledContentColor = colors.onAccent.copy(alpha = 0.8f),
                        ),
                    ) {
                        if (submitting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.onAccent)
                        } else {
                            Text(stringResource(R.string.ask_submit), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
