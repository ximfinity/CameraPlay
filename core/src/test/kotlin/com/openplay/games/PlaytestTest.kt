package com.openplay.games

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.games.baseball.BaseballGame
import com.openplay.testing.Harness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bots play whole games through the real engine (input mapping, swing detection, physics, rules, scoring). */
class PlaytestTest {

    private fun playGame(difficulty: Difficulty, players: Int = 1, configure: Harness.() -> Unit = {}): Pair<Harness, BaseballGame> {
        val h = Harness(difficulty)
        h.settings.of("baseball").players = players
        h.configure()
        val game = h.engine.game as BaseballGame
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(600f) { game.phase == CameraGame.Phase.OVER }
        return h to game
    }

    private fun report(name: String, game: BaseballGame) {
        val p = game.rules.players.joinToString("; ") {
            "P${it.number}: ${it.score} pts, ${it.runs} R, ${it.hits} H, ${it.homeRuns} HR, ${it.walks} BB, ${it.strikeouts} K, ${it.outs} outs, ${it.batters} batters, ${it.targets} stars"
        }
        println("$name: ${game.pitchesThrown} pitches, ${game.contacts} contacts. $p")
    }

    @Test fun raisingBothHandsStartsTheGame() {
        val h = Harness()
        val game = h.engine.game as BaseballGame
        h.runSeconds(2.5f)
        assertEquals(CameraGame.Phase.COUNTDOWN, game.phase)
        h.runSeconds(3f)
        assertEquals(CameraGame.Phase.PLAYING, game.phase)
    }

    @Test fun aGoodRookieHitsAndScoresRuns() {
        val (h, game) = playGame(Difficulty.ROOKIE)
        report("Rookie", game)
        val me = game.rules.players[0]
        assertTrue("hits ${me.hits}", me.hits >= 4)
        assertTrue("runs ${me.runs}", me.runs >= 1)
        assertTrue(me.outs == 3 || me.batters == game.rules.maxBatters)
        assertTrue(Sfx.CRACK in h.sound.played || Sfx.TIP in h.sound.played)
        assertEquals(game.score, game.best)
        assertEquals(me.score, game.score)
    }

    @Test fun allStarAndProBotsConnectWhenTheyAimWell() {
        // Three outs can come quickly (fielders catch well), so count contact over two games.
        for (d in listOf(Difficulty.ALL_STAR, Difficulty.PRO)) {
            val contacts = (1..2).sumOf {
                val (_, game) = playGame(d) { bot.aimAtPitch = true; bot.disciplined = true; bot.jitter = 0.04f }
                report(d.name, game)
                game.contacts
            }
            assertTrue("$d contacts $contacts", contacts >= 4)
        }
    }

    @Test fun swingingAtTheWrongHeightMissesOnAllStar() {
        val (_, game) = playGame(Difficulty.ALL_STAR) { bot.handHeight = 0.85f; bot.disciplined = true }
        report("All-Star swinging high", game)
        assertEquals(0, game.hits)
    }

    @Test fun nobodySwingingStrikesOut() {
        val (h, game) = playGame(Difficulty.ROOKIE) { bot.swing = false }
        report("No swing", game)
        val me = game.rules.players[0]
        assertEquals(0, me.hits)
        assertEquals(3, me.outs)
        assertTrue(me.strikeouts == 3)
        assertTrue(Sfx.MITT in h.sound.played)
    }

    @Test fun wayTooEarlyMisses() {
        val (_, game) = playGame(Difficulty.ROOKIE) { bot.timingOffset = -0.8f }
        assertEquals(0, game.hits)
    }

    @Test fun twoPlayersTakeTurns() {
        val (_, game) = playGame(Difficulty.ROOKIE, players = 2)
        report("Two players", game)
        val (p1, p2) = game.rules.players
        assertTrue(p1.done && p2.done)
        assertTrue(p1.batters > 0 && p2.batters > 0)
        assertEquals(maxOf(p1.score, p2.score), game.score)
    }

    @Test fun theGameReturnsToTheTitleScreen() {
        val (h, game) = playGame(Difficulty.ROOKIE) { bot.swing = false }
        h.bot.raiseHandsToStart = false
        h.runSeconds(CameraGame.OVER_SECONDS + 1f)
        assertEquals(CameraGame.Phase.ATTRACT, game.phase)
    }
}
