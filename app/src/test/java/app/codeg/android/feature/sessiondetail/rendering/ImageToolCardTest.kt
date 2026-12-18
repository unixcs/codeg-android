package app.codeg.android.feature.sessiondetail.rendering

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.ImageData
import app.codeg.android.core.model.MessageTurn
import app.codeg.android.core.model.TurnRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Pure-JVM rules for image-bearing tool cards (web `image-tool-label.ts` parity). */
class ImageToolCardTest {

    private fun img(data: String, mime: String = "image/png") = ImageData(data = data, mimeType = mime)

    private fun turn(blocks: List<ContentBlock>) =
        MessageTurn("a1", TurnRole.ASSISTANT, blocks, Instant.EPOCH)

    @Test
    fun `image generation title matches case and whitespace`() {
        assertTrue(ImageToolCard.isImageGenerationTitle("Image generation"))
        assertTrue(ImageToolCard.isImageGenerationTitle("  IMAGE GENERATION "))
        assertFalse(ImageToolCard.isImageGenerationTitle("Generate image"))
        assertFalse(ImageToolCard.isImageGenerationTitle(""))
        assertFalse(ImageToolCard.isImageGenerationTitle(null))
    }

    @Test
    fun `image generation tool call matches title or attached images`() {
        assertTrue(ImageToolCard.isImageGenerationToolCall("Image generation", emptyList()))
        assertTrue(ImageToolCard.isImageGenerationToolCall("Read", listOf(img("A"))))
        assertFalse(ImageToolCard.isImageGenerationToolCall("Read", emptyList()))
        assertFalse(ImageToolCard.isImageGenerationToolCall(null, emptyList()))
    }

    @Test
    fun `narrow tool call status maps loose statuses`() {
        assertEquals("pending", ImageToolCard.narrowToolCallStatus(" Pending "))
        assertEquals("in_progress", ImageToolCard.narrowToolCallStatus("in_progress"))
        assertEquals("in_progress", ImageToolCard.narrowToolCallStatus("InProgress"))
        assertEquals("in_progress", ImageToolCard.narrowToolCallStatus("in-progress"))
        assertEquals("in_progress", ImageToolCard.narrowToolCallStatus("running"))
        assertEquals("completed", ImageToolCard.narrowToolCallStatus("completed"))
        assertEquals("completed", ImageToolCard.narrowToolCallStatus("done"))
        assertEquals("completed", ImageToolCard.narrowToolCallStatus("success"))
        assertEquals("failed", ImageToolCard.narrowToolCallStatus("failed"))
        assertEquals("failed", ImageToolCard.narrowToolCallStatus("error"))
        assertEquals("failed", ImageToolCard.narrowToolCallStatus("cancelled"))
        assertEquals("failed", ImageToolCard.narrowToolCallStatus("Canceled"))
        assertEquals(null, ImageToolCard.narrowToolCallStatus(""))
        assertEquals(null, ImageToolCard.narrowToolCallStatus(null))
    }

    @Test
    fun `path from tool input respects key priority and skips blanks`() {
        assertEquals("/a.png", ImageToolCard.pathFromToolInput("""{"file_path":"/a.png","path":"/b.png"}"""))
        assertEquals("/b.png", ImageToolCard.pathFromToolInput("""{"path":"/b.png","filename":"c.png"}"""))
        assertEquals("c.png", ImageToolCard.pathFromToolInput("""{"filename":"c.png","url":"https://x/c.png"}"""))
        assertEquals("https://x/d.png", ImageToolCard.pathFromToolInput("""{"url":"https://x/d.png","uri":"u"}"""))
        assertEquals("u", ImageToolCard.pathFromToolInput("""{"uri":"  u  "}"""))
        // A blank earlier field falls through to the next key.
        assertEquals("/b.png", ImageToolCard.pathFromToolInput("""{"file_path":"   ","path":"/b.png"}"""))
        // Non-string values are ignored.
        assertEquals("/b.png", ImageToolCard.pathFromToolInput("""{"file_path":12,"path":"/b.png"}"""))
        assertEquals("/b.png", ImageToolCard.pathFromToolInput("""{"file_path":null,"path":"/b.png"}"""))
        assertNull(ImageToolCard.pathFromToolInput("not json"))
        assertNull(ImageToolCard.pathFromToolInput("[1,2]"))
        assertNull(ImageToolCard.pathFromToolInput("\"just a string\""))
        assertNull(ImageToolCard.pathFromToolInput("""{"file_path":""}"""))
        assertNull(ImageToolCard.pathFromToolInput(null))
        assertNull(ImageToolCard.pathFromToolInput("   "))
    }

    @Test
    fun `image card label prefers the input path over title and tool name`() {
        assertEquals(
            "Page Capture",
            ImageToolCard.imageCardLabel("Read", "Read", """{"file_path":"/tmp/shots/page-capture.png"}"""),
        )
        // Windows drive letters must not be treated as a URL scheme.
        assertEquals("X", ImageToolCard.imageCardLabel("Read", "Read", """{"file_path":"C:\\shots\\x.png"}"""))
        assertEquals(
            "Shot 1",
            ImageToolCard.imageCardLabel(null, "Read", """{"url":"https://example.com/a/b/shot_1.png"}"""),
        )
        // Root URL keeps the host (no extension strip).
        assertEquals(
            "example.com",
            ImageToolCard.imageCardLabel("Read tool", "Read", """{"url":"https://example.com/"}"""),
        )
        assertEquals(
            "My Shot 2",
            ImageToolCard.imageCardLabel(null, "Read", """{"file_path":"/tmp/my shot_2.png"}"""),
        )
    }

    @Test
    fun `label humanizes urls with percent decoding and keeps malformed escapes`() {
        assertEquals(
            "My Shot",
            ImageToolCard.labelFromPathOrUrl("https://example.com/a/my%20shot.png"),
        )
        // `+` stays literal, and a malformed percent escape falls back to the raw leaf.
        assertEquals("A+B", ImageToolCard.labelFromPathOrUrl("https://example.com/a/a+b.png"))
        assertEquals("100%", ImageToolCard.labelFromPathOrUrl("https://example.com/a/100%.png"))
        assertEquals("My Screenshot 2024", ImageToolCard.humanizeSegment("my-screenshot_2024.png"))
    }

    @Test
    fun `image card label falls back to title then tool name and skips generator titles`() {
        assertEquals("Read file", ImageToolCard.imageCardLabel("Read file", "Read", null))
        assertEquals("Read", ImageToolCard.imageCardLabel("Image generation", "Read", null))
        assertEquals("Read", ImageToolCard.imageCardLabel("  ", "Read", """{"file_path":"/"}"""))
        assertEquals("Read", ImageToolCard.imageCardLabel(null, "Read", "not json"))
        assertNull(ImageToolCard.imageCardLabel("Image generation", "Image generation", null))
        assertNull(ImageToolCard.imageCardLabel(null, null, null))
    }

    @Test
    fun `image card text splits revised prompt and tool output`() {
        assertEquals(ImageToolCard.CardText(null, null), ImageToolCard.imageCardText("Read", null))
        assertEquals(ImageToolCard.CardText(null, null), ImageToolCard.imageCardText("Read", "   "))
        assertEquals(
            ImageToolCard.CardText("a cat", null),
            ImageToolCard.imageCardText("Read", "Revised prompt: a cat"),
        )
        assertEquals(
            ImageToolCard.CardText(null, null),
            ImageToolCard.imageCardText("Read", "  Revised prompt:   "),
        )
        assertEquals(
            ImageToolCard.CardText("draw a cat", null),
            ImageToolCard.imageCardText("Image generation", "  draw a cat  "),
        )
        assertEquals(
            ImageToolCard.CardText(null, "file contents"),
            ImageToolCard.imageCardText("Read", "file contents"),
        )
        assertEquals(
            ImageToolCard.CardText(null, "output"),
            ImageToolCard.imageCardText(null, "output"),
        )
    }

    @Test
    fun `preview containing an image probe is dropped`() {
        val data = "A".repeat(100)
        val images = listOf(img(data))
        assertNull(ImageToolCard.previewWithoutImageBytes(data, images))
        assertNull(ImageToolCard.previewWithoutImageBytes("prefix $data suffix", images))
        assertNull(
            ImageToolCard.previewWithoutImageBytes(data, listOf(img("B".repeat(80)), img(data))),
        )
        // A preview shorter than the 64-char probe is kept.
        val short = "short"
        assertEquals(short, ImageToolCard.previewWithoutImageBytes(short, listOf(img(short))))
        val sixtyThree = "A".repeat(63)
        assertEquals(sixtyThree, ImageToolCard.previewWithoutImageBytes(sixtyThree, listOf(img(sixtyThree))))
        assertEquals("other text", ImageToolCard.previewWithoutImageBytes("other text", images))
        assertNull(ImageToolCard.previewWithoutImageBytes(null, images))
        assertNull(ImageToolCard.previewWithoutImageBytes("", images))
    }

    @Test
    fun `valid images require both data and mime`() {
        val good = img("A")
        assertEquals(
            listOf(good),
            ImageToolCard.validImages(listOf(good, img("", "image/png"), img("B", ""))),
        )
        assertEquals(emptyList<ImageData>(), ImageToolCard.validImages(emptyList()))
    }

    @Test
    fun `paired tool result images adapt into one image part per image`() {
        val parts = MessageRender.adaptTurn(
            turn(
                listOf(
                    ContentBlock.ToolUse("t1", "Read", """{"file_path":"/tmp/shots/page-capture.png"}"""),
                    ContentBlock.ToolResult(
                        "t1",
                        "Revised prompt: a tidy diagram",
                        false,
                        listOf(img("img1"), img("img2")),
                    ),
                ),
            ),
        )
        assertEquals(2, parts.size)
        assertTrue(parts.all { it is RenderPart.Image })
        val first = parts[0] as RenderPart.Image
        val second = parts[1] as RenderPart.Image
        assertEquals("img1", first.image?.data)
        assertEquals("img2", second.image?.data)
        assertEquals("Page Capture", first.label)
        assertEquals("Page Capture", second.label)
        assertEquals("a tidy diagram", first.caption)
        assertEquals("a tidy diagram", second.caption)
        assertNull(first.outputText)
        assertNull(second.outputText)
        assertTrue(parts.none { it is RenderPart.Tool || it is RenderPart.ToolGroup })
    }

    @Test
    fun `output text rides only the first image of a multi-image result`() {
        val parts = MessageRender.adaptTurn(
            turn(
                listOf(
                    ContentBlock.ToolUse("t1", "Read", """{"file_path":"/tmp/a.png"}"""),
                    ContentBlock.ToolResult("t1", "page loaded", false, listOf(img("img1"), img("img2"))),
                ),
            ),
        )
        assertEquals(2, parts.size)
        val first = parts[0] as RenderPart.Image
        val second = parts[1] as RenderPart.Image
        assertEquals("page loaded", first.outputText)
        assertNull(second.outputText)
        assertNull(first.caption)
        assertEquals("A", first.label)
    }

    @Test
    fun `tool result without usable images stays a tool card`() {
        val textOnly = MessageRender.adaptTurn(
            turn(
                listOf(
                    ContentBlock.ToolUse("t1", "Read", """{"file_path":"/a.png"}"""),
                    ContentBlock.ToolResult("t1", "ok", false),
                ),
            ),
        )
        val vm = (textOnly.single() as RenderPart.Tool).vm
        assertEquals("Read", vm.rawName)

        val badImages = MessageRender.adaptTurn(
            turn(
                listOf(
                    ContentBlock.ToolUse("t1", "Read", """{"file_path":"/a.png"}"""),
                    ContentBlock.ToolResult("t1", "ok", false, listOf(img(""), img("data", ""))),
                ),
            ),
        )
        assertTrue(badImages.single() is RenderPart.Tool)
    }

    @Test
    fun `orphan tool result renders only its first image`() {
        val parts = MessageRender.adaptTurn(
            turn(
                listOf(
                    ContentBlock.ToolResult("t9", "agent output", false, listOf(img("first"), img("second"))),
                ),
            ),
        )
        assertEquals(1, parts.size)
        val image = parts.single() as RenderPart.Image
        assertEquals("first", image.image?.data)
        assertNull(image.label)
        assertEquals("agent output", image.outputText)
    }

    @Test
    fun `orphan tool result with only bad images stays a tool card`() {
        val parts = MessageRender.adaptTurn(
            turn(listOf(ContentBlock.ToolResult("t9", "err", true, listOf(img("", "image/png"))))),
        )
        assertTrue(parts.single() is RenderPart.Tool)
    }

    @Test
    fun `image parts break tool runs so they never fold into a group`() {
        val parts = MessageRender.adaptTurn(
            turn(
                listOf(
                    ContentBlock.ToolUse("t0", "Bash", """{"command":"ls"}"""),
                    ContentBlock.ToolResult("t0", "ok", false),
                    ContentBlock.ToolUse("t1", "Read", """{"file_path":"/a.png"}"""),
                    ContentBlock.ToolResult("t1", "", false, listOf(img("A"))),
                    ContentBlock.ToolUse("t2", "Bash", """{"command":"pwd"}"""),
                    ContentBlock.ToolResult("t2", "ok", false),
                ),
            ),
        )
        assertEquals(3, parts.size)
        assertTrue(parts[0] is RenderPart.Tool)
        assertTrue(parts[1] is RenderPart.Image)
        assertTrue(parts[2] is RenderPart.Tool)
        assertTrue(parts.none { it is RenderPart.ToolGroup })
    }

    @Test
    fun `image generation adapts to an image or falls back to its prompt text`() {
        val withImage = MessageRender.adaptTurn(
            turn(listOf(ContentBlock.ImageGeneration("a tidy cat", img("cat")))),
        )
        val image = withImage.single() as RenderPart.Image
        assertEquals("cat", image.image?.data)
        assertEquals("a tidy cat", image.caption)

        val promptOnly = MessageRender.adaptTurn(
            turn(listOf(ContentBlock.ImageGeneration("only prompt", null))),
        )
        assertEquals(listOf(RenderPart.Text("only prompt")), promptOnly)

        val badImage = MessageRender.adaptTurn(
            turn(listOf(ContentBlock.ImageGeneration("still prompt", img("", "image/png")))),
        )
        assertEquals(listOf(RenderPart.Text("still prompt")), badImage)

        // No usable image and no prompt → nothing renders.
        assertEquals(emptyList<RenderPart>(), MessageRender.adaptTurn(turn(listOf(ContentBlock.ImageGeneration(null, null)))))
        assertEquals(emptyList<RenderPart>(), MessageRender.adaptTurn(turn(listOf(ContentBlock.ImageGeneration("", null)))))
    }
}
