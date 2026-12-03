package com.teamvlog.app

import android.app.Application
import android.util.Log
import com.teamvlog.app.camera.CameraCaptureController
import com.teamvlog.app.core.contract.CameraControllerApi
import com.teamvlog.app.core.contract.MediaPipelineApi
import com.teamvlog.app.core.contract.TeamVlogDependencies
import com.teamvlog.app.core.contract.VlogRepositoryApi
import com.teamvlog.app.data.repository.VlogRepositoryImpl
import com.teamvlog.app.media.LandscapeNormalizer
import com.teamvlog.app.media.VlogCompiler
import com.teamvlog.app.widget.VlogWidgetUpdater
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
