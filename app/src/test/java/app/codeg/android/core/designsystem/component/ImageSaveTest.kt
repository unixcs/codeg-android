package app.codeg.android.core.designsystem.component

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM rules for saving inline chat images to the gallery. */
class ImageSaveTest {

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `infer image mime from magic bytes`() {
        assertEquals("image/png", inferImageMime(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A)))
        assertEquals("image/jpeg", inferImageMime(bytes(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals("image/gif", inferImageMime("GIF87a".toByteArray()))
        assertEquals(
            "image/webp",
            inferImageMime("RIFF".toByteArray() + byteArrayOf(0, 0, 0, 0) + "WEBP".toByteArray()),
        )
        assertEquals("image/bmp", inferImageMime("BM".toByteArray() + ByteArray(10)))
        // Magic bytes win over a conflicting fallback hint.
        assertEquals("image/png", inferImageMime(bytes(0x89, 0x50, 0x4E, 0x47), "image/jpeg"))
    }

    @Test
    fun `infer image mime handles short or unknown bytes with fallback`() {
        assertEquals("image/png", inferImageMime(ByteArray(0)))
        assertEquals("image/png", inferImageMime(bytes(0x89, 0x50)))
        assertEquals("image/png", inferImageMime("hello".toByteArray()))
        // RIFF without the WEBP tag is not WebP.
        assertEquals("image/png", inferImageMime("RIFF".toByteArray() + ByteArray(8)))
        assertEquals("image/webp", inferImageMime("hello".toByteArray(), " image/WebP "))
        assertEquals("image/png", inferImageMime("hello".toByteArray(), "application/pdf"))
        assertEquals("image/png", inferImageMime("hello".toByteArray(), null))
    }

    @Test
    fun `image file extension maps mime types`() {
        assertEquals("png", imageFileExtension("image/png"))
        assertEquals("jpg", imageFileExtension("image/jpeg"))
        assertEquals("jpg", imageFileExtension("image/jpg"))
        assertEquals("gif", imageFileExtension("image/gif"))
        assertEquals("webp", imageFileExtension("image/webp"))
        assertEquals("bmp", imageFileExtension("image/bmp"))
        assertEquals("jpg", imageFileExtension(" IMAGE/JPEG "))
        assertEquals("png", imageFileExtension("image/unknown"))
    }

    @Test
    fun `generated save file name carries timestamp suffix and extension`() {
        val base = imageSaveFileName("image/png", now = 1_700_000_000_000L)
        assertTrue(base.matches(Regex("Codeg_\\d{8}_\\d{6}\\.png")))
        val withSuffix = imageSaveFileName("image/jpeg", now = 1_700_000_000_000L, suffix = "shot 1")
        assertTrue(withSuffix.matches(Regex("Codeg_\\d{8}_\\d{6}_shot1\\.jpg")))
        // A suffix that sanitizes to empty is dropped rather than leaving a trailing underscore.
        val blankSuffix = imageSaveFileName("image/webp", now = 1_700_000_000_000L, suffix = "!!!")
        assertTrue(blankSuffix.matches(Regex("Codeg_\\d{8}_\\d{6}\\.webp")))
    }

    @Test
    fun `save name keeps safe names and forces the real extension`() {
        assertEquals("screenshot.png", imageSaveName("image/png", "screenshot.png"))
        assertEquals("photo.jpg", imageSaveName("image/jpeg", "photo.JPEG"))
        assertEquals("shot.jpg", imageSaveName("image/jpeg", "shot.png"))
        assertEquals("shot.png", imageSaveName("image/png", "shot"))
        // A genuine file literally named document.txt stays (the sentinel check is exact).
        assertEquals("document.png", imageSaveName("image/png", "document.txt"))
    }

    @Test
    fun `save name strips traversal and sanitizes control characters`() {
        assertEquals("evil.png", imageSaveName("image/png", "../../evil.png"))
        assertEquals("b.png", imageSaveName("image/png", "a/b.png"))
        assertEquals("x.png", imageSaveName("image/png", """C:\shots\x.png"""))
        assertEquals("bad_.png", imageSaveName("image/png", "bad\u0001.png"))
    }

    @Test
    fun `save name returns null for empty or sentinel-only names`() {
        assertNull(imageSaveName("image/png", null))
        assertNull(imageSaveName("image/png", ""))
        assertNull(imageSaveName("image/png", "   "))
        assertNull(imageSaveName("image/png", "../"))
        assertNull(imageSaveName("image/png", ".."))
        assertNull(imageSaveName("image/png", "."))
    }

    @Test
    fun `save name truncates long names keeping the extension`() {
        val long = "很长的图片".repeat(20) + ".png"
        val saved = imageSaveName("image/png", long)!!
        assertEquals(60, saved.codePointCount(0, saved.length))
        assertTrue(saved.endsWith(".png"))
    }
}
