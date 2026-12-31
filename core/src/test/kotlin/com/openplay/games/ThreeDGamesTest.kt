package com.openplay.games

import com.openplay.audio.AudioBeatSource
import com.openplay.audio.AudioBeatState
import com.openplay.engine.Difficulty
import com.openplay.games.goalie.SuperGoalieGame
import com.openplay.games.knight.DragonKnightGame
import com.openplay.games.racer.TurboKartGame
import com.openplay.games.saber.BeatSlasherGame
import com.openplay.testing.Harness
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Automated bot playtests for all four 3D AAA motion games:
 *  - Neon Beat Slasher (3D rhythm sabers + live Spotify BPM tracking)
 *  - Turbo Kart Racer (3D highway steering, coins, boost pads & nitro)
 *  - Super Goalie 3D (3D stadium penalty defense & fireball saves)
 *  - Dragon Knight 3D (3D sword slashing + Aegis Shield fireball reflection vs Dragon Boss)
 */
class ThreeDGamesTest {

    @Test fun beatSlasherSlashesCubesAndLocksOntoSpotifyBpm() {
        val h = Harness(Difficulty.ROOKIE, gameId = "saber")
        h.settings.of("saber").mode = BeatSlasherGame.Track.CUSTOM.id
        val game = h.engine.game as BeatSlasherGame

        val beatPeriodNs = (60.0 / 132.0 * 1e9).toLong()
        h.audioBeatSource = AudioBeatSource { now ->
            val cnt = (now / beatPeriodNs).toInt()
            val ph = ((now % beatPeriodNs).toFloat() / beatPeriodNs).coerceIn(0f, 1f)
            AudioBeatState(
                listening = true, signalActive = true, bpm = 132f, confidence = 0.9f,
                beatPulse = (1f - ph * 3f).coerceIn(0f, 1f), beatCount = cnt,
                level = 0.85f, bass = 0.9f, midLow = 0.65f, midHigh = 0.72f, treble = 0.6f,
            )
        }

        // Energetic dual-saber slashing bot!
        h.explorer.script = { t ->
            if (game.phase != CameraGame.Phase.PLAYING) {
                handsUp()
            } else {
                val sw = sin(t * 14f)
                left = (0.34f + sw * 0.14f) to (0.58f + sin(t * 11f) * 0.24f)
                right = (0.66f - sw * 0.14f) to (0.58f - sin(t * 11f) * 0.24f)
            }
        }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runSeconds(12f)

        println("Beat Slasher: slashed=${game.slashed}, score=${game.score}, liveBpm=${game.liveBpm}")
        assertTrue("Beat Slasher My Music should lock live BPM", game.liveBeatLocked)
        assertTrue("liveBpm should converge toward 132 (got ${game.liveBpm})", game.liveBpm > 125f)
        assertTrue("dual saber bot should slash cubes (got ${game.slashed})", game.slashed >= 2)
        assertTrue("score should increase", game.score > 0)
    }

    @Test fun turboKartSteersCollectsCoinsAndFiresNitroBoost() {
        val h = Harness(Difficulty.ROOKIE, gameId = "racer")
        val game = h.engine.game as TurboKartGame

        // Bot steers toward the nearest upcoming coin or boost pad and raises hands when Nitro is ready!
        h.explorer.script = { _ ->
            if (game.phase != CameraGame.Phase.PLAYING) {
                handsUp()
            } else {
                val target = game.props
                    .filter { !it.resolved && (it.kind == TurboKartGame.PropKind.COIN || it.kind == TurboKartGame.PropKind.BOOST_PAD) && it.z > TurboKartGame.PLAYER_Z }
                    .minByOrNull { it.z }
                val desiredU = target?.roadU ?: 0f
                val err = (desiredU - game.playerU).coerceIn(-1f, 1f)
                shiftX = err * 0.14f
                if (game.nitroCharge >= 0.6f && game.boostTime <= 0f) {
                    handsUp()
                } else {
                    // Tilt hands like a steering wheel!
                    left = (0.38f + shiftX) to (0.64f + err * 0.12f)
                    right = (0.62f + shiftX) to (0.64f - err * 0.12f)
                }
            }
        }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        var sawBoost = false
        repeat(18 * 30) {
            h.step(1)
            if (game.boostTime > 0f) sawBoost = true
        }

        println("Turbo Kart: dist=${game.distanceMeters.toInt()}m, coins=${game.coins}, passes=${game.passes}, score=${game.score}")
        assertTrue("kart should travel far down the highway", game.distanceMeters > 300f)
        assertTrue("kart should collect coins (got ${game.coins})", game.coins >= 3)
        assertTrue("kart should trigger Nitro or Boost pad", sawBoost)
        assertTrue("score should increase", game.score >= 150)
    }

    @Test fun superGoalieBlocksIncomingShotsAndCompletesShootout() {
        val h = Harness(Difficulty.ROOKIE, gameId = "goalie")
        val game = h.engine.game as SuperGoalieGame

        // Responsive goalie bot tracking the incoming ball across the goal mouth!
        h.explorer.script = { _ ->
            if (game.phase != CameraGame.Phase.PLAYING) {
                handsUp()
            } else {
                val tx = (0.5f + game.ballPos.x * 0.16f).coerceIn(0.18f, 0.82f)
                val ty = (0.18f + (game.ballPos.y / 2.2f) * 0.68f).coerceIn(0.16f, 0.86f)
                shiftX = (tx - 0.5f).coerceIn(-0.24f, 0.24f)
                left = (tx - 0.05f).coerceIn(0.08f, 0.92f) to ty
                right = (tx + 0.05f).coerceIn(0.08f, 0.92f) to ty
            }
        }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(40f) { game.phase == CameraGame.Phase.OVER }

        println("Super Goalie: saves=${game.saves}/${game.kicksFaced}, goals=${game.goalsAllowed}, score=${game.score}")
        assertEquals(SuperGoalieGame.SHOOTOUT_KICKS, game.kicksFaced)
        assertTrue("goalie bot should make multiple saves (got ${game.saves})", game.saves >= 3)
        assertTrue("saves should award score", game.score >= 300)
    }

    @Test fun dragonKnightSlashesGoblinsAndReflectsDragonFireballs() {
        val h = Harness(Difficulty.ROOKIE, gameId = "knight")
        h.settings.of("knight").mode = DragonKnightGame.Mode.BOSS.id
        val game = h.engine.game as DragonKnightGame

        // Knight bot: raises LEFT arm for Aegis Shield whenever a fireball approaches, swings RIGHT arm to slash goblins!
        h.explorer.script = { t ->
            if (game.phase != CameraGame.Phase.PLAYING) {
                handsUp()
            } else {
                val hasFireball = game.threats.any { it.kind == DragonKnightGame.ThreatKind.FIREBALL && it.z < 9f }
                left = 0.40f to (if (hasFireball) 0.72f else 0.36f)
                right = (0.62f + sin(t * 13f) * 0.22f) to (0.58f + sin(t * 9f) * 0.20f)
            }
        }
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runSeconds(22f)

        println("Dragon Knight: goblins=${game.goblinsSlashed}, fireballs=${game.fireballsBlocked}, dragonHp=${game.dragonHp}/${game.dragonMaxHp}, score=${game.score}")
        assertTrue("knight should slash goblins or block fireballs", game.goblinsSlashed + game.fireballsBlocked >= 2)
        assertTrue("reflecting fireballs should damage Dragon Boss or score points", game.score >= 200)
    }

    @Test fun bundledHighBpmSoundtrackAssetsAndHooksAreValid() {
        val home = Harness(gameId = null)
        val assetPaths = buildList {
            BeatSlasherGame.Track.entries.mapNotNullTo(this) { it.assetPath }
            com.openplay.games.dance.DanceGame.Song.entries.mapNotNullTo(this) { it.assetPath }
            TurboKartGame.Circuit.entries.mapTo(this) { it.musicAsset }
            home.engine.games.mapNotNullTo(this) { it.backgroundMusicAsset }
        }
        assertEquals("expected 29 bundled studio tracks across all 12 games", 29, assetPaths.size)
        val assetsRoot = java.io.File("../app/src/main/assets")
        for (rel in assetPaths) {
            val f = java.io.File(assetsRoot, rel)
            assertTrue("missing music asset $rel", f.exists() && f.length() > 100_000L)
            val hdr = ByteArray(4)
            f.inputStream().use { it.read(hdr) }
            assertEquals("OggS", String(hdr))
        }

        // Verify all 12 games fire onMusicTrack(path, true) on play and (null, false) on exit Home!
        for ((gameId, expectedAsset) in listOf(
            "saber" to "music/saber_cyber.ogg",
            "dance" to "music/dance_disco.ogg",
            "racer" to "music/racer_coast.ogg",
            "bubbles" to "music/bubbles_pop.ogg",
            "fruit" to "music/fruit_pop.ogg",
            "hoops" to "music/hoops_pop.ogg",
            "baseball" to "music/baseball_pop.ogg",
            "golf" to "music/golf_pop.ogg",
            "temple" to "music/temple_pop.ogg",
            "mirror" to "music/mirror_pop.ogg",
            "goalie" to "music/goalie_pop.ogg",
            "knight" to "music/knight_pop.ogg",
        )) {
            val h = Harness(Difficulty.ROOKIE, gameId = gameId)
            val events = ArrayList<Pair<String?, Boolean>>()
            h.settings.hasBundledMusic = true
            h.settings.onMusicTrack = { path, playing -> events += path to playing }
            val g = h.engine.game
            h.explorer.script = { handsUp() }
            h.runUntil(10f) { g.phase == CameraGame.Phase.PLAYING }
            assertTrue("$gameId should trigger bundled track $expectedAsset", events.any { it.first == expectedAsset && it.second })
            h.engine.goHome()
            assertTrue("$gameId should stop bundled track on Home exit", events.lastOrNull()?.second == false)
        }

        // Verify Dance Party! hands-free start-screen paging reaches kids nursery-rhyme tracks and triggers their OGG.
        val dh = Harness(Difficulty.ROOKIE, gameId = "dance")
        val danceEvents = ArrayList<Pair<String?, Boolean>>()
        dh.settings.hasBundledMusic = true
        dh.settings.onMusicTrack = { path, playing -> danceEvents += path to playing }
        val dance = dh.engine.game as com.openplay.games.dance.DanceGame
        assertEquals(4, dance.modePageCount)
        assertEquals(0, dance.currentModePage)
        dh.explorer.script = { handsDown() }
        dh.runSeconds(0.8f)

        val nextBox = dance.modePageNextBox()
        dh.engine.touches.onDown((nextBox[0] + nextBox[2]) / 2f, (nextBox[1] + nextBox[3]) / 2f)
        dh.engine.touches.onUp()
        dh.engine.touches.onTap()
        dh.step(3)
        assertEquals(1, dance.currentModePage)

        // Tap slot 0 on page 2 -> Twinkle Trap!
        val firstKidsBox = dance.modeBox(0)
        dh.engine.touches.onDown((firstKidsBox[0] + firstKidsBox[2]) / 2f, (firstKidsBox[1] + firstKidsBox[3]) / 2f)
        dh.engine.touches.onUp()
        dh.engine.touches.onTap()
        dh.step(3)
        assertEquals(com.openplay.games.dance.DanceGame.Song.KIDS_TWINKLE, dance.song)

        dh.explorer.script = { handsUp() }
        dh.runUntil(10f) { dance.phase == CameraGame.Phase.PLAYING }
        assertTrue(
            "Dance Party kids track should trigger music/kids_twinkle_trap.ogg",
            danceEvents.any { it.first == "music/kids_twinkle_trap.ogg" && it.second },
        )
    }
}
