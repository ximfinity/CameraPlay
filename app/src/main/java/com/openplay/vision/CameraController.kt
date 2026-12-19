package com.openplay.vision

import android.content.Context
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * CameraX, analysis only: frames go straight to pose detection and are never shown or stored.
 * The front camera is the default (the phone sits by the TV facing the player); the back camera
 * sees more of the room on most phones.
 */
class CameraController(private val context: Context, private val owner: LifecycleOwner) {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "openplay-camera").apply { priority = Thread.NORM_PRIORITY - 1 }
    }
    private var provider: ProcessCameraProvider? = null

    /** Starts [analyzer] on the chosen camera. Returns false if that camera doesn't exist. */
    suspend fun start(analyzer: ImageAnalysis.Analyzer, front: Boolean): Boolean {
        val p = provider ?: awaitProvider().also { provider = it }
        val wanted = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val selector = when {
            p.hasCamera(wanted) -> wanted
            p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
            p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
            else -> return false
        }
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build(),
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
            .build()
        analysis.setAnalyzer(executor, analyzer)
        p.unbindAll()
        p.bindToLifecycle(owner, selector, analysis)
        return true
    }

    fun stop() {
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
