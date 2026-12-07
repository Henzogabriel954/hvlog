package online.hcraft.hvlog.ui

import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.MeteringPointFactory
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import online.hcraft.hvlog.camera.computeDeviceRotationWithHysteresis
import online.hcraft.hvlog.camera.interpolateZoomRatio
import online.hcraft.hvlog.camera.uiRotationDegreesFor
import online.hcraft.hvlog.core.contract.AppSettings
import online.hcraft.hvlog.core.contract.CameraControllerApi
import online.hcraft.hvlog.core.contract.CameraControlsState
import online.hcraft.hvlog.core.contract.CaptureState
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.CompileProgress
import online.hcraft.hvlog.core.contract.ExportRecord
import online.hcraft.hvlog.core.contract.HourBucket
import online.hcraft.hvlog.core.contract.MediaPipelineApi
import online.hcraft.hvlog.core.contract.NormalizedCropRect
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.core.contract.RecordExportRequest
import online.hcraft.hvlog.core.contract.RecordedClipRaw
import online.hcraft.hvlog.core.contract.RenderPlan
import online.hcraft.hvlog.core.contract.RenderPlanRequest
import online.hcraft.hvlog.core.contract.RenderSegment
import online.hcraft.hvlog.core.contract.ResolutionPreset
import online.hcraft.hvlog.core.contract.SyncStatus
import online.hcraft.hvlog.core.contract.SyncSummary
import online.hcraft.hvlog.core.contract.TeamVlogDependencies
import online.hcraft.hvlog.core.contract.TimestampFormat
import online.hcraft.hvlog.core.contract.TimestampStyle
import online.hcraft.hvlog.core.contract.TwentyFourHourRing
import online.hcraft.hvlog.core.contract.UpdateProjectRequest
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.core.contract.WidgetSnapshot
import online.hcraft.hvlog.ui.camera.CameraViewModel
import online.hcraft.hvlog.ui.camera.ClipDurationOptions
import online.hcraft.hvlog.ui.camera.computeRotatedFrameWidth
import online.hcraft.hvlog.ui.camera.formatZoomLabel
import online.hcraft.hvlog.ui.camera.nextClipDuration
import online.hcraft.hvlog.ui.camera.nextZoomPreset
import online.hcraft.hvlog.ui.camera.normalizeClipDuration
import online.hcraft.hvlog.ui.camera.zoomPresetsFor
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import online.hcraft.hvlog.ui.common.exportRange
import online.hcraft.hvlog.ui.editor.CompileEditorViewModel
import online.hcraft.hvlog.ui.export.ExportViewModel
import online.hcraft.hvlog.ui.onboarding.withProfile
import online.hcraft.hvlog.ui.projects.ProjectDuration
import online.hcraft.hvlog.ui.projects.ProjectDurationUnit
import online.hcraft.hvlog.ui.projects.durationHours
import online.hcraft.hvlog.ui.timeline.TimelineFilter
import online.hcraft.hvlog.ui.timeline.TimelineViewModel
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
    fun durationChipsInitializePersistCycleAndDriveTimedCapture() = runTest(dispatcher) {
        assertEquals((1..10).toList(), ClipDurationOptions)
        val model = track(CameraViewModel(repository, dependencies.cameraController) { Now })
        runCurrent()
        assertEquals(3, model.duration.value)

        for (seconds in ClipDurationOptions) {
            model.selectDuration(seconds)
            runCurrent()
            assertEquals(seconds, model.duration.value)
            assertEquals(seconds, repository.settingsFlow.value.defaultDurationSeconds)
        }
        model.selectDuration(0)
        model.selectDuration(11)
        assertEquals(10, model.duration.value)

        // Verify cyclic progression: 10 -> 1 -> 2 -> ... -> 10
        for (expected in ClipDurationOptions) {
            model.cycleDuration()
            runCurrent()
            assertEquals(expected, model.duration.value)
        }

        model.captureClip()
        runCurrent()
        assertEquals(10, dependencies.cameraController.lastTargetSeconds)
        assertEquals(1, repository.clipsFlow.value.size)
        assertEquals(1, model.recentClips.value.size)
        assertFalse(model.saving.value)
    }

    @Test
    fun clipDurationHelpersNormalizeAndCycleOneThroughTenSeconds() = runTest(dispatcher) {
        assertEquals((1..10).toList(), ClipDurationOptions)
        assertEquals(1, normalizeClipDuration(Int.MIN_VALUE))
        assertEquals(1, normalizeClipDuration(0))
        assertEquals(1, normalizeClipDuration(1))
        assertEquals(6, normalizeClipDuration(6))
        assertEquals(10, normalizeClipDuration(10))
        assertEquals(10, normalizeClipDuration(11))
        assertEquals(10, normalizeClipDuration(Int.MAX_VALUE))

        assertEquals(2, nextClipDuration(1))
        assertEquals(1, nextClipDuration(10))
        assertEquals(2, nextClipDuration(0))
        assertEquals(1, nextClipDuration(99))
        for (seconds in 1..9) {
            assertEquals(seconds + 1, nextClipDuration(seconds))
        }

        repository.settingsFlow.value = AppSettings(defaultDurationSeconds = 0)
        val lowClamped = track(CameraViewModel(repository, dependencies.cameraController) { Now })
        runCurrent()
        assertEquals(1, lowClamped.duration.value)

        repository.settingsFlow.value = AppSettings(defaultDurationSeconds = 99)
        val highClamped = track(CameraViewModel(repository, dependencies.cameraController) { Now })
        runCurrent()
        assertEquals(10, highClamped.duration.value)
    }

    @Test
    fun zoomCycleProgressesThroughSupportedIntegerPresets() {
        val presets = zoomPresetsFor(listOf(0.5f, 1f, 2f, 3f), maxZoomRatio = 4f)
        assertEquals(listOf(1f, 2f, 3f), presets)
        assertEquals(2f, nextZoomPreset(presets, 1f))
        assertEquals(3f, nextZoomPreset(presets, 2f))
        assertEquals(1f, nextZoomPreset(presets, 3f))
        assertEquals("1x", formatZoomLabel(1f))
        assertEquals("2x", formatZoomLabel(2f))
        assertEquals("3x", formatZoomLabel(3f))

        val single = zoomPresetsFor(listOf(1f), maxZoomRatio = 1f)
        assertEquals(listOf(1f), single)
        assertEquals(1f, nextZoomPreset(single, 1f))
    }

    @Test
    fun orientationHysteresisKeepsAngleNearBoundariesAndMapsUiRotation() {
        assertNull(computeDeviceRotationWithHysteresis(OrientationEventListener.ORIENTATION_UNKNOWN, null))
        assertEquals(Surface.ROTATION_0, computeDeviceRotationWithHysteresis(0, null))
        assertEquals(Surface.ROTATION_270, computeDeviceRotationWithHysteresis(90, null))
        assertEquals(Surface.ROTATION_90, computeDeviceRotationWithHysteresis(270, null))

        // Inside +-60deg deadband from ROTATION_0 (including near 45deg/315deg) stays locked at ROTATION_0.
        assertEquals(Surface.ROTATION_0, computeDeviceRotationWithHysteresis(50, Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_0, computeDeviceRotationWithHysteresis(310, Surface.ROTATION_0))
        // Crossing outside the hysteresis band switches cleanly.
        assertEquals(Surface.ROTATION_270, computeDeviceRotationWithHysteresis(65, Surface.ROTATION_0))
        assertEquals(Surface.ROTATION_90, computeDeviceRotationWithHysteresis(295, Surface.ROTATION_0))
        // While already rotated to ROTATION_90 (center 270deg), 220deg stays locked until <210deg.
        assertEquals(Surface.ROTATION_90, computeDeviceRotationWithHysteresis(220, Surface.ROTATION_90))
        assertEquals(Surface.ROTATION_180, computeDeviceRotationWithHysteresis(200, Surface.ROTATION_90))

        assertEquals(0, uiRotationDegreesFor(Surface.ROTATION_0))
        assertEquals(90, uiRotationDegreesFor(Surface.ROTATION_90))
        assertEquals(-90, uiRotationDegreesFor(Surface.ROTATION_270))
        assertEquals(90, uiRotationDegreesFor(Surface.ROTATION_180, previousUiDegrees = 90))
        assertEquals(-90, uiRotationDegreesFor(null, previousUiDegrees = -90))
    }

    @Test
    fun zoomInterpolationRampsMonotonicallyWithCubicEaseOut() {
        assertEquals(1f, interpolateZoomRatio(1f, 2f, 0f), 0.0001f)
        assertEquals(2f, interpolateZoomRatio(1f, 2f, 1f), 0.0001f)
        val upSamples = listOf(0f, 0.2f, 0.5f, 0.8f, 1f).map { interpolateZoomRatio(1f, 2f, it) }
        assertTrue(upSamples.zipWithNext().all { (a, b) -> b > a })
        // Cubic ease-out at t=0.5f is 0.875 of the geometric range (> linear geometric midpoint sqrt(2)).
        assertTrue(upSamples[2] > 1.414f)

        val twoToThree = listOf(0f, 0.3f, 0.7f, 1f).map { interpolateZoomRatio(2f, 3f, it) }
        assertTrue(twoToThree.zipWithNext().all { (a, b) -> b > a })
        assertEquals(3f, twoToThree.last(), 0.0001f)

        val downSamples = listOf(0f, 0.25f, 0.5f, 0.75f, 1f).map { interpolateZoomRatio(3f, 1f, it) }
        assertTrue(downSamples.zipWithNext().all { (a, b) -> b < a })
        assertEquals(3f, downSamples.first(), 0.0001f)
        assertEquals(1f, downSamples.last(), 0.0001f)
    }

    @Test
    fun rotatedViewfinderWidthExpandsInLandscapeAndFitsDiagonalBounds() {
        val stageW = 360f
        val stageH = 540f
        val ratio = 16f / 9f
        val portraitW = computeRotatedFrameWidth(stageW, stageH, 0f, ratio)
        val landscapePosW = computeRotatedFrameWidth(stageW, stageH, 90f, ratio)
        val landscapeNegW = computeRotatedFrameWidth(stageW, stageH, -90f, ratio)

        assertEquals(360f, portraitW, 0.01f)
        assertEquals(540f, landscapePosW, 0.01f)
        assertEquals(540f, landscapeNegW, 0.01f)
        assertTrue(landscapePosW > portraitW)

        for (deg in listOf(-90f, -45f, 0f, 15f, 30f, 45f, 60f, 75f, 90f)) {
            val fw = computeRotatedFrameWidth(stageW, stageH, deg, ratio)
            val fh = fw / ratio
            val rad = Math.toRadians(deg.toDouble())
            val cosA = abs(cos(rad)).toFloat()
            val sinA = abs(sin(rad)).toFloat()
            val bboxW = fw * cosA + fh * sinA
            val bboxH = fw * sinA + fh * cosA
            assertTrue("bboxW=$bboxW exceeded stageW=$stageW at $deg", bboxW <= stageW + 0.05f)
            assertTrue("bboxH=$bboxH exceeded stageH=$stageH at $deg", bboxH <= stageH + 0.05f)
        }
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
    fun cameraCountsOnlyActiveProjectAndRegistersClipWithRecordingProject() = runTest(dispatcher) {
        val project = project("sp", "48 horas em SP")
        val other = project("centro", "Obra Centro")
        repository.activeProjectFlow.value = project
        repository.clipsFlow.value = listOf(
            clip("from-project", NowMs - 90_000_000L).copy(projectId = project.id),
            clip("from-other", NowMs - 1_000L).copy(projectId = other.id),
            clip("unassigned", NowMs - 2_000L),
        )
        val model = track(CameraViewModel(repository, dependencies.cameraController) { Now })
        runCurrent()
        assertEquals(listOf("from-project"), model.recentClips.value.map { it.id })

        model.captureClip()
        repository.activeProjectFlow.value = other
        runCurrent()
        val saved = repository.clipsFlow.value.single { it.id == "captured" }
        assertEquals(project.id, saved.projectId)
        assertEquals(project.name, saved.projectTag)
        assertEquals(listOf("from-other"), model.recentClips.value.map { it.id })
    }

    @Test
    fun updateProjectChangesNameAndDeadlineAndKeepsCameraAndTimelineOnSameProject() = runTest(dispatcher) {
        val original = project("sp", "48 horas em SP").copy(isActive = true)
        val other = project("centro", "Obra Centro")
        repository.projectsFlow.value = listOf(original, other)
        repository.activeProjectFlow.value = original
        val camera = track(CameraViewModel(repository, dependencies.cameraController) { Now })
        val timeline = track(TimelineViewModel(repository) { Now })
        runCurrent()

        val updated = repository.updateProject(UpdateProjectRequest(original.id, "Semana em SP", 168)).getOrThrow()
        runCurrent()

        assertEquals("Semana em SP", updated.name)
        assertEquals(168, updated.durationHours)
        assertEquals(original.startsAtMs + 168 * 3_600_000L, updated.endsAtMs)
        assertEquals(listOf(updated, other), repository.projectsFlow.value)
        assertEquals(updated, camera.activeProject.value)
        assertEquals(updated, timeline.activeProject.value)
        assertEquals(PeriodKind.Project(original.id, -10_800), timeline.state.value.period)

        camera.captureClip()
        runCurrent()
        val recorded = repository.clipsFlow.value.single()
        assertEquals(original.id, recorded.projectId)
        assertEquals(updated.name, recorded.projectTag)
    }

    @Test
    fun timelineDefaultsToProjectAndLoadsSelectedProjectPeriod() = runTest(dispatcher) {
        val project = project("sp", "48 horas em SP")
        val other = project("centro", "Obra Centro")
        repository.activeProjectFlow.value = project
        repository.clipsFlow.value = listOf(
            clip("from-project", NowMs - 90_000_000L).copy(projectId = project.id),
            clip("from-other", NowMs - 1_000L).copy(projectId = other.id),
        )
        val model = track(TimelineViewModel(repository) { Now })
        runCurrent()
        assertEquals(PeriodKind.Project(project.id, -10_800), model.state.value.period)
        assertEquals(listOf("from-project"), model.state.value.clips.map { it.id })
        assertTrue(repository.ringRequests.isEmpty())

        model.selectFilter(TimelineFilter.HOURS_24)
        runCurrent()
        assertEquals(PeriodKind.Hours24(NowMs, -10_800), model.state.value.period)
        model.selectFilter(TimelineFilter.PROJECT)
        runCurrent()
        assertEquals(PeriodKind.Project(project.id, -10_800), repository.periodRequests.last())
        assertNull(model.state.value.ring)

        repository.activeProjectFlow.value = other
        runCurrent()
        assertEquals(PeriodKind.Project(other.id, -10_800), repository.periodRequests.last())
        assertEquals(listOf("from-other"), model.state.value.clips.map { it.id })
    }

    @Test
    fun timelineWithNoActiveProjectDefaultsTo24HoursIgnoresProjectTogglesAndDeletesClips() = runTest(dispatcher) {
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
        assertEquals(1, repository.periodRequests.size)

        model.selectFilter(TimelineFilter.PROJECT)
        model.togglePeriod()
        model.selectFilter(TimelineFilter.HOURS_24)
        runCurrent()
        assertEquals(PeriodKind.Hours24(NowMs, -10_800), model.state.value.period)
        assertEquals(1, repository.periodRequests.size)
        assertEquals(1, repository.ringRequests.size)

        model.deleteClip("recent")
        runCurrent()
        assertEquals(listOf("previous"), model.state.value.clips.map { it.id })
        assertTrue(repository.clipsFlow.value.none { it.id == "recent" })
    }

    @Test
    fun timelineTogglesBetweenProjectAnd24HoursAndReactsToActiveProjectChanges() = runTest(dispatcher) {
        val project = project("sp", "48 horas em SP")
        repository.activeProjectFlow.value = project
        repository.clipsFlow.value = listOf(
            clip("from-project", NowMs - 90_000_000L).copy(projectId = project.id),
            clip("unassigned-recent", NowMs - 1_000L),
        )
        val model = track(TimelineViewModel(repository) { Now })
        runCurrent()
        assertEquals(PeriodKind.Project(project.id, -10_800), model.state.value.period)
        assertEquals(listOf("from-project"), model.state.value.clips.map { it.id })
        assertNull(model.state.value.ring)
        assertTrue(repository.ringRequests.isEmpty())

        model.togglePeriod()
        runCurrent()
        assertEquals(PeriodKind.Hours24(NowMs, -10_800), model.state.value.period)
        assertEquals(listOf("unassigned-recent"), model.state.value.clips.map { it.id })
        assertEquals(1, repository.ringRequests.size)
        assertEquals(0, model.state.value.ring?.totalClips)

        model.togglePeriod()
        runCurrent()
        assertEquals(PeriodKind.Project(project.id, -10_800), model.state.value.period)
        assertEquals(listOf("from-project"), model.state.value.clips.map { it.id })
        assertNull(model.state.value.ring)
        assertEquals(1, repository.ringRequests.size)

        // Clearing activeProject while viewing Project falls back to Hours24 and loads the ring.
        repository.activeProjectFlow.value = null
        runCurrent()
        assertEquals(PeriodKind.Hours24(NowMs, -10_800), model.state.value.period)
        assertEquals(listOf("unassigned-recent"), model.state.value.clips.map { it.id })
        assertEquals(2, repository.ringRequests.size)

        // Restoring activeProject while viewing Hours24 switches back to Project.
        repository.activeProjectFlow.value = project
        runCurrent()
        assertEquals(PeriodKind.Project(project.id, -10_800), model.state.value.period)
        assertNull(model.state.value.ring)
        assertEquals(2, repository.ringRequests.size)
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

    @Test
    fun editorAndExportUseProjectIdentityAndDeadline() = runTest(dispatcher) {
        val project = project("sp", "48 horas em SP")
        repository.activeProjectFlow.value = project
        repository.clipsFlow.value = listOf(clip("a", NowMs - 1_000L).copy(projectId = project.id))
        val period = PeriodKind.Project(project.id, -10_800)
        val editor = track(CompileEditorViewModel(repository, period))
        runCurrent()
        assertEquals(project.id, repository.planRequests.last().projectId)

        val exporter = track(ExportViewModel(repository, dependencies.mediaPipeline))
        exporter.start(requireNotNull(editor.state.value.plan), period)
        runCurrent()
        assertEquals(project.id, dependencies.mediaPipeline.lastProjectId)
        assertEquals(project.name, dependencies.mediaPipeline.lastProjectName)
        assertEquals(project.name, dependencies.mediaPipeline.lastPeriod)
        assertEquals(project.startsAtMs..project.endsAtMs, dependencies.mediaPipeline.lastRange)
    }

    @Test
    fun exportCanCancelDuringPreparationAndRunningAndRestart() = runTest(dispatcher) {
        val period = PeriodKind.Hours24(NowMs, -10_800)
        repository.clipsFlow.value = listOf(clip("a", NowMs - 1_000L))
        val plan = repository.buildRenderPlan(RenderPlanRequest(period)).getOrThrow()
        val pipeline = dependencies.mediaPipeline
        val model = track(ExportViewModel(repository, pipeline))

        model.start(plan, period)
        model.cancel()
        runCurrent()
        assertEquals(1, pipeline.cancellations)
        assertEquals(0, pipeline.requests)
        assertNull(model.progress.value)
        assertFalse(model.cancelling.value)

        model.start(plan, period)
        runCurrent()
        assertEquals(CompileProgress.Running(75), model.progress.value)
        model.cancel()
        model.start(plan, period)
        runCurrent()
        assertEquals(2, pipeline.cancellations)
        assertEquals(1, pipeline.requests)
        assertNull(model.progress.value)
        assertFalse(model.cancelling.value)

        model.start(plan, period)
        runCurrent()
        assertEquals(2, pipeline.requests)
        assertEquals(CompileProgress.Running(75), model.progress.value)
    }

    @Test
    fun profileTrimsBothNamesAndRejectsMissingNames() {
        val initial = AppSettings(defaultDurationSeconds = 4, activeProjectId = "sp")
        val updated = requireNotNull(initial.withProfile("  Ana  ", "  da Silva  "))
        assertEquals("Ana", updated.collaboratorFirstName)
        assertEquals("da Silva", updated.collaboratorLastName)
        assertEquals("Ana da Silva", updated.collaboratorName)
        assertTrue(updated.profileCompleted)
        assertEquals(4, updated.defaultDurationSeconds)
        assertEquals("sp", updated.activeProjectId)
        assertNull(initial.withProfile(" ", "da Silva"))
        assertNull(initial.withProfile("Ana", "\t"))
    }

    @Test
    fun projectDurationPresetsAndCustomValuesConvertToHours() {
        val hours = ProjectDurationUnit.HOURS
        val days = ProjectDurationUnit.DAYS
        assertEquals(24, ProjectDuration.HOURS_24.durationHours("", hours))
        assertEquals(48, ProjectDuration.HOURS_48.durationHours("", hours))
        assertEquals(168, ProjectDuration.WEEK.durationHours("", hours))
        assertEquals(720, ProjectDuration.MONTH.durationHours("", hours))
        val custom = ProjectDuration.CUSTOM
        assertEquals(1, custom.durationHours(" 1 ", hours))
        assertEquals(36, custom.durationHours("36", hours))
        assertEquals(72, custom.durationHours("3", days))
        assertEquals(8760, custom.durationHours("8760", hours))
        assertEquals(8760, custom.durationHours("365", days))
        assertNull(custom.durationHours("366", days))
        assertNull(custom.durationHours("8761", hours))
        assertNull(custom.durationHours("2147483647", days))
        assertNull(custom.durationHours("0", hours))
        assertNull(custom.durationHours("-2", hours))
        assertNull(custom.durationHours("1.5", days))
        assertNull(custom.durationHours("", hours))
    }

    private fun <T : ViewModel> track(model: T): T = model.also(models::add)
}

private val Now = ZonedDateTime.parse("2026-12-02T14:26:00-03:00")
private val NowMs = Now.toInstant().toEpochMilli()

private fun project(id: String, name: String) = ProjectRecord(
    id = id,
    name = name,
    durationHours = 48,
    startsAtMs = NowMs - 96_400_000L,
    endsAtMs = NowMs + 76_400_000L,
    utcOffsetSeconds = -10_800,
)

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
    override val projectsFlow = MutableStateFlow<List<ProjectRecord>>(emptyList())
    override val activeProjectFlow = MutableStateFlow<ProjectRecord?>(null)
    override val clipsFlow = MutableStateFlow<List<ClipRecord>>(emptyList())
    override val settingsFlow = MutableStateFlow(AppSettings())
    override val exportsFlow = MutableStateFlow<List<ExportRecord>>(emptyList())
    override val widgetSnapshotFlow = MutableStateFlow<WidgetSnapshot?>(null)
    val periodRequests = mutableListOf<PeriodKind>()
    val ringRequests = mutableListOf<Pair<Long, Int>>()
    val planRequests = mutableListOf<RenderPlanRequest>()

    override suspend fun initialize() = Unit

    override suspend fun updateProject(request: UpdateProjectRequest): Result<ProjectRecord> = runCatching {
        val projects = projectsFlow.value
        val original = projects.first { it.id == request.projectId }
        val updated = original.copy(
            name = request.name,
            durationHours = request.durationHours,
            endsAtMs = original.startsAtMs + request.durationHours * 3_600_000L,
        )
        projectsFlow.value = projects.map { if (it.id == updated.id) updated else it }
        clipsFlow.value = clipsFlow.value.map { clip ->
            if (clip.projectId == updated.id) clip.copy(projectTag = updated.name) else clip
        }
        if (activeProjectFlow.value?.id == updated.id) activeProjectFlow.value = updated
        updated
    }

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
    ): Result<ClipRecord> = registerAndNormalizeClip(
        rawFile, recordedAtMs, utcOffsetSeconds, durationMs, sourceWidth, sourceHeight,
        sourceRotationDeg, targetResolution, projectTag, null,
    )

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
        projectId: String?,
    ): Result<ClipRecord> {
        val record = clip("captured", recordedAtMs, durationMs).copy(projectId = projectId, projectTag = projectTag)
        clipsFlow.value += record
        return Result.success(record)
    }

    override suspend fun listClips(period: PeriodKind, includeDeleted: Boolean): Result<List<ClipRecord>> {
        periodRequests += period
        if (period is PeriodKind.Project) return Result.success(clipsFlow.value.filter { it.projectId == period.projectId })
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
    var cancellations = 0
    var lastProjectId: String? = null
    var lastProjectName: String? = null
    private val events = MutableStateFlow<CompileProgress>(CompileProgress.Running(75))

    override fun compileVlog(
        plan: RenderPlan,
        periodLabel: String,
        rangeStartMs: Long,
        rangeEndMs: Long,
    ): Flow<CompileProgress> = compileVlog(plan, periodLabel, rangeStartMs, rangeEndMs, null, null)

    override fun compileVlog(
        plan: RenderPlan,
        periodLabel: String,
        rangeStartMs: Long,
        rangeEndMs: Long,
        projectId: String?,
        projectName: String?,
    ): Flow<CompileProgress> {
        lastProjectId = projectId
        lastProjectName = projectName
        requests++
        lastPeriod = periodLabel
        lastRange = rangeStartMs..rangeEndMs
        return events
    }

    override suspend fun cancelCompilation() {
        cancellations++
    }
}
