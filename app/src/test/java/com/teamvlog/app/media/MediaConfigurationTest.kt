package com.teamvlog.app.media

import com.teamvlog.app.camera.recordingTargetMs
import com.teamvlog.app.core.contract.NormalizedCropRect
import com.teamvlog.app.core.contract.RenderPlan
import com.teamvlog.app.core.contract.RenderSegment
import com.teamvlog.app.core.contract.TimestampStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaConfigurationTest {
    @Test
    fun captureDurationClampsToTwoThroughFiveSeconds() {
        assertEquals(2000L, recordingTargetMs(Int.MIN_VALUE))
        assertEquals(2000L, recordingTargetMs(2))
        assertEquals(3000L, recordingTargetMs(3))
        assertEquals(4000L, recordingTargetMs(4))
        assertEquals(5000L, recordingTargetMs(5))
        assertEquals(5000L, recordingTargetMs(Int.MAX_VALUE))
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
