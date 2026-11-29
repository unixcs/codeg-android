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
    fun `the compact-summary data-role HTML variant is an artifact`() {
        assertTrue(CodeBuddyCompact.isInternalArtifact(userTurn("<div data-role='compact-summary'>…</div>")))
    }

    @Test
    fun `the canned continue prompt is an artifact`() {
        assertTrue(
            CodeBuddyCompact.isInternalArtifact(
                userTurn(
                    "Please continue with the conversation based on the summarized context above. " +
                        "Maintain the same level of detail and helpfulness as before the summarization.",
                ),
            ),
        )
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
    fun `multi-block turns are tested on the joined text`() {
        assertFalse(
            CodeBuddyCompact.isInternalArtifact(
                userTurn("请继续：", "please continue", "写完这个函数"),
            ),
        )
    }
}
