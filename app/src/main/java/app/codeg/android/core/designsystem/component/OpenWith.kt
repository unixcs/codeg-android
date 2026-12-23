package app.codeg.android.core.designsystem.component

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import app.codeg.android.core.network.CodegClient
import app.codeg.android.core.network.ReportServerHolder
import app.codeg.android.core.network.joinReportResourcePath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Stream a workspace file into the app cache, then hand its URI to the system
 * open-with chooser. Streaming avoids the old 10 MB base64 ceiling that made
 * generated videos (and larger audio files) fail before a player ever opened.
 * `resolveOpenWithMime` narrows the chooser so the right player appears first.
 */
suspend fun openWithWorkspaceFile(
    context: Context,
    client: CodegClient,
    rootPath: String,
    path: String,
    fileName: String = path.substringAfterLast('/'),
) {
    val file = downloadWorkspaceToCache(context, client, rootPath, path, fileName, cacheDirName = "open_with")
    val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, resolveOpenWithMime(fileName))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(Intent.createChooser(intent, null))
    } catch (first: Exception) {
        val fallback = Intent(Intent.ACTION_VIEW)
            .setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(Intent.createChooser(fallback, null))
        } catch (second: Exception) {
            second.addSuppressed(first)
            throw second
        }
    }
}

/**
 * Stream a workspace file into a named cache subdirectory and return the local
 * File (批v201: shared by open-with, the binary-doc share path, and the in-app
 * PDF preview — all three need bytes, not the text-only preview RPC). A unique
 * subdirectory keeps repeated opens from clobbering a file another consumer is
 * still reading; entries older than 24h are pruned on every download.
 */
suspend fun downloadWorkspaceToCache(
    context: Context,
    client: CodegClient,
    rootPath: String,
    path: String,
    fileName: String = path.substringAfterLast('/'),
    cacheDirName: String = "open_with",
): File = withContext(Dispatchers.IO) {
    val cachedRoot = File(context.cacheDir, cacheDirName).apply { mkdirs() }
    pruneOldCacheDirs(cachedRoot)
    val dir = File(cachedRoot, UUID.randomUUID().toString()).apply { mkdirs() }
    val target = File(dir, safeShareFileName(fileName).ifEmpty { "file" })
    // 批v201 (R16 🟡8): a failed/cancelled download used to leave its half-written
    // UUID dir behind until the next download to the same root pruned it — weak
    // networks could accumulate orphans. Remove it before propagating.
    try {
        target.outputStream().buffered().use { output ->
            client.downloadWorkspace(rootPath, path, isDir = false) { chunk ->
                output.write(chunk)
            }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        dir.deleteRecursively()
        throw e
    } catch (e: Throwable) {
        dir.deleteRecursively()
        throw e
    }
    target
}

private fun pruneOldCacheDirs(root: File) {
    val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
    root.listFiles()
        ?.filter { it.isDirectory && it.lastModified() < cutoff }
        ?.forEach { it.deleteRecursively() }
}

fun resolveOpenWithMime(name: String): String {
    val extension = name.substringAfterLast('.', "").lowercase()
    return when (extension) {
        "md", "markdown", "txt", "log", "json", "xml", "yml", "yaml", "toml", "csv",
        "ini", "conf", "properties", "js", "ts", "kt", "kts", "java", "py", "rb", "go",
        "rs", "c", "h", "cpp", "sh", "bat", "sql", "gradle", "proto",
        -> "text/plain"
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "pdf" -> "application/pdf"
        "doc" -> "application/msword"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        "xls" -> "application/vnd.ms-excel"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "ppt" -> "application/vnd.ms-powerpoint"
        "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        "rtf" -> "application/rtf"
        "zip" -> "application/zip"
        "mp4" -> "video/mp4"
        "m4v" -> "video/x-m4v"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "3gp" -> "video/3gpp"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "ogg", "oga", "opus" -> "audio/ogg"
        "wmv" -> "video/x-ms-wmv"
        "wma" -> "audio/x-ms-wma"
        "amr" -> "audio/amr"
        "mid", "midi" -> "audio/midi"
        else -> "*/*"
    }
}

/**
 * Resolve the (root, relative path) pair the download RPC expects for a file
 * the agent produced. Artifacts are absolute paths; one nested under the
 * session workspace must keep the WORKSPACE root and the nested relative path
 * (the old code re-rooted at the file's immediate parent but still sent the
 * nested path, producing a 404). Files outside the workspace re-root at their
 * immediate parent and send only the basename. Relative artifact paths resolve
 * against the workspace root; traversal is rejected.
 *
 * fengx.82: the same contract now survives a Windows server (feng-1). Listings
 * and artifacts arrive with `\` separators and a `D:` drive prefix, so every
 * comparison runs on the unified `/` view and the relative path sent on the
 * wire is always `/`-separated — the server's traversal check splits on `/`,
 * and Rust accepts either separator when joining on Windows. The workspace
 * root itself keeps the server's own spelling (it produced that path).
 * Drive-absolute paths outside the workspace re-root at their parent, the
 * same way POSIX absolutes do.
 */
internal data class WorkspaceOpenTarget(
    val rootPath: String,
    val relativePath: String,
)

/** Unified-separator view: Windows servers return `\` paths — compare and split on `/`. */
internal fun unifiedPath(path: String): String = path.replace('\\', '/')

/** Last path segment honoring both `/` and `\` (a Windows absolute path has no `/`,
 *  so a bare substringAfterLast('/') returns the whole path). */
internal fun lastPathSegment(path: String): String =
    path.substringAfterLast('/').substringAfterLast('\\')

internal fun resolveWorkspaceOpenTarget(rootPath: String, path: String): WorkspaceOpenTarget? {
    val root = rootPath.trim().let { if (it.length > 1) it.trimEnd('/', '\\') else it }
    val candidate = path.trim()
    if (root.isEmpty() || candidate.isEmpty()) return null

    val norm = unifiedPath(candidate)
    val rootNorm = unifiedPath(root)
    val name = norm.substringAfterLast('/')
    if (name.isBlank() || name == "." || name == "..") return null

    if (rootNorm.length > 1 &&
        // 盘符单字符根（`D:`）不参与前缀匹配 — 它会放行整个盘的任何文件。
        !(rootNorm.length == 2 && rootNorm[1] == ':') &&
        norm.startsWith("$rootNorm/")
    ) {
        val relative = norm.removePrefix("$rootNorm/")
        return if (isSafeRelativePath(relative)) WorkspaceOpenTarget(root, relative) else null
    }
    if (norm.startsWith("/")) {
        val parent = norm.substringBeforeLast('/').ifEmpty { "/" }
        return WorkspaceOpenTarget(parent, name)
    }
    // Windows drive-absolute (D:\…) outside the workspace: re-root at the
    // file's parent, mirroring the POSIX branch (`D:/file.md` roots at `D:/`).
    // Requires a separator after the colon so a POSIX name like `a:b.md`
    // cannot masquerade as a drive path.
    if (norm.length >= 3 && norm[1] == ':' && norm[2] == '/') {
        val parent = norm.substringBeforeLast('/')
        return WorkspaceOpenTarget(if (parent.length == 2) "$parent/" else parent, name)
    }

    val relative = norm.removePrefix("./")
    return if (isSafeRelativePath(relative)) WorkspaceOpenTarget(root, relative) else null
}

private fun isSafeRelativePath(path: String): Boolean =
    path.isNotBlank() && !path.startsWith("/") &&
        path.split('/').none { it == "." || it == ".." || (it.length >= 2 && it[1] == ':') }

fun isOpenWithMediaType(name: String): Boolean {
    val extension = name.substringAfterLast('.', "").lowercase()
    return extension in setOf("mp4", "m4v", "mov", "avi", "mkv", "webm", "3gp", "wmv") ||
        extension in setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "wma", "amr", "mid", "midi")
}

/**
 * 批v201: extensions the app can fetch and hand to another app via ACTION_VIEW —
 * media (as before) plus the document family that the text preview renders as
 * garbage (PDF renders in-app first; doc/xls/ppt have no in-app renderer, so a
 * tap lands in the preview's 用其他应用打开 escape hatch).
 */
fun isOpenWithOpenableExt(name: String): Boolean {
    val extension = name.substringAfterLast('.', "").lowercase()
    return isOpenWithMediaType(name) ||
        extension in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "rtf")
}

/** fengx.81: true when the name is an HTML document the browser entry covers. */
fun isHtmlDocument(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in setOf("html", "htm")

/**
 * fengx.81: open a workspace HTML report in an external browser (Via / Edge /
 * Chrome / 系统). Main path: stream the report plus its relative resources
 * through the loopback HTTP server ([ReportServerHolder]) and fire an
 * ACTION_VIEW chooser on the http:// URL — every browser handles http, the
 * user picks among ALL installed browsers, and relative image paths resolve
 * because the whole report directory is reachable. Fallback: content://
 * ACTION_VIEW with text/html (single file — relative images cannot resolve,
 * but a browser still opens). Returns true when a target was launched.
 */
suspend fun openWorkspaceHtmlInBrowser(
    context: Context,
    client: CodegClient,
    rootPath: String,
    path: String,
    fileName: String = path.substringAfterLast('/'),
): Boolean {
    val file = downloadWorkspaceToCache(context, client, rootPath, path, fileName, cacheDirName = "open_with")
    val slash = path.lastIndexOf('/')
    val reportDir = if (slash >= 0) path.substring(0, slash) else ""

    // B2 (main): loopback http — all browsers, relative images included.
    val httpLaunched = runCatching {
        val url = ReportServerHolder.start(
            htmlProvider = { runCatching { file.readBytes() }.getOrNull() },
            resourceProvider = { relative -> fetchReportResource(client, rootPath, reportDir, relative) },
            // Sibling single-segment resources (styles.css) must not be
            // mistaken for the report page — only the report's own name is.
            reportFileName = fileName,
        )
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(Intent.createChooser(intent, null))
        true
    }.getOrDefault(false)
    if (httpLaunched) return true

    // B1 (fallback): single-file content:// view.
    return runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "text/html")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(Intent.createChooser(intent, null))
        true
    }.getOrDefault(false)
}

private class ReportResourceTooLarge : Exception()

private const val REPORT_RESOURCE_MAX_BYTES = 20 * 1024 * 1024

/**
 * Loopback-server resource fetch: resolve the relative path under the
 * report's workspace directory (validation inside [joinReportResourcePath] —
 * `..` never reaches the RPC) and stream the bytes back. Size-capped so a
 * runaway report can't balloon memory; any failure reads as 404 downstream.
 */
private suspend fun fetchReportResource(
    client: CodegClient,
    rootPath: String,
    reportDir: String,
    relative: String,
): Pair<ByteArray, String>? {
    val full = joinReportResourcePath(reportDir, relative) ?: return null
    return try {
        val buffer = ByteArrayOutputStream()
        try {
            client.downloadWorkspace(rootPath, full, isDir = false) { chunk ->
                if (buffer.size() + chunk.size > REPORT_RESOURCE_MAX_BYTES) {
                    throw ReportResourceTooLarge()
                }
                buffer.write(chunk)
            }
        } catch (_: ReportResourceTooLarge) {
            return null
        }
        val bytes = buffer.toByteArray()
        bytes to resolveReportResourceMime(relative)
    } catch (cancellation: kotlinx.coroutines.CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        null
    }
}

/**
 * MIME for report resources served over the loopback http server. Differs
 * from [resolveOpenWithMime] where a browser cares: scripts must come back as
 * text/javascript (text/plain scripts are refused by the engine), css/json
 * keep their real types. Everything else falls through to the shared table.
 */
internal fun resolveReportResourceMime(name: String): String =
    when (name.substringAfterLast('.', "").lowercase()) {
        "js", "mjs" -> "text/javascript"
        "json" -> "application/json"
        else -> resolveOpenWithMime(name)
    }
