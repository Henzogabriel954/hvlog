package online.hcraft.hvlog.ui.navigation

import android.content.pm.ActivityInfo
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.core.contract.TeamVlogDependencies
import online.hcraft.hvlog.ui.camera.CameraScreen
import online.hcraft.hvlog.ui.camera.CameraViewModel
import online.hcraft.hvlog.ui.common.StudioHeader
import online.hcraft.hvlog.ui.common.backSwipePage
import online.hcraft.hvlog.ui.common.hours24
import online.hcraft.hvlog.ui.common.rememberBackSwipe
import online.hcraft.hvlog.ui.editor.CompileEditorScreen
import online.hcraft.hvlog.ui.editor.CompileEditorViewModel
import online.hcraft.hvlog.ui.export.ExportScreen
import online.hcraft.hvlog.ui.export.ExportViewModel
import online.hcraft.hvlog.ui.onboarding.OnboardingProfileScreen
import online.hcraft.hvlog.ui.projects.CreateProjectScreen
import online.hcraft.hvlog.ui.projects.ProjectsHomeScreen
import online.hcraft.hvlog.ui.projects.ProjectsSheet
import online.hcraft.hvlog.ui.settings.SettingsSheet
import online.hcraft.hvlog.ui.theme.StudioBlack
import online.hcraft.hvlog.ui.theme.StudioMotion
import online.hcraft.hvlog.ui.theme.TeamVlogTheme
import online.hcraft.hvlog.ui.timeline.TimelineScreen
import online.hcraft.hvlog.ui.timeline.TimelineViewModel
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

    ScreenOrientation()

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
        enterTransition = { fadeIn(StudioMotion.effectsDefault()) + slideInHorizontally(StudioMotion.spatialDefault()) { it / 14 } },
        exitTransition = { fadeOut(StudioMotion.effectsFast()) + scaleOut(StudioMotion.spatialDefault(), targetScale = 0.97f) },
        popEnterTransition = { fadeIn(StudioMotion.effectsDefault()) + scaleIn(StudioMotion.spatialDefault(), initialScale = 0.97f) },
        popExitTransition = { fadeOut(StudioMotion.effectsFast()) + slideOutHorizontally(StudioMotion.spatialDefault()) { it / 14 } },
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
            val allowBack = entry.arguments?.getBoolean("firstProject") != true
            BackSwipeNavPage(
                entry = entry,
                enabled = allowBack,
                onBack = { navigator.popBackStack() },
            ) {
                CreateProjectScreen(
                    repository = repository,
                    allowBack = allowBack,
                    onBack = { navigator.popBackStack() },
                    onCreated = ::openCamera,
                )
            }
        }
        composable(
            EditProjectRoute,
            arguments = listOf(navArgument("projectId") { type = NavType.StringType }),
        ) { entry ->
            val projects by repository.projectsFlow.collectAsStateWithLifecycle()
            val project = projects.firstOrNull { it.id == entry.arguments?.getString("projectId") }
            BackSwipeNavPage(
                entry = entry,
                onBack = { navigator.popBackStack() },
            ) {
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
        }
        composable(TimelineRoute) { entry ->
            val model = viewModel { TimelineViewModel(repository) }
            BackSwipeNavPage(
                entry = entry,
                onBack = { navigator.popBackStack() },
            ) {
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
            BackSwipeNavPage(
                entry = entry,
                onBack = { navigator.popBackStack() },
            ) {
                CompileEditorScreen(
                    viewModel = model,
                    onBack = { navigator.popBackStack() },
                    onExport = { plan, period, projectId, projectName ->
                        exportModel.start(plan, period, projectId, projectName)
                        navigator.navigate(ExportRoute) { launchSingleTop = true }
                    },
                )
            }
        }
        composable(ExportRoute) { entry ->
            BackSwipeNavPage(
                entry = entry,
                onBack = { navigator.popBackStack() },
            ) {
                ExportScreen(exportModel, onBack = { navigator.popBackStack() })
            }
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
private fun BackSwipeNavPage(
    entry: NavBackStackEntry,
    enabled: Boolean = true,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val lifecycleState by entry.lifecycle.currentStateAsState()
    val isResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val swipe = rememberBackSwipe(
        enabled = enabled && isResumed,
        resetKey = entry.id,
        onBack = {
            if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                onBack()
            }
        },
    )
    Box(Modifier.fillMaxSize().backSwipePage(swipe)) {
        content()
    }
}

@Composable
private fun ScreenOrientation() {
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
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
            Text("hvlog", style = MaterialTheme.typography.headlineLarge)
            CircularProgressIndicator()
        }
    }
}
