package online.hcraft.hvlog.ui.timeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.core.contract.TwentyFourHourRing
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.ui.common.hours24
import online.hcraft.hvlog.ui.common.period
import online.hcraft.hvlog.ui.common.yearMonth
import java.time.YearMonth
import java.time.ZonedDateTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TimelineFilter(val label: String) {
    PROJECT("Projeto"),
    HOURS_24("24 horas"),
    HOURS_48("48 horas"),
    MONTH("Mês"),
}

data class TimelineState(
    val period: PeriodKind,
    val clips: List<ClipRecord> = emptyList(),
    val ring: TwentyFourHourRing? = null,
    val loading: Boolean = true,
    val message: String? = null,
    val deleting: Boolean = false,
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
                TimelineFilter.HOURS_48 -> PeriodKind.Hours48(
                    current.toInstant().toEpochMilli(), current.offset.totalSeconds,
                )
                TimelineFilter.MONTH -> YearMonth.from(current).period(current.zone)
            },
        )
    }

    private fun defaultPeriod(project: ProjectRecord?): PeriodKind {
        val current = now()
        return project?.let { PeriodKind.Project(it.id, current.offset.totalSeconds) } ?: hours24(current)
    }

    fun moveMonth(months: Long) {
        val month = (period.value as? PeriodKind.CalendarMonth)?.yearMonth() ?: return
        select(month.plusMonths(months).period(now().zone))
    }

    private fun select(selection: PeriodKind) {
        if (period.value == selection) return
        _state.update { TimelineState(selection, deleting = it.deleting) }
        period.value = selection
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
}
