package online.hcraft.hvlog.data.repository

import android.content.Context
import android.provider.Settings
import android.util.Log
import online.hcraft.hvlog.core.contract.AppSettings
import online.hcraft.hvlog.core.contract.ClipRecord
import online.hcraft.hvlog.core.contract.CreateProjectRequest
import online.hcraft.hvlog.core.contract.ExportRecord
import online.hcraft.hvlog.core.contract.ListClipsFilter
import online.hcraft.hvlog.core.contract.MarkNormalizedRequest
import online.hcraft.hvlog.core.contract.PeriodKind
import online.hcraft.hvlog.core.contract.ProjectRecord
import online.hcraft.hvlog.core.contract.RecordExportRequest
import online.hcraft.hvlog.core.contract.RegisterClipRequest
import online.hcraft.hvlog.core.contract.RenderPlan
import online.hcraft.hvlog.core.contract.RenderPlanRequest
import online.hcraft.hvlog.core.contract.ResolutionPreset
import online.hcraft.hvlog.core.contract.SyncSummary
import online.hcraft.hvlog.core.contract.TwentyFourHourRing
import online.hcraft.hvlog.core.contract.UpdateClipTrimRequest
import online.hcraft.hvlog.core.contract.UpdateProjectRequest
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.core.contract.WidgetSnapshot
import online.hcraft.hvlog.data.jni.JniResponseParser.encode
import online.hcraft.hvlog.data.jni.JniResponseParser.parse
import online.hcraft.hvlog.data.jni.VlogCoreBridge
import online.hcraft.hvlog.media.DeviceVideoCapabilities
import online.hcraft.hvlog.media.LandscapeNormalizerApi
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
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

    private val initializationFinished = MutableStateFlow(false)
    private val clips = MutableStateFlow<List<ClipRecord>>(emptyList())
    private val settings = MutableStateFlow(AppSettings())
    private val exports = MutableStateFlow<List<ExportRecord>>(emptyList())
    private val widgetSnapshot = MutableStateFlow<WidgetSnapshot?>(null)
    private val projects = MutableStateFlow<List<ProjectRecord>>(emptyList())
    private val activeProject = MutableStateFlow<ProjectRecord?>(null)

    override val isInitializedFlow = initializationFinished.asStateFlow()
    override val clipsFlow = clips.asStateFlow()
    override val settingsFlow = settings.asStateFlow()
    override val exportsFlow = exports.asStateFlow()
    override val widgetSnapshotFlow = widgetSnapshot.asStateFlow()
    override val projectsFlow = projects.asStateFlow()
    override val activeProjectFlow = activeProject.asStateFlow()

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
        projectId: String?,
        trimStartMs: Long,
        trimEndMs: Long?,
    ): Result<ClipRecord> = try {
        val directory = File(context.filesDir, "clips")
        check(directory.mkdirs() || directory.isDirectory) { "Cannot create clips directory" }
        val effectiveResolution = DeviceVideoCapabilities.clampPreset(context, targetResolution)

        val clip = locked {
            val request = RegisterClipRequest(
                rawFile.absolutePath, recordedAtMs, utcOffsetSeconds, durationMs,
                sourceWidth, sourceHeight, sourceRotationDeg,
                projectId = projectId ?: activeProjectFlow.value?.id ?: settingsFlow.value.activeProjectId,
                projectTag = projectTag ?: activeProjectFlow.value?.name,
            )
            parse<ClipRecord>(VlogCoreBridge.nativeRegisterClip(encode(request)))
        }

        val video = File(directory, "${clip.id}.mp4")
        val thumbnail = File(directory, "thumb_${clip.id}.jpg")
        val normalized = try {
            val output = normalizer.normalize(
                rawFile,
                video,
                thumbnail,
                effectiveResolution,
                trimStartMs,
                trimEndMs,
            )
            coroutineContext.ensureActive()
            locked {
                val mark = MarkNormalizedRequest(
                    clip.id, video.absolutePath, thumbnail.absolutePath,
                    output.durationMs, output.width, output.height,
                )
                val saved = parse<ClipRecord>(VlogCoreBridge.nativeMarkClipNormalized(encode(mark)))
                refreshAfterWrite { refreshProjectViews() }
                saved
            }
        } catch (failure: Throwable) {
            withContext(NonCancellable + ioDispatcher) {
                video.delete()
                thumbnail.delete()
                try {
                    locked { deleteNativeClip(clip.id) }
                } catch (cleanupFailure: Throwable) {
                    failure.addSuppressed(cleanupFailure)
                }
            }
            throw failure
        }
        notifyDataChangedSafely()
        Result.success(normalized)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        Result.failure(failure)
    } catch (failure: LinkageError) {
        Result.failure(failure)
    } finally {
        withContext(NonCancellable + ioDispatcher) { rawFile.delete() }
    }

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
        projectId: String?,
    ): Result<ClipRecord> = registerAndNormalizeClip(
        rawFile, recordedAtMs, utcOffsetSeconds, durationMs, sourceWidth, sourceHeight,
        sourceRotationDeg, targetResolution, projectTag, projectId,
        trimStartMs = 0L, trimEndMs = null,
    )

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
    ): Result<ClipRecord> = registerAndNormalizeClip(
        rawFile, recordedAtMs, utcOffsetSeconds, durationMs, sourceWidth, sourceHeight,
        sourceRotationDeg, targetResolution, projectTag, projectId = null,
    )

    override suspend fun listClips(period: PeriodKind, includeDeleted: Boolean): Result<List<ClipRecord>> =
        resultOf { loadClips(period, includeDeleted) }

    override suspend fun updateClipTrim(
        clipId: String,
        trimStartMs: Long,
        trimEndMs: Long,
    ): Result<ClipRecord> = resultOfChange {
        val request = UpdateClipTrimRequest(clipId, trimStartMs, trimEndMs)
        val clip = parse<ClipRecord>(VlogCoreBridge.nativeUpdateClipTrim(encode(request)))
        refreshAfterWrite { refreshProjectViews() }
        clip
    }

    override suspend fun deleteClip(clipId: String): Result<Unit> = resultOfChange {
        deleteNativeClip(clipId)
        refreshAfterWrite { refreshProjectViews() }
    }

    override suspend fun createProject(request: CreateProjectRequest): Result<ProjectRecord> = resultOfChange {
        val project = parse<ProjectRecord>(VlogCoreBridge.nativeCreateProject(encode(request)))
        refreshAfterWrite { refreshProjectViews(reloadSettings = true) }
        project
    }

    override suspend fun updateProject(request: UpdateProjectRequest): Result<ProjectRecord> = resultOfChange {
        val project = parse<ProjectRecord>(VlogCoreBridge.nativeUpdateProject(encode(request)))
        refreshAfterWrite { refreshProjectViews() }
        project
    }

    override suspend fun listProjects(): Result<List<ProjectRecord>> = resultOf { loadProjects() }

    override suspend fun setActiveProject(projectId: String): Result<ProjectRecord> = resultOfChange {
        val project = parse<ProjectRecord>(VlogCoreBridge.nativeSetActiveProject(projectId))
        refreshAfterWrite { refreshProjectViews(reloadSettings = true) }
        project
    }

    override suspend fun deleteProject(projectId: String): Result<Unit> = resultOfChange {
        parse<DeleteResponse>(VlogCoreBridge.nativeDeleteProject(projectId))
        refreshAfterWrite { refreshProjectViews(reloadSettings = true) }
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
        refreshAfterWrite { refreshProjectViews() }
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
        val abandonedBefore = System.currentTimeMillis() - RAW_CAPTURE_MAX_AGE_MS
        context.cacheDir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.startsWith("raw_") || file.name.startsWith("import_")) &&
                file.extension == "mp4" && file.lastModified() < abandonedBefore
            ) {
                file.delete()
            }
        }
        VlogCoreBridge.requireLoaded()
        val database = File(context.filesDir, "team-vlog.sqlite3")
        val deviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "local-user"
        val result = parse<InitResponse>(VlogCoreBridge.nativeInit(database.absolutePath, deviceId))
        check(result.initialized) { "Vlog database initialization failed" }
        settings.value = loadSettings()
        exports.value = loadExports(DEFAULT_EXPORT_LIMIT)
        refreshProjectViews()
        initialized = true
    }

    private fun loadClips(period: PeriodKind, includeDeleted: Boolean = false): List<ClipRecord> =
        parse(VlogCoreBridge.nativeListClips(encode(ListClipsFilter(period, includeDeleted))))

    private fun loadSettings(): AppSettings = parse(VlogCoreBridge.nativeGetSettings())

    private fun loadProjects(): List<ProjectRecord> = parse(VlogCoreBridge.nativeListProjects())

    private fun loadExports(limit: Int): List<ExportRecord> = parse(VlogCoreBridge.nativeListExports(limit))

    private fun deleteNativeClip(clipId: String) {
        parse<DeleteResponse>(VlogCoreBridge.nativeDeleteClip(clipId))
    }

    private fun refreshProjectViews(reloadSettings: Boolean = false) {
        if (reloadSettings) settings.value = loadSettings()
        val projectList = loadProjects()
        val nextActive = projectList.firstOrNull { it.id == settings.value.activeProjectId }
        val previousActiveId = activeProject.value?.id
        val selectedProject = activePeriod as? PeriodKind.Project
        if (selectedProject != null &&
            (projectList.none { it.id == selectedProject.projectId } ||
                (selectedProject.projectId == previousActiveId && previousActiveId != nextActive?.id))
        ) {
            activePeriod = null
        }
        projects.value = projectList
        activeProject.value = nextActive
        val now = Instant.now()
        val offset = now.utcOffsetSeconds()
        val projectPeriod = nextActive?.let { PeriodKind.Project(it.id, it.utcOffsetSeconds) }
        clips.value = loadClips(activePeriod ?: projectPeriod ?: PeriodKind.Hours24(now.toEpochMilli(), offset))
        widgetSnapshot.value = parse(VlogCoreBridge.nativeGetWidgetSnapshot(now.toEpochMilli(), offset))
    }

    private fun Instant.utcOffsetSeconds(): Int = ZoneId.systemDefault().rules.getOffset(this).totalSeconds

    private suspend fun <T> locked(operation: suspend () -> T): T = withContext(ioDispatcher) {
        mutex.withLock {
            try {
                initializeLocked()
            } finally {
                initializationFinished.value = true
            }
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

    private suspend fun notifyDataChangedSafely() {
        try {
            onDataChanged()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            Log.w(TAG, "Could not notify data change", failure)
        }
    }

    private suspend fun <T> resultOfChange(operation: suspend () -> T): Result<T> {
        val result = resultOf(operation)
        if (result.isSuccess) notifyDataChangedSafely()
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
        const val RAW_CAPTURE_MAX_AGE_MS = 10 * 60 * 1000L
        const val TAG = "VlogRepository"
    }
}
