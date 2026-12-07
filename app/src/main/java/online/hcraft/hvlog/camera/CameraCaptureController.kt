package online.hcraft.hvlog.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.DynamicRange
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.MeteringPointFactory
import androidx.camera.core.Preview
import androidx.camera.core.TorchState
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import online.hcraft.hvlog.core.contract.CameraControllerApi
import online.hcraft.hvlog.core.contract.CameraControlsState
import online.hcraft.hvlog.core.contract.CaptureState
import online.hcraft.hvlog.core.contract.RecordedClipRaw
import online.hcraft.hvlog.core.contract.ResolutionPreset
import online.hcraft.hvlog.media.DeviceVideoCapabilities
import online.hcraft.hvlog.media.readVideoMetadata
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.pow

class CameraCaptureController(context: Context) : CameraControllerApi {
    private val context = context.applicationContext
    private val displayManager = this.context.getSystemService(DisplayManager::class.java)
    private val mainExecutor = ContextCompat.getMainExecutor(this.context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val capture = MutableStateFlow<CaptureState>(CaptureState.Idle)
    private val controls = MutableStateFlow(CameraControlsState())

    override val captureState = capture.asStateFlow()
    override val controlsState = controls.asStateFlow()

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var preview: Preview? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var previewView: PreviewView? = null
    private var lifecycleOwner: LifecycleOwner? = null
    private var bindingGeneration = 0
    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var targetResolution = ResolutionPreset.FHD_1080P
    private var captureAspectRatio = 16f / 9f
    private var pendingRebind = false
    private var activeCapture: ActiveCapture? = null
    private var deviceRotation: Int? = null
    private var currentUiRotationDegrees: Int = 0
    private var zoomJob: Job? = null
    private var requestedTargetZoom: Float? = null
    private val zoomObserver = Observer<ZoomState> { updateControls() }
    private val torchObserver = Observer<Int> { updateControls() }
    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            if (orientationListener.canDetectOrientation()) orientationListener.enable()
        }

        override fun onStop(owner: LifecycleOwner) {
            orientationListener.disable()
            deviceRotation = null
            currentUiRotationDegrees = 0
            updateControls()
        }

        override fun onDestroy(owner: LifecycleOwner) {
            if (lifecycleOwner === owner) unbind()
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            val display = previewView?.display ?: return
            if (display.displayId != displayId) return
            val rotation = display.rotation
            preview?.targetRotation = rotation
            if (activeCapture == null) videoCapture?.targetRotation = deviceRotation ?: rotation
        }
    }

    // The recorder prefers physical orientation even when the display is locked.
    private val orientationListener = object : OrientationEventListener(this.context) {
        override fun onOrientationChanged(orientation: Int) {
            val updated = computeDeviceRotationWithHysteresis(orientation, deviceRotation)
            deviceRotation = updated
            if (activeCapture == null) {
                videoCapture?.targetRotation = updated ?: (previewView?.display?.rotation ?: Surface.ROTATION_0)
                val newUi = uiRotationDegreesFor(updated, currentUiRotationDegrees)
                if (newUi != currentUiRotationDegrees) {
                    currentUiRotationDegrees = newUi
                    updateControls()
                }
            }
        }
    }

    override fun bindPreview(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        scope.launch { bind(lifecycleOwner, previewView) }
    }

    override fun setTargetResolution(resolution: ResolutionPreset) {
        scope.launch {
            if (targetResolution == resolution) return@launch
            targetResolution = resolution
            val owner = lifecycleOwner
            val view = previewView
            if (owner != null && view != null) {
                if (activeCapture == null) {
                    pendingRebind = false
                    bind(owner, view)
                } else {
                    pendingRebind = true
                }
            }
        }
    }

    private fun bind(lifecycleOwner: LifecycleOwner, view: PreviewView) {
        cancelActiveCapture()
        releaseUseCases()
        val generation = ++bindingGeneration
        view.scaleType = PreviewView.ScaleType.FILL_CENTER
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (generation == bindingGeneration && lifecycleOwner.lifecycle.currentState != Lifecycle.State.DESTROYED) {
                try {
                    val cameraProvider = future.get()
                    val requested = CameraSelector.Builder().requireLensFacing(lensFacing).build()
                    val selector = if (cameraProvider.hasCamera(requested)) {
                        requested
                    } else {
                        lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                            CameraSelector.LENS_FACING_FRONT
                        } else {
                            CameraSelector.LENS_FACING_BACK
                        }
                        CameraSelector.Builder().requireLensFacing(lensFacing).build()
                    }
                    val rotation = view.display?.rotation ?: Surface.ROTATION_0
                    val config = selectCaptureConfig(cameraProvider, selector)
                    var boundAspect = config.aspectRatio
                    val (bound, newPreview, newVideo) = try {
                        bindUseCases(
                            cameraProvider = cameraProvider,
                            lifecycleOwner = lifecycleOwner,
                            selector = selector,
                            view = view,
                            rotation = rotation,
                            aspectRatio = config.aspectRatio,
                            qualitySelector = config.qualitySelector,
                            useCodecCapabilities = true,
                        ).also {
                            Log.i(
                                TAG,
                                "Bound camera lens=$lensFacing preset=$targetResolution quality=${config.quality} aspect=${aspectLabel(boundAspect)}",
                            )
                        }
                    } catch (failure: IllegalArgumentException) {
                        Log.w(
                            TAG,
                            "Primary bind failed for aspect=${aspectLabel(config.aspectRatio)}; falling back to 16:9 FHD",
                            failure,
                        )
                        cameraProvider.unbindAll()
                        boundAspect = AspectRatio.RATIO_16_9
                        bindUseCases(
                            cameraProvider = cameraProvider,
                            lifecycleOwner = lifecycleOwner,
                            selector = selector,
                            view = view,
                            rotation = rotation,
                            aspectRatio = AspectRatio.RATIO_16_9,
                            qualitySelector = QualitySelector.from(Quality.FHD, FallbackStrategy.higherQualityOrLowerThan(Quality.SD)),
                            useCodecCapabilities = false,
                        ).also {
                            Log.i(TAG, "Bound fallback camera lens=$lensFacing quality=FHD aspect=16:9")
                        }
                    }
                    val resolvedPreviewSize = newPreview.resolutionInfo?.resolution
                    captureAspectRatio = if (resolvedPreviewSize != null && minOf(resolvedPreviewSize.width, resolvedPreviewSize.height) > 0) {
                        maxOf(resolvedPreviewSize.width, resolvedPreviewSize.height).toFloat() /
                            minOf(resolvedPreviewSize.width, resolvedPreviewSize.height).toFloat()
                    } else if (boundAspect == AspectRatio.RATIO_4_3) {
                        4f / 3f
                    } else {
                        16f / 9f
                    }
                    Log.i(
                        TAG,
                        "Resolved preview=$resolvedPreviewSize boundAspect=${aspectLabel(boundAspect)} captureAspect=$captureAspectRatio",
                    )
                    provider = cameraProvider
                    preview = newPreview
                    videoCapture = newVideo
                    previewView = view
                    camera = bound
                    this.lifecycleOwner = lifecycleOwner
                    displayManager.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
                    lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
                    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                        orientationListener.canDetectOrientation()
                    ) {
                        orientationListener.enable()
                    }
                    bound.cameraInfo.zoomState.observe(lifecycleOwner, zoomObserver)
                    bound.cameraInfo.torchState.observe(lifecycleOwner, torchObserver)
                    zoomJob?.cancel()
                    zoomJob = null
                    requestedTargetZoom = null
                    currentUiRotationDegrees = uiRotationDegreesFor(deviceRotation, currentUiRotationDegrees)
                    updateControls()
                    capture.value = CaptureState.Idle
                } catch (failure: Exception) {
                    releaseUseCases(resetOrientation = true)
                    reportError(failure)
                }
            }
        }, mainExecutor)
    }

    private fun selectCaptureConfig(
        cameraProvider: ProcessCameraProvider,
        selector: CameraSelector,
    ): CaptureConfig {
        val effectivePreset = DeviceVideoCapabilities.clampPreset(context, targetResolution)
        val supportedQualities = runCatching {
            val info = cameraProvider.getCameraInfo(selector)
            Recorder.getVideoCapabilities(info, Recorder.VIDEO_CAPABILITIES_SOURCE_CODEC_CAPABILITIES)
                .getSupportedQualities(DynamicRange.SDR)
        }.getOrDefault(emptyList())

        val use4by3 = if (effectivePreset == ResolutionPreset.UHD_4K) {
            DeviceVideoCapabilities.has4by3CameraStream(context, lensFacing, minShortSide = 2160)
        } else {
            DeviceVideoCapabilities.has4by3CameraStream(context, lensFacing, minShortSide = minOf(effectivePreset.height, 1080))
        }
        val aspectRatio = if (use4by3) AspectRatio.RATIO_4_3 else AspectRatio.RATIO_16_9
        val preferredQuality = when (effectivePreset) {
            ResolutionPreset.HD_720P -> Quality.HD
            ResolutionPreset.FHD_1080P -> Quality.FHD
            ResolutionPreset.QHD_1440P -> if (Quality.UHD in supportedQualities && !use4by3) Quality.UHD else Quality.FHD
            ResolutionPreset.UHD_4K -> if (Quality.UHD in supportedQualities) Quality.UHD else Quality.HIGHEST
        }
        val qualitySelector = QualitySelector.from(
            preferredQuality,
            FallbackStrategy.lowerQualityOrHigherThan(preferredQuality),
        )
        return CaptureConfig(aspectRatio, preferredQuality, qualitySelector)
    }

    private fun bindUseCases(
        cameraProvider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        selector: CameraSelector,
        view: PreviewView,
        rotation: Int,
        aspectRatio: Int,
        qualitySelector: QualitySelector,
        useCodecCapabilities: Boolean,
    ): Triple<Camera, Preview, VideoCapture<Recorder>> {
        val aspectStrategy = if (aspectRatio == AspectRatio.RATIO_4_3) {
            AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY
        } else {
            AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY
        }
        val resolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(aspectStrategy)
            .build()
        val newPreview = Preview.Builder()
            .setResolutionSelector(resolutionSelector)
            .setTargetRotation(rotation)
            .build()
        newPreview.setSurfaceProvider(view.surfaceProvider)
        val recorderBuilder = Recorder.Builder()
            .setQualitySelector(qualitySelector)
            .setAspectRatio(aspectRatio)
        if (useCodecCapabilities) {
            recorderBuilder.setVideoCapabilitiesSource(Recorder.VIDEO_CAPABILITIES_SOURCE_CODEC_CAPABILITIES)
        }
        val newVideo = VideoCapture.withOutput(recorderBuilder.build()).apply {
            targetRotation = deviceRotation ?: rotation
        }
        val bound = cameraProvider.bindToLifecycle(lifecycleOwner, selector, newPreview, newVideo)
        return Triple(bound, newPreview, newVideo)
    }

    override fun unbind() {
        scope.launch {
            bindingGeneration++
            cancelActiveCapture()
            releaseUseCases(resetOrientation = true)
            capture.value = CaptureState.Idle
        }
    }

    override fun startTimedRecording(
        targetDurationSec: Int,
        onClipSaved: (RecordedClipRaw) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        scope.launch {
            if (activeCapture != null) return@launch
            val useCase = videoCapture
            if (useCase == null) {
                reportError(IllegalStateException("Camera is not ready"), onError)
                return@launch
            }

            val targetMs = recordingTargetMs(targetDurationSec)
            val file = File(context.cacheDir, "raw_${UUID.randomUUID()}.mp4")
            val session = ActiveCapture(file, targetMs)
            activeCapture = session
            capture.value = CaptureState.Recording(0, targetMs)
            try {
                val displayRotation = previewView?.display?.rotation ?: Surface.ROTATION_0
                preview?.targetRotation = displayRotation
                useCase.targetRotation = deviceRotation ?: displayRotation
                val options = FileOutputOptions.Builder(file).setDurationLimitMillis(targetMs).build()
                val pending = useCase.output.prepareRecording(context, options)
                val recording = if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    try {
                        pending.withAudioEnabled()
                    } catch (_: SecurityException) {
                        useCase.output.prepareRecording(context, options)
                    }
                } else {
                    pending
                }
                session.recording = try {
                    recording.start(mainExecutor) { event -> handleEvent(session, event, onClipSaved, onError) }
                } catch (_: SecurityException) {
                    useCase.output.prepareRecording(context, options).start(mainExecutor) { event ->
                        handleEvent(session, event, onClipSaved, onError)
                    }
                }
            } catch (failure: Exception) {
                activeCapture = null
                file.delete()
                reportError(failure, onError)
            }
        }
    }

    private fun handleEvent(
        session: ActiveCapture,
        event: VideoRecordEvent,
        onClipSaved: (RecordedClipRaw) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        when (event) {
            is VideoRecordEvent.Start -> {
                if (activeCapture !== session || session.stopping) return
                session.recordedAt = Instant.now()
                session.startedAt = SystemClock.elapsedRealtime()
                session.ticker = scope.launch {
                    while (isActive && !session.stopping) {
                        val elapsedMs = session.elapsedMs()
                        capture.value = CaptureState.Recording(elapsedMs.coerceAtMost(session.targetMs), session.targetMs)
                        if (elapsedMs >= session.targetMs) {
                            stop(session)
                            break
                        }
                        delay(30)
                    }
                }
            }
            is VideoRecordEvent.Finalize -> {
                session.ticker?.cancel()
                session.recording = null
                if (session.cancelled || activeCapture !== session) {
                    session.file.delete()
                    return
                }
                if (event.hasError() && event.error != VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED) {
                    activeCapture = null
                    syncUiRotationAfterCapture()
                    session.file.delete()
                    reportError(event.cause ?: IllegalStateException("Recording failed (${event.error})"), onError)
                    return
                }
                capture.value = CaptureState.Normalizing
                scope.launch {
                    val raw = try {
                        val metadata = withContext(Dispatchers.IO) { session.file.readVideoMetadata() }
                        Log.i(
                            TAG,
                            "Recorded raw video ${metadata.width}x${metadata.height} rot=${metadata.rotationDegrees} dur=${metadata.durationMs}ms",
                        )
                        RecordedClipRaw(
                            rawFile = session.file,
                            recordedAtMs = session.recordedAt.toEpochMilli(),
                            utcOffsetSeconds = session.utcOffsetSeconds,
                            durationMs = metadata.durationMs,
                            sourceWidth = metadata.width,
                            sourceHeight = metadata.height,
                            sourceRotationDeg = metadata.rotationDegrees,
                        )
                    } catch (failure: Exception) {
                        session.file.delete()
                        if (activeCapture === session) {
                            activeCapture = null
                            syncUiRotationAfterCapture()
                            reportError(failure, onError)
                        }
                        return@launch
                    }
                    if (activeCapture === session) {
                        activeCapture = null
                        capture.value = CaptureState.Idle
                        syncUiRotationAfterCapture()
                        onClipSaved(raw)
                    } else {
                        session.file.delete()
                    }
                }
            }
        }
    }

    override fun stopRecordingEarly() {
        scope.launch {
            val session = activeCapture ?: return@launch
            if (session.elapsedMs() >= 1000L) stop(session)
        }
    }

    override fun cancelRecording() {
        scope.launch {
            cancelActiveCapture()
            syncUiRotationAfterCapture()
            capture.value = CaptureState.Idle
        }
    }

    private fun cancelActiveCapture() {
        val session = activeCapture ?: return
        session.cancelled = true
        activeCapture = null
        stop(session)
        // Finalize owns the file until CameraX has closed it.
    }

    private fun stop(session: ActiveCapture) {
        if (session.stopping) return
        session.stopping = true
        session.ticker?.cancel()
        session.recording?.stop()
    }

    override fun setZoomRatio(ratio: Float) {
        scope.launch {
            val bound = camera ?: return@launch
            val zoom = bound.cameraInfo.zoomState.value ?: return@launch
            if (!ratio.isFinite()) return@launch
            val clampedTarget = ratio.coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio)
            zoomJob?.cancel()
            requestedTargetZoom = clampedTarget
            updateControls()
            val startRatio = (bound.cameraInfo.zoomState.value?.zoomRatio ?: controls.value.currentZoomRatio)
                .coerceIn(zoom.minZoomRatio, zoom.maxZoomRatio)
            if (abs(clampedTarget - startRatio) < 0.01f) {
                bound.cameraControl.setZoomRatio(clampedTarget)
                return@launch
            }
            zoomJob = scope.launch {
                val durationMs = 300L
                val startedAt = SystemClock.elapsedRealtime()
                while (isActive) {
                    val elapsed = SystemClock.elapsedRealtime() - startedAt
                    val fraction = (elapsed.toFloat() / durationMs).coerceIn(0f, 1f)
                    val activeCamera = camera ?: break
                    val activeZoom = activeCamera.cameraInfo.zoomState.value ?: zoom
                    val stepRatio = interpolateZoomRatio(startRatio, clampedTarget, fraction)
                        .coerceIn(activeZoom.minZoomRatio, activeZoom.maxZoomRatio)
                    activeCamera.cameraControl.setZoomRatio(stepRatio)
                    if (fraction >= 1f) break
                    delay(16L)
                }
            }
        }
    }

    override fun toggleFlash() {
        scope.launch {
            val bound = camera ?: return@launch
            if (bound.cameraInfo.hasFlashUnit()) {
                bound.cameraControl.enableTorch(bound.cameraInfo.torchState.value != TorchState.ON)
            }
        }
    }

    override fun flipCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        scope.launch {
            if (activeCapture != null) return@launch
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                CameraSelector.LENS_FACING_FRONT
            } else {
                CameraSelector.LENS_FACING_BACK
            }
            bind(lifecycleOwner, previewView)
        }
    }

    override fun focusAt(meteringPointFactory: MeteringPointFactory, x: Float, y: Float) {
        scope.launch {
            val bound = camera ?: return@launch
            val point = meteringPointFactory.createPoint(x, y)
            val action = FocusMeteringAction.Builder(point).build()
            if (bound.cameraInfo.isFocusMeteringSupported(action)) bound.cameraControl.startFocusAndMetering(action)
        }
    }

    private fun releaseUseCases(resetOrientation: Boolean = false) {
        zoomJob?.cancel()
        zoomJob = null
        requestedTargetZoom = null
        if (previewView != null) displayManager.unregisterDisplayListener(displayListener)
        orientationListener.disable()
        if (resetOrientation) {
            deviceRotation = null
            currentUiRotationDegrees = 0
        }
        lifecycleOwner?.lifecycle?.removeObserver(lifecycleObserver)
        lifecycleOwner = null
        camera?.cameraInfo?.zoomState?.removeObserver(zoomObserver)
        camera?.cameraInfo?.torchState?.removeObserver(torchObserver)
        val useCases = listOfNotNull(preview, videoCapture)
        if (useCases.isNotEmpty()) provider?.unbind(*useCases.toTypedArray())
        camera = null
        preview = null
        videoCapture = null
        previewView = null
        captureAspectRatio = 16f / 9f
        controls.value = CameraControlsState(
            isBackCamera = lensFacing == CameraSelector.LENS_FACING_BACK,
            uiRotationDegrees = currentUiRotationDegrees,
            captureAspectRatio = captureAspectRatio,
        )
    }

    private fun syncUiRotationAfterCapture() {
        val displayRotation = previewView?.display?.rotation ?: Surface.ROTATION_0
        videoCapture?.targetRotation = deviceRotation ?: displayRotation
        val updated = uiRotationDegreesFor(deviceRotation, currentUiRotationDegrees)
        if (updated != currentUiRotationDegrees) {
            currentUiRotationDegrees = updated
            updateControls()
        }
        if (pendingRebind && activeCapture == null) {
            pendingRebind = false
            val owner = lifecycleOwner
            val view = previewView
            if (owner != null && view != null) bind(owner, view)
        }
    }

    private fun updateControls() {
        val info = camera?.cameraInfo ?: return
        val zoom = info.zoomState.value
        val minimum = zoom?.minZoomRatio ?: 1f
        val maximum = zoom?.maxZoomRatio ?: 1f
        val liveZoom = zoom?.zoomRatio ?: 1f
        val targetZoom = (requestedTargetZoom ?: liveZoom).coerceIn(minimum, maximum)
        val presets = listOf(1f, 2f, 3f)
            .filter { it in minimum..maximum }
            .ifEmpty { listOf(1f.coerceIn(minimum, maximum)) }
        controls.value = CameraControlsState(
            isBound = true,
            isBackCamera = lensFacing == CameraSelector.LENS_FACING_BACK,
            flashEnabled = info.torchState.value == TorchState.ON,
            hasFlashUnit = info.hasFlashUnit(),
            currentZoomRatio = liveZoom,
            targetZoomRatio = targetZoom,
            minZoomRatio = minimum,
            maxZoomRatio = maximum,
            availableZoomPresets = presets,
            uiRotationDegrees = currentUiRotationDegrees,
            captureAspectRatio = captureAspectRatio,
        )
    }

    private fun reportError(failure: Throwable, onError: (Throwable) -> Unit = {}) {
        capture.value = CaptureState.Error(failure.message ?: "Camera error")
        onError(failure)
    }

    private class ActiveCapture(val file: File, val targetMs: Long) {
        var recording: Recording? = null
        var ticker: Job? = null
        var recordedAt: Instant = Instant.now()
            set(value) {
                field = value
                utcOffsetSeconds = ZoneId.systemDefault().rules.getOffset(value).totalSeconds
            }
        var utcOffsetSeconds: Int = ZoneId.systemDefault().rules.getOffset(recordedAt).totalSeconds
            private set
        var startedAt: Long? = null
        var stopping = false
        var cancelled = false

        fun elapsedMs(): Long = startedAt?.let { SystemClock.elapsedRealtime() - it } ?: 0L
    }

    private data class CaptureConfig(
        val aspectRatio: Int,
        val quality: Quality,
        val qualitySelector: QualitySelector,
    )

    private fun aspectLabel(aspectRatio: Int): String =
        if (aspectRatio == AspectRatio.RATIO_4_3) "4:3" else "16:9"

    private companion object {
        const val TAG = "CameraCaptureController"
    }
}

internal fun recordingTargetMs(targetDurationSec: Int): Long =
    targetDurationSec.coerceIn(1, 10) * 1000L

internal fun computeDeviceRotationWithHysteresis(
    orientationDegrees: Int,
    currentRotation: Int?,
    hysteresisDegrees: Int = 15,
): Int? {
    if (orientationDegrees == OrientationEventListener.ORIENTATION_UNKNOWN) return currentRotation
    val normalized = ((orientationDegrees % 360) + 360) % 360
    val currentCenter = when (currentRotation) {
        Surface.ROTATION_0 -> 0
        Surface.ROTATION_270 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_90 -> 270
        else -> null
    }
    if (currentCenter != null && angularDistance(normalized, currentCenter) <= 45 + hysteresisDegrees) {
        return currentRotation
    }
    return when (normalized) {
        in 45..134 -> Surface.ROTATION_270
        in 135..224 -> Surface.ROTATION_180
        in 225..314 -> Surface.ROTATION_90
        else -> Surface.ROTATION_0
    }
}

private fun angularDistance(a: Int, b: Int): Int {
    val diff = abs(a - b)
    return minOf(diff, 360 - diff)
}

internal fun uiRotationDegreesFor(deviceRotation: Int?, previousUiDegrees: Int = 0): Int = when (deviceRotation) {
    Surface.ROTATION_0 -> 0
    Surface.ROTATION_90 -> 90
    Surface.ROTATION_270 -> -90
    else -> previousUiDegrees
}

internal fun interpolateZoomRatio(start: Float, target: Float, fraction: Float): Float {
    val t = fraction.coerceIn(0f, 1f)
    if (t >= 1f || start <= 0f || target <= 0f || abs(target - start) < 0.001f) return target
    val eased = 1f - (1f - t) * (1f - t) * (1f - t)
    return (start.toDouble() * (target.toDouble() / start.toDouble()).pow(eased.toDouble())).toFloat()
}
