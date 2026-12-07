package online.hcraft.hvlog.media

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import online.hcraft.hvlog.core.contract.CompileProgress
import online.hcraft.hvlog.core.contract.MediaPipelineApi
import online.hcraft.hvlog.core.contract.RecordExportRequest
import online.hcraft.hvlog.core.contract.RenderPlan
import online.hcraft.hvlog.core.contract.RenderSegment
import online.hcraft.hvlog.core.contract.TimestampStyle
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import java.io.File
import java.io.OutputStream
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(UnstableApi::class)
class VlogCompiler(context: Context, private val repository: VlogRepositoryApi) : MediaPipelineApi {
    private val context = context.applicationContext
    private val activeExport = AtomicReference<ActiveCompilation?>()

    override fun compileVlog(
        plan: RenderPlan,
        periodLabel: String,
        rangeStartMs: Long,
        rangeEndMs: Long,
    ): Flow<CompileProgress> = compileVlog(plan, periodLabel, rangeStartMs, rangeEndMs, null, null)

    override fun compileVlog(
        plan: RenderPlan,
        periodLabel: String,
        rangeStartMs: Long,
        rangeEndMs: Long,
        projectId: String?,
        projectName: String?,
    ): Flow<CompileProgress> = channelFlow {
        supervisorScope {
            val task = async {
                val staging = File(context.cacheDir, "vlog_${UUID.randomUUID()}.mp4")
                val compilation = ActiveCompilation(coroutineContext.job)
                if (!activeExport.compareAndSet(null, compilation)) {
                    send(CompileProgress.Failed("A compilation is already running"))
                    return@async
                }
                try {
                    send(CompileProgress.Preparing)
                    val composition = withContext(Dispatchers.IO) { buildComposition(plan) }
                    send(CompileProgress.Running(0))
                    exportWithTransformer(
                        context, staging,
                        configure = { if (!plan.muteOriginalAudio) it.setAudioMimeType(MimeTypes.AUDIO_AAC) },
                        onProgress = { send(CompileProgress.Running(it)) },
                    ) { path -> start(composition, path) }

                    val record = withContext(Dispatchers.IO) {
                        val metadata = staging.readVideoMetadata()
                        metadata.requireLandscape(plan.outputWidth, plan.outputHeight)
                        val published = publish(staging, compilationFilename(projectName, LocalDateTime.now()))
                        var recorded = false
                        try {
                            compilation.beginCommit()
                            withContext(NonCancellable) {
                                repository.recordExport(
                                    RecordExportRequest(
                                        periodLabel, rangeStartMs, rangeEndMs, plan.segments.size,
                                        metadata.durationMs, published.path, published.uri?.toString(), projectId,
                                    ),
                                ).getOrThrow().also { recorded = true }
                            }
                        } finally {
                            if (!recorded) published.remove()
                        }
                    }
                    send(CompileProgress.Completed(record))
                } finally {
                    try {
                        withContext(NonCancellable + Dispatchers.IO) { staging.delete() }
                    } finally {
                        activeExport.compareAndSet(compilation, null)
                    }
                }
            }
            try {
                task.await()
            } catch (cancellation: CancellationException) {
                ensureActive()
                send(CompileProgress.Failed("Compilation cancelled"))
            } catch (failure: Exception) {
                send(CompileProgress.Failed(failure.message ?: "Compilation failed"))
            }
        }
    }

    override suspend fun cancelCompilation() {
        activeExport.get()?.cancel()
    }

    private suspend fun buildComposition(plan: RenderPlan): Composition {
        require(plan.segments.isNotEmpty()) { "The render plan is empty" }
        require(plan.outputWidth > 0 && plan.outputHeight > 0 &&
            plan.outputWidth.toLong() * 9 == plan.outputHeight.toLong() * 16
        ) { "The render plan must have 16:9 output dimensions" }
        val items = plan.segments.map {
            coroutineContext.ensureActive()
            buildMediaItem(segmentConfiguration(plan, it))
        }
        val sequence = EditedMediaItemSequence.Builder(items).build()
        // Media3 1.5.1 sets silence generation on the composition. Its audio graph
        // also matches mono/stereo channel counts and sample rates across items.
        return Composition.Builder(listOf(sequence))
            .experimentalSetForceAudioTrack(!plan.muteOriginalAudio)
            .build()
    }

    private suspend fun publish(staging: File, name: String): PublishedVideo {
        coroutineContext.ensureActive()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishToMediaStore(staging, name)
        } else {
            publishLegacy(staging, name)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun publishToMediaStore(staging: File, name: String): PublishedVideo {
        val resolver = context.contentResolver
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, MimeTypes.VIDEO_MP4)
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/hvlog/")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }) ?: error("Could not reserve a MediaStore video")

        try {
            val output = resolver.openOutputStream(uri) ?: error("Could not open the MediaStore video")
            output.use { copyVideo(staging, it) }
            coroutineContext.ensureActive()
            val updated = resolver.update(uri, ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }, null, null)
            check(updated == 1) { "Could not publish the MediaStore video" }
            val displayName = resolver.query(uri, arrayOf(MediaStore.Video.Media.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?: name
            val path = File(publicExportsDirectory(), displayName).absolutePath
            return PublishedVideo(path, uri) { resolver.delete(uri, null, null) }
        } catch (failure: Exception) {
            runCatching { resolver.delete(uri, null, null) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    private suspend fun publishLegacy(staging: File, name: String): PublishedVideo {
        val canWriteShared = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        val directory = if (canWriteShared) publicExportsDirectory() else File(context.filesDir, "exports")
        check(directory.mkdirs() || directory.isDirectory) { "Could not create the exports directory" }
        var output = File(directory, name)
        var suffix = 1
        while (!output.createNewFile()) {
            coroutineContext.ensureActive()
            output = File(directory, "${name.removeSuffix(".mp4")}_${suffix++}.mp4")
        }
        try {
            output.outputStream().use { copyVideo(staging, it) }
            val uri = withTimeoutOrNull(10_000) {
                suspendCancellableCoroutine { continuation ->
                    MediaScannerConnection.scanFile(context, arrayOf(output.absolutePath), arrayOf(MimeTypes.VIDEO_MP4)) {
                        _, scannedUri -> continuation.resume(scannedUri)
                    }
                }
            }
            return PublishedVideo(output.absolutePath, uri) {
                output.delete()
                if (uri != null) context.contentResolver.delete(uri, null, null)
            }
        } catch (failure: Exception) {
            output.delete()
            throw failure
        }
    }

    private suspend fun copyVideo(source: File, destination: OutputStream) {
        val copyContext = coroutineContext
        source.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                copyContext.ensureActive()
                val bytesRead = input.read(buffer)
                if (bytesRead == -1) break
                destination.write(buffer, 0, bytesRead)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun publicExportsDirectory(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "hvlog")

    private class ActiveCompilation(private val job: Job) {
        private var committing = false

        @Synchronized
        fun beginCommit() {
            // The database write and the published file must survive cancellation together.
            job.ensureActive()
            committing = true
        }

        @Synchronized
        fun cancel() {
            if (!committing) job.cancel()
        }
    }

    private class PublishedVideo(
        val path: String,
        val uri: Uri?,
        private val delete: () -> Unit,
    ) {
        fun remove() {
            runCatching(delete)
        }
    }
}

private val fileTimestamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm", Locale.ROOT)
private val combiningMarks = Regex("\\p{M}+")
private val unsafeFilenameCharacters = Regex("[^a-z0-9]+")

internal fun compilationFilename(projectName: String?, timestamp: LocalDateTime): String {
    val slug = Normalizer.normalize(projectName.orEmpty(), Normalizer.Form.NFKD)
        .lowercase(Locale.ROOT)
        .replace(combiningMarks, "")
        .replace(unsafeFilenameCharacters, "-")
        .trim('-')
        .take(80)
        .trimEnd('-')
    val projectPrefix = if (slug.isEmpty()) "" else "${slug}_"
    return "hvlog_${projectPrefix}${timestamp.format(fileTimestamp)}.mp4"
}

internal data class SegmentConfiguration(
    val filePath: String,
    val startMs: Long,
    val endMs: Long,
    val outputWidth: Int,
    val outputHeight: Int,
    val removeAudio: Boolean,
    val timestampStyle: TimestampStyle,
    val timestampText: String,
    val collaboratorBadge: String?,
) {
    val showOverlay: Boolean
        get() = timestampStyle != TimestampStyle.HIDDEN && timestampText.isNotEmpty()
}

internal fun segmentConfiguration(plan: RenderPlan, segment: RenderSegment): SegmentConfiguration {
    require(segment.trimStartMs >= 0 && segment.trimEndMs > segment.trimStartMs) {
        "Invalid trim range for clip ${segment.clipId}"
    }
    return SegmentConfiguration(
        segment.filePath, segment.trimStartMs, segment.trimEndMs, plan.outputWidth, plan.outputHeight,
        plan.muteOriginalAudio, plan.timestampStyle, segment.timestampText, segment.collaboratorBadge,
    )
}

@OptIn(UnstableApi::class)
internal fun buildMediaItem(config: SegmentConfiguration): EditedMediaItem {
    val source = File(config.filePath)
    val clipping = MediaItem.ClippingConfiguration.Builder()
        .setStartPositionMs(config.startMs)
        .setEndPositionMs(config.endMs)
        .build()
    val media = MediaItem.Builder()
        .setUri(Uri.fromFile(source))
        .setClippingConfiguration(clipping)
        .build()
    val effects = buildList<Effect> {
        addAll(source.readVideoMetadata().orientationEffects(config.outputWidth, config.outputHeight))
        if (config.showOverlay) {
            val overlay = TimestampBitmapOverlay(
                config.timestampText, config.collaboratorBadge, config.timestampStyle,
                config.outputWidth, config.outputHeight,
            )
            add(OverlayEffect(listOf(overlay)))
        }
    }
    return EditedMediaItem.Builder(media)
        .setRemoveAudio(config.removeAudio)
        .setEffects(Effects(emptyList(), effects))
        .build()
}
