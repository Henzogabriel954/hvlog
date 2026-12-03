# TeamVlog JNI / JSON FFI Contract (Immutable Wave 0 Specification)

## 1. Native Library & JNI Class

- Shared library name: `vlog_core` (`libvlog_core.so`, loaded via `System.loadLibrary("vlog_core")`)
- Kotlin bridge object: `com.teamvlog.app.data.jni.VlogCoreBridge`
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

## 3. Wire Enums & Discriminated Unions

### `PeriodKind` (tagged with `"type"`)
- `{"type":"hours24","anchorMs":1796256000000,"utcOffsetSeconds":-10800}`
- `{"type":"hours48","anchorMs":1796256000000,"utcOffsetSeconds":-10800}`
- `{"type":"calendarMonth","year":2026,"month":12,"utcOffsetSeconds":-10800}` (`month` 1..=12)
- `{"type":"customRange","startMs":1796169600000,"endMs":1796342400000,"utcOffsetSeconds":-10800}`

### String Enums (exact wire values)
- `TimestampFormat`: `"hm_colon"` (`HH:mm`), `"hm_dot"` (`HH.mm`), `"date_and_time"` (`dd/MM · HH:mm`)
- `TimestampStyle`: `"center_clean"`, `"bottom_left_minimal"`, `"pill_badge"`, `"hidden"`
- `ResolutionPreset`: `"hd_720p"` (1280x720), `"fhd_1080p"` (1920x1080)
- `SyncStatus`: `"local_only"`, `"pending_upload"`, `"synced"`, `"sync_error"`
- `WidgetPeriod`: `"hours24"`, `"hours48"`, `"month"`

## 4. Data Models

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

### `ClipRecord`
```json
{
  "id": "uuid-v4",
  "collaboratorId": "device-or-member-id",
  "collaboratorName": "Henzo",
  "filePath": "/data/user/0/com.teamvlog.app/files/clips/uuid.mp4",
  "thumbnailPath": "/data/user/0/com.teamvlog.app/files/clips/thumb_uuid.jpg",
  "recordedAtMs": 1796224553000,
  "utcOffsetSeconds": -10800,
  "durationMs": 3000,
  "trimStartMs": 0,
  "trimEndMs": 3000,
  "width": 1920,
  "height": 1080,
  "isLandscapeNormalized": true,
  "projectTag": null,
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
    { "hour": 0, "clipCount": 0, "totalDurationMs": 0 },
    "... (always 24 entries, hour 0..23) ..."
  ]
}
```

### `WidgetSnapshot`
```json
{
  "periodKind": "hours48",
  "periodLabel": "Últimas 48h",
  "clipCount": 14,
  "totalDurationMs": 42000,
  "lastClipTimeLabel": "14:26",
  "latestThumbnailPath": "/data/user/0/.../thumb_uuid.jpg"
}
```

### `RenderSegment` & `RenderPlan`
```json
{
  "outputWidth": 1920,
  "outputHeight": 1080,
  "totalDurationMs": 18000,
  "muteOriginalAudio": false,
  "timestampStyle": "center_clean",
  "segments": [
    {
      "clipId": "uuid-v4",
      "filePath": "/data/.../uuid.mp4",
      "trimStartMs": 0,
      "trimEndMs": 2000,
      "timestampText": "08:40",
      "collaboratorBadge": "Henzo",
      "cropRect": {
        "left": 0.0,
        "top": 0.0,
        "right": 1.0,
        "bottom": 1.0,
        "uprightWidth": 1920,
        "uprightHeight": 1080
      }
    }
  ]
}
```

### `ExportRecord`
```json
{
  "id": "uuid-v4",
  "periodLabel": "Últimas 24h",
  "rangeStartMs": 1796138153000,
  "rangeEndMs": 1796224553000,
  "clipCount": 8,
  "totalDurationMs": 24000,
  "outputPath": "/storage/emulated/0/Movies/TeamVlog/TeamVlog_20261202_233000.mp4",
  "mediaStoreUri": "content://media/external/video/media/1234",
  "createdAtMs": 1796225000000
}
```

### `AppSettings`
```json
{
  "collaboratorId": "local-user",
  "collaboratorName": "Equipe",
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
```json
{
  "cloudSyncEnabled": false,
  "adapterName": "LocalNoOpSyncAdapter",
  "localOnlyCount": 14,
  "pendingUploadCount": 0,
  "syncedCount": 0,
  "lastSyncAtMs": null
}
```

## 5. Exact JNI Methods (`com.teamvlog.app.data.jni.VlogCoreBridge`)

| Kotlin Signature | Input JSON | Output `data` Payload |
| :--- | :--- | :--- |
| `external fun nativeInit(dbPath: String, deviceId: String): String` | N/A (positional strings) | `{"dbVersion":Int,"initialized":Boolean}` |
| `external fun nativeRegisterClip(payloadJson: String): String` | `RegisterClipRequest` `{filePath, recordedAtMs, utcOffsetSeconds, durationMs, sourceWidth, sourceHeight, sourceRotationDeg, projectTag?}` | `ClipRecord` |
| `external fun nativeMarkClipNormalized(payloadJson: String): String` | `MarkNormalizedRequest` `{clipId, normalizedFilePath, thumbnailPath?, durationMs, width, height}` | `ClipRecord` |
| `external fun nativeListClips(filterJson: String): String` | `ListClipsFilter` `{period: PeriodKind, includeDeleted?: Boolean}` | `List<ClipRecord>` (ordered `recordedAtMs ASC, id ASC`) |
| `external fun nativeUpdateClipTrim(payloadJson: String): String` | `UpdateClipTrimRequest` `{clipId, trimStartMs, trimEndMs}` | `ClipRecord` |
| `external fun nativeDeleteClip(clipId: String): String` | N/A (clipId string) | `{"deleted":Boolean,"clipId":String}` |
| `external fun nativeGet24HourRing(anchorMs: Long, utcOffsetSec: Int): String` | N/A (positional primitives) | `TwentyFourHourRing` |
| `external fun nativeGetWidgetSnapshot(nowMs: Long, utcOffsetSec: Int): String` | N/A (positional primitives) | `WidgetSnapshot` |
| `external fun nativeBuildRenderPlan(requestJson: String): String` | `RenderPlanRequest` `{period: PeriodKind, excludedClipIds: List<String>, orderedClipIds?: List<String>, batchTrimMs?: Long, showTimestamp: Boolean, timestampFormat: TimestampFormat, timestampStyle: TimestampStyle, showDateOnDayChange: Boolean, showCollaboratorTag: Boolean, muteOriginalAudio: Boolean, resolution: ResolutionPreset}` | `RenderPlan` |
| `external fun nativeRecordExport(payloadJson: String): String` | `RecordExportRequest` `{periodLabel, rangeStartMs, rangeEndMs, clipCount, totalDurationMs, outputPath, mediaStoreUri?}` | `ExportRecord` |
| `external fun nativeListExports(limit: Int): String` | N/A (primitive int) | `List<ExportRecord>` (ordered `createdAtMs DESC`) |
| `external fun nativeGetSettings(): String` | N/A | `AppSettings` |
| `external fun nativeUpdateSettings(settingsJson: String): String` | `AppSettings` | `AppSettings` |
| `external fun nativeComputeLandscapeCrop(width: Int, height: Int, rotationDeg: Int): String` | N/A (positional ints) | `NormalizedCropRect` |
| `external fun nativeGetSyncSummary(): String` | N/A | `SyncSummary` |

## 6. Period Calculation Semantics

1. **`hours24`**: includes non-deleted clips where `anchorMs - 86_400_000 <= recordedAtMs <= anchorMs`.
2. **`hours48`**: includes non-deleted clips where `anchorMs - 172_800_000 <= recordedAtMs <= anchorMs`.
3. **`calendarMonth`**: computes local month boundaries `[start_of_month_00:00:00, end_of_month_23:59:59.999]` using `utcOffsetSeconds` and converts back to UTC ms (`startMs <= recordedAtMs <= endMs`).
4. **`customRange`**: `[startMs, endMs]` inclusive.
5. **Chronological Timeline**: `nativeListClips` and `nativeBuildRenderPlan` ALWAYS return clips sorted by `recordedAtMs ASC, id ASC` unless `orderedClipIds` explicitly overrides order in `RenderPlanRequest`.
6. **Batch Trim Rule**: When `batchTrimMs` is provided (`> 0`), segment duration is `min(effectiveClipDurationMs, batchTrimMs)` starting from `clip.trimStartMs`, clamped to `clip.trimEndMs`.
7. **24-Hour Ring**: Groups clips belonging to the local calendar day of `anchorMs` (shifted by `utcOffsetSeconds`) into 24 buckets (`0..23`) based on the local hour of each clip's `recordedAtMs + clip.utcOffsetSeconds`.
8. **Timestamp Formatting**: Uses each clip's own `utcOffsetSeconds` so travel clips preserve the local wall-clock time where they were recorded (`08:40`, `08.40`, or `02/12 · 08:40`). If `showDateOnDayChange` is true and clips in the plan span more than 1 local calendar day while format is `hm_colon` or `hm_dot`, the first clip of each distinct local date prefixes `dd/MM · `. If `showTimestamp` is false or `timestampStyle == "hidden"`, `timestampText` is `""`.
