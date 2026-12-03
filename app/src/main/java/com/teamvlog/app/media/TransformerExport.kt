package com.teamvlog.app.media

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Codec
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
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
    result: CompletableDeferred<ExportResult> = CompletableDeferred(),
    start: Transformer.(String) -> Unit,
): ExportResult = withContext(Dispatchers.Main.immediate) {
    val encoder = DefaultEncoderFactory.Builder(context).setEnableFallback(false).build()
    val builder = Transformer.Builder(context)
        .setVideoMimeType(MimeTypes.VIDEO_H264)
        .setEncoderFactory(object : Codec.EncoderFactory by encoder {
            // Presentation can be a no-op in display space even if the MP4 still has a rotation hint.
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
        if (!result.isCompleted) {
            transformer.start(output.absolutePath)
        }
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
