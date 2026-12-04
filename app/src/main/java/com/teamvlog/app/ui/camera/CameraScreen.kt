package com.teamvlog.app.ui.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GridOff
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teamvlog.app.core.contract.CaptureState
import com.teamvlog.app.ui.common.ClipThumbnail
import com.teamvlog.app.ui.common.ClockFormat
import com.teamvlog.app.ui.common.StudioPill
import com.teamvlog.app.ui.common.clipCountLabel
import com.teamvlog.app.ui.projects.remainingHours
import com.teamvlog.app.ui.theme.CameraDigits
import com.teamvlog.app.ui.theme.ShutterRed
import com.teamvlog.app.ui.theme.StudioBorder
import com.teamvlog.app.ui.theme.StudioMuted
import com.teamvlog.app.ui.theme.StudioPanel
import com.teamvlog.app.ui.theme.TimestampAmber
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

private const val ViewfinderRatio = 16f / 9f
private val ViewfinderShape = RoundedCornerShape(20.dp)
private val LandscapeRailWidth = 124.dp
private val LandscapeHorizontalSpacing = 12.dp
private val LandscapeVerticalPadding = 8.dp

@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    onBack: () -> Unit,
    onTimeline: () -> Unit,
    onSettings: () -> Unit,
    onProjects: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val owner = LocalLifecycleOwner.current
    fun hasPermission(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    fun openPermissionSettings() {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
        )
    }

    var permissionGranted by remember { mutableStateOf(hasPermission(Manifest.permission.CAMERA)) }
    var micGranted by remember { mutableStateOf(hasPermission(Manifest.permission.RECORD_AUDIO)) }
    var requestedPermission by rememberSaveable { mutableStateOf(false) }
    var requestedMic by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionGranted = granted
    }
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted = granted
        requestedMic = !granted
    }
    DisposableEffect(owner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionGranted = hasPermission(Manifest.permission.CAMERA)
                micGranted = hasPermission(Manifest.permission.RECORD_AUDIO)
                if (micGranted) requestedMic = false
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val project by viewModel.activeProject.collectAsStateWithLifecycle()
    val controls by viewModel.controls.collectAsStateWithLifecycle()
    val capture by viewModel.capture.collectAsStateWithLifecycle()
    val saving by viewModel.saving.collectAsStateWithLifecycle()
    val duration by viewModel.duration.collectAsStateWithLifecycle()
    val clips by viewModel.recentClips.collectAsStateWithLifecycle()
    val latest by viewModel.latestClip.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    var grid by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        viewModel.refreshRecentClips(refreshArchive = true)
        while (true) {
            now = ZonedDateTime.now()
            delay(1_000)
        }
    }
    LaunchedEffect(now.toEpochSecond() / 60) {
        viewModel.refreshRecentClips()
    }

    val midnight = now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
    val todayCount = remember(clips, midnight) { clips.count { it.recordedAtMs >= midnight } }
    val clock = now.format(ClockFormat)
    val recording = capture as? CaptureState.Recording
    val busy = recording != null || saving || capture == CaptureState.Normalizing
    val progress by animateFloatAsState(
        targetValue = recording?.let { it.elapsedMs.toFloat() / it.targetMs.coerceAtLeast(1) }
            ?.coerceIn(0f, 1f) ?: 0f,
        animationSpec = tween(120),
        label = "Progresso da gravação",
    )
    val preview = if (permissionGranted) {
        remember(context) {
            PreviewView(context).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }
        }
    } else null

    if (preview != null) {
        DisposableEffect(owner, preview, viewModel) {
            viewModel.controller.bindPreview(owner, preview)
            onDispose(viewModel::detachPreview)
        }
    }

    BackHandler(enabled = busy) {}
    val projectLabel = project?.let { "${it.name} · ${clipCountLabel(it.clipCount)}" }
        ?: "Hoje · ${clipCountLabel(todayCount)}"
    val projectStatus = project?.let {
        it.remainingHours(now.toInstant().toEpochMilli())?.let { hours -> "Restam ${hours}h" } ?: "Concluído"
    }
    val status = when {
        recording != null -> {
            val remaining = (recording.targetMs - recording.elapsedMs).coerceAtLeast(0)
            "${(remaining + 999) / 1_000}s"
        }
        busy -> "Salvando 16:9..."
        message != null -> message
        capture is CaptureState.Error -> "A câmera encontrou um erro."
        else -> null
    }
    val projectPill: @Composable (Modifier) -> Unit = { pillModifier ->
        CameraProjectPill(projectLabel, projectStatus, onProjects, !busy, pillModifier)
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val isLandscape = maxWidth > maxHeight
        if (preview == null) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                CameraHeader(onBack, onSettings, !busy, projectPill)
                Icon(Icons.Filled.Videocam, null, Modifier.size(38.dp), tint = TimestampAmber)
                Text("Ative a câmera", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Permita o acesso à câmera para enquadrar e gravar seus clipes.",
                    color = StudioMuted,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = {
                    requestedPermission = true
                    launcher.launch(Manifest.permission.CAMERA)
                }) { Text("Permitir gravação") }
                if (requestedPermission) {
                    TextButton(onClick = ::openPermissionSettings) { Text("Abrir ajustes do aparelho") }
                }
            }
        } else {
            val onFocus: (Offset) -> Unit = { position ->
                viewModel.controller.focusAt(preview.meteringPointFactory, position.x, position.y)
            }
            val onFlipCamera by rememberUpdatedState {
                if (controls.isBound && !busy) {
                    viewModel.controller.flipCamera(owner, preview)
                }
            }
            val zoomPresets = remember(controls.availableZoomPresets, controls.maxZoomRatio) {
                zoomPresetsFor(controls.availableZoomPresets, controls.maxZoomRatio)
            }
            val frame = CameraFrame(grid, clock, recording != null, progress) { onFlipCamera() }
            // Moving this content between layouts keeps the same AndroidView attached to the preview.
            val viewfinder = remember(preview) {
                movableContentOf { state: CameraFrame, size: Modifier, focus: (Offset) -> Unit, overlay: @Composable BoxScope.() -> Unit ->
                    CameraViewfinder(preview, state, size, focus, state.onDoubleTap, overlay)
                }
            }
            val flash: @Composable () -> Unit = {
                IconButton(onClick = viewModel.controller::toggleFlash, enabled = controls.hasFlashUnit && !busy) {
                    Icon(
                        if (controls.flashEnabled) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                        if (controls.flashEnabled) "Desligar flash" else "Ligar flash",
                        tint = if (controls.flashEnabled) TimestampAmber else StudioMuted,
                    )
                }
            }
            val flip: @Composable () -> Unit = {
                IconButton(onClick = { onFlipCamera() }, enabled = controls.isBound && !busy) {
                    Icon(Icons.Filled.Cameraswitch, "Alternar câmera")
                }
            }
            val gridToggle: @Composable () -> Unit = {
                IconButton(onClick = { grid = !grid }) {
                    Icon(
                        if (grid) Icons.Filled.GridOn else Icons.Filled.GridOff,
                        if (grid) "Ocultar grade" else "Mostrar grade",
                        tint = if (grid) TimestampAmber else StudioMuted,
                    )
                }
            }
            val zoomButton: @Composable (Modifier) -> Unit = { zoomModifier ->
                val zoomLabel = formatZoomLabel(controls.currentZoomRatio)
                CyclePillButton(
                    text = zoomLabel,
                    contentDescription = "Zoom $zoomLabel, toque para alternar",
                    enabled = controls.isBound && !busy && zoomPresets.size > 1,
                    onClick = {
                        viewModel.controller.setZoomRatio(nextZoomPreset(zoomPresets, controls.currentZoomRatio))
                    },
                    modifier = zoomModifier,
                )
            }
            val durationButton: @Composable (Modifier) -> Unit = { durationModifier ->
                CyclePillButton(
                    text = "${duration}s",
                    contentDescription = "Duração ${duration}s, toque para alternar",
                    enabled = !busy,
                    accent = true,
                    onClick = viewModel::cycleDuration,
                    modifier = durationModifier,
                )
            }
            val mic: @Composable () -> Unit = {
                if (!micGranted) {
                    TextButton(
                        onClick = {
                            if (requestedMic && activity != null &&
                                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
                            ) {
                                openPermissionSettings()
                            } else {
                                micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        enabled = !busy,
                        colors = ButtonDefaults.textButtonColors(containerColor = StudioPanel, contentColor = StudioMuted),
                    ) {
                        Icon(Icons.Filled.MicOff, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isLandscape) "Ativar mic" else "Sem áudio · Ativar mic")
                    }
                }
            }
            val clipsButton: @Composable (Dp) -> Unit = { width ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    ClipThumbnail(
                        latest?.thumbnailPath,
                        Modifier.width(width).aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !busy, role = Role.Button, onClick = onTimeline)
                            .semantics { contentDescription = "Abrir clipes recentes" },
                    )
                    Text("Clipes", style = MaterialTheme.typography.labelSmall, color = StudioMuted)
                }
            }
            val shutter: @Composable (Dp) -> Unit = { size ->
                Shutter(
                    recording = recording != null,
                    normalizing = busy && recording == null,
                    progress = progress,
                    enabled = controls.isBound && (!busy || recording != null),
                    onClick = viewModel::captureClip,
                    diameter = size,
                )
            }
            val statusText: @Composable (String) -> Unit = { text ->
                Text(text, style = CameraDigits, color = if (busy) TimestampAmber else StudioMuted, textAlign = TextAlign.Center)
            }
            val emptySpaceDoubleTap = Modifier.pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onFlipCamera() })
            }

            if (isLandscape) {
                val availableWidth = (maxWidth - LandscapeRailWidth - LandscapeHorizontalSpacing * 3)
                    .coerceAtLeast(0.dp)
                val availableHeight = (maxHeight - LandscapeVerticalPadding * 2).coerceAtLeast(0.dp)
                val width = minOf(availableWidth, availableHeight * ViewfinderRatio)
                Row(
                    Modifier.fillMaxSize().then(emptySpaceDoubleTap).padding(
                        horizontal = LandscapeHorizontalSpacing,
                        vertical = LandscapeVerticalPadding,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(LandscapeHorizontalSpacing),
                ) {
                    Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        viewfinder(
                            frame,
                            Modifier.width(width).height(width / ViewfinderRatio),
                            onFocus,
                        ) {
                            projectPill(Modifier.align(Alignment.BottomStart).padding(9.dp).widthIn(max = width / 2))
                        }
                    }
                    Column(
                        Modifier.width(LandscapeRailWidth).fillMaxHeight().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            CameraBackButton(onBack, !busy)
                            flash()
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            flip()
                            gridToggle()
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            zoomButton(Modifier)
                            durationButton(Modifier)
                        }
                        shutter(70.dp)
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            clipsButton(62.dp)
                            IconButton(onClick = onSettings, enabled = !busy) {
                                Icon(Icons.Filled.Tune, "Ajustes do período e do widget")
                            }
                        }
                        status?.let { statusText(it) }
                        mic()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight).then(emptySpaceDoubleTap).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    CameraHeader(onBack, onSettings, !busy, projectPill)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        viewfinder(
                            frame,
                            Modifier.fillMaxWidth().aspectRatio(ViewfinderRatio),
                            onFocus,
                        ) {}
                        mic()
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            flash()
                            zoomButton(Modifier)
                            flip()
                            gridToggle()
                        }
                    }
                    Column(
                        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        statusText(status ?: "Duração do clipe")
                        durationButton(Modifier)
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            clipsButton(70.dp)
                            shutter(88.dp)
                            Column(Modifier.width(70.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                IconButton(onClick = onSettings, enabled = !busy) {
                                    Icon(Icons.Filled.Tune, "Ajustes do período e do widget")
                                }
                                Text("Ajustes", style = MaterialTheme.typography.labelSmall, color = StudioMuted)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraHeader(
    onBack: () -> Unit,
    onSettings: () -> Unit,
    enabled: Boolean,
    projectPill: @Composable (Modifier) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CameraBackButton(onBack, enabled)
        projectPill(Modifier.weight(1f))
        IconButton(onClick = onSettings, enabled = enabled) {
            Icon(Icons.Filled.Settings, "Configurações")
        }
    }
}

@Composable
private fun CameraBackButton(onBack: () -> Unit, enabled: Boolean) {
    IconButton(onClick = onBack, enabled = enabled) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar para projetos")
    }
}

@Composable
private fun CameraProjectPill(
    label: String,
    status: String?,
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(containerColor = StudioPanel, contentColor = MaterialTheme.colorScheme.onSurface),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Column {
            Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            status?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = TimestampAmber) }
        }
    }
}

internal fun zoomPresetsFor(availablePresets: List<Float>, maxZoomRatio: Float): List<Float> {
    val bounded = availablePresets.filter { it in 1f..maxZoomRatio }
    if (bounded.isNotEmpty()) return bounded
    return listOf(1f, 2f, 3f).filter { it <= maxZoomRatio }.ifEmpty { listOf(1f) }
}

internal fun nextZoomPreset(presets: List<Float>, currentZoomRatio: Float): Float {
    if (presets.isEmpty()) return 1f
    val activeIndex = presets.indices.minByOrNull { kotlin.math.abs(presets[it] - currentZoomRatio) } ?: 0
    return presets[(activeIndex + 1) % presets.size]
}

internal fun formatZoomLabel(ratio: Float): String {
    val rounded = kotlin.math.round(ratio * 10f) / 10f
    return if (rounded % 1f == 0f) "${rounded.toInt()}x" else "${rounded}x"
}

@Composable
private fun CyclePillButton(
    text: String,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.semantics { this.contentDescription = contentDescription },
        color = StudioPanel,
        contentColor = if (accent) TimestampAmber else MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, if (accent && enabled) TimestampAmber.copy(alpha = 0.65f) else StudioBorder),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            style = CameraDigits,
            textAlign = TextAlign.Center,
        )
    }
}

private data class CameraFrame(
    val grid: Boolean,
    val clock: String,
    val recording: Boolean,
    val progress: Float,
    val onDoubleTap: () -> Unit,
)

@Composable
private fun CameraViewfinder(
    preview: PreviewView,
    frame: CameraFrame,
    modifier: Modifier,
    onFocus: (Offset) -> Unit,
    onDoubleTap: () -> Unit,
    overlay: @Composable BoxScope.() -> Unit,
) {
    var focus by remember { mutableStateOf<Offset?>(null) }
    val focusAt by rememberUpdatedState(onFocus)
    val flipAt by rememberUpdatedState(onDoubleTap)
    LaunchedEffect(focus) {
        if (focus != null) {
            delay(850)
            focus = null
        }
    }
    Box(
        modifier.clip(ViewfinderShape)
            .background(StudioPanel).border(1.dp, StudioBorder, ViewfinderShape),
    ) {
        AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
        Canvas(
            Modifier.matchParentSize().pointerInput(Unit) {
                detectTapGestures(
                    onTap = { point ->
                        focusAt(point)
                        focus = point
                    },
                    onDoubleTap = { flipAt() },
                )
            },
        ) {
            if (frame.grid) {
                for (line in 1..2) {
                    val x = size.width * line / 3
                    val y = size.height * line / 3
                    drawLine(Color.White.copy(alpha = 0.42f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.42f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
            }
            focus?.let { point ->
                val radius = 18.dp.toPx()
                drawRoundRect(
                    TimestampAmber,
                    topLeft = point - Offset(radius, radius),
                    size = Size(radius * 2, radius * 2),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = Stroke(1.dp.toPx()),
                )
            }
            if (frame.recording) {
                val inset = 1.5.dp.toPx()
                val outline = Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            androidx.compose.ui.geometry.Rect(inset, inset, size.width - inset, size.height - inset),
                            CornerRadius(19.dp.toPx()),
                        ),
                    )
                }
                val stroke = 3.dp.toPx()
                drawPath(outline, ShutterRed.copy(alpha = 0.35f), style = Stroke(stroke))
                val measure = PathMeasure().apply { setPath(outline, true) }
                val segment = Path()
                measure.getSegment(0f, measure.length * frame.progress, segment)
                drawPath(segment, ShutterRed, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Box(Modifier.padding(9.dp)) {
            StudioPill(
                text = if (frame.recording) "GRAVANDO 16:9" else "16:9 HORIZONTAL",
                color = if (frame.recording) ShutterRed else StudioMuted,
            )
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(9.dp)) {
            StudioPill(frame.clock, style = CameraDigits, color = TimestampAmber)
        }
        overlay()
    }
}

@Composable
private fun Shutter(
    recording: Boolean,
    normalizing: Boolean,
    progress: Float,
    enabled: Boolean,
    onClick: () -> Unit,
    diameter: Dp,
) {
    val label = if (recording) "Parar gravação" else "Gravar clipe"
    Box(
        Modifier.size(diameter).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val stroke = 2.dp.toPx()
            drawCircle(StudioBorder, radius = size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
            if (recording) {
                drawArc(
                    ShutterRed, -90f, 360f * (1f - progress), false,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        when {
            normalizing -> CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
            recording -> Box(Modifier.size(28.dp).background(ShutterRed, RoundedCornerShape(6.dp)))
            else -> Box(
                Modifier.size(diameter * 0.75f)
                    .background(ShutterRed.copy(alpha = if (enabled) 1f else 0.45f), CircleShape),
            )
        }
    }
}
