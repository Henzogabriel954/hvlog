use std::fs;
use std::path::PathBuf;

use chrono::{DateTime, Utc};
use rusqlite::{Connection, params};
use serde_json::{Value, json};
use uuid::Uuid;

use super::planner::period_bounds;
use super::sync::{CloudSyncAdapter, LocalNoOpSyncAdapter};
use super::*;

const BRAZIL_OFFSET: i32 = -10_800;

const V1_SCHEMA: &str = "
    CREATE TABLE clips (
        id TEXT PRIMARY KEY,
        collaborator_id TEXT NOT NULL,
        collaborator_name TEXT NOT NULL,
        file_path TEXT NOT NULL,
        thumbnail_path TEXT,
        recorded_at_ms INTEGER NOT NULL,
        utc_offset_seconds INTEGER NOT NULL,
        duration_ms INTEGER NOT NULL,
        trim_start_ms INTEGER NOT NULL,
        trim_end_ms INTEGER NOT NULL,
        width INTEGER NOT NULL,
        height INTEGER NOT NULL,
        is_landscape_normalized INTEGER NOT NULL,
        project_tag TEXT,
        sync_status TEXT NOT NULL,
        deleted_at_ms INTEGER,
        created_at_ms INTEGER NOT NULL,
        updated_at_ms INTEGER NOT NULL
    );
    CREATE INDEX clips_recorded_at_deleted ON clips (recorded_at_ms, deleted_at_ms);
    CREATE TABLE exports (
        id TEXT PRIMARY KEY,
        period_label TEXT NOT NULL,
        range_start_ms INTEGER NOT NULL,
        range_end_ms INTEGER NOT NULL,
        clip_count INTEGER NOT NULL,
        total_duration_ms INTEGER NOT NULL,
        output_path TEXT NOT NULL,
        media_store_uri TEXT,
        created_at_ms INTEGER NOT NULL
    );
    CREATE TABLE app_settings (id INTEGER PRIMARY KEY CHECK (id = 1), json TEXT NOT NULL);
    CREATE TABLE sync_outbox (
        id TEXT PRIMARY KEY,
        entity_type TEXT NOT NULL,
        entity_id TEXT NOT NULL,
        operation TEXT NOT NULL,
        payload_json TEXT NOT NULL,
        status TEXT NOT NULL,
        retry_count INTEGER NOT NULL,
        created_at_ms INTEGER NOT NULL,
        updated_at_ms INTEGER NOT NULL
    );
";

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
        project_id: None,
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

fn record(engine: &mut VlogEngine, request: RegisterClipRequest) -> ClipRecord {
    let clip = engine.register_clip(request).unwrap();
    engine.mark_clip_normalized(normalized(&clip.id)).unwrap()
}

fn range(start_ms: i64, end_ms: i64) -> PeriodKind {
    PeriodKind::CustomRange {
        start_ms,
        end_ms,
        utc_offset_seconds: BRAZIL_OFFSET,
    }
}

fn project_request(name: &str, duration_hours: i32, starts_at_ms: i64) -> CreateProjectRequest {
    CreateProjectRequest {
        name: name.into(),
        duration_hours,
        starts_at_ms,
        utc_offset_seconds: BRAZIL_OFFSET,
    }
}

fn project_period(project: &ProjectRecord) -> PeriodKind {
    PeriodKind::Project {
        project_id: project.id.clone(),
        utc_offset_seconds: project.utc_offset_seconds,
    }
}

fn clip_filter(period: PeriodKind) -> ListClipsFilter {
    ListClipsFilter {
        period,
        project_id: None,
        include_deleted: false,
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
fn migrates_populated_v1_database_without_rewriting_legacy_rows() {
    let scratch = ScratchDb::new();
    let path = scratch.file();
    let at = ms("2026-12-02T08:40:00-03:00");
    let old_settings = json!({
        "collaboratorId": "legacy-device", "collaboratorName": "Legacy Name",
        "defaultDurationSeconds": 17, "resolution": "hd_720p",
        "timestampFormat": "hm_dot", "timestampStyle": "pill_badge",
        "showTimestampByDefault": false, "showCollaboratorTagByDefault": true,
        "muteAudioByDefault": true, "widgetPeriod": "month", "cloudSyncEnabled": true,
    });
    let db = Connection::open(&path).unwrap();
    db.execute_batch(V1_SCHEMA).unwrap();
    db.pragma_update(None, "user_version", 1).unwrap();
    db.execute(
        "INSERT INTO app_settings VALUES (1, ?1)",
        [old_settings.to_string()],
    )
    .unwrap();
    db.execute(
        "INSERT INTO clips VALUES (
             'legacy-clip', 'legacy-device', 'Legacy Name', '/old.mp4', '/old.jpg',
             ?1, -10800, 3000, 500, 2000, 1920, 1080, 1, 'legacy tag', 'pending_upload',
             NULL, ?1, ?1
         )",
        [at],
    )
    .unwrap();
    db.execute(
        "INSERT INTO exports VALUES (
             'legacy-export', 'Legacy period', ?1, ?1, 1, 1500, '/export.mp4', 'content://1', ?1
         )",
        [at],
    )
    .unwrap();
    db.execute(
        "INSERT INTO sync_outbox VALUES (
             'legacy-event', 'clip', 'legacy-clip', 'normalize', '{}', 'pending_upload', 3, ?1, ?1
         )",
        [at],
    )
    .unwrap();
    drop(db);

    let mut engine = VlogEngine::open(&path, "different-device").unwrap();
    let version: i32 = engine
        .db
        .pragma_query_value(None, "user_version", |r| r.get(0))
        .unwrap();
    assert_eq!(version, 2);
    let mut expected_settings = old_settings.clone();
    expected_settings["collaboratorFirstName"] = json!("");
    expected_settings["collaboratorLastName"] = json!("");
    expected_settings["profileCompleted"] = json!(false);
    expected_settings["activeProjectId"] = Value::Null;
    assert_eq!(
        serde_json::to_value(engine.get_settings().unwrap()).unwrap(),
        expected_settings
    );
    let clips = engine.list_clips(&clip_filter(range(at, at))).unwrap();
    assert_eq!(clips.len(), 1);
    assert_eq!(clips[0].id, "legacy-clip");
    assert_eq!(clips[0].project_id, None);
    assert_eq!(clips[0].project_tag.as_deref(), Some("legacy tag"));
    assert_eq!(clips[0].effective_duration_ms(), 1500);
    let exports = engine.list_exports(5).unwrap();
    assert_eq!(exports.len(), 1);
    assert_eq!(exports[0].id, "legacy-export");
    assert_eq!(exports[0].project_id, None);
    assert_eq!(exports[0].output_path, "/export.mp4");
    let outbox = engine.build_sync_batch_manifest(10).unwrap();
    assert_eq!(outbox.events.len(), 1);
    assert_eq!(outbox.events[0].id, "legacy-event");
    assert_eq!(outbox.events[0].retry_count, 3);
    assert_eq!(engine.list_projects().unwrap(), []);
    for index in ["projects_created_deleted", "clips_project_recorded_deleted"] {
        let exists: bool = engine
            .db
            .query_row(
                "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type = 'index' AND name = ?1)",
                [index],
                |row| row.get(0),
            )
            .unwrap();
        assert!(exists);
    }
    let project = engine
        .create_project(&project_request("New", 24, at))
        .unwrap();
    drop(engine);
    let engine = VlogEngine::open(&path, "device").unwrap();
    assert_eq!(engine.list_projects().unwrap(), [project]);
    assert_eq!(
        engine.list_clips(&clip_filter(range(at, at))).unwrap(),
        clips
    );
}

#[test]
fn rolls_back_v1_schema_changes_if_the_migration_fails() {
    let scratch = ScratchDb::new();
    let path = scratch.file();
    let db = Connection::open(&path).unwrap();
    db.execute_batch(V1_SCHEMA).unwrap();
    db.pragma_update(None, "user_version", 1).unwrap();
    db.execute("DROP TABLE exports", []).unwrap();

    assert!(matches!(
        VlogEngine::open(&path, "device"),
        Err(CoreError::Database(_))
    ));
    let version: i32 = db
        .pragma_query_value(None, "user_version", |row| row.get(0))
        .unwrap();
    assert_eq!(version, 1);
    let project_schema_exists: bool = db
        .query_row(
            "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE name IN (
             'projects', 'projects_created_deleted', 'clips_project_recorded_deleted'
         ))",
            [],
            |row| row.get(0),
        )
        .unwrap();
    assert!(!project_schema_exists);
    let project_id_exists: bool = db
        .query_row(
            "SELECT EXISTS(SELECT 1 FROM pragma_table_info('clips') WHERE name = 'project_id')",
            [],
            |row| row.get(0),
        )
        .unwrap();
    assert!(!project_id_exists);
}

#[test]
fn creates_activates_and_deletes_projects_with_newest_first_fallback() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let at = ms("2026-12-02T08:40:00-03:00");
    for request in [
        project_request(" \t ", 24, at),
        project_request("Short", 0, at),
        project_request("Long", 8761, at),
        project_request("Overflow", 1, i64::MAX),
    ] {
        assert_eq!(
            engine.create_project(&request).unwrap_err().code(),
            "INVALID_ARGUMENT"
        );
    }
    let first = engine
        .create_project(&project_request("  First  ", 1, at))
        .unwrap();
    assert_eq!(first.name, "First");
    assert_eq!(first.ends_at_ms, at + 3_600_000);
    assert!(first.is_active);
    assert_eq!(engine.build_sync_batch_manifest(10).unwrap().events, []);

    let settings = AppSettings {
        collaborator_first_name: "Henzo".into(),
        collaborator_last_name: "Gabriel".into(),
        profile_completed: true,
        cloud_sync_enabled: true,
        ..engine.get_settings().unwrap()
    };
    engine.update_settings(settings).unwrap();
    let second = engine
        .create_project(&project_request("Second", 8760, at))
        .unwrap();
    let third = engine
        .create_project(&project_request("Third", 48, at))
        .unwrap();
    let projects = engine.list_projects().unwrap();
    assert_eq!(
        projects
            .iter()
            .map(|project| (project.id.as_str(), project.is_active))
            .collect::<Vec<_>>(),
        [
            (third.id.as_str(), true),
            (second.id.as_str(), false),
            (first.id.as_str(), false)
        ],
    );
    let events = engine.build_sync_batch_manifest(10).unwrap().events;
    assert_eq!(events.len(), 2);
    assert_eq!(events[0].entity_type, "project");
    assert_eq!(events[0].entity_id, second.id);
    assert_eq!(events[0].operation, "create");
    let payload: Value = serde_json::from_str(&events[0].payload_json).unwrap();
    assert_eq!(
        payload["project"],
        serde_json::to_value(second.clone()).unwrap()
    );
    assert_eq!(engine.set_active_project(&first.id).unwrap(), first);

    assert!(engine.delete_project(&first.id).unwrap().deleted);
    assert!(!engine.delete_project(&first.id).unwrap().deleted);
    assert_eq!(
        engine.set_active_project(&first.id).unwrap_err().code(),
        "NOT_FOUND"
    );
    assert_eq!(
        engine.get_settings().unwrap().active_project_id.as_deref(),
        Some(third.id.as_str())
    );
    assert!(engine.delete_project(&second.id).unwrap().deleted);
    assert_eq!(
        engine.get_settings().unwrap().active_project_id.as_deref(),
        Some(third.id.as_str())
    );
    assert!(engine.delete_project(&third.id).unwrap().deleted);
    let settings = engine.get_settings().unwrap();
    assert_eq!(settings.active_project_id, None);
    assert_eq!(settings.collaborator_first_name, "Henzo");
    assert_eq!(settings.collaborator_last_name, "Gabriel");
    assert!(settings.profile_completed);
    assert_eq!(engine.list_projects().unwrap(), []);

    engine
        .db
        .execute_batch(
            "CREATE TRIGGER reject_project_outbox BEFORE INSERT ON sync_outbox
         BEGIN SELECT RAISE(ABORT, 'outbox rejected'); END;",
        )
        .unwrap();
    assert_eq!(
        engine
            .create_project(&project_request("Rollback", 24, at))
            .unwrap_err()
            .code(),
        "DATABASE_ERROR",
    );
    assert_eq!(engine.get_settings().unwrap(), settings);
    assert_eq!(engine.list_projects().unwrap(), []);
}

#[test]
fn updates_project_metadata_and_tags_with_live_clip_stats() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let at = ms("2026-12-02T08:40:00-03:00");
    let project = engine
        .create_project(&project_request("Original", 24, at))
        .unwrap();
    let clip = record(&mut engine, source(at, BRAZIL_OFFSET));
    let deleted_clip = record(&mut engine, source(at + 1, BRAZIL_OFFSET));
    engine.delete_clip(&deleted_clip.id).unwrap();
    let pending_clip = engine.register_clip(source(at + 2, BRAZIL_OFFSET)).unwrap();
    let other_project = engine
        .create_project(&project_request("Other", 24, at))
        .unwrap();
    let other_clip = record(&mut engine, source(at, BRAZIL_OFFSET));
    let request = UpdateProjectRequest {
        project_id: project.id.clone(),
        name: "  Renamed  ".into(),
        duration_hours: 720,
    };

    let updated = engine.update_project(&request).unwrap();

    assert_eq!(updated.name, "Renamed");
    assert_eq!(updated.duration_hours, 720);
    assert_eq!(updated.starts_at_ms, project.starts_at_ms);
    assert_eq!(updated.ends_at_ms, project.starts_at_ms + 720 * 3_600_000);
    assert_eq!(updated.utc_offset_seconds, project.utc_offset_seconds);
    assert_eq!(updated.created_at_ms, project.created_at_ms);
    assert!(!updated.is_active);
    assert_eq!(updated.clip_count, 1);
    assert_eq!(updated.total_duration_ms, clip.trim_end_ms - clip.trim_start_ms);
    assert_eq!(updated.latest_thumbnail_path, clip.thumbnail_path);
    assert_eq!(engine.list_projects().unwrap()[1], updated);
    assert_eq!(
        engine.get_settings().unwrap().active_project_id,
        Some(other_project.id)
    );
    assert_eq!(engine.build_sync_batch_manifest(10).unwrap().events, []);

    for (original, renamed) in [
        (clip, true),
        (pending_clip, true),
        (deleted_clip, false),
        (other_clip, false),
    ] {
        let (tag, updated_at_ms): (Option<String>, i64) = engine
            .db
            .query_row(
                "SELECT project_tag, updated_at_ms FROM clips WHERE id = ?1",
                [&original.id],
                |row| Ok((row.get(0)?, row.get(1)?)),
            )
            .unwrap();
        if renamed {
            assert_eq!(tag.as_deref(), Some("Renamed"));
            assert_eq!(updated_at_ms, updated.updated_at_ms);
        } else {
            assert_eq!(tag, original.project_tag);
        }
    }
}

#[test]
fn rejects_invalid_project_updates_and_missing_or_deleted_projects() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let at = ms("2026-12-02T08:40:00-03:00");
    let project = engine
        .create_project(&project_request("Original", 24, at))
        .unwrap();
    for (name, duration_hours) in [(" \t ", 24), ("Short", 0), ("Long", 8761)] {
        let request = UpdateProjectRequest {
            project_id: project.id.clone(),
            name: name.into(),
            duration_hours,
        };
        assert_eq!(
            engine.update_project(&request).unwrap_err().code(),
            "INVALID_ARGUMENT"
        );
    }
    assert_eq!(engine.list_projects().unwrap(), std::slice::from_ref(&project));
    engine.delete_project(&project.id).unwrap();
    for project_id in ["missing".into(), project.id] {
        let request = UpdateProjectRequest {
            project_id,
            name: "Renamed".into(),
            duration_hours: 720,
        };
        assert_eq!(engine.update_project(&request).unwrap_err().code(), "NOT_FOUND");
    }
    assert_eq!(engine.list_projects().unwrap(), []);
}

#[test]
fn rejects_project_updates_with_an_unrepresentable_end() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let project = engine
        .create_project(&CreateProjectRequest {
            name: "Near the limit".into(),
            duration_hours: 1,
            starts_at_ms: DateTime::<Utc>::MAX_UTC.timestamp_millis() - 3_600_000,
            utc_offset_seconds: 0,
        })
        .unwrap();
    let request = UpdateProjectRequest {
        project_id: project.id.clone(),
        name: "Renamed".into(),
        duration_hours: 2,
    };

    assert_eq!(
        engine.update_project(&request).unwrap_err().code(),
        "INVALID_ARGUMENT"
    );
    assert_eq!(engine.list_projects().unwrap(), [project]);
}

#[test]
fn enqueues_cloud_project_updates_and_rolls_back_when_enqueue_fails() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let at = ms("2026-12-02T08:40:00-03:00");
    let project = engine
        .create_project(&project_request("Original", 24, at))
        .unwrap();
    let clip = record(&mut engine, source(at, BRAZIL_OFFSET));
    let original = engine.list_projects().unwrap().remove(0);
    engine
        .update_settings(AppSettings {
            cloud_sync_enabled: true,
            ..engine.get_settings().unwrap()
        })
        .unwrap();
    engine
        .db
        .execute_batch(
            "CREATE TRIGGER reject_project_update BEFORE INSERT ON sync_outbox
             BEGIN SELECT RAISE(ABORT, 'outbox rejected'); END;",
        )
        .unwrap();
    let request: UpdateProjectRequest = serde_json::from_value(json!({
        "projectId": project.id,
        "name": "Renamed",
        "durationHours": 720
    }))
    .unwrap();

    assert_eq!(
        engine.update_project(&request).unwrap_err().code(),
        "DATABASE_ERROR"
    );
    assert_eq!(engine.list_projects().unwrap(), [original]);
    assert_eq!(
        engine.list_clips(&clip_filter(project_period(&project))).unwrap(),
        [clip]
    );
    assert_eq!(engine.build_sync_batch_manifest(10).unwrap().events, []);

    engine.db.execute("DROP TRIGGER reject_project_update", []).unwrap();
    let updated = engine.update_project(&request).unwrap();
    let events = engine.build_sync_batch_manifest(10).unwrap().events;
    assert_eq!(events.len(), 1);
    assert_eq!(events[0].entity_type, "project");
    assert_eq!(events[0].entity_id, updated.id);
    assert_eq!(events[0].operation, "update");
    let payload: Value = serde_json::from_str(&events[0].payload_json).unwrap();
    assert_eq!(payload, json!({ "project": updated }));
}

#[test]
fn project_period_and_project_filter_use_membership_and_chronological_order() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let at = ms("2026-12-02T08:40:00-03:00");
    let first = engine
        .create_project(&project_request("First", 1, at))
        .unwrap();
    let second = engine
        .create_project(&project_request("Second", 1, at))
        .unwrap();
    let implicit = record(
        &mut engine,
        RegisterClipRequest {
            project_tag: None,
            ..source(at, BRAZIL_OFFSET)
        },
    );
    assert_eq!(implicit.project_id.as_deref(), Some(second.id.as_str()));
    assert_eq!(implicit.project_tag.as_deref(), Some("Second"));
    let later = record(
        &mut engine,
        RegisterClipRequest {
            project_id: Some(first.id.clone()),
            project_tag: None,
            ..source(at + 3_600_001, BRAZIL_OFFSET)
        },
    );
    let earlier = record(
        &mut engine,
        RegisterClipRequest {
            project_id: Some(first.id.clone()),
            ..source(at - 1, BRAZIL_OFFSET)
        },
    );
    assert_eq!(later.project_tag.as_deref(), Some("First"));
    assert_eq!(earlier.project_tag.as_deref(), Some("team"));
    let mut filter = clip_filter(project_period(&first));
    assert_eq!(
        engine.list_clips(&filter).unwrap(),
        [earlier.clone(), later.clone()]
    );
    filter.project_id = Some(second.id.clone());
    assert_eq!(engine.list_clips(&filter).unwrap(), []);
    filter.period = range(at - 1, at);
    filter.project_id = Some(first.id.clone());
    assert_eq!(
        engine.list_clips(&filter).unwrap(),
        std::slice::from_ref(&earlier)
    );

    let project_wire = json!({
        "type": "project", "projectId": first.id, "utcOffsetSeconds": BRAZIL_OFFSET,
    });
    assert_eq!(
        serde_json::to_value(project_period(&first)).unwrap(),
        project_wire
    );
    let mut render: RenderPlanRequest =
        serde_json::from_value(json!({"period": project_wire})).unwrap();
    let plan = engine.build_render_plan(&render).unwrap();
    assert_eq!(plan.segments[0].clip_id, earlier.id);
    assert_eq!(plan.segments[1].clip_id, later.id);
    assert_eq!(plan.total_duration_ms, 5400);
    render.ordered_clip_ids = Some(vec![later.id.clone(), earlier.id.clone()]);
    assert_eq!(
        engine.build_render_plan(&render).unwrap().segments[0].clip_id,
        later.id
    );
    render.project_id = Some(second.id);
    assert_eq!(engine.build_render_plan(&render).unwrap().segments, []);

    engine.delete_project(&first.id).unwrap();
    assert_eq!(
        engine.build_render_plan(&render).unwrap_err().code(),
        "NOT_FOUND"
    );
    assert_eq!(
        engine
            .list_clips(&clip_filter(project_period(&first)))
            .unwrap_err()
            .code(),
        "NOT_FOUND",
    );
    assert_eq!(
        engine
            .register_clip(RegisterClipRequest {
                project_id: Some(first.id),
                ..source(at, BRAZIL_OFFSET)
            })
            .unwrap_err()
            .code(),
        "NOT_FOUND",
    );
    assert_eq!(engine.list_clips(&filter).unwrap(), [earlier]);
}

#[test]
fn stale_pending_clips_are_tombstoned_and_only_normalized_live_clips_are_visible() {
    let scratch = ScratchDb::new();
    let path = scratch.file();
    let mut engine = VlogEngine::open(&path, "device").unwrap();
    let at = ms("2026-12-02T08:40:00-03:00");
    let project = engine
        .create_project(&project_request("On location", 24, at))
        .unwrap();
    let live = record(&mut engine, source(at, BRAZIL_OFFSET));
    engine.update_clip_trim(&trim(&live.id, 100, 1300)).unwrap();
    let deleted = record(&mut engine, source(at + 1000, BRAZIL_OFFSET));
    engine.delete_clip(&deleted.id).unwrap();
    let stale = engine
        .register_clip(source(at + 2000, BRAZIL_OFFSET))
        .unwrap();
    let pending = engine
        .register_clip(source(at + 3000, BRAZIL_OFFSET))
        .unwrap();
    engine
        .db
        .execute(
            "UPDATE clips SET created_at_ms = ?1 WHERE id = ?2",
            params![Utc::now().timestamp_millis() - 601_000, stale.id],
        )
        .unwrap();
    drop(engine);
    let mut engine = VlogEngine::open(&path, "device").unwrap();
    let visibility = |id: &str| {
        engine
            .db
            .query_row(
                "SELECT deleted_at_ms FROM clips WHERE id = ?1",
                [id],
                |row| row.get::<_, Option<i64>>(0),
            )
            .unwrap()
    };
    assert!(visibility(&stale.id).is_some());
    assert!(visibility(&deleted.id).is_some());
    assert_eq!(visibility(&pending.id), None);
    assert_eq!(visibility(&live.id), None);
    let filter = ListClipsFilter {
        include_deleted: true,
        ..clip_filter(range(at, at + 3000))
    };
    let clips = engine.list_clips(&filter).unwrap();
    assert_eq!(clips.len(), 1);
    assert_eq!(clips[0].id, live.id);
    let render: RenderPlanRequest =
        serde_json::from_value(json!({"period": filter.period})).unwrap();
    let plan = engine.build_render_plan(&render).unwrap();
    assert_eq!(plan.segments.len(), 1);
    assert_eq!(plan.total_duration_ms, 1200);
    let ring = engine.get_24h_ring(at, BRAZIL_OFFSET).unwrap();
    assert_eq!((ring.total_clips, ring.total_duration_ms), (1, 1200));
    assert_eq!(engine.get_sync_summary().unwrap().local_only_count, 1);
    let projects = engine.list_projects().unwrap();
    assert_eq!(
        (projects[0].clip_count, projects[0].total_duration_ms),
        (1, 1200)
    );
    assert_eq!(projects[0].latest_thumbnail_path, live.thumbnail_path);
    let widget = engine
        .get_widget_snapshot(at + 3000, BRAZIL_OFFSET)
        .unwrap();
    assert_eq!((widget.clip_count, widget.total_duration_ms), (1, 1200));
    assert_eq!(
        widget.active_project_id.as_deref(),
        Some(project.id.as_str())
    );
    assert_eq!(widget.project_ends_at_ms, Some(project.ends_at_ms));
    assert_eq!(widget.period_label, "On location");
    assert_eq!(widget.last_clip_time_label.as_deref(), Some("08:40"));
    assert_eq!(widget.latest_thumbnail_path, live.thumbnail_path);

    assert_eq!(
        engine
            .mark_clip_normalized(normalized(&stale.id))
            .unwrap_err()
            .code(),
        "NOT_FOUND"
    );
    engine.delete_project(&project.id).unwrap();
    engine
        .update_settings(AppSettings {
            widget_period: WidgetPeriod::Hours24,
            active_project_id: Some(project.id),
            ..engine.get_settings().unwrap()
        })
        .unwrap();
    let widget = engine
        .get_widget_snapshot(at + 3000, BRAZIL_OFFSET)
        .unwrap();
    assert_eq!(widget.period_label, "Últimas 24h");
    assert_eq!(widget.active_project_id, None);
    assert_eq!(widget.project_ends_at_ms, None);
    assert_eq!((widget.clip_count, widget.total_duration_ms), (1, 1200));
    let unassigned = engine.register_clip(source(at, BRAZIL_OFFSET)).unwrap();
    assert_eq!(unassigned.project_id, None);
}

#[test]
fn persists_settings_clips_and_tombstones() {
    let scratch = ScratchDb::new();
    let path = scratch.file();
    let recorded_at_ms = ms("2026-12-02T08:40:00-03:00");
    let mut engine = VlogEngine::open(&path, "device-1").unwrap();

    assert_eq!(engine.db_version(), 2);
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
    assert_eq!(pragma_int("user_version"), 2);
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
    let filter = ListClipsFilter {
        period: range(recorded_at_ms, recorded_at_ms),
        project_id: None,
        include_deleted: true,
    };
    assert_eq!(engine.list_clips(&filter).unwrap(), []);
    let tombstone: Option<i64> = engine
        .db
        .query_row(
            "SELECT deleted_at_ms FROM clips WHERE id = ?1",
            [&clip.id],
            |row| row.get(0),
        )
        .unwrap();
    assert!(tombstone.is_some());
}

#[test]
fn persists_exports_newest_first_and_honors_the_limit() {
    let scratch = ScratchDb::new();
    let path = scratch.file();
    let recorded_at_ms = ms("2026-12-02T08:40:00-03:00");
    let mut engine = VlogEngine::open(&path, "device").unwrap();
    let project = engine
        .create_project(&project_request("Export", 24, recorded_at_ms))
        .unwrap();
    let request = RecordExportRequest {
        period_label: "Últimas 24h".into(),
        project_id: Some(project.id.clone()),
        range_start_ms: recorded_at_ms,
        range_end_ms: recorded_at_ms,
        clip_count: 1,
        total_duration_ms: 1500,
        output_path: "/exports/movie.mp4".into(),
        media_store_uri: Some("content://media/video/1".into()),
    };
    let older = engine.record_export(request.clone()).unwrap();
    let latest = engine.record_export(request).unwrap();
    assert_eq!(latest.project_id, Some(project.id));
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
    db.pragma_update(None, "user_version", 3).unwrap();
    let result = VlogEngine::open(&path, "device");
    assert!(matches!(result, Err(CoreError::DatabaseData(_))));
    let version: i32 = db
        .pragma_query_value(None, "user_version", |row| row.get(0))
        .unwrap();
    assert_eq!(version, 3);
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
            record(&mut engine, source(instant, BRAZIL_OFFSET));
        }
        assert_eq!(period_bounds(&period).unwrap(), (start, end));
        let list = engine
            .list_clips(&ListClipsFilter {
                period,
                project_id: None,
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
        period_bounds(&leap_month).unwrap(),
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
            period_bounds(&invalid).unwrap_err().code(),
            "INVALID_ARGUMENT"
        );
    }
}

#[test]
fn renders_using_explicit_order_clip_local_days_and_clamped_batch_trim() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let recorded = ms("2026-12-02T08:40:00-03:00");
    let first = record(&mut engine, source(recorded, BRAZIL_OFFSET));
    engine
        .update_clip_trim(&trim(&first.id, 700, 2000))
        .unwrap();
    let travel = record(&mut engine, source(recorded + 60_000, 46_800));
    let same_day = record(&mut engine, source(recorded + 120_000, BRAZIL_OFFSET));
    let excluded = record(&mut engine, source(recorded + 180_000, 0));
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
        compute_landscape_crop(1920, 1080, 0).unwrap()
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
    assert_eq!(plan.total_duration_ms, 6700);
    assert_eq!(plan.segments[0].collaborator_badge, None);

    request.show_date_on_day_change = false;
    let plan = engine.build_render_plan(&request).unwrap();
    assert_eq!(plan.segments[0].timestamp_text, "08:42");

    request.resolution = ResolutionPreset::Fhd1080p;
    request.timestamp_format = TimestampFormat::DateAndTime;
    let plan = engine.build_render_plan(&request).unwrap();
    assert_eq!((plan.output_width, plan.output_height), (1920, 1080));
    assert_eq!(plan.segments[2].timestamp_text, "02/12 · 08:40");

    request.resolution = ResolutionPreset::Qhd1440p;
    let plan = engine.build_render_plan(&request).unwrap();
    assert_eq!((plan.output_width, plan.output_height), (2560, 1440));

    request.resolution = ResolutionPreset::Uhd4k;
    let plan = engine.build_render_plan(&request).unwrap();
    assert_eq!((plan.output_width, plan.output_height), (3840, 2160));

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
    let first = record(&mut engine, source(midnight, BRAZIL_OFFSET));
    engine
        .update_clip_trim(&trim(&first.id, 1000, 2500))
        .unwrap();
    record(&mut engine, source(midnight + 86_399_999, 0));
    let deleted = record(&mut engine, source(anchor, BRAZIL_OFFSET));
    engine.delete_clip(&deleted.id).unwrap();
    record(&mut engine, source(midnight - 1, BRAZIL_OFFSET));
    record(&mut engine, source(midnight + 86_400_000, BRAZIL_OFFSET));

    let ring = engine.get_24h_ring(anchor, BRAZIL_OFFSET).unwrap();
    assert_eq!(ring.date_label, "02/12");
    assert_eq!(ring.total_clips, 2);
    assert_eq!(ring.total_duration_ms, 4200);
    assert_eq!(
        ring.buckets
            .iter()
            .map(|bucket| bucket.hour)
            .collect::<Vec<_>>(),
        (0..24).collect::<Vec<_>>()
    );
    assert_eq!(ring.buckets[0].clip_count, 1);
    assert_eq!(ring.buckets[0].total_duration_ms, 1500);
    assert_eq!(ring.buckets[2].total_duration_ms, 2700);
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
    record(&mut engine, source(now - 60_000, 3600));
    record(&mut engine, source(now - 27 * 3_600_000, BRAZIL_OFFSET));
    record(&mut engine, source(now - 60 * 3_600_000, BRAZIL_OFFSET));
    let deleted = record(&mut engine, source(now, BRAZIL_OFFSET));
    engine.delete_clip(&deleted.id).unwrap();

    for (period, expected_label, count, duration) in [
        (WidgetPeriod::Hours24, "Últimas 24h", 1, 2700),
        (WidgetPeriod::Hours48, "Últimas 48h", 2, 5400),
        (WidgetPeriod::Month, "Mês · 12/2026", 3, 8100),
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
        assert_eq!(widget.active_project_id, None);
        assert_eq!(widget.project_ends_at_ms, None);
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

#[cfg(all(unix, not(target_os = "android")))]
#[test]
fn widget_month_resolves_each_boundary_using_device_dst_rules() {
    const ZONE: &str = "EST5EDT,M3.2.0,M11.1.0";
    // Keep the timezone override in a child process to isolate the other tests.
    if std::env::var("TZ").as_deref() != Ok(ZONE) {
        let result = std::process::Command::new(std::env::current_exe().unwrap())
            .args([
                "--exact",
                "tests::widget_month_resolves_each_boundary_using_device_dst_rules",
            ])
            .env("TZ", ZONE)
            .output()
            .unwrap();
        assert!(
            result.status.success(),
            "{}\n{}",
            String::from_utf8_lossy(&result.stdout),
            String::from_utf8_lossy(&result.stderr),
        );
        return;
    }

    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    engine
        .update_settings(AppSettings {
            widget_period: WidgetPeriod::Month,
            ..engine.get_settings().unwrap()
        })
        .unwrap();
    for (instant, hours) in [
        ("2026-03-01T04:59:59.999Z", -5),
        ("2026-03-01T05:00:00.000Z", -5),
        ("2026-04-01T03:59:59.999Z", -4),
        ("2026-04-01T04:00:00.000Z", -4),
    ] {
        record(&mut engine, source(ms(instant), hours * 3600));
    }
    let widget = engine
        .get_widget_snapshot(ms("2026-03-24T12:00:00Z"), -14_400)
        .unwrap();
    assert_eq!(widget.period_label, "Mês · 03/2026");
    assert_eq!((widget.clip_count, widget.total_duration_ms), (2, 5400));
    assert_eq!(widget.last_clip_time_label.as_deref(), Some("23:59"));
}

#[test]
fn sync_counts_active_clips_and_manifests_record_each_enabled_mutation() {
    let mut engine = VlogEngine::open(":memory:", "device").unwrap();
    let at = ms("2026-12-04T14:00:00-03:00");
    record(&mut engine, source(at, BRAZIL_OFFSET));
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
            "collaboratorFirstName": "", "collaboratorLastName": "",
            "profileCompleted": false, "activeProjectId": null,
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

    for (preset, wire, dims) in [
        (ResolutionPreset::Hd720p, "hd_720p", (1280, 720)),
        (ResolutionPreset::Fhd1080p, "fhd_1080p", (1920, 1080)),
        (ResolutionPreset::Qhd1440p, "qhd_1440p", (2560, 1440)),
        (ResolutionPreset::Uhd4k, "uhd_4k", (3840, 2160)),
    ] {
        assert_eq!(preset.dimensions(), dims);
        assert_eq!(serde_json::to_value(preset).unwrap(), json!(wire));
        assert_eq!(
            serde_json::from_value::<ResolutionPreset>(json!(wire)).unwrap(),
            preset
        );
    }
}
