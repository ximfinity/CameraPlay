package com.openplay.games.golf

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.Shapes
import com.openplay.pose.Joint
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mini Golf: six little holes seen from above. Hold your hands together low like a putter;
 * lean left or right to turn the aim arrow, swing your hands back (further back hits harder),
 * then swing through to putt. Fewer putts score more; a hole in one is worth the most.
 */
class GolfGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("golf", "Mini Golf", settings, scores) {

    enum class Mode(val id: String, val label: String, val desc: String) {
        STANDARD(
            "standard", "Standard",
            "Lean left or right to aim, swing back, then swing\nthrough to putt. Further back hits it harder!",
        ),
        FULL_6(
            "full6", "Full 6 Holes",
            "Play the entire 6-hole championship course on any level!\nNavigate bumpers, doglegs, and moving gates.",
        ),
        QUICK_3(
            "quick3", "Quick 3 Holes",
            "Fast 3-hole sprint — great for quick turns!\nGo for a hole-in-one or birdie on every green.",
        ),
    }

    val mode: Mode
        get() = Mode.entries.firstOrNull { it.id == selectedModeId } ?: Mode.STANDARD

    override val modeSectionLabel = "Course"
    override val difficultyHelp = "Tunes cup size, aim assist & max strokes per hole."
    override val startModes = Mode.entries.map { ModeOption(it.id, it.label) }
    override val howToPlay: String get() = mode.desc
    override fun scoreKey(): String = if (mode == Mode.STANDARD) id else "${id}_${mode.id}"
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nwith both hands clasped together low in front of your knees."
    override val tagline = "Putt with a pretend club"
    override val backgroundMusicAsset = "music/golf_pop.ogg"

    /** A wall inside the course: a box from (x0, y0) to (x1, y1) in course units (0..1 each way). */
    class Wall(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val movesX: Float = 0f)
    class Hole(val par: Int, val teeX: Float, val teeY: Float, val cupX: Float, val cupY: Float, val walls: List<Wall>)

    enum class State { AIMING, ROLLING, SUNK, NEXT }

    var holeIndex = 0
        private set
    var strokes = 0
        private set
    var totalStrokes = 0
        private set
    /** Holes finished by putting the ball in (not picked up). */
    var holesSunk = 0
        private set
    var holesInOne = 0
        private set
    var state = State.AIMING
        private set
    /** The ball, in course units. */
    var ballX = 0f
        private set
    var ballY = 0f
        private set
    private var vx = 0f
    private var vy = 0f
    /** Aim, radians in course space (0 = toward +x). */
    var aim = 0f
        private set
    /** 0..1 while swinging back. */
    var backswing = 0f
        private set
    private var swingSide = 0f
    private var stateTime = 0f
    private var lastHandsX = 0f
    private var lastHandsTime = -1f
    private var handsSpeed = 0f
    private var lean = 0f
    private var lastPos = FloatArray(2)

    val hole get() = HOLES[holeIndex]
    val holeCount get() = when (mode) {
        Mode.FULL_6 -> HOLES.size
        Mode.QUICK_3 -> 3
        Mode.STANDARD -> if (difficulty == Difficulty.ROOKIE) 4 else HOLES.size
    }
    private val maxStrokes get() = if (difficulty == Difficulty.PRO) 5 else 6
    /** How strongly aim is pulled toward the cup. */
    private val aimAssist get() = when (difficulty) { Difficulty.ROOKIE -> 0.6f; Difficulty.ALL_STAR -> 0.3f; Difficulty.PRO -> 0f }
    private val cupRadius get() = when (difficulty) { Difficulty.ROOKIE -> 0.05f; Difficulty.ALL_STAR -> 0.04f; Difficulty.PRO -> 0.033f }

    // --- Course layout on screen -----------------------------------------------------------------

    private val cx0 get() = aspect * 0.36f
    private val cx1 get() = aspect - 0.06f
    private val cy0 = 0.08f
    private val cy1 = 0.84f
    private fun sx(u: Float) = cx0 + (cx1 - cx0) * u
    private fun sy(v: Float) = cy0 + (cy1 - cy0) * v
    /** Course units are stretched to the course's screen box; balls stay round on screen. */
    val unitX get() = cx1 - cx0
    val unitY get() = cy1 - cy0

    override fun startRound() {
        holeIndex = 0
        totalStrokes = 0
        holesSunk = 0
        holesInOne = 0
        startHole()
    }

    private fun startHole() {
        val h = hole
        ballX = h.teeX; ballY = h.teeY
        vx = 0f; vy = 0f
        strokes = 0
        state = State.AIMING
        stateTime = 0f
        backswing = 0f
        aim = towardCup()
    }

    fun towardCup() = atan2((hole.cupY - ballY) * unitY, (hole.cupX - ballX) * unitX)

    override fun statusText() = "Hole ${holeIndex + 1}/$holeCount  Par ${hole.par}"

    override fun updateAlways(dt: Float) {
        val body = frame.input.body
        body.anchorOffsetX = -aspect * 0.33f
        body.anchorY = 0.1f
        body.torsoOnScreen = 0.22f
        if (phase != Phase.PLAYING && state != State.ROLLING) {
            // Title screen: a slow demo of the aim arrow.
            aim = towardCup() + sin(frame.time * 0.8f) * 0.4f
        }
    }

    override fun updatePlaying(dt: Float) {
        stateTime += dt
        when (state) {
            State.AIMING -> updateAiming(dt)
            State.ROLLING -> roll(dt)
            State.SUNK -> if (stateTime > 1.6f) nextHole()
            State.NEXT -> {}
        }
    }

    private fun nextHole() {
        if (holeIndex + 1 >= holeCount) {
            val par = HOLES.take(holeCount).sumOf { it.par }
            val diff = totalStrokes - par
            endRound(when {
                diff < 0 -> "${-diff} under par! Golf champ!"
                diff == 0 -> "Right on par. Great putting!"
                else -> "$totalStrokes putts on $holeCount holes!"
            })
            return
        }
        holeIndex++
        startHole()
        banner("Hole ${holeIndex + 1}", "Par ${hole.par}", 0.6f, 1f, 0.6f, 1.4f)
    }

    private fun updateAiming(dt: Float) {
        val input = frame.input
        if (!input.hasBody) {
            // Without the camera: tap to putt toward the cup at a middling strength.
            if (input.taps > 0) putt(0.55f)
            return
        }
        val b = input.body
        val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
        val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
        val lh = Joint.LEFT_HIP.ordinal; val rh = Joint.RIGHT_HIP.ordinal
        if (!b.visible[lw] || !b.visible[rw] || !b.visible[ls] || !b.visible[rs]) return
        val torso = b.torsoOnScreen
        val shoulderX = (b.sx[ls] + b.sx[rs]) / 2f
        val shoulderY = (b.sy[ls] + b.sy[rs]) / 2f
        val hipX = if (b.visible[lh] && b.visible[rh]) (b.sx[lh] + b.sx[rh]) / 2f else shoulderX
        // Lean turns the aim (lean right turns it clockwise), pulled toward the cup on easier levels.
        val leanNow = ((shoulderX - hipX) / torso).coerceIn(-0.5f, 0.5f)
        lean += (leanNow - lean) * (1f - exp(-dt * 6f))
        val target = towardCup() - lean * 2.4f
        aim += (target - aim) * (1f - exp(-dt * 3f)) * (1f - aimAssist * 0.5f)
        aim += (towardCup() - aim) * aimAssist * dt

        // The putter: hands together, low.
        val hx = (b.sx[lw] + b.sx[rw]) / 2f
        val hy = (b.sy[lw] + b.sy[rw]) / 2f
        val together = abs(b.sx[lw] - b.sx[rw]) < torso * 0.6f && abs(b.sy[lw] - b.sy[rw]) < torso * 0.5f
        val low = hy < shoulderY - torso * 0.45f
        val now = frame.time
        if (lastHandsTime < 0f || abs(hx - lastHandsX) > 1e-5f) {
            if (lastHandsTime >= 0f) {
                val v = (hx - lastHandsX) / (now - lastHandsTime).coerceIn(1f / 120f, 0.25f) / torso
                handsSpeed = handsSpeed * 0.3f + v * 0.7f
            }
            lastHandsX = hx
            lastHandsTime = now
        } else if (now - lastHandsTime > 0.2f) handsSpeed = 0f
        if (!together || !low) {
            backswing = (backswing - dt * 2f).coerceAtLeast(0f)
            return
        }
        val off = (hx - shoulderX) / torso
        if (abs(off) > 0.15f && (swingSide == 0f || swingSide * off > 0f)) {
            // Swinging back: remember the furthest point.
            swingSide = if (off > 0f) 1f else -1f
            backswing = maxOf(backswing, ((abs(off) - 0.15f) / 0.85f).coerceIn(0f, 1f))
        }
        // Swinging through: the hands come back past the middle, fast, from a backswing.
        if (backswing > 0.01f && swingSide * off < 0f && abs(handsSpeed) > 0.8f && handsSpeed * swingSide < 0f) {
            putt(backswing)
        }
    }

    /** Hits the ball along [aim] with [power] 0..1. */
    private fun putt(power: Float) {
        strokes++
        totalStrokes++
        val speed = MIN_SPEED + (MAX_SPEED - MIN_SPEED) * power.coerceIn(0f, 1f)
        vx = cos(aim) * speed / unitX
        vy = sin(aim) * speed / unitY
        state = State.ROLLING
        stateTime = 0f
        backswing = 0f
        swingSide = 0f
        frame.sound.play(Sfx.TIP, 1f)
    }

    private fun roll(dt: Float) {
        val steps = 4
        val h = dt / steps
        repeat(steps) {
            lastPos[0] = ballX; lastPos[1] = ballY
            ballX += vx * h
            ballY += vy * h
            bounce()
            // Rolling friction: a steady slow-down plus a little drag.
            val sp = hypot(vx * unitX, vy * unitY)
            if (sp > 0f) {
                val ns = (sp - FRICTION * h).coerceAtLeast(0f) * exp(-DRAG * h)
                vx *= ns / sp; vy *= ns / sp
            }
            // The cup: slow enough near it and the ball drops.
            val dx = (ballX - hole.cupX) * unitX
            val dy = (ballY - hole.cupY) * unitY
            val d = hypot(dx, dy)
            if (d < cupRadius * 0.9f && hypot(vx * unitX, vy * unitY) < CAPTURE_SPEED) {
                sink()
                return
            }
            if (d < cupRadius && d > 1e-4f) {
                // The lip pulls the ball in a little.
                vx -= dx / d * 0.6f * h / unitX
                vy -= dy / d * 0.6f * h / unitY
            }
        }
        if (hypot(vx * unitX, vy * unitY) < 0.01f) {
            vx = 0f; vy = 0f
            if (strokes >= maxStrokes) {
                floater("Picked up: next hole", sx(ballX), sy(ballY) + 0.06f, 0.045f, 1f, 0.85f, 0.5f)
                addScore(10, sx(ballX), sy(ballY))
                state = State.SUNK
                stateTime = 0f
            } else {
                state = State.AIMING
                stateTime = 0f
                aim = towardCup()
            }
        }
    }

    private fun bounce() {
        val rx = BALL_R / unitX
        val ry = BALL_R / unitY
        var hit = false
        if (ballX < rx) { ballX = rx; vx = abs(vx) * BOUNCE; hit = true }
        if (ballX > 1f - rx) { ballX = 1f - rx; vx = -abs(vx) * BOUNCE; hit = true }
        if (ballY < ry) { ballY = ry; vy = abs(vy) * BOUNCE; hit = true }
        if (ballY > 1f - ry) { ballY = 1f - ry; vy = -abs(vy) * BOUNCE; hit = true }
        for (w in hole.walls) {
            val shift = wallShift(w)
            val x0 = w.x0 + shift - rx; val x1 = w.x1 + shift + rx
            val y0 = w.y0 - ry; val y1 = w.y1 + ry
            if (ballX <= x0 || ballX >= x1 || ballY <= y0 || ballY >= y1) continue
            // Push out the shortest way and bounce off that face.
            val left = ballX - x0; val right = x1 - ballX; val down = ballY - y0; val up = y1 - ballY
            val m = minOf(minOf(left, right), minOf(down, up))
            when (m) {
                left -> { ballX = x0; vx = -abs(vx) * BOUNCE }
                right -> { ballX = x1; vx = abs(vx) * BOUNCE }
                down -> { ballY = y0; vy = -abs(vy) * BOUNCE }
                else -> { ballY = y1; vy = abs(vy) * BOUNCE }
            }
            hit = true
        }
        if (hit && hypot(vx * unitX, vy * unitY) > 0.08f) frame.sound.play(Sfx.BONK, 0.35f)
    }

    private fun wallShift(w: Wall) = if (w.movesX == 0f) 0f else sin(frame.time * 1.2f) * w.movesX

    private fun sink() {
        holesSunk++
        if (strokes == 1) holesInOne++
        state = State.SUNK
        stateTime = 0f
        vx = 0f; vy = 0f
        ballX = hole.cupX; ballY = hole.cupY
        val diff = strokes - hole.par
        val (word, points) = when {
            strokes == 1 -> "HOLE IN ONE!" to 500
            diff <= -1 -> "Birdie!" to 300
            diff == 0 -> "Par!" to 200
            diff == 1 -> "Bogey" to 100
            else -> "In the hole!" to 50
        }
        addScore(points, sx(hole.cupX), sy(hole.cupY) + 0.06f)
        banner(word, "$strokes putt${if (strokes == 1) "" else "s"}", 1f, 0.9f, 0.3f, 1.5f)
        frame.sound.play(Sfx.POP)
        frame.sound.play(if (strokes == 1) Sfx.BIG_CHEER else Sfx.CHIME)
        if (strokes == 1) confetti(sx(hole.cupX), sy(hole.cupY), 60)
    }

    // --- Drawing ---------------------------------------------------------------------------------

    override fun drawBackground() {
        if (backdrop("bg_golf")) return
        panel(aspect / 2f, 0.5f, aspect * 1.1f, 1.1f, 0f, 0.45f, 0.72f, 0.95f)
        panel(aspect / 2f, 0.25f, aspect * 1.1f, 0.55f, 0f, 0.35f, 0.65f, 0.3f)
        for (i in 0 until 9) {
            val x = aspect * (i + 0.3f) / 9f
            shape(Shapes.DISC, x, 0.5f + (i % 3) * 0.01f, 0.08f, 0.25f, 0.55f, 0.25f)
        }
    }

    override fun drawWorld() {
        val h = hole
        val w = cx1 - cx0
        val hgt = cy1 - cy0
        val midX = (cx0 + cx1) / 2f
        val midY = (cy0 + cy1) / 2f

        // Soft drop shadow beneath the entire timber putting green.
        panel(midX + 0.012f, midY - 0.014f, w + 0.06f, hgt + 0.06f, 0.03f, 0.04f, 0.05f, 0.08f, 0.42f)
        // Rich 3D-beveled timber border rails + brass corner bolts!
        panel(midX, midY, w + 0.052f, hgt + 0.052f, 0.026f, 0.44f, 0.26f, 0.12f, 1f, rim = 0.85f)
        panel(midX, midY, w + 0.036f, hgt + 0.036f, 0.02f, 0.60f, 0.38f, 0.19f, 1f, rim = 0.5f)
        for (bxC in listOf(cx0 - 0.016f, cx1 + 0.016f)) {
            for (byC in listOf(cy0 - 0.016f, cy1 + 0.016f)) {
                shape(Shapes.DISC, bxC, byC, 0.0065f, 0.96f, 0.84f, 0.38f, 0.95f)
            }
        }
        // Lush emerald mowed putting turf with subtle checkerboard mow pattern & inner rail shadow!
        panel(midX, midY, w, hgt, 0.012f, 0.22f, 0.66f, 0.25f)
        val cols = 8; val rows = 6
        val cw = w / cols; val ch = hgt / rows
        for (ix in 0 until cols) {
            for (iy in 0 until rows) {
                if ((ix + iy) % 2 == 0) {
                    panel(cx0 + (ix + 0.5f) * cw, cy0 + (iy + 0.5f) * ch, cw, ch, 0f, 0.38f, 0.88f, 0.36f, 0.15f)
                }
            }
        }
        // Inner timber rail rim shadow along the top/left edges of the green.
        panel(midX, cy1 - 0.008f, w, 0.016f, 0f, 0.05f, 0.18f, 0.06f, 0.26f)
        panel(cx0 + 0.008f, midY, 0.016f, hgt, 0f, 0.05f, 0.18f, 0.06f, 0.22f)

        // Obstacle walls with soft 3D ground drop shadows and gleaming trim!
        for (wall in h.walls) {
            val s = wallShift(wall)
            val x0 = sx(wall.x0 + s); val x1 = sx(wall.x1 + s)
            val y0 = sy(wall.y0); val y1 = sy(wall.y1)
            val wx = (x0 + x1) / 2f; val wy = (y0 + y1) / 2f
            val ww = x1 - x0; val wh = y1 - y0
            panel(wx + 0.009f, wy - 0.010f, ww + 0.006f, wh + 0.006f, 0.009f, 0.04f, 0.12f, 0.05f, 0.36f)
            panel(wx, wy, ww, wh, 0.008f, 0.58f, 0.36f, 0.18f, 1f, rim = 1f)
            if (wall.movesX != 0f) {
                val pulse = 0.65f + 0.35f * sin(frame.time * 5f)
                panel(wx, wy, ww * 0.65f, wh * 0.42f, 0.005f, 1f, 0.84f * pulse, 0.28f, 0.95f)
            }
        }

        // Textured tee mat with crisp white tee markers.
        val tx = sx(h.teeX); val ty = sy(h.teeY)
        panel(tx, ty, 0.062f, 0.042f, 0.008f, 0.16f, 0.44f, 0.20f, 0.92f, rim = 0.65f)
        shape(Shapes.DISC, tx, ty + 0.014f, 0.0045f, 1f, 1f, 1f, 0.9f)
        shape(Shapes.DISC, tx, ty - 0.014f, 0.0045f, 1f, 1f, 1f, 0.9f)

        // Cup with sunlit rim lip, deep hole interior, subtle golden aura, and fluttering flag!
        val cx = sx(h.cupX); val cy = sy(h.cupY)
        shape(Shapes.GLOW, cx, cy, cupRadius * 2.4f, 0.95f, 1f, 0.55f, 0.22f + 0.12f * sin(frame.time * 3f))
        shape(Shapes.DISC, cx, cy, cupRadius * 1.18f, 0.16f, 0.46f, 0.18f)
        shape(Shapes.RING, cx, cy, cupRadius * 1.04f, 0.85f, 0.92f, 0.85f, 0.7f, p1 = 0.14f)
        shape(Shapes.DISC, cx, cy, cupRadius * 0.94f, 0.04f, 0.05f, 0.06f)
        if (state != State.SUNK && !image("golf_flag", cx, cy + 0.085f, 0.17f, angle = sin(frame.time * 1.7f) * 0.03f)) {
            capsule(cx, cy, cx, cy + 0.16f, 0.004f, 0.95f, 0.95f, 0.98f)
            val flap = sin(frame.time * 4f) * 0.005f
            capsule(cx, cy + 0.15f, cx + 0.06f, cy + 0.135f + flap, 0.015f, 1f, 0.25f, 0.25f)
        }

        // Dotted aiming trajectory line + smooth power bar while aiming!
        val bx = sx(ballX); val by = sy(ballY)
        if (state == State.AIMING) {
            val len = 0.10f + 0.24f * backswing
            val cr = (0.35f + backswing * 0.65f).coerceIn(0f, 1f)
            val cg = (1f - backswing * 0.55f).coerceIn(0.35f, 1f)
            val cb = 0.35f
            val dots = 7
            for (d in 1..dots) {
                val f = d / dots.toFloat()
                val px = bx + cos(aim) * len * f
                val py = by + sin(aim) * len * f
                val pulse = 0.7f + 0.3f * sin(frame.time * 8f - d * 0.9f)
                shape(Shapes.GLOW, px, py, 0.015f, cr, cg, cb, 0.4f * pulse)
                shape(Shapes.DISC, px, py, 0.0055f + 0.003f * (1f - f), 1f, 1f, 0.95f, 0.92f)
            }
            if (backswing > 0.01f) {
                val barW = 0.14f
                panel(bx, by - 0.052f, barW + 0.014f, 0.022f, 0.01f, 0.05f, 0.08f, 0.12f, 0.82f, rim = 0.6f)
                capsule(bx - barW * 0.5f, by - 0.052f, bx - barW * 0.5f + barW * backswing, by - 0.052f, 0.0065f, cr, cg, cb, 0.98f)
            }
        }
        // Subtle trail behind rolling ball.
        if (state == State.ROLLING) {
            val lx = sx(lastPos[0]); val ly = sy(lastPos[1])
            capsule(lx, ly, bx, by, BALL_R * 0.65f, 1f, 1f, 1f, 0.38f, Shapes.GLOW_CAPSULE)
        }
        if (state != State.SUNK) {
            shape(Shapes.DISC, bx + 0.004f, by - 0.0045f, BALL_R * 1.05f, 0.02f, 0.08f, 0.03f, 0.34f)
            shape(Shapes.DISC, bx, by, BALL_R, 0.98f, 0.98f, 1f)
            shape(Shapes.DISC, bx - BALL_R * 0.28f, by + BALL_R * 0.28f, BALL_R * 0.35f, 1f, 1f, 1f, 0.85f)
        }
        drawAvatar(GOLFER, if (phase == Phase.PLAYING) 1f else 0.85f, excited = state == State.SUNK)
        drawPutter()

        // Sleek glass Scorecard pill cleanly tucked below the top-left Score pill!
        if (phase == Phase.PLAYING) {
            val par = HOLES.take(holeIndex).sumOf { it.par }
            val done = totalStrokes - strokes
            val toPar = done - par
            val cardLine = if (holeIndex > 0) "Putts: $strokes  ·  Card: ${if (toPar == 0) "E" else if (toPar > 0) "+$toPar" else "$toPar"}" else "Putts: $strokes"
            val cwPill = (labelWidth(cardLine, 0.032f) + 0.07f).coerceIn(0.24f, 0.44f)
            val cxPill = 0.03f + cwPill * 0.5f
            val cyPill = if (best > 0) 0.825f else 0.855f
            panel(cxPill, cyPill, cwPill, 0.056f, 0.018f, 0.06f, 0.12f, 0.14f, 0.82f, rim = 0.72f)
            label(cardLine, cxPill, cyPill, 0.032f, 0.92f, 1f, 0.85f)
        }
    }

    /** A gleaming metallic putter in the player's hands, swinging with them. */
    private fun drawPutter() {
        val input = frame.input
        if (!input.hasBody) return
        val b = input.body
        val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
        if (!b.visible[lw] || !b.visible[rw]) return
        val hx = (b.sx[lw] + b.sx[rw]) / 2f
        val hy = (b.sy[lw] + b.sy[rw]) / 2f
        val t = b.torsoOnScreen
        val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
        val sx0 = (b.sx[ls] + b.sx[rs]) / 2f
        val sy0 = (b.sy[ls] + b.sy[rs]) / 2f
        val dx = hx - sx0
        val dy = hy - sy0
        val l = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-4f)
        val ex = hx + dx / l * t * 1.1f
        val ey = hy + dy / l * t * 1.1f
        // Grip + chrome shaft + dark mallet putter head with gold sightline.
        capsule(hx, hy, ex, ey, t * 0.024f, 0.82f, 0.85f, 0.92f)
        capsule(hx, hy, hx + dx / l * t * 0.25f, hy + dy / l * t * 0.25f, t * 0.032f, 0.15f, 0.15f, 0.18f)
        capsule(ex - t * 0.12f, ey, ex + t * 0.05f, ey, t * 0.045f, 0.25f, 0.27f, 0.34f)
        capsule(ex - t * 0.06f, ey + t * 0.01f, ex + t * 0.02f, ey + t * 0.01f, t * 0.014f, 1f, 0.88f, 0.35f)
    }

    companion object {
        const val BALL_R = 0.018f
        const val MIN_SPEED = 0.15f
        const val MAX_SPEED = 1.7f
        const val FRICTION = 0.18f
        const val DRAG = 0.4f
        const val BOUNCE = 0.75f
        const val CAPTURE_SPEED = 0.6f
        /** How far (screen units) a putt at [speed] rolls on open green. */
        fun rollDistance(speed: Float): Float {
            var v = speed
            var d = 0f
            val h = 1f / 240f
            while (v > 0.01f) {
                d += v * h
                v = (v - FRICTION * h).coerceAtLeast(0f) * exp(-DRAG * h)
            }
            return d
        }

        /** The power (0..1) that rolls a putt [distance] screen units. */
        fun powerFor(distance: Float): Float {
            var lo = 0f
            var hi = 1f
            repeat(20) {
                val mid = (lo + hi) / 2f
                if (rollDistance(MIN_SPEED + (MAX_SPEED - MIN_SPEED) * mid) < distance) lo = mid else hi = mid
            }
            return (lo + hi) / 2f
        }

        val GOLFER = Avatar(
            shirt = floatArrayOf(0.95f, 0.4f, 0.6f), pants = floatArrayOf(0.95f, 0.95f, 0.9f),
            hat = floatArrayOf(1f, 1f, 1f), hatStyle = 0,
        )

        val HOLES = listOf(
            // 1: straight up the middle.
            Hole(2, 0.12f, 0.5f, 0.85f, 0.5f, emptyList()),
            // 2: a wall in the way; go round it.
            Hole(2, 0.1f, 0.25f, 0.88f, 0.75f, listOf(Wall(0.45f, 0.0f, 0.52f, 0.62f))),
            // 3: through the gap.
            Hole(3, 0.1f, 0.8f, 0.9f, 0.2f, listOf(Wall(0.35f, 0.0f, 0.4f, 0.4f), Wall(0.35f, 0.6f, 0.4f, 1.0f), Wall(0.65f, 0.3f, 0.7f, 0.7f))),
            // 4: a sliding gate.
            Hole(3, 0.1f, 0.5f, 0.9f, 0.5f, listOf(Wall(0.48f, 0.3f, 0.54f, 0.7f), Wall(0.62f, 0.42f, 0.7f, 0.58f, movesX = 0.12f))),
            // 5: a zig-zag.
            Hole(3, 0.08f, 0.15f, 0.92f, 0.85f, listOf(Wall(0.3f, 0.0f, 0.35f, 0.7f), Wall(0.62f, 0.3f, 0.67f, 1.0f))),
            // 6: the finale, a gate in front of the cup.
            Hole(3, 0.1f, 0.5f, 0.9f, 0.5f, listOf(Wall(0.3f, 0.15f, 0.35f, 0.85f), Wall(0.72f, 0.0f, 0.76f, 0.4f), Wall(0.72f, 0.6f, 0.76f, 1.0f), Wall(0.55f, 0.44f, 0.6f, 0.56f, movesX = 0.08f))),
        )
    }
}
