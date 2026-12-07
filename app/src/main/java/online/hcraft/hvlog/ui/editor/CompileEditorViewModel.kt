package online.hcraft.hvlog.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import online.hcraft.hvlog.core.contract.AppSettings
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.RenderPlan
import online.hcraft.hvlog.core.contract.RenderPlanRequest
import online.hcraft.hvlog.core.contract.TimestampStyle
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CompileEditorState(
    val request: RenderPlanRequest,
    val clips: List<ClipRecord> = emptyList(),
    val plan: RenderPlan? = null,
    val loading: Boolean = true,
    val savingTrim: Boolean = false,
    val message: String? = null,
)

class CompileEditorViewModel(
    private val repository: VlogRepositoryApi,
    period: PeriodKind,
) : ViewModel() {
    val projects = repository.projectsFlow
    val activeProject = repository.activeProjectFlow
    private val request = MutableStateFlow(repository.settingsFlow.value.toRequest(period))
    private val _state = MutableStateFlow(CompileEditorState(request.value))
    val state = _state.asStateFlow()
    private val revision = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            combine(request, repository.clipsFlow, revision) { currentRequest, _, _ -> currentRequest }
                .collectLatest { currentRequest ->
                    _state.update { it.copy(loading = true) }
                    val clipsResult = repository.listClips(period)
                    val clips = clipsResult.getOrDefault(emptyList())
                    val explicitOrder = currentRequest.orderedClipIds.orEmpty()
                        .withIndex().associate { (index, id) -> id to index }
                    val orderedClips = clips.sortedWith(
                        compareBy<ClipRecord> { clip ->
                            explicitOrder[clip.id] ?: Int.MAX_VALUE
                        }.thenBy { it.recordedAtMs }.thenBy { it.id },
                    )
                    val hasIncludedClips = orderedClips.any { it.id !in currentRequest.excludedClipIds }
                    val result = if (hasIncludedClips) repository.buildRenderPlan(currentRequest) else null
                    if (request.value == currentRequest) {
                        val message = when {
                            clipsResult.isFailure -> "Não foi possível carregar os clipes."
                            result?.isFailure == true -> "Não foi possível preparar a prévia."
                            else -> null
                        }
                        _state.update {
                            it.copy(
                                clips = orderedClips,
                                plan = result?.getOrNull(),
                                request = currentRequest,
                                loading = false,
                                message = message ?: it.message,
                            )
                        }
                    }
                }
        }
    }

    fun setBatchTrim(durationMs: Long?) {
        updateRequest { it.copy(batchTrimMs = durationMs) }
    }

    fun setIncluded(clipId: String, included: Boolean) {
        updateRequest {
            val excluded = if (included) it.excludedClipIds - clipId
            else (it.excludedClipIds + clipId).distinct()
            it.copy(excludedClipIds = excluded)
        }
    }

    fun moveClip(clipId: String, direction: Int) {
        val clipIds = _state.value.clips.map { it.id }.toSet()
        val ids = request.value.orderedClipIds.orEmpty().filter { it in clipIds }
            .plus(clipIds).distinct().toMutableList()
        val from = ids.indexOf(clipId)
        val to = from + direction
        if (from < 0 || to !in ids.indices) return
        ids.add(to, ids.removeAt(from))
        updateRequest { it.copy(orderedClipIds = ids) }
    }

    fun updateRequest(transform: (RenderPlanRequest) -> RenderPlanRequest) {
        val updated = transform(request.value)
        if (updated == request.value) return
        _state.update { it.copy(request = updated, loading = true, message = null) }
        request.value = updated
    }

    fun saveTrim(clip: ClipRecord, startMs: Long, endMs: Long) {
        if (_state.value.savingTrim || startMs < 0 || endMs <= startMs || endMs > clip.durationMs) return
        _state.update { it.copy(savingTrim = true, message = null) }
        viewModelScope.launch {
            val result = repository.updateClipTrim(clip.id, startMs, endMs)
            _state.update {
                it.copy(
                    savingTrim = false,
                    loading = result.isSuccess || it.loading,
                    message = if (result.isFailure) "Não foi possível salvar o corte." else it.message,
                )
            }
            if (result.isSuccess) revision.update { it + 1 }
        }
    }

    private fun AppSettings.toRequest(period: PeriodKind) = RenderPlanRequest(
        period = period,
        projectId = (period as? PeriodKind.Project)?.projectId,
        showTimestamp = showTimestampByDefault && timestampStyle != TimestampStyle.HIDDEN,
        timestampStyle = if (showTimestampByDefault) timestampStyle else TimestampStyle.HIDDEN,
        timestampFormat = timestampFormat,
        showCollaboratorTag = showCollaboratorTagByDefault,
        muteOriginalAudio = muteAudioByDefault,
        resolution = resolution,
    )
}
