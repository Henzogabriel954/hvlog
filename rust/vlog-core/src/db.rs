use std::path::Path;
use std::time::Duration;

use chrono::Utc;
use rusqlite::{Connection, OptionalExtension, Row, params};
use serde_json::json;
use uuid::Uuid;

use crate::planner::{local_datetime, period_bounds};
use crate::{
    AppSettings, ClipRecord, CoreError, DeleteClipResult, ExportRecord, ListClipsFilter,
    MarkNormalizedRequest, RecordExportRequest, RegisterClipRequest, SyncStatus,
    UpdateClipTrimRequest, compute_landscape_crop,
};

const DB_VERSION: i32 = 1;
const SCHEMA: &str = "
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

const CLIP_COLUMNS: &str = "
    id, collaborator_id, collaborator_name, file_path, thumbnail_path, recorded_at_ms,
    utc_offset_seconds, duration_ms, trim_start_ms, trim_end_ms, width, height,
    is_landscape_normalized, project_tag, sync_status, created_at_ms, updated_at_ms
";

pub struct VlogEngine {
    pub(crate) db: Connection,
}

impl VlogEngine {
    /// Opens or creates a database and migrates it to the supported schema.
    ///
    /// # Errors
    ///
    /// Returns an error for an empty path, unsupported schema version, or SQLite failure.
    pub fn open(path: impl AsRef<Path>, device_id: &str) -> Result<Self, CoreError> {
        if path.as_ref().as_os_str().is_empty() {
            return Err(CoreError::InvalidArgument(
                "database path cannot be empty".into(),
            ));
        }
        let mut db = Connection::open(path)?;
        db.busy_timeout(Duration::from_secs(5))?;
        db.pragma_update(None, "journal_mode", "WAL")?;
        db.pragma_update(None, "foreign_keys", true)?;
        let tx = db.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        let version: i32 = tx.pragma_query_value(None, "user_version", |row| row.get(0))?;
        match version {
            0 => {
                tx.execute_batch(SCHEMA)?;
                tx.pragma_update(None, "user_version", DB_VERSION)?;
            }
            DB_VERSION => {}
            _ => {
                return Err(CoreError::DatabaseData(format!(
                    "unsupported schema version {version} (expected {DB_VERSION})"
                )));
            }
        }

        let mut defaults = AppSettings::default();
        if !device_id.trim().is_empty() {
            defaults.collaborator_id = device_id.into();
        }
        tx.execute(
            "INSERT INTO app_settings (id, json) VALUES (1, ?1) ON CONFLICT(id) DO NOTHING",
            [serde_json::to_string(&defaults)?],
        )?;
        tx.commit()?;
        Ok(Self { db })
    }

    #[must_use]
    pub const fn db_version(&self) -> i32 {
        DB_VERSION
    }

    /// Returns the persisted settings.
    ///
    /// # Errors
    ///
    /// Returns an error if SQLite fails or the stored settings cannot be decoded.
    pub fn get_settings(&self) -> Result<AppSettings, CoreError> {
        read_settings(&self.db)
    }

    /// Persists and returns the supplied settings.
    ///
    /// # Errors
    ///
    /// Returns an error for invalid settings or a persistence failure.
    pub fn update_settings(&self, settings: AppSettings) -> Result<AppSettings, CoreError> {
        require_text("collaboratorId", &settings.collaborator_id)?;
        require_text("collaboratorName", &settings.collaborator_name)?;
        if settings.default_duration_seconds <= 0 {
            return Err(CoreError::InvalidArgument(
                "defaultDurationSeconds must be positive".into(),
            ));
        }
        self.db.execute(
            "UPDATE app_settings SET json = ?1 WHERE id = 1",
            [serde_json::to_string(&settings)?],
        )?;
        Ok(settings)
    }

    /// Registers a source clip with an initial full-length trim.
    ///
    /// # Errors
    ///
    /// Returns an error for invalid source metadata or a persistence failure.
    pub fn register_clip(&mut self, request: RegisterClipRequest) -> Result<ClipRecord, CoreError> {
        require_text("filePath", &request.file_path)?;
        require_duration(request.duration_ms)?;
        local_datetime(request.recorded_at_ms, request.utc_offset_seconds)?;
        let crop = compute_landscape_crop(
            request.source_width,
            request.source_height,
            request.source_rotation_deg,
        )?;

        let tx = self
            .db
            .transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        let settings = read_settings(&tx)?;
        let now = Utc::now().timestamp_millis();
        let clip = ClipRecord {
            id: Uuid::new_v4().to_string(),
            collaborator_id: settings.collaborator_id,
            collaborator_name: settings.collaborator_name,
            file_path: request.file_path,
            thumbnail_path: None,
            recorded_at_ms: request.recorded_at_ms,
            utc_offset_seconds: request.utc_offset_seconds,
            duration_ms: request.duration_ms,
            trim_start_ms: 0,
            trim_end_ms: request.duration_ms,
            width: crop.upright_width,
            height: crop.upright_height,
            is_landscape_normalized: false,
            project_tag: request.project_tag,
            sync_status: mutation_status(settings.cloud_sync_enabled),
            created_at_ms: now,
            updated_at_ms: now,
        };

        tx.execute(
            &format!(
                "INSERT INTO clips ({CLIP_COLUMNS}) VALUES (
                    ?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17
                )"
            ),
            params![
                clip.id,
                clip.collaborator_id,
                clip.collaborator_name,
                clip.file_path,
                clip.thumbnail_path,
                clip.recorded_at_ms,
                clip.utc_offset_seconds,
                clip.duration_ms,
                clip.trim_start_ms,
                clip.trim_end_ms,
                clip.width,
                clip.height,
                clip.is_landscape_normalized,
                clip.project_tag,
                status_name(clip.sync_status),
                clip.created_at_ms,
                clip.updated_at_ms,
            ],
        )?;
        enqueue(&tx, &clip, "register", None)?;
        tx.commit()?;
        Ok(clip)
    }

    /// Replaces source metadata with the normalized output metadata.
    ///
    /// # Errors
    ///
    /// Returns an error for an invalid output, a missing active clip, or a persistence failure.
    pub fn mark_clip_normalized(
        &mut self,
        request: MarkNormalizedRequest,
    ) -> Result<ClipRecord, CoreError> {
        require_text("normalizedFilePath", &request.normalized_file_path)?;
        require_duration(request.duration_ms)?;
        compute_landscape_crop(request.width, request.height, 0)?;

        let tx = self
            .db
            .transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        let (mut clip, _) = find_clip(&tx, &request.clip_id, false)?;
        if clip.trim_start_ms == 0 && clip.trim_end_ms == clip.duration_ms {
            clip.trim_end_ms = request.duration_ms;
        } else {
            clip.trim_end_ms = clip.trim_end_ms.min(request.duration_ms);
            clip.trim_start_ms = clip.trim_start_ms.min(clip.trim_end_ms - 1);
        }
        clip.file_path = request.normalized_file_path;
        clip.thumbnail_path = request.thumbnail_path;
        clip.duration_ms = request.duration_ms;
        clip.width = request.width;
        clip.height = request.height;
        clip.is_landscape_normalized = true;
        let clip = update_clip(&tx, clip, "normalize", None)?;
        tx.commit()?;
        Ok(clip)
    }

    /// Returns clips in the inclusive period ordered by recording time and ID.
    ///
    /// # Errors
    ///
    /// Returns an error for an invalid period or a database failure.
    pub fn list_clips(&self, filter: &ListClipsFilter) -> Result<Vec<ClipRecord>, CoreError> {
        let (start, end) = period_bounds(filter.period)?;
        self.clips_between(start, end, filter.include_deleted)
    }

    pub(crate) fn clips_between(
        &self,
        start: i64,
        end: i64,
        include_deleted: bool,
    ) -> Result<Vec<ClipRecord>, CoreError> {
        let mut stmt = self.db.prepare_cached(&format!(
            "SELECT {CLIP_COLUMNS} FROM clips
             WHERE recorded_at_ms BETWEEN ?1 AND ?2 AND (?3 OR deleted_at_ms IS NULL)
             ORDER BY recorded_at_ms, id"
        ))?;
        let clips = stmt.query_map(params![start, end, include_deleted], read_clip)?;
        Ok(clips.collect::<Result<_, _>>()?)
    }

    /// Sets a nonempty trim within the clip duration.
    ///
    /// # Errors
    ///
    /// Returns an error for invalid bounds, a missing active clip, or a persistence failure.
    pub fn update_clip_trim(
        &mut self,
        request: &UpdateClipTrimRequest,
    ) -> Result<ClipRecord, CoreError> {
        let tx = self
            .db
            .transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        let (mut clip, _) = find_clip(&tx, &request.clip_id, false)?;
        if request.trim_start_ms < 0
            || request.trim_start_ms >= request.trim_end_ms
            || request.trim_end_ms > clip.duration_ms
        {
            return Err(CoreError::InvalidArgument(
                "trim must satisfy 0 <= trimStartMs < trimEndMs <= durationMs".into(),
            ));
        }
        clip.trim_start_ms = request.trim_start_ms;
        clip.trim_end_ms = request.trim_end_ms;
        let clip = update_clip(&tx, clip, "trim", None)?;
        tx.commit()?;
        Ok(clip)
    }

    /// Soft-deletes a clip. Repeating a deletion returns `deleted: false`.
    ///
    /// # Errors
    ///
    /// Returns an error for an unknown clip or a persistence failure.
    pub fn delete_clip(&mut self, clip_id: &str) -> Result<DeleteClipResult, CoreError> {
        let tx = self
            .db
            .transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
        let (clip, deleted_at_ms) = find_clip(&tx, clip_id, true)?;
        let deleted = deleted_at_ms.is_none();
        if deleted {
            update_clip(&tx, clip, "delete", Some(Utc::now().timestamp_millis()))?;
        }
        tx.commit()?;
        Ok(DeleteClipResult {
            deleted,
            clip_id: clip_id.into(),
        })
    }

    /// Records the metadata of a completed export.
    ///
    /// # Errors
    ///
    /// Returns an error for invalid export metadata or a persistence failure.
    pub fn record_export(&self, request: RecordExportRequest) -> Result<ExportRecord, CoreError> {
        require_text("periodLabel", &request.period_label)?;
        require_text("outputPath", &request.output_path)?;
        if request.range_start_ms > request.range_end_ms
            || request.clip_count < 0
            || request.total_duration_ms < 0
        {
            return Err(CoreError::InvalidArgument(
                "invalid export range or totals".into(),
            ));
        }
        let export = ExportRecord {
            id: Uuid::new_v4().to_string(),
            period_label: request.period_label,
            range_start_ms: request.range_start_ms,
            range_end_ms: request.range_end_ms,
            clip_count: request.clip_count,
            total_duration_ms: request.total_duration_ms,
            output_path: request.output_path,
            media_store_uri: request.media_store_uri,
            created_at_ms: Utc::now().timestamp_millis(),
        };
        self.db.execute(
            "INSERT INTO exports (
                id, period_label, range_start_ms, range_end_ms, clip_count, total_duration_ms,
                output_path, media_store_uri, created_at_ms
             ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)",
            params![
                export.id,
                export.period_label,
                export.range_start_ms,
                export.range_end_ms,
                export.clip_count,
                export.total_duration_ms,
                export.output_path,
                export.media_store_uri,
                export.created_at_ms,
            ],
        )?;
        Ok(export)
    }

    /// Lists up to `limit` exports, newest first.
    ///
    /// # Errors
    ///
    /// Returns an error for a negative limit or a database failure.
    pub fn list_exports(&self, limit: i32) -> Result<Vec<ExportRecord>, CoreError> {
        if limit < 0 {
            return Err(CoreError::InvalidArgument(
                "limit cannot be negative".into(),
            ));
        }
        let mut stmt = self.db.prepare_cached(
            "SELECT id, period_label, range_start_ms, range_end_ms, clip_count,
                    total_duration_ms, output_path, media_store_uri, created_at_ms
             FROM exports ORDER BY created_at_ms DESC, rowid DESC LIMIT ?1",
        )?;
        let exports = stmt.query_map([limit], |row| {
            Ok(ExportRecord {
                id: row.get(0)?,
                period_label: row.get(1)?,
                range_start_ms: row.get(2)?,
                range_end_ms: row.get(3)?,
                clip_count: row.get(4)?,
                total_duration_ms: row.get(5)?,
                output_path: row.get(6)?,
                media_store_uri: row.get(7)?,
                created_at_ms: row.get(8)?,
            })
        })?;
        Ok(exports.collect::<Result<_, _>>()?)
    }
}

fn require_text(name: &str, value: &str) -> Result<(), CoreError> {
    if value.trim().is_empty() {
        return Err(CoreError::InvalidArgument(format!(
            "{name} cannot be empty"
        )));
    }
    Ok(())
}

fn require_duration(duration_ms: i64) -> Result<(), CoreError> {
    if duration_ms <= 0 {
        return Err(CoreError::InvalidArgument(
            "durationMs must be positive".into(),
        ));
    }
    Ok(())
}

fn read_settings(db: &Connection) -> Result<AppSettings, CoreError> {
    let json: String = db.query_row("SELECT json FROM app_settings WHERE id = 1", [], |r| {
        r.get(0)
    })?;
    serde_json::from_str(&json).map_err(|err| CoreError::DatabaseData(err.to_string()))
}

fn read_clip(row: &Row<'_>) -> rusqlite::Result<ClipRecord> {
    let status: String = row.get(14)?;
    let sync_status = match status.as_str() {
        "local_only" => SyncStatus::LocalOnly,
        "pending_upload" => SyncStatus::PendingUpload,
        "synced" => SyncStatus::Synced,
        "sync_error" => SyncStatus::SyncError,
        _ => {
            return Err(rusqlite::Error::InvalidColumnType(
                14,
                status,
                rusqlite::types::Type::Text,
            ));
        }
    };
    Ok(ClipRecord {
        id: row.get(0)?,
        collaborator_id: row.get(1)?,
        collaborator_name: row.get(2)?,
        file_path: row.get(3)?,
        thumbnail_path: row.get(4)?,
        recorded_at_ms: row.get(5)?,
        utc_offset_seconds: row.get(6)?,
        duration_ms: row.get(7)?,
        trim_start_ms: row.get(8)?,
        trim_end_ms: row.get(9)?,
        width: row.get(10)?,
        height: row.get(11)?,
        is_landscape_normalized: row.get(12)?,
        project_tag: row.get(13)?,
        sync_status,
        created_at_ms: row.get(15)?,
        updated_at_ms: row.get(16)?,
    })
}

const fn status_name(status: SyncStatus) -> &'static str {
    match status {
        SyncStatus::LocalOnly => "local_only",
        SyncStatus::PendingUpload => "pending_upload",
        SyncStatus::Synced => "synced",
        SyncStatus::SyncError => "sync_error",
    }
}

const fn mutation_status(cloud_enabled: bool) -> SyncStatus {
    if cloud_enabled {
        SyncStatus::PendingUpload
    } else {
        SyncStatus::LocalOnly
    }
}

fn find_clip(
    db: &Connection,
    clip_id: &str,
    include_deleted: bool,
) -> Result<(ClipRecord, Option<i64>), CoreError> {
    db.query_row(
        &format!(
            "SELECT {CLIP_COLUMNS}, deleted_at_ms FROM clips
             WHERE id = ?1 AND (?2 OR deleted_at_ms IS NULL)"
        ),
        params![clip_id, include_deleted],
        |row| Ok((read_clip(row)?, row.get(17)?)),
    )
    .optional()?
    .ok_or_else(|| CoreError::NotFound(format!("Clip {clip_id}")))
}

fn update_clip(
    db: &Connection,
    mut clip: ClipRecord,
    operation: &str,
    deleted_at_ms: Option<i64>,
) -> Result<ClipRecord, CoreError> {
    clip.sync_status = mutation_status(read_settings(db)?.cloud_sync_enabled);
    clip.updated_at_ms = Utc::now().timestamp_millis();
    db.execute(
        "UPDATE clips SET file_path = ?2, thumbnail_path = ?3, duration_ms = ?4,
         trim_start_ms = ?5, trim_end_ms = ?6, width = ?7, height = ?8,
         is_landscape_normalized = ?9, sync_status = ?10, deleted_at_ms = ?11,
         updated_at_ms = ?12 WHERE id = ?1",
        params![
            clip.id,
            clip.file_path,
            clip.thumbnail_path,
            clip.duration_ms,
            clip.trim_start_ms,
            clip.trim_end_ms,
            clip.width,
            clip.height,
            clip.is_landscape_normalized,
            status_name(clip.sync_status),
            deleted_at_ms,
            clip.updated_at_ms,
        ],
    )?;
    enqueue(db, &clip, operation, deleted_at_ms)?;
    Ok(clip)
}

fn enqueue(
    db: &Connection,
    clip: &ClipRecord,
    operation: &str,
    deleted_at_ms: Option<i64>,
) -> Result<(), CoreError> {
    if clip.sync_status == SyncStatus::PendingUpload {
        let payload = json!({ "clip": clip, "deletedAtMs": deleted_at_ms });
        db.execute(
            "INSERT INTO sync_outbox (
                id, entity_type, entity_id, operation, payload_json, status, retry_count,
                created_at_ms, updated_at_ms
             ) VALUES (?1, 'clip', ?2, ?3, ?4, 'pending_upload', 0, ?5, ?5)",
            params![
                Uuid::new_v4().to_string(),
                clip.id,
                operation,
                payload.to_string(),
                clip.updated_at_ms,
            ],
        )?;
    }
    Ok(())
}
