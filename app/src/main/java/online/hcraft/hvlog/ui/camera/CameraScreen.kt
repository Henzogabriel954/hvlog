package online.hcraft.hvlog.ui.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix as AndroidMatrix
import android.graphics.Path as AndroidPath
import android.graphics.RectF as AndroidRectF
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.hcraft.hvlog.core.contract.CaptureState
import online.hcraft.hvlog.ui.common.ClipThumbnail
import online.hcraft.hvlog.ui.common.ClockFormat
import online.hcraft.hvlog.ui.common.CyclePillButton
import online.hcraft.hvlog.ui.common.StudioPill
import online.hcraft.hvlog.ui.common.clipCountLabel
import online.hcraft.hvlog.ui.common.rememberPressScaleState
import online.hcraft.hvlog.ui.common.studioPressScale
import online.hcraft.hvlog.ui.projects.remainingHours
import online.hcraft.hvlog.ui.theme.CameraDigits
import online.hcraft.hvlog.ui.theme.ShutterRed
import online.hcraft.hvlog.ui.theme.StudioBlack
import online.hcraft.hvlog.ui.theme.StudioBorder
import online.hcraft.hvlog.ui.theme.StudioMotion
import online.hcraft.hvlog.ui.theme.StudioMuted
import online.hcraft.hvlog.ui.theme.StudioPanel
import online.hcraft.hvlog.ui.theme.TimestampAmber
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val ViewfinderRatio = 16f / 9f
private val ViewfinderCornerRadius = 20.dp
private val ViewfinderShape = RoundedCornerShape(ViewfinderCornerRadius)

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
    val progressState = animateFloatAsState(
        targetValue = recording?.let { it.elapsedMs.toFloat() / it.targetMs.coerceAtLeast(1) }
            ?.coerceIn(0f, 1f) ?: 0f,
        animationSpec = StudioMotion.effectsFast(),
        label = "Progresso da gravação",
    )
    val animatedRotationDegState = animateFloatAsState(
        targetValue = controls.uiRotationDegrees.toFloat(),
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        label = "Giro do quadro da câmera",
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

    Box(modifier.fillMaxSize()) {
        if (preview == null) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val zeroRotation by rememberUpdatedState(0f)
                val zeroRotationState = remember { androidx.compose.runtime.derivedStateOf { zeroRotation } }
                CameraHeader(onBack, onSettings, !busy, rotationDegState = zeroRotationState, projectPill = projectPill)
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
            var streamState by remember(preview) {
                mutableStateOf(preview.previewStreamState.value ?: PreviewView.StreamState.IDLE)
            }
            DisposableEffect(preview, owner) {
                val observer = Observer<PreviewView.StreamState> { state -> streamState = state }
                preview.previewStreamState.observe(owner, observer)
                onDispose { preview.previewStreamState.removeObserver(observer) }
            }

            var flipGeneration by remember { mutableIntStateOf(0) }
            var flipExpectedBack by remember { mutableStateOf(controls.isBackCamera) }
            var flipSnapshot by remember { mutableStateOf<ImageBitmap?>(null) }
            var showFlipBlur by remember { mutableStateOf(false) }
            var flipIconTurns by remember { mutableIntStateOf(0) }
            val flipBlurAlphaState = animateFloatAsState(
                targetValue = if (showFlipBlur) 1f else 0f,
                animationSpec = if (showFlipBlur) StudioMotion.effectsFast() else StudioMotion.effectsDefault(),
                label = "Desfoque na troca de câmera",
            )
            val flipIconRotationState = animateFloatAsState(
                targetValue = controls.uiRotationDegrees.toFloat() + flipIconTurns * 180f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                label = "Giro do ícone de câmera",
            )
            LaunchedEffect(flipGeneration) {
                if (flipGeneration == 0) return@LaunchedEffect
                delay(180)
                withTimeoutOrNull(1_100) {
                    snapshotFlow {
                        controls.isBound &&
                            controls.isBackCamera == flipExpectedBack &&
                            streamState == PreviewView.StreamState.STREAMING
                    }.first { it }
                }
                showFlipBlur = false
            }
            LaunchedEffect(showFlipBlur, flipSnapshot) {
                if (!showFlipBlur && flipSnapshot != null) {
                    snapshotFlow { flipBlurAlphaState.value }.first { it <= 0.005f }
                    flipSnapshot = null
                }
            }

            val onFocus: (Offset) -> Unit = { position ->
                viewModel.controller.focusAt(preview.meteringPointFactory, position.x, position.y)
            }
            val onFlipCamera by rememberUpdatedState {
                if (controls.isBound && !busy && !showFlipBlur) {
                    val captured = preview.bitmap?.let { raw ->
                        val targetW = (raw.width / 10).coerceAtLeast(16)
                        val targetH = (raw.height / 10).coerceAtLeast(16)
                        Bitmap.createScaledBitmap(raw, targetW, targetH, true).also { scaled ->
                            if (scaled !== raw) raw.recycle()
                        }.asImageBitmap()
                    }
                    flipSnapshot = captured
                    showFlipBlur = captured != null
                    flipExpectedBack = !controls.isBackCamera
                    flipIconTurns += 1
                    flipGeneration += 1
                    viewModel.controller.flipCamera(owner, preview)
                }
            }
            val zoomPresets = remember(controls.availableZoomPresets, controls.maxZoomRatio) {
                zoomPresetsFor(controls.availableZoomPresets, controls.maxZoomRatio)
            }
            val targetZoom = if (controls.isBound) controls.targetZoomRatio else controls.currentZoomRatio
            val frame = CameraFrame(
                grid = grid,
                clock = clock,
                recording = recording != null,
                progressState = progressState,
                rotationDegState = animatedRotationDegState,
            )
            val emptySpaceDoubleTap = Modifier.pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onFlipCamera() })
            }

            Column(
                Modifier.fillMaxSize().then(emptySpaceDoubleTap).padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                CameraHeader(onBack, onSettings, !busy, animatedRotationDegState, projectPill)

                BoxWithConstraints(
                    Modifier.weight(1f).fillMaxWidth().padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    // Keep PreviewView sized stably from stage bounds + capture ratio so TextureView doesn't reallocate every rotation frame.
                    val maxLandscapeW = computeRotatedFrameWidth(maxWidth.value, maxHeight.value, 90f, ViewfinderRatio).dp
                    val maxPortraitW = computeRotatedFrameWidth(maxWidth.value, maxHeight.value, 0f, ViewfinderRatio).dp
                    val maxPortraitH = maxPortraitW / ViewfinderRatio
                    val maxBboxW = maxOf(maxPortraitW, maxLandscapeW / ViewfinderRatio)
                    val maxBboxH = maxOf(maxPortraitH, maxLandscapeW)
                    val pvRatio = controls.captureAspectRatio.coerceAtLeast(1f)
                    val pvW = maxOf(maxBboxW, maxBboxH / pvRatio)
                    val pvH = pvW * pvRatio

                    RotatingCameraViewfinder(
                        preview = preview,
                        frame = frame,
                        stageWidth = maxWidth,
                        stageHeight = maxHeight,
                        previewWidth = pvW,
                        previewHeight = pvH,
                        flipSnapshot = flipSnapshot,
                        flipBlurAlphaState = flipBlurAlphaState,
                        onFocus = onFocus,
                        onDoubleTap = { onFlipCamera() },
                    )
                }

                Column(
                    Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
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
                            Text("Sem áudio · Ativar mic")
                        }
                    }

                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        IconButton(onClick = viewModel.controller::toggleFlash, enabled = controls.hasFlashUnit && !busy) {
                            Icon(
                                if (controls.flashEnabled) Icons.Filled.FlashOn else Icons.Filled.FlashOff,
                                if (controls.flashEnabled) "Desligar flash" else "Ligar flash",
                                modifier = Modifier.graphicsLayer { rotationZ = animatedRotationDegState.value },
                                tint = if (controls.flashEnabled) TimestampAmber else StudioMuted,
                            )
                        }
                        val zoomLabel = formatZoomLabel(targetZoom)
                        CyclePillButton(
                            text = zoomLabel,
                            contentDescription = "Zoom $zoomLabel, toque para alternar",
                            enabled = controls.isBound && !busy && zoomPresets.size > 1,
                            onClick = {
                                viewModel.controller.setZoomRatio(nextZoomPreset(zoomPresets, targetZoom))
                            },
                            modifier = Modifier.graphicsLayer { rotationZ = animatedRotationDegState.value },
                        )
                        IconButton(onClick = { onFlipCamera() }, enabled = controls.isBound && !busy && !showFlipBlur) {
                            Icon(
                                Icons.Filled.Cameraswitch,
                                "Alternar câmera",
                                modifier = Modifier.graphicsLayer { rotationZ = flipIconRotationState.value },
                            )
                        }
                        IconButton(onClick = { grid = !grid }) {
                            Icon(
                                if (grid) Icons.Filled.GridOn else Icons.Filled.GridOff,
                                if (grid) "Ocultar grade" else "Mostrar grade",
                                modifier = Modifier.graphicsLayer { rotationZ = animatedRotationDegState.value },
                                tint = if (grid) TimestampAmber else StudioMuted,
                            )
                        }
                    }

                    Text(
                        status ?: "Duração do clipe",
                        style = CameraDigits,
                        color = if (busy) TimestampAmber else StudioMuted,
                        textAlign = TextAlign.Center,
                    )

                    Box(
                        Modifier.sizeIn(minWidth = 60.dp, minHeight = 56.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CyclePillButton(
                            text = "${duration}s",
                            contentDescription = "Duração ${duration}s, toque para alternar",
                            enabled = !busy,
                            accent = true,
                            onClick = viewModel::cycleDuration,
                            modifier = Modifier.graphicsLayer { rotationZ = animatedRotationDegState.value },
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Box(
                            Modifier.size(72.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                Modifier.graphicsLayer { rotationZ = animatedRotationDegState.value },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                val (clipsInteraction, clipsPressScale) = rememberPressScaleState(enabled = !busy)
                                ClipThumbnail(
                                    latest?.thumbnailPath,
                                    Modifier.width(68.dp).aspectRatio(16f / 9f)
                                        .studioPressScale(clipsPressScale)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(
                                            interactionSource = clipsInteraction,
                                            indication = LocalIndication.current,
                                            enabled = !busy,
                                            role = Role.Button,
                                            onClick = onTimeline,
                                        )
                                        .semantics { contentDescription = "Abrir clipes recentes" },
                                )
                                Text("Clipes", style = MaterialTheme.typography.labelSmall, color = StudioMuted)
                            }
                        }

                        Shutter(
                            recording = recording != null,
                            normalizing = busy && recording == null,
                            progressState = progressState,
                            enabled = controls.isBound && (!busy || recording != null),
                            onClick = viewModel::captureClip,
                            diameter = 82.dp,
                        )

                        Box(
                            Modifier.size(72.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                Modifier.graphicsLayer { rotationZ = animatedRotationDegState.value },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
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
    rotationDegState: State<Float>,
    projectPill: @Composable (Modifier) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconButton(onClick = onBack, enabled = enabled) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                "Voltar para projetos",
                modifier = Modifier.graphicsLayer { rotationZ = rotationDegState.value },
            )
        }
        projectPill(Modifier.weight(1f))
        IconButton(onClick = onSettings, enabled = enabled) {
            Icon(
                Icons.Filled.Settings,
                "Configurações",
                modifier = Modifier.graphicsLayer { rotationZ = rotationDegState.value },
            )
        }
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
    val activeIndex = presets.indices.minByOrNull { abs(presets[it] - currentZoomRatio) } ?: 0
    return presets[(activeIndex + 1) % presets.size]
}

internal fun formatZoomLabel(ratio: Float): String {
    val rounded = round(ratio * 10f) / 10f
    return if (rounded % 1f == 0f) "${rounded.toInt()}x" else "${rounded}x"
}

internal fun computeRotatedFrameWidth(
    stageWidth: Float,
    stageHeight: Float,
    rotationDegrees: Float,
    aspectRatio: Float = ViewfinderRatio,
): Float {
    if (stageWidth <= 0f || stageHeight <= 0f) return 0f
    val rad = Math.toRadians(rotationDegrees.toDouble())
    val cosA = abs(cos(rad)).toFloat()
    val sinA = abs(sin(rad)).toFloat()
    val maxByWidth = stageWidth / (cosA + sinA / aspectRatio)
    val maxByHeight = stageHeight / (sinA + cosA / aspectRatio)
    return minOf(maxByWidth, maxByHeight).coerceAtLeast(0f)
}

private data class CameraFrame(
    val grid: Boolean,
    val clock: String,
    val recording: Boolean,
    val progressState: State<Float>,
    val rotationDegState: State<Float>,
)

@Composable
private fun RotatingCameraViewfinder(
    preview: PreviewView,
    frame: CameraFrame,
    stageWidth: Dp,
    stageHeight: Dp,
    previewWidth: Dp,
    previewHeight: Dp,
    flipSnapshot: ImageBitmap?,
    flipBlurAlphaState: State<Float>,
    onFocus: (Offset) -> Unit,
    onDoubleTap: () -> Unit,
) {
    var focus by remember { mutableStateOf<Offset?>(null) }
    val focusAt by rememberUpdatedState(onFocus)
    val flipAt by rememberUpdatedState(onDoubleTap)
    val density = LocalDensity.current
    val currentPvWPx by rememberUpdatedState(with(density) { previewWidth.toPx() })
    val currentPvHPx by rememberUpdatedState(with(density) { previewHeight.toPx() })

    LaunchedEffect(focus) {
        if (focus != null) {
            delay(850)
            focus = null
        }
    }

    Box(
        Modifier.fillMaxSize().clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            factory = { preview },
            modifier = Modifier.requiredSize(previewWidth, previewHeight),
        )
        if (flipSnapshot != null) {
            FlipBlurOverlay(
                snapshot = flipSnapshot,
                alphaState = flipBlurAlphaState,
                modifier = Modifier.requiredSize(previewWidth, previewHeight),
            )
        }
        Canvas(
            Modifier.fillMaxSize().pointerInput(stageWidth, stageHeight, density) {
                detectTapGestures(
                    onTap = { point ->
                        val rot = frame.rotationDegState.value
                        val dx = point.x - size.width / 2f
                        val dy = point.y - size.height / 2f
                        val rad = Math.toRadians(-rot.toDouble())
                        val localX = dx * cos(rad).toFloat() - dy * sin(rad).toFloat()
                        val localY = dx * sin(rad).toFloat() + dy * cos(rad).toFloat()
                        val fw = with(density) {
                            computeRotatedFrameWidth(stageWidth.value, stageHeight.value, rot, ViewfinderRatio).dp.toPx()
                        }
                        val fh = fw / ViewfinderRatio
                        if (abs(localX) <= fw / 2f && abs(localY) <= fh / 2f) {
                            val pvX = point.x - (size.width - currentPvWPx) / 2f
                            val pvY = point.y - (size.height - currentPvHPx) / 2f
                            focusAt(Offset(pvX, pvY))
                            focus = point
                        }
                    },
                    onDoubleTap = { flipAt() },
                )
            },
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val rot = frame.rotationDegState.value
            val fw = computeRotatedFrameWidth(stageWidth.value, stageHeight.value, rot, ViewfinderRatio).dp.toPx()
            val fh = fw / ViewfinderRatio
            val cornerPx = ViewfinderCornerRadius.toPx()
            val androidFramePath = AndroidPath().apply {
                addRoundRect(
                    AndroidRectF(cx - fw / 2f, cy - fh / 2f, cx + fw / 2f, cy + fh / 2f),
                    cornerPx,
                    cornerPx,
                    AndroidPath.Direction.CW,
                )
                if (rot != 0f) {
                    val matrix = AndroidMatrix().apply { postRotate(rot, cx, cy) }
                    transform(matrix)
                }
            }
            val framePath = androidFramePath.asComposePath()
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
            val maskPath = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(-4f, -4f, size.width + 4f, size.height + 4f))
                addPath(framePath)
            }
            drawPath(maskPath, StudioBlack)
            drawPath(framePath, StudioBorder, style = Stroke(1.dp.toPx()))
            if (frame.recording) {
                val stroke = 3.dp.toPx()
                drawPath(framePath, ShutterRed.copy(alpha = 0.35f), style = Stroke(stroke))
                val measure = PathMeasure().apply { setPath(framePath, true) }
                val segment = Path()
                measure.getSegment(0f, measure.length * frame.progressState.value, segment)
                drawPath(segment, ShutterRed, style = Stroke(stroke, cap = StrokeCap.Round))
            }
        }
        ViewfinderFrameOverlay(
            frame = frame,
            stageWidth = stageWidth,
            stageHeight = stageHeight,
        )
    }
}

@Composable
private fun ViewfinderFrameOverlay(
    frame: CameraFrame,
    stageWidth: Dp,
    stageHeight: Dp,
) {
    val rot = frame.rotationDegState.value
    val frameWidth = computeRotatedFrameWidth(stageWidth.value, stageHeight.value, rot, ViewfinderRatio).dp
    val frameHeight = frameWidth / ViewfinderRatio
    Box(
        Modifier
            .requiredSize(frameWidth, frameHeight)
            .graphicsLayer { rotationZ = rot }
            .clip(ViewfinderShape),
    ) {
        if (frame.grid) {
            Canvas(Modifier.fillMaxSize()) {
                for (line in 1..2) {
                    val x = size.width * line / 3
                    val y = size.height * line / 3
                    drawLine(Color.White.copy(alpha = 0.42f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.42f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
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
    }
}

@Composable
private fun FlipBlurOverlay(
    snapshot: ImageBitmap,
    alphaState: State<Float>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.graphicsLayer {
            val a = alphaState.value
            val scale = 1f + 0.05f * a
            alpha = a
            scaleX = scale
            scaleY = scale
        },
    ) {
        Image(
            bitmap = snapshot,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .blur(20.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded),
        )
        Box(Modifier.matchParentSize().background(StudioBlack.copy(alpha = 0.25f)))
    }
}

@Composable
private fun Shutter(
    recording: Boolean,
    normalizing: Boolean,
    progressState: State<Float>,
    enabled: Boolean,
    onClick: () -> Unit,
    diameter: Dp,
) {
    val label = if (recording) "Parar gravação" else "Gravar clipe"
    val (interactionSource, pressScale) = rememberPressScaleState(enabled = enabled)
    val innerSize by animateDpAsState(
        targetValue = if (recording) 28.dp else diameter * 0.75f,
        animationSpec = StudioMotion.spatialFast(),
        label = "Tamanho do obturador",
    )
    val innerCorner by animateDpAsState(
        targetValue = if (recording) 6.dp else diameter * 0.375f,
        animationSpec = StudioMotion.spatialFast(),
        label = "Arredondamento do obturador",
    )
    val innerColor by animateColorAsState(
        targetValue = ShutterRed.copy(alpha = if (enabled || recording) 1f else 0.45f),
        animationSpec = StudioMotion.effectsFast(),
        label = "Cor do obturador",
    )
    Box(
        Modifier.size(diameter)
            .studioPressScale(pressScale)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize().padding(3.dp)) {
            val stroke = 2.dp.toPx()
            drawCircle(StudioBorder, radius = size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
            if (recording) {
                drawArc(
                    ShutterRed, -90f, 360f * (1f - progressState.value), false,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        if (normalizing) {
            CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
        } else {
            Box(Modifier.size(innerSize).background(innerColor, RoundedCornerShape(innerCorner)))
        }
    }
}
