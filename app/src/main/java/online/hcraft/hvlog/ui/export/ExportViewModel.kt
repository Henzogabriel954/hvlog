package online.hcraft.hvlog.ui.export

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import online.hcraft.hvlog.core.contract.CompileProgress
import online.hcraft.hvlog.core.contract.ExportRecord
import online.hcraft.hvlog.core.contract.MediaPipelineApi
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.RenderPlan
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.ui.common.exportRange
import online.hcraft.hvlog.ui.common.title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

class ExportViewModel(
    private val repository: VlogRepositoryApi,
    private val mediaPipeline: MediaPipelineApi,
) : ViewModel() {
    private val _progress = MutableStateFlow<CompileProgress?>(null)
    val progress = _progress.asStateFlow()
    private val _exports = MutableStateFlow<List<ExportRecord>>(emptyList())
    val exports = _exports.asStateFlow()
    private val _cancelling = MutableStateFlow(false)
    val cancelling = _cancelling.asStateFlow()
    private var compilation: Job? = null

    init {
        viewModelScope.launch {
            repository.exportsFlow.collect {
                repository.listExports().onSuccess { _exports.value = it }
            }
        }
    }

    fun start(
        plan: RenderPlan,
        period: PeriodKind,
        projectId: String? = (period as? PeriodKind.Project)?.projectId,
        projectName: String? = null,
    ) {
        if (compilation?.isActive == true || _cancelling.value || plan.segments.isEmpty()) return
        val project = projectId?.let { id ->
            repository.activeProjectFlow.value?.takeIf { it.id == id }
                ?: repository.projectsFlow.value.firstOrNull { it.id == id }
        }
        val name = projectName ?: project?.name
        val range = project?.let { it.startsAtMs..it.endsAtMs } ?: period.exportRange()
        _progress.value = CompileProgress.Preparing
        compilation = viewModelScope.launch {
            mediaPipeline.compileVlog(plan, name ?: period.title(), range.first, range.last, projectId, name)
                .catch { emit(CompileProgress.Failed("Não foi possível exportar o vídeo.")) }
                .collect {
                    _progress.value = it
                    if (it is CompileProgress.Completed) {
                        repository.listExports().onSuccess { exports -> _exports.value = exports }
                    }
                }
            if (_progress.value is CompileProgress.Preparing || _progress.value is CompileProgress.Running) {
                _progress.value = CompileProgress.Failed("A exportação foi interrompida.")
            }
        }
    }

    fun cancel() {
        val job = compilation ?: return
        if (_cancelling.value ||
            (_progress.value != CompileProgress.Preparing && _progress.value !is CompileProgress.Running)
        ) return

        _cancelling.value = true
        job.cancel()
        viewModelScope.launch {
            try {
                mediaPipeline.cancelCompilation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Cancelling the flow still stops the collector and releases the compilation job.
            } finally {
                job.join()
                _progress.value = null
                _cancelling.value = false
            }
        }
    }
}
