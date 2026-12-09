package app.codeg.android.core.designsystem.component

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 批v178: the system camera wired to the existing attachment pipelines.
 *
 * [ActivityResultContracts.TakePicture] delegates to the system camera app and
 * hands the full-resolution JPEG we pre-create under `cacheDir/camera/` back
 * through FileProvider; callers feed the returned Uri into whatever the screen
 * already does with picked images (the composer's base64 chain,
 * AttachmentStager's private copy). The pending path is rememberSaveable so a
 * process death in the composer still consumes its pending result
 * (dialog/sheet hosts lose the shot instead — the stale file is swept later);
 * a cancelled capture deletes the orphan. Returns a zero-arg launch callback.
 *
 * fengx.61: the tap now runs the CAMERA runtime dance first. TakePicture
 * itself needs no CAMERA permission — UNLESS the app declares it in the
 * manifest, which 批v174-M2 did for the QR scanner; from that version Android
 * throws SecurityException on the image-capture intent without the runtime
 * grant, and the runCatching below swallowed it: the composer's camera pill
 * went dead with zero feedback ("最初能用，最近几个版本点了没反应"). Ask for
 * the grant up front (the system dialog explains itself); a denial keeps the
 * tap silent, exactly the pre-scanner-batch behavior.
 */
@Composable
fun rememberCameraCapture(onCaptured: (Uri) -> Unit): () -> Unit {
    val context = LocalContext.current
    var pendingFile by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = pendingFile?.let(::File)
        pendingFile = null
        when {
            file == null -> Unit
            ok -> FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                .let(onCaptured)
            else -> file.delete()
        }
    }
    // Typed explicitly (fengx.58 lesson: untyped lambdas assigned to val can
    // mis-infer); `capture` label lets the in-flight guard bail out early.
    val startCapture: () -> Unit = capture@{
        // 审查批v178 P2-1: one capture in flight — a second tap while the
        // camera is up would re-point the single pending slot and orphan
        // the first shot (or stage a half-written file).
        if (pendingFile != null) return@capture
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        // Sweep only stale orphans: a file the stager is still copying
        // (created seconds ago) must survive this launch.
        val staleBefore = System.currentTimeMillis() - 60_000
        dir.listFiles()?.forEach { if (it.lastModified() < staleBefore) it.delete() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "IMG_$stamp.jpg").apply { createNewFile() }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingFile = file.absolutePath
        launcher.launch(uri)
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runCatching { startCapture() }
    }
    return {
        runCatching {
            // Checked at TAP time, not composition time: a grant made in
            // Settings or via the dialog must be honored on the next tap.
            // CAMERA lives on the nested Manifest.permission class, not Manifest.
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                startCapture()
            } else {
                permissionLauncher.launch(Manifest.permission.CAMERA)
            }
        }
    }
}
