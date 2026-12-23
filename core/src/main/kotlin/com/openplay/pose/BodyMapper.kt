package com.openplay.pose

import com.openplay.util.approach
import kotlin.math.hypot

/**
 * Places the player's body on screen as a "ghost" standing at a fixed spot (the batter's box),
 * however far from the camera they stand or where they are in the frame. The anchor (hip centre)
 * and scale (torso length) are smoothed slowly, so moving closer or stepping sideways glides the
 * ghost back into place while fast arm movements such as a swing come through untouched.
 *
 * Screen coordinates are the games' world units: x in [0, aspect], y in [0, 1] (bottom to top).
 */
class BodyMapper {

    /** Where the hip centre is drawn, as (x offset from screen centre, y). */
    var anchorOffsetX = 0f
    var anchorY = 0.12f
    /** Drawn shoulder-to-hip length in screen heights. */
    var torsoOnScreen = 0.26f

    val sx = FloatArray(BodyPose.COUNT)
    val sy = FloatArray(BodyPose.COUNT)
    val visible = BooleanArray(BodyPose.COUNT)

    /** True when the last pose had a usable torso. */
    var hasBody = false
        private set
    var lastTimestamp = 0L
        private set

    private var hipX = 0f
    private var hipY = 0f
    private var torso = 0f
    private var initialised = false

    fun reset() {
        initialised = false
        hasBody = false
        visible.fill(false)
    }

    /**
     * Maps [pose] to the screen of the given [aspect]. Returns the hand sample for swing
     * detection, or null if no hand is visible.
     */
    fun update(pose: BodyPose, aspect: Float): HandSample? {
        val a = pose.imageAspect
        fun px(j: Joint) = pose.x(j) * a
        fun py(j: Joint) = pose.y(j)

        val shoulders = center(pose, Joint.LEFT_SHOULDER, Joint.RIGHT_SHOULDER, a)
        val hips = center(pose, Joint.LEFT_HIP, Joint.RIGHT_HIP, a)
        if (shoulders == null) {
            hasBody = false
            visible.fill(false)
            return null
        }
        // Hips are often out of frame for a child standing close: estimate them from the shoulders.
        val shoulderWidth = if (pose.visible(Joint.LEFT_SHOULDER) && pose.visible(Joint.RIGHT_SHOULDER))
            hypot(px(Joint.LEFT_SHOULDER) - px(Joint.RIGHT_SHOULDER), py(Joint.LEFT_SHOULDER) - py(Joint.RIGHT_SHOULDER)) else 0f
        val torsoNow = when {
            hips != null -> hypot(shoulders[0] - hips[0], shoulders[1] - hips[1])
            shoulderWidth > 0f -> shoulderWidth * 1.35f
            else -> if (initialised) torso else 0.3f
        }.coerceAtLeast(0.03f)
        val hipNowX = hips?.get(0) ?: shoulders[0]
        val hipNowY = hips?.get(1) ?: (shoulders[1] - torsoNow)

        val dt = if (lastTimestamp == 0L) 0f else ((pose.timestampNanos - lastTimestamp) / 1e9f).coerceIn(0f, 1f)
        if (!initialised || dt > 0.75f) {
            hipX = hipNowX; hipY = hipNowY; torso = torsoNow
            initialised = true
        } else {
            val k = approach(ANCHOR_RATE, dt)
            hipX += (hipNowX - hipX) * k
            hipY += (hipNowY - hipY) * k
            torso += (torsoNow - torso) * approach(SCALE_RATE, dt)
        }
        lastTimestamp = pose.timestampNanos
        hasBody = true

        val scale = torsoOnScreen / torso
        val ax = aspect / 2f + anchorOffsetX
        for (j in Joint.entries) {
            val i = j.ordinal
            visible[i] = pose.visible(j)
            sx[i] = ax + (px(j) - hipX) * scale
            sy[i] = anchorY + (py(j) - hipY) * scale
        }

        // Hands: both wrists together hold the bat; one visible wrist will do.
        val lw = visible[Joint.LEFT_WRIST.ordinal]
        val rw = visible[Joint.RIGHT_WRIST.ordinal]
        if (!lw && !rw) return null
        val hx = avg(lw, sx[Joint.LEFT_WRIST.ordinal], rw, sx[Joint.RIGHT_WRIST.ordinal])
        val hy = avg(lw, sy[Joint.LEFT_WRIST.ordinal], rw, sy[Joint.RIGHT_WRIST.ordinal])
        val le = visible[Joint.LEFT_ELBOW.ordinal]
        val re = visible[Joint.RIGHT_ELBOW.ordinal]
        val (bx, by) = if (le || re) {
            avg(le, sx[Joint.LEFT_ELBOW.ordinal], re, sx[Joint.RIGHT_ELBOW.ordinal]) to
                avg(le, sy[Joint.LEFT_ELBOW.ordinal], re, sy[Joint.RIGHT_ELBOW.ordinal])
        } else {
            sx[Joint.LEFT_SHOULDER.ordinal] * 0.5f + sx[Joint.RIGHT_SHOULDER.ordinal] * 0.5f to
                sy[Joint.LEFT_SHOULDER.ordinal] * 0.5f + sy[Joint.RIGHT_SHOULDER.ordinal] * 0.5f
        }
        return HandSample.toward(pose.timestampNanos, hx, hy, hx - bx, hy - by, torsoOnScreen, levelAt(hy))
    }

    /** Height on the drawn body as a fraction of the torso: 0 = hips, 1 = shoulders. */
    fun levelAt(screenY: Float) = (screenY - anchorY) / torsoOnScreen

    /** Both hands above the head: the "I'm ready" gesture. */
    fun handsUp(): Boolean {
        if (!hasBody) return false
        val nose = Joint.NOSE.ordinal
        val headY = if (visible[nose]) sy[nose] else maxOf(sy[Joint.LEFT_SHOULDER.ordinal], sy[Joint.RIGHT_SHOULDER.ordinal]) + torsoOnScreen * 0.35f
        val l = Joint.LEFT_WRIST.ordinal
        val r = Joint.RIGHT_WRIST.ordinal
        return visible[l] && visible[r] && sy[l] > headY && sy[r] > headY
    }

    /**
     * Both forearms crossed in an "X" over the chest: the hands-free "go home" gesture.
     * Invariant to camera mirroring because wrist order is compared against shoulder order.
     */
    fun armsCrossed(): Boolean {
        if (!hasBody) return false
        val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
        val le = Joint.LEFT_ELBOW.ordinal; val re = Joint.RIGHT_ELBOW.ordinal
        val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
        if (!visible[ls] || !visible[rs] || !visible[lw] || !visible[rw]) return false
        val shoulderDx = sx[rs] - sx[ls]
        val shoulderSpan = kotlin.math.abs(shoulderDx)
        if (shoulderSpan < torsoOnScreen * 0.18f) return false
        val sDir = if (shoulderDx > 0f) 1f else -1f
        val shY = (sy[ls] + sy[rs]) * 0.5f
        val hipY = anchorY
        val t = torsoOnScreen
        val minY = hipY + t * 0.42f
        val maxY = shY + t * 0.38f
        if (sy[lw] !in minY..maxY || sy[rw] !in minY..maxY) return false
        val crossSpan = (sx[lw] - sx[rw]) * sDir
        if (crossSpan < shoulderSpan * 0.25f) return false
        val cx = (sx[ls] + sx[rs]) * 0.5f
        val maxReach = shoulderSpan * 0.95f + t * 0.2f
        if (kotlin.math.abs(sx[lw] - cx) > maxReach || kotlin.math.abs(sx[rw] - cx) > maxReach) return false
        if (visible[le] && visible[re] && (sx[re] - sx[le]) * sDir < 0f) return false
        return true
    }

    private fun avg(a: Boolean, av: Float, b: Boolean, bv: Float) = when {
        a && b -> (av + bv) * 0.5f
        a -> av
        else -> bv
    }

    private fun center(pose: BodyPose, l: Joint, r: Joint, a: Float): FloatArray? {
        val lv = pose.visible(l)
        val rv = pose.visible(r)
        if (!lv && !rv) return null
        return floatArrayOf(avg(lv, pose.x(l) * a, rv, pose.x(r) * a), avg(lv, pose.y(l), rv, pose.y(r)))
    }

    private companion object {
        const val ANCHOR_RATE = 1.2f
        const val SCALE_RATE = 0.8f
    }
}
