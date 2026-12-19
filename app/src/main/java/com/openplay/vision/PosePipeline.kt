package com.openplay.vision

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions
import com.openplay.pose.BodyPose
import com.openplay.pose.Joint
import com.openplay.pose.PoseSource
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Camera frames -> ML Kit pose detection -> [BodyPose] for the games.
 *
 * CameraX hands frames to a one-slot channel; detection runs in a coroutine and suspends on ML
 * Kit's Task, so neither the camera thread nor the render thread ever blocks, and a frame that
 * arrives while one is being processed is dropped (the game always gets a recent pose).
 *
 * Each pose is stamped with when its frame arrived (System.nanoTime, the render loop's clock),
 * so the game can tell where the ball was at that moment even though detection takes a while.
 */
class PosePipeline : ImageAnalysis.Analyzer, PoseSource {

    /** Mirror left/right so the player's skeleton moves like their reflection. */
    @Volatile var mirror = true

    @Volatile var lastInferenceMs = 0L
        private set
    @Volatile var posesPerSecond = 0f
        private set

    private val latest = AtomicReference<BodyPose?>(null)
    private val detector by lazy {
        PoseDetection.getClient(PoseDetectorOptions.Builder().setDetectorMode(PoseDetectorOptions.STREAM_MODE).build())
    }

    private class Frame(val proxy: ImageProxy, val arrivedNanos: Long)

    @Volatile private var frames: Channel<Frame>? = null
    private var job: Job? = null
    private var countStart = 0L
    private var count = 0

    override fun latest(nowNanos: Long): BodyPose? {
        val p = latest.get() ?: return null
        return if (nowNanos - p.timestampNanos > STALE_NANOS) null else p
    }

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        val channel = Channel<Frame>(1)
        frames = channel
        job = scope.launch(Dispatchers.Default) {
            for (frame in channel) {
                try {
                    process(frame)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(TAG, "Frame failed", t)
                } finally {
                    frame.proxy.close()
                }
            }
        }
    }

    fun stop() {
        val channel = frames
        frames = null
        channel?.close()
        job?.cancel()
        job = null
        while (true) channel?.tryReceive()?.getOrNull()?.proxy?.close() ?: break
        latest.set(null)
    }

    override fun analyze(image: ImageProxy) {
        // Frames reach the analyzer a few tens of ms after exposure.
        val arrived = System.nanoTime() - FRAME_DELAY_NANOS
        val channel = frames
        if (channel == null || !channel.trySend(Frame(image, arrived)).isSuccess) image.close()
    }

    @OptIn(ExperimentalGetImage::class)
    private suspend fun process(frame: Frame) {
        val proxy = frame.proxy
        val media = proxy.image ?: return
        val rotation = proxy.imageInfo.rotationDegrees
        val input = InputImage.fromMediaImage(media, rotation)
        val w = (if (rotation % 180 == 0) proxy.width else proxy.height).toFloat()
        val h = (if (rotation % 180 == 0) proxy.height else proxy.width).toFloat()
        val started = SystemClock.elapsedRealtime()
        val pose = detector.process(input).await()
        lastInferenceMs = SystemClock.elapsedRealtime() - started
        latest.set(convert(pose, w, h, frame.arrivedNanos))

        count++
        val now = System.nanoTime()
        if (now - countStart > 1_000_000_000L) {
            posesPerSecond = count * 1e9f / (now - countStart)
            count = 0
            countStart = now
        }
    }

    private fun convert(pose: Pose, w: Float, h: Float, nanos: Long): BodyPose? {
        if (pose.allPoseLandmarks.isEmpty()) return null
        val n = BodyPose.COUNT
        val x = FloatArray(n)
        val y = FloatArray(n)
        val s = FloatArray(n)
        for (j in Joint.entries) {
            val lm = pose.getPoseLandmark(LANDMARKS[j.ordinal]) ?: continue
            val nx = lm.position.x / w
            x[j.ordinal] = if (mirror) 1f - nx else nx
            y[j.ordinal] = 1f - lm.position.y / h
            s[j.ordinal] = lm.inFrameLikelihood
        }
        return BodyPose(x, y, s, w / h, nanos)
    }

    fun close() {
        stop()
        detector.close()
    }

    private companion object {
        const val TAG = "PosePipeline"
        const val STALE_NANOS = 500_000_000L
        const val FRAME_DELAY_NANOS = 30_000_000L

        /** ML Kit landmark for each [Joint], in [Joint] order. */
        val LANDMARKS = intArrayOf(
            PoseLandmark.NOSE,
            PoseLandmark.LEFT_SHOULDER, PoseLandmark.RIGHT_SHOULDER,
            PoseLandmark.LEFT_ELBOW, PoseLandmark.RIGHT_ELBOW,
            PoseLandmark.LEFT_WRIST, PoseLandmark.RIGHT_WRIST,
            PoseLandmark.LEFT_HIP, PoseLandmark.RIGHT_HIP,
            PoseLandmark.LEFT_KNEE, PoseLandmark.RIGHT_KNEE,
            PoseLandmark.LEFT_ANKLE, PoseLandmark.RIGHT_ANKLE,
        )
    }
}
