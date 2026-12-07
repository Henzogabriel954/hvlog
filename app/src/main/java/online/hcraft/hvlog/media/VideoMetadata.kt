package online.hcraft.hvlog.media

import android.media.MediaMetadataRetriever
import java.io.File

internal data class VideoMetadata(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val durationMs: Long,
)

internal data class OrientationNormalizationEffects(
    val counterClockwiseRotation: Int,
    val targetWidth: Int,
    val targetHeight: Int,
    val cropToFill: Boolean,
)

internal fun buildOrientationNormalizationEffects(
    sourceWidth: Int,
    sourceHeight: Int,
    sourceRotationDeg: Int,
    targetWidth: Int,
    targetHeight: Int,
): OrientationNormalizationEffects {
    require(sourceWidth > 0 && sourceHeight > 0) { "Source dimensions must be positive" }
    require(targetWidth > 0 && targetHeight > 0 &&
        targetWidth.toLong() * 9 == targetHeight.toLong() * 16
    ) { "Target dimensions must be 16:9" }
    require(sourceRotationDeg % 90 == 0) { "Source rotation must be a multiple of 90°" }
    val swapsDimensions = sourceRotationDeg % 180 != 0
    val uprightWidth = if (swapsDimensions) sourceHeight else sourceWidth
    val uprightHeight = if (swapsDimensions) sourceWidth else sourceHeight
    return OrientationNormalizationEffects(
        counterClockwiseRotation = (360 - Math.floorMod(sourceRotationDeg, 360)) % 360,
        targetWidth = targetWidth,
        targetHeight = targetHeight,
        cropToFill = uprightWidth.toLong() * targetHeight != uprightHeight.toLong() * targetWidth,
    )
}

internal fun File.readVideoMetadata(): VideoMetadata = withMetadataRetriever {
    val width = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
    val height = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
    val duration = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
    val rotation = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
    require(width != null && width > 0 && height != null && height > 0 && duration != null && duration > 0) {
        "Video metadata is missing or invalid"
    }
    VideoMetadata(width, height, rotation, duration)
}

internal inline fun <T> File.withMetadataRetriever(operation: MediaMetadataRetriever.() -> T): T {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(absolutePath)
        return retriever.operation()
    } finally {
        retriever.release()
    }
}

internal fun VideoMetadata.requireLandscape(width: Int, height: Int) {
    check(this.width == width && this.height == height && rotationDegrees == 0) {
        "Expected ${width}x${height} video at 0°, got ${this.width}x${this.height} at ${rotationDegrees}°"
    }
}
