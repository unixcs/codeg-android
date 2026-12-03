package app.codeg.android.feature.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.codeg.android.R
import app.codeg.android.core.data.ServerRepository
import app.codeg.android.core.datastore.AppSettingsStore
import app.codeg.android.core.datastore.IdeaStore
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.migrate.MigrateIdea
import app.codeg.android.core.migrate.MigratePayload
import app.codeg.android.core.migrate.MigrateServer
import app.codeg.android.core.migrate.MigrationCode
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 批v174: the old phone's side of the QR migration — one code carrying servers
 * (with tokens) + inbox cards + whitelisted settings. The screen shows the code
 * with a 60s self-hide countdown (the only exposure guard, per the owner's
 * decision: servers are Tailscale-only, so an off-mesh scanner can't use the
 * tokens; no password, no chunking — one QR fits the measured worst case).
 *
 * Entry points: the floating-ball "migrateQr" action (no default binding, 批v150
 * growth policy) and the config-sync page's QR card. The new phone's scan side
 * lands in M2.
 */
@HiltViewModel
class MigrateQrViewModel @Inject constructor(
    private val repository: ServerRepository,
    private val ideaStore: IdeaStore,
    private val appSettings: AppSettingsStore,
) : ViewModel() {

    data class Ui(
        val building: Boolean = true,
        val code: String? = null,
        val empty: Boolean = false,
        val failed: Boolean = false,
        val serverCount: Int = 0,
        val tokenlessSkipped: Int = 0,
        val ideaCount: Int = 0,
        val ideasDropped: Int = 0,
        val attachmentsDropped: Int = 0,
        val settingsCount: Int = 0,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui = _ui.asStateFlow()

    init {
        build()
    }

    private fun build() {
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    val profiles = repository.profiles.first()
                    var skipped = 0
                    // A tokenless profile can't restore a connection on the new
                    // phone — same skip rule (and same notice) as the clipboard sync.
                    val servers = profiles.take(MigrationCode.MAX_SERVERS).mapNotNull { p ->
                        val token = repository.token(p.id)
                        if (token == null) {
                            skipped++
                            null
                        } else {
                            MigrateServer(
                                server_id = p.id, name = p.name, base_url = p.baseUrl,
                                token = token, visible = p.visible, include_in_all = p.includeInAll,
                            )
                        }
                    }
                    if (profiles.size > MigrationCode.MAX_SERVERS) {
                        skipped += profiles.size - MigrationCode.MAX_SERVERS
                    }
                    val allIdeas = ideaStore.ideas.first()
                    // Newest first (the flow's own order): the cap keeps the newest.
                    val ideas = allIdeas.take(MigrationCode.MAX_INBOX)
                    val attachmentsDropped = ideas.sumOf { it.attachments.size }
                    val settings = appSettings.exportSyncable()
                    val payload = MigratePayload(
                        exported_at = System.currentTimeMillis(),
                        servers = servers,
                        inbox = ideas.map {
                            MigrateIdea(
                                id = it.id, title = it.title, description = it.description,
                                created_at = it.createdAt, updated_at = it.updatedAt,
                                source_server_id = it.sourceServerId,
                                source_project_id = it.sourceProjectId,
                                source_session_id = it.sourceSessionId,
                            )
                        },
                        settings = settings,
                    )
                    payload to listOf(skipped, allIdeas.size - ideas.size, attachmentsDropped)
                }
                val (payload, counts) = result
                if (payload.servers.isEmpty() && payload.inbox.isEmpty() && payload.settings.isEmpty()) {
                    _ui.value = Ui(building = false, empty = true)
                    return@launch
                }
                val code = MigrationCode.encodeMigrate(payload)
                _ui.value = Ui(
                    building = false,
                    code = code,
                    serverCount = payload.servers.size,
                    tokenlessSkipped = counts[0],
                    ideaCount = payload.inbox.size,
                    ideasDropped = counts[1],
                    attachmentsDropped = counts[2],
                    settingsCount = payload.settings.size,
                )
            } catch (e: Exception) {
                _ui.value = Ui(building = false, failed = true)
            }
        }
    }
}

private const val QR_HIDE_SECONDS = 60
private const val QR_SIZE_PX = 1100

@Composable
fun MigrateQrScreen(
    onDismiss: () -> Unit,
    viewModel: MigrateQrViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth().padding(24.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.migrate_qr_title), style = MaterialTheme.typography.titleMedium)
                when {
                    ui.building -> CircularProgressIndicator(Modifier.padding(32.dp))
                    ui.empty -> Text(
                        stringResource(R.string.migrate_qr_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = CodegTheme.colors.textSecondary,
                    )
                    ui.failed -> Text(
                        stringResource(R.string.migrate_qr_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    ui.code != null -> MigrateQrBody(ui = ui, onDismiss = onDismiss)
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_close))
                }
            }
        }
    }
}

@Composable
private fun MigrateQrBody(
    ui: MigrateQrViewModel.Ui,
    onDismiss: () -> Unit,
) {
    val code = ui.code ?: return

    // Self-hide countdown: the code carries device tokens, so the screen only
    // exists while someone is actively pointing a phone at it. One minute is
    // the whole exposure window; the DismissRequest path is the early exit.
    var secondsLeft by remember { mutableIntStateOf(QR_HIDE_SECONDS) }
    LaunchedEffect(Unit) {
        while (secondsLeft > 0) {
            delay(1_000)
            secondsLeft--
        }
        onDismiss()
    }

    Text(
        stringResource(
            R.string.migrate_qr_summary,
            ui.serverCount, ui.ideaCount, ui.settingsCount,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = CodegTheme.colors.textSecondary,
    )

    // An encode failure (a pathological payload exceeding the QR capacity, or a
    // bad bitmap alloc) must surface — the silent-spinner alternative traps the
    // user until the countdown hides the screen.
    var encodeFailed by remember { mutableStateOf(false) }
    val qrBitmap by produceState<ImageBitmap?>(initialValue = null, key1 = code) {
        withContext(Dispatchers.Default) {
            val hints = mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            )
            runCatching {
                val matrix = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, QR_SIZE_PX, QR_SIZE_PX, hints)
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
                value = bmp.asImageBitmap()
            }.onFailure { encodeFailed = true }
        }
    }
    val shown = qrBitmap
    when {
        shown != null -> Image(
            bitmap = shown,
            contentDescription = stringResource(R.string.migrate_qr_title),
            modifier = Modifier.fillMaxWidth(),
        )
        encodeFailed -> Text(
            stringResource(R.string.migrate_qr_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        else -> CircularProgressIndicator(Modifier.padding(32.dp))
    }

    Text(
        stringResource(R.string.migrate_qr_countdown, secondsLeft),
        style = MaterialTheme.typography.labelMedium,
        color = CodegTheme.colors.textSecondary,
    )
    Text(
        stringResource(R.string.migrate_qr_auto_note),
        style = MaterialTheme.typography.bodySmall,
        color = CodegTheme.colors.textSecondary,
    )
    if (ui.attachmentsDropped > 0) {
        Text(
            stringResource(R.string.migrate_qr_attachments_note, ui.attachmentsDropped),
            style = MaterialTheme.typography.bodySmall,
            color = CodegTheme.colors.textSecondary,
        )
    }
    if (ui.tokenlessSkipped > 0) {
        Text(
            stringResource(R.string.migrate_qr_skipped_note, ui.tokenlessSkipped),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
