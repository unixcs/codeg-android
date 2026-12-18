package app.codeg.android.core.designsystem.component

import android.Manifest
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import app.codeg.android.R
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Save/share helpers for viewed and chat-rendered images.
 *
 * API 29+ writes through MediaStore (`Pictures/Codeg`) without any permission.
 * API 28 (legacy flavor) needs `WRITE_EXTERNAL_STORAGE` to write the public
 * Pictures directory, so [rememberImageSaveHandler] requests it before saving.
 * Sharing reuses the FileProvider cache (`shared/`, same pruning as
 * [shareDocument]) so receivers get a read-granted URI.
 */

/** Detect the real image MIME from magic bytes; fall back to a hint or PNG. */
internal fun inferImageMime(bytes: ByteArray, fallback: String? = null): String {
    val magic = when {
        bytes.startsWith(0x89, 0x50, 0x4E, 0x47) -> "image/png"
        bytes.startsWith(0xFF, 0xD8, 0xFF) -> "image/jpeg"
        bytes.startsWith(0x47, 0x49, 0x46, 0x38) -> "image/gif"
        bytes.startsWith(0x52, 0x49, 0x46, 0x46) &&
            bytes.size >= 12 &&
            bytes[8] == 0x57.toByte() &&
            bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() &&
            bytes[11] == 0x50.toByte() -> "image/webp"
        bytes.startsWith(0x42, 0x4D) -> "image/bmp"
        else -> null
    }
    if (magic != null) return magic
    val hint = fallback?.trim()?.lowercase(Locale.US)
    return if (hint != null && hint.startsWith("image/")) hint else "image/png"
}

private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
    size >= prefix.size && prefix.indices.all { this[it] == prefix[it].toByte() }

internal fun imageFileExtension(mime: String): String =
    when (mime.trim().lowercase(Locale.US)) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/bmp" -> "bmp"
        else -> "png"
    }

private val IMAGE_SAVE_NAME_FORMAT =
    DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

/** `Codeg_yyyyMMdd_HHmmss[_suffix].<ext>`. */
internal fun imageSaveFileName(
    mime: String,
    now: Long = System.currentTimeMillis(),
    suffix: String? = null,
): String {
    val stamp = IMAGE_SAVE_NAME_FORMAT.format(
        Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()),
    )
    val extra = suffix
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.replace(Regex("[^A-Za-z0-9_-]"), "")
        ?.takeIf { it.isNotEmpty() }
        ?.let { "_$it" }
        .orEmpty()
    return "Codeg_$stamp$extra.${imageFileExtension(mime)}"
}

private const val MAX_IMAGE_NAME_CODE_POINTS = 60

/**
 * Keep a caller-supplied display name (File sources), sanitize it through
 * [safeShareFileName], and force the extension to match the inferred MIME.
 * Returns null when the name sanitizes to the `document.txt` sentinel (or
 * empty) so the caller falls back to a timestamp name.
 */
internal fun imageSaveName(mime: String, displayName: String?): String? {
    val raw = displayName?.trim().orEmpty()
    if (raw.isEmpty()) return null
    val safe = safeShareFileName(raw)
    if (safe == "document.txt" && raw != "document.txt") return null
    val dot = safe.lastIndexOf('.')
    val base = (if (dot > 0) safe.substring(0, dot) else safe).trimEnd('.', ' ')
    if (base.isEmpty()) return null
    val extension = ".${imageFileExtension(mime)}"
    val headLimit = (MAX_IMAGE_NAME_CODE_POINTS - extension.length).coerceAtLeast(1)
    val head = if (base.codePointCount(0, base.length) <= headLimit) {
        base
    } else {
        base.substring(0, base.offsetByCodePoints(0, headLimit)).trimEnd('.', ' ')
    }
    if (head.isEmpty()) return null
    return head + extension
}

internal fun imageSourceBytes(source: ImageViewerSource): ByteArray? =
    when (source) {
        is ImageViewerSource.Base64 ->
            runCatching { Base64.decode(source.data, Base64.DEFAULT) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }
        is ImageViewerSource.File ->
            runCatching {
                File(source.path).takeIf { it.isFile }?.readBytes()
            }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

private fun imageSourceFallbackMime(source: ImageViewerSource, displayName: String?): String? =
    when (source) {
        is ImageViewerSource.Base64 -> displayName?.let(::resolveOpenWithMime)
        is ImageViewerSource.File -> resolveOpenWithMime(source.path.substringAfterLast('/'))
    }?.takeIf { it.startsWith("image/") }

private fun explicitDisplayName(source: ImageViewerSource, displayName: String?): String? =
    displayName?.trim()?.takeIf { it.isNotEmpty() }
        ?: (source as? ImageViewerSource.File)?.path?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }

private data class ResolvedImage(
    val bytes: ByteArray,
    val mime: String,
    val fileName: String,
)

private fun resolveImage(
    source: ImageViewerSource,
    displayName: String?,
): ResolvedImage? {
    val bytes = imageSourceBytes(source) ?: return null
    val mime = inferImageMime(bytes, imageSourceFallbackMime(source, displayName))
    val fileName = imageSaveName(mime, explicitDisplayName(source, displayName))
        ?: imageSaveFileName(mime)
    return ResolvedImage(bytes, mime, fileName)
}

/** Save [source] to the system gallery. Returns true on success. */
internal suspend fun saveImageToGallery(
    context: Context,
    source: ImageViewerSource,
    displayName: String? = null,
): Boolean = withContext(Dispatchers.IO + NonCancellable) {
    val image = resolveImage(source, displayName) ?: return@withContext false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        saveViaMediaStore(context, image)
    } else {
        saveToPublicPictures(context, image)
    }
}

private fun saveViaMediaStore(context: Context, image: ResolvedImage): Boolean {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, image.fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, image.mime)
        put(
            MediaStore.MediaColumns.RELATIVE_PATH,
            "${Environment.DIRECTORY_PICTURES}/Codeg",
        )
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = runCatching {
        resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    }.getOrNull() ?: return false
    return try {
        val out = resolver.openOutputStream(uri) ?: error("openOutputStream returned null")
        out.use { it.write(image.bytes) }
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        resolver.update(uri, done, null, null)
        true
    } catch (cancellation: CancellationException) {
        cleanupMediaStoreUri(context, uri)
        throw cancellation
    } catch (_: Exception) {
        cleanupMediaStoreUri(context, uri)
        false
    }
}

private fun cleanupMediaStoreUri(context: Context, uri: android.net.Uri) {
    runCatching { context.contentResolver.delete(uri, null, null) }
}

@Suppress("DEPRECATION")
private fun saveToPublicPictures(context: Context, image: ResolvedImage): Boolean {
    return try {
        val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        val dir = File(pictures, "Codeg")
        if (!dir.exists() && !dir.mkdirs()) return false
        var file = File(dir, image.fileName)
        var index = 1
        while (file.exists()) {
            val dot = image.fileName.lastIndexOf('.')
            val candidate = if (dot > 0) {
                "${image.fileName.substring(0, dot)}($index)${image.fileName.substring(dot)}"
            } else {
                "${image.fileName}($index)"
            }
            file = File(dir, candidate)
            index++
        }
        file.writeBytes(image.bytes)
        MediaScannerConnection.scanFile(
            context.applicationContext,
            arrayOf(file.absolutePath),
            arrayOf(image.mime),
            null,
        )
        true
    } catch (_: Exception) {
        false
    }
}

internal suspend fun saveImageAndNotify(
    context: Context,
    source: ImageViewerSource,
    displayName: String? = null,
): Boolean {
    val ok = saveImageToGallery(context, source, displayName)
    Toast.makeText(
        context,
        context.getString(if (ok) R.string.image_saved else R.string.image_save_failed),
        Toast.LENGTH_SHORT,
    ).show()
    return ok
}

/** Write [source] into the FileProvider cache and open the share chooser. */
internal suspend fun shareImage(
    context: Context,
    source: ImageViewerSource,
    displayName: String? = null,
): Boolean {
    val image = withContext(Dispatchers.IO) {
        resolveImage(source, displayName)
    } ?: return false
    val file = try {
        withContext(Dispatchers.IO) {
            val sharedRoot = File(context.cacheDir, "shared").apply { mkdirs() }
            pruneOldShareDirs(sharedRoot)
            val shareDir = File(sharedRoot, UUID.randomUUID().toString()).apply { mkdirs() }
            File(shareDir, image.fileName).also { it.writeBytes(image.bytes) }
        }
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        return false
    }
    val uri = try {
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        return false
    }
    val send = Intent(Intent.ACTION_SEND)
        .setType(image.mime)
        .putExtra(Intent.EXTRA_SUBJECT, image.fileName)
        .putExtra(Intent.EXTRA_TITLE, image.fileName)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .apply { clipData = ClipData.newRawUri(image.fileName, uri) }
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val chooser = Intent.createChooser(send, null).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData?.let { clipData = it }
    }
    return runCatching { context.startActivity(chooser) }.isSuccess
}

internal suspend fun shareImageAndNotify(
    context: Context,
    source: ImageViewerSource,
    displayName: String? = null,
): Boolean {
    val ok = shareImage(context, source, displayName)
    if (!ok) {
        Toast.makeText(context, R.string.image_share_failed, Toast.LENGTH_LONG).show()
    }
    return ok
}

/** State + actions for the image save affordance (card header / viewer top bar). */
class ImageSaveHandler(
    val saving: Boolean,
    val save: (ImageViewerSource, String?) -> Unit,
)

/**
 * Shared save flow: on API 28 ask for `WRITE_EXTERNAL_STORAGE` first (denial
 * shows a toast), otherwise save immediately on a coroutine. Re-entrant taps
 * are ignored while a save is in flight.
 */
@Composable
internal fun rememberImageSaveHandler(): ImageSaveHandler {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Pair<ImageViewerSource, String?>?>(null) }

    fun launchSave(source: ImageViewerSource, displayName: String?) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                saveImageAndNotify(context, source, displayName)
            } finally {
                saving = false
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val pendingSave = pending
        pending = null
        if (granted && pendingSave != null) {
            launchSave(pendingSave.first, pendingSave.second)
        } else if (!granted) {
            Toast.makeText(context, R.string.image_save_permission_needed, Toast.LENGTH_LONG).show()
        }
    }

    val save: (ImageViewerSource, String?) -> Unit = { source, displayName ->
        if (!saving) {
            val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ) != PackageManager.PERMISSION_GRANTED
            if (needsPermission) {
                pending = source to displayName
                permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                launchSave(source, displayName)
            }
        }
    }
    return ImageSaveHandler(saving, save)
}
