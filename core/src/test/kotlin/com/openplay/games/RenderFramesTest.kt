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
}
