package com.openplay.testing

import com.openplay.engine.GameEngine
import com.openplay.games.baseball.BaseballGame
import com.openplay.pose.BodyPose
import com.openplay.pose.CameraImage
import com.openplay.pose.CameraImageSource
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
) : PoseSource, CameraImageSource {

    /** Sets the swing height to meet each pitch (it knows where the pitch will cross). */
    var aimAtPitch = false
    /** Lets pitches outside the strike zone go by. */
    var disciplined = false
    /** Random timing error per swing (seconds, ±), like a real kid. */
    var jitter = 0.07f
    private val rng = kotlin.random.Random(7)
    /** Swing level for the current pitch. */
    private var level = handHeight

    /** >1 = standing closer to the camera (bigger in the picture), <1 = farther away. */
    var standScale = 1f
    /** Sideways offset in the picture (image widths). */
    var standOffsetX = 0f
    private var image: CameraImage? = null
    private var imageFor: BodyPose? = null

    /** A drawn stand-in for the camera picture: a room with the bot's silhouette in it. */
    override fun latest(): CameraImage? {
        val pose = latest ?: return image
        if (pose === imageFor) return image
        imageFor = pose
        val w = 192
        val h = 144
        val px = ByteArray(w * h * 4)
        val bones = listOf(
            Joint.LEFT_SHOULDER to Joint.LEFT_HIP, Joint.RIGHT_SHOULDER to Joint.RIGHT_HIP,
            Joint.LEFT_SHOULDER to Joint.RIGHT_SHOULDER, Joint.LEFT_HIP to Joint.RIGHT_HIP,
            Joint.LEFT_SHOULDER to Joint.LEFT_WRIST, Joint.RIGHT_SHOULDER to Joint.RIGHT_WRIST,
            Joint.LEFT_HIP to Joint.LEFT_ANKLE, Joint.RIGHT_HIP to Joint.RIGHT_ANKLE,
        )
        for (y in 0 until h) for (x in 0 until w) {
            val u = (x + 0.5f) / w
            val v = 1f - (y + 0.5f) / h
            var r: Float; var g: Float; var b: Float
            if (v > 0.3f) { r = 0.78f; g = 0.74f; b = 0.66f } else { r = 0.55f; g = 0.42f; b = 0.3f }
            if (u in 0.08f..0.22f && v in 0.45f..0.85f) { r = 0.5f; g = 0.65f; b = 0.85f } // a window
            var d = Float.MAX_VALUE
            for ((a, c) in bones) if (pose.visible(a) && pose.visible(c)) {
                d = minOf(d, seg(u * pose.imageAspect, v, pose.x(a) * pose.imageAspect, pose.y(a), pose.x(c) * pose.imageAspect, pose.y(c)))
            }
            if (pose.visible(Joint.NOSE)) d = minOf(d, kotlin.math.hypot(u * pose.imageAspect - pose.x(Joint.NOSE) * pose.imageAspect, v - pose.y(Joint.NOSE)) - 0.02f)
            if (d < 0.035f * standScale) { r = 0.2f; g = 0.35f; b = 0.75f }
            val o = (y * w + x) * 4
            px[o] = (r * 255).toInt().toByte(); px[o + 1] = (g * 255).toInt().toByte(); px[o + 2] = (b * 255).toInt().toByte(); px[o + 3] = -1
        }
        image = CameraImage(w, h, px, pose.timestampNanos)
        return image
    }

    private fun seg(px: Float, py: Float, x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val vx = x1 - x0; val vy = y1 - y0
        val l2 = vx * vx + vy * vy
        val t = if (l2 < 1e-9f) 0f else (((px - x0) * vx + (py - y0) * vy) / l2).coerceIn(0f, 1f)
        return kotlin.math.hypot(px - (x0 + vx * t), py - (y0 + vy * t))
    }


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
            swingStart = if (disciplined && !pitch.isStrike) -1L
            else game.releaseNanos + ((pitch.timeToPlate + timingOffset + (rng.nextFloat() * 2f - 1f) * jitter - toMiddle) * 1e9f).toLong()
            // Bat height: hands level 0 = hips (0.35), 1 = shoulders (0.62); see HitJudge.batHeight.
            level = if (aimAtPitch) 0.35f + (pitch.plate.y - 0.4f) / 0.55f * 0.27f else handHeight
        }
        if (!aimAtPitch) level = handHeight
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

        val wantsStart = raiseHandsToStart && (game.phase.let { it == com.openplay.games.CameraGame.Phase.ATTRACT || it == com.openplay.games.CameraGame.Phase.OVER } ||
            game.phase == com.openplay.games.CameraGame.Phase.PLAYING && game.pitchState == BaseballGame.PitchState.SWITCH)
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
                return place(p, t)
            }
            s in 0f..1f -> {
                // Hands sweep across the body on a shallow arc; the forearms lead them.
                val k = s
                val ang = (0.5f - k) * 2.4f // radians, + = batter's back side
                hands = cx + side * sin(ang) * 0.16f to level - (1f - cos(ang)) * 0.03f
                elbows = cx + side * sin(ang) * 0.05f to level - 0.02f
            }
            else -> {
                // Ready stance: hands back by the rear shoulder.
                // Hands rest where the last swing finished, then slowly load back into the stance.
                val u = if (s < 0f) (-s * SWING_SECONDS / 0.8f).coerceIn(0f, 1f) else 1f
                val x = 0.15f + (-0.15f - 0.15f) * u
                hands = cx + side * x to level - 0.03f * (1f - cos(1.2f))
                elbows = cx + side * 0.07f to level - 0.02f
            }
        }
        p[Joint.LEFT_WRIST] = hands.first - 0.01f to hands.second
        p[Joint.RIGHT_WRIST] = hands.first + 0.01f to hands.second
        p[Joint.LEFT_ELBOW] = elbows.first - 0.02f to elbows.second
        p[Joint.RIGHT_ELBOW] = elbows.first + 0.02f to elbows.second
        return place(p, t)
    }

    /** Moves the body for [standScale] (about the hips) and [standOffsetX]. */
    private fun place(p: Map<Joint, Pair<Float, Float>>, t: Long): BodyPose {
        val moved = p.mapValues { (_, xy) ->
            (0.5f + (xy.first - 0.5f) * standScale + standOffsetX) to (0.35f + (xy.second - 0.35f) * standScale)
        }.filterValues { it.first in 0f..1f && it.second in 0f..1f }
        return BodyPose.of(moved, 4f / 3f, t)
    }

    companion object {
        const val SWING_SECONDS = 0.3f
    }
}
