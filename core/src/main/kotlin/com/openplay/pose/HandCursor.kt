package com.openplay.pose

import com.openplay.util.approach
import kotlin.math.hypot

/**
 * A pointer driven by a raised hand, for menus: the hand's position relative to the shoulders is
 * stretched to cover the whole screen, so reaching out to the side or up over the head gets to
 * the corners without walking. The higher hand drives it (with a little stickiness so it doesn't
 * flip between hands). A finger on the phone screen takes over while it's down.
 *
 * Screen units: x in [0, aspect], y in [0, 1].
 */
class HandCursor {
    var x = 0f
        private set
    var y = 0f
        private set
    /** True while a hand is raised (or a finger is down). */
    var active = false
        private set
    /** True if the left hand (as the player sees it) is the one pointing. */
    var left = false
        private set
    private var initialised = false

    fun reset() {
        active = false
        initialised = false
    }

    fun update(pose: BodyPose?, fingerDown: Boolean, fingerX: Float, fingerY: Float, aspect: Float, dt: Float) {
        if (fingerDown) {
            x = fingerX; y = fingerY; active = true; initialised = true
            return
        }
        if (pose == null) {
            active = false
            return
        }
        val a = pose.imageAspect
        fun px(j: Joint) = pose.x(j) * a
        fun py(j: Joint) = pose.y(j)
        val ls = Joint.LEFT_SHOULDER; val rs = Joint.RIGHT_SHOULDER
        if (!pose.visible(ls) || !pose.visible(rs)) { active = false; return }
        val sx = (px(ls) + px(rs)) / 2f
        val sy = (py(ls) + py(rs)) / 2f
        val hipsSeen = pose.visible(Joint.LEFT_HIP) && pose.visible(Joint.RIGHT_HIP)
        val torso = if (hipsSeen) hypot(sx - (px(Joint.LEFT_HIP) + px(Joint.RIGHT_HIP)) / 2f, sy - (py(Joint.LEFT_HIP) + py(Joint.RIGHT_HIP)) / 2f)
        else hypot(px(ls) - px(rs), py(ls) - py(rs)) * 1.35f
        if (torso < 0.02f) { active = false; return }

        // Which hand points: the higher one, unless the current one is still nearly as high.
        val lw = Joint.LEFT_WRIST; val rw = Joint.RIGHT_WRIST
        val lv = pose.visible(lw); val rv = pose.visible(rw)
        if (!lv && !rv) { active = false; return }
        val useLeft = when {
            lv && !rv -> true
            rv && !lv -> false
            left -> py(lw) > py(rw) - torso * 0.15f
            else -> py(lw) > py(rw) + torso * 0.15f
        }
        val w = if (useLeft) lw else rw
        val relX = (px(w) - sx) / torso
        val relY = (py(w) - sy) / torso
        // A hand hanging down by the hips isn't pointing at anything.
        val raised = relY > -0.65f
        if (!raised) { active = false; return }
        left = useLeft
        val tx = (aspect / 2f + relX * aspect * 0.42f).coerceIn(0f, aspect)
        val ty = (0.5f + (relY + 0.1f) * 0.6f).coerceIn(0f, 1f)
        if (!initialised || !active) {
            x = tx; y = ty; initialised = true
        } else {
            val k = approach(16f, dt)
            x += (tx - x) * k
            y += (ty - y) * k
        }
        active = true
    }

    /** Where a wrist must be (image units, relative to the shoulder midpoint, in torsos) to point at (cx, cy). */
    companion object {
        fun wristFor(cx: Float, cy: Float, aspect: Float): Pair<Float, Float> =
            ((cx - aspect / 2f) / (aspect * 0.42f)) to ((cy - 0.5f) / 0.6f - 0.1f)
    }
}
