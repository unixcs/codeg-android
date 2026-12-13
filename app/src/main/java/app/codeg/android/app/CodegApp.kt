package app.codeg.android.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.codeg.android.core.designsystem.CodegBackground
import app.codeg.android.core.designsystem.theme.CodegTheme
import app.codeg.android.feature.main.MainShell
import app.codeg.android.feature.onboarding.OnboardingScreen
import app.codeg.android.feature.server.ServerEditorScreen
import app.codeg.android.feature.settings.OtaUpdateDialog

/**
 * Root of the app: applies the theme (from persisted appearance settings) and the
 * glowing background, then branches on whether any server exists.
 *
 * - servers still loading → a splash (so onboarding never flashes).
 * - no servers → the onboarding sub-graph (add your first server).
 * - servers present → [MainShell] (the bottom-nav app shell).
 */
@Composable
fun CodegApp(appViewModel: AppViewModel = hiltViewModel()) {
    val settings by appViewModel.settings.collectAsStateWithLifecycle()
    val settingsLoaded by appViewModel.settingsLoaded.collectAsStateWithLifecycle()

    CodegTheme(
        themeMode = settings.themeMode,
        accentId = settings.accentId,
        fontScaleFactor = settings.fontScale,
        classicLook = settings.classicLook,
        lightSurfaceId = settings.lightSurfaceId,
        appFontId = settings.appFontId,
    ) {
        CodegBackground {
            val servers by appViewModel.servers.collectAsStateWithLifecycle()
            val allServers by appViewModel.allServers.collectAsStateWithLifecycle()
            // `settingsLoaded` keeps MainShell from composing on the DataStore
            // defaults: the start tab / tab order must come from the saved values
            // on the first frame (NavHost pins its start destination once).
            //
            // The "no servers" branch keys off the FULL list, not the visible one:
            // with every device hidden the visible list is empty but the devices
            // (and the Servers management screen that can re-show them) still exist
            // — dropping to onboarding there would strand the user with no way back
            // (MainShell owns that screen; onboarding doesn't). MainShell handles
            // an empty visible list gracefully: the device bar hides on `size > 1`
            // and the tabs render their own empty states.
            val list = servers
            val anySaved = allServers?.isNotEmpty() == true
            when {
                list == null || allServers == null || !settingsLoaded -> Splash()
                list.isEmpty() && !anySaved -> OnboardingRoot()
                else -> MainShell(appViewModel, list)
            }
            // 批v209: the update dialog lives at the root — it pops above any
            // screen (Play In-App Updates beat; notification taps land here too).
            OtaUpdateDialog()
        }
    }
}

/** Empty-state graph: onboarding with a path to the server editor. */
@Composable
private fun OnboardingRoot() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = "onboarding") {
        composable("onboarding") {
            OnboardingScreen(onAddServer = { nav.navigate("editor") })
        }
        composable("editor") {
            ServerEditorScreen(onDone = { nav.popBackStack() })
        }
    }
}

@Composable
private fun Splash() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = CodegTheme.colors.accent)
    }
}
