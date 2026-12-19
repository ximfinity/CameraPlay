package com.openplay.games.baseball

import com.openplay.three.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** A kid-sized ballpark, in meters. Home plate is at the origin; the pitcher's mound is out along +z. */
object Field {
    const val GRAVITY = 9.8f
    /** Pitcher's release point distance (Little League mound is 14 m / 46 ft). */
    const val MOUND_Z = 14f
    const val FENCE_RADIUS = 61f   // 200 ft, a Little League fence
    const val FENCE_HEIGHT = 1.8f
    const val FOUL_ANGLE = 45f      // degrees either side of center field
    /** The ball is drawn bigger than a real baseball (radius 3.7 cm) so it's easy to see on a TV. */
    const val BALL_RADIUS = 0.09f
    const val METERS_TO_FEET = 3.281f
    /** Base paths: 60 ft (Little League). First base is at (BASE/√2, BASE/√2). */
    const val BASE = 18.29f
    /** Strike zone over the plate for a kid batter, in meters (ball edge counts). */
    const val ZONE_HALF_WIDTH = 0.3f
    const val ZONE_BOTTOM = 0.42f
    const val ZONE_TOP = 1.1f

    /** Spray angle of a ground position in degrees: 0 = center field, negative = left field. */
    fun sprayDegrees(x: Float, z: Float) = Math.toDegrees(atan2(x, z).toDouble()).toFloat()

    fun isFair(x: Float, z: Float) = z > 0f && kotlin.math.abs(sprayDegrees(x, z)) <= FOUL_ANGLE
}

/** The pitches the pitcher can throw. Speeds are multiples of the difficulty's base speed. */
enum class PitchType(val label: String, val speedFactor: Float) {
    /** Fast and straight, with a little backspin "rise". */
    FASTBALL("Fastball", 1.25f),
    /** Medium-fast with a sharp sideways break late, right at the plate. */
    SLIDER("Slider", 1.05f),
    /** Slower, with a big loopy drop and a sideways bend. */
    CURVEBALL("Curveball", 0.85f),
    /** A floater (a changeup): looks like a fastball, arrives much later. */
    SLOWBALL("Slowball", 0.62f),
}

/**
 * A pitch: an analytic path from the release point to a spot over the plate, with (arcade)
 * gravity plus the pitch type's movement: extra drop or rise, and a sideways break that is
 * either steady (curveball) or late (slider: the push grows over the flight). Because it's
 * closed-form, the ball's position is known for any moment, including the past moment a
 * late-arriving camera frame was captured.
 */
class Pitch(
    val release: Vec3,
    /** Where it crosses the front of the plate (z = 0). */
    val plate: Vec3,
    /** Speed in m/s. */
    val speed: Float,
    /** Sideways acceleration in m/s² (average over the flight). */
    val curve: Float = 0f,
    /** True for a late break (the sideways push ramps up from 0). */
    val lateBreak: Boolean = false,
    /** Extra vertical acceleration in m/s² (+ = rise, - = drop). */
    val lift: Float = 0f,
    val type: PitchType = PitchType.FASTBALL,
) {
    /** Seconds from release to the plate. */
    val timeToPlate: Float = release.distanceTo(plate) / speed
    private val ay = -Field.GRAVITY * PITCH_GRAVITY + lift
    private val v0 = Vec3(
        (plate.x - release.x - side(timeToPlate)) / timeToPlate,
        (plate.y - release.y - 0.5f * ay * timeToPlate * timeToPlate) / timeToPlate,
        (plate.z - release.z) / timeToPlate,
    )

    /**
     * Sideways displacement from the break alone after [t] seconds. A steady push [curve] moves
     * the ball ½·c·t²; a late break ramps the push up as 2c·t/T (same average), moving it c·t³/(3T).
     */
    private fun side(t: Float) = if (lateBreak) curve * t * t * t / (3f * timeToPlate) else 0.5f * curve * t * t

    fun positionAt(t: Float, out: Vec3): Vec3 = out.set(
        release.x + v0.x * t + side(t),
        release.y + v0.y * t + 0.5f * ay * t * t,
        release.z + v0.z * t,
    )

    val mph get() = speed * 2.237f

    /** True if it crosses the plate inside the strike zone. */
    val isStrike get() = kotlin.math.abs(plate.x) <= Field.ZONE_HALF_WIDTH && plate.y in Field.ZONE_BOTTOM..Field.ZONE_TOP

    companion object {
        const val PITCH_GRAVITY = 0.35f
    }
}

/**
 * A batted ball in flight: gravity, air drag, bounces, the outfield wall. [step] advances it;
 * the first landing (or clearing the fence) decides the hit.
 */
class BattedBall(start: Vec3, exitSpeed: Float, launchDegrees: Float, sprayDegrees: Float) {
    val position = start.copy()
    val velocity: Vec3
    var time = 0f
        private set
    /** Where it first touched the ground, or cleared the fence. */
    var firstLanding: Vec3? = null
        private set
    var homeRun = false
        private set
    var hitWall = false
        private set
    var bounces = 0
        private set
    /** True once the ball has stopped (or flown out of the park). */
    var settled = false
        private set
    var maxHeight = start.y
        private set

    init {
        val la = Math.toRadians(launchDegrees.toDouble()).toFloat()
        val sp = Math.toRadians(sprayDegrees.toDouble()).toFloat()
        val horiz = exitSpeed * cos(la)
        velocity = Vec3(horiz * sin(sp), exitSpeed * sin(la), horiz * cos(sp))
    }

    val distanceFromPlate get() = hypot(position.x, position.z)

    /** Landing distance (m) of the first touchdown, or, for a home run, where it would have landed. */
    var carryDistance = 0f
        private set

    fun step(dt: Float) {
        if (settled) return
        var remaining = dt
        while (remaining > 1e-6f) {
            val h = minOf(remaining, SUBSTEP)
            remaining -= h
            substep(h)
            if (settled) return
        }
    }

    private fun substep(h: Float) {
        time += h
        val v = velocity
        val speed = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
        val airborne = firstLanding == null || position.y > 0.01f || v.y > 0.5f
        if (airborne) {
            v.x -= DRAG * speed * v.x * h
            v.y -= (Field.GRAVITY + DRAG * speed * v.y) * h
            v.z -= DRAG * speed * v.z * h
        } else {
            // Rolling on the grass.
            val f = (1f - ROLL_FRICTION * h).coerceAtLeast(0f)
            v.x *= f; v.z *= f; v.y = 0f
        }
        val before = hypot(position.x, position.z)
        position.addScaled(v, h)
        maxHeight = maxOf(maxHeight, position.y)
        val after = hypot(position.x, position.z)

        // The outfield fence (fair territory and foul alike; it's a full ring around the park).
        if (before < Field.FENCE_RADIUS && after >= Field.FENCE_RADIUS) {
            if (position.y > Field.FENCE_HEIGHT && firstLanding == null) {
                homeRun = Field.isFair(position.x, position.z)
                firstLanding = position.copy()
                carryDistance = predictCarry()
            } else if (position.y <= Field.FENCE_HEIGHT) {
                // Off the wall: bounce back toward the infield.
                hitWall = true
                val nx = position.x / after
                val nz = position.z / after
                val vn = v.x * nx + v.z * nz
                v.x -= 1.6f * vn * nx
                v.z -= 1.6f * vn * nz
                position.x = nx * (Field.FENCE_RADIUS - 0.05f)
                position.z = nz * (Field.FENCE_RADIUS - 0.05f)
            }
        }
        if (homeRun && (position.y < 0f || after > Field.FENCE_RADIUS + 40f)) {
            settled = true
            return
        }

        if (position.y < 0f) {
            position.y = 0f
            if (firstLanding == null) {
                firstLanding = position.copy()
                carryDistance = hypot(position.x, position.z)
            }
            if (v.y < -1.2f) {
                bounces++
                v.y = -v.y * BOUNCE
                v.x *= 0.7f; v.z *= 0.7f
            } else {
                v.y = 0f
            }
        }
        if (firstLanding != null && !homeRun && hypot(v.x, v.z) < 0.6f && position.y <= 0.01f) settled = true
        if (time > MAX_SECONDS) settled = true
    }

    /** For home runs: keeps flying a copy of the ball (ignoring the stands) to find where it would land. */
    private fun predictCarry(): Float {
        val p = position.copy()
        val v = velocity.copy()
        var t = 0f
        while (p.y > 0f && t < 20f) {
            val speed = v.length()
            v.x -= DRAG * speed * v.x * SUBSTEP
            v.y -= (Field.GRAVITY + DRAG * speed * v.y) * SUBSTEP
            v.z -= DRAG * speed * v.z * SUBSTEP
            p.addScaled(v, SUBSTEP)
            t += SUBSTEP
        }
        return hypot(p.x, p.z)
    }

    companion object {
        const val SUBSTEP = 1f / 240f
        /** Quadratic drag coefficient (1/m), tuned so kid swings reach a Little League fence. */
        const val DRAG = 0.0042f
        const val BOUNCE = 0.38f
        const val ROLL_FRICTION = 1.6f
        const val MAX_SECONDS = 9f
    }
}
