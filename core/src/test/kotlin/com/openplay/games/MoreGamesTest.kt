package com.openplay.games

import com.openplay.engine.Difficulty
import com.openplay.games.baseball.BaseballGame
import com.openplay.games.fruit.FruitGame
import com.openplay.games.golf.GolfGame
import com.openplay.games.hoops.HoopsGame
import com.openplay.testing.ExplorerBot
import com.openplay.testing.Harness
import com.openplay.testing.playFruit
import com.openplay.testing.playGolf
import com.openplay.testing.playHoops
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bots playing Hoop Shot, Fruit Chop and Mini Golf, and the per-game settings. */
class MoreGamesTest {

    // --- Settings ---------------------------------------------------------------------------

    @Test fun theBatterIsRightHandedUnlessTheSettingsSayLeft() {
        val h = Harness()
        val game = h.engine.game as BaseballGame
        assertTrue(game.rightHanded)
        // Swinging like a left-hander doesn't switch sides any more.
        h.bot.rightHanded = false
        h.runSeconds(6f)
        assertTrue(game.rightHanded)
        h.settings.of("baseball").leftHanded = true
        assertFalse(game.rightHanded)
    }

    @Test fun eachGameKeepsItsOwnDifficulty() {
        val h = Harness(gameId = "hoops")
        h.settings.of("hoops").difficulty = Difficulty.PRO
        h.settings.of("fruit").difficulty = Difficulty.ROOKIE
        h.runSeconds(0.5f)
        assertEquals(Difficulty.PRO, h.settings.of("hoops").difficulty)
        assertEquals(Difficulty.ROOKIE, h.settings.of("fruit").difficulty)
    }

    // --- Hoop Shot ---------------------------------------------------------------------------

    @Test fun aGoodShooterMakesBaskets() {
        for (d in Difficulty.entries) {
            val h = Harness(d, gameId = "hoops")
            val game = h.engine.game as HoopsGame
            playHoops(h, game)
            h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
            h.runUntil(90f) { game.phase == CameraGame.Phase.OVER }
            println("$d hoops: ${game.made} of ${game.attempts}, score ${game.score} " + HoopsGame.Result.entries.joinToString { "$it=${game.results[it.ordinal]}" } + " power ${game.lastPower}")
            assertTrue("$d attempts ${game.attempts}", game.attempts >= 18)
            // A moving hoop on the harder levels: the bot (like a kid) aims a moment late.
            val share = when (d) { Difficulty.ROOKIE -> 0.7f; Difficulty.ALL_STAR -> 0.45f; Difficulty.PRO -> 0.25f }
            assertTrue("$d made ${game.made}", game.made >= game.attempts * share)
        }
    }

    @Test fun hoopsMissesWhenAimedWideOrPushedSoftly() {
        val h = Harness(Difficulty.PRO, gameId = "hoops")
        val game = h.engine.game as HoopsGame
        playHoops(h, game, aimAtHoop = true, push = 0.9f)
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(90f) { game.phase == CameraGame.Phase.OVER }
        println("soft hoops: ${game.made} of ${game.attempts}")
        assertTrue(game.made <= game.attempts / 3)
    }

    @Test fun standingStillShootsNothing() {
        val h = Harness(gameId = "hoops")
        val game = h.engine.game as HoopsGame
        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(90f) { game.phase == CameraGame.Phase.OVER }
        assertEquals(0, game.attempts)
    }

    // --- Fruit Chop --------------------------------------------------------------------------

    @Test fun fastSwipesChopFruit() {
        for (d in Difficulty.entries) {
            val h = Harness(d, gameId = "fruit")
            val game = h.engine.game as FruitGame
            playFruit(h, game)
            h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
            h.runUntil(80f) { game.phase == CameraGame.Phase.OVER }
            println("$d fruit: ${game.chopped} chopped, ${game.cactusHits} cactus, score ${game.score}")
            assertTrue("$d chopped ${game.chopped}", game.chopped >= 15)
        }
    }

    @Test fun stillHandsChopNothing() {
        val h = Harness(gameId = "fruit")
        val game = h.engine.game as FruitGame
        // Hands held still in the air from the countdown on (moving them there is a swipe).
        h.explorer.script = { if (game.phase != CameraGame.Phase.ATTRACT) { left = 0.4f to 0.75f; right = 0.6f to 0.75f } else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(80f) { game.phase == CameraGame.Phase.OVER }
        assertEquals(0, game.chopped)
    }

    // --- Mini Golf ---------------------------------------------------------------------------

    @Test fun aGolferSinksPutts() {
        for (d in Difficulty.entries) {
            val h = Harness(d, gameId = "golf")
            val game = h.engine.game as GolfGame
            playGolf(h, game)
            h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
            h.runUntil(400f) { game.phase == CameraGame.Phase.OVER }
            println("$d golf: ${game.holesSunk} sunk, ${game.totalStrokes} putts, ${game.holesInOne} aces, score ${game.score}")
            assertEquals("$d finished", CameraGame.Phase.OVER, game.phase)
            assertTrue("$d sunk ${game.holesSunk}", game.holesSunk >= 2)
        }
    }

    @Test fun standingStillPuttsNothing() {
        val h = Harness(gameId = "golf")
        val game = h.engine.game as GolfGame
        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runSeconds(30f)
        assertEquals(0, game.totalStrokes)
    }

    @Test fun golfBallsStayOnTheCourse() {
        val h = Harness(Difficulty.PRO, gameId = "golf")
        val game = h.engine.game as GolfGame
        playGolf(h, game)
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        repeat(4000) {
            h.step()
            assertTrue(game.ballX in 0f..1f && game.ballY in 0f..1f)
        }
        assertTrue(abs(game.aim) < 10f)
    }
}
