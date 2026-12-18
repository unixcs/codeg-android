package app.codeg.android.feature.sessiondetail.rendering

import app.codeg.android.core.model.ImageData
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure helpers for image-bearing tool cards — port of the web
 * `src/lib/image-tool-label.ts` + the image-result rules in
 * `ai-elements-adapter.ts` / `conversation-runtime-store.ts`.
 *
 * Codex image generation hardcodes the title "Image generation"; Codeg routes
 * ANY image-bearing tool (Read of a PNG, a screenshot, a fetched resource)
 * through the same card. The card must show the filename/URL slug the agent
 * already knew when it has one, and fall back to the tool's own name only
 * when it does not. Kept Android-free so it can be unit-tested on the JVM.
 */
internal object ImageToolCard {

    data class CardText(val revisedPrompt: String?, val outputText: String?)

    private const val IMAGE_GENERATION_TITLE = "image generation"
    private const val REVISED_PROMPT_PREFIX = "Revised prompt:"
    private const val IMAGE_BYTES_PROBE = 64

    private val URL_SCHEME = Regex("^[a-z][a-z0-9+.-]+:", RegexOption.IGNORE_CASE)
    private val EXTENSION = Regex("\\.[a-z0-9]{1,8}$", RegexOption.IGNORE_CASE)
    private val SEPARATORS = Regex("[-_]+")
    private val WORD_START = Regex("\\b\\w")
    private val TRAILING_SLASHES = Regex("/+$")

    fun isImageGenerationTitle(title: String?): Boolean =
        title?.trim()?.lowercase() == IMAGE_GENERATION_TITLE

    /** True for a live tool call that should render as an image card: the agent
     *  said it generates images, or the call already carries image frames. */
    fun isImageGenerationToolCall(title: String?, images: List<ImageData>): Boolean =
        isImageGenerationTitle(title) || images.isNotEmpty()

    /** Normalize loose ACP/snapshot statuses to the four card states web draws. */
    fun narrowToolCallStatus(status: String?): String? =
        when (status?.trim()?.lowercase()) {
            "pending" -> "pending"
            "in_progress", "inprogress", "in-progress", "running" -> "in_progress"
            "completed", "done", "success" -> "completed"
            "failed", "error", "cancelled", "canceled" -> "failed"
            else -> null
        }

    /** Filename or URL from a tool's JSON input preview. */
    fun pathFromToolInput(input: String?): String? {
        if (input.isNullOrBlank()) return null
        val parsed = runCatching { Json.parseToJsonElement(input) }.getOrNull() as? JsonObject
            ?: return null
        return listOf("file_path", "path", "filename", "url", "uri")
            .firstNotNullOfOrNull { key ->
                (parsed[key] as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.content
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }
    }

    /**
     * The tool input comes FIRST because it is the only naming signal both
     * renderers hold: the live ACP stream has the agent's `title`, a reloaded
     * conversation keeps only `tool_name` + `input_preview`. Reading the title
     * first made the same Read print differently across a reload.
     */
    fun imageCardLabel(title: String?, toolName: String?, input: String?): String? {
        val fromInput = pathFromToolInput(input)
        if (fromInput != null) {
            val fromPath = labelFromPathOrUrl(fromInput)
            if (fromPath != null) return fromPath
        }
        val trimmedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmedTitle != null && !isImageGenerationTitle(trimmedTitle)) return trimmedTitle

        val trimmedTool = toolName?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmedTool != null && !isImageGenerationTitle(trimmedTool)) return trimmedTool

        return null
    }

    /** Sort the text of an image-bearing tool call into what the card may show. */
    fun imageCardText(title: String?, content: String?): CardText {
        val text = content?.trim()?.takeIf { it.isNotEmpty() } ?: return CardText(null, null)
        if (text.startsWith(REVISED_PROMPT_PREFIX)) {
            val prompt = text.removePrefix(REVISED_PROMPT_PREFIX).trim()
            return CardText(prompt.ifEmpty { null }, null)
        }
        return if (isImageGenerationTitle(title)) {
            CardText(text, null)
        } else {
            CardText(null, text)
        }
    }

    /**
     * Some hosts inline the raw base64 bytes into the text preview; a 64-char
     * slice of any image's data appearing in the preview means the whole preview
     * is just that blob — drop it instead of rendering megabytes of base64.
     */
    fun previewWithoutImageBytes(preview: String?, images: List<ImageData>): String? {
        if (preview.isNullOrEmpty()) return null
        for (image in images) {
            val probe = image.data.take(IMAGE_BYTES_PROBE)
            if (probe.length == IMAGE_BYTES_PROBE && preview.contains(probe)) return null
        }
        return preview
    }

    /** Only images the renderer can actually decode (web: `!img.data || !img.mime_type`). */
    fun validImages(images: List<ImageData>): List<ImageData> =
        images.filter { it.data.isNotEmpty() && it.mimeType.isNotEmpty() }

    /** The heading-worthy part of a filesystem path or URL. */
    fun labelFromPathOrUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        if (URL_SCHEME.containsMatchIn(trimmed)) {
            val parsed = parseUrl(trimmed)
            if (parsed != null) {
                val (path, host) = parsed
                val leaf = path.replace(TRAILING_SLASHES, "")
                    .split('/')
                    .filter { it.isNotEmpty() }
                    .lastOrNull()
                // A root URL has no slug to humanize; the host IS the page name,
                // and it must skip humanizeSegment (whose extension strip would
                // eat the TLD and turn "example.com" into "Example").
                if (leaf == null) return host?.takeIf { it.isNotEmpty() }
                val decoded = decodePercent(leaf)
                return humanizeSegment(decoded).takeIf { it.isNotEmpty() }
            }
        }

        val leaf = trimmed.split('/', '\\').filter { it.isNotEmpty() }.lastOrNull()
        return leaf?.let(::humanizeSegment)?.takeIf { it.isNotEmpty() }
    }

    fun humanizeSegment(segment: String): String {
        val withoutExt = segment.replace(EXTENSION, "")
        val words = withoutExt.replace(SEPARATORS, " ").trim()
        if (words.isEmpty()) return segment
        return WORD_START.replace(words) { it.value.uppercase() }
    }

    /** JS `new URL` equivalent for the fields the label needs. The scheme check
     *  above keeps single-letter Windows drive letters out of this branch. */
    private fun parseUrl(raw: String): Pair<String, String?>? {
        runCatching { URI(raw) }.getOrNull()?.let { uri ->
            val host = uri.host
            if (!host.isNullOrEmpty()) return (uri.rawPath ?: "") to host
        }
        runCatching { URL(raw) }.getOrNull()?.let { url ->
            val host = url.host?.substringBefore(':')?.takeIf { it.isNotEmpty() }
            if (host != null) return url.path.orEmpty() to host
        }
        return null
    }

    /** decodeURIComponent equivalent that leaves `+` alone and keeps the raw
     *  slug on a malformed percent-escape. */
    private fun decodePercent(leaf: String): String =
        runCatching {
            URLDecoder.decode(leaf.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(leaf)
}
