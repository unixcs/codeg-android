package app.codeg.android.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.codeg.android.R
import app.codeg.android.core.designsystem.component.CodegTextField
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.core.ota.OtaErrorKind
import app.codeg.android.core.ota.OtaInstallPhase
import app.codeg.android.core.ota.OtaInstallRoute
import app.codeg.android.core.ota.OtaModels
import app.codeg.android.core.ota.messageRes

@Composable
fun SystemContent(viewModel: SystemViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val colors = CodegTheme.colors

    LaunchedEffect(Unit) { viewModel.refreshOtaBaseline() }
    // 批v208 审查 R2-P2: returning from the install-grant Settings screen may
    // not recreate the Activity — re-read the grant on every resume.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshOtaBaseline() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        // Proxy.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.system_http_proxy), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textSecondary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.system_enable_proxy), fontSize = 15.sp, color = colors.textPrimary, modifier = Modifier.weight(1f))
                Switch(checked = ui.proxyEnabled, onCheckedChange = viewModel::setProxyEnabled, colors = SwitchDefaults.colors(checkedTrackColor = colors.accent, checkedThumbColor = colors.onAccent))
            }
            if (ui.proxyEnabled) {
                CodegTextField(ui.proxyUrl, viewModel::onProxyUrl, label = stringResource(R.string.system_proxy_url), placeholder = "http://host:port", mono = true)
            }
            PillButton(stringResource(R.string.common_save), loading = ui.savingProxy, onClick = viewModel::saveProxy)
        }
        // 批v208: APK OTA self-update (GitHub Releases; distinct from the server
        // update below — that checks the fork server's version).
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.system_app_update), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textSecondary)
            PillButton(stringResource(R.string.ota_check_now), loading = ui.otaChecking, onClick = viewModel::checkOtaUpdate)
            ui.otaResult?.let { r ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.bgElevated.copy(alpha = 0.5f)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.ota_version_current, r.currentVersion, r.currentVersionCode), fontSize = 13.sp, color = colors.textSecondary)
                    val release = r.available
                    if (release != null) {
                        Text(stringResource(R.string.system_update_available, release.tag.removePrefix("v")), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
                        // 批v209: notes arrive as raw CHANGELOG markdown — strip
                        // bold markers/heading/compare-URL noise before display.
                        if (release.notes.isNotBlank()) {
                            Text(OtaModels.cleanNotes(release.notes), fontSize = 12.sp, color = colors.textTertiary)
                            if (release.sizeBytes > 0) {
                                Text(stringResource(R.string.ota_prompt_size, release.sizeBytes / (1024 * 1024)), fontSize = 12.sp, color = colors.textTertiary)
                            }
                        }
                        when (ui.otaStage) {
                            OtaStage.Downloading -> {
                                val total = ui.otaTotal
                                if (total != null && total > 0) {
                                    val percent = ((ui.otaProgress * 100) / total).toInt().coerceIn(0, 100)
                                    Text(stringResource(R.string.ota_notif_progress_with_total, ui.otaProgress / (1024 * 1024), total / (1024 * 1024)) + " · $percent%", fontSize = 12.sp, color = colors.textSecondary)
                                    LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(), color = colors.accent)
                                } else {
                                    Text(stringResource(R.string.ota_notif_progress, ui.otaProgress / (1024 * 1024)), fontSize = 12.sp, color = colors.textSecondary)
                                }
                            }
                            OtaStage.Verifying -> Text(stringResource(R.string.ota_verifying), fontSize = 12.sp, color = colors.textSecondary)
                            OtaStage.Idle -> if (ui.otaSubmitting || ui.otaSubmitted) {
                                // 批v214: 提交后始终有重试入口，不存在「已提交」死胡同。
                                Text(stringResource(submittedText(ui.otaInstallRoute)), fontSize = 12.sp, color = colors.accent)
                                if (ui.otaSubmitted && ui.otaInstallPhase != OtaInstallPhase.Installed) {
                                    PillButton(stringResource(R.string.ota_retry_install), loading = false, onClick = viewModel::downloadAndInstall)
                                    if (ui.otaInstallPhase == OtaInstallPhase.Unknown) {
                                        Text(stringResource(R.string.ota_install_check_manually), fontSize = 12.sp, color = colors.textTertiary)
                                    }
                                }
                            } else {
                                PillButton(
                                    label = stringResource(if (ui.otaCanInstall) R.string.ota_download_install else R.string.ota_grant_install),
                                    loading = false,
                                    onClick = if (ui.otaCanInstall) viewModel::downloadAndInstall else viewModel::openGrantSettings,
                                )
                                if (!ui.otaCanInstall) Text(stringResource(R.string.ota_grant_needed), fontSize = 12.sp, color = colors.textTertiary)
                            }
                        }
                    } else {
                        Text(stringResource(R.string.system_up_to_date), fontSize = 13.sp, color = colors.textTertiary)
                    }
                }
            }
            ui.otaErrorKind?.let { kind ->
                // 批v209: localized failure class + small technical detail;
                // tap to dismiss, plus a one-tap retry of the whole flow.
                Text(
                    stringResource(kind.messageRes()) + (ui.otaErrorDetail?.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: ""),
                    fontSize = 13.sp,
                    color = colors.danger,
                    modifier = Modifier.clickable(onClick = viewModel::clearOtaError),
                )
                // 批v208 审查 R2-P2: MIUI 回退逃生门 — verified APK 还在缓存里。
                if (kind == OtaErrorKind.GRANT) {
                    PillButton(stringResource(R.string.ota_grant_install), loading = false, onClick = viewModel::openGrantSettings)
                }
                if (ui.otaApk != null) {
                    PillButton(stringResource(R.string.ota_fallback_install), loading = false, onClick = viewModel::installViaSystem)
                } else if (ui.otaResult?.available != null) {
                    PillButton(stringResource(R.string.ota_retry), loading = false, onClick = viewModel::downloadAndInstall)
                }
            }
        }
        // Update check.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.system_server_update), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.textSecondary)
            PillButton(stringResource(R.string.system_check_for_updates), loading = ui.checking, onClick = viewModel::checkUpdate)
            ui.updateResult?.let { r ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.bgElevated.copy(alpha = 0.5f)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.system_current_version, r.currentVersion), fontSize = 13.sp, color = colors.textSecondary)
                    if (r.update != null) {
                        Text(stringResource(R.string.system_update_available, r.update.version), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.accent)
                        if (r.update.body.isNotEmpty()) Text(r.update.body, fontSize = 12.sp, color = colors.textTertiary)
                    } else {
                        Text(stringResource(R.string.system_up_to_date), fontSize = 13.sp, color = colors.textTertiary)
                    }
                }
            }
        }
        ui.error?.let { Text(it, fontSize = 13.sp, color = colors.danger) }
    }
}

private fun submittedText(route: OtaInstallRoute?): Int = when (route) {
    OtaInstallRoute.SILENT_THIRD_PARTY -> R.string.ota_submitted_silent
    OtaInstallRoute.SESSION -> R.string.ota_submitted_session
    OtaInstallRoute.SYSTEM -> R.string.ota_submitted_system
    null -> R.string.ota_submitted
}

@Composable
private fun PillButton(label: String, loading: Boolean, onClick: () -> Unit) {
    val colors = CodegTheme.colors
    Button(
        onClick = onClick,
        enabled = !loading,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
    ) {
        if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.onAccent)
        else Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}
