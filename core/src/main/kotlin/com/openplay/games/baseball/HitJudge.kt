package com.openplay.games.baseball

import com.openplay.pose.HandSample
import com.openplay.pose.Swing
import com.openplay.three.Camera3D
import com.openplay.three.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sign
import kotlin.random.Random

/** How a swing met the ball. */
class Contact(
    /** Seconds the swing was early (negative) or late (positive) relative to the plate. */
    val timingError: Float,
    val exitSpeed: Float,
    val launchDegrees: Float,
    val sprayDegrees: Float,
    /** Seconds after release that contact happened. */
    val pitchTime: Float,
    /** 0..1, how square the hit was (1 = perfect). */
    val quality: Float,
)

/**
 * Decides whether a swing connects with a pitch, and how the ball comes off the bat. Kept apart
 * from the game loop so it can be tested on its own.
 *
 * The bat is drawn (and tested) as a stick from just behind the hands out along the forearms,
 * [BAT_LENGTH] torsos long. The pitch is projected with the same camera the player sees, so
 * "what you see is what you hit".
 */
object HitJudge {
    const val BAT_LENGTH = 1.45f
    private const val HANDLE = 0.12f

    /**
     * Tests the bat's sweep from [prev] to [cur] against [pitch], released at [releaseNanos].
     * Returns the contact, or null for a miss (or a sample outside the timing window).
     */
    fun judge(
        pitch: Pitch, releaseNanos: Long, swing: Swing, prev: HandSample, cur: HandSample,
        camera: Camera3D, config: BaseballConfig, rng: Random,
    ): Contact? {
        val t = (cur.nanos - releaseNanos) / 1e9f
        val error = t - pitch.timeToPlate
        if (abs(error) > config.timingWindow) return null

        val ball = pitch.positionAt(t, Vec3())
        val proj = FloatArray(4)
        if (!camera.project(ball, proj)) return null
        // Vertical offset of the bat's sweet spot from the ball, in torsos (+ = bat above the ball).
        var offset = 0f
        if (config.needsContact) {
            val radius = Field.BALL_RADIUS * proj[3]
            val reach = config.contactSlack + radius
            var best = Float.MAX_VALUE
            var bestOffset = 0f
            // Sweep: the bat between the two samples, at a few in-between positions.
            for (i in 0..STEPS) {
                val k = i / STEPS.toFloat()
                val hx = prev.x + (cur.x - prev.x) * k
                val hy = prev.y + (cur.y - prev.y) * k
                val dx = prev.dirX + (cur.dirX - prev.dirX) * k
                val dy = prev.dirY + (cur.dirY - prev.dirY) * k
                val dl = hypot(dx, dy).coerceAtLeast(1e-4f)
                val len = cur.scale * BAT_LENGTH
                val x0 = hx - dx / dl * cur.scale * HANDLE
                val y0 = hy - dy / dl * cur.scale * HANDLE
                val x1 = hx + dx / dl * len
                val y1 = hy + dy / dl * len
                val d = segmentDistance(proj[0], proj[1], x0, y0, x1, y1)
                if (d < best) {
                    best = d
                    bestOffset = closestY(proj[0], proj[1], x0, y0, x1, y1) - proj[1]
                }
            }
            if (best > reach) return null
            offset = bestOffset / cur.scale
        }

        val timing = (abs(error) / config.timingWindow).coerceIn(0f, 1f)
        val quality = 1f - timing.pow(1.5f) * 0.55f
        val power = (swing.peakSpeed / 7f).coerceIn(0.55f, 1.35f)
        val exit = (15f + 19f * power * quality) * config.power

        val upSwing = if (swing.peakSpeed > 0f) swing.peakVy / swing.peakSpeed else 0f
        // Under the ball (bat below it) lifts it; on top of it chops it down.
        val launch = (20f + upSwing * 22f - offset * 60f + (rng.nextFloat() - 0.5f) * 12f)
            .coerceIn(config.minLaunch, config.maxLaunch)

        // Early swings pull the ball, late ones go the other way. Which way is "pull" depends on
        // the direction of the swing: the mirrored view means a right-hander swings right-to-left.
        val hand = if (swing.peakVx == 0f) 1f else -sign(swing.peakVx)
        val norm = (error / config.timingWindow).coerceIn(-1f, 1f)
        val maxSpray = if (config.needsContact) 52f else 38f
        val spray = (norm * maxSpray * hand + (rng.nextFloat() - 0.5f) * 14f).coerceIn(-70f, 70f)
        return Contact(error, exit, launch, spray, t, quality)
    }

    fun segmentDistance(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val (cx, cy) = closest(px, py, x0, y0, x1, y1)
        return hypot(px - cx, py - cy)
    }

    private fun closestY(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float) = closest(px, py, x0, y0, x1, y1).second

    private fun closest(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float): Pair<Float, Float> {
        val vx = x1 - x0
        val vy = y1 - y0
        val l2 = vx * vx + vy * vy
        val t = if (l2 < 1e-10f) 0f else (((px - x0) * vx + (py - y0) * vy) / l2).coerceIn(0f, 1f)
        return (x0 + vx * t) to (y0 + vy * t)
    }

    private const val STEPS = 6
}
