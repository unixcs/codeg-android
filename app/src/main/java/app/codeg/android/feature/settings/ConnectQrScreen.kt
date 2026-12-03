package app.codeg.android.feature.settings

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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.codeg.android.core.migrate.ConnectPayload
import app.codeg.android.core.migrate.MigrationCode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 批v174-M3: the per-server quick-connect code (old phone side). One server's
 * name + URL + token rides a `codeg-connect://v1` QR so a nearby phone can add
 * just this device without the full migration — handy when a new phone already
 * has the rest of the setup, or when sharing a single device entry.
 *
 * Same exposure guard as the migration QR: tokens on board, so the screen
 * self-hides after 60s and the dismissal is the early exit.
 */
@HiltViewModel
class ConnectQrViewModel @Inject constructor(
    private val repository: ServerRepository,
) : ViewModel() {

    data class Ui(
        val loading: Boolean = true,
        val code: String? = null,
        val name: String = "",
        val host: String = "",
        val empty: Boolean = false,
        val failed: Boolean = false,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui = _ui.asStateFlow()

    fun load(serverId: String) {
        viewModelScope.launch {
            try {
                val result = withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val profile = repository.profiles.first().firstOrNull { it.id == serverId }
                    val token = repository.token(serverId)
                    if (profile == null || token == null) null
                    else {
                        // Encapsulation: only the host part rides the label — the
                        // full URL is in the QR itself.
                        Triple(
                            MigrationCode.encodeConnect(
                                ConnectPayload(
                                    server_id = profile.id,
                                    name = profile.name,
                                    base_url = profile.baseUrl,
                                    token = token,
                                    visible = profile.visible,
                                    include_in_all = profile.includeInAll,
                                ),
                            ),
                            profile.name,
                            profile.baseUrl.substringAfter("://").substringBefore('/'),
                        )
                    }
                }
                _ui.value = if (result == null) {
                    Ui(loading = false, empty = true)
                } else {
                    Ui(loading = false, code = result.first, name = result.second, host = result.third)
                }
            } catch (e: Exception) {
                _ui.value = Ui(loading = false, failed = true)
            }
        }
    }
}

private const val CONNECT_HIDE_SECONDS = 60

@Composable
fun ConnectQrScreen(
    serverId: String,
    onDismiss: () -> Unit,
    viewModel: ConnectQrViewModel = hiltViewModel(key = serverId),
) {
    LaunchedEffect(serverId) { viewModel.load(serverId) }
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
                Text(stringResource(R.string.connect_qr_title), style = MaterialTheme.typography.titleMedium)
                when {
                    ui.loading -> CircularProgressIndicator(Modifier.padding(32.dp))
                    ui.empty -> Text(
                        stringResource(R.string.connect_qr_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ui.failed -> Text(
                        stringResource(R.string.migrate_qr_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    else -> ConnectQrBody(ui = ui, onDismiss = onDismiss)
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_close))
                }
            }
        }
    }
}

@Composable
private fun ConnectQrBody(ui: ConnectQrViewModel.Ui, onDismiss: () -> Unit) {
    val code = ui.code ?: return

    var secondsLeft by remember { mutableIntStateOf(CONNECT_HIDE_SECONDS) }
    LaunchedEffect(Unit) {
        while (secondsLeft > 0) {
            delay(1_000)
            secondsLeft--
        }
        onDismiss()
    }

    Text(
        "${ui.name} · ${ui.host}",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    QrCodeImage(
        code = code,
        contentDescription = stringResource(R.string.connect_qr_title),
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        stringResource(R.string.connect_qr_countdown, secondsLeft),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        stringResource(R.string.migrate_qr_auto_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
