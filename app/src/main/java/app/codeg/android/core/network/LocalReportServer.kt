package app.codeg.android.core.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * fengx.81: loopback-only HTTP server that hosts ONE workspace HTML report so
 * any browser (Via / Edge / Chrome / 系统浏览器) can open it through a plain
 * http:// URL. The system share sheet never surfaces browsers for a file
 * share, and a content:// ACTION_VIEW is single-file — a report's relative
 * image paths would all break. Serving the report over http fixes both: every
 * browser handles http, and sibling resources resolve against the report URL
 * and are fetched lazily through [LocalReportServer.start]'s resourceProvider
 * (the workspace download RPC).
 *
 * Security shape: binds 127.0.0.1 only, random port, and every route sits
 * behind a 96-bit random token in the URL path — nothing on the LAN can
 * connect and other local apps can't guess the path. `..` segments (raw or
 * percent-encoded) are rejected before any provider call, so a report can
 * never walk outside its own directory.
 *
 * Lifecycle: one active instance app-wide ([ReportServerHolder]) — starting a
 * new report stops the previous one, so an old browser tab simply 404s (its
 * token died) instead of serving stale content. A watchdog closes the socket
 * after [IDLE_TIMEOUT_MS] without a request; process death ends it anyway.
 */
class LocalReportServer {

    private var serverSocket: ServerSocket? = null
    private var handlerScope: CoroutineScope? = null
    private var watchdogJob: kotlinx.coroutines.Job? = null
    private var token: String = ""
    private var reportFileName: String? = null
    private var htmlProvider: (suspend () -> ByteArray?)? = null
    private var resourceProvider: (suspend (String) -> Pair<ByteArray, String>?)? = null
    private val lastAccessMs = AtomicLong(0L)
    private val cacheLock = Any()
    // Access-ordered memo of already-fetched resources (bytes + mime pairs):
    // a browser re-requests images on every re-render; without this each
    // re-render re-downloads. Values are the full provider payload so a hit
    // needs no re-resolution of the mime.
    private val resourceCache = object : LinkedHashMap<String, Pair<ByteArray, String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<ByteArray, String>>): Boolean =
            size > CACHE_MAX_ENTRIES
    }

    /**
     * Bind and start serving. Returns the public URL
     * `http://127.0.0.1:<port>/<token>/` (the report itself). Any previous
     * server on this instance (or on the holder) is stopped first.
     */
    suspend fun start(
        htmlProvider: suspend () -> ByteArray?,
        resourceProvider: suspend (String) -> Pair<ByteArray, String>?,
        reportFileName: String? = null,
    ): String {
        stop()
        token = newToken()
        this.reportFileName = reportFileName
        this.htmlProvider = htmlProvider
        this.resourceProvider = resourceProvider
        val socket = withContext(Dispatchers.IO) {
            ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        }
        serverSocket = socket
        lastAccessMs.set(System.currentTimeMillis())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        handlerScope = scope
        val acceptThread = Thread({
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break // socket closed by stop() — the normal exit
                }
                scope.launch { handleConnection(client) }
            }
        }, "codeg-report-server")
        acceptThread.isDaemon = true
        acceptThread.start()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(IDLE_CHECK_INTERVAL_MS)
                if (System.currentTimeMillis() - lastAccessMs.get() >= IDLE_TIMEOUT_MS) {
                    stop()
                    break
                }
            }
        }
        return "http://127.0.0.1:${socket.localPort}/$token/"
    }

    /** Close the socket, kill handlers and drop all state. Idempotent. */
    fun stop() {
        watchdogJob?.cancel()
        watchdogJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        handlerScope?.cancel()
        handlerScope = null
        htmlProvider = null
        resourceProvider = null
        synchronized(cacheLock) { resourceCache.clear() }
    }

    private suspend fun handleConnection(socket: Socket) {
        lastAccessMs.set(System.currentTimeMillis())
        try {
            socket.soTimeout = SOCKET_TIMEOUT_MS
            socket.use { s ->
                val input = BufferedInputStream(s.getInputStream())
                val output = s.getOutputStream()
                val request = parseRequest(input)
                when {
                    request == null -> writeResponse(output, 400, "text/plain; charset=utf-8", "bad request".encodeToByteArray())
                    request.method != "GET" -> writeResponse(output, 405, "text/plain; charset=utf-8", "GET only".encodeToByteArray())
                    else -> when (val route = parseReportRequest(request.path, token, reportFileName)) {
                        null -> writeResponse(output, 404, "text/plain; charset=utf-8", "not found".encodeToByteArray())
                        is ReportRoute.Html -> serveHtml(output)
                        is ReportRoute.Resource -> serveResource(output, route.resourcePath)
                    }
                }
            }
        } catch (_: Exception) {
            // Best-effort: a browser that walked away mid-response just sees a
            // truncated body. No logging — this fires on every closed tab.
        }
    }

    private suspend fun serveHtml(output: java.io.OutputStream) {
        val body = htmlProvider?.invoke()
        // A slow report fetch shouldn't count as idleness for the watchdog.
        lastAccessMs.set(System.currentTimeMillis())
        if (body == null) {
            writeResponse(output, 500, "text/plain; charset=utf-8", "report unavailable".encodeToByteArray())
        } else {
            writeResponse(output, 200, "text/html; charset=utf-8", body)
        }
    }

    private suspend fun serveResource(output: java.io.OutputStream, resourcePath: String) {
        val cached = synchronized(cacheLock) { resourceCache[resourcePath] }
        val payload = cached ?: resourceProvider?.invoke(resourcePath)
        // Same as above: the fetch itself doesn't count toward the idle timer —
        // a 20MB resource on a slow network used to race the watchdog.
        lastAccessMs.set(System.currentTimeMillis())
        if (payload == null) {
            writeResponse(output, 404, "text/plain; charset=utf-8", "not found".encodeToByteArray())
            return
        }
        if (cached == null && payload.first.size <= RESOURCE_CACHE_MAX_BYTES) {
            synchronized(cacheLock) { resourceCache[resourcePath] = payload }
        }
        val mime = payload.second
        val contentType = if (mime.startsWith("text/") && !mime.contains("charset")) "$mime; charset=utf-8" else mime
        writeResponse(output, 200, contentType, payload.first)
    }

    private class RawRequest(val method: String, val path: String)

    private fun parseRequest(input: BufferedInputStream): RawRequest? {
        val line = readLineLimited(input) ?: return null
        val parts = line.split(' ')
        if (parts.size < 2 || parts[0].isEmpty() || parts[1].isEmpty()) return null
        // Drain the header block up to the blank line — bounded so a hostile
        // peer can't hold the connection open forever on header spam.
        var seen = 0
        while (seen < 128) {
            val header = readLineLimited(input) ?: break
            if (header.isEmpty()) break
            seen++
        }
        return RawRequest(parts[0].uppercase(), parts[1])
    }

    /**
     * One CRLF/LF line, ISO-8859-1 (request lines are ASCII + percent-encoded
     * UTF-8 — nothing here is ever decoded as raw non-ASCII), capped so a
     * hostile peer can't stream an endless line into memory. Null = stream
     * ended before any byte of the line.
     */
    private fun readLineLimited(input: BufferedInputStream, max: Int = 8192): String? {
        val buffer = ByteArrayOutputStream(80)
        var count = 0
        // String(ByteArray, Charset), not BAOS.toString(Charset) — that
        // overload needs API 33 and minSdk is 28.
        fun decoded(): String = String(buffer.toByteArray(), Charsets.ISO_8859_1)
        while (count < max) {
            val byte = input.read()
            if (byte == -1) {
                return if (count == 0) {
                    null
                } else {
                    decoded().trimEnd('\r')
                }
            }
            if (byte == '\n'.code) {
                return decoded().trimEnd('\r')
            }
            buffer.write(byte)
            count++
        }
        return decoded().trimEnd('\r')
    }

    private fun writeResponse(output: java.io.OutputStream, status: Int, contentType: String, body: ByteArray) {
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            500 -> "Internal Server Error"
            else -> "Error"
        }
        val head = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: private, max-age=60\r\n" +
            "Connection: close\r\n" +
            "\r\n"
        try {
            output.write(head.encodeToByteArray())
            if (body.isNotEmpty()) output.write(body)
            output.flush()
        } catch (_: Exception) {
            // peer hung up — nothing to do
        }
    }

    private companion object {
        const val SOCKET_TIMEOUT_MS = 15_000
        const val IDLE_TIMEOUT_MS = 10 * 60_000L
        const val IDLE_CHECK_INTERVAL_MS = 30_000L
        // 16 × 2MB budget — big images are streamed fresh on re-render rather
        // than cached; only the small assets that re-request constantly stay.
        const val CACHE_MAX_ENTRIES = 16
        const val RESOURCE_CACHE_MAX_BYTES = 2 * 1024 * 1024

        fun newToken(): String {
            val bytes = ByteArray(12)
            java.security.SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

// ---- shared path-routing limits (used by the top-level functions below) ----
internal const val REPORT_PATH_MAX_LENGTH = 512
internal const val REPORT_MAX_SEGMENTS = 24
internal const val REPORT_SEGMENT_MAX_LENGTH = 96

internal sealed class ReportRoute {
    object Html : ReportRoute()
    data class Resource(val resourcePath: String) : ReportRoute()
}

/**
 * Route a request path (already stripped of scheme/host) against [token].
 * Shapes: `/<token>` and `/<token>/` → the report; `/<token>/<name>` → the
 * report only when `<name>` matches the report's own file name
 * ([reportFileName]); anything else — sibling `styles.css`, deeper
 * `images/x.png` — → a relative resource under the report's directory.
 * Returns null (404) for a token mismatch, traversal attempts (`..`, encoded
 * or raw), backslashes, or an over-long path. Per-segment percent-decoding
 * happens BEFORE validation, so `%2F..%2F` cannot smuggle a separator past
 * the check; a literal `+` in a name is NOT turned into a space (path
 * segments are not form-encoded).
 */
internal fun parseReportRequest(
    rawPath: String,
    token: String,
    reportFileName: String? = null,
): ReportRoute? {
    if (token.isBlank()) return null
    val path = rawPath.substringBefore('?')
    val expectedPrefix = "/$token/"
    val stripped = when {
        path == "/$token" -> ""
        path.startsWith(expectedPrefix) -> path.removePrefix(expectedPrefix)
        else -> return null
    }
    if (stripped.isEmpty()) return ReportRoute.Html
    if (stripped.length > REPORT_PATH_MAX_LENGTH) return null
    val rawSegments = stripped.split('/')
    if (rawSegments.size > REPORT_MAX_SEGMENTS) return null
    return when (val segments = decodeAndValidateSegments(rawSegments)) {
        null -> null
        // The report itself (bare URL, ./<own name>, #anchors). A named
        // single segment that isn't the report's own file is a sibling
        // resource (styles.css, a linked page) — serve it as one.
        else -> if (segments.size == 1 && segments[0] == reportFileName) {
            ReportRoute.Html
        } else {
            ReportRoute.Resource(segments.joinToString("/"))
        }
    }
}

/**
 * Percent-decode each raw segment and enforce per-segment sanity: non-empty,
 * not `.`/`..`, no `/` or `\` sneaking in via encoding, bounded length.
 * Returns null when any segment fails — the caller 404s.
 */
internal fun decodeAndValidateSegments(raw: List<String>): List<String>? {
    if (raw.isEmpty()) return null
    val out = ArrayList<String>(raw.size)
    for (segment in raw) {
        // A fully-encoded segment can approach 3× its decoded length; beyond
        // that it can't decode to something legal, so reject early.
        if (segment.length > REPORT_SEGMENT_MAX_LENGTH * 3) return null
        val decoded = decodePathSegment(segment) ?: return null
        if (decoded.isEmpty() || decoded == "." || decoded == "..") return null
        if (decoded.contains('/') || decoded.contains('\\')) return null
        if (decoded.length > REPORT_SEGMENT_MAX_LENGTH) return null
        out.add(decoded)
    }
    return out
}

/** Minimal %XX decoder — deliberately NOT URLDecoder, whose `+`→space rule
 *  is form-encoding only and would corrupt filenames containing `+`. */
private fun decodePathSegment(segment: String): String? {
    if (!segment.contains('%')) {
        // Raw non-ASCII bytes (ISO-8859-1 0x80-0xFF from the request line) are
        // a browser that skipped percent-encoding — refuse rather than let a
        // UTF-8 misread of them become a path piece.
        if (segment.any { it.code > 0x7F }) return null
        return segment
    }
    val buffer = ByteArrayOutputStream(segment.length)
    var i = 0
    while (i < segment.length) {
        val c = segment[i]
        if (c.code > 0x7F) return null
        if (c == '%') {
            // need two more chars for %XX
            if (i + 3 > segment.length) return null
            val hex = segment.substring(i + 1, i + 3).toIntOrNull(16) ?: return null
            buffer.write(hex)
            i += 3
        } else {
            buffer.write(c.code)
            i++
        }
    }
    return runCatching { buffer.toString("UTF-8") }.getOrNull()
}

/**
 * Join the report's workspace directory with a validated relative resource
 * path. [relative] arrives already validated by [decodeAndValidateSegments]
 * when it came off the wire; direct callers (the fetch lambda) re-run the
 * checks here so no path can skip them. Null = refuse (don't fetch).
 */
internal fun joinReportResourcePath(reportDir: String, relative: String): String? {
    if (relative.isBlank() || relative.length > REPORT_PATH_MAX_LENGTH) return null
    val segments = relative.split('/')
    if (segments.any { it.isBlank() || it == "." || it == ".." || it.contains('\\') }) return null
    return if (reportDir.isEmpty()) segments.joinToString("/") else "$reportDir/${segments.joinToString("/")}"
}

/**
 * The one server the app serves reports through. Starting a report stops the
 * previous one; the idle watchdog inside [LocalReportServer] eventually closes
 * the socket when the user never comes back. ViewModel onCleared does NOT
 * stop it — the browser keeps reading for a while after the app is backgrounded.
 */
object ReportServerHolder {
    @Volatile
    private var active: LocalReportServer? = null

    // A monitor held across the withContext(IO) suspension in start() would
    // block every other suspend caller for the whole bind — Mutex doesn't.
    private val startMutex = Mutex()

    suspend fun start(
        htmlProvider: suspend () -> ByteArray?,
        resourceProvider: suspend (String) -> Pair<ByteArray, String>?,
        reportFileName: String? = null,
    ): String = startMutex.withLock {
        active?.stop()
        val server = LocalReportServer()
        val url = server.start(htmlProvider, resourceProvider, reportFileName)
        active = server
        url
    }

    /** Idempotent, unsynchronized: LocalReportServer.stop() is safe to race. */
    fun stop() {
        active?.stop()
        active = null
    }
}
