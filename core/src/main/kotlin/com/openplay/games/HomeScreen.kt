package com.openplay.games

import com.openplay.audio.Sfx
import com.openplay.engine.GameSettings
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import kotlin.math.sin

/**
 * The menu: one big tile per game. Raise a hand to bring up the hand cursor, and hold it over a
 * tile to fill its ring and open the game (or tap a tile on the phone).
 */
class HomeScreen(settings: GameSettings, val games: List<CameraGame>) : Screen("home", "OpenPlay", settings) {

    /** The id of the game the player picked; the engine opens it and clears this. */
    var chosen: String? = null

    private val buttons = games.map { HoverButton(HOLD_SECONDS) }
    private lateinit var menuShader: GlProgram

    override val showCursor get() = true
    override val smallCameraWindow get() = true

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        menuShader = gl.shaders.program("fullscreen.vert", "menu.frag")
    }

    override fun onShow() {
        super.onShow()
        chosen = null
        buttons.forEach { it.reset() }
    }

    /** The screen box of tile [i]: x0, y0, x1, y1. Up to three in a row; more go in a grid. */
    fun tileBox(i: Int): FloatArray {
        val n = games.size
        if (n <= 3) {
            val w = minOf(0.46f, (aspect - 0.12f) / n - 0.05f)
            val gap = 0.05f
            val total = n * w + (n - 1) * gap
            val x0 = aspect / 2f - total / 2f + i * (w + gap)
            return floatArrayOf(x0, TILE_Y0, x0 + w, TILE_Y1)
        }
        // A grid to the right of the camera window (bottom left). Use 4 columns for 7..12 games.
        val cols = if (n > 6) 4 else 3
        val rows = (n + cols - 1) / cols
        val gap = if (rows >= 3) 0.018f else if (cols >= 4) 0.025f else 0.03f
        val left = if (cols >= 4) GRID_X0_WIDE else GRID_X0
        val y0 = if (rows >= 3) 0.035f else GRID_Y0
        val y1Top = if (rows >= 3) 0.742f else GRID_Y1
        val availW = aspect - 0.035f - left
        val w = (availW - gap * (cols - 1)) / cols
        val h = (y1Top - y0 - gap * (rows - 1)) / rows
        val col = i % cols
        val row = i / cols
        // Center any shorter bottom row cleanly inside the grid area.
        val itemsInRow = if (row == rows - 1 && n % cols != 0) n % cols else cols
        val rowW = itemsInRow * w + (itemsInRow - 1) * gap
        val rowLeft = left + (availW - rowW) / 2f
        val x0 = rowLeft + col * (w + gap)
        val y1 = y1Top - row * (h + gap)
        return floatArrayOf(x0, y1 - h, x0 + w, y1)
    }

    override fun updateScreen(dt: Float) {
        if (shownFor < 0.6f) return // ignore a hand that was already up when the menu appeared
        for (i in games.indices) {
            val b = tileBox(i)
            val inside = cursorIn(b[0], b[1], b[2], b[3])
            if (buttons[i].update(inside, tappedIn(b[0], b[1], b[2], b[3]), dt)) {
                frame.sound.play(Sfx.CHIME)
                chosen = games[i].id
                return
            }
            if (inside) {
                if (buttons[i].progress < dt * 1.5f / HOLD_SECONDS) frame.sound.play(Sfx.CLICK, 0.4f)
                cursorProgress = buttons[i].progress
            }
        }
    }

    override fun drawBackground() {
        if (backdrop("bg_home")) {
            // Dim the art a little so the tiles and words stand out.
            panel(aspect / 2f, 0.5f, aspect * 1.1f, 1.1f, 0f, 0.02f, 0.03f, 0.08f, 0.35f)
            return
        }
        menuShader.use()
        menuShader.set1f("uTime", frame.time)
        menuShader.set1f("uAspect", aspect)
        gl.drawFullscreen()
    }

    override fun drawScreen() {
        val cx = aspect / 2f
        val dense = games.size > 8
        val logo = imageAspect("logo_openplay")
        val logoY = if (dense) 0.90f else 0.885f
        if (logo > 0f) {
            val h = minOf(if (dense) 0.145f else 0.17f, aspect * 0.46f / logo)
            shape(Shapes.GLOW, cx, logoY, h * 1.6f, 1f, 0.9f, 0.5f, 0.18f + 0.06f * sin(frame.time * 1.5f))
            image("logo_openplay", cx, logoY + 0.005f * sin(frame.time * 1.2f), h)
        } else label("OpenPlay", cx, logoY, if (dense) 0.11f else 0.13f, 1f, 0.88f, 0.3f)
        val input = frame.input
        val advice = input.coach.advice
        val msg = when {
            input.cameraActive && !advice.good -> advice.message
            input.cursor.active -> "Hold your hand over a game to play"
            else -> "Raise a hand to choose a game (or tap one)"
        }
        label(msg, cx, if (dense) 0.796f else 0.77f, if (dense) 0.041f else 0.055f, 0.9f, 0.95f, 1f, 0.75f + 0.25f * sin(frame.time * 3f))

        val compact = games.size > 6
        for (i in games.indices) {
            val b = tileBox(i)
            val g = games[i]
            val p = buttons[i].progress
            val w = b[2] - b[0]
            val h = b[3] - b[1]
            val tx = (b[0] + b[2]) / 2f
            val ty = (b[1] + b[3]) / 2f
            val hot = p > 0f
            val grow = 1f + 0.04f * p
            val c = TILE_COLORS[i % TILE_COLORS.size]
            if (hot) shape(Shapes.GLOW, tx, ty, w * 0.75f, c[0], c[1], c[2], 0.5f)
            panel(tx, ty, w * grow, h * grow, if (dense) 0.024f else 0.032f, c[0] * 0.45f, c[1] * 0.45f, c[2] * 0.45f, 0.92f, rim = 1f)
            // Picture on top, then the name and tagline; best score in the corner.
            val picBottom = b[1] + (if (dense) 0.068f else 0.11f)
            val picTop = b[3] - (if (dense) 0.011f else 0.015f)
            val picY = (picBottom + picTop) / 2f
            panel(tx, picY, w * 0.9f * grow, picTop - picBottom, if (dense) 0.016f else 0.022f, c[0] * 0.75f, c[1] * 0.75f, c[2] * 0.75f, 0.9f)
            drawIcon(g.id, tx, picY, (picTop - picBottom) * 0.4f)
            label(g.title, tx, b[1] + (if (dense) 0.046f else 0.078f), if (dense) 0.030f else if (compact) 0.042f else 0.05f, 1f, 1f, 1f)
            if (g.tagline.isNotEmpty()) label(g.tagline, tx, b[1] + (if (dense) 0.018f else 0.035f), if (dense) 0.0155f else if (compact) 0.021f else 0.028f, 0.85f, 0.9f, 1f, 0.85f)
            if (g.best > 0) label("Best ${g.best}", b[2] - 0.062f, picTop - 0.020f, if (dense) 0.020f else 0.024f, 1f, 0.9f, 0.5f, 0.9f)
            // Fill bar along the bottom edge while the hand rests on it.
            if (hot) capsule(b[0] + 0.022f, b[1] + 0.009f, b[0] + 0.022f + (w - 0.044f) * p, b[1] + 0.009f, 0.006f, 0.5f, 1f, 0.6f)
        }
    }

    /** A picture for each game's tile. */
    private fun drawIcon(id: String, x: Float, y: Float, s: Float) {
        val t = frame.time
        if (image("tile_$id", x, y + sin(t * 1.6f + id.length) * s * 0.04f, s * 2.4f)) return
        when (id) {
            "baseball" -> {
                capsule(x - s * 0.9f, y - s * 0.55f, x + s * 0.35f, y + s * 0.7f, s * 0.13f, 0.85f, 0.62f, 0.35f, 1f, Shapes.BAT)
                shape(Shapes.GLOW, x + s * 0.45f, y - s * 0.1f, s * 0.9f, 0.7f, 1f, 0.4f, 0.4f)
                shape(Shapes.BALL, x + s * 0.45f, y - s * 0.1f, s * 0.45f, 1f, 1f, 1f, p1 = t * 2f)
            }
            "temple" -> {
                // A stepped temple with a golden monkey statue on top.
                for (k in 0 until 4) {
                    val ww = s * (2.0f - k * 0.42f)
                    panel(x, y - s * 0.75f + k * s * 0.3f, ww, s * 0.3f, s * 0.04f, 0.55f - k * 0.03f, 0.5f - k * 0.03f, 0.4f, 1f)
                }
                panel(x, y - s * 0.8f, s * 0.34f, s * 0.42f, s * 0.12f, 0.12f, 0.08f, 0.06f, 1f)
                drawMonkeyIcon(x, y + s * 0.52f, s * 0.55f)
            }
            "hoops" -> {
                panel(x, y + s * 0.55f, s * 1.8f, s * 0.9f, s * 0.08f, 0.95f, 0.95f, 1f, 1f, rim = 1f)
                capsule(x - s * 0.45f, y + s * 0.05f, x + s * 0.45f, y + s * 0.05f, s * 0.06f, 0.95f, 0.4f, 0.1f)
                for (k in -2..2) capsule(x + k * s * 0.2f, y + s * 0.05f, x + k * s * 0.13f, y - s * 0.4f, s * 0.02f, 1f, 1f, 1f, 0.9f)
                val by = y - s * 0.55f + kotlin.math.abs(sin(t * 3f)) * s * 0.4f
                shape(Shapes.BASKETBALL, x + s * 0.75f, by, s * 0.38f, 1f, 1f, 1f, p1 = t * 2f)
            }
            "fruit" -> {
                shape(Shapes.FRUIT, x - s * 0.45f, y - s * 0.1f, s * 0.6f, 1f, 1f, 1f, p1 = 0f, p2 = 1f, angle = -0.4f + sin(t) * 0.1f)
                shape(Shapes.FRUIT, x + s * 0.05f, y + s * 0.05f, s * 0.6f, 1f, 1f, 1f, p1 = 0f, p2 = 2f, angle = -0.4f - sin(t) * 0.1f)
                shape(Shapes.FRUIT, x + s * 0.75f, y + s * 0.35f, s * 0.42f, 1f, 1f, 1f, p1 = 1f, angle = t)
                capsule(x - s * 1.1f, y + s * 0.8f, x + s * 0.9f, y - s * 0.7f, s * 0.05f, 0.85f, 0.95f, 1f, 0.8f, Shapes.GLOW_CAPSULE)
            }
            "golf" -> {
                shape(Shapes.DISC, x, y - s * 0.2f, s * 1.0f, 0.3f, 0.78f, 0.32f)
                shape(Shapes.DISC, x + s * 0.35f, y - s * 0.2f, s * 0.14f, 0.05f, 0.05f, 0.05f)
                capsule(x + s * 0.35f, y - s * 0.2f, x + s * 0.35f, y + s * 0.85f, s * 0.035f, 0.9f, 0.9f, 0.9f)
                capsule(x + s * 0.35f, y + s * 0.75f, x + s * 0.85f, y + s * 0.62f + sin(t * 4f) * s * 0.04f, s * 0.1f, 1f, 0.25f, 0.25f)
                val roll = (t * 0.4f) % 1f
                shape(Shapes.DISC, x - s * 0.6f + roll * s * 0.9f, y - s * 0.2f, s * 0.1f, 1f, 1f, 1f)
            }
            "bubbles" -> {
                for (k in 0 until 5) {
                    val bx = x + sin(k * 2.1f + t * 0.8f) * s * 0.8f
                    val by = y + ((k * 0.23f + t * 0.12f) % 1f - 0.5f) * s * 1.8f
                    shape(Shapes.BUBBLE, bx, by, s * (0.25f + 0.1f * k % 3), 0.7f, 0.9f, 1f)
                }
            }
            "dance" -> {
                // Disco ball, spotlight glow, and twin bouncy musical notes.
                shape(Shapes.GLOW, x, y + s * 0.15f, s * 1.4f, 1f, 0.45f, 0.95f, 0.5f)
                capsule(x, y + s * 0.95f, x, y + s * 0.45f, s * 0.03f, 0.85f, 0.85f, 0.95f)
                shape(Shapes.DISC, x, y + s * 0.25f, s * 0.45f, 0.88f, 0.92f, 1f)
                shape(Shapes.STAR, x - s * 0.15f, y + s * 0.35f, s * 0.16f, 1f, 0.95f, 0.4f, angle = t * 2f)
                val bob = sin(t * 4f) * s * 0.08f
                shape(Shapes.DISC, x - s * 0.68f, y - s * 0.45f + bob, s * 0.16f, 0.35f, 0.95f, 1f)
                capsule(x - s * 0.55f, y - s * 0.45f + bob, x - s * 0.55f, y + s * 0.05f + bob, s * 0.045f, 0.35f, 0.95f, 1f)
                shape(Shapes.DISC, x + s * 0.58f, y - s * 0.35f - bob, s * 0.16f, 1f, 0.88f, 0.35f)
                capsule(x + s * 0.71f, y - s * 0.35f - bob, x + s * 0.71f, y + s * 0.15f - bob, s * 0.045f, 1f, 0.88f, 0.35f)
                capsule(x - s * 0.55f, y + s * 0.05f + bob, x + s * 0.71f, y + s * 0.15f - bob, s * 0.05f, 1f, 0.6f, 0.9f)
            }
            "mirror" -> {
                // Golden carnival funhouse mirror + laughing smiley + glowing time-warp laser line.
                shape(Shapes.GLOW, x, y, s * 1.35f, 0.3f, 0.9f, 1f, 0.4f)
                panel(x, y, s * 1.25f, s * 1.65f, s * 0.25f, 0.98f, 0.78f, 0.22f, 1f, rim = 1f)
                panel(x, y, s * 0.96f, s * 1.35f, s * 0.18f, 0.65f, 0.88f, 1f, 0.95f)
                shape(Shapes.DISC, x, y + s * 0.05f, s * 0.36f, 1f, 0.86f, 0.22f)
                shape(Shapes.DISC, x - s * 0.12f, y + s * 0.14f, s * 0.06f, 0.1f, 0.1f, 0.15f)
                shape(Shapes.DISC, x + s * 0.12f, y + s * 0.14f, s * 0.06f, 0.1f, 0.1f, 0.15f)
                shape(Shapes.SMILE, x, y - s * 0.05f, s * 0.18f, 0.35f, 0.12f, 0.1f, p1 = 0.2f, p2 = 0.7f)
                val scanY = y + sin(t * 2.5f) * s * 0.55f
                capsule(x - s * 0.62f, scanY, x + s * 0.62f, scanY, s * 0.045f, 0.2f, 0.95f, 1f, 0.95f, Shapes.GLOW_CAPSULE)
            }
            "saber" -> {
                capsule(x - s * 0.8f, y - s * 0.7f, x + s * 0.8f, y + s * 0.7f, s * 0.09f, 0.15f, 0.92f, 1f, 0.95f, Shapes.GLOW_CAPSULE)
                capsule(x + s * 0.8f, y - s * 0.7f, x - s * 0.8f, y + s * 0.7f, s * 0.09f, 1f, 0.22f, 0.78f, 0.95f, Shapes.GLOW_CAPSULE)
                shape(Shapes.STAR, x, y, s * 0.32f, 1f, 0.95f, 0.45f, angle = t * 3f)
            }
            "racer" -> {
                panel(x, y - s * 0.15f, s * 1.4f, s * 0.75f, s * 0.22f, 0.95f, 0.18f, 0.18f, 1f, rim = 1f)
                shape(Shapes.DISC, x - s * 0.55f, y - s * 0.45f, s * 0.28f, 0.15f, 0.15f, 0.2f)
                shape(Shapes.DISC, x + s * 0.55f, y - s * 0.45f, s * 0.28f, 0.15f, 0.15f, 0.2f)
                shape(Shapes.GLOW, x, y + s * 0.35f, s * 0.7f, 1f, 0.85f, 0.25f, 0.6f)
            }
            "goalie" -> {
                shape(Shapes.GLOW, x, y + s * 0.25f, s * 0.9f, 1f, 0.5f, 0.15f, 0.55f)
                shape(Shapes.DISC, x, y + s * 0.25f, s * 0.42f, 0.98f, 0.98f, 0.99f)
                shape(Shapes.HAND, x - s * 0.55f, y - s * 0.28f, s * 0.36f, 0.45f, 1f, 0.35f, p1 = 1f)
                shape(Shapes.HAND, x + s * 0.55f, y - s * 0.28f, s * 0.36f, 0.45f, 1f, 0.35f)
            }
            "knight" -> {
                panel(x - s * 0.32f, y, s * 0.82f, s * 1.05f, s * 0.24f, 0.2f, 0.65f, 1f, 0.95f, rim = 1f)
                capsule(x + s * 0.1f, y - s * 0.65f, x + s * 0.75f, y + s * 0.75f, s * 0.08f, 0.65f, 0.95f, 1f, 1f, Shapes.GLOW_CAPSULE)
                shape(Shapes.STAR, x - s * 0.32f, y, s * 0.24f, 1f, 0.9f, 0.35f)
            }
        }
    }

    private fun drawMonkeyIcon(x: Float, y: Float, s: Float) {
        val (r, g, b) = Triple(1f, 0.78f, 0.25f)
        shape(Shapes.GLOW, x, y, s * 1.8f, 1f, 0.85f, 0.3f, 0.45f)
        shape(Shapes.DISC, x - s * 0.62f, y + s * 0.1f, s * 0.28f, r * 0.9f, g * 0.9f, b * 0.9f)
        shape(Shapes.DISC, x + s * 0.62f, y + s * 0.1f, s * 0.28f, r * 0.9f, g * 0.9f, b * 0.9f)
        shape(Shapes.DISC, x, y, s * 0.6f, r, g, b)
        shape(Shapes.DISC, x, y - s * 0.18f, s * 0.36f, 1f, 0.9f, 0.6f)
        shape(Shapes.DISC, x - s * 0.2f, y + s * 0.12f, s * 0.08f, 0.2f, 0.12f, 0.05f)
        shape(Shapes.DISC, x + s * 0.2f, y + s * 0.12f, s * 0.08f, 0.2f, 0.12f, 0.05f)
    }

    companion object {
        const val HOLD_SECONDS = 1.3f
        const val TILE_Y0 = 0.27f
        const val TILE_Y1 = 0.71f
        /** The grid used for 4..6 games. */
        const val GRID_X0 = 0.43f
        /** Wider 4-column grid used for 7+ games (still clear of the bottom-left camera window). */
        const val GRID_X0_WIDE = 0.31f
        const val GRID_Y0 = 0.05f
        const val GRID_Y1 = 0.72f
        private val TILE_COLORS = listOf(
            floatArrayOf(0.3f, 0.75f, 0.4f), floatArrayOf(0.95f, 0.6f, 0.2f), floatArrayOf(0.35f, 0.6f, 1f),
            floatArrayOf(0.95f, 0.45f, 0.2f), floatArrayOf(0.9f, 0.35f, 0.6f), floatArrayOf(0.35f, 0.75f, 0.55f),
            floatArrayOf(0.68f, 0.32f, 0.95f), floatArrayOf(0.18f, 0.72f, 0.88f),
            floatArrayOf(0.18f, 0.82f, 0.98f), floatArrayOf(0.96f, 0.32f, 0.22f),
            floatArrayOf(0.26f, 0.82f, 0.46f), floatArrayOf(0.62f, 0.28f, 0.92f),
        )
    }
}
