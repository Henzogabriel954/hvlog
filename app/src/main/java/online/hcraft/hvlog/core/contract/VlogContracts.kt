package online.hcraft.hvlog.core.contract

import androidx.camera.core.MeteringPointFactory
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

interface VlogRepositoryApi {
    val isInitializedFlow: StateFlow<Boolean>
        get() = DefaultReadyFlow
    val clipsFlow: StateFlow<List<ClipRecord>>
    val settingsFlow: StateFlow<AppSettings>
    val exportsFlow: StateFlow<List<ExportRecord>>
    val widgetSnapshotFlow: StateFlow<WidgetSnapshot?>
    val projectsFlow: StateFlow<List<ProjectRecord>>
        get() = EmptyProjectsFlow
    val activeProjectFlow: StateFlow<ProjectRecord?>
        get() = NullProjectFlow

    suspend fun initialize()

    suspend fun registerAndNormalizeClip(
        rawFile: File,
        recordedAtMs: Long,
        utcOffsetSeconds: Int,
        durationMs: Long,
        sourceWidth: Int,
        sourceHeight: Int,
        sourceRotationDeg: Int,
        targetResolution: ResolutionPreset,
        projectTag: String? = null,
        projectId: String? = null,
        trimStartMs: Long,
        trimEndMs: Long? = null,
    ): Result<ClipRecord> = registerAndNormalizeClip(
        rawFile = rawFile,
        recordedAtMs = recordedAtMs,
        utcOffsetSeconds = utcOffsetSeconds,
        durationMs = durationMs,
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        sourceRotationDeg = sourceRotationDeg,
        targetResolution = targetResolution,
        projectTag = projectTag,
        projectId = projectId,
    )

    suspend fun registerAndNormalizeClip(
        rawFile: File,
        recordedAtMs: Long,
        utcOffsetSeconds: Int,
        durationMs: Long,
        sourceWidth: Int,
        sourceHeight: Int,
        sourceRotationDeg: Int,
        targetResolution: ResolutionPreset,
        projectTag: String? = null,
        projectId: String? = null,
    ): Result<ClipRecord> = registerAndNormalizeClip(
        rawFile = rawFile,
        recordedAtMs = recordedAtMs,
        utcOffsetSeconds = utcOffsetSeconds,
        durationMs = durationMs,
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        sourceRotationDeg = sourceRotationDeg,
        targetResolution = targetResolution,
        projectTag = projectTag,
    )

    suspend fun registerAndNormalizeClip(
        rawFile: File,
        recordedAtMs: Long,
        utcOffsetSeconds: Int,
        durationMs: Long,
        sourceWidth: Int,
        sourceHeight: Int,
        sourceRotationDeg: Int,
        targetResolution: ResolutionPreset,
        projectTag: String? = null,
    ): Result<ClipRecord>

    suspend fun listClips(
        period: PeriodKind,
        includeDeleted: Boolean = false,
    ): Result<List<ClipRecord>>

    suspend fun updateClipTrim(
        clipId: String,
        trimStartMs: Long,
        trimEndMs: Long,
    ): Result<ClipRecord>

    suspend fun deleteClip(clipId: String): Result<Unit>

    suspend fun createProject(request: CreateProjectRequest): Result<ProjectRecord> =
        Result.failure(UnsupportedOperationException("createProject not implemented"))

    suspend fun updateProject(request: UpdateProjectRequest): Result<ProjectRecord> =
        Result.failure(UnsupportedOperationException("updateProject not implemented"))

    suspend fun listProjects(): Result<List<ProjectRecord>> =
        Result.success(emptyList())

    suspend fun setActiveProject(projectId: String): Result<ProjectRecord> =
        Result.failure(UnsupportedOperationException("setActiveProject not implemented"))

    suspend fun deleteProject(projectId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("deleteProject not implemented"))

    suspend fun get24HourRing(
        anchorMs: Long,
        utcOffsetSec: Int,
    ): Result<TwentyFourHourRing>

    suspend fun getWidgetSnapshot(
        nowMs: Long,
        utcOffsetSec: Int,
    ): Result<WidgetSnapshot>

    suspend fun buildRenderPlan(request: RenderPlanRequest): Result<RenderPlan>

    suspend fun recordExport(request: RecordExportRequest): Result<ExportRecord>

    suspend fun listExports(limit: Int = 30): Result<List<ExportRecord>>

    suspend fun getSettings(): Result<AppSettings>

    suspend fun updateSettings(settings: AppSettings): Result<AppSettings>

    suspend fun getSyncSummary(): Result<SyncSummary>

    suspend fun refreshPeriod(period: PeriodKind)

    private companion object {
        val DefaultReadyFlow = MutableStateFlow(true)
        val EmptyProjectsFlow = MutableStateFlow<List<ProjectRecord>>(emptyList())
        val NullProjectFlow = MutableStateFlow<ProjectRecord?>(null)
    }
}

interface CameraControllerApi {
    val captureState: StateFlow<CaptureState>
    val controlsState: StateFlow<CameraControlsState>

    fun bindPreview(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
    )

    fun setTargetResolution(resolution: ResolutionPreset) {}

    fun unbind()

    fun startTimedRecording(
        targetDurationSec: Int,
        onClipSaved: (RecordedClipRaw) -> Unit,
        onError: (Throwable) -> Unit,
    )

    fun stopRecordingEarly()

    fun cancelRecording()

    fun setZoomRatio(ratio: Float)

    fun toggleFlash()

    fun flipCamera(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
    )

    fun focusAt(
        meteringPointFactory: MeteringPointFactory,
        x: Float,
        y: Float,
    )
}

interface MediaPipelineApi {
    fun compileVlog(
        plan: RenderPlan,
        periodLabel: String,
        rangeStartMs: Long,
        rangeEndMs: Long,
        projectId: String?,
        projectName: String?,
    ): Flow<CompileProgress> = compileVlog(
        plan = plan,
        periodLabel = periodLabel,
        rangeStartMs = rangeStartMs,
        rangeEndMs = rangeEndMs,
    )

    fun compileVlog(
        plan: RenderPlan,
        periodLabel: String,
        rangeStartMs: Long,
        rangeEndMs: Long,
    ): Flow<CompileProgress>

    suspend fun cancelCompilation()
}

interface TeamVlogDependencies {
    val repository: VlogRepositoryApi
    val cameraController: CameraControllerApi
    val mediaPipeline: MediaPipelineApi
}

object TeamVlogActions {
    const val ACTION_QUICK_RECORD = "online.hcraft.hvlog.action.QUICK_RECORD"
}
