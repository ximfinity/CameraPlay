package com.openplay.games.baseball

import com.openplay.three.Vec3
import kotlin.random.Random

/**
 * Picks the next pitch: its type (from the ones the difficulty allows), whether it's aimed in
 * the strike zone, where it crosses the plate and how it moves on the way.
 */
object Pitcher {
    /** The (right-handed) pitcher lets go of the ball here. */
    val RELEASE = Vec3(-0.25f, 1.55f, Field.MOUND_Z - 0.8f)

    /**
     * [batterSide] is +1 for a right-handed batter (standing on the left of the plate as the
     * camera sees it) and -1 for a lefty. Breaking balls bend away from the batter.
     */
    fun choose(
        config: BaseballConfig,
        rng: Random,
        batterSide: Float,
        type: PitchType = config.pitchTypes[rng.nextInt(config.pitchTypes.size)],
        forceStrike: Boolean = false,
        speedMultiplier: Float = 1f,
    ): Pitch {
        fun r(a: Float, b: Float) = a + rng.nextFloat() * (b - a)
        val strike = forceStrike || rng.nextFloat() < config.strikeChance
        val plate = when {
            strike -> Vec3(r(-0.14f, 0.14f), r(0.6f, 0.92f), 0f)
            rng.nextBoolean() -> Vec3((if (rng.nextBoolean()) 1f else -1f) * r(0.45f, 0.62f), r(0.55f, 0.95f), 0f) // wide
            rng.nextBoolean() -> Vec3(r(-0.15f, 0.15f), r(1.24f, 1.4f), 0f) // high
            else -> Vec3(r(-0.15f, 0.15f), r(0.18f, 0.3f), 0f) // in the dirt
        }
        val speed = config.baseSpeed * type.speedFactor * speedMultiplier * r(0.96f, 1.04f)
        val k = config.breakScale
        return when (type) {
            PitchType.FASTBALL -> Pitch(RELEASE, plate, speed, lift = 1.0f * k, type = type)
            PitchType.SLIDER -> Pitch(RELEASE, plate, speed, curve = batterSide * 3.4f * k, lateBreak = true, type = type)
            PitchType.CURVEBALL -> Pitch(RELEASE, plate, speed, curve = batterSide * 1.8f * k, lift = -2.4f * k, type = type)
            PitchType.SLOWBALL -> Pitch(RELEASE, plate, speed, type = type)
        }
    }
}
