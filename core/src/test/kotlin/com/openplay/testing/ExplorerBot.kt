package com.openplay.testing

import com.openplay.pose.BodyPose
import com.openplay.pose.CameraImage
import com.openplay.pose.CameraImageSource
import com.openplay.pose.HandCursor
import com.openplay.pose.Joint
import com.openplay.pose.PoseSource
import kotlin.math.hypot

/**
 * A scripted player for the menu and the non-baseball games: a standing body whose hands, sideways
 * step and crouch are set by [script] every camera frame (in image coordinates: x 0..1 left to
 * right as the player sees themselves, y 0..1 bottom to top).
 */
class ExplorerBot(var poseHz: Float = 24f, var latencyNanos: Long = 60_000_000L) : PoseSource, CameraImageSource {

    var script: ExplorerBot.(seconds: Float) -> Unit = { handsDown() }
    /** Set true to synthesize a living-room camera image matching the bot's pose (used by Silly Mirrors tests). */
    var renderCameraImage = false

    var left = 0.4f to 0.42f
    var right = 0.6f to 0.42f
    /** Sideways step (image widths). */
    var shiftX = 0f
    /** Crouch (image heights the shoulders drop). */
    var duck = 0f

    private var lastPoseAt = 0L
    private var latest: BodyPose? = null
    private var image: CameraImage? = null
    private var imageFor: BodyPose? = null

    fun handsDown() { left = 0.42f + shiftX to 0.4f - duck; right = 0.58f + shiftX to 0.4f - duck }
    fun handsUp() { left = 0.4f + shiftX to 0.88f - duck; right = 0.6f + shiftX to 0.88f - duck }
    /** Arms crossed in an "X" across the chest: the hands-free exit-to-home gesture. */
    fun armsCrossed() { left = 0.58f + shiftX to SHOULDERS - 0.02f - duck; right = 0.42f + shiftX to SHOULDERS - 0.02f - duck }

    /** Puts the right hand where it points the menu cursor at (cx, cy) on a screen of [aspect]. */
    fun point(cx: Float, cy: Float, aspect: Float) {
        val (rx, ry) = HandCursor.wristFor(cx, cy, aspect)
        val a = IMAGE_ASPECT
        val sx = (0.5f + shiftX) * a
        val x = ((sx + rx * TORSO) / a).coerceIn(0.01f, 0.99f)
        val y = (SHOULDERS - duck + ry * TORSO).coerceIn(0.01f, 0.99f)
        right = x to y
        left = 0.42f + shiftX to 0.4f - duck
    }

    override fun latest(nowNanos: Long): BodyPose? {
        val captureAt = nowNanos - latencyNanos
        if (captureAt - lastPoseAt >= (1e9f / poseHz).toLong()) {
            lastPoseAt = captureAt
            script(captureAt / 1e9f)
            latest = pose(captureAt)
        }
        return latest
    }

    override fun latest(): CameraImage? {
        if (!renderCameraImage) return null
        val pose = latest ?: return image
        if (pose === imageFor) return image
        imageFor = pose
        val w = 192
        val h = 144
        val px = ByteArray(w * h * 4)
        val a = pose.imageAspect
        val nx = pose.x(Joint.NOSE)
        val ny = pose.y(Joint.NOSE)
        val lsx = pose.x(Joint.LEFT_SHOULDER); val lsy = pose.y(Joint.LEFT_SHOULDER)
        val rsx = pose.x(Joint.RIGHT_SHOULDER); val rsy = pose.y(Joint.RIGHT_SHOULDER)
        val shX = (lsx + rsx) * 0.5f
        val shY = (lsy + rsy) * 0.5f
        val hipY = (pose.y(Joint.LEFT_HIP) + pose.y(Joint.RIGHT_HIP)) * 0.5f
        for (y in 0 until h) {
            val v = 1f - (y + 0.5f) / h
            for (x in 0 until w) {
                val u = (x + 0.5f) / w
                // Warm living room backdrop with sunny window, couch, and hardwood floor.
                var r: Float; var g: Float; var b: Float
                if (v > 0.28f) {
                    r = 0.86f - v * 0.12f; g = 0.82f - v * 0.08f; b = 0.72f
                    if (u in 0.08f..0.28f && v in 0.48f..0.86f) { r = 0.52f; g = 0.78f; b = 0.98f }
                    if (u in 0.72f..0.92f && v in 0.52f..0.82f) { r = 0.95f; g = 0.72f; b = 0.35f }
                } else {
                    r = 0.56f; g = 0.40f; b = 0.26f
                }
                // Person: bright coral shirt, blue jeans, peach face with dark eyes & smile.
                val dxTorso = (u - shX) * a
                if (v in hipY..shY + 0.02f && kotlin.math.abs(dxTorso) < 0.11f) {
                    r = 0.95f; g = 0.32f; b = 0.36f
                } else if (v in 0.06f..hipY && kotlin.math.abs(dxTorso) < 0.095f) {
                    r = 0.22f; g = 0.42f; b = 0.82f
                }
                val headDist = hypot((u - nx) * a, v - ny)
                if (headDist < 0.105f) {
                    r = 0.96f; g = 0.78f; b = 0.62f
                    if (v > ny + 0.045f) { r = 0.32f; g = 0.20f; b = 0.12f } // hair
                    if (hypot((u - nx) * a + 0.032f, v - (ny + 0.01f)) < 0.016f ||
                        hypot((u - nx) * a - 0.032f, v - (ny + 0.01f)) < 0.016f
                    ) { r = 0.1f; g = 0.1f; b = 0.15f }
                    if (kotlin.math.abs(hypot((u - nx) * a, v - (ny - 0.02f)) - 0.035f) < 0.01f && v < ny - 0.02f) {
                        r = 0.75f; g = 0.18f; b = 0.22f
                    }
                }
                val o = (y * w + x) * 4
                px[o] = (r * 255).toInt().coerceIn(0, 255).toByte()
                px[o + 1] = (g * 255).toInt().coerceIn(0, 255).toByte()
                px[o + 2] = (b * 255).toInt().coerceIn(0, 255).toByte()
                px[o + 3] = -1
            }
        }
        image = CameraImage(w, h, px, pose.timestampNanos)
        return image
    }

    /** Leaning sideways: the shoulders and head move this far (image widths) over still hips. */
    var lean = 0f

    private fun pose(t: Long): BodyPose {
        val hx = 0.5f + shiftX
        val cx = hx + lean
        val sh = SHOULDERS - duck
        val hip = HIPS - duck * 0.5f
        val p = HashMap<Joint, Pair<Float, Float>>()
        p[Joint.NOSE] = cx to sh + 0.14f
        p[Joint.LEFT_SHOULDER] = cx - 0.07f to sh
        p[Joint.RIGHT_SHOULDER] = cx + 0.07f to sh
        p[Joint.LEFT_HIP] = hx - 0.05f to hip
        p[Joint.RIGHT_HIP] = hx + 0.05f to hip
        p[Joint.LEFT_KNEE] = hx - 0.06f to 0.2f
        p[Joint.RIGHT_KNEE] = hx + 0.06f to 0.2f
        p[Joint.LEFT_ANKLE] = hx - 0.06f to 0.06f
        p[Joint.RIGHT_ANKLE] = hx + 0.06f to 0.06f
        p[Joint.LEFT_WRIST] = left
        p[Joint.RIGHT_WRIST] = right
        p[Joint.LEFT_ELBOW] = (cx - 0.07f + left.first) / 2f - 0.02f to (sh + left.second) / 2f - 0.02f
        p[Joint.RIGHT_ELBOW] = (cx + 0.07f + right.first) / 2f + 0.02f to (sh + right.second) / 2f - 0.02f
        return BodyPose.of(p.filterValues { it.first in 0f..1f && it.second in 0f..1f }, IMAGE_ASPECT, t)
    }

    companion object {
        const val IMAGE_ASPECT = 4f / 3f
        const val SHOULDERS = 0.62f
        const val HIPS = 0.35f
        const val TORSO = 0.27f
    }
}
