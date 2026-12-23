package com.openplay.games.bubbles

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.Shapes
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import com.openplay.pose.Joint
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Bubble Pop: bubbles drift up across a sunny meadow; pop them by touching them with your
 * hands. Rainbow bubbles are worth more, golden star bubbles the most, and popping several in
 * a row quickly builds a combo. One minute per round. Great for the youngest players.
 */
class BubbleGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("bubbles", "Bubble Pop", settings, scores) {

    override val howToPlay = "Pop the bubbles with your hands! Rainbow bubbles score\n" +
        "more, golden stars the most. Pop quickly for a combo."
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nwith space to stretch both arms wide and overhead."
    override val tagline = "Pop bubbles with your hands"

    enum class Kind(val points: Int) { PLAIN(10), RAINBOW(30), STAR(100) }

    class Bubble(var x: Float, var y: Float, val r: Float, val kind: Kind, val vy: Float, val wobble: Float) {
        var popped = 0f
    }

    val bubbles = ArrayList<Bubble>()
    var popped = 0
        private set
    private var timeLeft = 0f
    private var spawnClock = 0f
    private var combo = 0
    private var comboClock = 0f
    private lateinit var sceneShader: GlProgram
    private val hands = FloatArray(4)

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        sceneShader = gl.shaders.program("fullscreen.vert", "meadow.frag")
    }

    private val rate get() = when (difficulty) { Difficulty.ROOKIE -> 1.3f; Difficulty.ALL_STAR -> 1.9f; Difficulty.PRO -> 2.6f }
    private val speed get() = when (difficulty) { Difficulty.ROOKIE -> 0.07f; Difficulty.ALL_STAR -> 0.1f; Difficulty.PRO -> 0.14f }

    override fun startRound() {
        bubbles.clear()
        popped = 0
        timeLeft = ROUND_SECONDS
        spawnClock = 0f
        combo = 0
    }

    override fun statusText() = "${timeLeft.toInt()} s"

    override fun updateAlways(dt: Float) {
        val body = frame.input.body
        // A big player on screen so the hands reach most of it.
        body.anchorOffsetX = 0f
        body.anchorY = 0.08f
        body.torsoOnScreen = 0.3f
        if (phase != Phase.PLAYING) {
            // Idle bubbles drift by on the title screen.
            if (bubbles.size < 8 && rng.nextFloat() < dt * 1.5f) spawn()
            moveBubbles(dt)
        }
    }

    private fun spawn() {
        val k = rng.nextFloat()
        val kind = when {
            k < 0.08f -> Kind.STAR
            k < 0.3f -> Kind.RAINBOW
            else -> Kind.PLAIN
        }
        val r = when (kind) { Kind.STAR -> 0.05f; Kind.RAINBOW -> 0.065f; Kind.PLAIN -> 0.045f + rng.nextFloat() * 0.035f }
        val x = aspect * (0.1f + rng.nextFloat() * 0.8f)
        bubbles += Bubble(x, -r, r, kind, speed * (0.8f + rng.nextFloat() * 0.5f) * (if (kind == Kind.STAR) 1.4f else 1f), rng.nextFloat() * 6.28f)
    }

    private fun moveBubbles(dt: Float) {
        for (b in bubbles) {
            if (b.popped > 0f) { b.popped += dt; continue }
            b.y += b.vy * dt
            b.x += sin(frame.time * 1.3f + b.wobble) * 0.03f * dt
        }
        bubbles.removeAll { it.popped > 0.35f || it.y > 1.1f }
    }

    override fun updatePlaying(dt: Float) {
        timeLeft -= dt
        if (timeLeft <= 0f) {
            timeLeft = 0f
            endRound(if (popped >= 40) "$popped bubbles! Bubble champion!" else "$popped bubbles popped!")
            return
        }
        spawnClock -= dt
        if (spawnClock <= 0f) {
            spawnClock = 1f / rate
            spawn()
        }
        moveBubbles(dt)
        comboClock -= dt
        if (comboClock <= 0f) combo = 0

        // Hands (and a finger on the phone) pop bubbles.
        val input = frame.input
        var n = 0
        if (input.hasBody) {
            val b = input.body
            for (w in listOf(Joint.LEFT_WRIST, Joint.RIGHT_WRIST)) if (b.visible[w.ordinal]) {
                hands[n * 2] = b.sx[w.ordinal]; hands[n * 2 + 1] = b.sy[w.ordinal]; n++
            }
        } else if (input.fingerDown) {
            hands[0] = input.fingerX; hands[1] = input.fingerY; n = 1
        }
        val reach = input.body.torsoOnScreen * 0.12f
        for (bb in bubbles) {
            if (bb.popped > 0f) continue
            for (i in 0 until n) {
                if (hypot(hands[i * 2] - bb.x, hands[i * 2 + 1] - bb.y) < bb.r + reach) {
                    pop(bb)
                    break
                }
            }
        }
    }

    private fun pop(b: Bubble) {
        b.popped = 1e-3f
        popped++
        combo++
        comboClock = 1.2f
        val bonus = if (combo >= 3) minOf(combo, 10) * 2 else 0
        addScore(b.kind.points + bonus, b.x, b.y + 0.05f)
        if (combo >= 3) floater("Combo x$combo!", b.x, b.y + 0.12f, 0.045f, 0.6f, 1f, 0.7f)
        frame.sound.play(Sfx.POP, if (b.kind == Kind.PLAIN) 0.7f else 1f, ((b.x / aspect) * 2f - 1f).coerceIn(-1f, 1f))
        if (b.kind == Kind.STAR) {
            frame.sound.play(Sfx.CHIME)
            confetti(b.x, b.y, 30)
        }
    }

    override fun drawBackground() {
        if (backdrop("bg_meadow")) {
            panel(aspect / 2f, 0.5f, aspect * 1.1f, 1.1f, 0f, 0.05f, 0.08f, 0.2f, 0.15f) // soften, so bubbles and words stand out
            return
        }
        sceneShader.use()
        sceneShader.set1f("uTime", frame.time)
        sceneShader.set1f("uAspect", aspect)
        gl.drawFullscreen()
    }

    override fun drawWorld() {
        drawAvatar(KID, if (phase == Phase.PLAYING) 1f else 0.85f)
        for (b in bubbles) {
            val pop = b.popped / 0.35f
            val size = b.r * (1f + pop * 0.6f)
            val tint = when (b.kind) {
                Kind.PLAIN -> floatArrayOf(0.75f, 0.9f, 1f)
                Kind.RAINBOW -> floatArrayOf(1f, 0.75f, 1f)
                Kind.STAR -> floatArrayOf(1f, 0.9f, 0.4f)
            }
            shape(Shapes.BUBBLE, b.x, b.y, size, tint[0], tint[1], tint[2], 1f, p1 = pop, p2 = if (b.kind == Kind.RAINBOW) 1f else 0f, angle = b.wobble + frame.time * 0.3f)
            if (b.kind == Kind.STAR && pop == 0f) shape(Shapes.STAR, b.x, b.y, b.r * 0.55f, 1f, 0.85f, 0.2f, 1f, angle = frame.time)
        }
    }

    companion object {
        const val ROUND_SECONDS = 60f
        val KID = Avatar(
            shirt = floatArrayOf(0.35f, 0.6f, 1f), pants = floatArrayOf(0.25f, 0.3f, 0.55f),
            hat = floatArrayOf(1f, 0.45f, 0.3f), hatStyle = 0,
        )
    }
}
