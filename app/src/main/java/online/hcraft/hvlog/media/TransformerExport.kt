package online.hcraft.hvlog.media

import android.content.Context
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.AssetLoader
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultAssetLoaderFactory
import androidx.media3.transformer.DefaultDecoderFactory
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.SampleConsumer
import androidx.media3.transformer.Transformer
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Runs one export, including all Transformer access, on its application looper. */
@OptIn(UnstableApi::class)
internal suspend fun exportWithTransformer(
    context: Context,
    output: File,
    configure: (Transformer.Builder) -> Unit = {},
    onProgress: (suspend (Int) -> Unit)? = null,
    start: Transformer.(String) -> Unit,
): ExportResult = withContext(Dispatchers.Main.immediate) {
    val result = CompletableDeferred<ExportResult>()
    val encoder = DefaultEncoderFactory.Builder(context).setEnableFallback(false).build()
    val builder = Transformer.Builder(context)
        .setVideoMimeType(MimeTypes.VIDEO_H264)
        .setAssetLoaderFactory(unrotatedVideoAssetLoaderFactory(context))
        .setEncoderFactory(object : Codec.EncoderFactory by encoder {
            // Always render the video effects into the output pixels.
            override fun videoNeedsEncoding(): Boolean = true
        })
    configure(builder)
    val transformer = builder.addListener(object : Transformer.Listener {
        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
            result.complete(exportResult)
        }

        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
            result.completeExceptionally(exportException)
        }
    }).build()

    var finished = false
    try {
        transformer.start(output.absolutePath)
        if (onProgress != null) {
            val progress = ProgressHolder()
            var lastPercent = 0
            while (withTimeoutOrNull(150) { result.await() } == null) {
                if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE &&
                    progress.progress > lastPercent
                ) {
                    lastPercent = progress.progress
                    onProgress(lastPercent)
                }
            }
        }
        result.await().also { finished = true }
    } finally {
        if (!finished) transformer.cancel()
    }
}

@OptIn(UnstableApi::class)
private fun unrotatedVideoAssetLoaderFactory(context: Context): AssetLoader.Factory {
    val decoder = DefaultDecoderFactory.Builder(context).build()
    val factory = DefaultAssetLoaderFactory(context, object : Codec.DecoderFactory by decoder {
        override fun createForVideoDecoding(
            format: Format,
            outputSurface: Surface,
            requestSdrToneMapping: Boolean,
        ): Codec = decoder.createForVideoDecoding(format.withoutVideoRotation(), outputSurface, requestSdrToneMapping)
    }, Clock.DEFAULT)
    return AssetLoader.Factory { item, looper, listener, settings ->
        factory.createAssetLoader(item, looper, object : AssetLoader.Listener by listener {
            // Media3 1.5.1 reuses the first input's 180° rotation on a landscape encoder.
            // Report coded orientation to the encoder and GL graph. The effects rotate the pixels.
            override fun onTrackAdded(inputFormat: Format, supportedOutputTypes: Int): Boolean =
                listener.onTrackAdded(inputFormat.withoutVideoRotation(), supportedOutputTypes)

            override fun onOutputFormat(format: Format): SampleConsumer? =
                listener.onOutputFormat(format.withoutVideoRotation())
        }, settings)
    }
}

@OptIn(UnstableApi::class)
private fun Format.withoutVideoRotation(): Format =
    if (MimeTypes.isVideo(sampleMimeType) && rotationDegrees != 0) {
        buildUpon().setRotationDegrees(0).build()
    } else {
        this
    }
