package com.openplay.games

import com.openplay.audio.Sfx
import com.openplay.audio.SoundMixer
import com.openplay.engine.Difficulty
import com.openplay.games.mirror.MirrorGame
import com.openplay.testing.Harness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for Silly Mirrors & Cameras: all 27 effects, Time-Warp Scans, Freeze Snaps, Emoji masks, and high-res camera hooks. */
class MirrorGameTest {

    @Test fun homeScreenOpensSillyMirrorsAndTogglesHighResCamera() {
        val h = Harness(gameId = null)
        val highResEvents = ArrayList<Boolean>()
        h.settings.onCameraModeChanged = { highResEvents += it }

        val i = h.engine.games.indexOfFirst { it.id == "mirror" }
        assertTrue("mirror game registered", i >= 0)
        assertEquals("all 12 games fill the 4x3 grid", 12, h.engine.games.size)

        val b = h.engine.home.tileBox(i)
        h.explorer.script = { point((b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f, h.aspect) }
        h.runUntil(6f) { !h.engine.atHome }
        assertEquals("mirror", h.engine.game.id)
        assertEquals("entering Silly Mirrors requests highRes camera", true, highResEvents.lastOrNull())

        // Crossing arms returns to Home and turns off highRes camera mode.
        h.explorer.script = { armsCrossed() }
        h.runUntil(5f) { h.engine.atHome }
        assertTrue(h.engine.atHome)
        assertEquals("leaving Silly Mirrors restores normal thumbnails", false, highResEvents.lastOrNull())
    }

    @Test fun hoveringAndTappingControlsCyclesEffectsAndCategories() {
        val h = Harness(Difficulty.ALL_STAR, gameId = "mirror")
        val game = h.engine.game as MirrorGame
        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        assertEquals(MirrorGame.Effect.GIANT_HEAD, game.activeEffect)

        // Hover Next > button to advance to Pinch Face.
        val nb = game.nextBox()
        h.explorer.script = { point((nb[0] + nb[2]) / 2f, (nb[1] + nb[3]) / 2f, h.aspect) }
        h.runUntil(3f) { game.activeEffect == MirrorGame.Effect.PINCH_FACE }
        assertTrue("switching mirrors plays BOING", Sfx.BOING in h.sound.played)

        // Tap < Prev button to return to Giant Head.
        h.explorer.script = { handsDown() }
        val pb = game.prevBox()
        h.engine.touches.onDown((pb[0] + pb[2]) / 2f, (pb[1] + pb[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertEquals(MirrorGame.Effect.GIANT_HEAD, game.activeEffect)

        // Tap Mode pill to jump to Time Warp category.
        val cb = game.categoryBox()
        h.engine.touches.onDown((cb[0] + cb[2]) / 2f, (cb[1] + cb[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertEquals(MirrorGame.Category.TIME_WARP, game.activeEffect.category)

        // Tap Random! pill to jump to a different effect.
        val before = game.activeEffect
        val rb = game.shuffleBox()
        h.engine.touches.onDown((rb[0] + rb[2]) / 2f, (rb[1] + rb[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertNotEquals(before, game.activeEffect)
    }

    @Test fun timeWarpScansSweepAllFiveDirectionsAndFreezeWithShutter() {
        val h = Harness(Difficulty.PRO, gameId = "mirror")
        h.settings.of("mirror").mode = MirrorGame.Category.TIME_WARP.id
        h.explorer.renderCameraImage = true
        val game = h.engine.game as MirrorGame
        h.explorer.script = { t ->
            if (game.phase == CameraGame.Phase.PLAYING) {
                shiftX = kotlin.math.sin(t * 2f) * 0.14f
                handsDown()
            } else handsUp()
        }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }

        val scans = MirrorGame.Effect.entries.filter { it.category == MirrorGame.Category.TIME_WARP }
        assertEquals(5, scans.size)

        for (scan in scans) {
            game.selectEffect(scan, playSound = false)
            assertEquals(MirrorGame.ScanState.SCANNING, game.scanState)
            h.sound.clear()
            val snapsBefore = game.snapsTaken
            h.runUntil(6f) { game.scanState == MirrorGame.ScanState.FROZEN }
            assertEquals("${scan.title} reached 100%", 1f, game.scanProgress, 1e-3f)
            assertEquals("${scan.title} incremented snaps", snapsBefore + 1, game.snapsTaken)
            assertTrue("${scan.title} played SHUTTER", Sfx.SHUTTER in h.sound.played)
        }
    }

    @Test fun manualFreezeSnapAndLiveToggleWorks() {
        val h = Harness(Difficulty.ROOKIE, gameId = "mirror")
        h.explorer.renderCameraImage = true
        val game = h.engine.game as MirrorGame
        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        assertFalse(game.manualFreeze)

        val ab = game.actionBox()
        h.engine.touches.onDown((ab[0] + ab[2]) / 2f, (ab[1] + ab[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertTrue("Freeze button should freeze snapshot", game.manualFreeze)
        assertEquals(1, game.snapsTaken)
        assertTrue(Sfx.SHUTTER in h.sound.played)

        // Tap Live! to unfreeze.
        h.engine.touches.onDown((ab[0] + ab[2]) / 2f, (ab[1] + ab[3]) / 2f)
        h.engine.touches.onUp()
        h.engine.touches.onTap()
        h.step(3)
        assertFalse("Live! button should unfreeze", game.manualFreeze)
    }

    @Test fun allTwentySevenEffectsRunAndDrawCleanly() {
        val h = Harness(Difficulty.ALL_STAR, gameId = "mirror")
        h.explorer.renderCameraImage = true
        val game = h.engine.game as MirrorGame
        h.explorer.script = { if (game.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }

        assertEquals(27, MirrorGame.Effect.entries.size)
        for (eff in MirrorGame.Effect.entries) {
            game.selectEffect(eff, playSound = false)
            h.runSeconds(0.25f)
        }
        assertEquals(27, game.triedEffects.size)
        assertTrue("exploring effects should award discovery score", game.score >= 27 * 25)
    }

    @Test fun shutterAndBoingSfxSynthesizeCleanAudio() {
        val mixer = SoundMixer()
        mixer.play(Sfx.SHUTTER, 0.8f)
        mixer.play(Sfx.BOING, 0.6f)
        val l = FloatArray(2048)
        val r = FloatArray(2048)
        mixer.render(l, r, l.size)
        val peak = l.maxOf { kotlin.math.abs(it) }
        assertTrue("SHUTTER/BOING should produce audible waveform", peak > 0.05f)
        assertTrue("soft-clipped within -1..1", peak <= 1f)
    }
}
