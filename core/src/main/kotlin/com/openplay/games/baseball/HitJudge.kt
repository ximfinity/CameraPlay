package com.openplay.games.baseball

import com.openplay.pose.HandSample
import com.openplay.pose.Swing
import kotlin.math.abs
import kotlin.math.pow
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
    /** Bat height minus ball height at contact (m): + means the bat was over the ball. */
    val heightOffset: Float,
)

/**
 * Decides whether a swing connects with a pitch, and how the ball comes off the bat. Kept apart
 * from the game loop so it can be tested on its own.
 *
 * A swing "arrives" when the hands sweep across the middle of the body: that's when the cartoon
 * batter's bat is level across the plate. Its timing against the pitch reaching the plate
 * decides whether it's a hit, and early or late sends it to one field or the other. On the
 * harder levels the hands' height matters too: they set how high the bat swings, and it has to
 * meet the ball.
 */
object HitJudge {

    /** Height (m) of the cartoon batter's swing for a hand [level] (0 = hips, 1 = shoulders). */
    fun batHeight(level: Float) = (0.4f + 0.55f * level).coerceIn(0.15f, 1.5f)

    /**
     * Where between [prev] and [cur] (0..1) the hands crossed the body's middle at [centerX], or
     * -1 if they didn't.
     */
    fun crossing(prev: HandSample, cur: HandSample, centerX: Float): Float {
        val a = prev.x - centerX
        val b = cur.x - centerX
        if (a == b || (a > 0f) == (b > 0f) && a != 0f && b != 0f) return -1f
        return (a / (a - b)).coerceIn(0f, 1f)
    }

    /**
     * Judges a swing whose hands crossed the middle at [crossNanos] at hand [level], against
     * [pitch] released at [releaseNanos]. Returns the contact, or null for a miss.
     */
    fun judge(
        pitch: Pitch, releaseNanos: Long, swing: Swing, crossNanos: Long, level: Float, rightHanded: Boolean,
        config: BaseballConfig, rng: Random,
    ): Contact? {
        val t = (crossNanos - releaseNanos) / 1e9f
        val error = t - pitch.timeToPlate
        if (abs(error) > config.timingWindow) return null

        // Where the ball is when the bat comes through (in front of the plate if early).
        val ballY = pitch.positionAt(t.coerceAtMost(pitch.timeToPlate), com.openplay.three.Vec3()).y
        val offset = if (config.needsContact) batHeight(level) - ballY else 0f
        if (abs(offset) > config.contactSlack + Field.BALL_RADIUS) return null

        val timing = (abs(error) / config.timingWindow).coerceIn(0f, 1f)
        val square = if (config.needsContact) 1f - (abs(offset) / (config.contactSlack + Field.BALL_RADIUS)).pow(2f) * 0.35f else 1f
        val quality = (1f - timing.pow(1.5f) * 0.55f) * square
        val power = (swing.peakSpeed / 7f).coerceIn(0.55f, 1.35f)
        val exit = (15f + 19f * power * quality) * config.power

        val upSwing = if (swing.peakSpeed > 0f) swing.peakVy / swing.peakSpeed else 0f
        // Under the ball lifts it into the air; on top of it chops it into the ground.
        val launch = (20f + upSwing * 22f - offset * 75f + (rng.nextFloat() - 0.5f) * 12f)
            .coerceIn(config.minLaunch, config.maxLaunch)

        // Early swings pull the ball (a right-hander pulls to left field), late ones go the other way.
        val hand = if (rightHanded) 1f else -1f
        val norm = (error / config.timingWindow).coerceIn(-1f, 1f)
        val maxSpray = if (config.needsContact) 52f else 38f
        val spray = (norm * maxSpray * hand + (rng.nextFloat() - 0.5f) * 14f).coerceIn(-70f, 70f)
        return Contact(error, exit, launch, spray, t, quality, offset)
    }
}
