package com.openplay.games

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.pose.Joint
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Base for camera games. Handles the shared flow:
 * ATTRACT (title, how to play, raise both hands or tap to start; a Home button back to the menu)
 * -> COUNTDOWN (3, 2, 1) -> PLAYING -> OVER (score, best) -> back to ATTRACT.
 */
abstract class CameraGame(id: String, title: String, settings: GameSettings, private val scores: ScoreStore) :
    Screen(id, title, settings) {

    enum class Phase { ATTRACT, COUNTDOWN, PLAYING, OVER }

    /** Instructions shown on the attract screen; use \n for line breaks. */
    protected abstract val howToPlay: String
    /** One line for the home screen's tile. */
    open val tagline: String = ""
    /** True if the control panel offers two players taking turns for this game. */
    open val offersTwoPlayers: Boolean = false
    /** True if the control panel offers a left-handed stance for this game. */
    open val offersHandedness: Boolean = false

    var phase = Phase.ATTRACT
        private set
    protected var phaseTime = 0f
        private set
    var score = 0
        protected set
    var best = 0
        private set
    protected var difficulty = Difficulty.ROOKIE
        private set
    /** Set when the player picks Home; the engine goes back to the menu and clears it. */
    var wantsHome = false

    private var overMessage = ""
    private var newBest = false
    private var lastCount = -1
    private var startHold = 0f
    private var pendingFanfare = -1f
    private var bestLoadedFor: Difficulty? = null
    private var shownScore = 0
    private var scoreBounce = 0f
    private val homeButton = HoverButton()

    private class Banner(val text: String, val sub: String, val r: Float, val g: Float, val b: Float, val seconds: Float, var age: Float = 0f)
    private var banner: Banner? = null

    override val showCursor get() = phase == Phase.ATTRACT || phase == Phase.OVER
    override val smallCameraWindow get() = phase == Phase.PLAYING
    override val cameraTipAboveWindow get() = phase != Phase.ATTRACT

    override fun onShow() {
        super.onShow()
        if (phase != Phase.ATTRACT) setPhase(Phase.ATTRACT)
        wantsHome = false
        homeButton.reset()
    }

    // --- Hooks for games ------------------------------------------------------------------------

    protected abstract fun startRound()
    protected abstract fun updatePlaying(dt: Float)
    /** Called every frame in every phase, before [updatePlaying] (animations that never stop). */
    protected open fun updateAlways(dt: Float) {}
    /** Adds the game's shapes and labels for this frame (all phases). */
    protected abstract fun drawWorld()
    /** Text in the top-right corner while playing, e.g. "Pitch 3 of 10". */
    protected open fun statusText(): String = ""

    /** Ends the round now. */
    protected fun endRound(message: String) {
        if (phase != Phase.PLAYING) return
        overMessage = message
        newBest = score > best && score > 0
        if (newBest) {
            best = score
            scores.saveBest(id, difficulty, score)
        }
        setPhase(Phase.OVER)
        if (newBest) pendingFanfare = 0.5f else frame.sound.play(Sfx.BEEP, 0.8f)
    }

    // --- Helpers --------------------------------------------------------------------------------

    protected fun addScore(points: Int, x: Float, y: Float, r: Float = 1f, g: Float = 0.95f, b: Float = 0.4f) {
        score += points
        floater("+$points", x, y, 0.07f, r, g, b)
    }

    /** A big message across the middle of the screen ("HOME RUN!"). */
    protected fun banner(text: String, sub: String = "", r: Float = 1f, g: Float = 0.85f, b: Float = 0.2f, seconds: Float = 2f) {
        banner = Banner(text, sub, r, g, b, seconds)
    }

    /** Colors and hat of the cartoon kid drawn for the player. */
    class Avatar(
        val shirt: FloatArray, val pants: FloatArray, val hat: FloatArray,
        /** 0 = baseball cap, 1 = explorer's hat. */
        val hatStyle: Int = 0,
        val skin: FloatArray = floatArrayOf(0.96f, 0.78f, 0.62f),
    )

    /**
     * Draws the player as a cartoon kid, posed like them, where [com.openplay.pose.BodyMapper]
     * put their body on screen.
     */
    protected fun drawAvatar(look: Avatar, alpha: Float = 1f) {
        val input = frame.input
        if (!input.hasBody) return
        val body = input.body
        val sx = body.sx
        val sy = body.sy
        val v = body.visible
        val t = body.torsoOnScreen
        fun ok(j: Joint) = v[j.ordinal]
        fun x(j: Joint) = sx[j.ordinal]
        fun y(j: Joint) = sy[j.ordinal]
        fun stick(a: Joint, b: Joint, w: Float, c: FloatArray) {
            if (ok(a) && ok(b)) capsule(x(a), y(a), x(b), y(b), w, c[0], c[1], c[2], alpha)
        }
        val ls = Joint.LEFT_SHOULDER; val rs = Joint.RIGHT_SHOULDER
        val lh = Joint.LEFT_HIP; val rh = Joint.RIGHT_HIP
        if (!ok(ls) || !ok(rs)) return
        val nx = (x(ls) + x(rs)) / 2f
        val ny = (y(ls) + y(rs)) / 2f
        val hx = if (ok(lh) && ok(rh)) (x(lh) + x(rh)) / 2f else nx
        val hy = if (ok(lh) && ok(rh)) (y(lh) + y(rh)) / 2f else ny - t
        val shoe = floatArrayOf(0.15f, 0.12f, 0.12f)

        // Legs, then the body, then arms in front.
        stick(lh, Joint.LEFT_KNEE, t * 0.1f, look.pants); stick(Joint.LEFT_KNEE, Joint.LEFT_ANKLE, t * 0.09f, look.pants)
        stick(rh, Joint.RIGHT_KNEE, t * 0.1f, look.pants); stick(Joint.RIGHT_KNEE, Joint.RIGHT_ANKLE, t * 0.09f, look.pants)
        for (a in listOf(Joint.LEFT_ANKLE, Joint.RIGHT_ANKLE)) if (ok(a)) {
            val side = if (x(a) < hx) -1f else 1f
            capsule(x(a), y(a) - t * 0.03f, x(a) + side * t * 0.12f, y(a) - t * 0.05f, t * 0.06f, shoe[0], shoe[1], shoe[2], alpha)
        }
        if (ok(lh) && ok(rh)) capsule(x(lh), y(lh), x(rh), y(rh), t * 0.12f, look.pants[0], look.pants[1], look.pants[2], alpha)
        val width = (hypot(x(ls) - x(rs), y(ls) - y(rs)) * 0.45f).coerceIn(t * 0.2f, t * 0.42f)
        capsule(nx, ny - width * 0.25f, hx, hy + width * 0.2f, width, look.shirt[0], look.shirt[1], look.shirt[2], alpha)
        // Head and hat.
        val n = Joint.NOSE
        val headX = if (ok(n)) x(n) else nx
        val headY = if (ok(n)) y(n) + t * 0.05f else ny + t * 0.38f
        val hr = t * 0.2f
        capsule(nx, ny, headX, headY, t * 0.07f, look.skin[0] * 0.9f, look.skin[1] * 0.9f, look.skin[2] * 0.9f, alpha)
        shape(Shapes.DISC, headX, headY, hr, look.skin[0], look.skin[1], look.skin[2], alpha)
        shape(Shapes.DISC, headX - hr * 0.35f, headY + hr * 0.05f, hr * 0.12f, 0.1f, 0.1f, 0.1f, alpha)
        shape(Shapes.DISC, headX + hr * 0.35f, headY + hr * 0.05f, hr * 0.12f, 0.1f, 0.1f, 0.1f, alpha)
        capsule(headX - hr * 0.3f, headY - hr * 0.42f, headX + hr * 0.3f, headY - hr * 0.42f, hr * 0.07f, 0.6f, 0.2f, 0.2f, alpha)
        val hc = look.hat
        if (look.hatStyle == 1) {
            capsule(headX - hr * 1.45f, headY + hr * 0.45f, headX + hr * 1.45f, headY + hr * 0.45f, hr * 0.14f, hc[0] * 0.85f, hc[1] * 0.85f, hc[2] * 0.85f, alpha)
            shape(Shapes.DISC, headX, headY + hr * 0.62f, hr * 0.78f, hc[0], hc[1], hc[2], alpha)
            capsule(headX - hr * 0.7f, headY + hr * 0.55f, headX + hr * 0.7f, headY + hr * 0.55f, hr * 0.1f, 0.35f, 0.22f, 0.12f, alpha)
        } else {
            shape(Shapes.DISC, headX, headY + hr * 0.45f, hr * 0.85f, hc[0], hc[1], hc[2], alpha)
            capsule(headX, headY + hr * 0.4f, headX + hr * 1.3f, headY + hr * 0.3f, hr * 0.14f, hc[0] * 0.8f, hc[1] * 0.8f, hc[2] * 0.8f, alpha)
        }
        // Arms: sleeve to the elbow, then skin, then a hand.
        stick(ls, Joint.LEFT_ELBOW, t * 0.085f, look.shirt); stick(Joint.LEFT_ELBOW, Joint.LEFT_WRIST, t * 0.07f, look.skin)
        stick(rs, Joint.RIGHT_ELBOW, t * 0.085f, look.shirt); stick(Joint.RIGHT_ELBOW, Joint.RIGHT_WRIST, t * 0.07f, look.skin)
        for (w in listOf(Joint.LEFT_WRIST, Joint.RIGHT_WRIST)) if (ok(w)) shape(Shapes.DISC, x(w), y(w), t * 0.095f, look.skin[0], look.skin[1], look.skin[2], alpha)
    }

    // --- Frame plumbing -------------------------------------------------------------------------

    private fun setPhase(p: Phase) {
        phase = p
        phaseTime = 0f
        lastCount = -1
        startHold = 0f
    }

    /** Applies a difficulty change from the control panel (restarts to the title screen). */
    private fun syncDifficulty() {
        val d = settings.of(id).difficulty
        if (bestLoadedFor != d) {
            bestLoadedFor = d
            difficulty = d
            best = scores.best(id, d)
            if (phase != Phase.ATTRACT) setPhase(Phase.ATTRACT)
        }
    }

    override fun updateScreen(dt: Float) {
        phaseTime += dt
        syncDifficulty()
        val input = frame.input
        val wantsStart = input.taps > 0 || input.body.handsUp() && input.hasBody

        if (phase == Phase.ATTRACT || phase == Phase.OVER) {
            val inside = cursorIn(HOME_X0, HOME_Y0, HOME_X1, HOME_Y1) && !input.body.handsUp()
            val tapped = tappedIn(HOME_X0, HOME_Y0, HOME_X1, HOME_Y1)
            if (homeButton.update(inside, tapped, dt)) {
                frame.sound.play(Sfx.CLICK)
                wantsHome = true
                return
            }
            if (inside) cursorProgress = homeButton.progress
        }
        val startTap = input.taps > 0 && !tappedIn(HOME_X0, HOME_Y0, HOME_X1, HOME_Y1)

        when (phase) {
            Phase.ATTRACT -> {
                val before = startHold
                val starting = startTap || input.body.handsUp() && input.hasBody
                startHold = if (starting) startHold + dt else (startHold - dt * 2f).coerceAtLeast(0f)
                if (startTap) startHold = START_HOLD
                if (starting && before == 0f) frame.sound.play(Sfx.CLICK, 0.5f)
                if (startHold >= START_HOLD && phaseTime > 0.5f) {
                    frame.sound.play(Sfx.CLICK)
                    score = 0
                    shownScore = 0
                    banner = null
                    startRound()
                    setPhase(Phase.COUNTDOWN)
                }
            }
            Phase.COUNTDOWN -> {
                val n = 3 - phaseTime.toInt()
                if (n != lastCount && n > 0) {
                    lastCount = n
                    frame.sound.play(Sfx.BEEP, 0.7f)
                }
                if (phaseTime >= 3f) {
                    frame.sound.play(Sfx.CHIME)
                    setPhase(Phase.PLAYING)
                }
            }
            Phase.PLAYING -> {}
            Phase.OVER -> {
                if (pendingFanfare >= 0f) {
                    pendingFanfare -= dt
                    if (pendingFanfare < 0f) {
                        frame.sound.play(Sfx.FANFARE)
                        confetti(aspect / 2f, 0.55f, 80)
                    }
                }
                if (phaseTime > OVER_SECONDS || (phaseTime > 2.5f && (wantsStart && !tappedIn(HOME_X0, HOME_Y0, HOME_X1, HOME_Y1)))) setPhase(Phase.ATTRACT)
            }
        }
        updateAlways(dt)
        if (phase == Phase.PLAYING) updatePlaying(dt)

        if (score != shownScore) {
            shownScore = score
            scoreBounce = 1f
        }
        scoreBounce = (scoreBounce - dt * 3f).coerceAtLeast(0f)
        banner?.let { it.age += dt; if (it.age > it.seconds) banner = null }
    }

    override fun drawScreen() {
        drawWorld()
        when (phase) {
            Phase.ATTRACT -> drawAttract()
            Phase.COUNTDOWN -> {
                val n = 3 - phaseTime.toInt()
                val k = phaseTime % 1f
                label(n.coerceAtLeast(1).toString(), aspect / 2f, 0.62f, 0.26f * (1.3f - 0.3f * k), 1f, 1f, 1f, 1f - k * 0.5f)
                label("Get ready!", aspect / 2f, 0.86f, 0.07f, 0.6f, 1f, 0.7f)
                drawHud()
            }
            Phase.PLAYING -> drawHud()
            Phase.OVER -> {
                drawTrophy()
                label(overMessage, aspect / 2f, 0.72f, 0.11f, 1f, 0.9f, 0.3f)
                drawOverDetails()
                if (newBest) label("NEW HIGH SCORE!", aspect / 2f, 0.43f, 0.07f, 0.5f, 1f, 0.6f)
                else label("High score $best", aspect / 2f, 0.43f, 0.06f, 0.8f, 0.8f, 0.8f)
                if (phaseTime > 2.5f) label("Raise both hands to play again", aspect / 2f, 0.3f, 0.05f, 0.8f, 0.9f, 1f, 0.6f + 0.4f * sin(phaseTime * 4f))
            }
        }
        if (phase == Phase.ATTRACT || phase == Phase.OVER) drawHomeButton()

        banner?.let { bn ->
            val pop = 1f + 0.4f * kotlin.math.exp(-bn.age * 8f) * cos(bn.age * 20f)
            val fade = ((bn.seconds - bn.age) / 0.3f).coerceIn(0f, 1f)
            label(bn.text, aspect / 2f, 0.66f, 0.13f * pop, bn.r, bn.g, bn.b, fade)
            if (bn.sub.isNotEmpty()) label(bn.sub, aspect / 2f, 0.54f, 0.06f, 1f, 1f, 1f, fade)
        }
    }

    /** The win screen's trophy (and a medal for a new high score) rising in behind the words. */
    private fun drawTrophy() {
        val k = (phaseTime / 0.6f).coerceIn(0f, 1f)
        val ease = 1f - (1f - k) * (1f - k)
        val glow = 0.5f + 0.5f * sin(phaseTime * 2.5f)
        if (hasImage("trophy")) {
            val x = aspect * 0.13f
            val y = 0.42f + 0.02f * sin(phaseTime * 1.8f)
            shape(Shapes.GLOW, x, y, 0.3f * ease, 1f, 0.85f, 0.35f, 0.35f + 0.2f * glow)
            image("trophy", x, y - (1f - ease) * 0.3f, 0.38f * ease, ease)
        }
        if (newBest && hasImage("medal")) {
            val x = aspect * 0.87f
            val pop = 1f + 0.25f * kotlin.math.exp(-phaseTime * 5f) * cos(phaseTime * 18f)
            shape(Shapes.GLOW, x, 0.45f, 0.22f * ease, 0.6f, 1f, 0.6f, 0.3f + 0.2f * glow)
            image("medal", x, 0.45f, 0.26f * ease * pop, ease, angle = sin(phaseTime * 2f) * 0.12f)
        }
    }

    private fun drawHomeButton() {
        val hot = homeButton.progress > 0f
        val cx = (HOME_X0 + HOME_X1) / 2f
        val cy = (HOME_Y0 + HOME_Y1) / 2f
        panel(cx, cy, HOME_X1 - HOME_X0, HOME_Y1 - HOME_Y0, 0.03f, 0.08f, 0.12f, 0.22f, if (hot) 0.9f else 0.7f, rim = 1f)
        // A little house.
        val hx = HOME_X0 + 0.04f
        shape(Shapes.ROUND_RECT, hx, cy - 0.008f, 0.017f, 1f, 0.9f, 0.5f, 1f, p1 = 0.8f, p2 = 0.1f)
        shape(Shapes.ROUND_RECT, hx, cy + 0.012f, 0.016f, 1f, 0.6f, 0.3f, 1f, p1 = 1f, p2 = 0.1f, angle = 0.785f)
        labelLeft("Home", hx + 0.03f, cy, 0.045f, 1f, 1f, 1f)
    }

    /** The final score on the game-over screen, under the message. */
    protected open fun drawOverDetails() {
        label("Score $score", aspect / 2f, 0.56f, 0.1f)
    }

    /** Score and status while playing (and during the countdown). */
    protected open fun drawHud() {
        val bounce = 1f + scoreBounce * 0.35f
        label("Score $score", 0.2f, 0.93f, 0.065f * bounce, 1f, 1f, 1f)
        if (best > 0) label("Best $best", 0.2f, 0.86f, 0.04f, 0.8f, 0.8f, 0.8f, 0.8f)
        val status = statusText()
        if (status.isNotEmpty()) label(status, aspect - 0.24f, 0.93f, 0.05f, 1f, 1f, 1f)
    }

    private fun drawAttract() {
        label(title, aspect / 2f, 0.84f, 0.14f, 1f, 0.9f, 0.3f)
        howToPlay.split('\n').forEachIndexed { i, line ->
            label(line, aspect / 2f, 0.69f - i * 0.065f, 0.05f, 0.95f, 0.95f, 1f)
        }
        label("${difficulty.label} (${difficulty.ages})", aspect / 2f, 0.49f, 0.045f, 0.6f, 1f, 0.7f)
        if (best > 0) label("High score $best", aspect / 2f, 0.43f, 0.04f, 0.8f, 0.8f, 0.8f)

        // Start prompt: a pulsing pair of hands with a progress ring.
        val cx = aspect / 2f
        val cy = 0.2f
        val pulse = 0.5f + 0.5f * sin(phaseTime * 4f)
        val input = frame.input
        val advice = input.coach.advice
        val msg = when {
            input.hasBody && advice.good -> "Raise both hands to start!"
            input.cameraActive && !advice.good -> advice.message
            input.hasBody -> "Raise both hands to start!"
            else -> "Raise both hands (or tap) to start"
        }
        label(msg, cx, 0.31f, 0.055f, 1f, 1f, 1f, 0.7f + 0.3f * pulse)
        shape(Shapes.RING, cx, cy, 0.07f, 1f, 1f, 1f, 0.25f, p1 = 0.12f)
        shape(Shapes.PROGRESS, cx, cy, 0.07f, 0.4f, 1f, 0.5f, 1f, p1 = startHold / START_HOLD)
        shape(Shapes.HAND, cx - 0.025f, cy + 0.003f * pulse, 0.03f, 1f, 0.95f, 0.85f, 1f, angle = 0.25f)
        shape(Shapes.HAND, cx + 0.025f, cy + 0.003f * pulse, 0.03f, 1f, 0.95f, 0.85f, 1f, p1 = 1f, angle = -0.25f)
    }

    companion object {
        const val START_HOLD = 1.0f
        const val OVER_SECONDS = 9f
        // The Home button, top left.
        const val HOME_X0 = 0.03f
        const val HOME_X1 = 0.25f
        const val HOME_Y0 = 0.87f
        const val HOME_Y1 = 0.97f
    }
}

/** Shape ids understood by shape.frag. */
object Shapes {
    const val DISC = 0
    /** p1 = thickness (fraction of radius). */
    const val RING = 1
    /** p1 = fill 0..1 clockwise from the top. */
    const val PROGRESS = 4
    const val STAR = 5
    /** Additive soft glow. */
    const val GLOW = 11
    /** Shaded ball (optic green with white seams); p1 = spin angle. */
    const val BALL = 20
    /** Solid stick; p1 = radius / size (see Screen.capsule). */
    const val CAPSULE = 21
    /** Wooden bat, handle at the -x end; p1 = radius / size. */
    const val BAT = 23
    /** Bullseye bonus target; p1 = pop progress 0..1, p2 = golden. */
    const val TARGET = 24
    /** Glowing stick. */
    const val GLOW_CAPSULE = 25
    /** Glowing dot. */
    const val GLOW_DISC = 26
    /** Cartoon hand (open palm); p1 = 1 mirrors it. */
    const val HAND = 27
    /** Rounded panel as wide as the sprite; p1 = half-height, p2 = corner radius (fractions of size), p3 = rim 0..1. */
    const val ROUND_RECT = 28
    /** Soap bubble with a rainbow sheen; p1 = pop progress 0..1. */
    const val BUBBLE = 29
    /** Basketball; p1 = spin angle. */
    const val BASKETBALL = 30
    /** Fruit; p1 = kind (0 melon, 1 orange, 2 apple, 3 lemon, 4 golden), p2 = 0 whole, 1 or 2 a half (cut along the sprite's y axis). */
    const val FRUIT = 31
    /** A prickly cactus ball (don't slice it). */
    const val CACTUS = 32
}
