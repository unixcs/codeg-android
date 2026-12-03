package app.codeg.android.feature.sessiondetail.timeline

import app.codeg.android.core.model.ContentBlock
import app.codeg.android.core.model.ImageData
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 批v207: a user message's images must page across the WHOLE message in the
 * fullscreen viewer (they used to open one locked single-image dialog each).
 * Pins the block→page mapping the group viewer is built on: composer sends one
 * Image block per attachment (SessionDetailViewModel), ImageGeneration blocks
 * count only when they actually produced an image.
 */
class UserMessageViewerTest {

    private fun img(data: String) = ImageData(data = data)

    @Test
    fun `images map to consecutive viewer pages across block kinds`() {
        val blocks = listOf(
            ContentBlock.Text("看这三张"),
            ContentBlock.Image(img("a")),
            ContentBlock.Text("…"),
            ContentBlock.ImageGeneration(revisedPrompt = "prompt", image = img("b")),
            ContentBlock.ImageGeneration(revisedPrompt = "failed gen", image = null),
            ContentBlock.Image(img("c")),
        )
        assertEquals(listOf("a", "b", "c"), messageViewerImages(blocks).map { it.data })
        assertEquals(listOf(-1, 0, -1, 1, -1, 2), viewerPageIndexByBlock(blocks).toList())
    }

    @Test
    fun `message without images maps nothing`() {
        val blocks = listOf(ContentBlock.Text("hello"), ContentBlock.Text("world"))
        assertEquals(emptyList<ImageData>(), messageViewerImages(blocks))
        assertEquals(listOf(-1, -1), viewerPageIndexByBlock(blocks).toList())
    }

    @Test
    fun `single image message opens at its own page`() {
        val blocks = listOf(
            ContentBlock.Text("hi"),
            ContentBlock.Image(img("only")),
        )
        assertEquals(0, viewerPageIndexByBlock(blocks)[1])
        assertEquals(listOf("only"), messageViewerImages(blocks).map { it.data })
    }
}
