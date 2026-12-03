package com.teamvlog.app.ui.export

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.teamvlog.app.core.contract.CompileProgress
import com.teamvlog.app.core.contract.ExportRecord
import com.teamvlog.app.core.contract.MediaPipelineApi
import com.teamvlog.app.core.contract.PeriodKind
import com.teamvlog.app.core.contract.RenderPlan
import com.teamvlog.app.core.contract.VlogRepositoryApi
import com.teamvlog.app.ui.common.exportRange
import com.teamvlog.app.ui.common.title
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
    private var compilation: Job? = null

    init {
        viewModelScope.launch {
            repository.exportsFlow.collect {
                repository.listExports().onSuccess { _exports.value = it }
            }
        }
    }

    fun start(plan: RenderPlan, period: PeriodKind) {
        if (compilation?.isActive == true || plan.segments.isEmpty()) return
        _progress.value = CompileProgress.Preparing
        val range = period.exportRange()
        compilation = viewModelScope.launch {
            mediaPipeline.compileVlog(plan, period.title(), range.first, range.last)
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
}
