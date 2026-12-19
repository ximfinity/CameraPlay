package com.openplay.games

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.games.baseball.BaseballGame
import com.openplay.testing.Harness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bots play whole games through the real engine (input mapping, swing detection, physics, scoring). */
class PlaytestTest {

    private fun playGame(difficulty: Difficulty, configure: Harness.() -> Unit = {}): Pair<Harness, BaseballGame> {
        val h = Harness(difficulty)
        h.configure()
        val game = h.engine.game as BaseballGame
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(120f) { game.phase == CameraGame.Phase.OVER }
        return h to game
    }

    @Test fun raisingBothHandsStartsTheGame() {
        val h = Harness()
        val game = h.engine.game as BaseballGame
        h.runSeconds(2.5f)
        assertEquals(CameraGame.Phase.COUNTDOWN, game.phase)
        h.runSeconds(3f)
        assertEquals(CameraGame.Phase.PLAYING, game.phase)
    }

    @Test fun aGoodRookieHitsAlmostEveryPitch() {
        val (h, game) = playGame(Difficulty.ROOKIE)
        println("Rookie: ${game.hits} hits, ${game.homeRuns} HR, ${game.targetsPopped} targets, score ${game.score}")
        assertEquals(10, game.pitchesThrown)
        assertTrue("hits ${game.hits}", game.hits >= 8)
        assertTrue(game.score >= 800)
        assertTrue(Sfx.CRACK in h.sound.played || Sfx.TIP in h.sound.played)
        assertEquals(game.score, game.best)
    }

    @Test fun allStarAndProBotsConnectWhenTheyAimWell() {
        for (d in listOf(Difficulty.ALL_STAR, Difficulty.PRO)) {
            val (_, game) = playGame(d) { bot.handHeight = 0.52f }
            println("$d: ${game.hits} hits, ${game.homeRuns} HR, ${game.targetsPopped} targets, score ${game.score}")
            assertTrue("$d hits ${game.hits}", game.hits >= 3)
        }
    }

    @Test fun nobodySwingingScoresNothing() {
        val (h, game) = playGame(Difficulty.ROOKIE) { bot.swing = false }
        assertEquals(0, game.hits)
        assertEquals(0, game.score)
        assertTrue(Sfx.MITT in h.sound.played)
    }

    @Test fun wayTooEarlyMisses() {
        val (_, game) = playGame(Difficulty.ROOKIE) { bot.timingOffset = -0.8f }
        assertEquals(0, game.hits)
    }

    @Test fun theGameReturnsToTheTitleScreen() {
        val (h, game) = playGame(Difficulty.ROOKIE) { bot.raiseHandsToStart = true }
        h.bot.raiseHandsToStart = false
        h.runSeconds(CameraGame.OVER_SECONDS + 1f)
        assertEquals(CameraGame.Phase.ATTRACT, game.phase)
    }
}
