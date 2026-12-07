package online.hcraft.hvlog.ui.projects

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.ui.common.StudioDraggableSheet
import online.hcraft.hvlog.ui.common.StudioPill
import online.hcraft.hvlog.ui.common.clipCountLabel
import online.hcraft.hvlog.ui.common.durationLabel
import online.hcraft.hvlog.ui.common.rememberPressScaleState
import online.hcraft.hvlog.ui.common.studioPressScale
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMotion
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.TimestampAmber
import kotlinx.coroutines.launch

@Composable
fun ProjectsSheet(
    repository: VlogRepositoryApi,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (ProjectRecord) -> Unit,
) {
    val projects by repository.projectsFlow.collectAsStateWithLifecycle()
    val active by repository.activeProjectFlow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val now by rememberProjectClock()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }

    StudioDraggableSheet(enabled = !busy, onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Projetos", style = MaterialTheme.typography.headlineMedium)
            Button(onClick = onCreate, modifier = Modifier.fillMaxWidth(), enabled = !busy) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                Text("Novo projeto")
            }
            if (busy) Text("Atualizando projetos...", color = StudioMuted)
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (projects.isEmpty()) Text("Nenhum projeto criado.", color = StudioMuted)
            LazyColumn(
                modifier = Modifier.weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(projects, key = { it.id }, contentType = { "project" }) { project ->
                    ProjectCard(
                        project = project,
                        active = active?.id == project.id || project.isActive,
                        remaining = project.remainingHours(now.toInstant().toEpochMilli()),
                        enabled = !busy,
                        modifier = Modifier.animateItem(
                            fadeInSpec = StudioMotion.effectsDefault(),
                            placementSpec = StudioMotion.spatialDefault(),
                            fadeOutSpec = StudioMotion.effectsFast(),
                        ),
                        onSelect = {
                            if (!busy) {
                                busy = true
                                message = null
                                scope.launch {
                                    try {
                                        repository.setActiveProject(project.id)
                                            .onSuccess { onDismiss() }
                                            .onFailure { message = "Não foi possível ativar o projeto." }
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        },
                        onEdit = { onEdit(project) },
                        onDelete = { deleteId = project.id },
                    )
                }
            }
        }
    }

    projects.firstOrNull { it.id == deleteId }?.let { project ->
        DeleteProjectDialog(
            project = project,
            onDismiss = { deleteId = null },
            onConfirm = {
                deleteId = null
                busy = true
                message = null
                scope.launch {
                    try {
                        repository.deleteProject(project.id)
                            .onSuccess { if (repository.projectsFlow.value.isEmpty()) onDismiss() }
                            .onFailure { message = "Não foi possível excluir o projeto." }
                    } finally {
                        busy = false
                    }
                }
            },
        )
    }
}

@Composable
internal fun DeleteProjectDialog(project: ProjectRecord, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Excluir projeto?") },
        text = { Text("Deseja excluir o projeto “${project.name}”?") },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Excluir", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun ProjectCard(
    project: ProjectRecord,
    active: Boolean,
    remaining: Long?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val (interactionSource, pressScale) = rememberPressScaleState(enabled = enabled)
    Surface(
        onClick = onSelect,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier.studioPressScale(pressScale),
        color = StudioPanel,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (active) TimestampAmber else StudioBorder),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(project.name, style = MaterialTheme.typography.titleMedium)
                Text("${clipCountLabel(project.clipCount)} · ${durationLabel(project.totalDurationMs)}", color = StudioMuted)
                if (active) StudioPill("Ativo", color = TimestampAmber)
                if (remaining == null) StudioPill(ProjectCompleteLabel, color = TimestampAmber)
                else Text("Restam ${remaining}h", color = StudioMuted)
            }
            IconButton(onClick = onEdit, enabled = enabled) {
                Icon(Icons.Filled.Edit, contentDescription = "Editar ${project.name}")
            }
            IconButton(onClick = onDelete, enabled = enabled) {
                Icon(Icons.Filled.Delete, contentDescription = "Excluir ${project.name}")
            }
        }
    }
}
