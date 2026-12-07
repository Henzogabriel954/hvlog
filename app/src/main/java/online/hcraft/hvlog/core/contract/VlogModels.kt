@file:OptIn(ExperimentalSerializationApi::class)

package online.hcraft.hvlog.core.contract

import java.io.File
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

@Serializable
sealed interface PeriodKind {
    @Serializable
    @SerialName("hours24")
    data class Hours24(
        val anchorMs: Long,
        val utcOffsetSeconds: Int,
    ) : PeriodKind

    @Serializable
    @SerialName("hours48")
    data class Hours48(
        val anchorMs: Long,
        val utcOffsetSeconds: Int,
    ) : PeriodKind

    @Serializable
    @SerialName("calendarMonth")
    data class CalendarMonth(
        val year: Int,
        val month: Int,
        val utcOffsetSeconds: Int,
    ) : PeriodKind

    @Serializable
    @SerialName("customRange")
    data class CustomRange(
        val startMs: Long,
        val endMs: Long,
        val utcOffsetSeconds: Int,
    ) : PeriodKind

    @Serializable
    @SerialName("project")
    data class Project(
        val projectId: String,
        val utcOffsetSeconds: Int,
    ) : PeriodKind
}

@Serializable
enum class TimestampFormat {
    @SerialName("hm_colon")
    HM_COLON,

    @SerialName("hm_dot")
    HM_DOT,

    @SerialName("date_and_time")
    DATE_AND_TIME,
}

@Serializable
enum class TimestampStyle {
    @SerialName("center_clean")
    CENTER_CLEAN,

    @SerialName("bottom_left_minimal")
    BOTTOM_LEFT_MINIMAL,

    @SerialName("pill_badge")
    PILL_BADGE,

    @SerialName("hidden")
    HIDDEN,
}

@Serializable
enum class ResolutionPreset(val width: Int, val height: Int, val label: String) {
    @SerialName("hd_720p")
    HD_720P(1280, 720, "720p"),

    @SerialName("fhd_1080p")
    FHD_1080P(1920, 1080, "1080p"),

    @SerialName("qhd_1440p")
    QHD_1440P(2560, 1440, "2K"),

    @SerialName("uhd_4k")
    UHD_4K(3840, 2160, "4K"),
}

@Serializable
enum class SyncStatus {
    @SerialName("local_only")
    LOCAL_ONLY,

    @SerialName("pending_upload")
    PENDING_UPLOAD,

    @SerialName("synced")
    SYNCED,

    @SerialName("sync_error")
    SYNC_ERROR,
}

@Serializable
enum class WidgetPeriod {
    @SerialName("hours24")
    HOURS_24,

    @SerialName("hours48")
    HOURS_48,

    @SerialName("month")
    MONTH,
}

@Serializable
data class NormalizedCropRect(
    val left: Double,
    val top: Double,
    val right: Double,
    val bottom: Double,
    val uprightWidth: Int,
    val uprightHeight: Int,
)

@Serializable
data class ProjectRecord(
    val id: String,
    val name: String,
    val durationHours: Int,
    val startsAtMs: Long,
    val endsAtMs: Long,
    val utcOffsetSeconds: Int,
    val clipCount: Int = 0,
    val totalDurationMs: Long = 0L,
    val latestThumbnailPath: String? = null,
    val isActive: Boolean = false,
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class CreateProjectRequest(
    val name: String,
    val durationHours: Int,
    val startsAtMs: Long,
    val utcOffsetSeconds: Int,
)

@Serializable
data class UpdateProjectRequest(
    val projectId: String,
    val name: String,
    val durationHours: Int,
)

@Serializable
data class ClipRecord(
    val id: String,
    val collaboratorId: String,
    val collaboratorName: String,
    val filePath: String,
    val thumbnailPath: String? = null,
    val recordedAtMs: Long,
    val utcOffsetSeconds: Int,
    val durationMs: Long,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val width: Int,
    val height: Int,
    val isLandscapeNormalized: Boolean,
    val projectId: String? = null,
    val projectTag: String? = null,
    val syncStatus: SyncStatus,
    val createdAtMs: Long,
    val updatedAtMs: Long,
) {
    val effectiveDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
}

@Serializable
data class HourBucket(
    val hour: Int,
    val clipCount: Int,
    val totalDurationMs: Long,
)

@Serializable
data class TwentyFourHourRing(
    val dateLabel: String,
    val totalClips: Int,
    val totalDurationMs: Long,
    val buckets: List<HourBucket>,
)

@Serializable
data class WidgetSnapshot(
    val periodKind: WidgetPeriod,
    val periodLabel: String,
    val clipCount: Int,
    val totalDurationMs: Long,
    val lastClipTimeLabel: String? = null,
    val latestThumbnailPath: String? = null,
    val activeProjectId: String? = null,
    val projectEndsAtMs: Long? = null,
)

@Serializable
data class RenderPlanRequest(
    val period: PeriodKind,
    val excludedClipIds: List<String> = emptyList(),
    val orderedClipIds: List<String>? = null,
    val batchTrimMs: Long? = null,
    val showTimestamp: Boolean = true,
    val timestampFormat: TimestampFormat = TimestampFormat.HM_COLON,
    val timestampStyle: TimestampStyle = TimestampStyle.CENTER_CLEAN,
    val showDateOnDayChange: Boolean = true,
    val showCollaboratorTag: Boolean = false,
    val muteOriginalAudio: Boolean = false,
    val resolution: ResolutionPreset = ResolutionPreset.FHD_1080P,
    val projectId: String? = null,
)

@Serializable
data class RenderSegment(
    val clipId: String,
    val filePath: String,
    val trimStartMs: Long,
    val trimEndMs: Long,
    val timestampText: String,
    val collaboratorBadge: String? = null,
    val cropRect: NormalizedCropRect,
) {
    val durationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(0L)
}

@Serializable
data class RenderPlan(
    val outputWidth: Int,
    val outputHeight: Int,
    val totalDurationMs: Long,
    val muteOriginalAudio: Boolean,
    val timestampStyle: TimestampStyle,
    val segments: List<RenderSegment>,
)

@Serializable
data class RecordExportRequest(
    val periodLabel: String,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    val clipCount: Int,
    val totalDurationMs: Long,
    val outputPath: String,
    val mediaStoreUri: String? = null,
    val projectId: String? = null,
)

@Serializable
data class ExportRecord(
    val id: String,
    val periodLabel: String,
    val rangeStartMs: Long,
    val rangeEndMs: Long,
    val clipCount: Int,
    val totalDurationMs: Long,
    val outputPath: String,
    val mediaStoreUri: String? = null,
    val projectId: String? = null,
    val createdAtMs: Long,
)

@Serializable
data class AppSettings(
    val collaboratorId: String = "local-user",
    val collaboratorName: String = "Equipe",
    val collaboratorFirstName: String = "",
    val collaboratorLastName: String = "",
    val profileCompleted: Boolean = false,
    val activeProjectId: String? = null,
    val defaultDurationSeconds: Int = 3,
    val resolution: ResolutionPreset = ResolutionPreset.FHD_1080P,
    val timestampFormat: TimestampFormat = TimestampFormat.HM_COLON,
    val timestampStyle: TimestampStyle = TimestampStyle.CENTER_CLEAN,
    val showTimestampByDefault: Boolean = true,
    val showCollaboratorTagByDefault: Boolean = false,
    val muteAudioByDefault: Boolean = false,
    val widgetPeriod: WidgetPeriod = WidgetPeriod.HOURS_48,
    val cloudSyncEnabled: Boolean = false,
)

@Serializable
data class SyncSummary(
    val cloudSyncEnabled: Boolean = false,
    val adapterName: String = "LocalNoOpSyncAdapter",
    val localOnlyCount: Int = 0,
    val pendingUploadCount: Int = 0,
    val syncedCount: Int = 0,
    val lastSyncAtMs: Long? = null,
)

@Serializable
data class RegisterClipRequest(
    val filePath: String,
    val recordedAtMs: Long,
    val utcOffsetSeconds: Int,
    val durationMs: Long,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val sourceRotationDeg: Int,
    val projectId: String? = null,
    val projectTag: String? = null,
)

@Serializable
data class MarkNormalizedRequest(
    val clipId: String,
    val normalizedFilePath: String,
    val thumbnailPath: String? = null,
    val durationMs: Long,
    val width: Int,
    val height: Int,
)

@Serializable
data class ListClipsFilter(
    val period: PeriodKind,
    val includeDeleted: Boolean = false,
    val projectId: String? = null,
)

@Serializable
data class UpdateClipTrimRequest(
    val clipId: String,
    val trimStartMs: Long,
    val trimEndMs: Long,
)

data class RecordedClipRaw(
    val rawFile: File,
    val recordedAtMs: Long,
    val utcOffsetSeconds: Int,
    val durationMs: Long,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val sourceRotationDeg: Int,
)

sealed interface CaptureState {
    data object Idle : CaptureState
    data class Recording(
        val elapsedMs: Long,
        val targetMs: Long,
    ) : CaptureState
    data object Normalizing : CaptureState
    data class Error(val message: String) : CaptureState
}

data class CameraControlsState(
    val isBound: Boolean = false,
    val isBackCamera: Boolean = true,
    val flashEnabled: Boolean = false,
    val hasFlashUnit: Boolean = false,
    val currentZoomRatio: Float = 1.0f,
    val targetZoomRatio: Float = 1.0f,
    val minZoomRatio: Float = 1.0f,
    val maxZoomRatio: Float = 4.0f,
    val availableZoomPresets: List<Float> = listOf(1.0f, 2.0f),
    val uiRotationDegrees: Int = 0,
    val captureAspectRatio: Float = 16f / 9f,
)

sealed interface CompileProgress {
    data object Preparing : CompileProgress
    data class Running(val percent: Int) : CompileProgress
    data class Completed(val exportRecord: ExportRecord) : CompileProgress
    data class Failed(val message: String) : CompileProgress
}
