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

    override val howToPlay = "Lean left or right to aim, swing back, then swing\n" +
        "through to putt. Further back hits it harder!"
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nwith both hands clasped together low in front of your knees."
    override val tagline = "Putt with a pretend club"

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
    private val holeCount get() = if (difficulty == Difficulty.ROOKIE) 4 else HOLES.size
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
        // The green: a wooden border around the putting surface.
        val w = cx1 - cx0
        val hgt = cy1 - cy0
        panel((cx0 + cx1) / 2f, (cy0 + cy1) / 2f, w + 0.04f, hgt + 0.04f, 0.02f, 0.55f, 0.35f, 0.18f)
        panel((cx0 + cx1) / 2f, (cy0 + cy1) / 2f, w, hgt, 0.012f, 0.3f, 0.78f, 0.32f)
        for (i in 0 until 8) panel(sx((i + 0.5f) / 8f), (cy0 + cy1) / 2f, w / 8f, hgt, 0f, 1f, 1f, 1f, if (i % 2 == 0) 0.04f else 0f)
        for (wall in h.walls) {
            val s = wallShift(wall)
            val x0 = sx(wall.x0 + s); val x1 = sx(wall.x1 + s)
            val y0 = sy(wall.y0); val y1 = sy(wall.y1)
            panel((x0 + x1) / 2f, (y0 + y1) / 2f, x1 - x0, y1 - y0, 0.008f, 0.62f, 0.4f, 0.22f, rim = 1f)
            if (wall.movesX != 0f) panel((x0 + x1) / 2f, (y0 + y1) / 2f, (x1 - x0) * 0.6f, (y1 - y0) * 0.35f, 0.004f, 1f, 0.85f, 0.3f)
        }
        // Tee mat and the cup with its flag.
        panel(sx(h.teeX), sy(h.teeY), 0.05f, 0.035f, 0.006f, 0.2f, 0.5f, 0.25f, 0.8f)
        val cx = sx(h.cupX); val cy = sy(h.cupY)
        shape(Shapes.DISC, cx, cy, cupRadius * 1.15f, 0.2f, 0.55f, 0.22f)
        shape(Shapes.DISC, cx, cy, cupRadius, 0.05f, 0.05f, 0.05f)
        if (state != State.SUNK && !image("golf_flag", cx, cy + 0.085f, 0.17f, angle = sin(frame.time * 1.7f) * 0.03f)) {
            capsule(cx, cy, cx, cy + 0.16f, 0.004f, 0.9f, 0.9f, 0.9f)
            val flap = sin(frame.time * 4f) * 0.005f
            capsule(cx, cy + 0.15f, cx + 0.06f, cy + 0.135f + flap, 0.015f, 1f, 0.25f, 0.25f)
        }
        // Aim arrow and power while aiming.
        val bx = sx(ballX); val by = sy(ballY)
        if (state == State.AIMING) {
            val len = 0.08f + 0.2f * backswing
            val ex = bx + cos(aim) * len
            val ey = by + sin(aim) * len
            capsule(bx, by, ex, ey, 0.006f, 1f, 1f, 1f, 0.85f)
            shape(Shapes.DISC, ex, ey, 0.012f, 1f, if (backswing > 0.8f) 0.4f else 1f, 0.4f)
            if (backswing > 0f) {
                val c = backswing
                capsule(bx - 0.05f, by - 0.05f, bx - 0.05f + 0.1f * c, by - 0.05f, 0.008f, 0.4f + c * 0.6f, 1f - c * 0.6f, 0.3f)
            }
        }
        if (state != State.SUNK) {
            shape(Shapes.DISC, bx + 0.004f, by - 0.004f, BALL_R, 0f, 0f, 0f, 0.25f)
            shape(Shapes.DISC, bx, by, BALL_R, 1f, 1f, 1f)
        }
        drawAvatar(GOLFER, if (phase == Phase.PLAYING) 1f else 0.85f)
        drawPutter()
        // Scorecard under the status line.
        if (phase == Phase.PLAYING) {
            labelLeft("Putts: $strokes", 0.04f, 0.86f, 0.045f, 1f, 1f, 1f)
            val par = HOLES.take(holeIndex).sumOf { it.par }
            val done = totalStrokes - strokes
            val toPar = done - par
            if (holeIndex > 0) labelLeft("Card: ${if (toPar == 0) "even" else if (toPar > 0) "+$toPar" else "$toPar"}", 0.04f, 0.8f, 0.04f, 1f, 1f, 0.85f)
        }
    }

    /** A putter in the player's hands, swinging with them. */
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
        // The shaft carries on the line from the shoulders through the hands.
        val dx = hx - sx0
        val dy = hy - sy0
        val l = sqrt(dx * dx + dy * dy).coerceAtLeast(1e-4f)
        val ex = hx + dx / l * t * 1.1f
        val ey = hy + dy / l * t * 1.1f
        capsule(hx, hy, ex, ey, t * 0.025f, 0.75f, 0.75f, 0.8f)
        capsule(ex - t * 0.12f, ey, ex + t * 0.05f, ey, t * 0.045f, 0.3f, 0.3f, 0.35f)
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
