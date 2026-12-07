package online.hcraft.hvlog.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import online.hcraft.hvlog.core.contract.ResolutionPreset
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface LandscapeNormalizerApi {
    suspend fun normalize(
        source: File,
        outputVideo: File,
        outputThumbnail: File,
        targetResolution: ResolutionPreset,
    ): NormalizedVideo
}

data class NormalizedVideo(val durationMs: Long, val width: Int, val height: Int)

@OptIn(UnstableApi::class)
class LandscapeNormalizer(context: Context) : LandscapeNormalizerApi {
    private val context = context.applicationContext

    override suspend fun normalize(
        source: File,
        outputVideo: File,
        outputThumbnail: File,
        targetResolution: ResolutionPreset,
    ): NormalizedVideo = withContext(Dispatchers.IO) {
        require(source.isFile) { "Source video is missing" }
        require(listOf(source, outputVideo, outputThumbnail).map { it.canonicalFile }.distinct().size == 3) {
            "Source, video output and thumbnail must be different files"
        }
        require(!outputVideo.exists() && !outputThumbnail.exists()) { "Normalization output already exists" }
        val (width, height) = targetResolution.let { it.width to it.height }

        try {
            val effects = source.readVideoMetadata().orientationEffects(width, height)
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source)))
                .setEffects(Effects(emptyList(), effects))
                .build()
            exportWithTransformer(context, outputVideo) { path -> start(item, path) }

            val metadata = outputVideo.readVideoMetadata()
            metadata.requireLandscape(width, height)
            writeThumbnail(outputVideo, outputThumbnail, metadata.durationMs)
            NormalizedVideo(metadata.durationMs, width, height)
        } catch (failure: Exception) {
            outputVideo.delete()
            outputThumbnail.delete()
            throw failure
        }
    }

    private fun writeThumbnail(video: File, output: File, durationMs: Long) {
        val frame = video.withMetadataRetriever {
            getFrameAtTime(durationMs * 500, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: error("Could not extract a thumbnail frame")
        }
        try {
            val thumbnail = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
            try {
                val crop = centerCrop(frame.width, frame.height, thumbnail.width, thumbnail.height)
                Canvas(thumbnail).drawBitmap(
                    frame, Rect(crop.left, crop.top, crop.right, crop.bottom),
                    Rect(0, 0, thumbnail.width, thumbnail.height), Paint(Paint.FILTER_BITMAP_FLAG),
                )
                output.outputStream().use {
                    check(thumbnail.compress(Bitmap.CompressFormat.JPEG, 85, it)) {
                        "Could not write thumbnail"
                    }
                }
            } finally {
                thumbnail.recycle()
            }
        } finally {
            frame.recycle()
        }
    }
}

@OptIn(UnstableApi::class)
internal fun VideoMetadata.orientationEffects(width: Int, height: Int): List<Effect> {
    val config = buildOrientationNormalizationEffects(this.width, this.height, rotationDegrees, width, height)
    return buildList {
        if (config.counterClockwiseRotation != 0) {
            add(ScaleAndRotateTransformation.Builder()
                .setRotationDegrees(config.counterClockwiseRotation.toFloat())
                .build())
        }
        add(Presentation.createForWidthAndHeight(
            config.targetWidth,
            config.targetHeight,
            if (config.cropToFill) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP else Presentation.LAYOUT_SCALE_TO_FIT,
        ))
    }
}

internal data class PixelCrop(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal fun centerCrop(width: Int, height: Int, outputWidth: Int, outputHeight: Int): PixelCrop {
    val cropWidth = (height.toLong() * outputWidth / outputHeight).coerceIn(1, width.toLong()).toInt()
    val cropHeight = (width.toLong() * outputHeight / outputWidth).coerceIn(1, height.toLong()).toInt()
    val left = (width - cropWidth) / 2
    val top = (height - cropHeight) / 2
    return PixelCrop(left, top, left + cropWidth, top + cropHeight)
}
