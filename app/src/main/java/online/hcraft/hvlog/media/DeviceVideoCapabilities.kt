package online.hcraft.hvlog.media

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.util.Size
import androidx.camera.core.CameraSelector
import online.hcraft.hvlog.core.contract.ResolutionPreset
import java.util.Locale

/** Queries device video encoder and camera stream capabilities for capture and normalization. */
object DeviceVideoCapabilities {
    private val VIDEO_MIME_TYPES = setOf(MediaFormat.MIMETYPE_VIDEO_AVC)
    private val STANDARD_SIZES = listOf(
        Size(3840, 2160),
        Size(2560, 1440),
        Size(1920, 1080),
        Size(1280, 720),
    )
    private val BASELINE_PRESETS = listOf(ResolutionPreset.HD_720P, ResolutionPreset.FHD_1080P)

    private val cachedEncoderCaps: List<MediaCodecInfo.VideoCapabilities> by lazy {
        queryEncoderVideoCapabilities()
    }
    private val cachedMaxEncoderSize: Size by lazy { computeMaxEncoderVideoSize() }

    /** Returns the maximum `(width, height)` supported by regular AVC/HEVC video encoders. */
    fun maxEncoderVideoSize(): Size = cachedMaxEncoderSize

    /** Returns all supported [ResolutionPreset] values, falling back to 720p/1080p if detection fails. */
    fun supportedPresets(context: Context): List<ResolutionPreset> {
        val caps = cachedEncoderCaps
        if (caps.isEmpty()) return BASELINE_PRESETS
        val supported = ResolutionPreset.entries.filter { preset ->
            caps.any { it.isSizeSupported(preset.width, preset.height) }
        }
        return supported.ifEmpty { BASELINE_PRESETS }
    }

    /** Clamps [requested] to a supported preset on this device, choosing the largest supported <= requested. */
    fun clampPreset(context: Context, requested: ResolutionPreset): ResolutionPreset {
        val supported = supportedPresets(context)
        if (requested in supported) return requested
        return supported.lastOrNull { it.ordinal <= requested.ordinal } ?: supported.first()
    }

    /**
     * Checks whether the camera matching [lensFacing] exposes a 4:3 or 3:2 [MediaRecorder] stream
     * with short side >= [minShortSide] that is also supported by a device video encoder.
     */
    fun has4by3CameraStream(context: Context, lensFacing: Int, minShortSide: Int = 1080): Boolean = runCatching {
        val manager = context.applicationContext.getSystemService(CameraManager::class.java) ?: return false
        val encoderCaps = cachedEncoderCaps
        if (encoderCaps.isEmpty()) return false
        val targetFacing = when (lensFacing) {
            CameraSelector.LENS_FACING_FRONT -> CameraCharacteristics.LENS_FACING_FRONT
            CameraSelector.LENS_FACING_BACK -> CameraCharacteristics.LENS_FACING_BACK
            else -> CameraCharacteristics.LENS_FACING_BACK
        }
        val primaryId = manager.cameraIdList.firstOrNull { cameraId ->
            manager.getCameraCharacteristics(cameraId).get(CameraCharacteristics.LENS_FACING) == targetFacing
        } ?: return false
        val characteristics = manager.getCameraCharacteristics(primaryId)
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return false
        val sizes = map.getOutputSizes(MediaRecorder::class.java) ?: return false
        sizes.any { size ->
            val longSide = maxOf(size.width, size.height)
            val shortSide = minOf(size.width, size.height)
            if (shortSide < minShortSide || shortSide <= 0) return@any false
            val ratio = longSide.toFloat() / shortSide.toFloat()
            ratio in 1.28f..1.55f &&
                encoderCaps.any { it.isSizeSupported(size.width, size.height) }
        }
    }.getOrDefault(false)

    private fun computeMaxEncoderVideoSize(): Size {
        val capsList = cachedEncoderCaps
        if (capsList.isEmpty()) return Size(1920, 1080)
        var best = Size(1920, 1080)
        var bestArea = 0L
        for (caps in capsList) {
            for (size in candidateSizesFor(caps)) {
                val area = size.width.toLong() * size.height.toLong()
                if (area > bestArea) {
                    bestArea = area
                    best = size
                }
            }
        }
        return if (bestArea > 0L) best else Size(1920, 1080)
    }

    private fun candidateSizesFor(caps: MediaCodecInfo.VideoCapabilities): List<Size> = buildList {
        for (standard in STANDARD_SIZES) {
            if (caps.isSizeSupported(standard.width, standard.height)) add(standard)
        }
        val upperW = caps.supportedWidths.upper
        val upperH = caps.supportedHeights.upper
        if (upperW > 0 && upperH > 0) {
            if (caps.isSizeSupported(upperW, upperH)) {
                add(Size(upperW, upperH))
            } else {
                runCatching { caps.getSupportedHeightsFor(upperW).upper }.getOrNull()?.let { maxHForUpperW ->
                    if (caps.isSizeSupported(upperW, maxHForUpperW)) add(Size(upperW, maxHForUpperW))
                }
                runCatching { caps.getSupportedWidthsFor(upperH).upper }.getOrNull()?.let { maxWForUpperH ->
                    if (caps.isSizeSupported(maxWForUpperH, upperH)) add(Size(maxWForUpperH, upperH))
                }
            }
        }
    }

    private fun queryEncoderVideoCapabilities(): List<MediaCodecInfo.VideoCapabilities> = runCatching {
        val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        val capsWithKind = infos
            .asSequence()
            .filter { info ->
                info.isEncoder && (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !info.isAlias)
            }
            .flatMap { info ->
                val isSw = isSoftwareCodec(info)
                info.supportedTypes
                    .asSequence()
                    .filter { it.lowercase(Locale.ROOT) in VIDEO_MIME_TYPES }
                    .mapNotNull { mime ->
                        runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
                    }
                    .map { caps -> isSw to caps }
            }
            .toList()
        val hardware = capsWithKind.filterNot { it.first }.map { it.second }
        hardware.ifEmpty { capsWithKind.map { it.second } }
    }.getOrDefault(emptyList())

    private fun isSoftwareCodec(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return info.isSoftwareOnly
        }
        val name = info.name.lowercase(Locale.ROOT)
        return name.startsWith("omx.google.") || name.startsWith("c2.android.")
    }
}
