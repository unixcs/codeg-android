package app.codeg.android.feature.sessiondetail.rendering

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.MessageTurn

/**
 * CodeBuddy internal compaction artifacts, detected by content.
 *
 * When CodeBuddy compacts, the CLI rewrites history: the summary lands in the
 * session file as a plain USER message — the `<conversation_history_summary>` /
 * `<cb_summary>` wrapper (id prefix `cmp_`, `logicalParentId`) — optionally
 * followed by a canned continue prompt ("Please continue with the conversation
 * based on the summarized context above. Maintain the same level of detail…").
 * Its ACP history replay then converts every user message into a bare
 * `user_message_chunk` with no providerData flags and no `cmp_` id, so the
 * client cannot distinguish the artifact from a real user turn by metadata and
 * would render it as a user bubble (plus a bogus TOC entry). Detection
 * therefore mirrors the CLI's own content tests (`hasCompactBoundaryContent` /
 * `isCompactContinuePromptMessage`), gated on `agent == CODE_BUDDY` at the
 * call site. A user who deliberately pastes a `<cb_summary>` blob is hidden by
 * the same rule the CLI itself applies — consistent by design.
 */
object CodeBuddyCompact {

    /** `<cb_summary>` / `<conversation_history_summary>` wrapper, or the
     *  `data-role="compact-summary"` HTML variant (CLI `hasCompactBoundaryContent`). */
    private val boundary = Regex(
        """<(cb_summary|conversation_history_summary)\b|data-role=["']compact-summary["']""",
        RegexOption.IGNORE_CASE,
    )

    /** The canned post-compaction continue prompt (CLI `isCompactContinuePromptMessage`):
     *  both phrases anywhere in the text, like the CLI's two independent tests. */
    private val continueAsk = Regex("""please continue\b""", RegexOption.IGNORE_CASE)
    private val continueContext = Regex("""summarized context above""", RegexOption.IGNORE_CASE)

    /** Whether this user turn is a compaction artifact — render it as a
     *  compaction divider, not a user bubble. */
    fun isInternalArtifact(turn: MessageTurn): Boolean {
        val text = turn.blocks.mapNotNull { (it as? ContentBlock.Text)?.text }.joinToString("\n").trim()
        if (text.isEmpty()) return false
        if (boundary.containsMatchIn(text)) return true
        return continueAsk.containsMatchIn(text) && continueContext.containsMatchIn(text)
    }
}
