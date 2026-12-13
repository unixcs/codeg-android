package app.codeg.android.core.ota

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.plugins.timeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.utils.io.core.isEmpty
import io.ktor.utils.io.core.readBytes
import io.ktor.utils.io.readRemaining
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 批v208 OTA network layer (方案 A): GitHub Releases is the update source —
 * the repo is public, so checks are anonymous (`api.github.com`, 60 req/h
 * per IP; the app checks at startup and on demand, nowhere near the cap).
 *
 * Downloads stream chunk-by-chunk exactly like
 * [app.codeg.android.core.network.CodegClient.downloadWorkspace] (批v201 OOM
 * lesson: never materialize a body) with a truncation check against
 * Content-Length, then verify against the release's `.sha256` asset before
 * anything is handed to PackageInstaller — GitHub edge caches have served
 * stale assets before, and an APK with the right name but wrong bytes must
 * never reach the installer.
 */
@Singleton
class OtaClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: HttpClient,
) {

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchLatestRelease(): GitHubRelease {
        val text = http.get(LATEST_RELEASE_URL) {
            header(HttpHeaders.Accept, "application/vnd.github+json")
            header(HttpHeaders.UserAgent, USER_AGENT)
            timeout {
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
                socketTimeoutMillis = SOCKET_TIMEOUT_MS
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
            }
        }.let { response ->
            val status = response.status.value
            if (status !in 200..299) {
                throw OtaException(OtaErrorKind.HTTP, "GitHub API HTTP $status")
            }
            response.bodyAsText()
        }
        return runCatching { json.decodeFromString(GitHubRelease.serializer(), text) }
            .getOrElse { throw OtaException(OtaErrorKind.PARSE, "GitHub release parse failed") }
    }

    /**
     * Stream [url] into [target], reporting progress every [progressStepBytes].
     * Returns bytes written; throws on truncation vs Content-Length.
     */
    suspend fun download(
        url: String,
        target: File,
        progressStepBytes: Long = 512 * 1024,
        onProgress: (written: Long, total: Long?) -> Unit = { _, _ -> },
    ): Long {
        var written = 0L
        var lastReport = -1L
        // 批v209: per-request timeouts — the injected client's engine defaults
        // (~30s) strangled real downloads on the phone (0 MB + raw error). The
        // APK is tens of MB over whatever route reaches GitHub; 15 min request
        // ceiling, 60 s between-chunk floor, fail fast on connect.
        http.prepareGet(url) {
            header(HttpHeaders.UserAgent, USER_AGENT)
            timeout {
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
                socketTimeoutMillis = SOCKET_TIMEOUT_MS
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
            }
        }.execute { response ->
            val status = response.status.value
            if (status !in 200..299) throw OtaException(OtaErrorKind.HTTP, "Download HTTP $status")
            val expected = response.contentLength()?.takeIf { it > 0 }
            onProgress(0, expected)
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(64 * 1024)
            target.parentFile?.mkdirs()
            target.outputStream().buffered().use { out ->
                while (!channel.isClosedForRead) {
                    val packet = channel.readRemaining(buffer.size.toLong())
                    while (!packet.isEmpty) {
                        val bytes = packet.readBytes()
                        out.write(bytes)
                        written += bytes.size
                        if (written - lastReport >= progressStepBytes) {
                            lastReport = written
                            onProgress(written, expected)
                        }
                    }
                }
            }
            if (expected != null && written != expected) {
                throw OtaException(OtaErrorKind.NETWORK, "Download truncated ($written of $expected bytes)")
            }
        }
        return written
    }

    suspend fun fetchSha256(url: String): String {
        val text = http.get(url) {
            header(HttpHeaders.UserAgent, USER_AGENT)
            timeout {
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
                socketTimeoutMillis = SOCKET_TIMEOUT_MS
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
            }
        }.let { response ->
            val status = response.status.value
            if (status !in 200..299) throw OtaException(OtaErrorKind.HTTP, "SHA-256 fetch HTTP $status")
            response.bodyAsText()
        }
        return OtaModels.parseSha256(text)
            ?: throw OtaException(OtaErrorKind.NO_SHA, "SHA-256 asset unparseable")
    }

    /** Streaming digest of [file] compared against [expected]; throws on mismatch. */
    fun verifySha256(file: File, expected: String) {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(expected, ignoreCase = true)) {
            throw OtaException(OtaErrorKind.MISMATCH, "SHA-256 mismatch")
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 30_000L
        private const val SOCKET_TIMEOUT_MS = 60_000L
        private const val REQUEST_TIMEOUT_MS = 15L * 60_000L
        const val LATEST_RELEASE_URL =
            "https://api.github.com/repos/unixcs/codeg-android/releases/latest"
        const val USER_AGENT = "codeg-android-ota"
    }
}
