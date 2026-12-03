package com.teamvlog.app.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.teamvlog.app.ui.onboarding.OnboardingProfileScreen
import com.teamvlog.app.ui.projects.CreateProjectScreen
import com.teamvlog.app.ui.projects.ProjectsSheet
import com.teamvlog.app.ui.settings.SettingsSheet
import com.teamvlog.app.ui.theme.StudioBlack
import com.teamvlog.app.ui.theme.TeamVlogTheme
import com.teamvlog.app.ui.timeline.TimelineScreen
import com.teamvlog.app.ui.timeline.TimelineViewModel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

private const val CameraRoute = "camera"
private const val CreateProjectRoute = "create-project"
private const val TimelineRoute = "timeline"
private const val EditorRoute = "editor?periodType={periodType}"
private const val ExportRoute = "export"

@Composable
fun TeamVlogNavHost(
    dependencies: TeamVlogDependencies,
    quickRecordNonce: Int = 0,
    openQuickRecord: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val repository = dependencies.repository
    val initialized by repository.isInitializedFlow.collectAsStateWithLifecycle()
    val settings by repository.settingsFlow.collectAsStateWithLifecycle()
    val projects by repository.projectsFlow.collectAsStateWithLifecycle()
    val activeProject by repository.activeProjectFlow.collectAsStateWithLifecycle()
    val needsProfile = !settings.profileCompleted ||
        settings.collaboratorFirstName.isBlank() || settings.collaboratorLastName.isBlank()

    TeamVlogTheme {
        Surface(modifier.fillMaxSize(), color = StudioBlack) {
            val contentModifier = Modifier.safeDrawingPadding()
            when {
                !initialized -> LoadingScreen(contentModifier)
                needsProfile -> OnboardingProfileScreen(repository, contentModifier)
                activeProject == null && projects.isEmpty() -> CreateProjectScreen(
                    repository = repository,
                    allowBack = false,
                    onBack = {},
                    onCreated = {},
                    modifier = contentModifier,
                )
                else -> TeamVlogNavigation(dependencies, quickRecordNonce, openQuickRecord, contentModifier)
            }
        }
    }
}

@Composable
private fun TeamVlogNavigation(
    dependencies: TeamVlogDependencies,
    quickRecordNonce: Int,
    openQuickRecord: Boolean,
    modifier: Modifier,
) {
    val navigator = rememberNavController()
    val repository = dependencies.repository
    val exportModel = viewModel { ExportViewModel(repository, dependencies.mediaPipeline) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showProjects by rememberSaveable { mutableStateOf(false) }

    suspend fun openCamera() {
        navigator.currentBackStackEntryFlow.first()
        showSettings = false
        showProjects = false
        if (navigator.currentDestination?.route != CameraRoute) {
            navigator.popBackStack(CameraRoute, inclusive = false)
        }
    }

    LaunchedEffect(quickRecordNonce) {
        if (quickRecordNonce > 0) openCamera()
    }
    LaunchedEffect(openQuickRecord) {
        if (openQuickRecord) openCamera()
    }

    NavHost(
        navController = navigator,
        startDestination = CameraRoute,
        modifier = modifier,
    ) {
        composable(CameraRoute) {
            val model = viewModel { CameraViewModel(repository, dependencies.cameraController) }
            CameraScreen(
                viewModel = model,
                onTimeline = { navigator.navigate(TimelineRoute) { launchSingleTop = true } },
                onSettings = { showSettings = true },
                onProjects = { showProjects = true },
            )
        }
        composable(CreateProjectRoute) {
            CreateProjectScreen(
                repository = repository,
                allowBack = true,
                onBack = { navigator.popBackStack() },
                onCreated = { navigator.popBackStack(CameraRoute, inclusive = false) },
            )
        }
        composable(TimelineRoute) {
            val model = viewModel { TimelineViewModel(repository) }
            TimelineScreen(
                viewModel = model,
                onBack = { navigator.popBackStack() },
                onProjects = { showProjects = true },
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
                onExport = { plan, period, projectId, projectName ->
                    exportModel.start(plan, period, projectId, projectName)
                    navigator.navigate(ExportRoute) { launchSingleTop = true }
                },
            )
        }
        composable(ExportRoute) {
            ExportScreen(exportModel, onBack = { navigator.popBackStack() })
        }
    }
    if (showSettings) {
        SettingsSheet(
            repository = repository,
            onDismiss = { showSettings = false },
            onProjects = {
                showSettings = false
                showProjects = true
            },
        )
    }
    if (showProjects) {
        ProjectsSheet(
            repository = repository,
            onDismiss = { showProjects = false },
            onCreate = {
                showProjects = false
                navigator.navigate(CreateProjectRoute) { launchSingleTop = true }
            },
        )
    }
}

@Composable
private fun LoadingScreen(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text("TeamVlog", style = MaterialTheme.typography.headlineLarge)
            CircularProgressIndicator()
        }
    }
}
