package com.teamvlog.app.ui.projects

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
import com.teamvlog.app.core.contract.CreateProjectRequest
import com.teamvlog.app.core.contract.VlogRepositoryApi
import com.teamvlog.app.ui.common.ChipRow
import com.teamvlog.app.ui.common.StudioHeader
import com.teamvlog.app.ui.theme.StudioBorder
import com.teamvlog.app.ui.theme.StudioMuted
import com.teamvlog.app.ui.theme.StudioPanel
import com.teamvlog.app.ui.theme.TimestampAmber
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
) {
    var name by rememberSaveable { mutableStateOf("") }
    var preset by rememberSaveable { mutableStateOf(ProjectDuration.HOURS_24) }
    var custom by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableStateOf(ProjectDurationUnit.HOURS) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val now by rememberProjectClock()
    val hours = preset.durationHours(custom, unit)
    val invalidDuration = preset == ProjectDuration.CUSTOM && custom.isNotEmpty() && hours == null

    BackHandler(enabled = allowBack && saving) {}
    Column(modifier.fillMaxSize().imePadding()) {
        if (allowBack) StudioHeader(onBack = { if (!saving) onBack() }, title = "Novo projeto")
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!allowBack) Text("Novo projeto", style = MaterialTheme.typography.headlineLarge)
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
                        Text("Início · Agora", color = StudioMuted)
                        val deadline = hours?.let { now.plusHours(it.toLong()).format(ProjectDeadlineFormat) }
                        Text(
                            deadline?.let { "Termina em $it" } ?: "Defina a duração para ver o término",
                            color = TimestampAmber,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
                if (failed) Text("Não foi possível criar o projeto.", color = MaterialTheme.colorScheme.error)
                Button(
                    onClick = {
                        if (hours != null && name.isNotBlank() && !saving) {
                            saving = true
                            failed = false
                            focus.clearFocus()
                            val start = ZonedDateTime.now()
                            val request = CreateProjectRequest(name.trim(), hours, start.toInstant().toEpochMilli(), start.offset.totalSeconds)
                            scope.launch {
                                try {
                                    repository.createProject(request)
                                        .onSuccess { onCreated() }
                                        .onFailure { failed = true }
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = name.isNotBlank() && hours != null && !saving,
                ) { Text(if (saving) "Criando projeto..." else "Criar e começar a gravar") }
            }
        }
    }
}
