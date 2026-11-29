package app.codeg.android.feature.sessiondetail.rendering

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.MessageTurn
import app.codeg.android.core.model.TurnRole
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Locks down CodeBuddy compaction-artifact detection (content-based, no meta survives ACP replay). */
class CodeBuddyCompactTest {

    private fun userTurn(vararg texts: String) = MessageTurn(
        id = "turn-1",
        role = TurnRole.USER,
        blocks = texts.map { ContentBlock.Text(it) },
        timestamp = Instant.EPOCH,
    )

    private val canned =
        "Please continue with the conversation based on the summarized context above. " +
            "Maintain the same level of detail and helpfulness as before the summarization."

    @Test
    fun `the conversation_history_summary wrapper is an artifact`() {
        val text = "<conversation_history_summary>\nSummary:\n\n1. **Primary Request and Intent:**\n   - Continue the investigation…\n</conversation_history_summary>"
        assertTrue(CodeBuddyCompact.isInternalArtifact(userTurn(text)))
    }

    @Test
    fun `the cb_summary wrapper is an artifact regardless of case`() {
        assertTrue(CodeBuddyCompact.isInternalArtifact(userTurn("<CB_SUMMARY>\nSummary of the conversation so far.\n</CB_SUMMARY>")))
    }

    @Test
    fun `a closing tag alone is an artifact`() {
        // 批v200 (R2 C②): the regex now matches either tag face.
        assertTrue(CodeBuddyCompact.isInternalArtifact(userTurn("</cb_summary>")))
        assertTrue(CodeBuddyCompact.isInternalArtifact(userTurn("</CONVERSATION_HISTORY_SUMMARY>")))
    }

    @Test
    fun `the compact-summary data-role HTML variant is an artifact`() {
        assertTrue(CodeBuddyCompact.isInternalArtifact(userTurn("<div data-role='compact-summary'>…</div>")))
        assertTrue(CodeBuddyCompact.isInternalArtifact(userTurn("<div data-role=\"compact-summary\">…</div>")))
    }

    @Test
    fun `the standalone canned continue prompt is an artifact`() {
        assertTrue(CodeBuddyCompact.isInternalArtifact(userTurn(canned)))
    }

    @Test
    fun `a canned prompt wrapped across blocks is an artifact on the joined text`() {
        // 批v200 (R2 #6): the old "joined text" test was vacuous — neither block
        // matched the fingerprint, so per-block and joined both said false. Split
        // the fingerprint at a word boundary so ONLY the join can match it.
        assertTrue(
            CodeBuddyCompact.isInternalArtifact(
                userTurn(
                    "Please continue with the conversation based on",
                    "the summarized context above. Maintain the same level of detail and helpfulness as before the summarization.",
                ),
            ),
        )
    }

    @Test
    fun `a canned prompt merged after a real message keeps the message`() {
        // 批v200 (R2 🔴): real tx traffic — the CLI appends the canned prompt to
        // a genuine user question. Hiding the whole turn swallowed the question
        // and stole the fork anchor; the remainder must decide.
        assertFalse(
            CodeBuddyCompact.isInternalArtifact(
                userTurn("怎么申请业主维权？\n\n> $canned"),
            ),
        )
    }

    @Test
    fun `a tag pasted inside a code fence is a real message`() {
        assertFalse(
            CodeBuddyCompact.isInternalArtifact(
                userTurn("示例：\n```xml\n<cb_summary>\n```\n上面这个标签帮我生成"),
            ),
        )
    }

    @Test
    fun `a turn that only quotes the canned prompt in a fence is a real message`() {
        assertFalse(CodeBuddyCompact.isInternalArtifact(userTurn("```\n$canned\n```")))
    }

    @Test
    fun `an inline-quoted tag stays a real message`() {
        assertFalse(CodeBuddyCompact.isInternalArtifact(userTurn("这个 `<cb_summary>` 标签是什么")))
    }

    @Test
    fun `a plain please-continue without the summary phrase is a real message`() {
        assertFalse(CodeBuddyCompact.isInternalArtifact(userTurn("Please continue with the PR.")))
    }

    @Test
    fun `real user messages are never artifacts`() {
        assertFalse(CodeBuddyCompact.isInternalArtifact(userTurn("给原作者提交一个 PR。")))
        assertFalse(CodeBuddyCompact.isInternalArtifact(userTurn("继续")))
        assertFalse(CodeBuddyCompact.isInternalArtifact(userTurn("")))
    }

    @Test
    fun `an empty text-only turn is not an artifact`() {
        assertFalse(CodeBuddyCompact.isInternalArtifact(userTurn("   ")))
    }

    @Test
    fun `multi-block turns with no artifact marker are real messages`() {
        assertFalse(
            CodeBuddyCompact.isInternalArtifact(
                userTurn("请继续：", "please continue", "写完这个函数"),
            ),
        )
    }
}
