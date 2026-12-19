package com.openplay.games.baseball

import com.openplay.three.Vec3
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * The fielding team: seven fielders behind the pitcher who chase batted balls. [plan] flies a
 * copy of the batted ball and works out who gets to it first and what happens: a catch in the
 * air (out), a ground ball thrown to first in time (out), or a hit.
 */
object Fielding {

    class Position(val name: String, val x: Float, val z: Float) {
        val infield get() = name in INFIELD
    }

    private val INFIELD = setOf("1B", "2B", "SS", "3B")

    val POSITIONS = listOf(
        Position("1B", 11.5f, 15.5f),
        Position("2B", 6.5f, 24.5f),
        Position("SS", -6.5f, 24.5f),
        Position("3B", -11.5f, 15.5f),
        Position("LF", -23f, 42f),
        Position("CF", 0f, 49f),
        Position("RF", 23f, 42f),
    )

    private val D = Field.BASE / sqrt(2f)
    /** Bases as ground positions: 0 = home, 1-3 = first to third (4 = home again). */
    val BASES = listOf(Vec3(0f, 0f, 0f), Vec3(D, 0f, D), Vec3(0f, 0f, 2f * D), Vec3(-D, 0f, D))

    fun base(i: Int): Vec3 = BASES[i % 4]

    /** Seconds before a fielder reacts to the crack of the bat. */
    const val REACT = 0.35f
    /** How far (m) a fielder can reach or dive from where they stand. */
    const val REACH = 1.2f
    /** Highest a fielder can catch a ball (m), with a jump. */
    const val CATCH_HEIGHT = 2.3f
    /** Below this height (m) a bouncing ball can be scooped up. */
    const val SCOOP_HEIGHT = 1.0f
    /** Seconds to get the ball out of the glove and throw it. */
    const val TRANSFER = 0.3f

    enum class Result { CATCH, GROUND_OUT, HIT }

    class Plan(
        val result: Result,
        val fielder: Int,
        /** Seconds after contact that the fielder gets the ball. */
        val time: Float,
        /** Where they get it. */
        val at: Vec3,
        /** For a ground out: the throw's flight time to first base. */
        val throwTime: Float,
        /** Bases for a hit (1-3). */
        val bases: Int,
    )

    /** How far a fielder can be from a ball [t] seconds after contact and still get to it. */
    fun reach(config: BaseballConfig, t: Float) = config.fielderSpeed * (t - REACT).coerceAtLeast(0f) + REACH

    /**
     * Plans the play for a ball leaving the bat at [start]. Returns null for a home run or a foul
     * ball, which nobody fields.
     */
    fun plan(start: Vec3, exitSpeed: Float, launchDegrees: Float, sprayDegrees: Float, config: BaseballConfig): Plan? {
        // First, where does it land?
        val probe = BattedBall(start, exitSpeed, launchDegrees, sprayDegrees)
        while (!probe.settled && probe.firstLanding == null) probe.step(STEP)
        val landing = probe.firstLanding ?: return null
        if (probe.homeRun || !Field.isFair(landing.x, landing.z)) return null
        val carry = probe.carryDistance

        val ball = BattedBall(start, exitSpeed, launchDegrees, sprayDegrees)
        while (ball.time < MAX_SECONDS && !ball.settled) {
            ball.step(STEP)
            val t = ball.time
            val p = ball.position
            val r = reach(config, t)
            val airborne = ball.firstLanding == null
            if (airborne && p.y > CATCH_HEIGHT) continue
            if (!airborne && p.y > SCOOP_HEIGHT) continue
            val i = POSITIONS.indices.minByOrNull { hypot(POSITIONS[it].x - p.x, POSITIONS[it].z - p.z) } ?: continue
            val pos = POSITIONS[i]
            if (hypot(pos.x - p.x, pos.z - p.z) > r) continue
            val at = p.copy()
            if (airborne) return Plan(Result.CATCH, i, t, at, 0f, 0)
            if (pos.infield) {
                val first = base(1)
                val throwDist = hypot(first.x - at.x, first.z - at.z)
                // The first baseman fielding it just runs to the bag.
                val throwTime = if (pos.name == "1B") throwDist / config.fielderSpeed else throwDist / config.throwSpeed
                val out = t + TRANSFER + throwTime < config.runnerToFirst
                return Plan(if (out) Result.GROUND_OUT else Result.HIT, i, t, at, throwTime, 1)
            }
            return Plan(Result.HIT, i, t, at, 0f, basesFor(carry, ball.hitWall))
        }
        // Nobody got there before it stopped: the nearest fielder chases it down.
        val p = ball.position
        val i = POSITIONS.indices.minBy { hypot(POSITIONS[it].x - p.x, POSITIONS[it].z - p.z) }
        val d = hypot(POSITIONS[i].x - p.x, POSITIONS[i].z - p.z)
        val t = maxOf(ball.time, REACT + (d - REACH).coerceAtLeast(0f) / config.fielderSpeed)
        return Plan(Result.HIT, i, t, p.copy(), 0f, basesFor(carry, ball.hitWall))
    }

    /** Bases for a hit by how far it carried before landing. */
    fun basesFor(carry: Float, offTheWall: Boolean) = when {
        carry >= 47f -> 3
        carry >= 30f || offTheWall -> 2
        else -> 1
    }

    private const val STEP = 1f / 60f
    private const val MAX_SECONDS = 8f
}
