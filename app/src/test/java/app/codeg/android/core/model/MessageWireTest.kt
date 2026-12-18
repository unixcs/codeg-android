package app.codeg.android.core.model

import app.codeg.android.core.network.CodegJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Locks down the hand-written wire decoding of image-bearing content blocks. */
class MessageWireTest {

    private val json: Json = CodegJson.response

    private fun block(raw: String): ContentBlock =
        ContentBlock.fromWire(json.parseToJsonElement(raw).jsonObject)

    @Test
    fun `tool result decodes attached images`() {
        val b = block(
            """{"type":"tool_result","tool_use_id":"t1","output_preview":"ok","is_error":false,
               "images":[{"data":"aGk=","mime_type":"image/png","uri":"file:///tmp/a.png"},
                         {"data":"d28=","mime_type":"image/webp"}]}""",
        ) as ContentBlock.ToolResult
        assertEquals("t1", b.id)
        assertEquals("ok", b.outputPreview)
        assertEquals(false, b.isError)
        assertEquals(
            listOf(
                ImageData(data = "aGk=", mimeType = "image/png", uri = "file:///tmp/a.png"),
                ImageData(data = "d28=", mimeType = "image/webp", uri = null),
            ),
            b.images,
        )
    }

    @Test
    fun `tool result defaults images to empty when absent or malformed`() {
        val absent = block("""{"type":"tool_result","tool_use_id":"t1"}""") as ContentBlock.ToolResult
        val wrongType = block("""{"type":"tool_result","tool_use_id":"t1","images":"oops"}""") as ContentBlock.ToolResult
        val empty = block("""{"type":"tool_result","tool_use_id":"t1","images":[]}""") as ContentBlock.ToolResult
        assertEquals(emptyList<ImageData>(), absent.images)
        assertEquals(emptyList<ImageData>(), wrongType.images)
        assertEquals(emptyList<ImageData>(), empty.images)
    }

    @Test
    fun `tool result ignores non-object image entries and defaults mime`() {
        val b = block(
            """{"type":"tool_result","tool_use_id":"t1",
               "images":[null,"x",3,{"data":"aGk="},{"mime_type":"image/gif"}]}""",
        ) as ContentBlock.ToolResult
        assertEquals(
            listOf(
                ImageData(data = "aGk=", mimeType = "image/png", uri = null),
                ImageData(data = "", mimeType = "image/gif", uri = null),
            ),
            b.images,
        )
    }

    @Test
    fun `image generation decodes only revised prompt and image`() {
        val withImage = block(
            """{"type":"image_generation","revised_prompt":"a tidy cat",
               "image":{"data":"aGk=","mime_type":"image/png"},"model":"gpt-image-1","extra":true}""",
        ) as ContentBlock.ImageGeneration
        assertEquals("a tidy cat", withImage.revisedPrompt)
        assertEquals(ImageData(data = "aGk=", mimeType = "image/png", uri = null), withImage.image)

        val promptOnly = block("""{"type":"image_generation","revised_prompt":"only prompt"}""") as ContentBlock.ImageGeneration
        assertEquals("only prompt", promptOnly.revisedPrompt)
        assertNull(promptOnly.image)

        val bare = block("""{"type":"image_generation"}""") as ContentBlock.ImageGeneration
        assertNull(bare.revisedPrompt)
        assertNull(bare.image)
    }

    @Test
    fun `image block shares the image wire decoder`() {
        val b = block("""{"type":"image","data":"aGk=","mime_type":"image/jpeg","uri":"u"}""") as ContentBlock.Image
        assertEquals(ImageData(data = "aGk=", mimeType = "image/jpeg", uri = "u"), b.image)
    }

    @Test
    fun `message turn serializer keeps tool result images`() {
        val raw = """{"id":"m1","role":"assistant","timestamp":"2026-12-18T00:00:00Z",
                    "blocks":[{"type":"tool_result","tool_use_id":"t1","output_preview":"ok","is_error":false,
                               "images":[{"data":"aGk=","mime_type":"image/png"}]}]}"""
        val turn = json.decodeFromString(MessageTurn.serializer(), raw)
        assertEquals(TurnRole.ASSISTANT, turn.role)
        val result = turn.blocks.single() as ContentBlock.ToolResult
        assertEquals("t1", result.id)
        assertEquals(listOf(ImageData(data = "aGk=", mimeType = "image/png", uri = null)), result.images)
    }
}
