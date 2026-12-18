package app.codeg.android.feature.sessiondetail

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.ImageData
import app.codeg.android.core.model.LiveContentBlockSnapshot
import app.codeg.android.core.model.LiveMessageSnapshot
import app.codeg.android.core.model.LiveSessionSnapshot
import app.codeg.android.core.model.ToolCallStateSnapshot
import app.codeg.android.core.model.TurnRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Locks down the live-turn accumulation logic (ported from iOS `LiveTurn`). */
class LiveTurnBuilderTest {

    @Test
    fun `consecutive text deltas coalesce into one segment`() {
        val b = LiveTurnBuilder("t")
        b.appendText("Hel")
        b.appendText("lo")
        val segs = b.snapshot().segments
        assertEquals(1, segs.size)
        assertEquals("Hello", (segs[0] as LiveSegment.Text).text)
    }

    @Test
    fun `thinking breaks the text run`() {
        val b = LiveTurnBuilder("t")
        b.appendText("a")
        b.appendThinking("reason")
        b.appendText("b")
        val segs = b.snapshot().segments
        assertEquals(3, segs.size)
        assertTrue(segs[0] is LiveSegment.Text)
        assertTrue(segs[1] is LiveSegment.Thinking)
        assertTrue(segs[2] is LiveSegment.Text)
    }

    @Test
    fun `tool call upsert then append updates output in place`() {
        val b = LiveTurnBuilder("t")
        b.upsertToolCall("id1", "Bash", "execute", "in_progress", """{"command":"ls"}""", null, null)
        b.updateToolCall("id1", title = null, status = null, rawInput = null, rawOutput = "line1\n", content = null, append = true)
        b.updateToolCall("id1", title = null, status = "completed", rawInput = null, rawOutput = "line2", content = null, append = true)
        val segs = b.snapshot().segments
        assertEquals(1, segs.size)
        val call = (segs[0] as LiveSegment.Tool).call
        assertEquals("line1\nline2", call.rawOutput)
        assertEquals("completed", call.status)
        assertTrue(call.isFinished)
        assertFalse(call.isError)
    }

    @Test
    fun `snapshotAsMessageTurn emits paired tool blocks`() {
        val b = LiveTurnBuilder("live-1")
        b.appendText("done")
        b.upsertToolCall("id1", "Read foo", "read", "completed", null, "file contents", null)
        val turn = b.snapshotAsMessageTurn()
        assertEquals(TurnRole.ASSISTANT, turn.role)
        // text + (toolUse, toolResult)
        assertEquals(3, turn.blocks.size)
        assertTrue(turn.blocks[0] is ContentBlock.Text)
        assertTrue(turn.blocks[1] is ContentBlock.ToolUse)
        assertTrue(turn.blocks[2] is ContentBlock.ToolResult)
    }

    @Test
    fun `args arriving via updates un-settle the title until a re-announce settles it`() {
        val b = LiveTurnBuilder("t")
        // CodeBuddy's shape: announce (name only, empty args) → updates streaming the
        // accumulated JSON → final re-announce with the complete arguments.
        b.upsertToolCall("id1", "Bash", "other", "inprogress", "{}", null, null)
        assertTrue((b.snapshot().segments[0] as LiveSegment.Tool).call.argsSettled)
        b.updateToolCall("id1", title = null, status = null, rawInput = "{\"command\":\"ls -la /mnt", rawOutput = null, content = null, append = false)
        val streaming = (b.snapshot().segments[0] as LiveSegment.Tool).call
        assertFalse(streaming.argsSettled)
        // The final re-announce (a `tool_call` for the same id) settles the args again.
        b.upsertToolCall("id1", "`ls -la /mnt`", "execute", "pending", """{"command":"ls -la /mnt"}""", null, null)
        assertTrue((b.snapshot().segments[0] as LiveSegment.Tool).call.argsSettled)
    }

    @Test
    fun `a terminal status settles streaming args without a re-announce`() {
        val b = LiveTurnBuilder("t")
        b.upsertToolCall("id1", "Bash", "other", "inprogress", "{}", null, null)
        b.updateToolCall("id1", title = null, status = null, rawInput = """{"command":"ls"}""", rawOutput = null, content = null, append = false)
        assertFalse((b.snapshot().segments[0] as LiveSegment.Tool).call.argsSettled)
        b.updateToolCall("id1", title = null, status = "completed", rawInput = null, rawOutput = "out", content = null, append = true)
        val call = (b.snapshot().segments[0] as LiveSegment.Tool).call
        assertTrue(call.argsSettled)
        assertTrue(call.isFinished)
    }

    @Test
    fun `output-only updates leave the settled flag alone`() {
        val b = LiveTurnBuilder("t")
        b.upsertToolCall("id1", "Bash", "execute", "in_progress", """{"command":"ls"}""", null, null)
        b.updateToolCall("id1", title = null, status = null, rawInput = null, rawOutput = "line1\n", content = null, append = true)
        assertTrue((b.snapshot().segments[0] as LiveSegment.Tool).call.argsSettled)
    }

    @Test
    fun `appendSteer dedups by note id and trims`() {
        val b = LiveTurnBuilder("t")
        assertTrue(b.appendSteer("n1", "  想一个一劳永逸的解决方案  "))
        assertFalse(b.appendSteer("n1", "repeat")) // same note again (echo/duplicate event)
        assertFalse(b.appendSteer("n2", "   ")) // blank text is not a note
        val segs = b.snapshot().segments
        assertEquals(1, segs.size)
        val steer = segs[0] as LiveSegment.Steer
        assertEquals("n1", steer.noteId)
        assertEquals("想一个一劳永逸的解决方案", steer.text)
    }

    @Test
    fun `steered notes split the fold into user turns between reply parts`() {
        val b = LiveTurnBuilder("live-1")
        b.appendText("part one")
        b.appendSteer("n1", "note one")
        b.appendText("part two")
        b.appendSteer("n2", "note two")
        b.appendText("part three")
        val turns = b.snapshotAsMessageTurns()
        // reply, note, reply, note, reply — parts after the first take `<id>-<n>`
        assertEquals(5, turns.size)
        assertEquals("live-1", turns[0].id)
        assertEquals(TurnRole.ASSISTANT, turns[0].role)
        assertEquals("steer-n1", turns[1].id)
        assertEquals(TurnRole.USER, turns[1].role)
        assertEquals("note one", (turns[1].blocks.single() as ContentBlock.Text).text)
        assertEquals("live-1-1", turns[2].id)
        assertEquals(TurnRole.ASSISTANT, turns[2].role)
        assertEquals("steer-n2", turns[3].id)
        assertEquals("live-1-2", turns[4].id)
    }

    private fun toolImages(b: LiveTurnBuilder, id: String): List<ImageData> =
        (b.snapshot().segments.single { it is LiveSegment.Tool && it.call.id == id } as LiveSegment.Tool).call.images

    @Test
    fun `upsertToolCall carries images and replaces them on a later announce`() {
        val b = LiveTurnBuilder("t")
        val a = ImageData("A")
        val c = ImageData("C")
        b.upsertToolCall("id1", "Read", "read", "in_progress", null, null, null, images = listOf(a))
        assertEquals(listOf(a), toolImages(b, "id1"))
        b.upsertToolCall("id1", "Read", "read", "completed", null, null, null, images = listOf(c))
        assertEquals(listOf(c), toolImages(b, "id1"))
        // Absent images on a re-announce keep what was already stored.
        b.upsertToolCall("id1", "Read", "read", "completed", null, null, null, images = null)
        assertEquals(listOf(c), toolImages(b, "id1"))
        // An explicit empty array clears them.
        b.upsertToolCall("id1", "Read", "read", "completed", null, null, null, images = emptyList())
        assertEquals(emptyList<ImageData>(), toolImages(b, "id1"))
    }

    @Test
    fun `updateToolCall replaces keeps or clears images`() {
        val b = LiveTurnBuilder("t")
        val a = ImageData("A")
        val c = ImageData("C")
        b.upsertToolCall("id1", "Image generation", "other", "in_progress", null, null, null, images = listOf(a))
        b.updateToolCall(
            "id1", title = null, status = null, rawInput = null, rawOutput = null,
            content = null, append = false, images = listOf(c),
        )
        assertEquals(listOf(c), toolImages(b, "id1"))
        b.updateToolCall(
            "id1", title = null, status = "completed", rawInput = null, rawOutput = null,
            content = null, append = false, images = null,
        )
        assertEquals(listOf(c), toolImages(b, "id1"))
        b.updateToolCall(
            "id1", title = null, status = null, rawInput = null, rawOutput = null,
            content = null, append = false, images = emptyList(),
        )
        assertEquals(emptyList<ImageData>(), toolImages(b, "id1"))
    }

    @Test
    fun `updateToolCall for an unseen id forwards its images into a new call`() {
        val b = LiveTurnBuilder("t")
        val a = ImageData("A")
        b.updateToolCall(
            "ghost", title = "Read", status = "completed", rawInput = null, rawOutput = null,
            content = null, append = false, images = listOf(a),
        )
        val call = (b.snapshot().segments.single() as LiveSegment.Tool).call
        assertEquals("ghost", call.id)
        assertEquals("Read", call.title)
        assertEquals("completed", call.status)
        assertEquals(listOf(a), call.images)
    }

    @Test
    fun `snapshotAsMessageTurn writes images into the paired tool result`() {
        val b = LiveTurnBuilder("live-1")
        val a = ImageData("A")
        b.upsertToolCall("id1", "Read shot", "read", "completed", null, "file contents", null, images = listOf(a))
        val turn = b.snapshotAsMessageTurn()
        assertEquals(2, turn.blocks.size)
        val result = turn.blocks[1] as ContentBlock.ToolResult
        assertEquals("id1", result.id)
        assertEquals(listOf(a), result.images)
    }

    @Test
    fun `seedFrom snapshot keeps tool images`() {
        val a = ImageData("A")
        val tool = ToolCallStateSnapshot(
            id = "t1",
            kind = "other",
            label = "Image generation",
            status = "completed",
            input = null,
            output = null,
            content = "Revised prompt: a cat",
            images = listOf(a),
        )
        val snap = LiveSessionSnapshot(
            connectionId = "c1",
            conversationId = null,
            folderId = null,
            status = null,
            externalId = null,
            eventSeq = null,
            liveMessage = LiveMessageSnapshot(content = listOf(LiveContentBlockSnapshot.ToolCallRef("t1"))),
            activeToolCalls = listOf(tool),
            pendingPermission = null,
            pendingQuestion = null,
            pendingPlanApproval = null,
        )
        val b = LiveTurnBuilder("live-1")
        b.seedFrom(snap)
        val call = (b.snapshot().segments.single() as LiveSegment.Tool).call
        assertEquals("t1", call.id)
        assertEquals("Image generation", call.title)
        assertEquals("completed", call.status)
        assertEquals("Revised prompt: a cat", call.content)
        assertEquals(listOf(a), call.images)
    }

    @Test
    fun `a reply never steered folds to its single assistant turn`() {
        val b = LiveTurnBuilder("live-1")
        b.appendText("plain")
        val turns = b.snapshotAsMessageTurns()
        assertEquals(1, turns.size)
        assertEquals("live-1", turns[0].id)
        assertEquals(TurnRole.ASSISTANT, turns[0].role)
        // The singular helper keeps returning that one turn.
        assertEquals("live-1", b.snapshotAsMessageTurn().id)
    }
}
