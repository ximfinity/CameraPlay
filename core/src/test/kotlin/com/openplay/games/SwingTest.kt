package com.openplay.games

import com.openplay.engine.Difficulty
import com.openplay.games.baseball.BaseballConfig
import com.openplay.games.baseball.Contact
import com.openplay.games.baseball.HitJudge
import com.openplay.games.baseball.Pitch
import com.openplay.pose.HandSample
import com.openplay.pose.SwingDetector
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

    /**
     * Runs a level right-to-left sweep timed so the hands cross the middle at plate time +
     * [offset], at hand [level], and judges it the way the game does.
     */
    private fun swingAt(pitch: Pitch, config: BaseballConfig, offset: Float, level: Float = 0.6f, seed: Int = 1): Contact? {
        val d = SwingDetector()
        val rng = Random(seed)
        val center = 16f / 9f / 2f
        val tCross = pitch.timeToPlate + offset
        var prev: HandSample? = null
        for (i in 0 until 90) {
            val t = i / 30f
            // 1.6 screen units/s ≈ 6 torsos/s, right to left.
            val x = (center + (tCross - t) * 1.6f).coerceIn(center - 0.5f, center + 0.5f)
            val s = HandSample.toward((t * 1e9f).toLong(), x, 0.3f, -1f, 0.1f, scale, level)
            val before = d.current
            d.add(s)
            val sw = d.current ?: before
            if (prev != null && sw != null) {
                val k = HitJudge.crossing(prev, s, center)
                if (k >= 0f) {
                    val cross = prev.nanos + ((s.nanos - prev.nanos) * k).toLong()
                    return HitJudge.judge(pitch, 0L, sw, cross, prev.level + (s.level - prev.level) * k, true, config, rng)
                }
            }
            prev = s
        }
        return null
    }

    private val pitch = Pitch(Vec3(-0.25f, 1.55f, 13.2f), Vec3(0f, 0.75f, 0f), 10f)

    @Test fun crossingFindsWhereTheHandsPassTheMiddle() {
        val a = HandSample.toward(0L, 1.0f, 0.3f, -1f, 0f, scale)
        val b = HandSample.toward(1L, 0.8f, 0.3f, -1f, 0f, scale)
        assertEquals(0.5f, HitJudge.crossing(a, b, 0.9f), 1e-4f)
        assertEquals(-1f, HitJudge.crossing(a, b, 0.7f), 0f)
    }

    @Test fun rookieConnectsOnTimingAlone() {
        val rookie = BaseballConfig.of(Difficulty.ROOKIE)
        assertNotNull(swingAt(pitch, rookie, 0f, level = 2f)) // hands way up high: still a hit
        assertNull(swingAt(pitch, rookie, -0.5f)) // far too early
        assertNull(swingAt(pitch, rookie, 0.45f)) // far too late
    }

    @Test fun allStarNeedsTheBatAtTheBallsHeight() {
        val allStar = BaseballConfig.of(Difficulty.ALL_STAR)
        val level = (0.75f - 0.4f) / 0.55f // bat height = 0.75 m, where the pitch crosses
        assertEquals(0.75f, HitJudge.batHeight(level), 1e-4f)
        assertNotNull(swingAt(pitch, allStar, 0f, level))
        assertNull(swingAt(pitch, allStar, 0f, level + 1f)) // swinging way over it
        assertNull(swingAt(pitch, allStar, 0f, level - 1f)) // under it
    }

    @Test fun swingingOverTheBallHitsItOnTheGround() {
        val allStar = BaseballConfig.of(Difficulty.ALL_STAR)
        val level = (0.75f - 0.4f) / 0.55f
        val over = (1..8).map { swingAt(pitch, allStar, 0f, level + 0.35f, it)!!.launchDegrees }.average()
        val under = (1..8).map { swingAt(pitch, allStar, 0f, level - 0.35f, it)!!.launchDegrees }.average()
        assertTrue("over $over under $under", over + 15 < under)
    }

    @Test fun earlyPullsAndLateGoesTheOtherWay() {
        val rookie = BaseballConfig.of(Difficulty.ROOKIE)
        val early = (1..8).map { swingAt(pitch, rookie, -0.2f, seed = it)!!.sprayDegrees }.average()
        val late = (1..8).map { swingAt(pitch, rookie, 0.2f, seed = it)!!.sprayDegrees }.average()
        // A right-handed batter: early goes to left field (negative spray).
        assertTrue("early $early late $late", early < -10 && late > 10)
    }
}
