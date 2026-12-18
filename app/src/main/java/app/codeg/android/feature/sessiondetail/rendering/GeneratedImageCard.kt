package app.codeg.android.feature.sessiondetail.rendering

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.codeg.android.R
import app.codeg.android.core.designsystem.component.ImageViewerSource
import app.codeg.android.core.designsystem.component.rememberImageSaveHandler
import app.codeg.android.core.designsystem.component.shareImageAndNotify
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.model.ImageData
import kotlinx.coroutines.launch

/**
 * Image card for assistant/tool output — port of the web
 * `generated-images-block.tsx`: header row (icon + label or "Image generation"),
 * optional prompt, the image (or a pending/failed placeholder when generation
 * has not produced frames yet), an optional monospace output block, and
 * save/share affordances on the header. Tapping the image still opens the
 * fullscreen viewer (which has its own save/share controls).
 */
@Composable
internal fun GeneratedImageCard(
    image: ImageData?,
    caption: String?,
    label: String?,
    status: String?,
    outputText: String?,
    modifier: Modifier = Modifier,
) {
    val colors = CodegTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saveHandler = rememberImageSaveHandler()
    val prompt = caption?.trim()?.takeIf { it.isNotEmpty() }
    val output = outputText?.trim()?.takeIf { it.isNotEmpty() }
    val title = label?.trim()?.takeIf { it.isNotEmpty() }
        ?: stringResource(R.string.image_generation_label)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.bgElevated.copy(alpha = 0.5f))
            .border(0.5.dp, colors.hairline, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Rounded.AddPhotoAlternate,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(14.dp),
            )
            Text(
                title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (image != null) {
                val source = ImageViewerSource.Base64(image.data)
                if (saveHandler.saving) {
                    Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            color = colors.textTertiary,
                            strokeWidth = 1.5.dp,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                } else {
                    CardIconButton(
                        icon = Icons.Rounded.Download,
                        description = stringResource(R.string.image_viewer_save),
                    ) {
                        saveHandler.save(source, null)
                    }
                }
                CardIconButton(
                    icon = Icons.Rounded.Share,
                    description = stringResource(R.string.image_viewer_share),
                ) {
                    scope.launch { shareImageAndNotify(context, source) }
                }
            }
        }
        if (prompt != null) {
            Text(
                prompt,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = colors.textSecondary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (image != null) {
            InlineImage(image = image, caption = null, modifier = Modifier)
        } else {
            ImagePlaceholder(failed = status == "failed" || status == "completed")
        }
        if (output != null) {
            Text(
                output,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = colors.textSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 192.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.bgElevated.copy(alpha = 0.6f))
                    .border(0.5.dp, colors.hairline, RoundedCornerShape(8.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
            )
        }
    }
}

@Composable
private fun CardIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    val colors = CodegTheme.colors
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = colors.textTertiary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun ImagePlaceholder(failed: Boolean) {
    val colors = CodegTheme.colors
    val borderColor = if (failed) colors.danger.copy(alpha = 0.35f) else colors.hairline
    val background = if (failed) colors.danger.copy(alpha = 0.06f) else colors.bgElevated.copy(alpha = 0.4f)
    val contentColor = if (failed) colors.danger else colors.textSecondary

    PlaceholderBox(borderColor = borderColor, background = background) {
        if (failed) {
            PlaceholderLabel(
                icon = Icons.Rounded.ErrorOutline,
                text = stringResource(R.string.image_generation_failed),
                color = contentColor,
            )
        } else {
            val transition = rememberInfiniteTransition(label = "image-pending")
            val pulse by transition.animateFloat(
                initialValue = 0.55f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 900),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "image-pending-alpha",
            )
            Box(modifier = Modifier.alpha(pulse)) {
                PlaceholderLabel(
                    icon = Icons.Rounded.AddPhotoAlternate,
                    text = stringResource(R.string.image_generation_pending),
                    color = contentColor,
                )
            }
        }
    }
}

@Composable
private fun PlaceholderBox(
    borderColor: Color,
    background: Color,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 120.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun PlaceholderLabel(
    icon: ImageVector,
    text: String,
    color: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(18.dp),
        )
        Text(text, fontSize = 12.sp, color = color)
    }
}
