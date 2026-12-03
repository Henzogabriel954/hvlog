//! Local outbox and the interface for future cloud sync adapters.

use serde::{Deserialize, Serialize};

use crate::db::VISIBLE_CLIP;
use crate::{CoreError, SyncSummary, VlogEngine};

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncOutboxEvent {
    pub id: String,
    pub entity_type: String,
    pub entity_id: String,
    pub operation: String,
    pub payload_json: String,
    pub retry_count: i32,
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SyncBatchManifest {
    pub events: Vec<SyncOutboxEvent>,
}

pub trait CloudSyncAdapter {
    fn adapter_name(&self) -> &'static str;

    /// Returns the event IDs acknowledged by the adapter.
    ///
    /// # Errors
    ///
    /// Returns an error if the adapter cannot push the batch.
    fn push_batch(&self, manifest: &SyncBatchManifest) -> Result<Vec<String>, CoreError>;
}

#[derive(Debug, Clone, Copy, Default)]
pub struct LocalNoOpSyncAdapter;

impl CloudSyncAdapter for LocalNoOpSyncAdapter {
    fn adapter_name(&self) -> &'static str {
        "LocalNoOpSyncAdapter"
    }

    fn push_batch(&self, _: &SyncBatchManifest) -> Result<Vec<String>, CoreError> {
        Ok(Vec::new())
    }
}

impl VlogEngine {
    /// Returns pending events in insertion order, preserving clip mutation order.
    ///
    /// # Errors
    ///
    /// Returns an error for a negative limit or a database failure.
    pub fn build_sync_batch_manifest(&self, limit: i32) -> Result<SyncBatchManifest, CoreError> {
        if limit < 0 {
            return Err(CoreError::InvalidArgument(
                "limit cannot be negative".into(),
            ));
        }
        let mut statement = self.db.prepare_cached(
            "SELECT id, entity_type, entity_id, operation, payload_json, retry_count, created_at_ms
             FROM sync_outbox WHERE status = 'pending_upload' ORDER BY rowid LIMIT ?1",
        )?;
        let events = statement.query_map([limit], |row| {
            Ok(SyncOutboxEvent {
                id: row.get(0)?,
                entity_type: row.get(1)?,
                entity_id: row.get(2)?,
                operation: row.get(3)?,
                payload_json: row.get(4)?,
                retry_count: row.get(5)?,
                created_at_ms: row.get(6)?,
            })
        })?;
        Ok(SyncBatchManifest {
            events: events.collect::<Result<_, _>>()?,
        })
    }

    /// Returns the configured sync state, active clip counts, and last acknowledgment time.
    ///
    /// # Errors
    ///
    /// Returns an error if settings or sync metadata cannot be read.
    pub fn get_sync_summary(&self) -> Result<SyncSummary, CoreError> {
        let cloud_sync_enabled = self.get_settings()?.cloud_sync_enabled;
        let summary = self.db.query_row(
            &format!(
                "SELECT
                COUNT(CASE WHEN sync_status = 'local_only' THEN 1 END),
                COUNT(CASE WHEN sync_status = 'pending_upload' THEN 1 END),
                COUNT(CASE WHEN sync_status = 'synced' THEN 1 END),
                (SELECT MAX(updated_at_ms) FROM sync_outbox WHERE status = 'synced')
             FROM clips WHERE {VISIBLE_CLIP}"
            ),
            [],
            |row| {
                Ok(SyncSummary {
                    cloud_sync_enabled,
                    adapter_name: LocalNoOpSyncAdapter.adapter_name().into(),
                    local_only_count: row.get(0)?,
                    pending_upload_count: row.get(1)?,
                    synced_count: row.get(2)?,
                    last_sync_at_ms: row.get(3)?,
                })
            },
        )?;
        Ok(summary)
    }
}
