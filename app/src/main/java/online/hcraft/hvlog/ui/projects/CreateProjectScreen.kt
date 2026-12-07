package online.hcraft.hvlog.ui.projects

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import online.hcraft.hvlog.core.contract.CreateProjectRequest
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.core.contract.UpdateProjectRequest
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.ui.common.ChipRow
import online.hcraft.hvlog.ui.common.StudioHeader
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.TimestampAmber
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlinx.coroutines.launch

internal enum class ProjectDuration(val label: String, val hours: Int?) {
    HOURS_24("24 horas", 24),
    HOURS_48("48 horas", 48),
    WEEK("7 dias", 168),
    MONTH("30 dias (Mês)", 720),
    CUSTOM("Personalizado", null),
}

internal enum class ProjectDurationUnit(val label: String, val hours: Int) {
    HOURS("Horas", 1),
    DAYS("Dias", 24),
}

internal fun ProjectDuration.durationHours(value: String, unit: ProjectDurationUnit): Int? =
    hours ?: value.trim().toIntOrNull()
        ?.takeIf { it in 1..(8760 / unit.hours) }
        ?.times(unit.hours)

@Composable
fun CreateProjectScreen(
    repository: VlogRepositoryApi,
    allowBack: Boolean,
    onBack: () -> Unit,
    onCreated: () -> Unit,
    modifier: Modifier = Modifier,
    existingProject: ProjectRecord? = null,
    onDeleted: () -> Unit = {},
) {
    val initialHours = existingProject?.durationHours ?: 24
    val initialUnit = if (initialHours % 24 == 0) ProjectDurationUnit.DAYS else ProjectDurationUnit.HOURS
    val initialPreset = ProjectDuration.entries.firstOrNull { it.hours == initialHours } ?: ProjectDuration.CUSTOM
    val projectId = existingProject?.id
    var name by rememberSaveable(projectId) { mutableStateOf(existingProject?.name.orEmpty()) }
    var preset by rememberSaveable(projectId) { mutableStateOf(initialPreset) }
    var custom by rememberSaveable(projectId) {
        mutableStateOf(if (initialPreset == ProjectDuration.CUSTOM) (initialHours / initialUnit.hours).toString() else "")
    }
    var unit by rememberSaveable(projectId) {
        mutableStateOf(if (initialPreset == ProjectDuration.CUSTOM) initialUnit else ProjectDurationUnit.HOURS)
    }
    var confirmDeletion by rememberSaveable(projectId) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val now by rememberProjectClock()
    val hours = preset.durationHours(custom, unit)
    val invalidDuration = preset == ProjectDuration.CUSTOM && custom.isNotEmpty() && hours == null
    val title = if (existingProject == null) "Novo projeto" else "Editar projeto"
    val start = remember(existingProject) {
        existingProject?.let {
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(it.startsAtMs), ZoneOffset.ofTotalSeconds(it.utcOffsetSeconds))
        }
    } ?: now

    fun submit(failureMessage: String, onSuccess: () -> Unit, operation: suspend () -> Result<*>) {
        if (saving) return
        saving = true
        error = null
        focus.clearFocus()
        scope.launch {
            try {
                operation().onSuccess { onSuccess() }.onFailure { error = failureMessage }
            } finally {
                saving = false
            }
        }
    }

    BackHandler(enabled = !allowBack || saving) {}
    Column(modifier.fillMaxSize().imePadding()) {
        if (allowBack) StudioHeader(onBack = { if (!saving) onBack() }, title = title)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!allowBack) Text(title, style = MaterialTheme.typography.headlineLarge)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Nome do projeto") },
                    placeholder = { Text("Ex.: 48 horas em SP, Obra Centro") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    singleLine = true,
                    enabled = !saving,
                )
                Column {
                    Text("Duração do projeto", style = MaterialTheme.typography.titleMedium)
                    ChipRow(ProjectDuration.entries.take(3), preset, { it.label }, { if (!saving) preset = it })
                    ChipRow(ProjectDuration.entries.drop(3), preset, { it.label }, { if (!saving) preset = it })
                }
                if (preset == ProjectDuration.CUSTOM) {
                    ChipRow(ProjectDurationUnit.entries, unit, { it.label }, { if (!saving) unit = it })
                    OutlinedTextField(
                        value = custom,
                        onValueChange = { if (it.all(Char::isDigit)) custom = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Duração personalizada") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = invalidDuration,
                        supportingText = if (invalidDuration) {
                            { Text("Informe um valor de 1 a ${8760 / unit.hours}.") }
                        } else null,
                        singleLine = true,
                        enabled = !saving,
                    )
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = StudioPanel,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, StudioBorder),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val startLabel = if (existingProject == null) "Agora" else start.format(ProjectDeadlineFormat)
                        Text("Início · $startLabel", color = StudioMuted)
                        val deadline = hours?.let { start.plusHours(it.toLong()).format(ProjectDeadlineFormat) }
                        Text(
                            deadline?.let { "Termina em $it" } ?: "Defina a duração para ver o término",
                            color = TimestampAmber,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(
                    onClick = {
                        val trimmedName = name.trim()
                        if (hours != null && trimmedName.isNotEmpty()) {
                            if (projectId == null) {
                                val createdAt = ZonedDateTime.now()
                                val request = CreateProjectRequest(
                                    trimmedName, hours, createdAt.toInstant().toEpochMilli(), createdAt.offset.totalSeconds,
                                )
                                submit("Não foi possível criar o projeto.", onCreated) { repository.createProject(request) }
                            } else {
                                val request = UpdateProjectRequest(projectId, trimmedName, hours)
                                submit("Não foi possível salvar o projeto.", onCreated) { repository.updateProject(request) }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = name.isNotBlank() && hours != null && !saving,
                ) {
                    Text(
                        when {
                            saving -> "Aguarde..."
                            existingProject != null -> "Salvar alterações"
                            else -> "Criar e começar a gravar"
                        },
                    )
                }
                if (existingProject != null) {
                    TextButton(
                        onClick = { confirmDeletion = true },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !saving,
                    ) { Text("Excluir projeto", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    if (confirmDeletion && existingProject != null) {
        DeleteProjectDialog(
            project = existingProject,
            onDismiss = { confirmDeletion = false },
            onConfirm = {
                confirmDeletion = false
                submit("Não foi possível excluir o projeto.", onDeleted) { repository.deleteProject(existingProject.id) }
            },
        )
    }
}
