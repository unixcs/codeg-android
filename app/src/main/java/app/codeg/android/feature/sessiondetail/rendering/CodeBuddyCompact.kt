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
 * call site.
 *
 * 批v200 (R2 🔴): real traffic (tx codeg-server log, 2026-11-09) shows the
 * canned continue prompt RIDING ALONG a real user message
 * (`真实提问\n\n> Please continue…`) — hiding the whole turn swallowed the
 * user's actual question and stole the fork anchor. So the canned prompt is
 * stripped and the REMAINDER judged: non-blank remainder = real message. The
 * boundary-tag branch stays whole-turn (CLI-consistent; a user pasting a
 * `<cb_summary>` blob is hidden by the same rule the CLI applies), but
 * fence/inline-code-quoted markers are quotation, not the CLI's wrapper — a
 * real artifact carries the tag outside any code fence.
 */
object CodeBuddyCompact {

    /** `<cb_summary>` / `<conversation_history_summary>` wrapper (either tag
     *  face — the closing tag alone is enough evidence), or the
     *  `data-role="compact-summary"` HTML variant (CLI `hasCompactBoundaryContent`). */
    private val boundary = Regex(
        """<(?:/)?(?:cb_summary|conversation_history_summary)\b|data-role=["']compact-summary["']""",
        RegexOption.IGNORE_CASE,
    )

    /** Fenced code blocks and inline code spans — where a pasted EXAMPLE of the
     *  marker lives. Stripped before the boundary test so quoting the tag stays
     *  a real message. */
    private val quoted = Regex("""```[\s\S]*?```|`[^`\n]*`""")

    /** The canned post-compaction continue prompt (CLI `isCompactContinuePromptMessage`),
     *  as an exact two-sentence fingerprint (`\s+` between words so line wraps
     *  and block joins still match). The second sentence is optional — some
     *  variants ship the first alone. */
    private val cannedPrompt = Regex(
        """please\s+continue\s+with\s+the\s+conversation\s+based\s+on\s+the\s+summarized\s+context\s+above\.\s*""" +
            """(?:maintain\s+the\s+same\s+level\s+of\s+detail\s+and\s+helpfulness\s+as\s+before\s+the\s+summarization\.)?""",
        RegexOption.IGNORE_CASE,
    )

    /** Whether this user turn is a compaction artifact — render it as a
     *  compaction divider, not a user bubble. */
    fun isInternalArtifact(turn: MessageTurn): Boolean {
        val text = turn.blocks.mapNotNull { (it as? ContentBlock.Text)?.text }.joinToString("\n").trim()
        if (text.isEmpty()) return false
        val unquoted = text.replace(quoted, "").trim()
        if (unquoted.isEmpty()) {
            // The whole turn was code-fence/inline-quoted text — a real user
            // message pasting examples. Never an artifact, whatever it quotes.
            return false
        }
        if (boundary.containsMatchIn(unquoted)) return true
        // The canned prompt may ride along real content — strip the fingerprint
        // and judge the remainder (批v200, real-log evidence).
        return cannedPrompt.replace(unquoted, "").isBlank()
    }
}
