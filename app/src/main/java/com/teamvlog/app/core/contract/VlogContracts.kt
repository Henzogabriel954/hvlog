package com.teamvlog.app.core.contract

import androidx.camera.core.MeteringPointFactory
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface VlogRepositoryApi {
    val clipsFlow: StateFlow<List<ClipRecord>>
    val settingsFlow: StateFlow<AppSettings>
    val exportsFlow: StateFlow<List<ExportRecord>>
    val widgetSnapshotFlow: StateFlow<WidgetSnapshot?>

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
}

interface CameraControllerApi {
    val captureState: StateFlow<CaptureState>
    val controlsState: StateFlow<CameraControlsState>

    fun bindPreview(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
    )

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
    ): Flow<CompileProgress>

    suspend fun cancelCompilation()
}

interface TeamVlogDependencies {
    val repository: VlogRepositoryApi
    val cameraController: CameraControllerApi
    val mediaPipeline: MediaPipelineApi
}

object TeamVlogActions {
    const val ACTION_QUICK_RECORD = "com.teamvlog.app.action.QUICK_RECORD"
}
