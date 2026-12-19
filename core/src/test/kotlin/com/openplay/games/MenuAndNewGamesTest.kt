package com.openplay.games

import com.openplay.engine.Difficulty
import com.openplay.games.bubbles.BubbleGame
import com.openplay.games.temple.TempleGame
import com.openplay.testing.ExplorerBot
import com.openplay.testing.Harness
import com.openplay.testing.playTemple
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The home screen driven by a raised hand, and bots playing Temple Quest and Bubble Pop. */
class MenuAndNewGamesTest {

    private fun Harness.tileCenter(id: String): Pair<Float, Float> {
        val i = engine.games.indexOfFirst { it.id == id }
        val b = engine.home.tileBox(i)
        return (b[0] + b[2]) / 2f to (b[1] + b[3]) / 2f
    }

    @Test fun pointingAtATileOpensThatGame() {
        val h = Harness(gameId = null)
        assertTrue(h.engine.atHome)
        val (x, y) = h.tileCenter("temple")
        h.explorer.script = { point(x, y, h.aspect) }
        h.runUntil(6f) { !h.engine.atHome }
        assertEquals("temple", h.engine.game.id)
        assertEquals(CameraGame.Phase.ATTRACT, h.engine.game.phase)
    }

    @Test fun aHandHangingDownChoosesNothing() {
        val h = Harness(gameId = null)
        h.explorer.script = { handsDown() }
        h.runSeconds(5f)
        assertTrue(h.engine.atHome)
        assertTrue(!h.engine.frame.input.cursor.active)
    }

    @Test fun theHomeButtonGoesBackToTheMenu() {
        val h = Harness(gameId = "bubbles")
        h.explorer.script = { point((CameraGame.HOME_X0 + CameraGame.HOME_X1) / 2f, (CameraGame.HOME_Y0 + CameraGame.HOME_Y1) / 2f, h.aspect) }
        h.runUntil(6f) { h.engine.atHome }
    }

    @Test fun aGoodExplorerWinsAllFourGems() {
        for (d in Difficulty.entries) {
            val h = Harness(d, gameId = "temple")
            val game = h.engine.game as TempleGame
            playTemple(h, game)
            h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
            h.runUntil(400f) { game.phase == CameraGame.Phase.OVER }
            println("$d temple: ${game.gems} gems, score ${game.score}")
            assertEquals("$d gems", 4, game.gems)
        }
    }

    @Test fun standingStillWinsNothing() {
        val h = Harness(gameId = "temple")
        val game = h.engine.game as TempleGame
        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(400f) { game.phase == CameraGame.Phase.OVER }
        println("still temple: ${game.gems} gems, score ${game.score}, bonks")
        assertTrue(game.gems <= 1) // the run can be survived by luck in the middle lane
        assertEquals(0, game.strokes)
    }

    @Test fun reachingForBubblesPopsThem() {
        val h = Harness(gameId = "bubbles")
        val game = h.engine.game as BubbleGame
        val scale = 0.3f / ExplorerBot.TORSO
        h.explorer.script = {
            if (game.phase != CameraGame.Phase.PLAYING) handsUp() else {
                // Reach the right hand toward the lowest bubble it can get to.
                val b = game.bubbles.filter { it.popped == 0f && it.y > 0.1f }.minByOrNull { it.y }
                if (b != null) {
                    val a = ExplorerBot.IMAGE_ASPECT
                    val x = ((0.5f * a + (b.x - h.aspect / 2f) / scale) / a).coerceIn(0.02f, 0.98f)
                    val y = (ExplorerBot.HIPS + (b.y - 0.08f) / scale).coerceIn(0.02f, 0.98f)
                    right = x to y
                    left = 0.42f to 0.4f
                } else handsDown()
            }
        }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(70f) { game.phase == CameraGame.Phase.OVER }
        println("bubbles: ${game.popped} popped, score ${game.score}")
        assertTrue(game.popped >= 20)
    }
}
