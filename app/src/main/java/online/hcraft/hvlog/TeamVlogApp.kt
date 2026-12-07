package online.hcraft.hvlog

import android.app.Application
import android.util.Log
import online.hcraft.hvlog.camera.CameraCaptureController
import online.hcraft.hvlog.core.contract.CameraControllerApi
import online.hcraft.hvlog.core.contract.MediaPipelineApi
import online.hcraft.hvlog.core.contract.TeamVlogDependencies
import online.hcraft.hvlog.core.contract.VlogRepositoryApi
import online.hcraft.hvlog.data.repository.VlogRepositoryImpl
import online.hcraft.hvlog.media.LandscapeNormalizer
import online.hcraft.hvlog.media.VlogCompiler
import online.hcraft.hvlog.widget.VlogWidgetUpdater
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

class TeamVlogApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var dependencies: TeamVlogDependencies
        private set

    override fun onCreate() {
        super.onCreate()
        val normalizer = LandscapeNormalizer(this)
        val repositoryImpl = VlogRepositoryImpl(
            context = this,
            normalizer = normalizer,
            ioDispatcher = Dispatchers.IO,
        )
        val cameraControllerImpl = CameraCaptureController(this)
        val mediaPipelineImpl = VlogCompiler(this, repositoryImpl)

        dependencies = object : TeamVlogDependencies {
            override val repository: VlogRepositoryApi = repositoryImpl
            override val cameraController: CameraControllerApi = cameraControllerImpl
            override val mediaPipeline: MediaPipelineApi = mediaPipelineImpl
        }

        VlogWidgetUpdater.snapshotProvider = {
            val now = ZonedDateTime.now()
            repositoryImpl.getWidgetSnapshot(
                now.toInstant().toEpochMilli(),
                now.offset.totalSeconds,
            ).getOrNull()
        }

        appScope.launch {
            runCatching { repositoryImpl.initialize() }
                .onFailure { Log.e(TAG, "Failed to initialize Rust core repository", it) }
        }
        appScope.launch {
            repositoryImpl.widgetSnapshotFlow
                .filterNotNull()
                .collect { snapshot ->
                    runCatching { VlogWidgetUpdater.refresh(this@TeamVlogApp, snapshot) }
                        .onFailure { Log.w(TAG, "Failed to refresh home widget", it) }
                }
        }
    }

    private companion object {
        const val TAG = "TeamVlogApp"
    }
}
