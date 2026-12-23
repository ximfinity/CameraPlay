package com.openplay.testing

import com.openplay.pose.BodyPose
import com.openplay.pose.HandCursor
import com.openplay.pose.Joint
import com.openplay.pose.PoseSource

/**
 * A scripted player for the menu and the non-baseball games: a standing body whose hands, sideways
 * step and crouch are set by [script] every camera frame (in image coordinates: x 0..1 left to
 * right as the player sees themselves, y 0..1 bottom to top).
 */
class ExplorerBot(var poseHz: Float = 24f, var latencyNanos: Long = 60_000_000L) : PoseSource {

    var script: ExplorerBot.(seconds: Float) -> Unit = { handsDown() }

    var left = 0.4f to 0.42f
    var right = 0.6f to 0.42f
    /** Sideways step (image widths). */
    var shiftX = 0f
    /** Crouch (image heights the shoulders drop). */
    var duck = 0f

    private var lastPoseAt = 0L
    private var latest: BodyPose? = null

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
