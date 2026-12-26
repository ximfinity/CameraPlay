package com.openplay.games

import com.openplay.engine.Difficulty
import com.openplay.games.baseball.BaseballGame
import com.openplay.testing.Harness
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Records GL command logs of key moments for tools/render/replay.js to turn into screenshots.
 * Runs only with -Drender.out=/abs/dir (see .github/workflows/build.yml).
 */
class RenderFramesTest {

    private val out = System.getProperty("render.out")

    @Test fun recordFrames() {
        assumeTrue("set -Drender.out to record frames", out != null)
        val h = Harness(Difficulty.ROOKIE)
        val game = h.engine.game as BaseballGame
        h.bot.raiseHandsToStart = false
        h.bot.standScale = 1.7f
        h.runSeconds(1.5f)
        h.capture("00_title_too_close")
        h.bot.standScale = 1f
        h.runSeconds(1.5f)
        h.capture("01_title")
        h.bot.raiseHandsToStart = true
        h.runUntil(5f) { game.phase == CameraGame.Phase.COUNTDOWN }
        h.runSeconds(1.2f)
        h.capture("02_countdown")
        h.bot.standOffsetX = 0.32f
        h.runSeconds(1.0f)
        h.capture("02b_off_to_the_side")
        h.bot.standOffsetX = 0f
        h.runUntil(10f) { game.pitchState == BaseballGame.PitchState.WINDUP }
        h.runSeconds(0.7f)
        h.capture("03_windup")
        h.runUntil(5f) { game.pitchState == BaseballGame.PitchState.PITCHED }
        val p = game.pitch!!
        h.runSeconds(p.timeToPlate * 0.55f)
        h.capture("04_pitch_incoming")
        h.runSeconds(p.timeToPlate * 0.4f)
        h.capture("05_swing")
        h.runUntil(3f) { game.pitchState == BaseballGame.PitchState.IN_PLAY }
        h.runSeconds(0.5f)
        h.capture("06_ball_in_flight")
        h.runSeconds(1.2f)
        h.capture("07_ball_deep")
        h.runUntil(8f) { game.pitchState == BaseballGame.PitchState.RESULT }
        h.capture("08_result")
        h.runUntil(150f) { game.phase == CameraGame.Phase.OVER }
        h.bot.raiseHandsToStart = false
        h.runSeconds(3f)
        h.capture("09_game_over")
        h.gl.write(File(out, "rookie.json"), h.width, h.height)
    }

    /** Steps until [condition] holds or [maxSeconds] pass; true if it held. */
    private fun Harness.reach(maxSeconds: Float, condition: () -> Boolean): Boolean {
        var n = 0
        while (!condition()) {
            step()
            if (++n > maxSeconds * 60f) return false
        }
        return true
    }

    /** Two players on All-Star: the scoreboard with a count and runners, a catch, the switch and the winner. */
    @Test fun recordTwoPlayerFrames() {
        assumeTrue("set -Drender.out to record frames", out != null)
        val h = Harness(Difficulty.ALL_STAR)
        h.settings.of("baseball").players = 2
        h.bot.aimAtPitch = true
        h.bot.jitter = 0.1f
        val game = h.engine.game as BaseballGame
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        if (h.reach(240f) { game.pitchState == BaseballGame.PitchState.PITCHED && game.rules.bases.any { it } && (game.rules.balls + game.rules.strikes) > 0 }) {
            h.runSeconds(0.3f)
            h.capture("10_runners_and_count")
        }
        if (h.reach(240f) { game.plan?.result == com.openplay.games.baseball.Fielding.Result.CATCH && game.pitchState == BaseballGame.PitchState.IN_PLAY }) {
            val t = game.plan!!.time
            h.reach(8f) { (game.batted?.time ?: 0f) > t - 0.25f }
            h.capture("11_fielder_catch")
        }
        if (h.reach(400f) { game.pitchState == BaseballGame.PitchState.SWITCH }) {
            h.runSeconds(2f)
            h.capture("12_player_two_up")
        }
        if (h.reach(600f) { game.phase == CameraGame.Phase.OVER }) {
            h.bot.raiseHandsToStart = false
            h.runSeconds(3f)
            h.capture("13_two_player_winner")
        }
        h.gl.write(File(out, "two_players.json"), h.width, h.height)
    }

    /** The home screen, every Temple Quest challenge, and Bubble Pop. */
    @Test fun recordNewGames() {
        assumeTrue("set -Drender.out to record frames", out != null)
        val h = Harness(gameId = null)
        val i = h.engine.games.indexOfFirst { it.id == "temple" }
        val b = h.engine.home.tileBox(i)
        h.explorer.script = { handsDown() }
        h.runSeconds(1f)
        h.explorer.script = { point((b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f, h.aspect) }
        h.runSeconds(1.2f)
        h.capture("20_home_choosing")
        h.runUntil(5f) { !h.engine.atHome }
        val game = h.engine.game as com.openplay.games.temple.TempleGame
        h.explorer.script = { handsDown() }
        h.runSeconds(1.5f)
        h.capture("21_temple_title")
        com.openplay.testing.playTemple(h, game)
        h.runUntil(10f) { game.phase == CameraGame.Phase.PLAYING }
        h.runUntil(20f) { game.stageState == com.openplay.games.temple.TempleGame.StageState.ACTIVE }
        h.runUntil(30f) { game.raft > 0.45f }
        h.capture("22_temple_river")
        h.runUntil(60f) { game.stage == com.openplay.games.temple.TempleGame.Stage.CLIMB && game.climbed >= 3 }
        h.runSeconds(0.2f)
        h.capture("23_temple_climb")
        h.runUntil(60f) { game.stage == com.openplay.games.temple.TempleGame.Stage.RUN && game.obstacles.any { it.d < 0.35f && !it.resolved } }
        h.capture("24_temple_boulders")
        h.runUntil(90f) { game.stage == com.openplay.games.temple.TempleGame.Stage.IDOL && game.nextPiece >= 2 && game.held != null }
        h.runSeconds(0.3f)
        h.capture("25_temple_monkey_build")
        h.runUntil(90f) { game.nextPiece >= 5 }
        h.runSeconds(2.5f)
        h.capture("26_temple_door_opens")
        h.gl.write(File(out, "temple.json"), h.width, h.height)

        val hb = Harness(gameId = "bubbles")
        val bubbles = hb.engine.game as com.openplay.games.bubbles.BubbleGame
        hb.explorer.script = { if (bubbles.phase == CameraGame.Phase.PLAYING) { left = 0.3f to 0.7f; right = 0.75f to 0.55f } else handsUp() }
        hb.runUntil(10f) { bubbles.phase == CameraGame.Phase.PLAYING }
        hb.runSeconds(8f)
        hb.capture("27_bubble_pop")
        hb.gl.write(File(out, "bubbles.json"), hb.width, hb.height)
    }

    /** Hoop Shot, Fruit Chop and Mini Golf. */
    @Test fun recordMoreGames() {
        assumeTrue("set -Drender.out to record frames", out != null)
        val hh = Harness(com.openplay.engine.Difficulty.ALL_STAR, gameId = "hoops")
        val hoops = hh.engine.game as com.openplay.games.hoops.HoopsGame
        com.openplay.testing.playHoops(hh, hoops)
        hh.runSeconds(1.5f)
        hh.capture("30_hoops_title")
        hh.runUntil(10f) { hoops.phase == CameraGame.Phase.PLAYING }
        hh.runUntil(30f) { hoops.made >= 2 && hoops.shot?.let { it.t in 0.45f..0.55f } == true }
        hh.capture("31_hoops_shot")
        hh.runUntil(30f) { hoops.shot?.let { it.t in 1.05f..1.15f && it.result == com.openplay.games.hoops.HoopsGame.Result.SWISH || it.t in 1.05f..1.15f && it.result == com.openplay.games.hoops.HoopsGame.Result.IN } == true }
        hh.capture("32_hoops_basket")
        hh.gl.write(File(out, "hoops.json"), hh.width, hh.height)

        val hf = Harness(gameId = "fruit")
        val fruit = hf.engine.game as com.openplay.games.fruit.FruitGame
        com.openplay.testing.playFruit(hf, fruit)
        hf.runUntil(10f) { fruit.phase == CameraGame.Phase.PLAYING }
        hf.runSeconds(12f)
        hf.runUntil(30f) { fruit.fruits.count { it.y > 0.25f && !it.chopped } >= 2 }
        hf.capture("33_fruit_chop")
        hf.gl.write(File(out, "fruit.json"), hf.width, hf.height)

        val hg = Harness(gameId = "golf")
        val golf = hg.engine.game as com.openplay.games.golf.GolfGame
        com.openplay.testing.playGolf(hg, golf)
        hg.runUntil(10f) { golf.phase == CameraGame.Phase.PLAYING }
        hg.runUntil(60f) { golf.holeIndex == 2 && golf.state == com.openplay.games.golf.GolfGame.State.AIMING && golf.backswing > 0.25f }
        hg.capture("34_golf_backswing")
        hg.runUntil(60f) { golf.state == com.openplay.games.golf.GolfGame.State.ROLLING }
        hg.runSeconds(0.5f)
        hg.capture("35_golf_rolling")
        hg.gl.write(File(out, "golf.json"), hg.width, hg.height)

        // Dance Party! title (with best position card), gameplay (Coach + Player), Spotify live beat gauges, and exit gesture overlay.
        val hd = Harness(com.openplay.engine.Difficulty.ALL_STAR, gameId = "dance")
        val dance = hd.engine.game as com.openplay.games.dance.DanceGame
        hd.explorer.script = { handsDown() }
        hd.runSeconds(1.5f)
        hd.capture("36_dance_title")
        com.openplay.testing.playDance(hd, dance)
        hd.runUntil(10f) { dance.phase == CameraGame.Phase.PLAYING }
        hd.runUntil(30f) { dance.moveIndex >= 1 && dance.moveFill > 0.55f }
        hd.capture("37_dance_playing")
        hd.explorer.script = { armsCrossed() }
        hd.runSeconds(1.1f)
        hd.capture("39_exit_gesture")
        hd.gl.write(File(out, "dance.json"), hd.width, hd.height)

        // Dance Party! My Music / Spotify mode with live 128 BPM tempo lock and bouncing VU/beat gauges!
        val hs = Harness(com.openplay.engine.Difficulty.ALL_STAR, gameId = "dance")
        hs.settings.of("dance").mode = com.openplay.games.dance.DanceGame.Song.CUSTOM.id
        val sBeatNs = (60.0 / 128.0 * 1e9).toLong()
        hs.audioBeatSource = com.openplay.audio.AudioBeatSource { now ->
            val cnt = (now / sBeatNs).toInt()
            val ph = ((now % sBeatNs).toFloat() / sBeatNs).coerceIn(0f, 1f)
            com.openplay.audio.AudioBeatState(
                listening = true, signalActive = true, bpm = 128f, confidence = 0.92f,
                beatPulse = (1f - ph * 3.2f).coerceIn(0f, 1f), beatCount = cnt,
                level = 0.85f, bass = 0.88f, midLow = 0.72f, midHigh = 0.80f, treble = 0.68f,
            )
        }
        val danceSpot = hs.engine.game as com.openplay.games.dance.DanceGame
        com.openplay.testing.playDance(hs, danceSpot)
        hs.runUntil(10f) { danceSpot.phase == CameraGame.Phase.PLAYING }
        hs.runSeconds(3.2f)
        hs.capture("38_dance_spotify_live")
        hs.gl.write(File(out, "dance_spotify.json"), hs.width, hs.height)

        // Baseball HR Derby mode gameplay HUD.
        val derby = Harness(Difficulty.ALL_STAR, gameId = "baseball")
        derby.settings.of("baseball").mode = BaseballGame.Mode.DERBY.id
        derby.bot.aimAtPitch = true
        derby.bot.jitter = 0.02f
        val dGame = derby.engine.game as BaseballGame
        derby.runUntil(10f) { dGame.phase == CameraGame.Phase.PLAYING }
        derby.runUntil(40f) { dGame.homeRuns >= 1 && dGame.pitchState == BaseballGame.PitchState.PITCHED }
        derby.runSeconds(0.25f)
        derby.capture("40_baseball_derby")
        derby.gl.write(File(out, "derby.json"), derby.width, derby.height)

        // Silly Mirrors & Cameras: title screen, Giant Head, Diagonal Time-Warp Scan, Emoji Face, and Quad Clone!
        val hm = Harness(Difficulty.ALL_STAR, gameId = "mirror")
        hm.explorer.renderCameraImage = true
        val mirror = hm.engine.game as com.openplay.games.mirror.MirrorGame
        hm.explorer.script = { handsDown() }
        hm.runSeconds(1.5f)
        hm.capture("41_mirror_title")
        hm.explorer.script = { if (mirror.phase == CameraGame.Phase.PLAYING) handsDown() else handsUp() }
        hm.runUntil(10f) { mirror.phase == CameraGame.Phase.PLAYING }
        hm.runSeconds(0.5f)
        hm.capture("42_mirror_giant_head")
        mirror.selectEffect(com.openplay.games.mirror.MirrorGame.Effect.SCAN_DIAG_DR, playSound = false)
        hm.explorer.script = { t -> shiftX = kotlin.math.sin(t * 2.2f) * 0.16f; handsDown() }
        hm.runSeconds(2.4f)
        hm.capture("43_mirror_time_warp")
        hm.explorer.script = { shiftX = 0f; handsDown() }
        mirror.selectEffect(com.openplay.games.mirror.MirrorGame.Effect.EMOJI_LAUGH, playSound = false)
        hm.runSeconds(0.4f)
        hm.capture("44_mirror_emoji_laugh")
        mirror.selectEffect(com.openplay.games.mirror.MirrorGame.Effect.EMOJI_CROWN_CAT, playSound = false)
        hm.runSeconds(0.4f)
        hm.capture("45_mirror_royal_kitty")
        mirror.selectEffect(com.openplay.games.mirror.MirrorGame.Effect.QUAD_CLONE, playSound = false)
        hm.runSeconds(0.4f)
        hm.capture("46_mirror_quad_clone")
        hm.gl.write(File(out, "mirror.json"), hm.width, hm.height)

        // The 4 new AAA 3D motion games: Beat Slasher, Turbo Kart, Super Goalie, and Dragon Knight!
        val hSaber = Harness(Difficulty.ALL_STAR, gameId = "saber")
        val saber = hSaber.engine.game as com.openplay.games.saber.BeatSlasherGame
        hSaber.explorer.script = { t ->
            if (saber.phase != CameraGame.Phase.PLAYING) handsUp()
            else {
                left = (0.36f + kotlin.math.sin(t * 9f) * 0.10f) to (0.58f + kotlin.math.sin(t * 7f) * 0.14f)
                right = (0.64f - kotlin.math.sin(t * 9f) * 0.10f) to (0.58f - kotlin.math.sin(t * 7f) * 0.14f)
            }
        }
        hSaber.runUntil(10f) { saber.phase == CameraGame.Phase.PLAYING }
        // Wait until at least one glowing directional cube is mid-tunnel right in front of the sabers!
        hSaber.runUntil(6f) {
            saber.notes.any {
                !it.resolved &&
                    (it.kind == com.openplay.games.saber.BeatSlasherGame.NoteKind.LEFT_CYAN ||
                        it.kind == com.openplay.games.saber.BeatSlasherGame.NoteKind.RIGHT_MAGENTA) &&
                    it.z in 3.8f..6.8f
            }
        }
        hSaber.capture("47_saber_playing")
        hSaber.gl.write(File(out, "saber.json"), hSaber.width, hSaber.height)

        val hRacer = Harness(Difficulty.ALL_STAR, gameId = "racer")
        val racer = hRacer.engine.game as com.openplay.games.racer.TurboKartGame
        hRacer.explorer.script = {
            if (racer.phase == CameraGame.Phase.PLAYING) {
                left = 0.38f to 0.68f; right = 0.62f to 0.58f
            } else handsUp()
        }
        hRacer.runUntil(10f) { racer.phase == CameraGame.Phase.PLAYING }
        hRacer.runSeconds(2.6f)
        hRacer.capture("48_racer_coast")
        hRacer.gl.write(File(out, "racer.json"), hRacer.width, hRacer.height)

        val hTokyo = Harness(Difficulty.ALL_STAR, gameId = "racer")
        hTokyo.settings.of("racer").mode = com.openplay.games.racer.TurboKartGame.Circuit.TOKYO.id
        val tokyo = hTokyo.engine.game as com.openplay.games.racer.TurboKartGame
        hTokyo.explorer.script = { handsUp() } // Triggers Nitro Boost on Neon Tokyo!
        hTokyo.runUntil(10f) { tokyo.phase == CameraGame.Phase.PLAYING }
        hTokyo.runSeconds(1.8f)
        hTokyo.capture("49_racer_tokyo")
        hTokyo.gl.write(File(out, "racer_tokyo.json"), hTokyo.width, hTokyo.height)

        val hGoalie = Harness(Difficulty.ALL_STAR, gameId = "goalie")
        hGoalie.settings.of("goalie").mode = com.openplay.games.goalie.SuperGoalieGame.Mode.BLITZ.id
        val goalie = hGoalie.engine.game as com.openplay.games.goalie.SuperGoalieGame
        hGoalie.explorer.script = {
            if (goalie.phase == CameraGame.Phase.PLAYING) {
                val tx = (0.5f + goalie.ballPos.x * 0.14f).coerceIn(0.24f, 0.76f)
                val ty = (0.28f + (goalie.ballPos.y / 2.2f) * 0.56f).coerceIn(0.24f, 0.80f)
                left = (tx - 0.14f).coerceIn(0.14f, 0.86f) to ty
                right = (tx + 0.14f).coerceIn(0.14f, 0.86f) to ty
            } else handsUp()
        }
        hGoalie.runUntil(10f) { goalie.phase == CameraGame.Phase.PLAYING }
        hGoalie.runUntil(10f) { goalie.kickState == com.openplay.games.goalie.SuperGoalieGame.KickState.FLYING && goalie.ballPos.z in 3.2f..5.8f }
        hGoalie.capture("50_goalie_save")
        hGoalie.gl.write(File(out, "goalie.json"), hGoalie.width, hGoalie.height)

        val hKnight = Harness(Difficulty.ALL_STAR, gameId = "knight")
        hKnight.settings.of("knight").mode = com.openplay.games.knight.DragonKnightGame.Mode.BOSS.id
        val knight = hKnight.engine.game as com.openplay.games.knight.DragonKnightGame
        hKnight.explorer.script = { t ->
            if (knight.phase != CameraGame.Phase.PLAYING) handsUp()
            else {
                left = 0.34f to 0.72f
                right = (0.68f + kotlin.math.sin(t * 6f) * 0.08f) to (0.52f + kotlin.math.cos(t * 5f) * 0.06f)
            }
        }
        hKnight.runUntil(10f) { knight.phase == CameraGame.Phase.PLAYING }
        hKnight.runUntil(6f) { knight.threats.any { it.kind == com.openplay.games.knight.DragonKnightGame.ThreatKind.GOBLIN && it.z in 5.5f..8.5f } }
        hKnight.capture("51_knight_dragon")
        hKnight.gl.write(File(out, "knight.json"), hKnight.width, hKnight.height)

        // The home screen with all twelve games in a balanced 4x3 grid.
        val home = Harness(gameId = null)
        val i = home.engine.games.indexOfFirst { it.id == "saber" }
        val b = home.engine.home.tileBox(i)
        home.explorer.script = { handsDown() }
        home.runSeconds(1f)
        home.explorer.script = { point((b[0] + b[2]) / 2f, (b[1] + b[3]) / 2f, home.aspect) }
        home.runSeconds(1.0f)
        home.capture("28_home_six_games")
        home.gl.write(File(out, "home.json"), home.width, home.height)
    }
}
