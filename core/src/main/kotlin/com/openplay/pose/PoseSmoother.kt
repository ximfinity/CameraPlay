package com.openplay.pose

import kotlin.math.PI
import kotlin.math.abs

/**
 * Takes the shake out of camera tracking with a One Euro filter per joint (Casiez et al., 2012):
 * heavy smoothing while a joint is still or slow, so a standing player doesn't jitter, and
 * little smoothing (little lag) when it moves fast, so a swing still comes through on time.
 */
class PoseSmoother(
    /** Cutoff (Hz) when still: lower = smoother but laggier. */
    var minCutoff: Float = 1.2f,
    /** How fast the cutoff rises with speed (per image-unit/s). */
    var beta: Float = 8f,
) {
    private class Axis {
        var x = 0f
        var dx = 0f
        var init = false
    }

    private val ax = Array(BodyPose.COUNT) { Axis() }
    private val ay = Array(BodyPose.COUNT) { Axis() }
    private var lastNanos = 0L

    fun reset() {
        ax.forEach { it.init = false }
        ay.forEach { it.init = false }
        lastNanos = 0L
    }

    /** Returns a smoothed copy of [pose]. Joints that drop out restart their filter when seen again. */
    fun smooth(pose: BodyPose): BodyPose {
        val dt = if (lastNanos == 0L) 1f / 30f else ((pose.timestampNanos - lastNanos) / 1e9f).coerceIn(1e-3f, 0.5f)
        lastNanos = pose.timestampNanos
        val x = FloatArray(BodyPose.COUNT)
        val y = FloatArray(BodyPose.COUNT)
        for (i in 0 until BodyPose.COUNT) {
            if (pose.score[i] < BodyPose.MIN_SCORE) {
                ax[i].init = false; ay[i].init = false
                x[i] = pose.x[i]; y[i] = pose.y[i]
                continue
            }
            x[i] = filter(ax[i], pose.x[i], dt)
            y[i] = filter(ay[i], pose.y[i], dt)
        }
        return BodyPose(x, y, pose.score.copyOf(), pose.imageAspect, pose.timestampNanos)
    }

    private fun filter(a: Axis, v: Float, dt: Float): Float {
        if (!a.init) {
            a.init = true
            a.x = v
            a.dx = 0f
            return v
        }
        val dRaw = (v - a.x) / dt
        a.dx += (dRaw - a.dx) * alpha(D_CUTOFF, dt)
        val cutoff = minCutoff + beta * abs(a.dx)
        a.x += (v - a.x) * alpha(cutoff, dt)
        return a.x
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }

    private companion object {
        const val D_CUTOFF = 2.5f
    }
}
