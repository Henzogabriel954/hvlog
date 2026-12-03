package com.teamvlog.app.ui

import androidx.camera.core.MeteringPointFactory
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.teamvlog.app.core.contract.AppSettings
import com.teamvlog.app.core.contract.CameraControllerApi
import com.teamvlog.app.core.contract.CameraControlsState
import com.teamvlog.app.core.contract.CaptureState
import com.teamvlog.app.core.contract.ClipRecord
import com.teamvlog.app.core.contract.CompileProgress
import com.teamvlog.app.core.contract.ExportRecord
import com.teamvlog.app.core.contract.HourBucket
import com.teamvlog.app.core.contract.MediaPipelineApi
import com.teamvlog.app.core.contract.NormalizedCropRect
import com.teamvlog.app.core.contract.PeriodKind
import com.teamvlog.app.core.contract.RecordExportRequest
import com.teamvlog.app.core.contract.RecordedClipRaw
import com.teamvlog.app.core.contract.RenderPlan
import com.teamvlog.app.core.contract.RenderPlanRequest
import com.teamvlog.app.core.contract.RenderSegment
import com.teamvlog.app.core.contract.ResolutionPreset
import com.teamvlog.app.core.contract.SyncStatus
import com.teamvlog.app.core.contract.SyncSummary
import com.teamvlog.app.core.contract.TeamVlogDependencies
import com.teamvlog.app.core.contract.TimestampFormat
import com.teamvlog.app.core.contract.TimestampStyle
import com.teamvlog.app.core.contract.TwentyFourHourRing
import com.teamvlog.app.core.contract.VlogRepositoryApi
import com.teamvlog.app.core.contract.WidgetSnapshot
import com.teamvlog.app.ui.camera.CameraViewModel
import com.teamvlog.app.ui.common.exportRange
import com.teamvlog.app.ui.editor.CompileEditorViewModel
import com.teamvlog.app.ui.export.ExportViewModel
import com.teamvlog.app.ui.timeline.TimelineFilter
import com.teamvlog.app.ui.timeline.TimelineViewModel
import java.io.File
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelsTest {
    private val dispatcher = StandardTestDispatcher()
    private val dependencies = FakeDependencies()
    private val repository = dependencies.repository
    private val models = mutableListOf<ViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
    }

    @Test
    fun durationChipsInitializePersistAndDriveTimedCapture() = runTest(dispatcher) {
        val model = track(CameraViewModel(repository, dependencies.cameraController) { Now })
        runCurrent()
        assertEquals(3, model.duration.value)

        for (seconds in 2..5) {
            model.selectDuration(seconds)
            runCurrent()
            assertEquals(seconds, model.duration.value)
            assertEquals(seconds, repository.settingsFlow.value.defaultDurationSeconds)
        }
        model.selectDuration(6)
        model.captureClip()
        runCurrent()
        assertEquals(5, dependencies.cameraController.lastTargetSeconds)
        assertEquals(1, repository.clipsFlow.value.size)
        assertEquals(1, model.recentClips.value.size)
        assertFalse(model.saving.value)
    }

    @Test
    fun cameraThumbnailIncludesLatestClipOutsideRecentWindow() = runTest(dispatcher) {
        val archived = clip("archived", Now.minusDays(4).toInstant().toEpochMilli())
        repository.clipsFlow.value = listOf(archived)
        val model = track(CameraViewModel(repository, dependencies.cameraController) { Now })
        runCurrent()
        assertTrue(model.recentClips.value.isEmpty())
        assertEquals(archived, model.latestClip.value)
    }

    @Test
    fun timelineChangesPeriodAndMonthAndOnlyRequestsRingFor24Hours() = runTest(dispatcher) {
        repository.clipsFlow.value = listOf(
            clip("recent", NowMs - 1000),
            clip("previous", NowMs - 2000),
            clip("november", Now.minusDays(10).toInstant().toEpochMilli()),
        )
        val model = track(TimelineViewModel(repository) { Now })
        runCurrent()
        assertEquals(PeriodKind.Hours24(NowMs, -10_800), model.state.value.period)
        assertEquals(listOf("previous", "recent"), model.state.value.clips.map { it.id })
        assertEquals(listOf(NowMs to -10_800), repository.ringRequests)

        model.selectFilter(TimelineFilter.HOURS_48)
        runCurrent()
        assertEquals(PeriodKind.Hours48(NowMs, -10_800), repository.periodRequests.last())
        assertNull(model.state.value.ring)

        model.selectFilter(TimelineFilter.MONTH)
        runCurrent()
        assertEquals(PeriodKind.CalendarMonth(2026, 12, -10_800), repository.periodRequests.last())
        model.moveMonth(1)
        runCurrent()
        assertEquals(PeriodKind.CalendarMonth(2027, 1, -10_800), model.state.value.period)
        model.moveMonth(-2)
        runCurrent()
        assertEquals(PeriodKind.CalendarMonth(2026, 11, -10_800), model.state.value.period)
        assertEquals(1, repository.ringRequests.size)

        assertEquals(listOf("november"), model.state.value.clips.map { it.id })
        model.deleteClip("november")
        runCurrent()
        assertTrue(model.state.value.clips.isEmpty())
        assertTrue(repository.clipsFlow.value.none { it.id == "november" })
    }

    @Test
    fun editorRequestsPlanForBatchTrimOrderInclusionAndStyle() = runTest(dispatcher) {
        repository.settingsFlow.value = AppSettings(
            timestampFormat = TimestampFormat.HM_DOT,
            resolution = ResolutionPreset.HD_720P,
        )
        repository.clipsFlow.value = listOf(clip("a", NowMs - 2000), clip("b", NowMs - 1000))
        val period = PeriodKind.Hours48(NowMs, -10_800)
        val model = track(CompileEditorViewModel(repository, period))
        runCurrent()
        assertEquals(period, repository.planRequests.last().period)
        assertEquals(TimestampFormat.HM_DOT, repository.planRequests.last().timestampFormat)
        assertEquals(ResolutionPreset.HD_720P, repository.planRequests.last().resolution)

        for (duration in listOf(2_000L, 1_500L, 1_000L, null)) {
            model.setBatchTrim(duration)
            runCurrent()
            assertEquals(duration, repository.planRequests.last().batchTrimMs)
        }
        model.setBatchTrim(1_500L)
        model.moveClip("b", -1)
        model.setIncluded("a", false)
        model.updateRequest {
            it.copy(timestampStyle = TimestampStyle.PILL_BADGE, showCollaboratorTag = true, muteOriginalAudio = true)
        }
        runCurrent()

        val request = repository.planRequests.last()
        assertEquals(listOf("a"), request.excludedClipIds)
        assertEquals(listOf("b", "a"), request.orderedClipIds)
        assertEquals(TimestampStyle.PILL_BADGE, request.timestampStyle)
        assertTrue(request.showCollaboratorTag)
        assertTrue(request.muteOriginalAudio)
        assertEquals(1_500L, model.state.value.plan?.totalDurationMs)

        model.setIncluded("b", false)
        runCurrent()
        assertNull(model.state.value.plan)
        assertFalse(model.state.value.loading)

        model.setIncluded("a", true)
        model.saveTrim(repository.clipsFlow.value.first(), 500L, 1_250L)
        runCurrent()
        val segment = model.state.value.plan?.segments?.single()
        assertEquals(500L, segment?.trimStartMs)
        assertEquals(1_250L, segment?.trimEndMs)
    }

    @Test
    fun exportPassesSelectedPeriodRangeAndCollectsPipelineProgress() = runTest(dispatcher) {
        val period = PeriodKind.Hours48(NowMs, -10_800)
        repository.clipsFlow.value = listOf(clip("a", NowMs - 1000))
        val plan = repository.buildRenderPlan(RenderPlanRequest(period)).getOrThrow()
        val model = track(ExportViewModel(repository, dependencies.mediaPipeline))
        model.start(plan, period)
        assertEquals(CompileProgress.Preparing, model.progress.value)
        runCurrent()
        assertEquals("Últimas 48h", dependencies.mediaPipeline.lastPeriod)
        assertEquals((NowMs - 172_800_000L)..NowMs, dependencies.mediaPipeline.lastRange)
        assertEquals(CompileProgress.Running(75), model.progress.value)
        // A second start while a compile is running leaves the original request in place.
        model.start(plan, PeriodKind.Hours24(NowMs, -10_800))
        runCurrent()
        assertEquals(1, dependencies.mediaPipeline.requests)
    }

    private fun <T : ViewModel> track(model: T): T = model.also(models::add)
}

private val Now = ZonedDateTime.parse("2026-12-02T14:26:00-03:00")
private val NowMs = Now.toInstant().toEpochMilli()

private fun clip(id: String, recordedAtMs: Long, durationMs: Long = 3_000L) = ClipRecord(
    id = id,
    collaboratorId = "tester",
    collaboratorName = "Equipe",
    filePath = "/clips/$id.mp4",
    recordedAtMs = recordedAtMs,
    utcOffsetSeconds = -10_800,
    durationMs = durationMs,
    trimStartMs = 0,
    trimEndMs = durationMs,
    width = 1920,
    height = 1080,
    isLandscapeNormalized = true,
    syncStatus = SyncStatus.LOCAL_ONLY,
    createdAtMs = recordedAtMs,
    updatedAtMs = recordedAtMs,
)

private class FakeDependencies : TeamVlogDependencies {
    override val repository = FakeRepository()
    override val cameraController = FakeCameraController()
    override val mediaPipeline = FakeMediaPipeline()
}

private class FakeRepository : VlogRepositoryApi {
    override val clipsFlow = MutableStateFlow<List<ClipRecord>>(emptyList())
    override val settingsFlow = MutableStateFlow(AppSettings())
    override val exportsFlow = MutableStateFlow<List<ExportRecord>>(emptyList())
    override val widgetSnapshotFlow = MutableStateFlow<WidgetSnapshot?>(null)
    val periodRequests = mutableListOf<PeriodKind>()
    val ringRequests = mutableListOf<Pair<Long, Int>>()
    val planRequests = mutableListOf<RenderPlanRequest>()

    override suspend fun initialize() = Unit

    override suspend fun registerAndNormalizeClip(
        rawFile: File,
        recordedAtMs: Long,
        utcOffsetSeconds: Int,
        durationMs: Long,
        sourceWidth: Int,
        sourceHeight: Int,
        sourceRotationDeg: Int,
        targetResolution: ResolutionPreset,
        projectTag: String?,
    ): Result<ClipRecord> {
        val record = clip("captured", recordedAtMs, durationMs)
        clipsFlow.value += record
        return Result.success(record)
    }

    override suspend fun listClips(period: PeriodKind, includeDeleted: Boolean): Result<List<ClipRecord>> {
        periodRequests += period
        val range = period.exportRange()
        return Result.success(clipsFlow.value.filter { it.recordedAtMs in range })
    }

    override suspend fun updateClipTrim(clipId: String, trimStartMs: Long, trimEndMs: Long): Result<ClipRecord> {
        val record = clipsFlow.value.first { it.id == clipId }.copy(trimStartMs = trimStartMs, trimEndMs = trimEndMs)
        clipsFlow.value = clipsFlow.value.map { if (it.id == clipId) record else it }
        return Result.success(record)
    }

    override suspend fun deleteClip(clipId: String): Result<Unit> {
        clipsFlow.value = clipsFlow.value.filterNot { it.id == clipId }
        return Result.success(Unit)
    }

    override suspend fun get24HourRing(anchorMs: Long, utcOffsetSec: Int): Result<TwentyFourHourRing> {
        ringRequests += anchorMs to utcOffsetSec
        return Result.success(TwentyFourHourRing("02/12", 0, 0, (0..23).map { HourBucket(it, 0, 0) }))
    }

    override suspend fun getWidgetSnapshot(nowMs: Long, utcOffsetSec: Int): Result<WidgetSnapshot> =
        Result.success(WidgetSnapshot(settingsFlow.value.widgetPeriod, "Últimas 48h", 0, 0))

    override suspend fun buildRenderPlan(request: RenderPlanRequest): Result<RenderPlan> {
        planRequests += request
        val clipsById = clipsFlow.value.associateBy { it.id }
        val order = request.orderedClipIds ?: clipsFlow.value.sortedBy { it.recordedAtMs }.map { it.id }
        val segments = order.filterNot { it in request.excludedClipIds }.map { id ->
            val record = clipsById.getValue(id)
            val trimLimit = request.batchTrimMs ?: record.effectiveDurationMs
            RenderSegment(
                id,
                record.filePath,
                record.trimStartMs,
                minOf(record.trimStartMs + trimLimit, record.trimEndMs),
                "14:26",
                cropRect = NormalizedCropRect(0.0, 0.0, 1.0, 1.0, 1920, 1080),
            )
        }
        return Result.success(
            RenderPlan(
                request.resolution.width,
                request.resolution.height,
                segments.sumOf { it.durationMs },
                request.muteOriginalAudio,
                request.timestampStyle,
                segments,
            ),
        )
    }

    override suspend fun recordExport(request: RecordExportRequest): Result<ExportRecord> =
        error("Unexpected recordExport call")

    override suspend fun listExports(limit: Int) = Result.success(exportsFlow.value.take(limit))

    override suspend fun getSettings() = Result.success(settingsFlow.value)

    override suspend fun updateSettings(settings: AppSettings): Result<AppSettings> {
        settingsFlow.value = settings
        return Result.success(settings)
    }

    override suspend fun getSyncSummary() = Result.success(SyncSummary())
    override suspend fun refreshPeriod(period: PeriodKind) = Unit
}

private class FakeCameraController : CameraControllerApi {
    override val captureState = MutableStateFlow<CaptureState>(CaptureState.Idle)
    override val controlsState = MutableStateFlow(CameraControlsState(isBound = true))
    var lastTargetSeconds: Int? = null

    override fun startTimedRecording(
        targetDurationSec: Int,
        onClipSaved: (RecordedClipRaw) -> Unit,
        onError: (Throwable) -> Unit,
    ) {
        lastTargetSeconds = targetDurationSec
        onClipSaved(RecordedClipRaw(File("/captured.mp4"), NowMs, -10_800, targetDurationSec * 1_000L, 1920, 1080, 0))
    }

    override fun stopRecordingEarly() = Unit
    override fun cancelRecording() = Unit
    override fun setZoomRatio(ratio: Float) = Unit
    override fun toggleFlash() = Unit
    override fun bindPreview(lifecycleOwner: LifecycleOwner, previewView: PreviewView) = Unit
    override fun flipCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) = Unit
    override fun focusAt(meteringPointFactory: MeteringPointFactory, x: Float, y: Float) = Unit
    override fun unbind() = Unit
}

private class FakeMediaPipeline : MediaPipelineApi {
    var lastPeriod: String? = null
    var lastRange: LongRange? = null
    var requests = 0
    private val events = MutableStateFlow<CompileProgress>(CompileProgress.Running(75))

    override fun compileVlog(
        plan: RenderPlan,
        periodLabel: String,
        rangeStartMs: Long,
        rangeEndMs: Long,
    ): Flow<CompileProgress> {
        requests++
        lastPeriod = periodLabel
        lastRange = rangeStartMs..rangeEndMs
        return events
    }

    override suspend fun cancelCompilation() = Unit
}
