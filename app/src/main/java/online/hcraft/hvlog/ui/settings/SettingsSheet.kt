package online.hcraft.hvlog.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import online.hcraft.hvlog.core.contract.SyncSummary
import online.hcraft.hvlog.core.contract.TimestampFormat
import online.hcraft.hvlog.core.contract.TimestampStyle
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.core.contract.WidgetPeriod
import online.hcraft.hvlog.media.DeviceVideoCapabilities
import online.hcraft.hvlog.ui.camera.nextClipDuration
import online.hcraft.hvlog.ui.camera.normalizeClipDuration
import online.hcraft.hvlog.ui.common.ChipRow
import online.hcraft.hvlog.ui.common.CyclePillButton
import online.hcraft.hvlog.ui.common.StudioDraggableSheet
import online.hcraft.hvlog.ui.common.label
import online.hcraft.hvlog.ui.onboarding.withProfile
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.TimestampAmber

@Composable
fun SettingsSheet(repository: VlogRepositoryApi, onDismiss: () -> Unit, onProjects: () -> Unit) {
    val context = LocalContext.current
    val settings by repository.settingsFlow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val supportedResolutions = remember(context) { DeviceVideoCapabilities.supportedPresets(context) }
    var firstName by rememberSaveable(settings.collaboratorFirstName) { mutableStateOf(settings.collaboratorFirstName) }
    var lastName by rememberSaveable(settings.collaboratorLastName) { mutableStateOf(settings.collaboratorLastName) }
    var duration by rememberSaveable(settings.defaultDurationSeconds) {
        mutableStateOf(normalizeClipDuration(settings.defaultDurationSeconds))
    }
    var resolution by rememberSaveable(settings.resolution) {
        mutableStateOf(DeviceVideoCapabilities.clampPreset(context, settings.resolution))
    }
    var widgetPeriod by rememberSaveable(settings.widgetPeriod) { mutableStateOf(settings.widgetPeriod) }
    var format by rememberSaveable(settings.timestampFormat) { mutableStateOf(settings.timestampFormat) }
    var style by rememberSaveable(settings.timestampStyle, settings.showTimestampByDefault) {
        mutableStateOf(if (settings.showTimestampByDefault) settings.timestampStyle else TimestampStyle.HIDDEN)
    }
    var sync by remember { mutableStateOf<SyncSummary?>(null) }
    var syncFailed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    LaunchedEffect(repository) {
        repository.clipsFlow.collect {
            repository.getSyncSummary()
                .onSuccess { summary ->
                    sync = summary
                    syncFailed = false
                }
                .onFailure { syncFailed = true }
        }
    }

    StudioDraggableSheet(enabled = !saving, onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Ajustes", style = MaterialTheme.typography.headlineMedium)
            OutlinedTextField(
                value = firstName,
                onValueChange = { firstName = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Nome") },
                singleLine = true,
                enabled = !saving,
            )
            OutlinedTextField(
                value = lastName,
                onValueChange = { lastName = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Sobrenome") },
                singleLine = true,
                enabled = !saving,
            )
            OutlinedButton(onClick = onProjects, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text("Gerenciar projetos")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Duração padrão", style = MaterialTheme.typography.titleMedium)
                CyclePillButton(
                    text = "${duration}s",
                    contentDescription = "Duração padrão ${duration}s, toque para alternar",
                    enabled = !saving,
                    accent = true,
                    onClick = { duration = nextClipDuration(duration) },
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Resolução padrão", style = MaterialTheme.typography.titleMedium)
                CyclePillButton(
                    text = resolution.label,
                    contentDescription = "Resolução padrão ${resolution.label}, toque para alternar",
                    enabled = !saving && supportedResolutions.size > 1,
                    accent = true,
                    onClick = {
                        val currentIndex = supportedResolutions.indexOf(resolution).coerceAtLeast(0)
                        resolution = supportedResolutions[(currentIndex + 1) % supportedResolutions.size]
                    },
                )
            }
            SettingsOption("Período do widget") {
                ChipRow(WidgetPeriod.entries, widgetPeriod, { it.label() }, { widgetPeriod = it }, enabled = !saving)
            }
            SettingsOption("Formato padrão do horário") {
                ChipRow(TimestampFormat.entries, format, { it.label() }, { format = it }, enabled = !saving)
            }
            SettingsOption("Estilo padrão do horário") {
                ChipRow(TimestampStyle.entries, style, { it.label() }, { style = it }, enabled = !saving)
            }

            Surface(
                modifier = Modifier.fillMaxWidth(), color = StudioPanel,
                shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, StudioBorder),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("Sincronização na Nuvem", style = MaterialTheme.typography.titleMedium)
                    val adapter = sync?.adapterName ?: "LocalNoOpSyncAdapter"
                    Text("Modo Offline/Local ativo · Sync-Ready ($adapter)", color = TimestampAmber)
                    sync?.let {
                        Text("${it.localOnlyCount} locais · ${it.pendingUploadCount} pendentes", color = StudioMuted)
                    }
                    if (syncFailed) Text("Contagem indisponível.", color = StudioMuted)
                }
            }
            if (saveFailed) {
                Text("Não foi possível salvar os ajustes.", color = MaterialTheme.colorScheme.error)
            }
            Button(
                onClick = {
                    val profile = repository.settingsFlow.value.withProfile(firstName, lastName) ?: return@Button
                    saving = true
                    saveFailed = false
                    val updated = profile.copy(
                        defaultDurationSeconds = duration,
                        resolution = resolution,
                        widgetPeriod = widgetPeriod,
                        timestampFormat = format,
                        timestampStyle = style,
                        showTimestampByDefault = style != TimestampStyle.HIDDEN,
                    )
                    scope.launch {
                        try {
                            val result = repository.updateSettings(updated)
                            if (result.isSuccess) onDismiss() else saveFailed = true
                        } finally {
                            saving = false
                        }
                    }
                },
                enabled = firstName.isNotBlank() && lastName.isNotBlank() && !saving,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (saving) "Salvando..." else "Salvar ajustes") }
        }
    }
}

@Composable
private fun SettingsOption(label: String, content: @Composable () -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.titleMedium)
        content()
    }
}
