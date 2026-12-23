package com.openplay.games

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.games.baseball.BaseballGame
import com.openplay.games.bubbles.BubbleGame
import com.openplay.games.dance.DanceGame
import com.openplay.testing.Harness
import com.openplay.testing.playDance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for pre-game difficulty & mode selectors, the 4 Baseball modes, and Dance Party!'s
 * multiple songs + My Music / background-app playback hook.
 */
class ModesAndSelectorsTest {

    // --- Pre-game Difficulty & Mode selectors ---------------------------------------------------

    @Test fun hoveringDifficultyPillChangesDifficultyWithoutStarting() {
        val h = Harness(Difficulty.ROOKIE, gameId = "bubbles")
        val game = h.engine.game as BubbleGame
        val changed = ArrayList<String>()
        h.settings.onGameChanged = { changed += it }

        h.explorer.script = { handsDown() }
        h.runSeconds(0.8f)

        val b = game.difficultyBox(Difficulty.PRO.ordinal)
        h.explorer.script = { point((b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f, h.aspect) }
        h.runUntil(3f) { h.settings.of("bubbles").difficulty == Difficulty.PRO }

        assertEquals(Difficulty.PRO, h.settings.of("bubbles").difficulty)
        assertEquals(CameraGame.Phase.ATTRACT, game.phase)
        assertTrue("onGameChanged callback should fire", "bubbles" in changed)
    }

    @Test fun tappingDifficultyAndModePillsSelectsWithoutStartingRound() {
        val h = Harness(Difficulty.ROOKIE, gameId = "baseball")
        val game = h.engine.game as BaseballGame
        h.bot.raiseHandsToStart = false
        h.runSeconds(0.8f)

        // Tap All-Star difficulty pill.
        val db = game.difficultyBox(Difficulty.ALL_STAR.ordinal)
        h.engine.touches.onDown((db[0] + db[2]) / 2f, (db[1] + db[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertEquals(Difficulty.ALL_STAR, h.settings.of("baseball").difficulty)
        assertEquals(CameraGame.Phase.ATTRACT, game.phase)

        // Tap HR Derby mode pill.
        val mb = game.modeBox(BaseballGame.Mode.DERBY.ordinal)
        h.engine.touches.onDown((mb[0] + mb[2]) / 2f, (mb[1] + mb[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertEquals(BaseballGame.Mode.DERBY, game.mode)
        assertEquals(BaseballGame.Mode.DERBY.id, h.settings.of("baseball").mode)
        assertEquals(CameraGame.Phase.ATTRACT, game.phase)
    }

    @Test fun hoveringModePillSelectsDanceSong() {
        val h = Harness(Difficulty.ROOKIE, gameId = "dance")
        val game = h.engine.game as DanceGame
        h.explorer.script = { handsDown() }
        h.runSeconds(0.8f)

        val b = game.modeBox(DanceGame.Song.ELECTRO.ordinal)
        h.explorer.script = { point((b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f, h.aspect) }
        h.runUntil(3f) { game.song == DanceGame.Song.ELECTRO }

        assertEquals(DanceGame.Song.ELECTRO, game.song)
        assertEquals(CameraGame.Phase.ATTRACT, game.phase)
    }

    // --- Baseball modes: HR Derby, Target Blitz, Heat Streak ------------------------------------

    @Test fun baseballHomeRunDerbyPlaysTenPitchesWithMoneyBallAndScores() {
        val h = Harness(Difficulty.ROOKIE, gameId = "baseball")
        h.settings.of("baseball").mode = BaseballGame.Mode.DERBY.id
        h.bot.aimAtPitch = true
        h.bot.jitter = 0.02f
        val game = h.engine.game as BaseballGame

        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        var sawMoneyBall = false
        h.runUntil(140f) {
            if (game.bonusBall) sawMoneyBall = true
            game.phase == CameraGame.Phase.OVER
        }
        println("Derby: pitches=${game.pitchesThrown}, HR=${game.homeRuns}, longest=${game.longestHrFeet}ft, score=${game.score}")
        assertEquals(BaseballGame.DERBY_PITCHES, game.pitchesThrown)
        assertTrue("pitch 10 should trigger the Golden Money Ball", sawMoneyBall)
        assertTrue("good batter should hit home runs in HR Derby", game.homeRuns >= 3)
        assertTrue("longest HR distance recorded", game.longestHrFeet >= 250)
        assertTrue("Derby should score points", game.score >= 1500)
    }

    @Test fun baseballTargetBlitzSpawnsSixTargetsAndFinishesTwelvePitches() {
        val h = Harness(Difficulty.ROOKIE, gameId = "baseball")
        h.settings.of("baseball").mode = BaseballGame.Mode.TARGETS.id
        h.bot.aimAtPitch = true
        h.bot.jitter = 0.04f
        val game = h.engine.game as BaseballGame

        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        assertEquals("Target Blitz spawns 6 targets", BaseballGame.BLITZ_TARGETS, game.targets.size)
        h.runUntil(160f) { game.phase == CameraGame.Phase.OVER }
        println("Target Blitz: pitches=${game.pitchesThrown}, hits=${game.hits}, targets=${game.targetsPopped}, score=${game.score}")
        assertEquals(BaseballGame.TARGETS_PITCHES, game.pitchesThrown)
        assertTrue("should score in Target Blitz", game.score > 0)
    }

    @Test fun baseballHeatStreakRampsAndEndsAfterThreeMisses() {
        val h = Harness(Difficulty.ROOKIE, gameId = "baseball")
        h.settings.of("baseball").mode = BaseballGame.Mode.STREAK.id
        h.bot.aimAtPitch = true
        h.bot.jitter = 0.02f
        val game = h.engine.game as BaseballGame

        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        assertEquals(BaseballGame.STREAK_LIVES, game.livesLeft)

        // Hit a few in a row to build a streak, then stop swinging so 3 misses end the run.
        h.runUntil(80f) { game.bestHitStreak >= 3 }
        assertTrue("should build a hit streak", game.bestHitStreak >= 3)

        h.bot.swing = false
        h.runUntil(60f) { game.phase == CameraGame.Phase.OVER }
        println("Heat Streak: bestStreak=${game.bestHitStreak}, hits=${game.hits}, livesLeft=${game.livesLeft}, score=${game.score}")
        assertEquals(0, game.livesLeft)
        assertTrue("should score points on streak", game.score > 0)
    }

    // --- Dance Party!: Funky, Electro, and My Music / Background App ----------------------------

    @Test fun dancePartyBuiltInSongsPlayAudioAndMatchMoves() {
        for (song in listOf(DanceGame.Song.FUNKY, DanceGame.Song.ELECTRO)) {
            val h = Harness(Difficulty.ROOKIE, gameId = "dance")
            h.settings.of("dance").mode = song.id
            val game = h.engine.game as DanceGame
            playDance(h, game)
            h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
            h.sound.clear()
            h.runSeconds(6f)
            assertTrue("${song.label} should emit drum beats", h.sound.played.any { it == Sfx.KICK || it == Sfx.CLAP })
            assertTrue("${song.label} should emit synth notes", h.sound.notesPlayed > 5)
            assertTrue("${song.label} should match moves", game.matchedMoves >= 1)
        }
    }

    @Test fun dancePartyMyMusicModeMutesSynthAndNotifiesPlaybackCallbacks() {
        val h = Harness(Difficulty.ROOKIE, gameId = "dance")
        h.settings.of("dance").mode = DanceGame.Song.CUSTOM.id
        h.settings.customSongName = "Uptown Funk"
        val events = ArrayList<Pair<Boolean, Boolean>>()
        h.settings.onDancePlayback = { playing, custom -> events += playing to custom }

        val game = h.engine.game as DanceGame
        assertEquals(DanceGame.Song.CUSTOM, game.song)

        playDance(h, game)
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        assertTrue("should notify playback started in custom mode", (true to true) in events)

        h.sound.clear()
        h.runSeconds(5f)
        assertEquals("My Music mode must not emit synth notes", 0, h.sound.notesPlayed)
        assertFalse("My Music mode must not emit drum kicks", Sfx.KICK in h.sound.played)
        assertFalse("My Music mode must not emit drum claps", Sfx.CLAP in h.sound.played)
        assertFalse("My Music mode must not emit hi-hats", Sfx.HIHAT in h.sound.played)

        // Exiting via X-arms mid-song must stop custom music playback!
        h.explorer.script = { armsCrossed() }
        h.runUntil(5f) { h.engine.atHome }
        assertEquals("last playback callback after exit should stop music", false to true, events.last())
    }
}
