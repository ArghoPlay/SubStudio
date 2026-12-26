package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.preferences.UserPreferences
import com.example.ui.editor.EditorViewModel
import com.example.ui.editor.SubtitleEditorScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.studio.StudioViewModel
import com.example.ui.studio.SubtitleStudioScreen
import com.example.ui.theme.LumaPlayTheme
import kotlinx.serialization.Serializable

@Serializable
object StudioRoute

@Serializable
object EditorRoute

@Serializable
object SettingsRoute

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val container = (application as LumaPlayApplication).container

        setContent {
            val prefs by container.preferencesRepository.preferences.collectAsStateWithLifecycle(
                initialValue = UserPreferences()
            )
            LumaPlayTheme(
                themeMode = prefs.themeMode,
                dynamicColor = prefs.dynamicColor
            ) {
                LumaPlayApp(container = container)
            }
        }
    }
}

@Composable
fun LumaPlayApp(container: AppContainer) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    val studioViewModel: StudioViewModel = viewModel(factory = StudioViewModel.factory(container))
    val editorViewModel: EditorViewModel = viewModel(factory = EditorViewModel.factory(container))

    val isStudioSelected = currentDest?.hasRoute<StudioRoute>() == true
    val isEditorSelected = currentDest?.hasRoute<EditorRoute>() == true
    val isSettingsSelected = currentDest?.hasRoute<SettingsRoute>() == true

    val navigateToTab: (Any) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(StudioRoute) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 640.dp

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = isStudioSelected,
                            onClick = { navigateToTab(StudioRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isStudioSelected) Icons.Filled.GraphicEq else Icons.Outlined.GraphicEq,
                                    contentDescription = null
                                )
                            },
                            label = { Text(stringResource(R.string.nav_studio)) },
                            modifier = Modifier.testTag("nav_studio_tab")
                        )
                        NavigationBarItem(
                            selected = isEditorSelected,
                            onClick = { navigateToTab(EditorRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isEditorSelected) Icons.Filled.Subtitles else Icons.Outlined.Subtitles,
                                    contentDescription = null
                                )
                            },
                            label = { Text(stringResource(R.string.nav_editor)) },
                            modifier = Modifier.testTag("nav_editor_tab")
                        )
                        NavigationBarItem(
                            selected = isSettingsSelected,
                            onClick = { navigateToTab(SettingsRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isSettingsSelected) Icons.Filled.Settings else Icons.Outlined.Settings,
                                    contentDescription = null
                                )
                            },
                            label = { Text(stringResource(R.string.nav_settings)) },
                            modifier = Modifier.testTag("nav_settings_tab")
                        )
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        NavigationRailItem(
                            selected = isStudioSelected,
                            onClick = { navigateToTab(StudioRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isStudioSelected) Icons.Filled.GraphicEq else Icons.Outlined.GraphicEq,
                                    contentDescription = null
                                )
                            },
                            label = { Text(stringResource(R.string.nav_studio)) },
                            modifier = Modifier.testTag("nav_studio_rail")
                        )
                        NavigationRailItem(
                            selected = isEditorSelected,
                            onClick = { navigateToTab(EditorRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isEditorSelected) Icons.Filled.Subtitles else Icons.Outlined.Subtitles,
                                    contentDescription = null
                                )
                            },
                            label = { Text(stringResource(R.string.nav_editor)) },
                            modifier = Modifier.testTag("nav_editor_rail")
                        )
                        NavigationRailItem(
                            selected = isSettingsSelected,
                            onClick = { navigateToTab(SettingsRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isSettingsSelected) Icons.Filled.Settings else Icons.Outlined.Settings,
                                    contentDescription = null
                                )
                            },
                            label = { Text(stringResource(R.string.nav_settings)) },
                            modifier = Modifier.testTag("nav_settings_rail")
                        )
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = StudioRoute,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<StudioRoute> {
                        SubtitleStudioScreen(
                            viewModel = studioViewModel,
                            onOpenTrackEditor = { trackId ->
                                editorViewModel.selectTrack(trackId)
                                navigateToTab(EditorRoute)
                            }
                        )
                    }
                    composable<EditorRoute> {
                        SubtitleEditorScreen(
                            viewModel = editorViewModel,
                            onGoToStudio = { navigateToTab(StudioRoute) }
                        )
                    }
                    composable<SettingsRoute> {
                        SettingsScreen(preferencesRepository = container.preferencesRepository)
                    }
                }
            }
        }
    }
}
