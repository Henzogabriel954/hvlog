package online.hcraft.hvlog.data.jni

object VlogCoreBridge {
    private val loadError: LinkageError?

    init {
        loadError = try {
            System.loadLibrary("vlog_core")
            null
        } catch (error: LinkageError) {
            error
        }
    }

    val isLoaded: Boolean
        get() = loadError == null

    internal fun requireLoaded() {
        loadError?.let { throw IllegalStateException("Could not load vlog_core", it) }
    }

    external fun nativeInit(dbPath: String, deviceId: String): String
    external fun nativeRegisterClip(payloadJson: String): String
    external fun nativeMarkClipNormalized(payloadJson: String): String
    external fun nativeListClips(filterJson: String): String
    external fun nativeUpdateClipTrim(payloadJson: String): String
    external fun nativeDeleteClip(clipId: String): String
    external fun nativeCreateProject(payloadJson: String): String
    external fun nativeUpdateProject(payloadJson: String): String
    external fun nativeListProjects(): String
    external fun nativeSetActiveProject(projectId: String): String
    external fun nativeDeleteProject(projectId: String): String
    external fun nativeGet24HourRing(anchorMs: Long, utcOffsetSec: Int): String
    external fun nativeGetWidgetSnapshot(nowMs: Long, utcOffsetSec: Int): String
    external fun nativeBuildRenderPlan(requestJson: String): String
    external fun nativeRecordExport(payloadJson: String): String
    external fun nativeListExports(limit: Int): String
    external fun nativeGetSettings(): String
    external fun nativeUpdateSettings(settingsJson: String): String
    external fun nativeComputeLandscapeCrop(width: Int, height: Int, rotationDeg: Int): String
    external fun nativeGetSyncSummary(): String
}
