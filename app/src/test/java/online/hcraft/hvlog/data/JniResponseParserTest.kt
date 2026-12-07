package online.hcraft.hvlog.data

import online.hcraft.hvlog.core.contract.AppSettings
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.CreateProjectRequest
import online.hcraft.hvlog.core.contract.ExportRecord
import online.hcraft.hvlog.core.contract.HourBucket
import online.hcraft.hvlog.core.contract.ListClipsFilter
import online.hcraft.hvlog.core.contract.MarkNormalizedRequest
import online.hcraft.hvlog.core.contract.NormalizedCropRect
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.core.contract.RecordExportRequest
import online.hcraft.hvlog.core.contract.RegisterClipRequest
import online.hcraft.hvlog.core.contract.RenderPlan
import online.hcraft.hvlog.core.contract.RenderPlanRequest
import online.hcraft.hvlog.core.contract.RenderSegment
import online.hcraft.hvlog.core.contract.ResolutionPreset
import online.hcraft.hvlog.core.contract.SyncStatus
import online.hcraft.hvlog.core.contract.SyncSummary
import online.hcraft.hvlog.core.contract.TimestampFormat
import online.hcraft.hvlog.core.contract.TimestampStyle
import online.hcraft.hvlog.core.contract.TwentyFourHourRing
import online.hcraft.hvlog.core.contract.UpdateClipTrimRequest
import online.hcraft.hvlog.core.contract.UpdateProjectRequest
import online.hcraft.hvlog.core.contract.WidgetPeriod
import online.hcraft.hvlog.core.contract.WidgetSnapshot
import online.hcraft.hvlog.data.jni.JniResponseParser
import online.hcraft.hvlog.data.jni.VlogCoreException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JniResponseParserTest {
    @Test
    fun periodVariantsUseTheNativeTypeDiscriminator() {
        val variants = mapOf<String, PeriodKind>(
            "hours24" to PeriodKind.Hours24(NOW, OFFSET),
            "hours48" to PeriodKind.Hours48(NOW, OFFSET),
            "calendarMonth" to PeriodKind.CalendarMonth(2026, 12, OFFSET),
            "customRange" to PeriodKind.CustomRange(NOW - 3000, NOW, OFFSET),
            "project" to PeriodKind.Project("project-1", OFFSET),
        )
        for ((name, period) in variants) {
            val json = roundTrip<PeriodKind>(period)
            val tree = JniResponseParser.json.decodeFromString<JsonObject>(json)
            assertEquals(name, tree.getValue("type").jsonPrimitive.content)
            assertEquals(OFFSET.toString(), tree.getValue("utcOffsetSeconds").jsonPrimitive.content)
            roundTrip(ListClipsFilter(period, includeDeleted = true))
            roundTrip(RenderPlanRequest(period))
        }
        val projectPeriod = JniResponseParser.parse<PeriodKind>(
            """{"ok":true,"data":{"type":"project","projectId":"project-1","utcOffsetSeconds":-10800}}""",
        )
        assertEquals(PeriodKind.Project("project-1", OFFSET), projectPeriod)
    }

    @Test
    fun wireEnumsRoundTripWithExactValues() {
        assertWireNames(TimestampFormat.entries, listOf("hm_colon", "hm_dot", "date_and_time"))
        assertWireNames(TimestampStyle.entries, listOf("center_clean", "bottom_left_minimal", "pill_badge", "hidden"))
        assertWireNames(
            ResolutionPreset.entries,
            listOf("hd_720p", "fhd_1080p", "qhd_1440p", "uhd_4k"),
        )
        assertEquals(2560 to 1440, ResolutionPreset.QHD_1440P.width to ResolutionPreset.QHD_1440P.height)
        assertEquals(3840 to 2160, ResolutionPreset.UHD_4K.width to ResolutionPreset.UHD_4K.height)
        roundTrip(RenderPlanRequest(PeriodKind.Hours24(NOW, OFFSET), resolution = ResolutionPreset.QHD_1440P))
        roundTrip(RenderPlanRequest(PeriodKind.Hours24(NOW, OFFSET), resolution = ResolutionPreset.UHD_4K))
        assertWireNames(SyncStatus.entries, listOf("local_only", "pending_upload", "synced", "sync_error"))
        assertWireNames(WidgetPeriod.entries, listOf("hours24", "hours48", "month"))
    }

    @Test
    fun clipAndCaptureRequestsRoundTrip() {
        val clip = ClipRecord(
            id = "clip-1", collaboratorId = "device", collaboratorName = "Equipe",
            filePath = "/clips/clip-1.mp4", thumbnailPath = "/clips/thumb_clip-1.jpg",
            recordedAtMs = NOW, utcOffsetSeconds = OFFSET, durationMs = 3000, trimStartMs = 150,
            trimEndMs = 2200, width = 1920, height = 1080, isLandscapeNormalized = true,
            projectId = "project-1", projectTag = "trip", syncStatus = SyncStatus.LOCAL_ONLY,
            createdAtMs = NOW, updatedAtMs = NOW,
        )
        roundTrip(clip)
        roundTrip(listOf(clip, clip.copy(id = "clip-2", thumbnailPath = null, projectTag = null)))
        roundTrip(RegisterClipRequest("/cache/raw.mp4", NOW, OFFSET, 3000, 1920, 1080, 90, clip.projectId))
        roundTrip(MarkNormalizedRequest(clip.id, clip.filePath, clip.thumbnailPath, 2940, 1920, 1080))
        roundTrip(UpdateClipTrimRequest(clip.id, 150, 2200))
    }

    @Test
    fun renderRequestAndPlanRoundTripWithCutOrderAndCaption() {
        val request = RenderPlanRequest(
            period = PeriodKind.Hours48(NOW, OFFSET),
            excludedClipIds = listOf("excluded"),
            orderedClipIds = listOf("clip-2", "clip-1"),
            batchTrimMs = 1750,
            showTimestamp = true,
            timestampFormat = TimestampFormat.DATE_AND_TIME,
            timestampStyle = TimestampStyle.PILL_BADGE,
            showDateOnDayChange = false,
            showCollaboratorTag = true,
            muteOriginalAudio = true,
            resolution = ResolutionPreset.HD_720P,
        )
        val crop = NormalizedCropRect(0.0, 0.34179688, 1.0, 0.65820312, 1080, 1920)
        val segment = RenderSegment("clip-2", "/clips/clip-2.mp4", 200, 1950, "02/12 · 14:26", "Equipe", crop)
        roundTrip(request)
        roundTrip(crop)
        roundTrip(segment)
        roundTrip(RenderPlan(1280, 720, 3500, true, request.timestampStyle, listOf(segment, segment.copy(
            clipId = "clip-1", filePath = "/clips/clip-1.mp4", collaboratorBadge = null,
        ))))
    }

    @Test
    fun timelineWidgetSettingsSyncAndExportsRoundTrip() {
        val buckets = List(24) { hour ->
            HourBucket(hour, if (hour == 14) 1 else 0, if (hour == 14) 3000L else 0L)
        }
        roundTrip(buckets[14])
        roundTrip(TwentyFourHourRing("02/12", 1, 3000, buckets))
        roundTrip(WidgetSnapshot(WidgetPeriod.HOURS_48, "Últimas 48h", 1, 3000, "14:26", "/clips/thumb_clip.jpg"))
        val defaults = AppSettings()
        val encodedDefaults = roundTrip(defaults)
        assertTrue(encodedDefaults.contains("\"defaultDurationSeconds\":3"))
        assertTrue(encodedDefaults.contains("\"timestampStyle\":\"center_clean\""))
        roundTrip(defaults.copy(defaultDurationSeconds = 5, muteAudioByDefault = true, widgetPeriod = WidgetPeriod.MONTH))
        roundTrip(defaults.copy(
            collaboratorFirstName = "Henzo", collaboratorLastName = "Gabriel",
            profileCompleted = true, activeProjectId = "project-1",
        ))
        roundTrip(SyncSummary(localOnlyCount = 1, lastSyncAtMs = null))

        val request = RecordExportRequest(
            "Últimas 24h", NOW - 86_400_000, NOW, 1, 3000,
            "/Movies/hvlog/hvlog.mp4", "content://media/external/video/media/1", projectId = "project-1",
        )
        roundTrip(request)
        roundTrip(ExportRecord(
            "export-1", request.periodLabel, request.rangeStartMs, request.rangeEndMs, request.clipCount,
            request.totalDurationMs, request.outputPath, request.mediaStoreUri,
            projectId = request.projectId, createdAtMs = NOW + 3000,
        ))
    }

    @Test
    fun projectRecordsRequestsAndWidgetFieldsMatchV2WireNames() {
        val request = CreateProjectRequest("48 horas em SP", 48, NOW, OFFSET)
        val payload = JniResponseParser.json.decodeFromString<JsonObject>(roundTrip(request))
        assertEquals(setOf("name", "durationHours", "startsAtMs", "utcOffsetSeconds"), payload.keys)
        val project = JniResponseParser.parse<ProjectRecord>(
            """{"ok":true,"data":{
                "id":"project-1","name":"48 horas em SP","durationHours":48,"startsAtMs":$NOW,
                "endsAtMs":1796397353000,"utcOffsetSeconds":$OFFSET,"clipCount":6,"totalDurationMs":18000,
                "latestThumbnailPath":"/clips/thumb.jpg","isActive":true,"createdAtMs":$NOW,"updatedAtMs":$NOW
            }}""",
        )
        assertEquals(
            ProjectRecord("project-1", request.name, 48, NOW, 1796397353000L, OFFSET,
                6, 18000, "/clips/thumb.jpg", true, NOW, NOW),
            project,
        )
        roundTrip(listOf(project))
        val widget = JniResponseParser.parse<WidgetSnapshot>(
            """{"ok":true,"data":{
                "periodKind":"hours48","periodLabel":"48 horas em SP","clipCount":6,"totalDurationMs":18000,
                "activeProjectId":"project-1","projectEndsAtMs":1796397353000
            }}""",
        )
        assertEquals(project.id, widget.activeProjectId)
        assertEquals(project.endsAtMs, widget.projectEndsAtMs)
        roundTrip(widget)
    }

    @Test
    fun projectUpdateRequestAndResponseMatchNativeContract() {
        val request = UpdateProjectRequest("project-1", "72 horas em SP", 72)
        val payload = roundTrip(request)
        assertEquals(
            JniResponseParser.json.parseToJsonElement(
                """{"projectId":"project-1","name":"72 horas em SP","durationHours":72}""",
            ),
            JniResponseParser.json.parseToJsonElement(payload),
        )

        val updatedProject = JniResponseParser.parse<ProjectRecord>(
            """{"ok":true,"data":{
                "id":"project-1","name":"72 horas em SP","durationHours":72,"startsAtMs":$NOW,
                "endsAtMs":1796483753000,"utcOffsetSeconds":$OFFSET,"clipCount":6,"totalDurationMs":18000,
                "latestThumbnailPath":"/clips/thumb.jpg","isActive":true,"createdAtMs":$NOW,"updatedAtMs":${NOW + 1000}
            }}""",
        )
        assertEquals(
            ProjectRecord(
                id = request.projectId, name = request.name, durationHours = request.durationHours,
                startsAtMs = NOW, endsAtMs = NOW + 72 * 3_600_000L, utcOffsetSeconds = OFFSET,
                clipCount = 6, totalDurationMs = 18000, latestThumbnailPath = "/clips/thumb.jpg",
                isActive = true, createdAtMs = NOW, updatedAtMs = NOW + 1000,
            ),
            updatedProject,
        )
        roundTrip(updatedProject)
    }

    @Test
    fun v1SettingsDecodeWithOnboardingAndProjectDefaults() {
        val settings = JniResponseParser.parse<AppSettings>(
            """{"ok":true,"data":{
                "collaboratorId":"device","collaboratorName":"Henzo","defaultDurationSeconds":5,
                "resolution":"hd_720p","timestampFormat":"hm_dot","timestampStyle":"pill_badge",
                "showTimestampByDefault":false,"showCollaboratorTagByDefault":true,
                "muteAudioByDefault":true,"widgetPeriod":"month","cloudSyncEnabled":true
            }}""",
        )
        assertEquals(
            AppSettings(
                collaboratorId = "device", collaboratorName = "Henzo", collaboratorFirstName = "",
                collaboratorLastName = "", profileCompleted = false, activeProjectId = null,
                defaultDurationSeconds = 5, resolution = ResolutionPreset.HD_720P,
                timestampFormat = TimestampFormat.HM_DOT, timestampStyle = TimestampStyle.PILL_BADGE,
                showTimestampByDefault = false, showCollaboratorTagByDefault = true, muteAudioByDefault = true,
                widgetPeriod = WidgetPeriod.MONTH, cloudSyncEnabled = true,
            ),
            settings,
        )
    }

    @Test
    fun successIgnoresUnknownFieldsAndUsesAbsentDefaults() {
        val settings = JniResponseParser.parse<AppSettings>(
            """{"ok":true,"data":{"collaboratorName":"Henzo","futureSetting":5},"version":2}""",
        )
        assertEquals(AppSettings(collaboratorName = "Henzo"), settings)
    }

    @Test
    fun errorEnvelopesPreserveNativeCodesAndMessages() {
        for (code in listOf(
            "NOT_INITIALIZED", "INVALID_JSON", "INVALID_ARGUMENT",
            "NOT_FOUND", "DATABASE_ERROR", "INTERNAL_PANIC",
        )) {
            val failure = assertThrows(VlogCoreException::class.java) {
                JniResponseParser.parse<AppSettings>(
                    """{"ok":false,"error":{"code":"$code","message":"Native failure","extra":true}}""",
                )
            }
            assertEquals(code, failure.code)
            assertEquals("Native failure", failure.message)
        }
    }

    @Test
    fun incompleteOrMalformedEnvelopesAreRejected() {
        for (input in listOf("bad JSON", """{"ok":true}""", """{"ok":false}""", """{"data":{}}""")) {
            assertThrows(SerializationException::class.java) { JniResponseParser.parse<AppSettings>(input) }
        }
    }

    private inline fun <reified T> roundTrip(value: T): String {
        val encoded = JniResponseParser.encode<T>(value)
        assertEquals(value, JniResponseParser.parse<T>("""{"ok":true,"data":$encoded}"""))
        return encoded
    }

    private inline fun <reified T> assertWireNames(values: List<T>, encodedNames: List<String>) {
        assertEquals(encodedNames.map { "\"$it\"" }, values.map { roundTrip(it) })
    }

    private companion object {
        const val NOW = 1796224553000L
        const val OFFSET = -10800
    }
}
