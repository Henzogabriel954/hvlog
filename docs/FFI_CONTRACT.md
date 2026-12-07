# hvlog JNI / JSON FFI Contract (v2 — Onboarding, Projects & QA Fixes)

## 1. Native Library & JNI Class

- Shared library name: `vlog_core` (`libvlog_core.so`, loaded via `System.loadLibrary("vlog_core")`)
- Required Android ABIs: `arm64-v8a` and `x86_64` (built into `app/src/main/jniLibs/<abi>/libvlog_core.so`)
- Kotlin bridge object: `online.hcraft.hvlog.data.jni.VlogCoreBridge`
- All JNI functions MUST catch Rust panics (`std::panic::catch_unwind`) and return a JSON envelope rather than aborting the JVM.

## 2. Standard Response Envelope

Every JNI method returns a UTF-8 JSON string:

- Success:
```json
{ "ok": true, "data": <Payload> }
```
- Failure:
```json
{ "ok": false, "error": { "code": "UPPER_SNAKE_CASE", "message": "Human readable detail" } }
```

Standard error codes: `NOT_INITIALIZED`, `INVALID_JSON`, `INVALID_ARGUMENT`, `NOT_FOUND`, `DATABASE_ERROR`, `INTERNAL_PANIC`.

## 3. Database Schema & Migration (`DB_VERSION = 2`)

- Automatic transactional migration from `user_version = 1` to `user_version = 2` preserving all existing clips, exports, settings, and outbox rows:
  - New table `projects`:
    `id TEXT PRIMARY KEY, name TEXT NOT NULL, duration_hours INTEGER NOT NULL, starts_at_ms INTEGER NOT NULL, ends_at_ms INTEGER NOT NULL, utc_offset_seconds INTEGER NOT NULL, created_at_ms INTEGER NOT NULL, updated_at_ms INTEGER NOT NULL, archived_at_ms INTEGER, deleted_at_ms INTEGER`
    + index `projects_created_deleted ON projects (created_at_ms, deleted_at_ms)`.
  - `ALTER TABLE clips ADD COLUMN project_id TEXT` + index `clips_project_recorded_deleted ON clips (project_id, recorded_at_ms, deleted_at_ms)`.
  - `ALTER TABLE exports ADD COLUMN project_id TEXT`.
- **Normalized-Only Visibility Invariant**: `nativeListClips`, `nativeBuildRenderPlan`, `nativeGet24HourRing`, `nativeGetWidgetSnapshot`, and `nativeListProjects` clip aggregates ONLY include clips where `is_landscape_normalized = 1 AND deleted_at_ms IS NULL`. Stale unnormalized clips (`is_landscape_normalized = 0`) older than 10 minutes at startup `open()` are soft-deleted/pruned.

## 4. Wire Enums & Discriminated Unions

### `PeriodKind` (tagged with `"type"`)
- `{"type":"hours24","anchorMs":1796256000000,"utcOffsetSeconds":-10800}`
- `{"type":"hours48","anchorMs":1796256000000,"utcOffsetSeconds":-10800}`
- `{"type":"calendarMonth","year":2026,"month":12,"utcOffsetSeconds":-10800}` (`month` 1..=12)
- `{"type":"customRange","startMs":1796169600000,"endMs":1796342400000,"utcOffsetSeconds":-10800}`
- `{"type":"project","projectId":"uuid-v4","utcOffsetSeconds":-10800}`

### String Enums (exact wire values)
- `TimestampFormat`: `"hm_colon"` (`HH:mm`), `"hm_dot"` (`HH.mm`), `"date_and_time"` (`dd/MM · HH:mm`)
- `TimestampStyle`: `"center_clean"`, `"bottom_left_minimal"`, `"pill_badge"`, `"hidden"`
- `ResolutionPreset`: `"hd_720p"` (1280x720), `"fhd_1080p"` (1920x1080)
- `SyncStatus`: `"local_only"`, `"pending_upload"`, `"synced"`, `"sync_error"`
- `WidgetPeriod`: `"hours24"`, `"hours48"`, `"month"`

## 5. Data Models

### `NormalizedCropRect`
```json
{
  "left": 0.0,
  "top": 0.34179688,
  "right": 1.0,
  "bottom": 0.6582031,
  "uprightWidth": 1080,
  "uprightHeight": 1920
}
```
All coordinates are normalized `0.0..=1.0` in upright display space (`rotation = 0°`), targeting a 16:9 aspect ratio (`16.0 / 9.0`).

### `ProjectRecord`
```json
{
  "id": "uuid-v4",
  "name": "48 horas em SP",
  "durationHours": 48,
  "startsAtMs": 1796224553000,
  "endsAtMs": 1796397353000,
  "utcOffsetSeconds": -10800,
  "clipCount": 6,
  "totalDurationMs": 18000,
  "latestThumbnailPath": "/data/user/0/.../thumb_uuid.jpg",
  "isActive": true,
  "createdAtMs": 1796224553000,
  "updatedAtMs": 1796224553000
}
```
- `CreateProjectRequest`: `{ name, durationHours, startsAtMs, utcOffsetSeconds }`
- `UpdateProjectRequest`: `{ projectId, name, durationHours }` (`durationHours` 1..=8760).

### `ClipRecord`
```json
{
  "id": "uuid-v4",
  "collaboratorId": "device-or-member-id",
  "collaboratorName": "Henzo Gabriel",
  "filePath": "/data/user/0/online.hcraft.hvlog/files/clips/uuid.mp4",
  "thumbnailPath": "/data/user/0/online.hcraft.hvlog/files/clips/thumb_uuid.jpg",
  "recordedAtMs": 1796224553000,
  "utcOffsetSeconds": -10800,
  "durationMs": 3000,
  "trimStartMs": 0,
  "trimEndMs": 3000,
  "width": 1920,
  "height": 1080,
  "isLandscapeNormalized": true,
  "projectId": "project-uuid-or-null",
  "projectTag": "48 horas em SP",
  "syncStatus": "local_only",
  "createdAtMs": 1796224554000,
  "updatedAtMs": 1796224556000
}
```

### `HourBucket` & `TwentyFourHourRing`
```json
{
  "dateLabel": "02/12",
  "totalClips": 8,
  "totalDurationMs": 24000,
  "buckets": [
    { "hour": 0, "clipCount": 0, "totalDurationMs": 0 }
  ]
}
```

### `WidgetSnapshot`
```json
{
  "periodKind": "hours48",
  "periodLabel": "48 horas em SP",
  "clipCount": 14,
  "totalDurationMs": 42000,
  "lastClipTimeLabel": "14:26",
  "latestThumbnailPath": "/data/user/0/.../thumb_uuid.jpg",
  "activeProjectId": "project-uuid-or-null",
  "projectEndsAtMs": 1796397353000
}
```
- When `settings.activeProjectId` references a non-deleted project, `WidgetSnapshot` reports that project's `name` as `periodLabel`, its `clipCount`, `totalDurationMs`, `lastClipTimeLabel`, `latestThumbnailPath`, `activeProjectId`, and `projectEndsAtMs`.
- Otherwise, `WidgetSnapshot` falls back to `settings.widgetPeriod`: `"Últimas 24h"` for `hours24`, `"Últimas 48h"` for `hours48`, `"Mês · MM/YYYY"` for `month`.

### `RenderSegment` & `RenderPlan`
Same as v1.

### `ExportRecord`
Same as v1, plus `"projectId": "project-uuid-or-null"`.

### `AppSettings` (all new v2 fields carry defaults for backwards-compatible JSON decoding)
```json
{
  "collaboratorId": "local-user",
  "collaboratorName": "Equipe",
  "collaboratorFirstName": "",
  "collaboratorLastName": "",
  "profileCompleted": false,
  "activeProjectId": null,
  "defaultDurationSeconds": 3,
  "resolution": "fhd_1080p",
  "timestampFormat": "hm_colon",
  "timestampStyle": "center_clean",
  "showTimestampByDefault": true,
  "showCollaboratorTagByDefault": false,
  "muteAudioByDefault": false,
  "widgetPeriod": "hours48",
  "cloudSyncEnabled": false
}
```

### `SyncSummary`
Same as v1.

## 6. Exact JNI Methods (`online.hcraft.hvlog.data.jni.VlogCoreBridge`)

All 15 v1 JNI methods keep their exact signatures, with optional `projectId` in `RegisterClipRequest`, `ListClipsFilter`, `RenderPlanRequest`, `RecordExportRequest`, and `PeriodKind.Project`.
Plus 4 new v2 JNI methods:

| Kotlin Signature | Input JSON | Output `data` Payload |
| :--- | :--- | :--- |
| `external fun nativeCreateProject(payloadJson: String): String` | `CreateProjectRequest` `{name, durationHours, startsAtMs, utcOffsetSeconds}` | `ProjectRecord` (automatically sets `settings.activeProjectId` to created project) |
| `external fun nativeUpdateProject(payloadJson: String): String` | `UpdateProjectRequest` `{projectId, name, durationHours}` | `ProjectRecord` (recomputes `endsAtMs = startsAtMs + durationHours * 3_600_000` and syncs `clips.project_tag`) |
| `external fun nativeListProjects(): String` | N/A | `List<ProjectRecord>` (ordered `createdAtMs DESC`) |
| `external fun nativeSetActiveProject(projectId: String): String` | N/A (projectId string) | `ProjectRecord` |
| `external fun nativeDeleteProject(projectId: String): String` | N/A (projectId string) | `{"deleted":Boolean,"projectId":String}` |

## 7. Period & Project Semantics

1. **`hours24`**: `anchorMs - 86_400_000 <= recordedAtMs <= anchorMs`.
2. **`hours48`**: `anchorMs - 172_800_000 <= recordedAtMs <= anchorMs`.
3. **`calendarMonth`**: local month bounds `[start_of_month_00:00:00, end_of_month_23:59:59.999]` in `utcOffsetSeconds`.
4. **`customRange`**: `[startMs, endMs]` inclusive.
5. **`project`**: all normalized non-deleted clips whose `project_id == projectId`, ordered `recordedAtMs ASC, id ASC`. If `projectId` does not exist or was deleted, return `NOT_FOUND`.
6. **Chronological Timeline**: `nativeListClips` and `nativeBuildRenderPlan` ALWAYS return clips sorted by `recordedAtMs ASC, id ASC` unless `orderedClipIds` explicitly overrides order in `RenderPlanRequest`.
7. **Delete Project Rule**: Soft-deletes the project (`deleted_at_ms = now`) without crashing; if deleted project was `activeProjectId`, automatically updates `activeProjectId` to the newest remaining non-deleted project (or `null` if none remain).
8. **Register Clip Project Resolution**: If `RegisterClipRequest.projectId` is provided, verifies project exists (or returns `NOT_FOUND`); if omitted/null, resolves `settings.activeProjectId` if present and non-deleted.
