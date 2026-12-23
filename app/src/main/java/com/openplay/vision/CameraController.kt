package com.openplay.vision

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.core.ZoomState
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * CameraX, analysis only: frames go straight to pose detection and are never shown or stored.
 * The front camera is the default (the phone sits by the TV facing the player); the back camera
 * sees more of the room on most phones. When [wideLens] is on, the controller automatically picks
 * the widest available lens and zooms out to its minimum optical ratio (e.g. 0.7x front, 0.5x rear)
 * so players standing closer to the TV stay fully in view.
 */
class CameraController(private val context: Context, private val owner: LifecycleOwner) {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "openplay-camera").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private var provider: ProcessCameraProvider? = null
    private var boundCamera: Camera? = null
    private var zoomLiveData: LiveData<ZoomState>? = null
    private var zoomObserver: Observer<ZoomState>? = null

    /** The zoom ratio currently applied (e.g. 0.5 on rear ultra-wide, 0.7 on front wide, 1.0 normal). */
    @Volatile var activeZoomRatio: Float = 1f
        private set
    /** The widest zoom ratio supported by the currently bound camera. */
    @Volatile var minZoomRatio: Float = 1f
        private set

    /** Starts [analyzer] on the chosen camera. Returns false if that camera doesn't exist. */
    suspend fun start(analyzer: ImageAnalysis.Analyzer, front: Boolean, wideLens: Boolean = true): Boolean {
        val p = provider ?: awaitProvider().also { provider = it }
        val wantedFacing = if (front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
        val fallbackFacing = if (front) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
        val selector = when {
            p.hasCamera(if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA) ->
                selectorFor(wantedFacing, wideLens)
            p.hasCamera(if (front) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA) ->
                selectorFor(fallbackFacing, wideLens)
            else -> return false
        }
        // Use higher resolution on wide/ultra-wide lenses so ML Kit keeps crisp joint tracking up close.
        val targetSize = if (wideLens) Size(960, 720) else Size(640, 480)
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(targetSize, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .build()
        analysis.setAnalyzer(executor, analyzer)
        val defaultSelector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        detachZoomObserver()
        p.unbindAll()
        val camera = try {
            p.bindToLifecycle(owner, selector, analysis)
        } catch (_: Throwable) {
            p.bindToLifecycle(owner, defaultSelector, analysis)
        }
        boundCamera = camera
        applyWideZoom(camera, wideLens)
        return true
    }

    /** Picks the widest camera for [lensFacing] when [wideLens] is on (handles separate ultra-wide IDs). */
    @OptIn(markerClass = [ExperimentalCamera2Interop::class])
    private fun selectorFor(lensFacing: Int, wideLens: Boolean): CameraSelector {
        val builder = CameraSelector.Builder().requireLensFacing(lensFacing)
        if (!wideLens) return builder.build()
        return builder.addCameraFilter { infos ->
            if (infos.size <= 1) infos else listOf(infos.minBy { effectiveWideScore(it) })
        }.build()
    }

    @OptIn(markerClass = [ExperimentalCamera2Interop::class])
    private fun effectiveWideScore(info: CameraInfo): Float {
        val minZoom = (info.zoomState.value?.minZoomRatio ?: 1f).coerceIn(0.5f, 1f)
        val focal = try {
            Camera2CameraInfo.from(info)
                .getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                ?.minOrNull() ?: 4f
        } catch (_: Throwable) {
            4f
        }
        return focal * minZoom
    }

    /** Zooms out to the camera's widest optical ratio (e.g. 0.5x rear / 0.7x front) when [wideLens] is on. */
    private fun applyWideZoom(camera: Camera, wideLens: Boolean) {
        detachZoomObserver()
        var applied = false
        fun sync(minZoom: Float) {
            minZoomRatio = minZoom
            val target = if (wideLens) minZoom.coerceIn(0.5f, 1f) else 1f
            activeZoomRatio = target
            camera.cameraControl.setZoomRatio(target)
        }
        val live = camera.cameraInfo.zoomState
        live.value?.let {
            sync(it.minZoomRatio)
            applied = true
        }
        val obs = Observer<ZoomState> { state ->
            minZoomRatio = state.minZoomRatio
            if (!applied) {
                applied = true
                sync(state.minZoomRatio)
            } else {
                activeZoomRatio = state.zoomRatio
            }
        }
        zoomLiveData = live
        zoomObserver = obs
        live.observe(owner, obs)
    }

    private fun detachZoomObserver() {
        val live = zoomLiveData
        val obs = zoomObserver
        if (live != null && obs != null) live.removeObserver(obs)
        zoomLiveData = null
        zoomObserver = null
    }

    fun stop() {
        detachZoomObserver()
        boundCamera = null
        provider?.unbindAll()
    }

    fun shutdown() {
        stop()
        executor.shutdown()
    }

    private suspend fun awaitProvider(): ProcessCameraProvider = suspendCancellableCoroutine { cont ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                cont.resume(future.get())
            } catch (t: Throwable) {
                cont.resumeWithException(t)
            }
        }, ContextCompat.getMainExecutor(context))
    }
}
