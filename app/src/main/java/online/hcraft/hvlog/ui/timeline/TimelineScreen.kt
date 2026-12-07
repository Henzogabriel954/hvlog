package online.hcraft.hvlog.ui.timeline

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.ui.camera.ClipDurationOptions
import online.hcraft.hvlog.ui.common.ClipThumbnail
import online.hcraft.hvlog.ui.common.CyclePillButton
import online.hcraft.hvlog.ui.common.StudioPill
import online.hcraft.hvlog.ui.common.VideoPreview
import online.hcraft.hvlog.ui.common.clipCountLabel
import online.hcraft.hvlog.ui.common.clockLabel
import online.hcraft.hvlog.ui.common.durationLabel
import online.hcraft.hvlog.ui.common.mediaItem
import online.hcraft.hvlog.ui.common.rememberPressScaleState
import online.hcraft.hvlog.ui.common.secondsLabel
import online.hcraft.hvlog.ui.common.studioPressScale
import online.hcraft.hvlog.ui.projects.ProjectCompleteLabel
import online.hcraft.hvlog.ui.projects.rememberProjectClock
import online.hcraft.hvlog.ui.projects.remainingHours
import online.hcraft.hvlog.ui.theme.CameraDigits
import online.hcraft.hvlog.ui.theme.StudioBlack
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMotion
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.TimestampAmber

@Composable
fun TimelineScreen(
    viewModel: TimelineViewModel,
    onBack: () -> Unit,
    onEdit: (PeriodKind) -> Unit,
    onProjects: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeProject.collectAsStateWithLifecycle()
    var previewId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var importDraft by remember { mutableStateOf<ImportedVideoDraft?>(null) }
    var preparingImport by remember { mutableStateOf(false) }
    val total = remember(state.clips) { state.clips.sumOf { it.effectiveDurationMs } }
    val is24h = state.period is PeriodKind.Hours24
    val enteredAt = remember { SystemClock.uptimeMillis() }
    val animatedIds = remember { mutableSetOf<String>() }
    var entranceWindowOpen by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(state.clips) {
        if (entranceWindowOpen && state.clips.isNotEmpty()) {
            state.clips.forEach { animatedIds.add(it.id) }
            delay(1000L)
            entranceWindowOpen = false
        }
    }

    var pendingSaveClip by remember { mutableStateOf<ClipRecord?>(null) }

    val saveClipWithPermissionCheck: (ClipRecord) -> Unit = { clip ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingSaveClip = clip
        } else {
            viewModel.saveClipToGallery(context, clip)
        }
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        pendingSaveClip?.let { clip ->
            pendingSaveClip = null
            viewModel.saveClipToGallery(context, clip)
        }
    }

    LaunchedEffect(pendingSaveClip) {
        if (pendingSaveClip != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val pickVideoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        preparingImport = true
        scope.launch {
            viewModel.prepareImportedVideo(context, uri)
                .onSuccess { draft -> importDraft = draft }
                .onFailure { viewModel.showError(it.message ?: "Não foi possível abrir o vídeo.") }
            preparingImport = false
        }
    }

    LaunchedEffect(state.feedbackMessage, state.errorMessage) {
        if (state.feedbackMessage != null || state.errorMessage != null) {
            delay(3_500)
            viewModel.clearStatus()
        }
    }

    Column(modifier.fillMaxSize()) {
        TimelineHeader(
            activeProject = activeProject,
            is24h = is24h,
            canAddVideo = !preparingImport && !state.importing,
            onBack = onBack,
            onTogglePeriod = viewModel::togglePeriod,
            onAddVideo = {
                pickVideoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            },
            onProjects = onProjects,
        )

        if (preparingImport) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        AnimatedVisibility(visible = state.feedbackMessage != null || state.errorMessage != null) {
            StatusBanner(
                feedback = state.feedbackMessage,
                error = state.errorMessage,
                onDismiss = viewModel::clearStatus,
            )
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(152.dp),
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (is24h && !state.loading) {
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
            itemsIndexed(
                items = state.clips,
                key = { _, clip -> clip.id },
                contentType = { _, _ -> "clip" },
            ) { index, clip ->
                val animateEntrance = remember(clip.id) {
                    entranceWindowOpen && SystemClock.uptimeMillis() - enteredAt < 1000L && clip.id !in animatedIds
                }
                TimelineClipCard(
                    clip = clip,
                    staggerIndex = index,
                    animateEntrance = animateEntrance,
                    onPreview = {
                        viewModel.clearStatus()
                        previewId = clip.id
                    },
                    onSaveToGallery = { saveClipWithPermissionCheck(clip) },
                    onDelete = { deleteId = clip.id },
                    canSaveToGallery = !state.savingToGallery,
                    canDelete = !state.deleting,
                    modifier = Modifier.animateItem(
                        fadeInSpec = StudioMotion.effectsDefault(),
                        placementSpec = StudioMotion.spatialDefault(),
                        fadeOutSpec = StudioMotion.effectsFast(),
                    ),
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
        ClipPlayerDialog(
            clip = clip,
            savingToGallery = state.savingToGallery,
            feedbackMessage = state.feedbackMessage,
            errorMessage = state.errorMessage,
            onSaveToGallery = { saveClipWithPermissionCheck(clip) },
            onDismiss = { previewId = null },
        )
    }

    importDraft?.let { draft ->
        ImportTrimDialog(
            draft = draft,
            importing = state.importing,
            onConfirm = { startMs, durationSec ->
                viewModel.importTrimmedClip(context, draft, startMs, durationSec) {
                    importDraft = null
                }
            },
            onCancel = {
                viewModel.discardImportedDraft(draft)
                importDraft = null
            },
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
private fun TimelineHeader(
    activeProject: ProjectRecord?,
    is24h: Boolean,
    canAddVideo: Boolean,
    onBack: () -> Unit,
    onTogglePeriod: () -> Unit,
    onAddVideo: () -> Unit,
    onProjects: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
        }
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = activeProject?.name ?: "Clipes",
                modifier = Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (activeProject != null) {
                val now by rememberProjectClock()
                val remaining = activeProject.remainingHours(now.toInstant().toEpochMilli())
                StudioPill(
                    text = remaining?.let { "Restam ${it}h" } ?: "Concluído",
                    style = CameraDigits,
                    color = TimestampAmber,
                )
            }
        }
        IconButton(onClick = onTogglePeriod, enabled = activeProject != null) {
            Icon(
                imageVector = if (is24h) Icons.Filled.Schedule else Icons.Filled.VideoLibrary,
                contentDescription = if (is24h) "Mostrando últimas 24h, alternar para projeto" else "Mostrando projeto, alternar para 24h",
                tint = if (is24h) TimestampAmber else MaterialTheme.colorScheme.onSurface,
            )
        }
        IconButton(onClick = onAddVideo, enabled = canAddVideo) {
            Icon(Icons.Filled.Add, contentDescription = "Adicionar vídeo")
        }
        TextButton(onClick = onProjects, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text("Projetos")
        }
    }
}

@Composable
private fun StatusBanner(
    feedback: String?,
    error: String?,
    onDismiss: () -> Unit,
) {
    val text = error ?: feedback ?: return
    val isError = error != null
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        color = StudioPanel,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (isError) MaterialTheme.colorScheme.error else TimestampAmber.copy(alpha = 0.6f)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else TimestampAmber,
            )
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Filled.Close, contentDescription = "Fechar aviso", modifier = Modifier.size(16.dp), tint = StudioMuted)
            }
        }
    }
}

@Composable
private fun TimelineClipCard(
    clip: ClipRecord,
    staggerIndex: Int,
    animateEntrance: Boolean,
    onPreview: () -> Unit,
    onSaveToGallery: () -> Unit,
    onDelete: () -> Unit,
    canSaveToGallery: Boolean,
    canDelete: Boolean,
    modifier: Modifier = Modifier,
) {
    val entrance = remember(clip.id) { Animatable(if (animateEntrance) 0f else 1f) }
    LaunchedEffect(clip.id, animateEntrance) {
        if (animateEntrance && entrance.value < 1f) {
            val stagger = staggerIndex.coerceAtMost(12)
            if (stagger > 0) delay(stagger * 25L)
            entrance.animateTo(1f, StudioMotion.spatialSlow())
        }
    }
    val (interactionSource, pressScale) = rememberPressScaleState()
    Surface(
        modifier = modifier
            .graphicsLayer {
                val v = entrance.value
                alpha = v.coerceIn(0f, 1f)
                translationY = (1f - v) * 28.dp.toPx()
            }
            .studioPressScale(pressScale),
        color = StudioPanel,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioBorder),
    ) {
        Column {
            Surface(
                onClick = onPreview,
                interactionSource = interactionSource,
                color = Color.Transparent,
            ) {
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
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    secondsLabel(clip.effectiveDurationMs),
                    style = CameraDigits,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onSaveToGallery, enabled = canSaveToGallery, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.Download, "Salvar na galeria", Modifier.size(20.dp), tint = StudioMuted)
                }
                IconButton(onClick = onDelete, enabled = canDelete, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Filled.Delete, "Excluir clipe de ${clip.clockLabel()}", Modifier.size(20.dp), tint = StudioMuted)
                }
            }
        }
    }
}

@Composable
private fun ClipPlayerDialog(
    clip: ClipRecord,
    savingToGallery: Boolean,
    feedbackMessage: String?,
    errorMessage: String?,
    onSaveToGallery: () -> Unit,
    onDismiss: () -> Unit,
) {
    val items = remember(clip) {
        listOf(mediaItem(clip.filePath, clip.id, clip.trimStartMs, clip.trimEndMs))
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(16.dp).dialogCardEntrance(),
            color = StudioPanel,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, StudioBorder),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Clipe de ${clip.clockLabel()}", style = MaterialTheme.typography.titleMedium)
                    StudioPill(secondsLabel(clip.effectiveDurationMs), style = CameraDigits, color = TimestampAmber)
                }
                VideoPreview(
                    items = items,
                    autoplay = true,
                    repeat = true,
                    showSeekBar = true,
                )
                val notice = errorMessage ?: feedbackMessage
                if (notice != null) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (errorMessage != null) MaterialTheme.colorScheme.error else TimestampAmber,
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onSaveToGallery,
                        enabled = !savingToGallery,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (savingToGallery) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Salvar na galeria")
                    }
                    Button(onClick = onDismiss) {
                        Text("Voltar")
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportTrimDialog(
    draft: ImportedVideoDraft,
    importing: Boolean,
    onConfirm: (startMs: Long, durationSec: Int) -> Unit,
    onCancel: () -> Unit,
) {
    val maxDurationSec = (draft.durationMs / 1000L).toInt().coerceIn(1, 10)
    val availableDurations = remember(draft.durationMs) {
        ClipDurationOptions.filter { it <= maxDurationSec }.ifEmpty { listOf(1) }
    }
    var durationSec by remember(draft) {
        mutableIntStateOf(availableDurations.firstOrNull { it == 3 } ?: availableDurations.first())
    }
    val effectiveDurationMs = (durationSec * 1000L).coerceAtMost(draft.durationMs)
    val maxStartMs = (draft.durationMs - effectiveDurationMs).coerceAtLeast(0L)
    var startMs by remember(draft) { mutableLongStateOf(0L) }
    var previewStartMs by remember(draft) { mutableLongStateOf(0L) }
    var previewEndMs by remember(draft) { mutableLongStateOf(effectiveDurationMs) }

    val previewItems = remember(draft.tempFile.absolutePath, previewStartMs, previewEndMs) {
        listOf(
            mediaItem(
                path = draft.tempFile.absolutePath,
                id = "import_${previewStartMs}_${previewEndMs}",
                startMs = previewStartMs,
                endMs = previewEndMs,
            ),
        )
    }

    Dialog(
        onDismissRequest = { if (!importing) onCancel() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !importing,
            dismissOnClickOutside = !importing,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(16.dp).dialogCardEntrance(),
            color = StudioPanel,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, StudioBorder),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Importar e cortar vídeo", style = MaterialTheme.typography.titleLarge)
                VideoPreview(
                    items = previewItems,
                    autoplay = true,
                    repeat = true,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Início ${durationLabel(startMs)} · Corte ${secondsLabel(effectiveDurationMs)}",
                        style = CameraDigits,
                        color = TimestampAmber,
                    )
                    CyclePillButton(
                        text = secondsLabel(effectiveDurationMs),
                        contentDescription = "Duração do corte ${durationSec}s, toque para alternar",
                        enabled = !importing && availableDurations.size > 1,
                        accent = true,
                        onClick = {
                            val idx = availableDurations.indexOf(durationSec)
                            val next = availableDurations[(idx + 1) % availableDurations.size]
                            durationSec = next
                            val nextEffective = (next * 1000L).coerceAtMost(draft.durationMs)
                            val nextMaxStart = (draft.durationMs - nextEffective).coerceAtLeast(0L)
                            startMs = startMs.coerceIn(0L, nextMaxStart)
                            previewStartMs = startMs
                            previewEndMs = (startMs + nextEffective).coerceAtMost(draft.durationMs)
                        },
                    )
                }
                Slider(
                    value = startMs.toFloat().coerceIn(0f, maxStartMs.coerceAtLeast(1L).toFloat()),
                    onValueChange = { startMs = it.toLong().coerceIn(0L, maxStartMs) },
                    onValueChangeFinished = {
                        previewStartMs = startMs
                        previewEndMs = (startMs + effectiveDurationMs).coerceAtMost(draft.durationMs)
                    },
                    valueRange = 0f..maxStartMs.coerceAtLeast(1L).toFloat(),
                    enabled = !importing && maxStartMs > 0L,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onCancel, enabled = !importing) {
                        Text("Cancelar")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onConfirm(startMs, durationSec) },
                        enabled = !importing,
                    ) {
                        if (importing) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Importando...")
                        } else {
                            Text("Adicionar corte")
                        }
                    }
                }
            }
        }
    }
}

/**
 * Applies a fast spring scale-and-fade entrance to dialog card surfaces purely in the layer phase.
 */
@Composable
private fun Modifier.dialogCardEntrance(): Modifier {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        anim.animateTo(1f, StudioMotion.spatialFast())
    }
    return graphicsLayer {
        val v = anim.value
        val s = 0.94f + 0.06f * v
        scaleX = s
        scaleY = s
        alpha = v.coerceIn(0f, 1f)
    }
}
