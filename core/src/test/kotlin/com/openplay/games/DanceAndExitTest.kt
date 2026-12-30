package com.openplay.games

import com.openplay.audio.Sfx
import com.openplay.audio.SoundMixer
import com.openplay.audio.Wave
import com.openplay.engine.Difficulty
import com.openplay.games.bubbles.BubbleGame
import com.openplay.games.dance.DanceGame
import com.openplay.testing.Harness
import com.openplay.testing.playDance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for Dance Party!, the X-arms exit gesture, and engine pause. */
class DanceAndExitTest {

    // --- Hands-free X-arms exit gesture ---------------------------------------------------------

    @Test fun crossingArmsDuringPlayReturnsToHome() {
        val h = Harness(gameId = "bubbles")
        val game = h.engine.game as BubbleGame
        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) armsCrossed() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        assertFalse(h.engine.atHome)
        h.runUntil(5f) { h.engine.atHome }
        assertTrue("should return home after holding crossed arms", h.engine.atHome)
    }

    @Test fun crossingArmsOnTitleScreenReturnsToHome() {
        val h = Harness(gameId = "dance")
        h.explorer.script = { armsCrossed() }
        h.runUntil(5f) { h.engine.atHome }
        assertTrue(h.engine.atHome)
    }

    @Test fun normalPosesDoNotTriggerExitGesture() {
        val h = Harness(gameId = "bubbles")
        val game = h.engine.game as BubbleGame
        // Alternate hands down, hands up, and hands close together at chest (like hoops).
        h.explorer.script = { t ->
            if (game.phase != CameraGame.Phase.PLAYING) handsUp() else when (((t / 2f).toInt()) % 3) {
                0 -> handsDown()
                1 -> { left = 0.47f to 0.55f; right = 0.53f to 0.55f }
                else -> handsUp()
            }
        }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runSeconds(8f)
        assertFalse("normal gameplay poses must not exit", h.engine.atHome)
        assertEquals(0f, game.exitProgress, 0.01f)
    }

    @Test fun briefArmCrossDoesNotExit() {
        val h = Harness(gameId = "bubbles")
        val game = h.engine.game as BubbleGame
        h.explorer.script = { t ->
            if (game.phase != CameraGame.Phase.PLAYING) handsUp()
            else if (t % 2f < 0.3f) armsCrossed() else handsDown()
        }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runSeconds(6f)
        assertFalse("brief swipes crossing arms must not exit", h.engine.atHome)
    }

    // --- Dance Party! ---------------------------------------------------------------------------

    @Test fun homeScreenOpensDanceParty() {
        val h = Harness(gameId = null)
        val i = h.engine.games.indexOfFirst { it.id == "dance" }
        assertTrue("dance game registered", i >= 0)
        val b = h.engine.home.tileBox(i)
        h.explorer.script = { point((b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f, h.aspect) }
        h.runUntil(6f) { !h.engine.atHome }
        assertEquals("dance", h.engine.game.id)
    }

    @Test fun aGoodDancerMatchesMovesAtEveryDifficulty() {
        for (d in Difficulty.entries) {
            val h = Harness(d, gameId = "dance")
            val game = h.engine.game as DanceGame
            playDance(h, game)
            h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
            h.runUntil(120f) { game.phase == CameraGame.Phase.OVER }
            println("$d dance: ${game.matchedMoves}/${game.routine.size} matched (${game.perfectMoves} perfect), streak ${game.bestStreak}, score ${game.score}")
            assertEquals("$d finished song", CameraGame.Phase.OVER, game.phase)
            assertTrue("$d matched most moves", game.matchedMoves >= (game.routine.size * 0.75f).toInt())
            assertTrue("$d scored well", game.score >= 1200)
            assertFalse("$d dance moves must never trigger exit", h.engine.atHome)
        }
    }

    @Test fun standingStillScoresZeroInDanceParty() {
        val h = Harness(Difficulty.ALL_STAR, gameId = "dance")
        val game = h.engine.game as DanceGame
        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(120f) { game.phase == CameraGame.Phase.OVER }
        assertEquals(0, game.matchedMoves)
        assertEquals(0, game.score)
    }

    @Test fun all108DanceMovesAreUncrossedUniqueAndMatchable() {
        val moves = DanceGame.Move.entries
        assertTrue("expected at least 100 dance moves, got ${moves.size}", moves.size >= 100)
        assertEquals("labels must be unique", moves.size, moves.map { it.label }.toSet().size)
        for (m in moves) {
            assertTrue("${m.name} cue must not be blank", m.cue.isNotBlank())
            assertTrue("${m.name} left elbow must stay on screen-left", m.leX < 0f)
            assertTrue("${m.name} left wrist must stay uncrossed", m.lwX <= -0.10f)
            assertTrue("${m.name} right elbow must stay on screen-right", m.reX > 0f)
            assertTrue("${m.name} right wrist must stay uncrossed", m.rwX >= 0.10f)
        }
    }

    // --- Music synthesis & engine pause ---------------------------------------------------------

    @Test fun danceAudioNotesAndDrumsRenderCleanly() {
        val mixer = SoundMixer()
        mixer.play(Sfx.KICK, 0.7f)
        mixer.play(Sfx.CLAP, 0.5f)
        mixer.play(Sfx.HIHAT, 0.3f)
        mixer.playNote(523.25f, 0.25f, Wave.TRIANGLE, 0.3f)
        val l = FloatArray(1024)
        val r = FloatArray(1024)
        mixer.render(l, r, l.size)
        val peak = l.maxOf { kotlin.math.abs(it) }
        assertTrue("mixed dance audio should produce sound", peak > 0.05f)
        assertTrue("soft-clipped within -1..1", peak <= 1f)
    }

    @Test fun pausingEngineFreezesGameTime() {
        val h = Harness(gameId = "bubbles")
        val game = h.engine.game as BubbleGame
        h.explorer.script = { handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        val before = h.engine.frame.time
        h.engine.paused = true
        h.runSeconds(3f)
        assertEquals(before, h.engine.frame.time, 1e-4f)
        assertEquals(CameraGame.Phase.PLAYING, game.phase)
        h.engine.paused = false
    }
}
