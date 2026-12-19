package com.openplay.pose

import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Where the hands are at one moment, in screen units, and which way the bat points from them.
 * [scale] is the player's torso length on screen, so speeds can be measured in "torsos per
 * second" and mean the same for a small child and an adult.
 */
class HandSample(
    val nanos: Long,
    val x: Float,
    val y: Float,
    /** Unit vector from the hands toward the bat's tip. */
    val dirX: Float,
    val dirY: Float,
    val scale: Float,
    /** Hand height on the body: 0 = at the hips, 1 = at the shoulders. Sets how high the bat swings. */
    val level: Float = 0.6f,
) {
    companion object {
        fun toward(nanos: Long, x: Float, y: Float, dx: Float, dy: Float, scale: Float, level: Float = 0.6f): HandSample {
            val l = hypot(dx, dy)
            return if (l < 1e-5f) HandSample(nanos, x, y, 1f, 0f, scale, level) else HandSample(nanos, x, y, dx / l, dy / l, scale, level)
        }
    }
}

/** One sweep of the bat, from the hands speeding up to slowing down again. */
class Swing(val startNanos: Long) {
    var peakSpeed = 0f
        internal set
    var peakNanos = startNanos
        internal set
    /** Hand velocity at the peak, in torsos per second (screen axes, y up). */
    var peakVx = 0f
        internal set
    var peakVy = 0f
        internal set
    var endNanos = 0L
        internal set
    val samples = ArrayList<HandSample>()
    val finished get() = endNanos != 0L
}

/**
 * Detects swings from a stream of [HandSample]s: a swing starts when the hands move faster
 * than [startSpeed] torsos per second and ends when they slow below [endSpeed] (or after
 * [MAX_SWING_SECONDS]). Works at any sample rate; camera pose typically arrives at 15-30 Hz.
 */
class SwingDetector(
    var startSpeed: Float = 2.6f,
    var endSpeed: Float = 1.2f,
) {
    var current: Swing? = null
        private set
    /** Smoothed hand speed in torsos per second. */
    var speed = 0f
        private set
    var last: HandSample? = null
        private set
    private var slowSamples = 0
    private var cooldownUntil = 0L

    /** Feeds one sample; returns a swing the moment it starts (null otherwise). */
    fun add(s: HandSample): Swing? {
        val prev = last
        last = s
        if (prev == null) return null
        val dt = (s.nanos - prev.nanos) / 1e9f
        if (dt <= 0f) return null
        if (dt > MAX_GAP) {
            // Tracking dropped out: don't turn the jump into a swing.
            speed = 0f
            end(prev.nanos)
            return null
        }
        val vx = (s.x - prev.x) / dt / s.scale
        val vy = (s.y - prev.y) / dt / s.scale
        val raw = sqrt(vx * vx + vy * vy)
        speed = speed * 0.35f + raw * 0.65f

        val sw = current
        if (sw == null) {
            if (speed >= startSpeed && s.nanos >= cooldownUntil) {
                val n = Swing(prev.nanos)
                n.samples += prev
                n.samples += s
                n.peakSpeed = speed; n.peakNanos = s.nanos; n.peakVx = vx; n.peakVy = vy
                current = n
                slowSamples = 0
                return n
            }
            return null
        }
        sw.samples += s
        if (speed > sw.peakSpeed) {
            sw.peakSpeed = speed; sw.peakNanos = s.nanos; sw.peakVx = vx; sw.peakVy = vy
        }
        slowSamples = if (speed < endSpeed) slowSamples + 1 else 0
        if (slowSamples >= 2 || (s.nanos - sw.startNanos) / 1e9f > MAX_SWING_SECONDS) end(s.nanos)
        return null
    }

    private fun end(nanos: Long) {
        val sw = current ?: return
        sw.endNanos = nanos
        current = null
        cooldownUntil = nanos + COOLDOWN_NANOS
    }

    fun reset() {
        current = null
        last = null
        speed = 0f
        slowSamples = 0
    }

    private companion object {
        const val MAX_GAP = 0.3f
        const val MAX_SWING_SECONDS = 0.8f
        const val COOLDOWN_NANOS = 200_000_000L
    }
}
