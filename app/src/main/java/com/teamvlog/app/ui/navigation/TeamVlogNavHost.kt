package com.teamvlog.app.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.teamvlog.app.core.contract.PeriodKind
import com.teamvlog.app.core.contract.TeamVlogDependencies
import com.teamvlog.app.ui.camera.CameraScreen
import com.teamvlog.app.ui.camera.CameraViewModel
import com.teamvlog.app.ui.common.hours24
import com.teamvlog.app.ui.editor.CompileEditorScreen
import com.teamvlog.app.ui.editor.CompileEditorViewModel
import com.teamvlog.app.ui.export.ExportScreen
import com.teamvlog.app.ui.export.ExportViewModel
import com.teamvlog.app.ui.settings.SettingsSheet
import com.teamvlog.app.ui.theme.TeamVlogTheme
import com.teamvlog.app.ui.timeline.TimelineScreen
import com.teamvlog.app.ui.timeline.TimelineViewModel
import kotlinx.serialization.json.Json

private const val CameraRoute = "camera"
private const val TimelineRoute = "timeline"
private const val EditorRoute = "editor?periodType={periodType}"
private const val ExportRoute = "export"

@Composable
fun TeamVlogNavHost(
    dependencies: TeamVlogDependencies,
    openQuickRecord: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val navigator = rememberNavController()
    val repository = dependencies.repository
    val exportModel = viewModel { ExportViewModel(repository, dependencies.mediaPipeline) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(openQuickRecord) {
        if (openQuickRecord) {
            showSettings = false
            if (!navigator.popBackStack(CameraRoute, inclusive = false) &&
                navigator.currentDestination?.route != CameraRoute
            ) {
                navigator.navigate(CameraRoute) { launchSingleTop = true }
            }
        }
    }

    TeamVlogTheme {
        Surface(modifier.fillMaxSize()) {
            NavHost(
                navController = navigator,
                startDestination = CameraRoute,
                modifier = Modifier.safeDrawingPadding(),
            ) {
                composable(CameraRoute) {
                    val model = viewModel { CameraViewModel(repository, dependencies.cameraController) }
                    CameraScreen(
                        viewModel = model,
                        onTimeline = { navigator.navigate(TimelineRoute) { launchSingleTop = true } },
                        onSettings = { showSettings = true },
                    )
                }
                composable(TimelineRoute) {
                    val model = viewModel { TimelineViewModel(repository) }
                    TimelineScreen(
                        viewModel = model,
                        onBack = { navigator.popBackStack() },
                        onEdit = { period ->
                            val encoded = Uri.encode(Json.encodeToString(PeriodKind.serializer(), period))
                            navigator.navigate("editor?periodType=$encoded") { launchSingleTop = true }
                        },
                    )
                }
                composable(
                    EditorRoute,
                    arguments = listOf(navArgument("periodType") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }),
                ) { entry ->
                    val model = viewModel {
                        val period = entry.arguments?.getString("periodType")?.let {
                            runCatching { Json.decodeFromString(PeriodKind.serializer(), it) }.getOrNull()
                        } ?: hours24()
                        CompileEditorViewModel(repository, period)
                    }
                    CompileEditorScreen(
                        viewModel = model,
                        onBack = { navigator.popBackStack() },
                        onExport = { plan, period ->
                            exportModel.start(plan, period)
                            navigator.navigate(ExportRoute) { launchSingleTop = true }
                        },
                    )
                }
                composable(ExportRoute) {
                    ExportScreen(exportModel, onBack = { navigator.popBackStack() })
                }
            }
            if (showSettings) SettingsSheet(repository, onDismiss = { showSettings = false })
        }
    }
}
