package online.hcraft.hvlog.ui.camera

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import online.hcraft.hvlog.core.contract.CameraControllerApi
import online.hcraft.hvlog.core.contract.CaptureState
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.ui.common.hours24
import java.time.ZonedDateTime
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal val ClipDurationOptions = (1..10).toList()

internal fun normalizeClipDuration(seconds: Int): Int {
    val clamped = seconds.coerceIn(ClipDurationOptions.first(), ClipDurationOptions.last())
    return ClipDurationOptions.minByOrNull { kotlin.math.abs(it - clamped) } ?: 3
}

internal fun nextClipDuration(current: Int): Int {
    val normalized = normalizeClipDuration(current)
    val index = ClipDurationOptions.indexOf(normalized)
    return ClipDurationOptions[(index + 1) % ClipDurationOptions.size]
}

class CameraViewModel(
    private val repository: VlogRepositoryApi,
    internal val controller: CameraControllerApi,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
) : ViewModel() {
    private val _duration = MutableStateFlow(normalizeClipDuration(repository.settingsFlow.value.defaultDurationSeconds))
    val duration = _duration.asStateFlow()
    private val _recentClips = MutableStateFlow<List<ClipRecord>>(emptyList())
    val recentClips = _recentClips.asStateFlow()
    private val _latestClip = MutableStateFlow<ClipRecord?>(null)
    val latestClip = _latestClip.asStateFlow()
    private val _saving = MutableStateFlow(false)
    val saving = _saving.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    val activeProject = repository.activeProjectFlow
    val capture = controller.captureState
    val controls = controller.controlsState

    private val durationChanges = Channel<Int>(Channel.CONFLATED)
    private val recentClipsRevision = MutableStateFlow(0)
    private var requestedDuration: Int? = null
    private var awaitingRecordingResult = false
    private var archiveChecked = false

    init {
        viewModelScope.launch {
            repository.settingsFlow.collect { settings ->
                if (requestedDuration == null) {
                    _duration.value = normalizeClipDuration(settings.defaultDurationSeconds)
                }
                controller.setTargetResolution(settings.resolution)
            }
        }
        viewModelScope.launch {
            durationChanges.receiveAsFlow().collect { seconds ->
                val settings = repository.settingsFlow.value.copy(defaultDurationSeconds = seconds)
                val result = repository.updateSettings(settings)
                if (requestedDuration == seconds) {
                    requestedDuration = null
                    _duration.value = normalizeClipDuration(
                        result.getOrDefault(repository.settingsFlow.value).defaultDurationSeconds,
                    )
                    if (result.isFailure) _message.value = "Não foi possível salvar a duração padrão."
                }
            }
        }
        viewModelScope.launch {
            combine(repository.clipsFlow, recentClipsRevision, activeProject) { _, _, project -> project }
                .collectLatest { project ->
                    val recentPeriod = hours24(now())
                    val period = project?.let { PeriodKind.Project(it.id, recentPeriod.utcOffsetSeconds) } ?: recentPeriod
                    val clips = repository.listClips(period).getOrNull() ?: return@collectLatest
                    _recentClips.value = clips
                    val latest = clips.maxByOrNull { it.recordedAtMs }
                    if (project != null || latest != null) {
                        _latestClip.value = latest
                        archiveChecked = false
                    } else if (!archiveChecked) {
                        val archive = PeriodKind.CustomRange(0, recentPeriod.anchorMs, recentPeriod.utcOffsetSeconds)
                        repository.listClips(archive).onSuccess {
                            _latestClip.value = it.maxByOrNull { clip -> clip.recordedAtMs }
                            archiveChecked = true
                        }
                    }
                }
        }
    }

    fun refreshRecentClips(refreshArchive: Boolean = false) {
        if (refreshArchive) archiveChecked = false
        recentClipsRevision.update { it + 1 }
    }

    fun selectDuration(seconds: Int) {
        if (seconds !in ClipDurationOptions || seconds == _duration.value) return
        requestedDuration = seconds
        _duration.value = seconds
        durationChanges.trySend(seconds)
    }

    fun cycleDuration() {
        selectDuration(nextClipDuration(_duration.value))
    }

    fun captureClip() {
        if (capture.value is CaptureState.Recording) {
            controller.stopRecordingEarly()
            return
        }
        if (!controls.value.isBound || awaitingRecordingResult || _saving.value ||
            capture.value == CaptureState.Normalizing
        ) return

        _message.value = null
        awaitingRecordingResult = true
        val resolution = repository.settingsFlow.value.resolution
        val project = activeProject.value
        controller.startTimedRecording(
            targetDurationSec = duration.value,
            onClipSaved = { raw ->
                viewModelScope.launch {
                    awaitingRecordingResult = false
                    _saving.value = true
                    try {
                        repository.registerAndNormalizeClip(
                            rawFile = raw.rawFile,
                            recordedAtMs = raw.recordedAtMs,
                            utcOffsetSeconds = raw.utcOffsetSeconds,
                            durationMs = raw.durationMs,
                            sourceWidth = raw.sourceWidth,
                            sourceHeight = raw.sourceHeight,
                            sourceRotationDeg = raw.sourceRotationDeg,
                            targetResolution = resolution,
                            projectTag = project?.name,
                            projectId = project?.id,
                        ).onFailure { _message.value = "Não foi possível salvar o clipe." }
                    } finally {
                        _saving.value = false
                    }
                }
            },
            onError = {
                viewModelScope.launch {
                    awaitingRecordingResult = false
                    _message.value = "Não foi possível gravar. Tente novamente."
                }
            },
        )
    }

    internal fun detachPreview() {
        controller.unbind()
        awaitingRecordingResult = false
    }
}
