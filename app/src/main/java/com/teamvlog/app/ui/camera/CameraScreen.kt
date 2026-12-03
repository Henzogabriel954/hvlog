package com.teamvlog.app.ui.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.GridOff
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.teamvlog.app.core.contract.CaptureState
import com.teamvlog.app.ui.common.ChipRow
import com.teamvlog.app.ui.common.ClipThumbnail
import com.teamvlog.app.ui.common.ClockFormat
import com.teamvlog.app.ui.common.StudioPill
import com.teamvlog.app.ui.common.clipCountLabel
import com.teamvlog.app.ui.projects.ProjectCompleteLabel
import com.teamvlog.app.ui.projects.remainingHours
import com.teamvlog.app.ui.theme.CameraDigits
import com.teamvlog.app.ui.theme.ShutterRed
import com.teamvlog.app.ui.theme.StudioBorder
import com.teamvlog.app.ui.theme.StudioMuted
import com.teamvlog.app.ui.theme.StudioPanel
import com.teamvlog.app.ui.theme.TimestampAmber
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

private val ViewfinderShape = RoundedCornerShape(20.dp)

@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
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

    BoxWithConstraints(modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            CameraHeader(
                projectLabel = project?.let { "${it.name} · ${clipCountLabel(clips.size)}" }
                    ?: "Hoje · ${clipCountLabel(todayCount)}",
                projectStatus = project?.let {
                    it.remainingHours(now.toInstant().toEpochMilli())?.let { hours -> "Restam ${hours}h" }
                        ?: ProjectCompleteLabel
                },
                onProjects = onProjects,
                enabled = !busy,
                onTimeline = onTimeline,
                onSettings = onSettings,
            )
            if (preview == null) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(Icons.Outlined.Videocam, null, Modifier.size(38.dp), tint = TimestampAmber)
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
                Spacer(Modifier.height(12.dp))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CameraViewfinder(
                        preview = preview,
                        grid = grid,
                        clock = clock,
                        recording = recording != null,
                        progress = progress,
                        onFocus = { position ->
                            viewModel.controller.focusAt(preview.meteringPointFactory, position.x, position.y)
                        },
                    )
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
                        ) { Text("Sem áudio · Ativar mic") }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        IconButton(
                            onClick = viewModel.controller::toggleFlash,
                            enabled = controls.hasFlashUnit && !busy,
                        ) {
                            Icon(
                                if (controls.flashEnabled) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                                if (controls.flashEnabled) "Desligar flash" else "Ligar flash",
                                tint = if (controls.flashEnabled) TimestampAmber else StudioMuted,
                            )
                        }
                        ChipRow(
                            controls.availableZoomPresets,
                            controls.currentZoomRatio,
                            { "${it.toString().removeSuffix(".0")}x" },
                            viewModel.controller::setZoomRatio,
                            Modifier.weight(1f, fill = false),
                        )
                        IconButton(
                            onClick = { viewModel.controller.flipCamera(owner, preview) },
                            enabled = controls.isBound && !busy,
                        ) { Icon(Icons.Outlined.Cameraswitch, "Alternar câmera") }
                        IconButton(onClick = { grid = !grid }) {
                            Icon(
                                if (grid) Icons.Outlined.GridOn else Icons.Outlined.GridOff,
                                if (grid) "Ocultar grade" else "Mostrar grade",
                                tint = if (grid) TimestampAmber else StudioMuted,
                            )
                        }
                    }
                }

                Column(
                    Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val status = when {
                        recording != null -> {
                            val remaining = (recording.targetMs - recording.elapsedMs).coerceAtLeast(0)
                            "●  ${(remaining + 999) / 1_000}s"
                        }
                        busy -> "Salvando 16:9..."
                        message != null -> message
                        capture is CaptureState.Error -> "A câmera encontrou um erro."
                        else -> "Duração do clipe"
                    }
                    Text(status.orEmpty(), style = CameraDigits, color = if (busy) TimestampAmber else StudioMuted)
                    ChipRow((2..5).toList(), duration, { "${it}s" }, viewModel::selectDuration)
                    Row(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ClipThumbnail(
                                latest?.thumbnailPath,
                                Modifier.width(70.dp).aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = !busy, role = Role.Button, onClick = onTimeline)
                                    .semantics { contentDescription = "Abrir clipes recentes" },
                            )
                            Text("Clipes", style = MaterialTheme.typography.labelSmall, color = StudioMuted)
                        }
                        Shutter(
                            recording = recording != null,
                            normalizing = busy && recording == null,
                            progress = progress,
                            enabled = controls.isBound && (!busy || recording != null),
                            onClick = viewModel::captureClip,
                        )
                        Column(Modifier.width(70.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            IconButton(onClick = onSettings, enabled = !busy) {
                                Icon(Icons.Outlined.Tune, "Ajustes do período e do widget")
                            }
                            Text("Ajustes", style = MaterialTheme.typography.labelSmall, color = StudioMuted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraHeader(
    projectLabel: String,
    projectStatus: String?,
    onProjects: () -> Unit,
    enabled: Boolean,
    onTimeline: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TextButton(
            onClick = onProjects,
            enabled = enabled,
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.textButtonColors(containerColor = StudioPanel, contentColor = MaterialTheme.colorScheme.onSurface),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(projectLabel, maxLines = 2, overflow = TextOverflow.Ellipsis)
                projectStatus?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = TimestampAmber,
                    )
                }
            }
        }
        OutlinedButton(onClick = onTimeline, enabled = enabled) {
            Text("Montar")
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp))
        }
        IconButton(onClick = onSettings, enabled = enabled) { Icon(Icons.Outlined.Settings, "Configurações") }
    }
}

@Composable
private fun CameraViewfinder(
    preview: PreviewView,
    grid: Boolean,
    clock: String,
    recording: Boolean,
    progress: Float,
    onFocus: (Offset) -> Unit,
) {
    var focus by remember { mutableStateOf<Offset?>(null) }
    val focusAt by rememberUpdatedState(onFocus)
    LaunchedEffect(focus) {
        if (focus != null) {
            delay(850)
            focus = null
        }
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(ViewfinderShape)
            .background(StudioPanel).border(1.dp, StudioBorder, ViewfinderShape),
    ) {
        AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
        Canvas(
            Modifier.matchParentSize().pointerInput(Unit) {
                detectTapGestures { point ->
                    focusAt(point)
                    focus = point
                }
            },
        ) {
            if (grid) {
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
            if (recording) {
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
                measure.getSegment(0f, measure.length * progress, segment)
                drawPath(segment, ShutterRed, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        Box(Modifier.padding(9.dp)) {
            StudioPill(
                text = if (recording) "●  GRAVANDO 16:9" else "16:9 HORIZONTAL",
                color = if (recording) ShutterRed else StudioMuted,
            )
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(9.dp)) {
            StudioPill(clock, style = CameraDigits, color = TimestampAmber)
        }
    }
}

@Composable
private fun Shutter(
    recording: Boolean,
    normalizing: Boolean,
    progress: Float,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val label = if (recording) "Parar gravação" else "Gravar clipe"
    Box(
        Modifier.size(88.dp).clip(CircleShape)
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
            else -> Box(Modifier.size(66.dp).background(ShutterRed.copy(alpha = if (enabled) 1f else 0.45f), CircleShape))
        }
    }
}
