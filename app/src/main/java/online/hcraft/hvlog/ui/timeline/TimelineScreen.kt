package online.hcraft.hvlog.ui.timeline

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.ui.common.ClipThumbnail
import online.hcraft.hvlog.ui.common.StudioHeader
import online.hcraft.hvlog.ui.common.StudioPill
import online.hcraft.hvlog.ui.common.VideoPreview
import online.hcraft.hvlog.ui.common.clipCountLabel
import online.hcraft.hvlog.ui.common.clockLabel
import online.hcraft.hvlog.ui.common.durationLabel
import online.hcraft.hvlog.ui.common.mediaItem
import online.hcraft.hvlog.ui.common.secondsLabel
import online.hcraft.hvlog.ui.common.title
import online.hcraft.hvlog.ui.theme.CameraDigits
import online.hcraft.hvlog.ui.projects.ProjectCompleteLabel
import online.hcraft.hvlog.ui.projects.ProjectDeadlineFormat
import online.hcraft.hvlog.ui.projects.rememberProjectClock
import online.hcraft.hvlog.ui.projects.remainingHours
import online.hcraft.hvlog.ui.theme.StudioBlack
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.TimestampAmber
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    viewModel: TimelineViewModel,
    onBack: () -> Unit,
    onEdit: (PeriodKind) -> Unit,
    onProjects: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
    var previewId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val total = remember(state.clips) { state.clips.sumOf { it.effectiveDurationMs } }
    val filter = when (state.period) {
        is PeriodKind.Hours24 -> TimelineFilter.HOURS_24
        is PeriodKind.Hours48 -> TimelineFilter.HOURS_48
        is PeriodKind.CalendarMonth -> TimelineFilter.MONTH
        is PeriodKind.Project -> TimelineFilter.PROJECT
        is PeriodKind.CustomRange -> TimelineFilter.HOURS_24
    }

    Column(modifier.fillMaxSize()) {
        StudioHeader(onBack, "Clipes") {
            TextButton(onClick = onProjects) { Text("Projetos") }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            TimelineFilter.entries.forEachIndexed { index, option ->
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(index, TimelineFilter.entries.size),
                    onClick = { viewModel.selectFilter(option) },
                    selected = option == filter,
                    enabled = option != TimelineFilter.PROJECT || activeProject != null,
                    icon = {},
                    label = { Text(option.label) },
                )
            }
        }
        if (filter == TimelineFilter.MONTH) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { viewModel.moveMonth(-1) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Mês anterior")
                }
                Text(
                    state.period.title(),
                    Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                )
                IconButton(onClick = { viewModel.moveMonth(1) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Próximo mês")
                }
            }
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(152.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val project = activeProject?.takeIf { it.id == (state.period as? PeriodKind.Project)?.projectId }
            if (project != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    val now by rememberProjectClock()
                    val remaining = project.remainingHours(now.toInstant().toEpochMilli())
                    Surface(
                        color = StudioPanel,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, StudioBorder),
                    ) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(project.name, style = MaterialTheme.typography.titleLarge)
                            val deadline = Instant.ofEpochMilli(project.endsAtMs).atZone(now.zone)
                                .format(ProjectDeadlineFormat)
                            Text(
                                if (remaining == null) "Terminou em $deadline" else "Termina em $deadline",
                                color = StudioMuted,
                            )
                            Text(
                                remaining?.let { "Faltam ${it}h" } ?: ProjectCompleteLabel,
                                color = TimestampAmber,
                            )
                        }
                    }
                }
            }
            if (filter == TimelineFilter.HOURS_24 && !state.loading) {
                val ring = state.ring
                if (ring != null) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) {
                            TwentyFourHourRing(ring)
                        }
                    }
                }
            }
            if (state.loading || state.message != null || state.clips.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
                        if (state.loading) CircularProgressIndicator(Modifier.size(28.dp))
                        else Text(
                            state.message ?: "Nenhum clipe neste período.",
                            color = if (state.message == null) StudioMuted else MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            items(state.clips, key = { it.id }) { clip ->
                TimelineClipCard(
                    clip,
                    onPreview = { previewId = clip.id },
                    onDelete = { deleteId = clip.id },
                    canDelete = !state.deleting,
                )
            }
        }

        Surface(color = StudioBlack, border = BorderStroke(1.dp, StudioBorder)) {
            Button(
                onClick = { onEdit(state.period) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                enabled = !state.loading && state.clips.isNotEmpty(),
            ) {
                Text("Montar Vídeo (${clipCountLabel(state.clips.size)} · ${durationLabel(total)})")
            }
        }
    }

    state.clips.firstOrNull { it.id == previewId }?.let { clip ->
        AlertDialog(
            onDismissRequest = { previewId = null },
            title = { Text("Clipe de ${clip.clockLabel()}") },
            text = {
                val items = remember(clip) {
                    listOf(mediaItem(clip.filePath, clip.id, clip.trimStartMs, clip.trimEndMs))
                }
                VideoPreview(items, autoplay = true, repeat = true)
            },
            confirmButton = { TextButton(onClick = { previewId = null }) { Text("Fechar") } },
        )
    }
    if (deleteId != null) {
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text("Excluir este clipe?") },
            text = { Text("Ele será removido dos próximos vídeos.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteId?.let(viewModel::deleteClip)
                    if (previewId == deleteId) previewId = null
                    deleteId = null
                }) { Text("Excluir", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun TimelineClipCard(clip: ClipRecord, onPreview: () -> Unit, onDelete: () -> Unit, canDelete: Boolean) {
    Surface(
        color = StudioPanel,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioBorder),
    ) {
        Column {
            Surface(onClick = onPreview, color = Color.Transparent) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f), contentAlignment = Alignment.Center) {
                    ClipThumbnail(clip.thumbnailPath, Modifier.matchParentSize())
                    Icon(
                        Icons.Filled.PlayCircle, "Reproduzir clipe de ${clip.clockLabel()}",
                        Modifier.size(30.dp).background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50)),
                        tint = Color.White,
                    )
                    Box(Modifier.align(Alignment.BottomStart).padding(6.dp)) {
                        StudioPill(clip.clockLabel(), style = CameraDigits, color = TimestampAmber)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 1.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(secondsLabel(clip.effectiveDurationMs), style = CameraDigits)
                IconButton(onClick = onDelete, enabled = canDelete) {
                    Icon(Icons.Filled.Delete, "Excluir clipe de ${clip.clockLabel()}", tint = StudioMuted)
                }
            }
        }
    }
}
