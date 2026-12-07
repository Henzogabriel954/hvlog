package online.hcraft.hvlog.ui.projects

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.ui.common.ClipThumbnail
import online.hcraft.hvlog.ui.common.StudioPill
import online.hcraft.hvlog.ui.common.clipCountLabel
import online.hcraft.hvlog.ui.common.durationLabel
import online.hcraft.hvlog.ui.common.rememberPressScaleState
import online.hcraft.hvlog.ui.common.studioPressScale
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMotion
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.StudioWhite
import online.hcraft.hvlog.ui.theme.TimestampAmber
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val ProjectTileShape = RoundedCornerShape(20.dp)

@Composable
fun ProjectsHomeScreen(
    repository: VlogRepositoryApi,
    onCamera: () -> Unit,
    onTimeline: () -> Unit,
    onSettings: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (ProjectRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by repository.settingsFlow.collectAsStateWithLifecycle()
    val projects by repository.projectsFlow.collectAsStateWithLifecycle()
    val active by repository.activeProjectFlow.collectAsStateWithLifecycle()
    val now by rememberProjectClock()
    val scope = rememberCoroutineScope()
    val enteredAt = rememberSaveable { SystemClock.uptimeMillis() }
    var openingProject by remember { mutableStateOf(false) }
    var activationFailed by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("hvlog", style = MaterialTheme.typography.titleLarge)
                Text(settings.collaboratorName, color = StudioMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = onTimeline, enabled = !openingProject) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.VideoLibrary, contentDescription = null)
                    Text("Clipes")
                }
            }
            IconButton(onClick = onSettings, enabled = !openingProject) {
                Icon(Icons.Filled.Settings, contentDescription = "Ajustes")
            }
        }
        if (activationFailed) {
            Text(
                "Não foi possível ativar o projeto.",
                modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.error,
            )
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(
                items = projects,
                key = { _, it -> it.id },
                contentType = { _, _ -> "project" },
            ) { index, project ->
                ProjectTile(
                    project = project,
                    active = active?.id == project.id,
                    remaining = project.remainingHours(now.toInstant().toEpochMilli()),
                    enabled = !openingProject,
                    index = index,
                    enteredAt = enteredAt,
                    modifier = Modifier.animateItem(
                        fadeInSpec = StudioMotion.effectsDefault(),
                        placementSpec = StudioMotion.spatialDefault(),
                        fadeOutSpec = StudioMotion.effectsFast(),
                    ),
                    onEdit = { onEdit(project) },
                    onOpen = {
                        if (!openingProject) {
                            openingProject = true
                            activationFailed = false
                            scope.launch {
                                try {
                                    repository.setActiveProject(project.id)
                                        .onSuccess { onCamera() }
                                        .onFailure { activationFailed = true }
                                } finally {
                                    openingProject = false
                                }
                            }
                        }
                    },
                )
            }
            item(key = "create_project", contentType = "create_project") {
                val (createInteraction, createScale) = rememberPressScaleState(enabled = !openingProject)
                val createBorder by animateColorAsState(
                    targetValue = if (projects.isEmpty()) TimestampAmber else StudioBorder,
                    animationSpec = StudioMotion.effectsDefault(),
                    label = "Borda do novo projeto",
                )
                Surface(
                    onClick = onCreate,
                    enabled = !openingProject,
                    interactionSource = createInteraction,
                    modifier = Modifier
                        .animateItem(
                            fadeInSpec = StudioMotion.effectsDefault(),
                            placementSpec = StudioMotion.spatialDefault(),
                            fadeOutSpec = StudioMotion.effectsFast(),
                        )
                        .aspectRatio(1f)
                        .tileEntrance(index = projects.size, enteredAt = enteredAt)
                        .studioPressScale(createScale),
                    color = StudioPanel,
                    shape = ProjectTileShape,
                    border = BorderStroke(1.dp, createBorder),
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, tint = TimestampAmber)
                        Text(
                            if (projects.isEmpty()) "Criar primeiro projeto" else "Novo projeto",
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Applies a one-time staggered fade and slide-up entrance inside [graphicsLayer] on first screen entry.
 */
@Composable
private fun Modifier.tileEntrance(index: Int, enteredAt: Long): Modifier {
    val shouldAnimate = remember { SystemClock.uptimeMillis() - enteredAt < 1000L }
    if (!shouldAnimate) return this

    val progress = remember { Animatable(0f) }
    val density = LocalDensity.current
    val startOffsetPx = with(density) { 18.dp.toPx() }
    LaunchedEffect(Unit) {
        val delayMs = index.coerceAtMost(8) * 45L
        if (delayMs > 0L) delay(delayMs)
        progress.animateTo(1f, StudioMotion.spatialDefault())
    }
    return graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p) * startOffsetPx
    }
}

@Composable
private fun ProjectTile(
    project: ProjectRecord,
    active: Boolean,
    remaining: Long?,
    enabled: Boolean,
    index: Int,
    enteredAt: Long,
    modifier: Modifier = Modifier,
    onEdit: () -> Unit,
    onOpen: () -> Unit,
) {
    val (interactionSource, pressScale) = rememberPressScaleState(enabled = enabled)
    val borderColor by animateColorAsState(
        targetValue = if (active) TimestampAmber else StudioBorder,
        animationSpec = StudioMotion.effectsDefault(),
        label = "Borda do cartão de projeto",
    )
    Surface(
        onClick = onOpen,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .aspectRatio(1f)
            .tileEntrance(index = index, enteredAt = enteredAt)
            .studioPressScale(pressScale),
        shape = ProjectTileShape,
        color = StudioPanel,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Box(Modifier.fillMaxSize()) {
            if (!project.latestThumbnailPath.isNullOrBlank()) {
                ClipThumbnail(project.latestThumbnailPath, Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(Color(0xA60B0B0D)))
            }
            Column(
                Modifier.fillMaxSize().padding(start = 10.dp, end = 8.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        project.name,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = onEdit, enabled = enabled) {
                        Icon(Icons.Filled.Edit, "Editar projeto", tint = StudioWhite)
                    }
                }
                Column {
                    val duration = when (project.durationHours) {
                        168 -> "7 dias"
                        720 -> "1 mês"
                        else -> "${project.durationHours}h"
                    }
                    StudioPill(duration)
                    Text(
                        remaining?.let { "Restam ${it}h" } ?: "Concluído",
                        style = MaterialTheme.typography.labelMedium,
                        color = StudioWhite,
                    )
                }
                Text(
                    "${clipCountLabel(project.clipCount)} · ${durationLabel(project.totalDurationMs)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
