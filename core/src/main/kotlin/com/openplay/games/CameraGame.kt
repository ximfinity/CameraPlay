package com.openplay.games

import com.openplay.audio.Ambience
import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.engine.FrameState
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.gl.GLES30
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import com.openplay.gl.SpriteBatch
import com.openplay.gl.TextRenderer
import com.openplay.pose.Joint
import com.openplay.pose.PoseCoach
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Base for camera games. Handles the shared flow:
 * ATTRACT (title, how to play, raise both hands or tap to start) -> COUNTDOWN (3, 2, 1) ->
 * PLAYING -> OVER (score, best) -> back to ATTRACT.
 *
 * Games draw in screen units (x in [0, aspect], y in [0, 1]) with [shape] and [label]; shapes
 * are drawn in the order they are added, labels on top of every shape.
 */
abstract class CameraGame(val id: String, val title: String, protected val settings: GameSettings, private val scores: ScoreStore) {

    enum class Phase { ATTRACT, COUNTDOWN, PLAYING, OVER }

    /** Instructions shown on the attract screen; use \n for line breaks. */
    protected abstract val howToPlay: String
    open val ambience: Ambience = Ambience.SILENT

    var phase = Phase.ATTRACT
        private set
    protected var phaseTime = 0f
        private set
    var score = 0
        protected set
    var best = 0
        private set
    protected var aspect = 16f / 9f
        private set
    protected val rng = Random(Random.nextLong())
    protected lateinit var frame: FrameState
        private set
    protected lateinit var gl: GlResources
        private set
    protected var difficulty = Difficulty.ROOKIE
        private set

    private var overMessage = ""
    private var newBest = false
    private var lastCount = -1
    private var startHold = 0f
    private var pendingFanfare = -1f
    private var bestLoadedFor: Difficulty? = null

    private class Floater(val text: String, val x: Float, val y: Float, val h: Float, val r: Float, val g: Float, val b: Float, var age: Float = 0f)
    private val floaters = ArrayList<Floater>()
    private var shownScore = 0
    private var scoreBounce = 0f

    private class Banner(val text: String, val sub: String, val r: Float, val g: Float, val b: Float, val seconds: Float, var age: Float = 0f)
    private var banner: Banner? = null

    private class Bit(var x: Float, var y: Float, var vx: Float, var vy: Float, var age: Float, val r: Float, val g: Float, val b: Float, var spin: Float)
    private val confettiBits = ArrayList<Bit>()

    protected val shapes = SpriteBatch(4000)
    /** Shapes drawn over the camera window (its skeleton and arrows). */
    private val overlay = SpriteBatch(200)
    private lateinit var shapeProgram: GlProgram
    private lateinit var windowProgram: GlProgram
    private var windowTexture = 0
    private var windowImageNanos = -1L
    private val text = TextRenderer()
    private class Label(val s: String, val x: Float, val y: Float, val h: Float, val r: Float, val g: Float, val b: Float, val a: Float, val left: Boolean = false)
    private val labels = ArrayList<Label>()

    open fun onSurfaceCreated(gl: GlResources) {
        this.gl = gl
        shapeProgram = gl.shaders.program("sprite.vert", "shape.frag")
        windowProgram = gl.shaders.program("camera_window.vert", "camera_window.frag")
        text.onSurfaceCreated(gl)
        shapes.onSurfaceCreated()
        overlay.onSurfaceCreated()
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        windowTexture = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, windowTexture)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        windowImageNanos = -1L
    }

    open fun onResize(widthPx: Int, heightPx: Int) {}

    // --- Hooks for games ------------------------------------------------------------------------

    protected abstract fun startRound()
    protected abstract fun updatePlaying(dt: Float)
    /** Called every frame in every phase, before [updatePlaying] (animations that never stop). */
    protected open fun updateAlways(dt: Float) {}
    /** Full-screen background passes (drawn first, e.g. the ray-traced ballpark). */
    protected abstract fun drawBackground()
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

    /** Floating text that rises and fades. */
    protected fun floater(text: String, x: Float, y: Float, h: Float = 0.06f, r: Float = 1f, g: Float = 1f, b: Float = 1f) {
        floaters += Floater(text, x, y, h, r, g, b)
    }

    /** A big message across the middle of the screen ("HOME RUN!"). */
    protected fun banner(text: String, sub: String = "", r: Float = 1f, g: Float = 0.85f, b: Float = 0.2f, seconds: Float = 2f) {
        banner = Banner(text, sub, r, g, b, seconds)
    }

    protected fun shape(type: Int, x: Float, y: Float, size: Float, r: Float, g: Float, b: Float, a: Float = 1f, p1: Float = 0f, p2: Float = 0f, p3: Float = 0f, angle: Float = 0f) =
        shapes.add(x, y, angle, size, r, g, b, a, type.toFloat(), p1, p2, p3)

    /** A rounded stick from (x0, y0) to (x1, y1) with the given [radius]. */
    protected fun capsule(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float, r: Float, g: Float, b: Float, a: Float = 1f, type: Int = Shapes.CAPSULE) =
        capsuleIn(shapes, x0, y0, x1, y1, radius, r, g, b, a, type)

    private fun capsuleIn(batch: SpriteBatch, x0: Float, y0: Float, x1: Float, y1: Float, radius: Float, r: Float, g: Float, b: Float, a: Float = 1f, type: Int = Shapes.CAPSULE) {
        val half = hypot(x1 - x0, y1 - y0) * 0.5f
        val size = half + radius
        batch.add((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, atan2(y1 - y0, x1 - x0), size, r, g, b, a, type.toFloat(), radius / size)
    }

    protected fun label(s: String, x: Float, y: Float, h: Float, r: Float = 1f, g: Float = 1f, b: Float = 1f, a: Float = 1f) {
        labels += Label(s, x, y, h, r, g, b, a)
    }

    protected fun confetti(x: Float, y: Float, count: Int) {
        repeat(count) {
            val an = rng.nextFloat() * 6.283f
            val v = 0.2f + rng.nextFloat() * 0.6f
            val c = CONFETTI[rng.nextInt(CONFETTI.size)]
            confettiBits += Bit(x, y, cos(an) * v, sin(an) * v + 0.3f, 0f, c[0], c[1], c[2], rng.nextFloat() * 6f)
        }
    }

    /**
     * Draws the player as a glowing "ghost" skeleton where [com.openplay.pose.BodyMapper] put
     * them, so they can see themselves holding the bat.
     */
    protected fun drawGhost(alpha: Float = 1f) {
        val body = frame.input.body
        if (!frame.input.hasBody || !settings.showSkeleton) return
        val sx = body.sx
        val sy = body.sy
        val v = body.visible
        val t = body.torsoOnScreen
        val limb = t * 0.06f
        val (r, g, b) = Triple(0.45f, 0.85f, 1f)
        val al = 0.85f * alpha
        fun bone(a: Joint, c: Joint, w: Float) {
            if (v[a.ordinal] && v[c.ordinal]) capsule(sx[a.ordinal], sy[a.ordinal], sx[c.ordinal], sy[c.ordinal], w, r, g, b, al, Shapes.GLOW_CAPSULE)
        }
        // Torso: one broad stick from the neck to the hips, as wide as the shoulders.
        val ls = Joint.LEFT_SHOULDER.ordinal
        val rs = Joint.RIGHT_SHOULDER.ordinal
        val lh = Joint.LEFT_HIP.ordinal
        val rh = Joint.RIGHT_HIP.ordinal
        if (v[ls] && v[rs]) {
            val nx = (sx[ls] + sx[rs]) * 0.5f
            val ny = (sy[ls] + sy[rs]) * 0.5f
            val hx = if (v[lh] && v[rh]) (sx[lh] + sx[rh]) * 0.5f else nx
            val hy = if (v[lh] && v[rh]) (sy[lh] + sy[rh]) * 0.5f else ny - t
            val width = (hypot(sx[ls] - sx[rs], sy[ls] - sy[rs]) * 0.42f).coerceIn(t * 0.15f, t * 0.4f)
            capsule(nx, ny - width * 0.3f, hx, hy + width * 0.3f, width, r, g, b, al * 0.8f, Shapes.GLOW_CAPSULE)
        }
        bone(Joint.LEFT_HIP, Joint.LEFT_KNEE, limb)
        bone(Joint.LEFT_KNEE, Joint.LEFT_ANKLE, limb * 0.9f)
        bone(Joint.RIGHT_HIP, Joint.RIGHT_KNEE, limb)
        bone(Joint.RIGHT_KNEE, Joint.RIGHT_ANKLE, limb * 0.9f)
        bone(Joint.LEFT_SHOULDER, Joint.LEFT_ELBOW, limb * 0.9f)
        bone(Joint.LEFT_ELBOW, Joint.LEFT_WRIST, limb * 0.8f)
        bone(Joint.RIGHT_SHOULDER, Joint.RIGHT_ELBOW, limb * 0.9f)
        bone(Joint.RIGHT_ELBOW, Joint.RIGHT_WRIST, limb * 0.8f)
        val n = Joint.NOSE.ordinal
        if (v[n]) shape(Shapes.GLOW_DISC, sx[n], sy[n] + t * 0.05f, t * 0.19f, r, g, b, al)
        for (w in listOf(Joint.LEFT_WRIST, Joint.RIGHT_WRIST)) {
            if (v[w.ordinal]) shape(Shapes.GLOW_DISC, sx[w.ordinal], sy[w.ordinal], limb * 1.5f, 1f, 1f, 1f, 0.8f * alpha)
        }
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
        val d = settings.difficulty
        if (bestLoadedFor != d) {
            bestLoadedFor = d
            difficulty = d
            best = scores.best(id, d)
            if (phase != Phase.ATTRACT) setPhase(Phase.ATTRACT)
        }
    }

    fun update(frame: FrameState) {
        this.frame = frame
        aspect = frame.aspect
        val dt = frame.dt
        phaseTime += dt
        syncDifficulty()
        val input = frame.input
        val wantsStart = input.taps > 0 || input.body.handsUp() && input.hasBody

        when (phase) {
            Phase.ATTRACT -> {
                val before = startHold
                startHold = if (wantsStart) startHold + dt else (startHold - dt * 2f).coerceAtLeast(0f)
                if (input.taps > 0) startHold = START_HOLD
                if (wantsStart && before == 0f) frame.sound.play(Sfx.CLICK, 0.5f)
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
                if (phaseTime > OVER_SECONDS || (phaseTime > 2.5f && wantsStart)) setPhase(Phase.ATTRACT)
            }
        }
        updateAlways(dt)
        if (phase == Phase.PLAYING) updatePlaying(dt)

        if (score != shownScore) {
            shownScore = score
            scoreBounce = 1f
        }
        scoreBounce = (scoreBounce - dt * 3f).coerceAtLeast(0f)
        floaters.forEach { it.age += dt }
        floaters.removeAll { it.age > 1.2f }
        banner?.let { it.age += dt; if (it.age > it.seconds) banner = null }
        for (bit in confettiBits) {
            bit.age += dt
            bit.vy -= 0.9f * dt
            bit.vx *= 1f - dt * 0.8f
            bit.x += bit.vx * dt
            bit.y += bit.vy * dt
            bit.spin += dt * 8f
        }
        confettiBits.removeAll { it.age > 2.5f || it.y < -0.1f }
    }

    fun draw() {
        shapes.begin()
        labels.clear()
        drawBackground()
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
                label(overMessage, aspect / 2f, 0.72f, 0.11f, 1f, 0.9f, 0.3f)
                label("Score $score", aspect / 2f, 0.56f, 0.1f)
                if (newBest) label("NEW HIGH SCORE!", aspect / 2f, 0.43f, 0.07f, 0.5f, 1f, 0.6f)
                else label("High score $best", aspect / 2f, 0.43f, 0.06f, 0.8f, 0.8f, 0.8f)
                if (phaseTime > 2.5f) label("Raise both hands to play again", aspect / 2f, 0.3f, 0.05f, 0.8f, 0.9f, 1f, 0.6f + 0.4f * sin(phaseTime * 4f))
            }
        }

        banner?.let { bn ->
            val pop = 1f + 0.4f * kotlin.math.exp(-bn.age * 8f) * cos(bn.age * 20f)
            val fade = ((bn.seconds - bn.age) / 0.3f).coerceIn(0f, 1f)
            label(bn.text, aspect / 2f, 0.66f, 0.13f * pop, bn.r, bn.g, bn.b, fade)
            if (bn.sub.isNotEmpty()) label(bn.sub, aspect / 2f, 0.54f, 0.06f, 1f, 1f, 1f, fade)
        }
        for (f in floaters) {
            val k = f.age / 1.2f
            label(f.text, f.x, f.y + k * 0.1f, f.h * (1f + 0.3f * (1f - k)), f.r, f.g, f.b, 1f - k * k)
        }
        for (bit in confettiBits) {
            val a = (1f - bit.age / 2.5f).coerceIn(0f, 1f)
            shape(Shapes.DISC, bit.x, bit.y, 0.008f + 0.004f * sin(bit.spin), bit.r, bit.g, bit.b, a)
        }

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        shapeProgram.use()
        shapeProgram.set1f("uAspect", aspect)
        shapeProgram.set2f("uOffset", 0f, 0f)
        shapeProgram.set1f("uTime", frame.time)
        shapes.draw()
        overlay.begin()
        if (settings.showCameraWindow && frame.input.cameraActive) {
            drawCameraWindow()
            shapeProgram.use()
            overlay.draw()
        }
        for (l in labels) {
            val x = if (l.left) l.x + text.width(l.s, l.h) / 2f else l.x
            text.draw(l.s, x, l.y, l.h, aspect, l.r, l.g, l.b, l.a)
        }
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /**
     * A small live view of the camera in the bottom-left corner with the tracked skeleton on top,
     * framed green when the player is well placed, amber with a tip ("Take a few steps back")
     * when not. Bigger on the title screen, smaller while playing.
     */
    private fun drawCameraWindow() {
        val input = frame.input
        val image = input.cameraImage
        val advice = input.coach.advice
        val imgAspect = image?.let { it.width.toFloat() / it.height } ?: input.pose?.imageAspect ?: (4f / 3f)
        val playing = phase == Phase.PLAYING
        val w = if (playing) 0.24f else 0.34f
        val h = w / imgAspect
        val x0 = 0.03f
        val y0 = 0.03f
        val border = 0.006f
        val (br, bg, bb) = if (advice.good) Triple(0.3f, 0.9f, 0.4f) else Triple(1f, 0.7f, 0.15f)
        val pulse = if (advice.good) 1f else 0.75f + 0.25f * sin(frame.time * 6f)

        if (image != null && image.timestampNanos != windowImageNanos) {
            windowImageNanos = image.timestampNanos
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, windowTexture)
            GLES30.glTexImage2DRgba(image.width, image.height, image.rgba)
        }
        windowProgram.use()
        windowProgram.set4f("uRect", x0, y0, x0 + w, y0 + h)
        windowProgram.set1f("uAspect", aspect)
        windowProgram.set1f("uBorder", border)
        windowProgram.set4f("uBorderColor", br * pulse, bg * pulse, bb * pulse, 1f)
        windowProgram.set1f("uHasImage", if (image != null && windowImageNanos >= 0) 1f else 0f)
        windowProgram.set1f("uAlpha", 0.95f)
        windowProgram.texture("uTex", 0, windowTexture)
        gl.drawQuad()

        // The skeleton the tracker sees, on the picture.
        input.pose?.let { pose ->
            fun px(j: Joint) = x0 + pose.x(j) * w
            fun py(j: Joint) = y0 + pose.y(j) * h
            val (r, g, b) = if (advice.good) Triple(0.4f, 1f, 0.5f) else Triple(1f, 0.85f, 0.3f)
            for ((a, c) in BONES) {
                if (pose.visible(a) && pose.visible(c)) capsuleIn(overlay, px(a), py(a), px(c), py(c), 0.0035f, r, g, b, 0.95f)
            }
            for (j in Joint.entries) if (pose.visible(j)) overlay.add(px(j), py(j), 0f, 0.006f, 1f, 1f, 1f, 1f, Shapes.DISC.toFloat())
        }

        // An arrow toward the middle when they're off to one side.
        if (advice == PoseCoach.Advice.MOVE_LEFT || advice == PoseCoach.Advice.MOVE_RIGHT) {
            val dir = if (advice == PoseCoach.Advice.MOVE_RIGHT) 1f else -1f
            val cx = x0 + w / 2f + dir * w * 0.05f * sin(frame.time * 5f)
            val cy = y0 + h / 2f
            val len = w * 0.22f
            val tip = cx + dir * len / 2f
            capsuleIn(overlay, cx - dir * len / 2f, cy, tip, cy, 0.008f, 1f, 0.8f, 0.2f)
            capsuleIn(overlay, tip, cy, tip - dir * len * 0.35f, cy + len * 0.3f, 0.008f, 1f, 0.8f, 0.2f)
            capsuleIn(overlay, tip, cy, tip - dir * len * 0.35f, cy - len * 0.3f, 0.008f, 1f, 0.8f, 0.2f)
        }

        // The tip, above the window, when something needs fixing (the title screen says it in the middle).
        if (!advice.good && phase != Phase.ATTRACT) {
            val hgt = 0.045f
            labels += Label(advice.message, x0, y0 + h + border + hgt * 0.9f, hgt, br, bg, bb, 1f, left = true)
        }
    }

    private fun drawHud() {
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
        private val BONES = listOf(
            Joint.LEFT_SHOULDER to Joint.RIGHT_SHOULDER, Joint.LEFT_HIP to Joint.RIGHT_HIP,
            Joint.LEFT_SHOULDER to Joint.LEFT_HIP, Joint.RIGHT_SHOULDER to Joint.RIGHT_HIP,
            Joint.LEFT_SHOULDER to Joint.LEFT_ELBOW, Joint.LEFT_ELBOW to Joint.LEFT_WRIST,
            Joint.RIGHT_SHOULDER to Joint.RIGHT_ELBOW, Joint.RIGHT_ELBOW to Joint.RIGHT_WRIST,
            Joint.LEFT_HIP to Joint.LEFT_KNEE, Joint.LEFT_KNEE to Joint.LEFT_ANKLE,
            Joint.RIGHT_HIP to Joint.RIGHT_KNEE, Joint.RIGHT_KNEE to Joint.RIGHT_ANKLE,
        )
        const val OVER_SECONDS = 9f
        private val CONFETTI = arrayOf(
            floatArrayOf(1f, 0.3f, 0.4f), floatArrayOf(0.3f, 0.8f, 1f), floatArrayOf(1f, 0.85f, 0.2f),
            floatArrayOf(0.5f, 1f, 0.5f), floatArrayOf(0.85f, 0.45f, 1f),
        )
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
    /** Shaded baseball; p1 = spin angle. */
    const val BALL = 20
    /** Solid stick; p1 = radius / size (see CameraGame.capsule). */
    const val CAPSULE = 21
    /** Wooden bat, handle at the -x end; p1 = radius / size. */
    const val BAT = 23
    /** Bullseye bonus target; p1 = pop progress 0..1, p2 = golden. */
    const val TARGET = 24
    /** Glowing stick (the ghost skeleton). */
    const val GLOW_CAPSULE = 25
    /** Glowing dot. */
    const val GLOW_DISC = 26
    /** Cartoon hand (open palm); p1 = 1 mirrors it. */
    const val HAND = 27
}
