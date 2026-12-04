package com.teamvlog.app.ui.navigation

import android.content.pm.ActivityInfo
import android.net.Uri
import androidx.activity.compose.LocalActivity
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.teamvlog.app.core.contract.PeriodKind
import com.teamvlog.app.core.contract.ProjectRecord
import com.teamvlog.app.core.contract.TeamVlogDependencies
import com.teamvlog.app.ui.camera.CameraScreen
import com.teamvlog.app.ui.camera.CameraViewModel
import com.teamvlog.app.ui.common.StudioHeader
import com.teamvlog.app.ui.common.hours24
import com.teamvlog.app.ui.editor.CompileEditorScreen
import com.teamvlog.app.ui.editor.CompileEditorViewModel
import com.teamvlog.app.ui.export.ExportScreen
import com.teamvlog.app.ui.export.ExportViewModel
import com.teamvlog.app.ui.onboarding.OnboardingProfileScreen
import com.teamvlog.app.ui.projects.CreateProjectScreen
import com.teamvlog.app.ui.projects.ProjectsHomeScreen
import com.teamvlog.app.ui.projects.ProjectsSheet
import com.teamvlog.app.ui.settings.SettingsSheet
import com.teamvlog.app.ui.theme.StudioBlack
import com.teamvlog.app.ui.theme.TeamVlogTheme
import com.teamvlog.app.ui.timeline.TimelineScreen
import com.teamvlog.app.ui.timeline.TimelineViewModel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

private const val HomeRoute = "home"
private const val CameraRoute = "camera"
private const val CreateProjectRoute = "create-project?firstProject={firstProject}"
private const val EditProjectRoute = "edit-project/{projectId}"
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
    var promptForFirstProject by rememberSaveable { mutableStateOf(false) }
    val needsProfile = !settings.profileCompleted ||
        settings.collaboratorFirstName.isBlank() || settings.collaboratorLastName.isBlank()

    if (!initialized || needsProfile) ScreenOrientation(currentRoute = null)

    TeamVlogTheme {
        Surface(modifier.fillMaxSize(), color = StudioBlack) {
            val contentModifier = Modifier.safeDrawingPadding()
            when {
                !initialized -> LoadingScreen(contentModifier)
                needsProfile -> {
                    LaunchedEffect(Unit) { promptForFirstProject = true }
                    OnboardingProfileScreen(repository, contentModifier)
                }
                else -> TeamVlogNavigation(
                    dependencies,
                    quickRecordNonce,
                    openQuickRecord,
                    promptForFirstProject,
                    onFirstPromptHandled = { promptForFirstProject = false },
                    modifier = contentModifier,
                )
            }
        }
    }
}

@Composable
private fun TeamVlogNavigation(
    dependencies: TeamVlogDependencies,
    quickRecordNonce: Int,
    openQuickRecord: Boolean,
    promptForFirstProject: Boolean,
    onFirstPromptHandled: () -> Unit,
    modifier: Modifier,
) {
    val navigator = rememberNavController()
    val repository = dependencies.repository
    val backStackEntry by navigator.currentBackStackEntryAsState()
    val exportModel = viewModel { ExportViewModel(repository, dependencies.mediaPipeline) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showProjects by rememberSaveable { mutableStateOf(false) }

    fun openCamera() {
        showSettings = false
        showProjects = false
        if (navigator.currentDestination?.route != CameraRoute) {
            navigator.navigate(CameraRoute) {
                popUpTo(HomeRoute)
                launchSingleTop = true
            }
        }
    }

    fun openTimeline() {
        navigator.navigate(TimelineRoute) { launchSingleTop = true }
    }

    fun editProject(project: ProjectRecord) {
        showProjects = false
        navigator.navigate("edit-project/${Uri.encode(project.id)}") { launchSingleTop = true }
    }

    ScreenOrientation(backStackEntry?.destination?.route)

    LaunchedEffect(quickRecordNonce, openQuickRecord) {
        navigator.currentBackStackEntryFlow.first()
        if (quickRecordNonce > 0 || openQuickRecord) {
            openCamera()
        } else if (promptForFirstProject && repository.projectsFlow.value.isEmpty() &&
            navigator.currentDestination?.route == HomeRoute
        ) {
            navigator.navigate("create-project?firstProject=true")
        }
        if (promptForFirstProject) onFirstPromptHandled()
    }

    NavHost(
        navController = navigator,
        startDestination = HomeRoute,
        modifier = modifier,
    ) {
        composable(HomeRoute) {
            ProjectsHomeScreen(
                repository = repository,
                onCamera = ::openCamera,
                onTimeline = ::openTimeline,
                onSettings = { showSettings = true },
                onCreate = { navigator.navigate("create-project") { launchSingleTop = true } },
                onEdit = ::editProject,
            )
        }
        composable(CameraRoute) {
            val model = viewModel { CameraViewModel(repository, dependencies.cameraController) }
            CameraScreen(
                viewModel = model,
                onBack = { navigator.popBackStack(HomeRoute, inclusive = false) },
                onTimeline = ::openTimeline,
                onSettings = { showSettings = true },
                onProjects = { showProjects = true },
            )
        }
        composable(
            CreateProjectRoute,
            arguments = listOf(navArgument("firstProject") {
                type = NavType.BoolType
                defaultValue = false
            }),
        ) { entry ->
            CreateProjectScreen(
                repository = repository,
                allowBack = entry.arguments?.getBoolean("firstProject") != true,
                onBack = { navigator.popBackStack() },
                onCreated = ::openCamera,
            )
        }
        composable(
            EditProjectRoute,
            arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
        ) { entry ->
            val projects by repository.projectsFlow.collectAsStateWithLifecycle()
            val project = projects.firstOrNull { it.id == entry.arguments?.getString("projectId") }
            if (project != null) {
                CreateProjectScreen(
                    repository = repository,
                    allowBack = true,
                    onBack = { navigator.popBackStack() },
                    onCreated = { navigator.popBackStack() },
                    existingProject = project,
                    onDeleted = {
                        if (repository.projectsFlow.value.isEmpty()) navigator.popBackStack(HomeRoute, inclusive = false)
                        else navigator.popBackStack()
                    },
                )
            } else {
                Column {
                    StudioHeader(onBack = { navigator.popBackStack() }, title = "Editar projeto")
                    Text("Projeto indisponível")
                }
            }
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
                navigator.navigate("create-project") { launchSingleTop = true }
            },
            onEdit = ::editProject,
        )
    }
}

@Composable
private fun ScreenOrientation(currentRoute: String?) {
    val activity = LocalActivity.current
    DisposableEffect(activity, currentRoute) {
        activity?.requestedOrientation = if (currentRoute == CameraRoute) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        onDispose {}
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
