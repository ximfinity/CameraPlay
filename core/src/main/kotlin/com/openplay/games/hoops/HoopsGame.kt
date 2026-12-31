package com.openplay.games.hoops

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.Shapes
import com.openplay.pose.Joint
import kotlin.math.abs
import kotlin.math.sin

/**
 * Hoop Shot: hold the ball at your chest, then push both hands up and toward the hoop to
 * shoot. How fast the hands go up sets how far the ball flies (too soft falls short, too hard
 * bangs off the backboard), and where they point sets left and right. A swish is worth more,
 * and baskets in a row build a streak. On harder levels the hoop slides from side to side.
 * One minute per round.
 */
class HoopsGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("hoops", "Hoop Shot", settings, scores) {

    enum class Mode(val id: String, val label: String, val desc: String) {
        ARCADE(
            "arcade", "60s Arcade",
            "Push both hands up toward the hoop to shoot!\nNot too soft, not too hard. Swishes score extra.",
        ),
        TEN_SHOTS(
            "shots10", "10 Shots",
            "10-ball shootout contest — take your time and make every shot!\nSwishes and 3+ streaks rack up big bonuses.",
        ),
        MOVING(
            "moving", "Moving Hoop",
            "The backboard glides side-to-side on every level!\nLead your shot and sink swishes for extra points.",
        ),
    }

    val mode: Mode
        get() = Mode.entries.firstOrNull { it.id == selectedModeId } ?: Mode.ARCADE

    override val modeSectionLabel = "Shootout mode"
    override val difficultyHelp = "Tunes aim assist, shot power window & backboard speed."
    override val startModes = Mode.entries.map { ModeOption(it.id, it.label) }
    override val howToPlay: String get() = mode.desc
    override fun scoreKey(): String = if (mode == Mode.ARCADE) id else "${id}_${mode.id}"
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nholding both hands together at your chest."
    override val tagline = "Shoot hoops with both hands"
    override val backgroundMusicAsset = "music/hoops_pop.ogg"

    enum class Result { SWISH, IN, RIM_OUT, SHORT, LONG, WIDE }

    /** A ball in the air. Screen position runs from [x0], [y0] to the hoop over [duration]. */
    class Shot(val x0: Float, val y0: Float, val targetX: Float, val power: Float, val result: Result, /** Where the shot goes, from the hoop's centre. */ val offset: Float) {
        var t = 0f
        val duration = 0.95f
        var done = false
    }

    var made = 0
        private set
    var attempts = 0
        private set
    var streak = 0
        private set
    var shot: Shot? = null
        private set
    /** How many shots ended each way this round (indexed by [Result.ordinal]). */
    val results = IntArray(Result.entries.size)
    /** Where the hoop is now (its centre). */
    var hoopX = 0f
        private set
    private var timeLeft = 0f
    private var reload = 0f
    private var lastHandsY = 0f
    private var lastHandsTime = -1f
    private var handsSpeed = 0f
    /** True once the hands have been back down near the chest since the last shot. */
    private var loaded = true
    private var netShake = 0f
    private var swishFlash = 0f
    private var swishGold = false
    /** The strength of the last shot (1 = perfect), for tests. */
    var lastPower = 0f
        private set

    private val hoopSpeed get() = when {
        mode == Mode.MOVING -> when (difficulty) { Difficulty.ROOKIE -> 0.4f; Difficulty.ALL_STAR -> 0.55f; Difficulty.PRO -> 0.72f }
        else -> when (difficulty) { Difficulty.ROOKIE -> 0f; Difficulty.ALL_STAR -> 0.35f; Difficulty.PRO -> 0.55f }
    }
    /** How much the game nudges a shot toward the hoop. */
    private val assist get() = when (difficulty) { Difficulty.ROOKIE -> 0.75f; Difficulty.ALL_STAR -> 0.45f; Difficulty.PRO -> 0.2f }
    /** How far from a perfect push still counts (fraction of the perfect speed). */
    private val powerWindow get() = when (difficulty) { Difficulty.ROOKIE -> 0.45f; Difficulty.ALL_STAR -> 0.32f; Difficulty.PRO -> 0.22f }

    override fun startRound() {
        made = 0; attempts = 0; streak = 0
        results.fill(0)
        shot = null
        timeLeft = ROUND_SECONDS
        reload = 0f
        loaded = true
        swishFlash = 0f
    }

    override fun statusText() = if (mode == Mode.TEN_SHOTS) {
        "$made made · Shot ${minOf(attempts, TEN_SHOT_LIMIT)}/$TEN_SHOT_LIMIT"
    } else {
        "$made / $attempts   ${timeLeft.toInt()} s"
    }

    override fun updateAlways(dt: Float) {
        val body = frame.input.body
        body.anchorOffsetX = 0f
        body.anchorY = 0.06f
        body.torsoOnScreen = 0.27f
        val range = aspect * 0.22f
        hoopX = aspect / 2f + if (phase == Phase.PLAYING) sin(frame.time * hoopSpeed) * range * (if (hoopSpeed > 0f) 1f else 0f) else 0f
        netShake = (netShake - dt * 2f).coerceAtLeast(0f)
        swishFlash = (swishFlash - dt * 1.8f).coerceAtLeast(0f)
        shot?.let { s ->
            s.t += dt / s.duration
            if (s.t >= 1f && !s.done) { s.done = true; land(s) }
            if (s.t > 1.8f) shot = null
        }
    }

    override fun updatePlaying(dt: Float) {
        if (mode == Mode.TEN_SHOTS) {
            if (attempts >= TEN_SHOT_LIMIT && shot == null) {
                endRound(when {
                    made >= 8 -> "$made / $TEN_SHOT_LIMIT! Sharpshooter!"
                    made > 0 -> "$made of $TEN_SHOT_LIMIT baskets!"
                    else -> "Keep practising your shot!"
                })
                return
            }
        } else {
            timeLeft -= dt
            if (timeLeft <= 0f && shot == null) {
                timeLeft = 0f
                endRound(when {
                    made >= 12 -> "$made baskets! All-star shooter!"
                    made > 0 -> "$made of $attempts baskets!"
                    else -> "Keep practising your shot!"
                })
                return
            }
        }
        timeLeft = timeLeft.coerceAtLeast(0f)
        reload -= dt
        if (mode == Mode.TEN_SHOTS && attempts >= TEN_SHOT_LIMIT) return
        val input = frame.input
        if (!input.hasBody) {
            // Without the camera, a tap shoots straight at the hoop.
            if (input.taps > 0 && shot == null && reload <= 0f) shoot(input.fingerX.takeIf { it > 0f } ?: hoopX, 1f, aspect / 2f, 0.35f)
            return
        }
        val b = input.body
        val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
        val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
        if (!b.visible[lw] || !b.visible[rw] || !b.visible[ls] || !b.visible[rs]) return
        val hx = (b.sx[lw] + b.sx[rw]) / 2f
        val hy = (b.sy[lw] + b.sy[rw]) / 2f
        val shoulderX = (b.sx[ls] + b.sx[rs]) / 2f
        val shoulderY = (b.sy[ls] + b.sy[rs]) / 2f
        val torso = b.torsoOnScreen
        // Hand speed upward, measured between camera poses.
        val now = frame.time
        if (lastHandsTime < 0f || abs(hy - lastHandsY) > 1e-5f) {
            if (lastHandsTime >= 0f) {
                val v = (hy - lastHandsY) / (now - lastHandsTime).coerceIn(1f / 120f, 0.25f) / torso
                handsSpeed = handsSpeed * 0.3f + v * 0.7f
            }
            lastHandsY = hy
            lastHandsTime = now
        } else if (now - lastHandsTime > 0.2f) handsSpeed = 0f
        // Hands back down by the chest: ready for the next shot.
        if (hy < shoulderY - torso * 0.15f) loaded = true
        val handsHigh = hy > shoulderY + torso * 0.25f
        if (loaded && handsHigh && handsSpeed > MIN_PUSH && shot == null && reload <= 0f) {
            val aim = (hx - shoulderX) / torso
            shoot(aspect / 2f + aim * aspect * 0.55f, handsSpeed / PERFECT_PUSH, hx, hy)
        }
    }

    /** Shoots toward [aimX] with [power] (1 = perfect) from the hands at ([x], [y]). */
    private fun shoot(aimX: Float, power: Float, x: Float, y: Float) {
        loaded = false
        attempts++
        reload = 0.4f
        val targetX = aimX + (hoopX - aimX) * assist
        val dx = abs(targetX - hoopX)
        val dp = power - 1f
        val result = when {
            dx > RIM_R * 2.2f -> Result.WIDE
            dp < -powerWindow -> Result.SHORT
            dp > powerWindow -> Result.LONG
            dx < RIM_R * 0.55f && abs(dp) < powerWindow * 0.45f -> Result.SWISH
            dx < RIM_R * 1.1f -> Result.IN
            rng.nextFloat() < 0.4f -> Result.IN
            else -> Result.RIM_OUT
        }
        results[result.ordinal]++
        shot = Shot(x, y, targetX, power, result, targetX - hoopX)
        lastPower = power
        frame.sound.play(Sfx.THROW, 0.8f)
    }

    private fun land(s: Shot) {
        val pan = ((hoopX / aspect) * 2f - 1f).coerceIn(-1f, 1f)
        when (s.result) {
            Result.SWISH, Result.IN -> {
                made++
                streak++
                val swish = s.result == Result.SWISH
                val bonus = if (streak >= 3) minOf(streak, 8) * 10 else 0
                addScore((if (swish) 150 else 100) + bonus, hoopX, HOOP_Y + 0.1f)
                netShake = 1f
                swishFlash = 1f
                swishGold = swish || streak >= 3
                frame.sound.play(if (swish) Sfx.CHIME else Sfx.POP, 1f, pan)
                if (swish) banner("SWISH!", if (streak >= 3) "$streak in a row!" else "", 0.5f, 1f, 0.7f, 1.2f)
                else if (streak >= 3) banner("$streak in a row!", "", 1f, 0.8f, 0.3f, 1.2f)
                if (streak % 5 == 0) { frame.sound.play(Sfx.CHEER); confetti(hoopX, HOOP_Y, 40) }
            }
            else -> {
                streak = 0
                frame.sound.play(if (s.result == Result.WIDE || s.result == Result.SHORT) Sfx.THUD else Sfx.BONK, 0.8f, pan)
                floater(when (s.result) {
                    Result.SHORT -> "Too soft!"
                    Result.LONG -> "Too hard!"
                    Result.WIDE -> if (s.offset < 0f) "Aim more right" else "Aim more left"
                    else -> "So close!"
                }, hoopX, HOOP_Y + 0.12f, 0.05f, 1f, 0.8f, 0.5f)
            }
        }
    }

    /** Where shot [s] is at progress [t] (screen x, y, radius). */
    private fun ballAtT(s: Shot, t: Float, out: FloatArray) {
        val endY = HOOP_Y + 0.02f
        val endX = hoopX + s.offset
        if (t <= 1f) {
            out[0] = s.x0 + (endX - s.x0) * t
            val short = when (s.result) { Result.SHORT -> -0.12f; Result.LONG -> 0.1f; else -> 0f }
            out[1] = s.y0 + (endY + short - s.y0) * t + ARC * 4f * t * (1f - t)
            out[2] = BALL_R * (1f - 0.5f * t)
            return
        }
        val k = t - 1f
        out[2] = BALL_R * 0.5f
        when (s.result) {
            Result.SWISH, Result.IN -> { out[0] = endX + (hoopX - endX) * minOf(k * 6f, 1f); out[1] = endY - k * 0.5f }
            Result.RIM_OUT, Result.LONG -> {
                val dir = if (s.offset < 0f) -1f else 1f
                out[0] = endX + dir * k * 0.35f
                out[1] = endY + 0.04f + k * 0.4f - k * k * 1.6f
            }
            else -> { out[0] = endX; out[1] = endY - 0.12f - k * 0.6f }
        }
    }

    private val tmp = FloatArray(3)
    private val tmp2 = FloatArray(3)

    override fun drawBackground() {
        if (backdrop("bg_gym")) return
        // A school gym: wall, a stripe, the wooden floor with a key painted on it.
        panel(aspect / 2f, 0.5f, aspect * 1.1f, 1.1f, 0f, 0.36f, 0.5f, 0.78f)
        panel(aspect / 2f, 0.33f, aspect * 1.1f, 0.04f, 0f, 1f, 0.78f, 0.25f)
        panel(aspect / 2f, 0.15f, aspect * 1.1f, 0.3f, 0f, 0.86f, 0.62f, 0.36f)
        for (i in 0 until 10) panel(aspect * (i + 0.5f) / 10f, 0.15f, 0.004f, 0.3f, 0f, 0.7f, 0.48f, 0.26f, 0.8f)
        panel(aspect / 2f, 0.22f, 0.5f, 0.16f, 0f, 0.85f, 0.3f, 0.25f, 0.55f)
    }

    override fun drawWorld() {
        val s = shot
        val behind = s != null && s.t > 0.82f && (s.result == Result.SWISH || s.result == Result.IN || s.result == Result.SHORT)
        // Warm glowing fire aura behind the hoop when the shooter is on a 3+ basket hot streak!
        if (streak >= 3) {
            val pulse = 0.5f + 0.5f * sin(frame.time * 9f)
            shape(Shapes.GLOW, hoopX, HOOP_Y + 0.04f, 0.26f + 0.04f * pulse, 1f, 0.5f, 0.12f, 0.42f + 0.15f * pulse)
        }
        drawHoopBack()
        if (s != null && behind) drawBall(s)
        drawHoopFront(behind)
        // Expanding swish / basket celebration ring at the rim!
        if (swishFlash > 0f) {
            val k = 1f - swishFlash
            val (sr, sg, sb) = if (swishGold) Triple(1f, 0.9f, 0.3f) else Triple(0.45f, 1f, 0.65f)
            shape(Shapes.GLOW, hoopX, HOOP_Y, 0.16f + k * 0.12f, sr, sg, sb, swishFlash * 0.55f)
            shape(Shapes.RING, hoopX, HOOP_Y, 0.065f + k * 0.14f, sr, sg, sb, swishFlash * 0.9f, p1 = 0.12f)
        }
        drawAvatar(PLAYER, if (phase == Phase.PLAYING) 1f else 0.85f, excited = swishFlash > 0.2f || streak >= 3)
        if (s != null && !behind) drawBall(s)
        if (s == null) drawBallInHands()
        // Hot streak badge under the status pill!
        if (phase == Phase.PLAYING && streak >= 3) {
            val bx = aspect - 0.18f
            panel(bx, 0.845f, 0.26f, 0.056f, 0.018f, 0.62f, 0.18f, 0.06f, 0.88f, rim = 0.95f)
            label("ON FIRE! x$streak", bx, 0.845f, 0.03f, 1f, 0.92f, 0.35f)
        }
    }

    private fun drawBall(s: Shot) {
        ballAtT(s, s.t, tmp)
        // Soft elliptical court floor shadow tracking the ball.
        val heightFactor = (1f - tmp[1] * 0.65f).coerceIn(0.35f, 1f)
        panel(tmp[0], 0.042f, tmp[2] * 2.2f * heightFactor, tmp[2] * 0.55f * heightFactor, tmp[2] * 0.25f, 0f, 0f, 0f, 0.22f * heightFactor)
        // Smooth tapered arc trail (blazing orange-gold fire trail when streak >= 3!).
        val onFire = streak >= 3
        val steps = 8
        for (i in steps downTo 1) {
            val tPrev = (s.t - i * 0.035f).coerceAtLeast(0f)
            if (tPrev <= 0f) continue
            ballAtT(s, tPrev, tmp2)
            val k = 1f - i / (steps + 1f)
            val tr = if (onFire) 1f else 1f
            val tg = if (onFire) 0.42f + 0.48f * k else 0.72f + 0.22f * k
            val tb = if (onFire) 0.12f else 0.32f
            shape(Shapes.GLOW, tmp2[0], tmp2[1], tmp2[2] * (1.25f + 0.6f * k), tr, tg, tb, 0.35f * k)
        }
        if (onFire) shape(Shapes.GLOW, tmp[0], tmp[1], tmp[2] * 2.2f, 1f, 0.58f, 0.14f, 0.55f)
        ball(tmp[0], tmp[1], tmp[2], s.t * 9f)
    }

    /** The ball, as art if it ships (spinning by [spin] radians), else drawn. */
    private fun ball(x: Float, y: Float, r: Float, spin: Float) {
        if (image("basketball", x, y, r * 2.15f, angle = -spin)) return
        shape(Shapes.BASKETBALL, x, y, r, 1f, 1f, 1f, p1 = spin)
    }

    private fun drawBallInHands() {
        val b = frame.input.body
        val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
        if (!frame.input.hasBody || !b.visible[lw] || !b.visible[rw]) {
            ball(aspect / 2f, 0.3f, BALL_R, frame.time)
            return
        }
        val x = (b.sx[lw] + b.sx[rw]) / 2f
        val y = (b.sy[lw] + b.sy[rw]) / 2f + BALL_R * 0.6f
        if (streak >= 3) shape(Shapes.GLOW, x, y, BALL_R * 2.2f, 1f, 0.55f, 0.15f, 0.45f)
        ball(x, y, BALL_R, 0.3f)
    }

    private fun drawHoopBack() {
        val x = hoopX
        val ia = imageAspect("hoop")
        if (ia > 0f) {
            // The art's rim spans HOOP_ART_RIM_W of its width at HOOP_ART_RIM_Y up from its bottom.
            val h = RIM_R * 2f / (ia * HOOP_ART_RIM_W)
            capsule(x, HOOP_Y + h * (1f - HOOP_ART_RIM_Y) - 0.01f, x, 0.98f, 0.012f, 0.35f, 0.35f, 0.4f)
            image("hoop", x, HOOP_Y + h * (0.5f - HOOP_ART_RIM_Y), h)
            return
        }
        // Pole, backboard with its square, then the back of the rim and the net.
        capsule(x, HOOP_Y + 0.27f, x, 0.98f, 0.012f, 0.35f, 0.35f, 0.4f)
        panel(x, HOOP_Y + 0.12f, 0.36f, 0.22f, 0.012f, 0.96f, 0.97f, 1f, 0.95f, rim = 1f)
        panel(x, HOOP_Y + 0.07f, 0.13f, 0.09f, 0.006f, 0.9f, 0.25f, 0.2f, 1f)
        panel(x, HOOP_Y + 0.07f, 0.11f, 0.07f, 0.004f, 0.96f, 0.97f, 1f, 1f)
        capsule(x - RIM_R, HOOP_Y + 0.008f, x + RIM_R, HOOP_Y + 0.008f, 0.006f, 0.75f, 0.3f, 0.08f)
    }

    private fun drawHoopFront(ballInside: Boolean) {
        val x = hoopX
        // With art, the net is in the picture; draw strands over the ball only while it drops through.
        if (hasImage("hoop") && !ballInside && netShake <= 0f) return
        val shake = sin(frame.time * 40f) * 0.012f * netShake
        for (i in 0..6) {
            val u = -1f + i / 3f
            val top = x + u * RIM_R
            val bottom = x + u * RIM_R * 0.6f + shake
            capsule(top, HOOP_Y, bottom, HOOP_Y - 0.09f, 0.0025f, 1f, 1f, 1f, 0.9f)
        }
        for (k in 1..2) {
            val yy = HOOP_Y - 0.03f * k
            val w = RIM_R * (1f - 0.13f * k)
            capsule(x - w + shake * k * 0.5f, yy, x + w + shake * k * 0.5f, yy, 0.0022f, 1f, 1f, 1f, 0.8f)
        }
        capsule(x - RIM_R, HOOP_Y, x + RIM_R, HOOP_Y, 0.008f, 0.95f, 0.4f, 0.1f)
    }

    companion object {
        const val ROUND_SECONDS = 60f
        const val TEN_SHOT_LIMIT = 10
        const val HOOP_Y = 0.66f
        const val RIM_R = 0.06f
        const val BALL_R = 0.055f
        /** Where the rim is in `hoop.png`: its width as a share of the picture's, and height up from the bottom. */
        const val HOOP_ART_RIM_W = 0.41f
        const val HOOP_ART_RIM_Y = 0.41f
        const val ARC = 0.2f
        /** Upward hand speed (torsos a second) for a perfect shot, and the least that shoots. */
        const val PERFECT_PUSH = 4f
        const val MIN_PUSH = 1.6f
        val PLAYER = Avatar(
            shirt = floatArrayOf(0.95f, 0.55f, 0.15f), pants = floatArrayOf(0.15f, 0.2f, 0.45f),
            hat = floatArrayOf(0.15f, 0.2f, 0.45f), hatStyle = 0,
        )
    }
}
