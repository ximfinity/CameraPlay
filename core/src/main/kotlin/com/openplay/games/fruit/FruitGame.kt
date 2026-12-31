package com.openplay.games.fruit

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.Shapes
import com.openplay.pose.Joint
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Fruit Chop: fruit is tossed up from the bottom of the screen; chop it in half with a fast
 * swipe of either hand. Melons are worth more, the golden fruit the most, and chopping several
 * with one swipe scores a combo. Prickly cactus balls get tossed up too: leave those alone.
 * One minute per round.
 */
class FruitGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("fruit", "Fruit Chop", settings, scores) {

    enum class Mode(val id: String, val label: String, val desc: String) {
        CLASSIC(
            "classic", "Classic",
            "Swipe your hands fast to chop the flying fruit!\nChop lots in one swipe for a combo. Avoid prickly cactuses!",
        ),
        ZEN(
            "zen", "Zen (No Cactus)",
            "Pure fruit slicing with zero cactuses — great for younger kids!\nGo wild chasing multi-fruit combos and golden fruit!",
        ),
        FRENZY(
            "frenzy", "Frenzy",
            "Rapid mega-waves packed with extra fruit and golden stars!\nWatch out for sneaky cactuses mixed into the frenzy!",
        ),
    }

    val mode: Mode
        get() = Mode.entries.firstOrNull { it.id == selectedModeId } ?: Mode.CLASSIC

    override val modeSectionLabel = "Slice mode"
    override val difficultyHelp = "Tunes wave speed, swipe speed threshold & cactus frequency."
    override val startModes = Mode.entries.map { ModeOption(it.id, it.label) }
    override val howToPlay: String get() = mode.desc
    override fun scoreKey(): String = if (mode == Mode.CLASSIC) id else "${id}_${mode.id}"
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nwith elbows free and plenty of room to swipe fast."
    override val tagline = "Chop flying fruit with fast hands"
    override val backgroundMusicAsset = "music/fruit_pop.ogg"

    /** [art] names the sprite (`art/<art>.png`, and `<art>_half.png` for a cut half). */
    enum class Kind(val shade: Int, val points: Int, val radius: Float, val flesh: FloatArray, val art: String) {
        MELON(0, 15, 0.1f, floatArrayOf(0.95f, 0.25f, 0.3f), "fruit_melon"),
        ORANGE(1, 10, 0.075f, floatArrayOf(1f, 0.65f, 0.15f), "fruit_orange"),
        APPLE(2, 10, 0.07f, floatArrayOf(1f, 0.95f, 0.7f), "fruit_apple"),
        LEMON(3, 10, 0.07f, floatArrayOf(1f, 0.95f, 0.4f), "fruit_lemon"),
        GOLDEN(4, 50, 0.07f, floatArrayOf(1f, 0.85f, 0.3f), "fruit_golden"),
        CACTUS(-1, -25, 0.075f, floatArrayOf(0.4f, 0.8f, 0.4f), "cactus_ball"),
    }

    class Fruit(var x: Float, var y: Float, var vx: Float, var vy: Float, val kind: Kind, var spin: Float, val spinRate: Float) {
        var chopped = false
        val r get() = kind.radius
    }

    /** A half of a chopped fruit, flying apart and falling. */
    private class Half(var x: Float, var y: Float, var vx: Float, var vy: Float, val kind: Kind, val side: Int, var angle: Float, val spin: Float, var age: Float = 0f)
    private class Drop(var x: Float, var y: Float, var vx: Float, var vy: Float, val c: FloatArray, var age: Float = 0f)
    private class SliceFlash(val x: Float, val y: Float, val dx: Float, val dy: Float, val c: FloatArray, var age: Float = 0f)
    /** Where a hand has been lately, for the swipe trail and speed. */
    private class Trail { val x = FloatArray(8); val y = FloatArray(8); var n = 0; var speed = 0f; var lastX = 0f; var lastY = 0f; var has = false; var lastTime = 0f; var comboUntil = 0f; var comboCount = 0 }

    val fruits = ArrayList<Fruit>()
    private val halves = ArrayList<Half>()
    private val drops = ArrayList<Drop>()
    private val flashes = ArrayList<SliceFlash>()
    private val trails = arrayOf(Trail(), Trail(), Trail())
    var chopped = 0
        private set
    var cactusHits = 0
        private set
    private var timeLeft = 0f
    private var waveClock = 0f
    private var ouch = 0f

    private val gravity = 0.95f
    private val waveEvery get() = when (difficulty) { Difficulty.ROOKIE -> 1.6f; Difficulty.ALL_STAR -> 1.25f; Difficulty.PRO -> 0.95f } * (if (mode == Mode.FRENZY) 0.72f else 1f)
    private val maxPerWave get() = when (difficulty) { Difficulty.ROOKIE -> 2; Difficulty.ALL_STAR -> 3; Difficulty.PRO -> 4 } + (if (mode == Mode.FRENZY) 2 else 0)
    private val cactusChance get() = if (mode == Mode.ZEN) 0f else when (difficulty) { Difficulty.ROOKIE -> 0.07f; Difficulty.ALL_STAR -> 0.12f; Difficulty.PRO -> 0.17f }
    /** How fast (screen heights a second) a hand must move to chop. */
    private val chopSpeed get() = when (difficulty) { Difficulty.ROOKIE -> 0.7f; Difficulty.ALL_STAR -> 0.95f; Difficulty.PRO -> 1.2f }

    override fun startRound() {
        fruits.clear(); halves.clear(); drops.clear(); flashes.clear()
        chopped = 0
        cactusHits = 0
        timeLeft = ROUND_SECONDS
        waveClock = 0.8f
        trails.forEach { it.has = false; it.n = 0 }
    }

    override fun statusText() = "${timeLeft.toInt()} s"

    override fun updateAlways(dt: Float) {
        val body = frame.input.body
        body.anchorOffsetX = 0f
        body.anchorY = 0.05f
        body.torsoOnScreen = 0.25f
        if (phase != Phase.PLAYING && fruits.size < 3 && rng.nextFloat() < dt * 0.8f) toss(1, allowCactus = false)
        moveAll(dt)
        ouch = (ouch - dt).coerceAtLeast(0f)
    }

    /** Tosses [n] things up from below the screen. */
    private fun toss(n: Int, allowCactus: Boolean = true) {
        val goldenChance = if (mode == Mode.FRENZY) 0.11f else 0.05f
        repeat(n) {
            val k = rng.nextFloat()
            val kind = when {
                allowCactus && k < cactusChance -> Kind.CACTUS
                k < cactusChance + goldenChance -> Kind.GOLDEN
                k < 0.35f -> Kind.MELON
                k < 0.55f -> Kind.ORANGE
                k < 0.78f -> Kind.APPLE
                else -> Kind.LEMON
            }
            val x = aspect * (0.2f + rng.nextFloat() * 0.6f)
            // Aim the top of the arc somewhere in the upper middle of the screen.
            val apex = 0.6f + rng.nextFloat() * 0.3f
            val vy = kotlin.math.sqrt(2f * gravity * (apex + 0.1f))
            val flight = 2f * vy / gravity
            val landX = aspect * (0.15f + rng.nextFloat() * 0.7f)
            fruits += Fruit(x, -0.1f, (landX - x) / flight, vy, kind, rng.nextFloat() * 6.28f, (rng.nextFloat() - 0.5f) * 4f)
        }
    }

    private fun moveAll(dt: Float) {
        for (f in fruits) {
            f.vy -= gravity * dt
            f.x += f.vx * dt
            f.y += f.vy * dt
            f.spin += f.spinRate * dt
        }
        fruits.removeAll { it.chopped || (it.vy < 0f && it.y < -0.15f) }
        for (h in halves) {
            h.age += dt
            h.vy -= gravity * 1.2f * dt
            h.x += h.vx * dt
            h.y += h.vy * dt
            h.angle += h.spin * dt
        }
        halves.removeAll { it.y < -0.2f || it.age > 3f }
        for (d in drops) {
            d.age += dt
            d.vy -= gravity * dt
            d.x += d.vx * dt
            d.y += d.vy * dt
        }
        drops.removeAll { it.age > 0.7f }
        for (fl in flashes) fl.age += dt
        flashes.removeAll { it.age > 0.32f }
    }

    override fun updatePlaying(dt: Float) {
        timeLeft -= dt
        if (timeLeft <= 0f) {
            timeLeft = 0f
            endRound(when {
                chopped >= 45 -> "$chopped fruits! Master chopper!"
                chopped >= 20 -> "$chopped fruits chopped. Great swiping!"
                else -> "$chopped fruits chopped!"
            })
            return
        }
        waveClock -= dt
        if (waveClock <= 0f) {
            waveClock = waveEvery * (0.8f + rng.nextFloat() * 0.4f)
            toss(1 + rng.nextInt(maxPerWave))
        }
        // Hands (or a finger) swipe.
        val input = frame.input
        val body = input.body
        var used = 0
        if (input.hasBody) {
            for (w in listOf(Joint.LEFT_WRIST, Joint.RIGHT_WRIST)) {
                val i = w.ordinal
                if (body.visible[i]) swipe(trails[used], body.sx[i], body.sy[i]) else trails[used].has = false
                used++
            }
        } else if (input.fingerDown) {
            swipe(trails[2], input.fingerX, input.fingerY)
        }
        if (!input.fingerDown) trails[2].has = false
    }

    /** One hand moved from where it was to ([x], [y]): chop anything it swept through fast. */
    private fun swipe(t: Trail, x: Float, y: Float) {
        val now = frame.time
        if (!t.has) {
            t.has = true; t.lastX = x; t.lastY = y; t.n = 0; t.speed = 0f; t.lastTime = now
            return
        }
        val dx = x - t.lastX
        val dy = y - t.lastY
        val moved = hypot(dx, dy)
        if (moved < 1e-5f) {
            // No new camera pose this frame (poses come slower than frames).
            if (now - t.lastTime > 0.15f) t.speed = 0f
            return
        }
        val speed = moved / (now - t.lastTime).coerceIn(1f / 120f, 0.2f)
        t.lastTime = now
        t.speed = t.speed * 0.3f + speed * 0.7f
        System.arraycopy(t.x, 0, t.x, 1, t.x.size - 1)
        System.arraycopy(t.y, 0, t.y, 1, t.y.size - 1)
        t.x[0] = x; t.y[0] = y
        t.n = minOf(t.n + 1, t.x.size)
        val x0 = t.lastX
        val y0 = t.lastY
        t.lastX = x; t.lastY = y
        if (t.speed < chopSpeed) return
        val reach = frame.input.body.torsoOnScreen * 0.08f
        for (f in fruits) {
            if (f.chopped) continue
            if (segmentDistance(f.x, f.y, x0, y0, x, y) > f.r + reach) continue
            chop(f, dx, dy, t)
        }
    }

    private fun chop(f: Fruit, dx: Float, dy: Float, t: Trail) {
        f.chopped = true
        val pan = ((f.x / aspect) * 2f - 1f).coerceIn(-1f, 1f)
        if (f.kind == Kind.CACTUS) {
            cactusHits++
            score = (score + f.kind.points).coerceAtLeast(0)
            floater("Ouch! ${f.kind.points}", f.x, f.y + 0.06f, 0.06f, 1f, 0.45f, 0.35f)
            frame.sound.play(Sfx.BONK, 1f, pan)
            ouch = 0.5f
            repeat(10) { burst(f.x, f.y, f.kind.flesh) }
            return
        }
        chopped++
        // The cut runs along the swipe; the halves fly apart across it.
        val cut = atan2(dy, dx)
        val nx = -sin(cut)
        val ny = cos(cut)
        flashes += SliceFlash(f.x, f.y, cos(cut), sin(cut), f.kind.flesh)
        for (side in 1..2) {
            val s = if (side == 1) -1f else 1f
            halves += Half(f.x, f.y, f.vx + nx * s * 0.25f, f.vy * 0.5f + ny * s * 0.25f, f.kind, side, cut - 1.5708f, s * 3f)
        }
        repeat(14) { burst(f.x, f.y, f.kind.flesh) }
        // Several fruits in one swipe make a combo.
        val now = frame.time
        t.comboCount = if (now < t.comboUntil) t.comboCount + 1 else 1
        t.comboUntil = now + 0.3f
        val bonus = if (t.comboCount >= 2) t.comboCount * 10 else 0
        addScore(f.kind.points + bonus, f.x, f.y + 0.07f)
        if (t.comboCount >= 2) floater("Combo x${t.comboCount}!", f.x, f.y + 0.15f, 0.05f, 0.6f, 1f, 0.7f)
        frame.sound.play(Sfx.SPLASH, 0.8f, pan)
        frame.sound.play(Sfx.SWOOSH, 0.5f, pan)
        if (f.kind == Kind.GOLDEN) {
            frame.sound.play(Sfx.CHIME)
            confetti(f.x, f.y, 30)
        }
    }

    private fun burst(x: Float, y: Float, c: FloatArray) {
        val a = rng.nextFloat() * 6.283f
        val v = 0.15f + rng.nextFloat() * 0.45f
        drops += Drop(x, y, cos(a) * v, sin(a) * v + 0.15f, c)
    }

    override fun drawBackground() {
        if (backdrop("bg_fruit")) return
        // A sunny wooden fruit stand: sky, an awning and planks.
        panel(aspect / 2f, 0.5f, aspect * 1.1f, 1.1f, 0f, 0.55f, 0.8f, 1f)
        panel(aspect / 2f, 0.88f, aspect * 1.1f, 0.06f, 0f, 1f, 0.95f, 0.9f)
        val stripes = 12
        for (i in 0 until stripes) {
            val x = aspect * (i + 0.5f) / stripes
            val red = i % 2 == 0
            panel(x, 0.95f, aspect / stripes, 0.1f, 0f, if (red) 0.9f else 1f, if (red) 0.25f else 0.97f, if (red) 0.25f else 0.93f)
            shape(Shapes.DISC, x, 0.9f, aspect / stripes / 2f, if (red) 0.9f else 1f, if (red) 0.25f else 0.97f, if (red) 0.25f else 0.93f)
        }
        for (i in 0 until 5) {
            val y = 0.04f + i * 0.075f
            panel(aspect / 2f, y, aspect * 1.1f, 0.068f, 0.01f, 0.62f - i * 0.02f, 0.42f - i * 0.015f, 0.24f, 1f)
        }
    }

    override fun drawWorld() {
        drawAvatar(CHEF, if (phase == Phase.PLAYING) 1f else 0.85f, excited = flashes.isNotEmpty())
        for (h in halves) {
            val a = (1f - (h.age - 2f).coerceAtLeast(0f)).coerceIn(0f, 1f)
            if (h.kind == Kind.CACTUS) continue
            // Half art shows one cut half; the other half is the same picture mirrored.
            if (image(h.kind.art + "_half", h.x, h.y, h.kind.radius * 2.3f, a, angle = h.angle, flip = h.side == 2)) continue
            shape(Shapes.FRUIT, h.x, h.y, h.kind.radius, 1f, 1f, 1f, a, p1 = h.kind.shade.toFloat(), p2 = h.side.toFloat(), angle = h.angle)
        }
        for (f in fruits) {
            if (f.kind == Kind.CACTUS) {
                // Pulsing red danger warning aura around prickly cactus balls!
                val pulse = 0.5f + 0.5f * sin(frame.time * 9f)
                shape(Shapes.GLOW, f.x, f.y, f.r * 2.1f, 1f, 0.22f, 0.18f, 0.25f + 0.2f * pulse)
                shape(Shapes.RING, f.x, f.y, f.r * (1.28f + 0.08f * pulse), 1f, 0.35f, 0.28f, 0.55f, p1 = 0.1f)
                if (image(f.kind.art, f.x, f.y, f.r * 2.5f, angle = sin(f.spin) * 0.4f)) continue
                shape(Shapes.CACTUS, f.x, f.y, f.r * 1.15f, 1f, 1f, 1f, angle = f.spin * 0.3f)
                continue
            }
            if (f.kind == Kind.GOLDEN) {
                shape(Shapes.GLOW, f.x, f.y, f.r * 2.8f, 1f, 0.88f, 0.3f, 0.65f)
                // Orbiting golden star sparkles around Golden Fruit!
                for (s in 0..2) {
                    val a = frame.time * 3.5f + s * 2.09f
                    shape(Shapes.STAR, f.x + cos(a) * f.r * 1.35f, f.y + sin(a) * f.r * 1.35f, 0.016f, 1f, 0.96f, 0.45f, 0.95f, angle = a)
                }
            }
            if (image(f.kind.art, f.x, f.y, f.r * 2.3f, angle = f.spin)) continue
            shape(Shapes.FRUIT, f.x, f.y, f.r, 1f, 1f, 1f, p1 = f.kind.shade.toFloat(), angle = f.spin)
            if (f.kind == Kind.APPLE) {
                val sx = f.x - sin(f.spin) * f.r * 0.85f
                val sy = f.y + cos(f.spin) * f.r * 0.85f
                capsule(sx, sy, sx - sin(f.spin) * f.r * 0.3f, sy + cos(f.spin) * f.r * 0.3f, f.r * 0.08f, 0.4f, 0.25f, 0.1f)
            }
        }
        // Crisp diagonal katana slice flashes & juicy mist rings!
        for (fl in flashes) {
            val k = fl.age / 0.32f
            val a = (1f - k).coerceIn(0f, 1f)
            val half = 0.11f + k * 0.09f
            shape(Shapes.GLOW, fl.x, fl.y, 0.09f + k * 0.12f, fl.c[0], fl.c[1], fl.c[2], a * 0.55f)
            shape(Shapes.RING, fl.x, fl.y, 0.04f + k * 0.12f, fl.c[0], fl.c[1], fl.c[2], a * 0.65f, p1 = 0.12f)
            capsule(fl.x - fl.dx * half, fl.y - fl.dy * half, fl.x + fl.dx * half, fl.y + fl.dy * half, 0.008f * a, 1f, 0.98f, 0.82f, a, Shapes.GLOW_CAPSULE)
        }
        for (d in drops) {
            val a = (1f - d.age / 0.7f).coerceIn(0f, 1f)
            shape(Shapes.GLOW, d.x, d.y, 0.018f * a, d.c[0], d.c[1], d.c[2], a * 0.35f)
            shape(Shapes.DISC, d.x, d.y, 0.0095f * (1f - d.age * 0.8f), d.c[0], d.c[1], d.c[2], a)
        }
        // Dual-layer electric cyan & bright white katana swipe trails behind fast hands!
        for (t in trails) {
            if (!t.has || t.n < 2 || t.speed < chopSpeed * 0.7f) continue
            val glow = ((t.speed - chopSpeed * 0.7f) / chopSpeed).coerceIn(0.25f, 1f)
            for (i in 0 until t.n - 1) {
                val k = 1f - i / t.x.size.toFloat()
                capsule(t.x[i], t.y[i], t.x[i + 1], t.y[i + 1], 0.022f * k + 0.006f, 0.25f, 0.88f, 1f, glow * k * 0.55f, Shapes.GLOW_CAPSULE)
                capsule(t.x[i], t.y[i], t.x[i + 1], t.y[i + 1], 0.0085f * k + 0.002f, 1f, 0.98f, 0.9f, glow * k, Shapes.GLOW_CAPSULE)
            }
            shape(Shapes.STAR, t.x[0], t.y[0], 0.022f * glow, 1f, 0.98f, 0.75f, glow * 0.9f, angle = frame.time * 12f)
        }
        if (ouch > 0f) panel(aspect / 2f, 0.5f, aspect * 1.1f, 1.1f, 0f, 1f, 0.2f, 0.1f, ouch * 0.35f)
    }

    companion object {
        const val ROUND_SECONDS = 60f
        val CHEF = Avatar(
            shirt = floatArrayOf(1f, 1f, 1f), pants = floatArrayOf(0.3f, 0.3f, 0.35f),
            hat = floatArrayOf(1f, 0.4f, 0.35f), hatStyle = 0,
        )

        /** Distance from (px, py) to the segment (ax, ay)-(bx, by). */
        fun segmentDistance(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
            val vx = bx - ax
            val vy = by - ay
            val l2 = vx * vx + vy * vy
            val t = if (l2 < 1e-9f) 0f else (((px - ax) * vx + (py - ay) * vy) / l2).coerceIn(0f, 1f)
            return hypot(px - (ax + vx * t), py - (ay + vy * t))
        }
    }
}
