package online.hcraft.hvlog.ui.timeline

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.core.contract.TwentyFourHourRing
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.media.DeviceVideoCapabilities
import online.hcraft.hvlog.media.GalleryMediaStore
import online.hcraft.hvlog.media.readVideoMetadata
import online.hcraft.hvlog.media.withMetadataRetriever
import online.hcraft.hvlog.ui.common.hours24
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

enum class TimelineFilter(val label: String) {
    PROJECT("Projeto"),
    HOURS_24("24 horas"),
}

data class ImportedVideoDraft(
    val tempFile: File,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val recordedAtMs: Long,
)

data class TimelineState(
    val period: PeriodKind,
    val clips: List<ClipRecord> = emptyList(),
    val ring: TwentyFourHourRing? = null,
    val loading: Boolean = true,
    val message: String? = null,
    val deleting: Boolean = false,
    val savingToGallery: Boolean = false,
    val importing: Boolean = false,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null,
)

class TimelineViewModel(
    private val repository: VlogRepositoryApi,
    private val now: () -> ZonedDateTime = { ZonedDateTime.now() },
) : ViewModel() {
    val activeProject = repository.activeProjectFlow
    private val period = MutableStateFlow(defaultPeriod(activeProject.value))
    private val revision = MutableStateFlow(0)
    private val _state = MutableStateFlow(TimelineState(period.value))
    val state = _state.asStateFlow()
    private var activeDraft: ImportedVideoDraft? = null

    init {
        viewModelScope.launch {
            activeProject.distinctUntilChangedBy { it?.id }.collect { project ->
                if (project != null || period.value is PeriodKind.Project) select(defaultPeriod(project))
            }
        }
        viewModelScope.launch {
            combine(period, repository.clipsFlow, revision, activeProject) { selectedPeriod, _, _, _ -> selectedPeriod }
                .collectLatest { selectedPeriod ->
                    val clips = repository.listClips(selectedPeriod)
                    val ring = (selectedPeriod as? PeriodKind.Hours24)?.let {
                        repository.get24HourRing(it.anchorMs, it.utcOffsetSeconds).getOrNull()
                    }
                    if (period.value == selectedPeriod) {
                        _state.update {
                            it.copy(
                                period = selectedPeriod,
                                clips = clips.getOrDefault(emptyList())
                                    .sortedWith(compareBy(ClipRecord::recordedAtMs, ClipRecord::id)),
                                ring = ring,
                                loading = false,
                                message = if (clips.isFailure) "Não foi possível carregar os clipes." else it.message,
                            )
                        }
                    }
                }
        }
    }

    fun selectFilter(filter: TimelineFilter) {
        val current = now()
        select(
            when (filter) {
                TimelineFilter.PROJECT -> activeProject.value?.let { PeriodKind.Project(it.id, current.offset.totalSeconds) }
                    ?: return
                TimelineFilter.HOURS_24 -> hours24(current)
            },
        )
    }

    fun togglePeriod() {
        when (period.value) {
            is PeriodKind.Project -> selectFilter(TimelineFilter.HOURS_24)
            is PeriodKind.Hours24 -> if (activeProject.value != null) selectFilter(TimelineFilter.PROJECT)
            else -> selectFilter(if (activeProject.value != null) TimelineFilter.PROJECT else TimelineFilter.HOURS_24)
        }
    }

    private fun defaultPeriod(project: ProjectRecord?): PeriodKind {
        val current = now()
        return project?.let { PeriodKind.Project(it.id, current.offset.totalSeconds) } ?: hours24(current)
    }

    private fun select(selection: PeriodKind) {
        if (period.value == selection) return
        _state.update {
            it.copy(
                period = selection,
                clips = emptyList(),
                ring = null,
                loading = true,
                message = null,
            )
        }
        period.value = selection
    }

    fun clearStatus() {
        _state.update { it.copy(feedbackMessage = null, errorMessage = null) }
    }

    fun showError(message: String) {
        _state.update { it.copy(feedbackMessage = null, errorMessage = message) }
    }

    fun deleteClip(clipId: String) {
        if (_state.value.deleting) return
        _state.update { it.copy(deleting = true, message = null) }
        viewModelScope.launch {
            val result = repository.deleteClip(clipId)
            _state.update {
                it.copy(
                    deleting = false,
                    clips = if (result.isSuccess) it.clips.filterNot { clip -> clip.id == clipId } else it.clips,
                    message = if (result.isFailure) "Não foi possível excluir o clipe." else null,
                )
            }
            if (result.isSuccess) revision.update { it + 1 }
        }
    }

    fun saveClipToGallery(context: Context, clip: ClipRecord) {
        if (_state.value.savingToGallery) return
        val appContext = context.applicationContext
        _state.update { it.copy(savingToGallery = true, feedbackMessage = null, errorMessage = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val source = File(clip.filePath)
                    require(source.isFile) { "Arquivo do clipe não encontrado." }
                    GalleryMediaStore.publishVideo(appContext, source, "hvlog_${clip.id.take(8)}.mp4")
                }
            }
            _state.update {
                if (result.isSuccess) {
                    val published = result.getOrThrow()
                    val inGallery = published.uri != null || "/Movies/hvlog/" in published.path
                    it.copy(
                        savingToGallery = false,
                        feedbackMessage = if (inGallery) {
                            "Clipe salvo na Galeria (Movies/hvlog)"
                        } else {
                            "Clipe salvo nos arquivos do hvlog"
                        },
                    )
                } else {
                    it.copy(
                        savingToGallery = false,
                        errorMessage = result.exceptionOrNull()?.message ?: "Não foi possível salvar o clipe na Galeria.",
                    )
                }
            }
        }
    }

    suspend fun prepareImportedVideo(context: Context, uri: Uri): Result<ImportedVideoDraft> {
        val appContext = context.applicationContext
        val previousDraft = activeDraft
        activeDraft = null
        previousDraft?.let { discardImportedDraft(it) }
        return withContext(Dispatchers.IO) {
            val tempFile = File(appContext.cacheDir, "import_${UUID.randomUUID()}.mp4")
            try {
                val input = appContext.contentResolver.openInputStream(uri)
                    ?: error("Não foi possível abrir o vídeo selecionado.")
                input.use { src ->
                    tempFile.outputStream().use { dst -> src.copyTo(dst) }
                }
                val metadata = tempFile.readVideoMetadata()
                val rawDate = tempFile.withMetadataRetriever {
                    extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                }
                val recordedAtMs = parseMediaMetadataDateMs(rawDate) ?: System.currentTimeMillis()
                val draft = ImportedVideoDraft(
                    tempFile = tempFile,
                    durationMs = metadata.durationMs,
                    width = metadata.width,
                    height = metadata.height,
                    rotationDegrees = metadata.rotationDegrees,
                    recordedAtMs = recordedAtMs,
                )
                activeDraft = draft
                Result.success(draft)
            } catch (failure: Throwable) {
                tempFile.delete()
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                Result.failure(failure as? Exception ?: RuntimeException(failure))
            }
        }
    }

    fun discardImportedDraft(draft: ImportedVideoDraft) {
        if (activeDraft === draft) activeDraft = null
        viewModelScope.launch(NonCancellable + Dispatchers.IO) {
            draft.tempFile.delete()
        }
    }

    override fun onCleared() {
        activeDraft?.tempFile?.delete()
        activeDraft = null
        super.onCleared()
    }

    fun importTrimmedClip(
        context: Context,
        draft: ImportedVideoDraft,
        trimStartMs: Long,
        durationSec: Int,
        onDone: () -> Unit,
    ) {
        if (_state.value.importing) return
        val appContext = context.applicationContext
        _state.update { it.copy(importing = true, feedbackMessage = null, errorMessage = null) }
        viewModelScope.launch {
            val clampedStartMs = trimStartMs.coerceIn(0L, (draft.durationMs - 1L).coerceAtLeast(0L))
            val endMs = (clampedStartMs + durationSec * 1000L).coerceAtMost(draft.durationMs)
            val clipDurationMs = (endMs - clampedStartMs).coerceAtLeast(1L)
            val project = activeProject.value
            val result = repository.registerAndNormalizeClip(
                rawFile = draft.tempFile,
                recordedAtMs = draft.recordedAtMs,
                utcOffsetSeconds = now().offset.totalSeconds,
                durationMs = clipDurationMs,
                sourceWidth = draft.width,
                sourceHeight = draft.height,
                sourceRotationDeg = draft.rotationDegrees,
                targetResolution = repository.settingsFlow.value.resolution,
                projectTag = project?.name,
                projectId = project?.id,
                trimStartMs = clampedStartMs,
                trimEndMs = endMs,
            )
            if (activeDraft === draft) activeDraft = null
            if (result.isSuccess) {
                revision.update { it + 1 }
                _state.update { it.copy(importing = false, feedbackMessage = "Clipe importado na Galeria do projeto.") }
            } else {
                _state.update {
                    it.copy(
                        importing = false,
                        errorMessage = result.exceptionOrNull()?.message ?: "Não foi possível importar o vídeo.",
                    )
                }
            }
            onDone()
        }
    }
}

private val MediaMetadataDateFormat = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss", Locale.ROOT)

private fun parseMediaMetadataDateMs(raw: String?): Long? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    runCatching { return Instant.parse(value).toEpochMilli() }
    val normalized = value.substringBefore('.').removeSuffix("Z")
    return runCatching {
        LocalDateTime.parse(normalized, MediaMetadataDateFormat)
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli()
    }.getOrNull()
}
