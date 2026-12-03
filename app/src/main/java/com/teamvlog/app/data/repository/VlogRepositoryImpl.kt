package com.teamvlog.app.data.repository

import android.content.Context
import android.provider.Settings
import android.util.Log
import com.teamvlog.app.core.contract.AppSettings
import com.teamvlog.app.core.contract.ClipRecord
import com.teamvlog.app.core.contract.ExportRecord
import com.teamvlog.app.core.contract.ListClipsFilter
import com.teamvlog.app.core.contract.MarkNormalizedRequest
import com.teamvlog.app.core.contract.PeriodKind
import com.teamvlog.app.core.contract.RecordExportRequest
import com.teamvlog.app.core.contract.RegisterClipRequest
import com.teamvlog.app.core.contract.RenderPlan
import com.teamvlog.app.core.contract.RenderPlanRequest
import com.teamvlog.app.core.contract.ResolutionPreset
import com.teamvlog.app.core.contract.SyncSummary
import com.teamvlog.app.core.contract.TwentyFourHourRing
import com.teamvlog.app.core.contract.UpdateClipTrimRequest
import com.teamvlog.app.core.contract.VlogRepositoryApi
import com.teamvlog.app.core.contract.WidgetSnapshot
import com.teamvlog.app.data.jni.JniResponseParser.encode
import com.teamvlog.app.data.jni.JniResponseParser.parse
import com.teamvlog.app.data.jni.VlogCoreBridge
import com.teamvlog.app.media.LandscapeNormalizerApi
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

class VlogRepositoryImpl(
    context: Context,
    private val normalizer: LandscapeNormalizerApi,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onDataChanged: suspend () -> Unit = {},
) : VlogRepositoryApi {
    private val context = context.applicationContext
    private val mutex = Mutex()
    private var initialized = false
    private var activePeriod: PeriodKind? = null

    private val clips = MutableStateFlow<List<ClipRecord>>(emptyList())
    private val settings = MutableStateFlow(AppSettings())
    private val exports = MutableStateFlow<List<ExportRecord>>(emptyList())
    private val widgetSnapshot = MutableStateFlow<WidgetSnapshot?>(null)

    override val clipsFlow = clips.asStateFlow()
    override val settingsFlow = settings.asStateFlow()
    override val exportsFlow = exports.asStateFlow()
    override val widgetSnapshotFlow = widgetSnapshot.asStateFlow()

    override suspend fun initialize() = locked { }

    override suspend fun registerAndNormalizeClip(
        rawFile: File,
        recordedAtMs: Long,
        utcOffsetSeconds: Int,
        durationMs: Long,
        sourceWidth: Int,
        sourceHeight: Int,
        sourceRotationDeg: Int,
        targetResolution: ResolutionPreset,
        projectTag: String?,
    ): Result<ClipRecord> = resultOfChange {
        val directory = File(context.filesDir, "clips")
        check(directory.mkdirs() || directory.isDirectory) { "Cannot create clips directory" }
        val request = RegisterClipRequest(
            rawFile.absolutePath, recordedAtMs, utcOffsetSeconds, durationMs,
            sourceWidth, sourceHeight, sourceRotationDeg, projectTag,
        )
        val clip = parse<ClipRecord>(VlogCoreBridge.nativeRegisterClip(encode(request)))
        val video = File(directory, "${clip.id}.mp4")
        val thumbnail = File(directory, "thumb_${clip.id}.jpg")
        val normalized = try {
            val output = normalizer.normalize(rawFile, video, thumbnail, targetResolution)
            val mark = MarkNormalizedRequest(
                clip.id, video.absolutePath, thumbnail.absolutePath,
                output.durationMs, output.width, output.height,
            )
            parse<ClipRecord>(VlogCoreBridge.nativeMarkClipNormalized(encode(mark)))
        } catch (failure: Exception) {
            video.delete()
            thumbnail.delete()
            try {
                deleteNativeClip(clip.id)
            } catch (cleanupFailure: Exception) {
                failure.addSuppressed(cleanupFailure)
            }
            throw failure
        }
        rawFile.delete()
        refreshAfterWrite { refreshClipsAndWidget() }
        normalized
    }

    override suspend fun listClips(period: PeriodKind, includeDeleted: Boolean): Result<List<ClipRecord>> =
        resultOf { loadClips(period, includeDeleted) }

    override suspend fun updateClipTrim(
        clipId: String,
        trimStartMs: Long,
        trimEndMs: Long,
    ): Result<ClipRecord> = resultOfChange {
        val request = UpdateClipTrimRequest(clipId, trimStartMs, trimEndMs)
        val clip = parse<ClipRecord>(VlogCoreBridge.nativeUpdateClipTrim(encode(request)))
        refreshAfterWrite { refreshClipsAndWidget() }
        clip
    }

    override suspend fun deleteClip(clipId: String): Result<Unit> = resultOfChange {
        deleteNativeClip(clipId)
        refreshAfterWrite { refreshClipsAndWidget() }
    }

    override suspend fun get24HourRing(anchorMs: Long, utcOffsetSec: Int): Result<TwentyFourHourRing> =
        resultOf { parse(VlogCoreBridge.nativeGet24HourRing(anchorMs, utcOffsetSec)) }

    override suspend fun getWidgetSnapshot(nowMs: Long, utcOffsetSec: Int): Result<WidgetSnapshot> =
        resultOf { parse(VlogCoreBridge.nativeGetWidgetSnapshot(nowMs, utcOffsetSec)) }

    override suspend fun buildRenderPlan(request: RenderPlanRequest): Result<RenderPlan> =
        resultOf { parse(VlogCoreBridge.nativeBuildRenderPlan(encode(request))) }

    override suspend fun recordExport(request: RecordExportRequest): Result<ExportRecord> = resultOf {
        val record = parse<ExportRecord>(VlogCoreBridge.nativeRecordExport(encode(request)))
        refreshAfterWrite { exports.value = loadExports(DEFAULT_EXPORT_LIMIT) }
        record
    }

    override suspend fun listExports(limit: Int): Result<List<ExportRecord>> =
        resultOf { loadExports(limit) }

    override suspend fun getSettings(): Result<AppSettings> = resultOf { loadSettings() }

    override suspend fun updateSettings(settings: AppSettings): Result<AppSettings> = resultOfChange {
        val updated = parse<AppSettings>(VlogCoreBridge.nativeUpdateSettings(encode(settings)))
        this.settings.value = updated
        refreshAfterWrite { refreshWidget() }
        updated
    }

    override suspend fun getSyncSummary(): Result<SyncSummary> =
        resultOf { parse(VlogCoreBridge.nativeGetSyncSummary()) }

    override suspend fun refreshPeriod(period: PeriodKind) = locked {
        clips.value = loadClips(period)
        activePeriod = period
    }

    private fun initializeLocked() {
        if (initialized) return
        VlogCoreBridge.requireLoaded()
        val database = File(context.filesDir, "team-vlog.sqlite3")
        val deviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "local-user"
        val result = parse<InitResponse>(VlogCoreBridge.nativeInit(database.absolutePath, deviceId))
        check(result.initialized) { "Vlog database initialization failed" }
        settings.value = loadSettings()
        exports.value = loadExports(DEFAULT_EXPORT_LIMIT)
        refreshClipsAndWidget()
        initialized = true
    }

    private fun loadClips(period: PeriodKind, includeDeleted: Boolean = false): List<ClipRecord> =
        parse(VlogCoreBridge.nativeListClips(encode(ListClipsFilter(period, includeDeleted))))

    private fun loadSettings(): AppSettings = parse(VlogCoreBridge.nativeGetSettings())

    private fun loadExports(limit: Int): List<ExportRecord> = parse(VlogCoreBridge.nativeListExports(limit))

    private fun deleteNativeClip(clipId: String) {
        parse<DeleteResponse>(VlogCoreBridge.nativeDeleteClip(clipId))
    }

    private fun refreshClipsAndWidget() {
        val now = Instant.now()
        val offset = now.utcOffsetSeconds()
        clips.value = loadClips(activePeriod ?: PeriodKind.Hours24(now.toEpochMilli(), offset))
        widgetSnapshot.value = parse(VlogCoreBridge.nativeGetWidgetSnapshot(now.toEpochMilli(), offset))
    }

    private fun refreshWidget() {
        val now = Instant.now()
        widgetSnapshot.value = parse(VlogCoreBridge.nativeGetWidgetSnapshot(now.toEpochMilli(), now.utcOffsetSeconds()))
    }

    private fun Instant.utcOffsetSeconds(): Int = ZoneId.systemDefault().rules.getOffset(this).totalSeconds

    private suspend fun <T> locked(operation: suspend () -> T): T = withContext(ioDispatcher) {
        mutex.withLock {
            initializeLocked()
            operation()
        }
    }

    private suspend fun <T> resultOf(operation: suspend () -> T): Result<T> = try {
        Result.success(locked(operation))
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        Result.failure(failure)
    } catch (failure: LinkageError) {
        Result.failure(failure)
    }

    private suspend fun <T> resultOfChange(operation: suspend () -> T): Result<T> {
        val result = resultOf(operation)
        if (result.isSuccess) {
            try {
                onDataChanged()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                Log.w(TAG, "Could not notify data change", failure)
            }
        }
        return result
    }

    private inline fun refreshAfterWrite(refresh: () -> Unit) {
        try {
            refresh()
        } catch (failure: Exception) {
            Log.w(TAG, "Could not refresh repository state after a committed write", failure)
        }
    }

    @Serializable
    private data class InitResponse(val initialized: Boolean)

    @Serializable
    private data class DeleteResponse(val deleted: Boolean)

    private companion object {
        const val DEFAULT_EXPORT_LIMIT = 30
        const val TAG = "VlogRepository"
    }
}
