package com.openplay.games

import com.openplay.engine.Difficulty
import com.openplay.games.baseball.BaseballConfig
import com.openplay.games.baseball.HitJudge
import com.openplay.games.baseball.Pitch
import com.openplay.pose.HandSample
import com.openplay.pose.SwingDetector
import com.openplay.three.Camera3D
import com.openplay.three.Vec3
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwingTest {

    private val scale = 0.26f
    private fun sample(t: Float, x: Float, y: Float = 0.31f, dx: Float = -1f) =
        HandSample.toward((t * 1e9f).toLong(), x, y, dx, 0f, scale)

    @Test fun standingStillIsNotASwing() {
        val d = SwingDetector()
        for (i in 0..60) assertNull(d.add(sample(i / 30f, 0.9f + (i % 2) * 0.002f)))
        assertNull(d.current)
    }

    @Test fun aFastSweepIsOneSwing() {
        val d = SwingDetector()
        var started = 0
        // Hands cross 1.5 torsos in 0.25 s at 30 Hz, then stop.
        for (i in 0..30) {
            val t = i / 30f
            val x = if (t < 0.3f) 1.0f else if (t < 0.55f) 1.0f - (t - 0.3f) / 0.25f * 0.4f else 0.6f
            if (d.add(sample(t, x)) != null) started++
        }
        assertEquals(1, started)
        assertNull("swing should have ended", d.current)
    }

    @Test fun aTrackingDropoutIsNotASwing() {
        val d = SwingDetector()
        assertNull(d.add(sample(0f, 1.2f)))
        assertNull(d.add(sample(0.5f, 0.3f))) // half a second later, far away
        assertNull(d.current)
    }

    private fun camera(): Camera3D = Camera3D().apply {
        aspect = 16f / 9f
        position.set(0f, 1.25f, -3f); target.set(0f, 1.05f, 14f); fovDegrees = 46f
        update()
    }

    /** Runs a level right-to-left sweep timed so the hands pass [crossX] at plate time + [offset]. */
    private fun swingAt(pitch: Pitch, config: BaseballConfig, offset: Float, handY: Float, crossX: Float = 16f / 9f / 2f) =
        run {
            val d = SwingDetector()
            val cam = camera()
            val rng = Random(1)
            var contact: com.openplay.games.baseball.Contact? = null
            val tCross = pitch.timeToPlate + offset
            var prev: HandSample? = null
            var judged = false
            var i = 0
            while (i < 60) {
                val t = i / 30f
                // 1.6 screen-units/s ≈ 6 torsos/s, bat pointing back along the swing.
                val x = crossX + (tCross - t) * 1.6f
                val s = HandSample.toward((t * 1e9f).toLong(), x.coerceIn(crossX - 0.5f, crossX + 0.5f), handY, -1f, 0.1f, scale)
                d.add(s)
                val sw = d.current
                // Judge the sample where the hands cross, as the game does for a swing in progress.
                if (prev != null && sw != null && !judged && t >= tCross) {
                    judged = true
                    contact = HitJudge.judge(pitch, 0L, sw, prev, s, cam, config, rng)
                }
                prev = s
                i++
            }
            contact
        }

    private val pitch = Pitch(Vec3(-0.25f, 1.55f, 13.2f), Vec3(0f, 0.75f, 0f), 10f)

    @Test fun rookieConnectsOnTimingAlone() {
        val rookie = BaseballConfig.of(Difficulty.ROOKIE)
        assertNotNull(swingAt(pitch, rookie, 0f, handY = 0.9f)) // bat nowhere near the ball: still a hit
        assertNull(swingAt(pitch, rookie, -0.5f, handY = 0.31f)) // far too early
    }

    @Test fun allStarNeedsTheBatOnTheBall() {
        val allStar = BaseballConfig.of(Difficulty.ALL_STAR)
        val cam = camera()
        val proj = FloatArray(4)
        cam.project(pitch.plate, proj)
        assertNotNull(swingAt(pitch, allStar, 0f, handY = proj[1]))
        assertNull(swingAt(pitch, allStar, 0f, handY = proj[1] + 0.4f))
    }

    @Test fun earlyPullsAndLateGoesTheOtherWay() {
        val rookie = BaseballConfig.of(Difficulty.ROOKIE)
        val early = (0 until 8).map { swingAt(pitch, rookie, -0.2f, 0.31f)!!.sprayDegrees }.average()
        val late = (0 until 8).map { swingAt(pitch, rookie, 0.2f, 0.31f)!!.sprayDegrees }.average()
        // Right-to-left sweep = right-handed batter: early goes to left field (negative spray).
        assertTrue("early $early late $late", early < -10 && late > 10)
    }
}
