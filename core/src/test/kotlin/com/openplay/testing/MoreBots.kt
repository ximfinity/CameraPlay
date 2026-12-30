package com.openplay.testing

import com.openplay.games.CameraGame
import com.openplay.games.dance.DanceGame
import com.openplay.games.fruit.FruitGame
import com.openplay.games.golf.GolfGame
import com.openplay.games.hoops.HoopsGame
import kotlin.math.hypot
import kotlin.math.sin

/** Holds the ball at the chest, then pushes up toward the hoop every ~1.4 s. */
fun playHoops(h: Harness, game: HoopsGame, aimAtHoop: Boolean = true, push: Float = 0.36f) {
    h.explorer.script = { t ->
        shiftX = 0f
        if (game.phase != CameraGame.Phase.PLAYING) handsUp() else {
            val k = t % 1.4f
            val aim = if (aimAtHoop) (game.hoopX - h.aspect / 2f) / (h.aspect * 0.55f) else 0.3f
            val dx = aim * 0.27f / ExplorerBot.IMAGE_ASPECT
            if (k < 0.9f) { left = 0.47f to 0.5f; right = 0.53f to 0.5f }
            else {
                val u = ((k - 0.9f) / push).coerceIn(0f, 1f)
                val y = 0.5f + 0.42f * u
                left = 0.47f + dx * u to y; right = 0.53f + dx * u to y
            }
        }
    }
}

/** Big fast swipes across the screen at the height of the highest fruit. */
fun playFruit(h: Harness, game: FruitGame) {
    h.explorer.script = { t ->
        if (game.phase != CameraGame.Phase.PLAYING) handsUp() else {
            val f = game.fruits.filter { it.kind != FruitGame.Kind.CACTUS && !it.chopped }.maxByOrNull { it.y }
            val y = if (f != null) (0.35f + (f.y - 0.05f) / 0.25f * 0.27f).coerceIn(0.2f, 0.98f) else 0.6f
            val x = 0.5f + 0.32f * sin(t * 9f)
            left = x - 0.02f to y; right = x + 0.02f to y
        }
    }
}

/** Putts toward the cup: a backswing sized to the distance, then a quick swing through. */
fun playGolf(h: Harness, game: GolfGame) {
    var startedAt = -1f
    var plannedBack = 0.1f
    h.explorer.script = { t ->
        lean = 0f
        if (game.phase != CameraGame.Phase.PLAYING) { handsUp(); startedAt = -1f } else if (game.state != GolfGame.State.AIMING) {
            left = 0.49f to 0.32f; right = 0.51f to 0.32f; startedAt = -1f
        } else {
            if (startedAt < 0f) {
                startedAt = t
                val d = hypot((game.hole.cupX - game.ballX) * game.unitX, (game.hole.cupY - game.ballY) * game.unitY)
                val power = GolfGame.powerFor(d)
                plannedBack = (0.17f + 0.85f * power) / 4.94f
            }
            val k = t - startedAt
            val x = when {
                k < 0.6f -> 0.5f
                k < 1.4f -> 0.5f + plannedBack * ((k - 0.6f) / 0.8f)
                k < 1.6f -> 0.5f + plannedBack - (plannedBack + 0.06f) * ((k - 1.4f) / 0.2f)
                else -> 0.44f
            }
            if (k > 3f) startedAt = -1f
            left = x - 0.01f to 0.32f; right = x + 0.01f to 0.32f
        }
    }
}

/** Mirrors each dance move that the Dance Party coach strikes on stage. */
fun playDance(h: Harness, game: DanceGame) {
    h.explorer.script = {
        shiftX = 0f
        lean = 0f
        if (game.phase != CameraGame.Phase.PLAYING) {
            duck = 0f
            handsUp()
        } else {
            val sh = ExplorerBot.SHOULDERS
            val t = ExplorerBot.TORSO
            val a = ExplorerBot.IMAGE_ASPECT
            fun pt(dxTorsos: Float, dyTorsos: Float, d: Float = 0f) =
                (0.5f + dxTorsos * t / a).coerceIn(0.05f, 0.95f) to (sh - d + dyTorsos * t).coerceIn(0.08f, 0.95f)
            when (game.currentMove) {
                DanceGame.Move.HANDS_UP -> { duck = 0f; left = pt(-0.4f, 0.85f); right = pt(0.4f, 0.85f) }
                DanceGame.Move.T_POSE -> { duck = 0f; left = pt(-1.05f, 0.02f); right = pt(1.05f, 0.02f) }
                DanceGame.Move.LEFT_HIGH -> { duck = 0f; left = pt(-0.35f, 0.88f); right = pt(0.4f, -0.7f) }
                DanceGame.Move.RIGHT_HIGH -> { duck = 0f; left = pt(-0.4f, -0.7f); right = pt(0.35f, 0.88f) }
                DanceGame.Move.FLEX -> { duck = 0f; left = pt(-0.72f, 0.55f); right = pt(0.72f, 0.55f) }
                DanceGame.Move.DISCO_RIGHT -> { duck = 0f; left = pt(-0.35f, -0.7f); right = pt(0.9f, 0.78f) }
                DanceGame.Move.DISCO_LEFT -> { duck = 0f; left = pt(-0.9f, 0.78f); right = pt(0.35f, -0.7f) }
                DanceGame.Move.GROOVE_LOW -> {
                    duck = 0.1f
                    left = pt(-0.85f, -0.25f, duck)
                    right = pt(0.85f, -0.25f, duck)
                }
                else -> {
                    val m = game.currentMove
                    duck = if (m.duck >= 0.15f) 0.1f else 0f
                    left = pt(m.lwX, m.lwY, duck)
                    right = pt(m.rwX, m.rwY, duck)
                }
            }
        }
    }
}

