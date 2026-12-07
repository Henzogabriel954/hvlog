package online.hcraft.hvlog.ui.editor

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.RenderPlan
import online.hcraft.hvlog.core.contract.ResolutionPreset
import online.hcraft.hvlog.core.contract.TimestampFormat
import online.hcraft.hvlog.core.contract.TimestampStyle
import online.hcraft.hvlog.media.DeviceVideoCapabilities
import online.hcraft.hvlog.ui.common.ChipRow
import online.hcraft.hvlog.ui.common.ClipThumbnail
import online.hcraft.hvlog.ui.common.StudioHeader
import online.hcraft.hvlog.ui.common.StudioPill
import online.hcraft.hvlog.ui.common.VideoPreview
import online.hcraft.hvlog.ui.common.clockLabel
import online.hcraft.hvlog.ui.common.durationLabel
import online.hcraft.hvlog.ui.common.label
import online.hcraft.hvlog.ui.common.mediaItem
import online.hcraft.hvlog.ui.common.secondsLabel
import online.hcraft.hvlog.ui.common.title
import online.hcraft.hvlog.ui.theme.CameraDigits
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.TimestampAmber
import kotlin.math.roundToLong

private val BatchTrimOptions = linkedMapOf<Long?, String>(
    null to "Original",
    2_000L to "2.0s",
    1_500L to "1.5s",
    1_000L to "1.0s",
)

@Composable
fun CompileEditorScreen(
    viewModel: CompileEditorViewModel,
    onBack: () -> Unit,
    onExport: (RenderPlan, PeriodKind, String?, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val request = state.request
    val plan = state.plan
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
    val project = request.projectId?.let { id ->
        activeProject?.takeIf { it.id == id } ?: projects.firstOrNull { it.id == id }
    }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectionRevision by remember { mutableStateOf(0) }
    var trimId by rememberSaveable { mutableStateOf<String?>(null) }
    var activeId by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    var pendingExport by remember { mutableStateOf<Pair<RenderPlan, PeriodKind>?>(null) }
    val legacyStoragePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pendingExport?.let { (pendingPlan, period) -> onExport(pendingPlan, period, request.projectId, project?.name) }
        pendingExport = null
    }

    Column(modifier.fillMaxSize()) {
        StudioHeader(onBack, project?.name ?: request.period.title()) {
            StudioPill(durationLabel(plan?.totalDurationMs ?: 0L), style = CameraDigits)
            Button(
                onClick = {
                    if (plan != null) {
                        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
                        val requiresPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                            ContextCompat.checkSelfPermission(context, permission) != PackageManager.PERMISSION_GRANTED
                        if (requiresPermission) {
                            pendingExport = plan to request.period
                            legacyStoragePermission.launch(permission)
                        } else {
                            onExport(plan, request.period, request.projectId, project?.name)
                        }
                    }
                },
                enabled = !state.loading && !state.savingTrim && !plan?.segments.isNullOrEmpty(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            ) { Text("Exportar") }
        }

        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!plan?.segments.isNullOrEmpty()) {
                val renderPlan = requireNotNull(plan)
                val items = remember(renderPlan.segments) {
                    renderPlan.segments.map { mediaItem(it.filePath, it.clipId, it.trimStartMs, it.trimEndMs) }
                }
                val segment = renderPlan.segments.firstOrNull { it.clipId == activeId }
                    ?: renderPlan.segments.first()
                VideoPreview(
                    items = items,
                    selectedId = selectedId,
                    selectionRevision = selectionRevision,
                    repeat = true,
                    muted = renderPlan.muteOriginalAudio,
                    onItemChanged = { activeId = it },
                ) { TimestampOverlay(segment, renderPlan.timestampStyle) }
            } else {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp))
                        .background(StudioPanel),
                    Alignment.Center,
                ) {
                    if (state.loading) CircularProgressIndicator(Modifier.size(27.dp))
                    else Text(state.message ?: "Inclua clipes para ver a prévia.", color = StudioMuted)
                }
            }

            Text("Clipes da montagem", style = MaterialTheme.typography.titleMedium)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(state.clips, key = { _, clip -> clip.id }) { index, clip ->
                    EditorClip(
                        clip = clip,
                        included = clip.id !in request.excludedClipIds,
                        selected = clip.id == (trimId ?: activeId),
                        onPreview = {
                            selectedId = clip.id
                            selectionRevision++
                        },
                        onTrim = { trimId = clip.id },
                        onToggleIncluded = { viewModel.setIncluded(clip.id, it) },
                        onMoveLeft = { viewModel.moveClip(clip.id, -1) },
                        onMoveRight = { viewModel.moveClip(clip.id, 1) },
                        canMoveLeft = index > 0,
                        canMoveRight = index < state.clips.lastIndex,
                    )
                }
            }
            state.message?.takeIf { plan != null }?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            EditorOption("Corte em Lote") {
                ChipRow(BatchTrimOptions.keys.toList(), request.batchTrimMs, BatchTrimOptions::getValue, viewModel::setBatchTrim)
            }
            EditorOption("Formato do horário") {
                ChipRow(TimestampFormat.entries, request.timestampFormat, { it.label() }, { format ->
                    viewModel.updateRequest { it.copy(timestampFormat = format) }
                })
            }
            EditorOption("Estilo do horário") {
                ChipRow(TimestampStyle.entries, request.timestampStyle, { it.label() }, { style ->
                    viewModel.updateRequest { it.copy(timestampStyle = style, showTimestamp = style != TimestampStyle.HIDDEN) }
                })
            }
            EditorOption("Áudio") {
                ChipRow(listOf(false, true), request.muteOriginalAudio, { if (it) "Mudo" else "Original" }, { mute ->
                    viewModel.updateRequest { it.copy(muteOriginalAudio = mute) }
                })
            }
            EditorOption("Resolução") {
                val presets = remember(context) { DeviceVideoCapabilities.supportedPresets(context).reversed() }
                val selected = DeviceVideoCapabilities.clampPreset(context, request.resolution)
                ChipRow(presets, selected, { it.label }, { resolution ->
                    viewModel.updateRequest { it.copy(resolution = resolution) }
                })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Tag de colaborador", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Switch(
                    checked = request.showCollaboratorTag,
                    onCheckedChange = { enabled -> viewModel.updateRequest { it.copy(showCollaboratorTag = enabled) } },
                )
            }
        }
    }

    state.clips.firstOrNull { it.id == trimId && it.durationMs > 0 }?.let { clip ->
        TrimDialog(
            clip = clip,
            onDismiss = { trimId = null },
            onSave = { start, end ->
                viewModel.saveTrim(clip, start, end)
                trimId = null
            },
        )
    }
}

@Composable
private fun EditorOption(label: String, content: @Composable () -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.titleMedium)
        content()
    }
}

@Composable
private fun EditorClip(
    clip: ClipRecord,
    included: Boolean,
    selected: Boolean,
    onPreview: () -> Unit,
    onTrim: () -> Unit,
    onToggleIncluded: (Boolean) -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    canMoveLeft: Boolean,
    canMoveRight: Boolean,
) {
    Surface(
        modifier = Modifier.width(142.dp),
        shape = RoundedCornerShape(12.dp),
        color = StudioPanel,
        border = BorderStroke(1.dp, if (selected) TimestampAmber else StudioBorder),
    ) {
        Column(Modifier.padding(5.dp)) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = included, role = Role.Button, onClick = onPreview),
            ) {
                ClipThumbnail(clip.thumbnailPath, Modifier.matchParentSize())
                if (!included) Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.65f)))
                Box(Modifier.align(Alignment.BottomStart).padding(4.dp)) {
                    StudioPill(clip.clockLabel(), style = CameraDigits, color = TimestampAmber)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = onMoveLeft, enabled = canMoveLeft) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Mover clipe para a esquerda")
                }
                TextButton(
                    onClick = onTrim, enabled = clip.durationMs > 0,
                    contentPadding = PaddingValues(0.dp),
                ) { Text("Cortar", style = MaterialTheme.typography.labelSmall) }
                IconButton(onClick = onMoveRight, enabled = canMoveRight) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Mover clipe para a direita")
                }
            }
            TextButton(onClick = { onToggleIncluded(!included) }, modifier = Modifier.fillMaxWidth()) {
                Text(if (included) "Retirar do vídeo" else "Incluir no vídeo")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrimDialog(clip: ClipRecord, onDismiss: () -> Unit, onSave: (Long, Long) -> Unit) {
    var start by rememberSaveable(clip.id) { mutableStateOf(clip.trimStartMs.toFloat()) }
    var end by rememberSaveable(clip.id) { mutableStateOf(clip.trimEndMs.toFloat()) }
    var previewStart by rememberSaveable(clip.id) { mutableStateOf(clip.trimStartMs) }
    var previewEnd by rememberSaveable(clip.id) { mutableStateOf(clip.trimEndMs) }
    val previewItems = remember(clip, previewStart, previewEnd) {
        listOf(mediaItem(clip.filePath, clip.id, previewStart, previewEnd))
    }
    val valid = start.roundToLong() < end.roundToLong()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cortar clipe de ${clip.clockLabel()}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                VideoPreview(previewItems, repeat = true, autoplay = true)
                Text("Início ${secondsLabel(start.roundToLong())} · Fim ${secondsLabel(end.roundToLong())}", style = CameraDigits)
                RangeSlider(
                    value = start..end,
                    onValueChange = {
                        start = it.start
                        end = it.endInclusive
                    },
                    onValueChangeFinished = {
                        if (valid) {
                            previewStart = start.roundToLong()
                            previewEnd = end.roundToLong()
                        }
                    },
                    valueRange = 0f..clip.durationMs.toFloat(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(start.roundToLong(), end.roundToLong()) }, enabled = valid) {
                Text("Salvar corte")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
