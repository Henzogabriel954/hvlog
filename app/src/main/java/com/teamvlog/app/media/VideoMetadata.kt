package com.teamvlog.app.media

import android.media.MediaMetadataRetriever
import java.io.File

internal data class VideoMetadata(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val durationMs: Long,
)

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
