use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(
    tag = "type",
    rename_all = "camelCase",
    rename_all_fields = "camelCase"
)]
pub enum PeriodKind {
    Hours24 {
        anchor_ms: i64,
        utc_offset_seconds: i32,
    },
    Hours48 {
        anchor_ms: i64,
        utc_offset_seconds: i32,
    },
    CalendarMonth {
        year: i32,
        month: u32,
        utc_offset_seconds: i32,
    },
    CustomRange {
        start_ms: i64,
        end_ms: i64,
        utc_offset_seconds: i32,
    },
    Project {
        project_id: String,
        utc_offset_seconds: i32,
    },
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TimestampFormat {
    #[default]
    HmColon,
    HmDot,
    DateAndTime,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TimestampStyle {
    #[default]
    CenterClean,
    BottomLeftMinimal,
    PillBadge,
    Hidden,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub enum ResolutionPreset {
    #[serde(rename = "hd_720p")]
    Hd720p,
    #[default]
    #[serde(rename = "fhd_1080p")]
    Fhd1080p,
    #[serde(rename = "qhd_1440p")]
    Qhd1440p,
    #[serde(rename = "uhd_4k")]
    Uhd4k,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum SyncStatus {
    LocalOnly,
    PendingUpload,
    Synced,
    SyncError,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum WidgetPeriod {
    Hours24,
    Hours48,
    Month,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NormalizedCropRect {
    pub left: f64,
    pub top: f64,
    pub right: f64,
    pub bottom: f64,
    pub upright_width: i32,
    pub upright_height: i32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProjectRecord {
    pub id: String,
    pub name: String,
    pub duration_hours: i32,
    pub starts_at_ms: i64,
    pub ends_at_ms: i64,
    pub utc_offset_seconds: i32,
    pub clip_count: i32,
    pub total_duration_ms: i64,
    pub latest_thumbnail_path: Option<String>,
    pub is_active: bool,
    pub created_at_ms: i64,
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CreateProjectRequest {
    pub name: String,
    pub duration_hours: i32,
    pub starts_at_ms: i64,
    pub utc_offset_seconds: i32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateProjectRequest {
    pub project_id: String,
    pub name: String,
    pub duration_hours: i32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ClipRecord {
    pub id: String,
    pub collaborator_id: String,
    pub collaborator_name: String,
    pub file_path: String,
    pub thumbnail_path: Option<String>,
    pub recorded_at_ms: i64,
    pub utc_offset_seconds: i32,
    pub duration_ms: i64,
    pub trim_start_ms: i64,
    pub trim_end_ms: i64,
    pub width: i32,
    pub height: i32,
    pub is_landscape_normalized: bool,
    pub project_id: Option<String>,
    pub project_tag: Option<String>,
    pub sync_status: SyncStatus,
    pub created_at_ms: i64,
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HourBucket {
    pub hour: u32,
    pub clip_count: i32,
    pub total_duration_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TwentyFourHourRing {
    pub date_label: String,
    pub total_clips: i32,
    pub total_duration_ms: i64,
    pub buckets: Vec<HourBucket>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WidgetSnapshot {
    pub period_kind: WidgetPeriod,
    pub period_label: String,
    pub clip_count: i32,
    pub total_duration_ms: i64,
    pub last_clip_time_label: Option<String>,
    pub latest_thumbnail_path: Option<String>,
    pub active_project_id: Option<String>,
    pub project_ends_at_ms: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
#[allow(
    clippy::struct_excessive_bools,
    reason = "independent flags in the JNI schema"
)]
pub struct RenderPlanRequest {
    pub period: PeriodKind,
    pub project_id: Option<String>,
    #[serde(default)]
    pub excluded_clip_ids: Vec<String>,
    pub ordered_clip_ids: Option<Vec<String>>,
    pub batch_trim_ms: Option<i64>,
    #[serde(default = "enabled")]
    pub show_timestamp: bool,
    #[serde(default)]
    pub timestamp_format: TimestampFormat,
    #[serde(default)]
    pub timestamp_style: TimestampStyle,
    #[serde(default = "enabled")]
    pub show_date_on_day_change: bool,
    #[serde(default)]
    pub show_collaborator_tag: bool,
    #[serde(default)]
    pub mute_original_audio: bool,
    #[serde(default)]
    pub resolution: ResolutionPreset,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderSegment {
    pub clip_id: String,
    pub file_path: String,
    pub trim_start_ms: i64,
    pub trim_end_ms: i64,
    pub timestamp_text: String,
    pub collaborator_badge: Option<String>,
    pub crop_rect: NormalizedCropRect,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RenderPlan {
    pub output_width: i32,
    pub output_height: i32,
    pub total_duration_ms: i64,
    pub mute_original_audio: bool,
    pub timestamp_style: TimestampStyle,
    pub segments: Vec<RenderSegment>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RecordExportRequest {
    pub period_label: String,
    pub project_id: Option<String>,
    pub range_start_ms: i64,
    pub range_end_ms: i64,
    pub clip_count: i32,
    pub total_duration_ms: i64,
    pub output_path: String,
    pub media_store_uri: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportRecord {
    pub id: String,
    pub project_id: Option<String>,
    pub period_label: String,
    pub range_start_ms: i64,
    pub range_end_ms: i64,
    pub clip_count: i32,
    pub total_duration_ms: i64,
    pub output_path: String,
    pub media_store_uri: Option<String>,
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
#[allow(
    clippy::struct_excessive_bools,
    reason = "independent flags in the JNI schema"
)]
pub struct AppSettings {
    pub collaborator_id: String,
    pub collaborator_name: String,
    #[serde(default)]
    pub collaborator_first_name: String,
    #[serde(default)]
    pub collaborator_last_name: String,
    #[serde(default)]
    pub profile_completed: bool,
    #[serde(default)]
    pub active_project_id: Option<String>,
    pub default_duration_seconds: i32,
    pub resolution: ResolutionPreset,
    pub timestamp_format: TimestampFormat,
    pub timestamp_style: TimestampStyle,
    pub show_timestamp_by_default: bool,
    pub show_collaborator_tag_by_default: bool,
    pub mute_audio_by_default: bool,
    pub widget_period: WidgetPeriod,
    pub cloud_sync_enabled: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncSummary {
    pub cloud_sync_enabled: bool,
    pub adapter_name: String,
    pub local_only_count: i32,
    pub pending_upload_count: i32,
    pub synced_count: i32,
    pub last_sync_at_ms: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegisterClipRequest {
    pub file_path: String,
    pub recorded_at_ms: i64,
    pub utc_offset_seconds: i32,
    pub duration_ms: i64,
    pub source_width: i32,
    pub source_height: i32,
    pub source_rotation_deg: i32,
    pub project_id: Option<String>,
    pub project_tag: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MarkNormalizedRequest {
    pub clip_id: String,
    pub normalized_file_path: String,
    pub thumbnail_path: Option<String>,
    pub duration_ms: i64,
    pub width: i32,
    pub height: i32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ListClipsFilter {
    pub period: PeriodKind,
    pub project_id: Option<String>,
    /// Retained for v1 callers. Public clip queries only return non-deleted clips.
    #[serde(default)]
    pub include_deleted: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateClipTrimRequest {
    pub clip_id: String,
    pub trim_start_ms: i64,
    pub trim_end_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InitResult {
    pub db_version: i32,
    pub initialized: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeleteClipResult {
    pub deleted: bool,
    pub clip_id: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeleteProjectResult {
    pub deleted: bool,
    pub project_id: String,
}

const fn enabled() -> bool {
    true
}

impl ResolutionPreset {
    pub(crate) const fn dimensions(self) -> (i32, i32) {
        match self {
            Self::Hd720p => (1280, 720),
            Self::Fhd1080p => (1920, 1080),
            Self::Qhd1440p => (2560, 1440),
            Self::Uhd4k => (3840, 2160),
        }
    }
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            collaborator_id: "local-user".into(),
            collaborator_name: "Equipe".into(),
            collaborator_first_name: String::new(),
            collaborator_last_name: String::new(),
            profile_completed: false,
            active_project_id: None,
            default_duration_seconds: 3,
            resolution: ResolutionPreset::default(),
            timestamp_format: TimestampFormat::default(),
            timestamp_style: TimestampStyle::default(),
            show_timestamp_by_default: true,
            show_collaborator_tag_by_default: false,
            mute_audio_by_default: false,
            widget_period: WidgetPeriod::Hours48,
            cloud_sync_enabled: false,
        }
    }
}

impl ClipRecord {
    #[must_use]
    pub fn effective_duration_ms(&self) -> i64 {
        self.trim_end_ms.saturating_sub(self.trim_start_ms).max(0)
    }
}
