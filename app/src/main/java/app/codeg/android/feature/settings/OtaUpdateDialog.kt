package app.codeg.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codeg.android.R
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.ota.OtaErrorKind
import app.codeg.android.core.ota.OtaInstallRoute
import app.codeg.android.core.ota.OtaModels
import app.codeg.android.core.ota.OtaPrompt
import app.codeg.android.core.ota.OtaPromptController
import app.codeg.android.core.ota.OtaPromptPhase
import app.codeg.android.core.ota.messageRes
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * 批v209: thin bridge so the root composable can observe the process-singleton
 * [OtaPromptController] from composition.
 *
 * @HiltViewModel is REQUIRED here, not optional: without it Hilt generates no
 * factory for this class, hiltViewModel() falls back to the default factory,
 * which reflectively demands a no-arg constructor — NoSuchMethodException on
 * the first composition frame, i.e. every cold start (fengx.68–70 闪退根因).
 */
@HiltViewModel
class OtaPromptViewModel @Inject constructor(val controller: OtaPromptController) : ViewModel() {
    val prompt = controller.prompt
}

/**
 * The in-app update dialog (批v209, Play In-App Updates beat): pops above any
 * screen when a new release is found in the foreground — version, cleaned
 * notes, size → 「立即更新」 with an in-place progress bar → install handoff
 * hint. Failures render in-place with 重试; 稍后 cancels (and cancels a running
 * download's job).
 */
@Composable
fun OtaUpdateDialog(vm: OtaPromptViewModel = hiltViewModel()) {
    val prompt by vm.prompt.collectAsStateWithLifecycle()
    val p = prompt ?: return

    // Coming back from the unknown-source grant screen: if the grant landed,
    // rewind Failed(GRANT) to Confirm so 「立即更新」 is one tap away.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.controller.retryGrant() }

    val colors = CodegTheme.colors
    AlertDialog(
        onDismissRequest = vm.controller::dismiss,
        title = {
            Text(
                stringResource(R.string.ota_prompt_title, p.release.tag.removePrefix("v")),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = { PromptBody(p) },
        confirmButton = {
            when (val phase = p.phase) {
                is OtaPromptPhase.Confirm -> TextButton(onClick = vm.controller::confirm) {
                    Text(stringResource(R.string.ota_prompt_confirm))
                }
                is OtaPromptPhase.Failed ->
                    if (phase.kind == OtaErrorKind.GRANT) {
                        TextButton(onClick = vm.controller::openGrantSettings) {
                            Text(stringResource(R.string.ota_grant_install))
                        }
                    } else {
                        TextButton(onClick = vm.controller::confirm) {
                            Text(stringResource(R.string.ota_prompt_retry))
                        }
                    }
                is OtaPromptPhase.Submitted -> TextButton(onClick = vm.controller::dismiss) {
                    Text(stringResource(R.string.ota_prompt_ok))
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (p.phase is OtaPromptPhase.Submitted) {
                Unit
            } else {
                TextButton(onClick = vm.controller::dismiss) {
                    Text(
                        stringResource(
                            if (p.phase is OtaPromptPhase.Downloading || p.phase is OtaPromptPhase.Verifying) {
                                R.string.ota_prompt_cancel
                            } else {
                                R.string.ota_prompt_later
                            },
                        ),
                    )
                }
            }
        },
    )
}

private fun submittedText(route: OtaInstallRoute): Int = when (route) {
    OtaInstallRoute.SILENT_THIRD_PARTY -> R.string.ota_submitted_silent
    OtaInstallRoute.SESSION -> R.string.ota_submitted_session
    OtaInstallRoute.SYSTEM -> R.string.ota_submitted_system
}

@Composable
private fun PromptBody(p: OtaPrompt) {
    val colors = CodegTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (val phase = p.phase) {
            is OtaPromptPhase.Confirm -> {
                val notes = OtaModels.cleanNotes(p.release.notes)
                if (notes.isNotBlank()) Text(notes, fontSize = 13.sp, color = colors.textSecondary)
                if (p.release.sizeBytes > 0) {
                    Text(stringResource(R.string.ota_prompt_size, p.release.sizeBytes / (1024 * 1024)), fontSize = 12.sp, color = colors.textTertiary)
                }
            }
            is OtaPromptPhase.Downloading -> {
                val total = phase.total
                if (total != null && total > 0) {
                    val percent = ((phase.written * 100) / total).toInt().coerceIn(0, 100)
                    Text(stringResource(R.string.ota_notif_progress_with_total, phase.written / (1024 * 1024), total / (1024 * 1024)) + " · $percent%", fontSize = 13.sp, color = colors.textSecondary)
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent,
                    )
                } else {
                    Text(stringResource(R.string.ota_notif_progress, phase.written / (1024 * 1024)), fontSize = 13.sp, color = colors.textSecondary)
                }
            }
            is OtaPromptPhase.Verifying -> Text(stringResource(R.string.ota_prompt_verifying), fontSize = 13.sp, color = colors.textSecondary)
            is OtaPromptPhase.Submitted -> Text(stringResource(submittedText(phase.route)), fontSize = 13.sp, color = colors.accent)
            is OtaPromptPhase.Failed -> {
                Text(stringResource(phase.kind.messageRes()), fontSize = 13.sp, color = colors.danger)
                phase.detail?.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 11.sp, color = colors.textTertiary)
                }
            }
        }
    }
}
