package com.openplay.testing

import com.openplay.games.CameraGame
import com.openplay.games.temple.TempleGame

/** Plays Temple Quest the way a kid would, reading the game to know what's coming. */
fun playTemple(h: Harness, game: TempleGame) {
    h.explorer.script = { t ->
        shiftX = 0f; duck = 0f
        if (game.phase != CameraGame.Phase.PLAYING) handsUp() else when (game.stage) {
            TempleGame.Stage.RIVER -> {
                // Alternate arm pulls, two a second.
                val k = (t % 1f)
                fun arm(phase: Float) = when { phase < 0.25f -> 0.74f; phase < 0.5f -> 0.3f; else -> 0.5f }
                left = 0.42f to arm(k)
                right = 0.58f to arm((k + 0.5f) % 1f)
            }
            TempleGame.Stage.CLIMB -> {
                val up = 0.9f
                if (game.nextHoldSide < 0) { left = 0.42f to up; right = 0.58f to 0.4f } else { left = 0.42f to 0.4f; right = 0.58f to up }
            }
            TempleGame.Stage.RUN -> {
                val o = game.obstacles.filter { !it.resolved }.minByOrNull { it.d }
                if (o != null && game.stageState == TempleGame.StageState.ACTIVE) {
                    if (o.kind == TempleGame.ObstacleKind.LOG) { if (o.d < 0.4f) duck = 0.11f }
                    else shiftX = (if (o.lane == 0) -1 else 0) * 0.22f
                }
                handsDown()
            }
            TempleGame.Stage.IDOL -> {
                val held = game.held
                val next = game.pieces.firstOrNull { it.index == game.nextPiece }
                val target = if (held != null) game.slotOf(held.index) else next?.let { it.x to it.y }
                if (target != null) point(target.first, target.second, h.aspect) else handsDown()
            }
        }
    }
}

