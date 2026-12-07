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
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.media3.common.MimeTypes
import java.io.File
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Publishes exported or clip MP4 files into the public `Movies/hvlog` gallery directory. */
internal object GalleryMediaStore {
    internal data class PublishedVideo(
        val path: String,
        val uri: Uri?,
        val remove: () -> Unit,
    )

    suspend fun publishVideo(
        context: Context,
        sourceFile: File,
        displayName: String,
    ): PublishedVideo = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        val appContext = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishToMediaStore(appContext, sourceFile, displayName)
        } else {
            publishLegacy(appContext, sourceFile, displayName)
        }
    }

    @Suppress("DEPRECATION")
    fun publicExportsDirectory(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "hvlog")

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun publishToMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
    ): PublishedVideo {
        val resolver = context.contentResolver
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, MimeTypes.VIDEO_MP4)
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/hvlog/")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }) ?: error("Could not reserve a MediaStore video")

        try {
            val output = resolver.openOutputStream(uri) ?: error("Could not open the MediaStore video")
            output.use { copyVideo(sourceFile, it) }
            coroutineContext.ensureActive()
            val updated = resolver.update(uri, ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }, null, null)
            check(updated == 1) { "Could not publish the MediaStore video" }
            val resolvedName = resolver.query(uri, arrayOf(MediaStore.Video.Media.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?: displayName
            val path = File(publicExportsDirectory(), resolvedName).absolutePath
            return PublishedVideo(path, uri) {
                runCatching { resolver.delete(uri, null, null) }
            }
        } catch (failure: Exception) {
            runCatching { resolver.delete(uri, null, null) }.exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
    }

    private suspend fun publishLegacy(
        context: Context,
        sourceFile: File,
        displayName: String,
    ): PublishedVideo {
        val canWriteShared = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        val directory = if (canWriteShared) publicExportsDirectory() else File(context.filesDir, "exports")
        check(directory.mkdirs() || directory.isDirectory) { "Could not create the exports directory" }
        var output = File(directory, displayName)
        var suffix = 1
        val baseName = displayName.substringBeforeLast('.')
        val ext = displayName.substringAfterLast('.', "mp4")
        while (!output.createNewFile()) {
            coroutineContext.ensureActive()
            output = File(directory, "${baseName}_${suffix++}.$ext")
        }
        try {
            output.outputStream().use { copyVideo(sourceFile, it) }
            val uri = withTimeoutOrNull(10_000) {
                suspendCancellableCoroutine { continuation ->
                    MediaScannerConnection.scanFile(
                        context,
                        arrayOf(output.absolutePath),
                        arrayOf(MimeTypes.VIDEO_MP4),
                    ) { _, scannedUri ->
                        if (continuation.isActive) continuation.resume(scannedUri)
                    }
                }
            }
            return PublishedVideo(output.absolutePath, uri) {
                runCatching {
                    output.delete()
                    if (uri != null) context.contentResolver.delete(uri, null, null)
                }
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
}
