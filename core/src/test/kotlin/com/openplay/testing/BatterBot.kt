package com.openplay.testing

import com.openplay.engine.GameEngine
import com.openplay.games.baseball.BaseballGame
import com.openplay.pose.BodyPose
import com.openplay.pose.Joint
import com.openplay.pose.PoseSource
import kotlin.math.cos
import kotlin.math.sin

/**
 * A scripted batter standing in front of the camera: a body pose like ML Kit would report it,
 * at [poseHz], with [latencyNanos] between the moment a frame shows and when its pose arrives.
 * It watches the game's pitches (cheating, it knows the timing) and swings so the bat crosses
 * the plate [timingOffset] seconds after the ball gets there. [swing] = false just stands.
 */
class BatterBot(
    private val engine: () -> GameEngine,
    var timingOffset: Float = 0f,
    var swing: Boolean = true,
    var poseHz: Float = 24f,
    var latencyNanos: Long = 60_000_000L,
    /** Swing level in image heights (hands pass this high). */
    var handHeight: Float = 0.54f,
    /** Right-handed batters swing right to left in the mirrored view. */
    var rightHanded: Boolean = true,
    var raiseHandsToStart: Boolean = true,
) : PoseSource {

    private var lastPoseAt = 0L
    private var latest: BodyPose? = null
    private var swingStart = -1L
    private var lastPitch: Any? = null

    /** Seconds from swing start to the bat crossing the middle of the body. */
    private val toMiddle = SWING_SECONDS * 0.5f

    override fun latest(nowNanos: Long): BodyPose? {
        val game = engine().game as BaseballGame
        val pitch = game.pitch
        if (swing && pitch != null && pitch !== lastPitch && game.pitchState == BaseballGame.PitchState.PITCHED) {
            lastPitch = pitch
            swingStart = game.releaseNanos + ((pitch.timeToPlate + timingOffset - toMiddle) * 1e9f).toLong()
        }
        // Poses are sampled at the camera rate and delivered late.
        val captureAt = nowNanos - latencyNanos
        if (captureAt - lastPoseAt >= (1e9f / poseHz).toLong()) {
            lastPoseAt = captureAt
            latest = pose(captureAt, game)
        }
        return latest
    }

    private fun pose(t: Long, game: BaseballGame): BodyPose {
        val hips = 0.35f
        val shoulders = 0.62f
        val cx = 0.5f
        val p = HashMap<Joint, Pair<Float, Float>>()
        p[Joint.NOSE] = cx to 0.76f
        p[Joint.LEFT_SHOULDER] = cx - 0.07f to shoulders
        p[Joint.RIGHT_SHOULDER] = cx + 0.07f to shoulders
        p[Joint.LEFT_HIP] = cx - 0.05f to hips
        p[Joint.RIGHT_HIP] = cx + 0.05f to hips
        p[Joint.LEFT_KNEE] = cx - 0.06f to 0.2f
        p[Joint.RIGHT_KNEE] = cx + 0.06f to 0.2f
        p[Joint.LEFT_ANKLE] = cx - 0.06f to 0.06f
        p[Joint.RIGHT_ANKLE] = cx + 0.06f to 0.06f

        val wantsStart = raiseHandsToStart && game.phase.let { it == com.openplay.games.CameraGame.Phase.ATTRACT || it == com.openplay.games.CameraGame.Phase.OVER }
        val hands: Pair<Float, Float>
        val elbows: Pair<Float, Float>
        val side = if (rightHanded) 1f else -1f
        val s = if (swingStart > 0) (t - swingStart) / 1e9f / SWING_SECONDS else -1f
        when {
            wantsStart -> {
                p[Joint.LEFT_WRIST] = cx - 0.1f to 0.86f
                p[Joint.RIGHT_WRIST] = cx + 0.1f to 0.86f
                p[Joint.LEFT_ELBOW] = cx - 0.1f to 0.74f
                p[Joint.RIGHT_ELBOW] = cx + 0.1f to 0.74f
                return BodyPose.of(p, 4f / 3f, t)
            }
            s in 0f..1f -> {
                // Hands sweep across the body on a shallow arc; the forearms lead them.
                val k = s
                val ang = (0.5f - k) * 2.4f // radians, + = batter's back side
                hands = cx + side * sin(ang) * 0.16f to handHeight - (1f - cos(ang)) * 0.03f
                elbows = cx + side * sin(ang) * 0.05f to handHeight - 0.02f
            }
            else -> {
                // Ready stance: hands back by the rear shoulder.
                // Hands rest where the last swing finished, then slowly load back into the stance.
                val u = if (s < 0f) (-s * SWING_SECONDS / 0.8f).coerceIn(0f, 1f) else 1f
                val x = 0.15f + (-0.15f - 0.15f) * u
                hands = cx + side * x to handHeight - 0.03f * (1f - cos(1.2f))
                elbows = cx + side * 0.07f to handHeight - 0.02f
            }
        }
        p[Joint.LEFT_WRIST] = hands.first - 0.01f to hands.second
        p[Joint.RIGHT_WRIST] = hands.first + 0.01f to hands.second
        p[Joint.LEFT_ELBOW] = elbows.first - 0.02f to elbows.second
        p[Joint.RIGHT_ELBOW] = elbows.first + 0.02f to elbows.second
        return BodyPose.of(p, 4f / 3f, t)
    }

    companion object {
        const val SWING_SECONDS = 0.3f
    }
}
