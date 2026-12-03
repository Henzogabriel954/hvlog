use std::fs;
use std::path::PathBuf;

use chrono::DateTime;
use rusqlite::Connection;
use serde_json::{Value, json};
use uuid::Uuid;

use super::planner::period_bounds;
use super::sync::{CloudSyncAdapter, LocalNoOpSyncAdapter};
use super::*;

const BRAZIL_OFFSET: i32 = -10_800;

fn ms(text: &str) -> i64 {
    DateTime::parse_from_rfc3339(text)
        .unwrap()
        .timestamp_millis()
}

fn source(recorded_at_ms: i64, utc_offset_seconds: i32) -> RegisterClipRequest {
    RegisterClipRequest {
        file_path: "/clips/source.mp4".into(),
        recorded_at_ms,
        utc_offset_seconds,
        duration_ms: 3_000,
        source_width: 1920,
        source_height: 1080,
        source_rotation_deg: 90,
        project_tag: Some("team".into()),
    }
}

fn normalized(clip_id: &str) -> MarkNormalizedRequest {
    MarkNormalizedRequest {
        clip_id: clip_id.into(),
        normalized_file_path: "/clips/normalized.mp4".into(),
        thumbnail_path: Some("/clips/thumbnail.jpg".into()),
        duration_ms: 2_700,
        width: 1920,
        height: 1080,
    }
}

fn range(start_ms: i64, end_ms: i64) -> PeriodKind {
    PeriodKind::CustomRange {
        start_ms,
        end_ms,
        utc_offset_seconds: BRAZIL_OFFSET,
    }
}

fn trim(clip_id: &str, start: i64, end: i64) -> UpdateClipTrimRequest {
    UpdateClipTrimRequest {
        clip_id: clip_id.into(),
        trim_start_ms: start,
        trim_end_ms: end,
    }
}

struct ScratchDb(PathBuf);

impl ScratchDb {
    fn new() -> Self {
        let path = std::env::temp_dir().join(format!("teamvlog-test-{}", Uuid::new_v4()));
        fs::create_dir(&path).unwrap();
        Self(path)
    }

    fn file(&self) -> PathBuf {
        self.0.join("teamvlog.sqlite")
    }
}

impl Drop for ScratchDb {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

#[test]
fn migrates_persists_settings_clips_and_tombstones() {
    let scratch = ScratchDb::new();
    let path = scratch.file();
    let recorded_at_ms = ms("2026-12-02T08:40:00-03:00");
    let mut engine = VlogEngine::open(&path, "device-1").unwrap();

    assert_eq!(engine.db_version(), 1);
    let pragma_text = |name| {
        engine
            .db
            .pragma_query_value(None, name, |row| row.get::<_, String>(0))
            .unwrap()
    };
    assert_eq!(pragma_text("journal_mode"), "wal");
    let pragma_int = |name| {
        engine
            .db
            .pragma_query_value(None, name, |row| row.get::<_, i32>(0))
            .unwrap()
    };
    assert_eq!(pragma_int("foreign_keys"), 1);
    assert_eq!(pragma_int("user_version"), 1);
    assert_eq!(engine.get_settings().unwrap().collaborator_id, "device-1");

    let settings = AppSettings {
        collaborator_id: "member".into(),
        collaborator_name: "Henzo".into(),
        ..engine.get_settings().unwrap()
    };
    assert_eq!(engine.update_settings(settings.clone()).unwrap(), settings);
    let clip = engine
        .register_clip(source(recorded_at_ms, BRAZIL_OFFSET))
        .unwrap();
    assert_eq!(clip.collaborator_id, "member");
    assert_eq!((clip.width, clip.height), (1080, 1920));
    assert!(!clip.is_landscape_normalized);
    assert_eq!(clip.trim_end_ms, 3000);
    assert_eq!(clip.sync_status, SyncStatus::LocalOnly);

    let updated = engine.mark_clip_normalized(normalized(&clip.id)).unwrap();
    assert!(updated.is_landscape_normalized);
    assert_eq!(updated.file_path, "/clips/normalized.mp4");
    assert_eq!(updated.duration_ms, 2700);
    assert_eq!(updated.trim_end_ms, updated.duration_ms);
    assert_eq!(updated.project_tag, clip.project_tag);
    let updated = engine.update_clip_trim(&trim(&clip.id, 500, 2000)).unwrap();
    assert_eq!(updated.effective_duration_ms(), 1500);
    for (start, end) in [(-1, 1000), (500, 500), (501, 500), (0, 2701)] {
        assert_eq!(
            engine
                .update_clip_trim(&trim(&clip.id, start, end))
                .unwrap_err()
                .code(),
            "INVALID_ARGUMENT"
        );
    }
    assert!(engine.delete_clip(&clip.id).unwrap().deleted);
    assert!(!engine.delete_clip(&clip.id).unwrap().deleted);
    assert_eq!(
        engine
            .update_clip_trim(&trim(&clip.id, 0, 1000))
            .unwrap_err()
            .code(),
        "NOT_FOUND"
    );
    assert_eq!(
        engine.delete_clip("unknown").unwrap_err().code(),
        "NOT_FOUND"
    );

    drop(engine);

    let engine = VlogEngine::open(&path, "other-device").unwrap();
    assert_eq!(engine.get_settings().unwrap(), settings);
    let mut filter = ListClipsFilter {
        period: range(recorded_at_ms, recorded_at_ms),
        include_deleted: false,
    };
    assert_eq!(engine.list_clips(&filter).unwrap(), []);
    filter.include_deleted = true;
    let saved = engine.list_clips(&filter).unwrap().pop().unwrap();
    assert_eq!(saved.id, clip.id);
    assert_eq!((saved.trim_start_ms, saved.trim_end_ms), (500, 2000));
    assert_eq!(
        saved.thumbnail_path.as_deref(),
        Some("/clips/thumbnail.jpg")
    );
}

#[test]
fn persists_exports_newest_first_and_honors_the_limit() {
    let scratch = ScratchDb::new();
    let path = scratch.file();
    let recorded_at_ms = ms("2026-12-02T08:40:00-03:00");
    let engine = VlogEngine::open(&path, "device").unwrap();
    let request = RecordExportRequest {
        period_label: "Últimas 24h".into(),
        range_start_ms: recorded_at_ms,
        range_end_ms: recorded_at_ms,
        clip_count: 1,
        total_duration_ms: 1500,
        output_path: "/exports/movie.mp4".into(),
        media_store_uri: Some("content://media/video/1".into()),
    };
    let older = engine.record_export(request.clone()).unwrap();
    let latest = engine.record_export(request).unwrap();
    drop(engine);

    let engine = VlogEngine::open(&path, "device").unwrap();
    assert_eq!(
        engine.list_exports(1).unwrap(),
        std::slice::from_ref(&latest)
    );
    assert_eq!(engine.list_exports(0).unwrap(), []);
    assert_eq!(
        engine.list_exports(-1).unwrap_err().code(),
        "INVALID_ARGUMENT"
    );
    assert_eq!(engine.list_exports(10).unwrap(), [latest, older]);
}

#[test]
fn rejects_a_newer_database_schema_without_rewriting_version() {
    let scratch = ScratchDb::new();
    let path = scratch.file();
    let db = Connection::open(&path).unwrap();
    db.pragma_update(None, "user_version", 2).unwrap();
    let result = VlogEngine::open(&path, "device");
    assert!(matches!(result, Err(CoreError::DatabaseData(_))));
    let version: i32 = db
        .pragma_query_value(None, "user_version", |row| row.get(0))
        .unwrap();
    assert_eq!(version, 2);
}

#[test]
fn selects_inclusive_rolling_and_calendar_boundaries() {
    let anchor = ms("2026-12-02T18:00:00-03:00");
    let day = 86_400_000;
    let hours24 = PeriodKind::Hours24 {
        anchor_ms: anchor,
        utc_offset_seconds: BRAZIL_OFFSET,
    };
    let hours48 = PeriodKind::Hours48 {
        anchor_ms: anchor,
        utc_offset_seconds: BRAZIL_OFFSET,
    };
    let month = PeriodKind::CalendarMonth {
        year: 2026,
        month: 12,
        utc_offset_seconds: BRAZIL_OFFSET,
    };
    let month_start = ms("2026-12-01T03:00:00Z");
    let month_end = ms("2027-01-01T02:59:59.999Z");

    for (period, start, end) in [
        (hours24, anchor - day, anchor),
        (hours48, anchor - 2 * day, anchor),
        (month, month_start, month_end),
        (range(anchor, anchor + 1), anchor, anchor + 1),
    ] {
        let mut engine = VlogEngine::open(":memory:", "device").unwrap();
        for instant in [end + 1, end, start, start - 1, start] {
            engine
                .register_clip(source(instant, BRAZIL_OFFSET))
                .unwrap();
        }
        assert_eq!(period_bounds(period).unwrap(), (start, end));
        let list = engine
            .list_clips(&ListClipsFilter {
                period,
                include_deleted: false,
            })
            .unwrap();
        assert_eq!(
            list.iter()
                .map(|clip| clip.recorded_at_ms)
                .collect::<Vec<_>>(),
            [start, start, end,]
        );
        assert!(list[0].id < list[1].id);
    }

    let leap_month = PeriodKind::CalendarMonth {
        year: 2024,
        month: 2,
        utc_offset_seconds: 19_800,
    };
    assert_eq!(
        period_bounds(leap_month).unwrap(),
        (ms("2024-01-31T18:30:00Z"), ms("2024-02-29T18:29:59.999Z"),)
    );
    let underflow = PeriodKind::Hours24 {
        anchor_ms: i64::MIN,
        utc_offset_seconds: 0,
    };
    let invalid_offset = PeriodKind::Hours48 {
        anchor_ms: anchor,
        utc_offset_seconds: 86_400,
    };
    let invalid_month = PeriodKind::CalendarMonth {
        year: 2026,
        month: 13,
        utc_offset_seconds: 0,
    };
    let invalid_year = PeriodKind::CalendarMonth {
        year: i32::MAX,
        month: 12,
        utc_offset_seconds: 0,
    };
    for invalid in [
        underflow,
        invalid_offset,
        invalid_month,
        invalid_year,
        range(1, 0),
    ] {
        assert_eq!(
            period_bounds(invalid).unwrap_err().code(),
            "INVALID_ARGUMENT"
        );
    }
}

#[test]
fn renders_using_explicit_order_clip_local_days_and_clamped_batch_trim() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let recorded = ms("2026-12-02T08:40:00-03:00");
    let first = engine
        .register_clip(source(recorded, BRAZIL_OFFSET))
        .unwrap();
    engine
        .update_clip_trim(&trim(&first.id, 700, 2000))
        .unwrap();
    let travel = engine
        .register_clip(source(recorded + 60_000, 46_800))
        .unwrap();
    let same_day = engine
        .register_clip(source(recorded + 120_000, BRAZIL_OFFSET))
        .unwrap();
    let excluded = engine.register_clip(source(recorded + 180_000, 0)).unwrap();
    let mut request: RenderPlanRequest = serde_json::from_value(json!({
        "period": range(recorded, recorded + 200_000),
        "excludedClipIds": [excluded.id],
        "orderedClipIds": [first.id, travel.id, travel.id, "unknown"],
        "batchTrimMs": 1600,
        "showCollaboratorTag": true,
        "muteOriginalAudio": true,
        "timestampFormat": "hm_dot",
        "resolution": "hd_720p",
    }))
    .unwrap();

    let plan = engine.build_render_plan(&request).unwrap();
    assert_eq!((plan.output_width, plan.output_height), (1280, 720));
    assert_eq!(plan.total_duration_ms, 4500);
    assert!(plan.mute_original_audio);
    let segments = &plan.segments;
    assert_eq!(segments[0].clip_id, first.id);
    assert_eq!(segments[1].clip_id, travel.id);
    assert_eq!(segments[2].clip_id, same_day.id);
    assert_eq!(
        (segments[0].trim_start_ms, segments[0].trim_end_ms),
        (700, 2000)
    );
    assert_eq!(segments[1].trim_end_ms, 1600);
    assert_eq!(segments[0].timestamp_text, "02/12 · 08.40");
    assert_eq!(segments[1].timestamp_text, "03/12 · 00.41");
    assert_eq!(segments[2].timestamp_text, "08.42");
    assert_eq!(segments[0].collaborator_badge.as_deref(), Some("Equipe"));
    assert_eq!(
        segments[0].crop_rect,
        compute_landscape_crop(1920, 1080, 90).unwrap()
    );

    request.ordered_clip_ids = Some(vec![same_day.id.clone(), travel.id]);
    request.batch_trim_ms = Some(0);
    request.show_collaborator_tag = false;
    request.timestamp_format = TimestampFormat::HmColon;
    let plan = engine.build_render_plan(&request).unwrap();
    assert_eq!(plan.segments[0].clip_id, same_day.id);
    assert_eq!(plan.segments[0].timestamp_text, "02/12 · 08:42");
    assert_eq!(plan.segments[1].timestamp_text, "03/12 · 00:41");
    assert_eq!(plan.segments[2].timestamp_text, "08:40");
    assert_eq!(plan.total_duration_ms, 7300);
    assert_eq!(plan.segments[0].collaborator_badge, None);

    request.show_date_on_day_change = false;
    let plan = engine.build_render_plan(&request).unwrap();
    assert_eq!(plan.segments[0].timestamp_text, "08:42");

    request.resolution = ResolutionPreset::Fhd1080p;
    request.timestamp_format = TimestampFormat::DateAndTime;
    let plan = engine.build_render_plan(&request).unwrap();
    assert_eq!((plan.output_width, plan.output_height), (1920, 1080));
    assert_eq!(plan.segments[2].timestamp_text, "02/12 · 08:40");

    request.timestamp_style = TimestampStyle::Hidden;
    assert!(
        engine
            .build_render_plan(&request)
            .unwrap()
            .segments
            .iter()
            .all(|segment| segment.timestamp_text.is_empty())
    );
    request.timestamp_style = TimestampStyle::PillBadge;
    request.show_timestamp = false;
    assert!(
        engine
            .build_render_plan(&request)
            .unwrap()
            .segments
            .iter()
            .all(|segment| segment.timestamp_text.is_empty())
    );
}

#[test]
fn crops_upright_portrait_and_landscape_using_quarter_turns() {
    let portrait = compute_landscape_crop(1920, 1080, 90).unwrap();
    assert_eq!(portrait, compute_landscape_crop(1920, 1080, 270).unwrap());
    assert_eq!(portrait, compute_landscape_crop(1920, 1080, -90).unwrap());
    assert_eq!(
        (portrait.upright_width, portrait.upright_height),
        (1080, 1920)
    );
    assert!((portrait.top - 0.341_796_875).abs() < 1e-9);
    assert!((portrait.bottom - 0.658_203_125).abs() < 1e-9);
    assert!(portrait.left.abs() < 1e-9 && (portrait.right - 1.0).abs() < 1e-9);

    for degrees in [0, 180, 360] {
        let crop = compute_landscape_crop(1920, 1080, degrees).unwrap();
        assert!((crop.left.abs() + crop.top.abs()) < 1e-9);
        assert!((crop.bottom - 1.0).abs() < 1e-9 && (crop.right - 1.0).abs() < 1e-9);
    }
    let wide = compute_landscape_crop(2560, 1080, 180).unwrap();
    assert!((wide.left - 0.125).abs() < 1e-9 && (wide.right - 0.875).abs() < 1e-9);
    for (width, height, rotation) in [(0, 1080, 0), (1920, -1, 0)] {
        assert_eq!(
            compute_landscape_crop(width, height, rotation)
                .unwrap_err()
                .code(),
            "INVALID_ARGUMENT"
        );
    }
}

#[test]
fn ring_uses_anchor_day_membership_and_clip_local_hour() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let midnight = ms("2026-12-02T00:00:00-03:00");
    let anchor = midnight + 43_200_000;
    let first = engine
        .register_clip(source(midnight, BRAZIL_OFFSET))
        .unwrap();
    engine
        .update_clip_trim(&trim(&first.id, 1000, 2500))
        .unwrap();
    engine
        .register_clip(source(midnight + 86_399_999, 0))
        .unwrap();
    let deleted = engine.register_clip(source(anchor, BRAZIL_OFFSET)).unwrap();
    engine.delete_clip(&deleted.id).unwrap();
    engine
        .register_clip(source(midnight - 1, BRAZIL_OFFSET))
        .unwrap();
    engine
        .register_clip(source(midnight + 86_400_000, BRAZIL_OFFSET))
        .unwrap();

    let ring = engine.get_24h_ring(anchor, BRAZIL_OFFSET).unwrap();
    assert_eq!(ring.date_label, "02/12");
    assert_eq!(ring.total_clips, 2);
    assert_eq!(ring.total_duration_ms, 4500);
    assert_eq!(
        ring.buckets
            .iter()
            .map(|bucket| bucket.hour)
            .collect::<Vec<_>>(),
        (0..24).collect::<Vec<_>>()
    );
    assert_eq!(ring.buckets[0].clip_count, 1);
    assert_eq!(ring.buckets[0].total_duration_ms, 1500);
    assert_eq!(ring.buckets[2].total_duration_ms, 3000);
    assert_eq!(ring.buckets[12].clip_count, 0);
    assert_eq!(ring.buckets[23].clip_count, 0);
    assert_eq!(
        engine
            .get_24h_ring(anchor - 3 * 86_400_000, BRAZIL_OFFSET)
            .unwrap()
            .total_clips,
        0
    );
}

#[test]
fn widget_uses_settings_period_labels_and_latest_clip() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let now = ms("2026-12-04T14:00:00-03:00");
    let recent = engine.register_clip(source(now - 60_000, 3600)).unwrap();
    engine.mark_clip_normalized(normalized(&recent.id)).unwrap();
    engine
        .register_clip(source(now - 27 * 3_600_000, BRAZIL_OFFSET))
        .unwrap();
    engine
        .register_clip(source(now - 60 * 3_600_000, BRAZIL_OFFSET))
        .unwrap();
    let deleted = engine.register_clip(source(now, BRAZIL_OFFSET)).unwrap();
    engine.delete_clip(&deleted.id).unwrap();

    for (period, expected_label, count, duration) in [
        (WidgetPeriod::Hours24, "Hoje · 24h", 1, 2700),
        (WidgetPeriod::Hours48, "Últimas 48h", 2, 5700),
        (WidgetPeriod::Month, "Mês · 12/2026", 3, 8700),
    ] {
        let settings = AppSettings {
            widget_period: period,
            ..engine.get_settings().unwrap()
        };
        engine.update_settings(settings).unwrap();
        let widget = engine.get_widget_snapshot(now, BRAZIL_OFFSET).unwrap();
        assert_eq!(widget.period_kind, period);
        assert_eq!(widget.period_label, expected_label);
        assert_eq!(widget.clip_count, count);
        assert_eq!(widget.total_duration_ms, duration);
        assert_eq!(widget.last_clip_time_label.as_deref(), Some("17:59"));
        assert_eq!(
            widget.latest_thumbnail_path.as_deref(),
            Some("/clips/thumbnail.jpg")
        );
    }
    let empty = engine
        .get_widget_snapshot(ms("2027-01-01T12:00:00Z"), BRAZIL_OFFSET)
        .unwrap();
    assert_eq!(empty.clip_count, 0);
    assert_eq!(empty.last_clip_time_label, None);
    assert_eq!(empty.latest_thumbnail_path, None);
}

#[test]
fn sync_counts_active_clips_and_manifests_record_each_enabled_mutation() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let at = ms("2026-12-04T14:00:00-03:00");
    engine.register_clip(source(at, BRAZIL_OFFSET)).unwrap();
    let summary = engine.get_sync_summary().unwrap();
    assert!(!summary.cloud_sync_enabled);
    assert_eq!(summary.local_only_count, 1);
    assert_eq!(summary.pending_upload_count, 0);
    assert_eq!(summary.synced_count, 0);
    assert_eq!(summary.last_sync_at_ms, None);
    assert_eq!(summary.adapter_name, "LocalNoOpSyncAdapter");
    assert_eq!(engine.build_sync_batch_manifest(10).unwrap().events, []);

    let settings = AppSettings {
        cloud_sync_enabled: true,
        ..engine.get_settings().unwrap()
    };
    engine.update_settings(settings).unwrap();
    let clip = engine.register_clip(source(at, BRAZIL_OFFSET)).unwrap();
    assert_eq!(clip.sync_status, SyncStatus::PendingUpload);
    engine.mark_clip_normalized(normalized(&clip.id)).unwrap();
    engine
        .update_clip_trim(&trim(&clip.id, 1000, 2500))
        .unwrap();
    assert_eq!(engine.get_sync_summary().unwrap().pending_upload_count, 1);
    assert!(engine.delete_clip(&clip.id).unwrap().deleted);
    let summary = engine.get_sync_summary().unwrap();
    assert!(summary.cloud_sync_enabled);
    assert_eq!(summary.local_only_count, 1);
    assert_eq!(summary.pending_upload_count, 0);

    let batch = engine.build_sync_batch_manifest(10).unwrap();
    assert_eq!(batch, engine.build_sync_batch_manifest(10).unwrap());
    assert_eq!(
        engine.build_sync_batch_manifest(2).unwrap().events,
        batch.events[..2]
    );
    assert_eq!(
        batch
            .events
            .iter()
            .map(|event| event.operation.as_str())
            .collect::<Vec<_>>(),
        ["register", "normalize", "trim", "delete"]
    );
    assert!(batch.events.iter().all(|event| event.entity_id == clip.id));
    let deleted: Value = serde_json::from_str(&batch.events[3].payload_json).unwrap();
    assert!(deleted["deletedAtMs"].is_i64());
    assert_eq!(
        LocalNoOpSyncAdapter.push_batch(&batch).unwrap(),
        [] as [String; 0]
    );

    engine
        .db
        .execute(
            "UPDATE sync_outbox SET status = 'synced', updated_at_ms = 42 WHERE id = ?1",
            [&batch.events[0].id],
        )
        .unwrap();
    assert_eq!(engine.get_sync_summary().unwrap().last_sync_at_ms, Some(42));

    engine
        .db
        .execute_batch(
            "CREATE TRIGGER reject_outbox BEFORE INSERT ON sync_outbox
         BEGIN SELECT RAISE(ABORT, 'outbox rejected'); END;",
        )
        .unwrap();
    assert_eq!(
        engine
            .register_clip(source(at, BRAZIL_OFFSET))
            .unwrap_err()
            .code(),
        "DATABASE_ERROR"
    );
    assert_eq!(engine.get_sync_summary().unwrap().pending_upload_count, 0);
}

#[test]
fn serializes_wire_values_and_envelope_codes() {
    let payload =
        json!({"type": "customRange", "startMs": 2, "endMs": 4, "utcOffsetSeconds": -10800});
    let period: PeriodKind = serde_json::from_value(payload.clone()).unwrap();
    assert_eq!(serde_json::to_value(period).unwrap(), payload);
    assert_eq!(
        serde_json::to_value(AppSettings::default()).unwrap(),
        json!({
            "collaboratorId": "local-user", "collaboratorName": "Equipe",
            "defaultDurationSeconds": 3, "resolution": "fhd_1080p",
            "timestampFormat": "hm_colon", "timestampStyle": "center_clean",
            "showTimestampByDefault": true, "showCollaboratorTagByDefault": false,
            "muteAudioByDefault": false, "widgetPeriod": "hours48", "cloudSyncEnabled": false
        })
    );
    assert_eq!(CoreError::NotInitialized.code(), "NOT_INITIALIZED");
    assert_eq!(
        CoreError::InternalPanic("test".into()).code(),
        "INTERNAL_PANIC"
    );
    let err = serde_json::from_str::<PeriodKind>("{}").unwrap_err();
    assert_eq!(CoreError::from(err).code(), "INVALID_JSON");
}
