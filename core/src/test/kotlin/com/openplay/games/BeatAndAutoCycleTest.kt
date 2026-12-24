package com.openplay.games

import com.openplay.audio.AudioBeatSource
import com.openplay.audio.AudioBeatState
import com.openplay.audio.BeatTracker
import com.openplay.engine.Difficulty
import com.openplay.games.dance.DanceGame
import com.openplay.games.mirror.MirrorGame
import com.openplay.testing.Harness
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the real-time audio BeatTracker, Dance Party! live Spotify BPM/beat synchronization,
 * and Silly Mirrors hands-free Auto-Cycle mode.
 */
class BeatAndAutoCycleTest {

    @Test fun beatTrackerLocksOnto128BpmKickTrack() {
        val sr = 16_000
        val tracker = BeatTracker(sr)
        tracker.setListening(true)

        val targetBpm = 128.0
        val beatSec = 60.0 / targetBpm
        val chunk = ShortArray(512)
        val totalSeconds = 7.0
        val totalChunks = (totalSeconds * sr / chunk.size).toInt()
        var tSec = 0.0

        for (c in 0 until totalChunks) {
            for (i in chunk.indices) {
                val t = tSec + i.toDouble() / sr
                val phaseInBeat = t % beatSec
                // Synthesize punchy kick (65 Hz) + crisp offbeat hi-hat shimmer.
                val kickEnv = exp(-phaseInBeat * 24.0)
                val kick = sin(2.0 * PI * 68.0 * phaseInBeat) * kickEnv * 0.78
                val bass = sin(2.0 * PI * 110.0 * t) * 0.14
                val hatPhase = (t + beatSec * 0.5) % beatSec
                val hat = sin(2.0 * PI * 3800.0 * t) * exp(-hatPhase * 60.0) * 0.16
                val sample = ((kick + bass + hat).coerceIn(-0.98, 0.98) * 32767.0).toInt().toShort()
                chunk[i] = sample
            }
            tSec += chunk.size.toDouble() / sr
            tracker.processPcm16(chunk, chunk.size, (tSec * 1e9).toLong())
        }

        val state = tracker.latest((tSec * 1e9).toLong())
        assertTrue("signal should be active", state.signalActive)
        assertTrue("should detect multiple beats (got ${state.beatCount})", state.beatCount >= 10)
        assertTrue("should lock tempo confidence (got ${state.confidence})", state.confidence >= 0.35f)
        assertEquals("estimated BPM should be close to 128", 128f, state.bpm, 6f)
        assertTrue("bass band should be lively", state.bass > 0.1f)
    }

    @Test fun dancePartyCustomModeLocksOntoLiveSpotifyBpmAndBeats() {
        val h = Harness(Difficulty.ALL_STAR, gameId = "dance")
        h.settings.of("dance").mode = DanceGame.Song.CUSTOM.id
        val game = h.engine.game as DanceGame

        // Drive synthetic 136 BPM live room-audio beats into Dance Party My Music mode.
        val beatPeriodNs = (60.0 / 136.0 * 1e9).toLong()
        h.audioBeatSource = AudioBeatSource { now ->
            val count = (now / beatPeriodNs).toInt()
            val phase = ((now % beatPeriodNs).toFloat() / beatPeriodNs).coerceIn(0f, 1f)
            AudioBeatState(
                listening = true,
                signalActive = true,
                bpm = 136f,
                confidence = 0.85f,
                beatPulse = (1f - phase * 3.5f).coerceIn(0f, 1f),
                beatCount = count,
                level = 0.78f,
                bass = (0.35f + 0.65f * (1f - phase * 2f).coerceIn(0f, 1f)),
                midLow = 0.55f,
                midHigh = 0.62f,
                treble = 0.48f,
            )
        }

        com.openplay.testing.playDance(h, game)
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runSeconds(4.5f)

        assertEquals(DanceGame.Song.CUSTOM, game.song)
        assertTrue("Spotify mode should lock onto live beat", game.liveBeatLocked)
        assertTrue("liveBpm should track toward 136 BPM (got ${game.liveBpm})", game.liveBpm > 128f)
        assertTrue("live beats should be counted (got ${game.liveBeatsDetected})", game.liveBeatsDetected >= 6)
        assertTrue("routine should advance on live beats (moveIndex=${game.moveIndex})", game.moveIndex >= 1)
    }

    @Test fun mirrorAutoCycleAdvancesHandsFreeAndTogglesModes() {
        val h = Harness(Difficulty.PRO, gameId = "mirror")
        val game = h.engine.game as MirrorGame
        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }

        assertEquals("Auto-Cycle defaults to Category ON for kids", MirrorGame.AutoMode.CATEGORY, game.autoMode)
        assertEquals(MirrorGame.Effect.GIANT_HEAD, game.activeEffect)

        // Hands down (no buttons touched): should auto-advance after autoInterval() (6.5s on Pro).
        h.runSeconds(game.autoInterval() + 0.4f)
        assertEquals("should auto-advance to Pinch Face", MirrorGame.Effect.PINCH_FACE, game.activeEffect)

        // Tap Auto button -> switches to Auto: Mix (all 27 tricks).
        val ab = game.autoBox()
        h.engine.touches.onDown((ab[0] + ab[2]) / 2f, (ab[1] + ab[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertEquals(MirrorGame.AutoMode.ALL_MIX, game.autoMode)

        // Jump to last mirror effect and verify ALL_MIX crosses into Time Warp automatically!
        game.selectEffect(MirrorGame.Effect.KALEIDOSCOPE, playSound = false)
        h.runSeconds(game.autoInterval() + 0.4f)
        assertEquals(MirrorGame.Category.TIME_WARP, game.activeEffect.category)

        // Tap Auto button again -> switches to Auto: OFF and stays put.
        h.engine.touches.onDown((ab[0] + ab[2]) / 2f, (ab[1] + ab[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertEquals(MirrorGame.AutoMode.OFF, game.autoMode)

        game.selectEffect(MirrorGame.Effect.EMOJI_COOL, playSound = false)
        h.runSeconds(game.autoInterval() + 1.0f)
        assertEquals("Auto: OFF should stay on the selected filter", MirrorGame.Effect.EMOJI_COOL, game.activeEffect)
        assertNotEquals(MirrorGame.Effect.GIANT_HEAD, game.activeEffect)
    }

    @Test fun sillyMirrorsHasNoLevelsAndUsesCategoryAndAutoCycleOptions() {
        val h = Harness(Difficulty.ROOKIE, gameId = "mirror")
        val game = h.engine.game as MirrorGame
        assertFalse("Silly Mirrors should not offer skill difficulty levels", game.offersDifficulty)
        assertFalse("Silly Mirrors should hide corner camera window toggle", game.offersCameraWindowSetting)
        assertEquals(4, game.startModes.size)
        assertEquals(3, game.startOptions.size)
        assertEquals("Camera category", game.modeSectionLabel)
        assertEquals("Auto-cycle", game.optionSectionLabel)

        h.explorer.script = { handsDown() }
        h.runSeconds(0.8f)

        // Category pills occupy Row 1 (where difficulty pills are for leveled games).
        val mb = game.modeBox(MirrorGame.Category.EMOJI.ordinal)
        h.engine.touches.onDown((mb[0] + mb[2]) / 2f, (mb[1] + mb[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertEquals(MirrorGame.Category.EMOJI, game.category)
        assertEquals(CameraGame.Phase.ATTRACT, game.phase)

        // Auto-cycle pills occupy Row 2 and persist cleanly into gameplay.
        val ob = game.optionBox(MirrorGame.AutoMode.ALL_MIX.ordinal)
        h.engine.touches.onDown((ob[0] + ob[2]) / 2f, (ob[1] + ob[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertEquals(MirrorGame.AutoMode.ALL_MIX.id, h.settings.of("mirror").option)
        assertEquals(CameraGame.Phase.ATTRACT, game.phase)

        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        assertEquals(MirrorGame.Category.EMOJI, game.activeEffect.category)
        assertEquals(MirrorGame.AutoMode.ALL_MIX, game.autoMode)
    }

    @Test fun perGameRelevantOptionsAndModesWorkAcrossAllEightGames() {
        val home = Harness(gameId = null)
        for (g in home.engine.games) {
            assertTrue("${g.id} should expose relevant modes", g.startModes.isNotEmpty())
            assertTrue("${g.id} should label its mode section", g.modeSectionLabel.isNotBlank())
            if (g.id == "mirror") {
                assertFalse("mirror must not offer difficulty levels", g.offersDifficulty)
            } else {
                assertTrue("${g.id} should offer difficulty levels", g.offersDifficulty)
                assertTrue("${g.id} should explain what difficulty tunes", g.difficultyHelp.isNotBlank())
            }
        }

        // Temple Quest single-stage jump: Boulders starts directly in Stage.RUN.
        val th = Harness(Difficulty.ROOKIE, gameId = "temple")
        th.settings.of("temple").mode = com.openplay.games.temple.TempleGame.Mode.RUN.id
        val temple = th.engine.game as com.openplay.games.temple.TempleGame
        th.explorer.script = { if (temple.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        th.runUntil(10f) { temple.phase == CameraGame.Phase.PLAYING }
        assertEquals(com.openplay.games.temple.TempleGame.Stage.RUN, temple.stage)

        // Bubble Pop Chill Pop has no timer and stays PLAYING past 65 seconds.
        val bh = Harness(Difficulty.ROOKIE, gameId = "bubbles")
        bh.settings.of("bubbles").mode = com.openplay.games.bubbles.BubbleGame.Mode.CHILL.id
        val bubbles = bh.engine.game as com.openplay.games.bubbles.BubbleGame
        bh.explorer.script = { if (bubbles.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        bh.runUntil(10f) { bubbles.phase == CameraGame.Phase.PLAYING }
        bh.runSeconds(65f)
        assertEquals("Chill Pop should stay playing with no countdown", CameraGame.Phase.PLAYING, bubbles.phase)

        // Fruit Chop Zen mode never spawns cactuses.
        val fh = Harness(Difficulty.PRO, gameId = "fruit")
        fh.settings.of("fruit").mode = com.openplay.games.fruit.FruitGame.Mode.ZEN.id
        val fruit = fh.engine.game as com.openplay.games.fruit.FruitGame
        fh.explorer.script = { if (fruit.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        fh.runUntil(10f) { fruit.phase == CameraGame.Phase.PLAYING }
        var sawCactus = false
        repeat(15 * 30) {
            fh.step(1)
            if (fruit.fruits.any { it.kind == com.openplay.games.fruit.FruitGame.Kind.CACTUS }) sawCactus = true
        }
        assertFalse("Zen mode must never spawn cactuses", sawCactus)

        // Mini Golf course modes adjust holeCount on any difficulty.
        val gh = Harness(Difficulty.ROOKIE, gameId = "golf")
        val golf = gh.engine.game as com.openplay.games.golf.GolfGame
        gh.settings.of("golf").mode = com.openplay.games.golf.GolfGame.Mode.QUICK_3.id
        assertEquals(3, golf.holeCount)
        gh.settings.of("golf").mode = com.openplay.games.golf.GolfGame.Mode.FULL_6.id
        assertEquals(6, golf.holeCount)

        // Hoop Shot Moving Hoop glides even on Rookie.
        val hh = Harness(Difficulty.ROOKIE, gameId = "hoops")
        hh.settings.of("hoops").mode = com.openplay.games.hoops.HoopsGame.Mode.MOVING.id
        val hoops = hh.engine.game as com.openplay.games.hoops.HoopsGame
        hh.explorer.script = { if (hoops.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        hh.runUntil(10f) { hoops.phase == CameraGame.Phase.PLAYING }
        val x0 = hoops.hoopX
        hh.runSeconds(1.2f)
        assertNotEquals("Moving Hoop should glide even on Rookie", x0, hoops.hoopX, 0.02f)
    }
}
