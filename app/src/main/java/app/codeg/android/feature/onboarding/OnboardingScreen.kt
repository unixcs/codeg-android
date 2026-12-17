package app.codeg.android.feature.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.codeg.android.R
import app.codeg.android.core.designsystem.component.PrimaryButton
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.feature.settings.MigrateScanDialog
import app.codeg.android.feature.settings.rememberMigrateScan

/** Shown when no server is configured (iOS `OnboardingView`). 批v174-M2: the
 *  scan-to-import flow is the primary path on a NEW phone — the manual editor
 *  stays one tap below for setting up from scratch. A successful import lands
 *  servers in the repository, so the app-level branch flips to MainShell on its
 *  own (this screen unmounts with the onboarding graph). */
@Composable
fun OnboardingScreen(
    onAddServer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CodegTheme.colors
    // The scanned code rides only in composition state (like the clipboard
    // sync's ciphertext) — it must not survive into a saved-instance Bundle.
    var pendingCode by remember { mutableStateOf<String?>(null) }
    val scan = rememberMigrateScan { pendingCode = it }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Rounded.Code,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(56.dp),
        )
        Text(
            stringResource(R.string.onboarding_title),
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            modifier = Modifier.padding(top = 16.dp),
        )
        Text(
            stringResource(R.string.onboarding_tagline),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp).widthIn(max = 320.dp),
        )

        Column(
            modifier = Modifier.padding(vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FeatureRow(Icons.Rounded.Visibility, stringResource(R.string.onboarding_feature_watch))
            FeatureRow(Icons.Rounded.Bolt, stringResource(R.string.onboarding_feature_steer))
            FeatureRow(Icons.Rounded.PlayArrow, stringResource(R.string.onboarding_feature_start))
        }

        PrimaryButton(
            text = stringResource(R.string.migrate_scan_button),
            onClick = scan,
            modifier = Modifier.widthIn(max = 360.dp),
        )
        TextButton(onClick = onAddServer) {
            Text(stringResource(R.string.onboarding_add_server))
        }
        Text(
            stringResource(R.string.onboarding_footnote),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp).widthIn(max = 320.dp),
        )

        pendingCode?.let { code ->
            MigrateScanDialog(
                code = code,
                onDismiss = { pendingCode = null },
                onRescan = {
                    pendingCode = null
                    scan()
                },
            )
        }
    }
}

@Composable
private fun FeatureRow(icon: ImageVector, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = CodegTheme.colors.accent, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = CodegTheme.colors.textPrimary)
    }
}
