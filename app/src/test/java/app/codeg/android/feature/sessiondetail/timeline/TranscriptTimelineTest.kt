package app.codeg.android.feature.sessiondetail.timeline

import app.codeg.android.core.model.AgentType
import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.ImageData
import app.codeg.android.core.model.MessageTurn
import app.codeg.android.core.model.TurnRole
import app.codeg.android.core.model.TurnUsage
import app.codeg.android.feature.sessiondetail.LiveSegment
import app.codeg.android.feature.sessiondetail.LiveTurnBuilder
import app.codeg.android.feature.sessiondetail.LiveTurnState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Locks down the transcript → timeline-node flattening (merge, grouping, footers, endpoints). */
class TranscriptTimelineTest {

    private val agent = AgentType.CLAUDE_CODE

    private fun user(id: String, text: String) =
        MessageTurn(id, TurnRole.USER, listOf(ContentBlock.Text(text)), Instant.EPOCH)

    private fun assistant(id: String, blocks: List<ContentBlock>, usage: TurnUsage? = null) =
        MessageTurn(id, TurnRole.ASSISTANT, blocks, Instant.EPOCH, usage = usage)

    private fun img(data: String) = ImageData(data = data)

    @Test
    fun `the rail terminates at its endpoints`() {
        val nodes = TranscriptTimeline.build(listOf(user("u1", "hi")), emptyList(), null, agent)
        assertTrue(nodes.isNotEmpty())
        assertFalse(nodes.first().connectTop)
        assertFalse(nodes.last().connectBottom)
    }

    @Test
    fun `consecutive assistant turns merge into one footer with summed usage`() {
        val turns = listOf(
            user("u1", "hi"),
            assistant("a1", listOf(ContentBlock.Text("part one")), TurnUsage(outputTokens = 10)),
            assistant("a2", listOf(ContentBlock.Text("part two")), TurnUsage(outputTokens = 5)),
        )
        val nodes = TranscriptTimeline.build(turns, emptyList(), null, agent)
        val footers = nodes.mapNotNull { it.content as? NodeContent.Footer }
        assertEquals(1, footers.size)
        assertEquals(15, footers.single().turn.usage?.total)
        // Each single-line reply is one Markdown block → one standalone AssistantBlock node.
        val textNodes = nodes.filter { it.content is NodeContent.AssistantBlock }
        assertEquals(2, textNodes.size)
        assertTrue(textNodes.all { it.rail == RailStyle.Standalone })
    }

    @Test
    fun `fork anchor is the last text-bearing turn, skipping a tool-only tail`() {
        val turns = listOf(
            user("u1", "hi"),
            assistant("a1", listOf(ContentBlock.Text("the answer"))),
            assistant("a2", listOf(ContentBlock.ToolUse("t1", "Read", """{"file_path":"a"}"""))),
        )
        val nodes = TranscriptTimeline.build(turns, emptyList(), null, agent)
        val footer = nodes.mapNotNull { it.content as? NodeContent.Footer }.single()
        // The server fingerprints assistant TEXT to find the branch point and
        // silently tail-forks when it can't — the tool-only tail must not be the anchor.
        assertEquals("a1", footer.forkTurnId)
    }

    @Test
    fun `a run with no assistant text offers no fork anchor`() {
        val turns = listOf(
            user("u1", "hi"),
            assistant("a1", listOf(ContentBlock.ToolUse("t1", "Read", """{"file_path":"a"}"""))),
        )
        val nodes = TranscriptTimeline.build(turns, emptyList(), null, agent)
        val footer = nodes.mapNotNull { it.content as? NodeContent.Footer }.single()
        assertEquals(null, footer.forkTurnId)
    }

    @Test
    fun `codebuddy compaction artifacts become one divider, never user nodes or TOC entries`() {
        val buddy = AgentType.CODE_BUDDY
        val summary = "<conversation_history_summary>\nSummary:\n\n1. **Primary Request and Intent:** …\n</conversation_history_summary>"
        val continuePrompt = "Please continue with the conversation based on the summarized context above. " +
            "Maintain the same level of detail and helpfulness as before the summarization."
        val turns = listOf(
            user("u1", "hi"),
            assistant("a1", listOf(ContentBlock.Text("the answer"))),
            user("cmp-1", summary),
            user("cmp-2", continuePrompt),
            assistant("a2", listOf(ContentBlock.Text("resumed"))),
            user("u2", "给原作者提交一个 PR。"),
        )
        val nodes = TranscriptTimeline.build(turns, emptyList(), null, buddy)
        // The two artifacts collapse onto ONE compaction divider; the real user
        // messages stay User nodes (a divider is not a User node, so the TOC —
        // built from User nodes — can never list the artifacts).
        val dividers = nodes.filter { it.content is NodeContent.Compaction }
        assertEquals(1, dividers.size)
        assertEquals("cmp-1", dividers.single().id)
        assertTrue(nodes.none { (it.content as? NodeContent.User)?.turn?.id in setOf("cmp-1", "cmp-2") })
    }

    @Test
    fun `codebuddy compaction artifacts never steal the fork anchor`() {
        val buddy = AgentType.CODE_BUDDY
        val summary = "<cb_summary>\nSummary of the conversation so far.\n</cb_summary>"
        val turns = listOf(
            user("u1", "hi"),
            assistant("a1", listOf(ContentBlock.Text("the answer"))),
            user("cmp-1", summary),
            assistant("a2", listOf(ContentBlock.Text("resumed"))),
        )
        val nodes = TranscriptTimeline.build(turns, emptyList(), null, buddy)
        // Anchoring on the hidden artifact turn would silently tail-fork. Two
        // assistant runs → two footers; the resumed reply is the LAST one.
        val footers = nodes.mapNotNull { it.content as? NodeContent.Footer }
        assertEquals(2, footers.size)
        assertEquals("u1", footers.last().questionId)
    }

    @Test
    fun `compaction artifacts of other agents stay plain user turns`() {
        // The content test is gated on CODE_BUDDY — another agent pasting the
        // same blob must keep rendering (and TOC-listing) as a user message.
        val nodes = TranscriptTimeline.build(
            listOf(user("cmp-1", "<cb_summary>…</cb_summary>")),
            emptyList(), null, agent,
        )
        assertEquals(1, nodes.count { it.content is NodeContent.User })
        assertEquals(0, nodes.count { it.content is NodeContent.Compaction })
    }

    @Test
    fun `consecutive tools collapse into one group node`() {
        val blocks = listOf(
            ContentBlock.ToolUse("t1", "Read", """{"file_path":"a"}"""),
            ContentBlock.ToolResult("t1", "ok", false),
            ContentBlock.ToolUse("t2", "Read", """{"file_path":"b"}"""),
            ContentBlock.ToolResult("t2", "ok", false),
        )
        val nodes = TranscriptTimeline.build(listOf(user("u1", "hi"), assistant("a1", blocks)), emptyList(), null, agent)
        assertEquals(1, nodes.count { it.content is NodeContent.ToolGroup })
        assertEquals(0, nodes.count { it.content is NodeContent.Tool })
    }

    @Test
    fun `the reply footer links back to its prompting user message`() {
        val nodes = TranscriptTimeline.build(
            listOf(user("u1", "hi"), assistant("a1", listOf(ContentBlock.Text("reply")))),
            emptyList(),
            null,
            agent,
        )
        val footer = nodes.mapNotNull { it.content as? NodeContent.Footer }.single()
        assertEquals("u1", footer.questionId)
    }

    @Test
    fun `anonymous tools across replies get unique node ids`() {
        // Two replies whose first tool call has no ACP id: the synthetic fallback must be
        // turn-qualified, else both collapse to the same LazyColumn key and crash.
        val turns = listOf(
            user("u1", "a"),
            assistant(
                "a1",
                listOf(
                    ContentBlock.ToolUse(null, "Read", """{"file_path":"x"}"""),
                    ContentBlock.ToolResult(null, "ok", false),
                ),
            ),
            user("u2", "b"),
            assistant(
                "a2",
                listOf(
                    ContentBlock.ToolUse(null, "Read", """{"file_path":"y"}"""),
                    ContentBlock.ToolResult(null, "ok", false),
                ),
            ),
        )
        val ids = TranscriptTimeline.build(turns, emptyList(), null, agent).map { it.id }
        assertEquals("node ids must be unique", ids.size, ids.toSet().size)
    }

    @Test
    fun `a reused ACP tool id across replies gets a unique node id`() {
        // ZCode's todo tool reuses one ACP id (`acp-plan`) on every reply; the second
        // occurrence must still get its own LazyColumn key or the transcript crashes.
        val plan = listOf(
            ContentBlock.ToolUse("acp-plan", "Todos", "{}"),
            ContentBlock.ToolResult("acp-plan", "[]", false),
        )
        val turns = listOf(
            user("u1", "a"),
            assistant("a1", plan),
            user("u2", "b"),
            assistant("a2", plan),
        )
        val nodes = TranscriptTimeline.build(turns, emptyList(), null, agent)
        val ids = nodes.map { it.id }
        assertEquals("node ids must be unique", ids.size, ids.toSet().size)
        assertEquals(2, nodes.count { it.content is NodeContent.Tool })
        assertTrue(nodes.any { it.id == "tool-acp-plan" })
        assertTrue(nodes.any { it.id == "tool-acp-plan#2" })
    }

    @Test
    fun `a multi-block assistant reply splits into per-block nodes with rail head-middle-tail`() {
        val turns = listOf(
            user("u1", "hi"),
            assistant("a1", listOf(ContentBlock.Text("# Title\n\nbody paragraph\n\n- one\n- two"))),
        )
        val nodes = TranscriptTimeline.build(turns, emptyList(), null, agent)
        val blocks = nodes.filter { it.content is NodeContent.AssistantBlock }
        assertEquals(3, blocks.size)
        assertEquals(listOf(RailStyle.Head, RailStyle.Middle, RailStyle.Tail), blocks.map { it.rail })
        // First block keeps the base id (streaming continuity); the rest get #b<k>.
        assertEquals(listOf("a1#0", "a1#0#b1", "a1#0#b2"), blocks.map { it.id })
    }

    @Test
    fun `split block node ids stay unique`() {
        val turns = listOf(
            user("u1", "hi"),
            assistant("a1", listOf(ContentBlock.Text("para a\n\npara b\n\npara c"))),
        )
        val ids = TranscriptTimeline.build(turns, emptyList(), null, agent).map { it.id }
        assertEquals("node ids must be unique", ids.size, ids.toSet().size)
    }

    @Test
    fun `a streaming multi-block reply carries the caret on the last block only and ends the rail`() {
        val live = LiveTurnState(
            id = "live1",
            segments = listOf(LiveSegment.Text("t0", "intro paragraph\n\ntail paragraph")),
            livePlan = emptyList(),
            isStreaming = true,
            stopReason = null,
            errorMessage = null,
        )
        val nodes = TranscriptTimeline.build(emptyList(), emptyList(), live, agent)
        val blocks = nodes.filter { it.content is NodeContent.AssistantBlock }
        assertEquals(2, blocks.size)
        assertFalse((blocks.first().content as NodeContent.AssistantBlock).streaming)
        val last = blocks.last().content as NodeContent.AssistantBlock
        assertTrue("caret rides the final block", last.streaming)
        assertFalse("rail terminates at the streaming tail", blocks.last().connectBottom)
        assertEquals(RailStyle.Tail, blocks.last().rail)
    }

    @Test
    fun `an empty system turn produces no node`() {
        val turns = listOf(
            user("u1", "hi"),
            MessageTurn("s1", TurnRole.SYSTEM, listOf(ContentBlock.Text("   ")), Instant.EPOCH),
        )
        val nodes = TranscriptTimeline.build(turns, emptyList(), null, agent)
        assertEquals(0, nodes.count { it.content is NodeContent.System })
    }

    @Test
    fun `persisted tool result images become image nodes with stable indices`() {
        val blocks = listOf(
            ContentBlock.ToolUse("t1", "Read", """{"file_path":"/tmp/shots/page-capture.png"}"""),
            ContentBlock.ToolResult("t1", "ok", false, listOf(img("A"), img("B"))),
        )
        val nodes = TranscriptTimeline.build(
            listOf(user("u1", "截图"), assistant("a1", blocks)),
            emptyList(),
            null,
            agent,
        )
        val images = nodes.filter { it.content is NodeContent.Image }
        assertEquals(2, images.size)
        assertEquals(listOf("a1#0", "a1#1"), images.map { it.id })
        val first = images[0].content as NodeContent.Image
        val second = images[1].content as NodeContent.Image
        assertEquals("A", first.image?.data)
        assertEquals("B", second.image?.data)
        assertEquals("Page Capture", first.label)
        assertEquals("Page Capture", second.label)
        assertEquals("ok", first.outputText)
        assertEquals(null, second.outputText)
        assertEquals(0, nodes.count { it.content is NodeContent.Tool || it.content is NodeContent.ToolGroup })
    }

    @Test
    fun `live image generation without frames renders a pending placeholder`() {
        val b = LiveTurnBuilder("live-1")
        b.upsertToolCall("img1", "Image generation", "other", "in_progress", null, null, "draw a cat", null, null)
        val nodes = TranscriptTimeline.build(emptyList(), emptyList(), b.snapshot(), agent)
        val node = nodes.single { it.content is NodeContent.Image }
        assertEquals("live-1#0", node.id)
        val content = node.content as NodeContent.Image
        assertEquals(null, content.image)
        assertEquals("draw a cat", content.caption)
        assertEquals(null, content.label)
        assertEquals("in_progress", content.status)
        assertTrue(nodes.none { it.id == "tool-img1" })
    }

    @Test
    fun `live image generation completed without frames renders a failed placeholder`() {
        val b = LiveTurnBuilder("live-1")
        b.upsertToolCall("img1", "Image generation", "other", "in_progress", null, null, "draw a cat", null, null)
        b.updateToolCall(
            "img1", title = null, status = "completed", rawInput = null, rawOutput = null,
            content = null, append = false,
        )
        val content = TranscriptTimeline.build(emptyList(), emptyList(), b.snapshot(), agent)
            .single { it.content is NodeContent.Image }.content as NodeContent.Image
        assertEquals(null, content.image)
        assertEquals("completed", content.status)
        assertEquals("draw a cat", content.caption)
    }

    @Test
    fun `live image generation frames render image nodes without a tool card`() {
        val b = LiveTurnBuilder("live-1")
        b.upsertToolCall(
            "img1",
            "Image generation",
            "other",
            "completed",
            null,
            null,
            "Revised prompt: a tidy cat",
            null,
            listOf(img("cat")),
        )
        val nodes = TranscriptTimeline.build(emptyList(), emptyList(), b.snapshot(), agent)
        val content = nodes.single { it.content is NodeContent.Image }.content as NodeContent.Image
        assertEquals("cat", content.image?.data)
        assertEquals("a tidy cat", content.caption)
        assertEquals(null, content.label)
        assertEquals("completed", content.status)
        assertEquals(null, content.outputText)
        assertTrue(nodes.none { it.id == "tool-img1" })
    }

    @Test
    fun `live image generation with an explicit empty image list stays a placeholder`() {
        val b = LiveTurnBuilder("live-1")
        b.upsertToolCall("img1", "Image generation", "other", "in_progress", null, null, null, null, emptyList())
        val content = TranscriptTimeline.build(emptyList(), emptyList(), b.snapshot(), agent)
            .single { it.content is NodeContent.Image }.content as NodeContent.Image
        assertEquals(null, content.image)
        assertEquals("in_progress", content.status)
    }

    @Test
    fun `live ordinary tool with attached images renders an image node`() {
        val b = LiveTurnBuilder("live-1")
        b.upsertToolCall(
            "r1",
            "Read",
            "read",
            "completed",
            """{"file_path":"/tmp/shots/page-capture.png"}""",
            null,
            "ok",
            null,
            listOf(img("A")),
        )
        val nodes = TranscriptTimeline.build(emptyList(), emptyList(), b.snapshot(), agent)
        val content = nodes.single { it.content is NodeContent.Image }.content as NodeContent.Image
        assertEquals("A", content.image?.data)
        assertEquals("Page Capture", content.label)
        assertEquals("completed", content.status)
        assertEquals("ok", content.outputText)
        assertEquals(null, content.caption)
        assertTrue(nodes.none { it.id == "tool-r1" })
    }

    @Test
    fun `a call the next one joins stays the same row as it becomes their group`() {
        val b = LiveTurnBuilder("live-1")
        b.upsertToolCall("r1", "Read", "read", "completed", """{"file_path":"a.kt"}""", "a", null)
        val alone = TranscriptTimeline.build(emptyList(), emptyList(), b.snapshot(), agent)
        assertTrue(alone.single { it.id == "tool-r1" }.content is NodeContent.Tool)
        b.upsertToolCall("r2", "Read", "read", "in_progress", """{"file_path":"b.kt"}""", null, null)
        val joined = TranscriptTimeline.build(emptyList(), emptyList(), b.snapshot(), agent)
        assertTrue(joined.single { it.id == "tool-r1" }.content is NodeContent.ToolGroup)
        assertTrue(joined.none { it.id == "tool-r2" })
    }
}
