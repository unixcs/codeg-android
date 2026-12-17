package app.codeg.android.feature.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.codeg.android.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val QR_DEFAULT_SIZE_PX = 1100

/**
 * 批v174: shared QR renderer (migration code + per-server connect code). An
 * encode failure — a pathological payload beyond the QR capacity, or a bad
 * bitmap alloc — must surface as text; the silent-spinner alternative traps
 * the user until whatever countdown hides the screen.
 */
@Composable
fun QrCodeImage(
    code: String,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    sizePx: Int = QR_DEFAULT_SIZE_PX,
    failureText: String = stringResource(R.string.migrate_qr_failed),
) {
    var failed by remember(code) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = code) {
        val result = withContext(Dispatchers.Default) {
            // fengx.76: add the 4-module quiet zone (scanners need the white
            // border to lock on; MARGIN-less codes failed to scan on some
            // devices) and retry at error-correction L when an M-level encode
            // chokes on a dense payload — a scannable L code beats a failure
            // screen.
            val encoded = runCatching {
                val hints = mapOf(
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                    EncodeHintType.CHARACTER_SET to "UTF-8",
                    EncodeHintType.MARGIN to 4,
                )
                QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            }.recoverCatching {
                val hints = mapOf(
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L,
                    EncodeHintType.CHARACTER_SET to "UTF-8",
                    EncodeHintType.MARGIN to 4,
                )
                QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            }
            encoded.getOrNull()?.let { matrix ->
                runCatching {
                    val w = matrix.width
                    val h = matrix.height
                    val fg = Color.Black.toArgb()
                    val bg = Color.White.toArgb()
                    val pixels = IntArray(w * h)
                    for (y in 0 until h) {
                        val row = y * w
                        for (x in 0 until w) {
                            pixels[row + x] = if (matrix.get(x, y)) fg else bg
                        }
                    }
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.setPixels(pixels, 0, w, 0, 0, w, h)
                    bmp.asImageBitmap()
                }.getOrNull()
            }
        }
        // State is written back on the composition (main) dispatcher.
        if (result != null) value = result else failed = true
    }
    val shown = bitmap
    when {
        shown != null -> Image(bitmap = shown, contentDescription = contentDescription, modifier = modifier)
        failed -> Text(
            failureText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        else -> CircularProgressIndicator(Modifier.padding(32.dp))
    }
}
