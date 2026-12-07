package online.hcraft.hvlog.media

import online.hcraft.hvlog.camera.recordingTargetMs
import online.hcraft.hvlog.core.contract.NormalizedCropRect
import online.hcraft.hvlog.core.contract.RenderPlan
import online.hcraft.hvlog.core.contract.RenderSegment
import online.hcraft.hvlog.core.contract.ResolutionPreset
import online.hcraft.hvlog.core.contract.TimestampStyle
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaConfigurationTest {
    @Test
    fun captureDurationClampsToOneThroughTenSeconds() {
        assertEquals(1000L, recordingTargetMs(Int.MIN_VALUE))
        assertEquals(1000L, recordingTargetMs(0))
        assertEquals(1000L, recordingTargetMs(1))
        assertEquals(2000L, recordingTargetMs(2))
        assertEquals(3000L, recordingTargetMs(3))
        assertEquals(4000L, recordingTargetMs(4))
        assertEquals(5000L, recordingTargetMs(5))
        assertEquals(10000L, recordingTargetMs(10))
        assertEquals(10000L, recordingTargetMs(Int.MAX_VALUE))
    }

    @Test
    fun timestampLayoutScalesAndStaysWithinTheSafeFrame() {
        val center = timestampOverlayLayout(TimestampStyle.CENTER_CLEAN, 1920, 1080)
        val bottom = timestampOverlayLayout(TimestampStyle.BOTTOM_LEFT_MINIMAL, 1920, 1080)
        val pill = timestampOverlayLayout(TimestampStyle.PILL_BADGE, 1280, 720)
        val largePill = timestampOverlayLayout(TimestampStyle.PILL_BADGE, 1920, 1080)

        assertTrue(center.centered)
        assertTrue(center.anchorY > 0f)
        assertFalse(bottom.centered)
        assertFalse(bottom.pill)
        assertTrue(bottom.anchorY < 0f)
        assertTrue(pill.pill)
        assertEquals(64f, pill.marginX, 0.01f)
        assertEquals(largePill.textSize / 1.5f, pill.textSize, 0.01f)
        for ((layout, height) in listOf(center to 1080, bottom to 1080, pill to 720)) {
            val verticalCenter = (1f - layout.anchorY) * height / 2f
            assertTrue(verticalCenter - layout.height / 2f > 0)
            assertTrue(verticalCenter + layout.height / 2f < height)
        }
    }

    @Test
    fun thumbnailCropCentersPortraitAndKeepsLandscapeIntact() {
        assertEquals(PixelCrop(0, 656, 1080, 1263), centerCrop(1080, 1920, 480, 270))
        assertEquals(PixelCrop(0, 0, 1280, 720), centerCrop(1280, 720, 480, 270))
        assertEquals(PixelCrop(320, 0, 1600, 720), centerCrop(1920, 720, 480, 270))
    }

    @Test
    fun orientationEffectsRotateClockwiseMetadataIntoPixels() {
        val expectedCounterClockwise = mapOf(0 to 0, 90 to 270, 180 to 180, 270 to 90)
        for ((sourceRotation, effectRotation) in expectedCounterClockwise) {
            val config = buildOrientationNormalizationEffects(1920, 1080, sourceRotation, 1280, 720)
            assertEquals(effectRotation, config.counterClockwiseRotation)
            assertEquals(1280, config.targetWidth)
            assertEquals(720, config.targetHeight)
            assertEquals(sourceRotation % 180 != 0, config.cropToFill)
        }
    }

    @Test
    fun orientationsCropBasedOnTheUprightAspectRatio() {
        assertTrue(buildOrientationNormalizationEffects(1080, 1920, 0, 1280, 720).cropToFill)
        assertFalse(buildOrientationNormalizationEffects(1080, 1920, 90, 1280, 720).cropToFill)
        assertFalse(buildOrientationNormalizationEffects(1080, 1920, 270, 1920, 1080).cropToFill)
        assertTrue(buildOrientationNormalizationEffects(1440, 1080, 180, 1920, 1080).cropToFill)
        assertThrows(IllegalArgumentException::class.java) {
            buildOrientationNormalizationEffects(1920, 1080, 0, 1080, 1920)
        }
    }

    @Test
    fun orientationEffectsNormalizeFourByThreeAndThreeByTwoIntoQhdAndUhd() {
        val presets = listOf(ResolutionPreset.QHD_1440P, ResolutionPreset.UHD_4K)
        val expectedCounterClockwise = mapOf(90 to 270, 270 to 90)
        for (preset in presets) {
            for ((width, height) in listOf(1440 to 1920, 1080 to 1440)) {
                for ((rotation, ccw) in expectedCounterClockwise) {
                    val config = buildOrientationNormalizationEffects(width, height, rotation, preset.width, preset.height)
                    assertEquals(ccw, config.counterClockwiseRotation)
                    assertEquals(preset.width, config.targetWidth)
                    assertEquals(preset.height, config.targetHeight)
                    assertTrue(config.cropToFill)
                }
            }
            for ((width, height, rotation, ccw) in listOf(
                listOf(1440, 2160, 0, 0),
                listOf(1080, 1620, 180, 180),
                listOf(2160, 1440, 90, 270),
                listOf(1620, 1080, 270, 90),
            )) {
                val config = buildOrientationNormalizationEffects(width, height, rotation, preset.width, preset.height)
                assertEquals(ccw, config.counterClockwiseRotation)
                assertEquals(preset.width, config.targetWidth)
                assertEquals(preset.height, config.targetHeight)
                assertTrue(config.cropToFill)
            }
        }
    }

    @Test
    fun centerCropCentersFourByThreeAndThreeByTwoPortraitIntoQhdAndUhd() {
        for (preset in listOf(ResolutionPreset.QHD_1440P, ResolutionPreset.UHD_4K)) {
            assertEquals(PixelCrop(0, 555, 1440, 1365), centerCrop(1440, 1920, preset.width, preset.height))
            assertEquals(PixelCrop(0, 416, 1080, 1023), centerCrop(1080, 1440, preset.width, preset.height))
            assertEquals(PixelCrop(0, 675, 1440, 1485), centerCrop(1440, 2160, preset.width, preset.height))
            assertEquals(PixelCrop(0, 600, 1280, 1320), centerCrop(1280, 1920, preset.width, preset.height))
        }
        assertEquals(PixelCrop(0, 555, 1440, 1365), centerCrop(1440, 1920, 480, 270))
        assertEquals(PixelCrop(0, 675, 1440, 1485), centerCrop(1440, 2160, 480, 270))
    }

    @Test
    fun compilationFilenameUsesAMinuteTimestampAndSafeProjectSlug() {
        val timestamp = LocalDateTime.of(2026, 12, 3, 7, 5, 59)
        assertEquals("hvlog_48-horas-em-sao-paulo_20261203_0705.mp4",
            compilationFilename("../48 Horas em São Paulo!\\", timestamp))
        for (name in listOf(null, " ", "../?!", "🎥")) {
            assertEquals("hvlog_20261203_0705.mp4", compilationFilename(name, timestamp))
        }
        assertEquals("hvlog_${"a".repeat(80)}_20261203_0705.mp4",
            compilationFilename("a".repeat(250), timestamp))
    }

    @Test
    fun segmentConfigurationKeepsTrimOutputAudioAndOverlaySettings() {
        val segment = segment()
        val config = segmentConfiguration(plan(segment), segment)
        assertEquals(segment.filePath, config.filePath)
        assertEquals(150L, config.startMs)
        assertEquals(2150L, config.endMs)
        assertEquals(1280, config.outputWidth)
        assertEquals(720, config.outputHeight)
        assertTrue(config.removeAudio)
        assertTrue(config.showOverlay)
        assertEquals("02/12 · 14:26", config.timestampText)
        assertEquals("Equipe", config.collaboratorBadge)
        assertFalse(segmentConfiguration(plan(segment).copy(muteOriginalAudio = false), segment).removeAudio)
    }

    @Test
    fun segmentConfigurationSkipsHiddenAndEmptyOverlaysAndRejectsInvalidTrims() {
        val segment = segment()
        val plan = plan(segment)
        assertFalse(segmentConfiguration(plan.copy(timestampStyle = TimestampStyle.HIDDEN), segment).showOverlay)
        assertFalse(segmentConfiguration(plan, segment.copy(timestampText = "")).showOverlay)
        assertThrows(IllegalArgumentException::class.java) {
            segmentConfiguration(plan, segment.copy(trimStartMs = -1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            segmentConfiguration(plan, segment.copy(trimEndMs = segment.trimStartMs))
        }
    }

    private fun segment(): RenderSegment = RenderSegment(
        "clip-id", "/clips/clip.mp4", 150, 2150, "02/12 · 14:26", "Equipe",
        NormalizedCropRect(0.0, 0.0, 1.0, 1.0, 1920, 1080),
    )

    private fun plan(segment: RenderSegment): RenderPlan =
        RenderPlan(1280, 720, segment.durationMs, true, TimestampStyle.CENTER_CLEAN, listOf(segment))
}
