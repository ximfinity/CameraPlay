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
}
