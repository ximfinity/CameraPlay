package com.openplay.games

import com.openplay.engine.Difficulty
import com.openplay.games.baseball.BaseballConfig
import com.openplay.games.baseball.BaseballRules
import com.openplay.games.baseball.BaseballRules.Kind
import com.openplay.games.baseball.Field
import com.openplay.games.baseball.Fielding
import com.openplay.games.baseball.PitchType
import com.openplay.games.baseball.Pitcher
import com.openplay.three.Vec3
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {

    @Test fun threeStrikesAndYoureOut() {
        val r = BaseballRules(1)
        assertEquals(Kind.STRIKE, r.strike().kind)
        assertEquals(Kind.STRIKE, r.strike().kind)
        val k = r.strike()
        assertEquals(Kind.STRIKEOUT, k.kind)
        assertEquals(1, r.batter.outs)
        assertEquals(0, r.strikes)
    }

    @Test fun aFoulCantBeStrikeThree() {
        val r = BaseballRules(1)
        r.foul(); r.foul()
        assertEquals(2, r.strikes)
        repeat(5) { assertEquals(Kind.FOUL, r.foul().kind) }
        assertEquals(2, r.strikes)
        assertEquals(0, r.batter.outs)
    }

    @Test fun fourBallsIsAWalkThatForcesRunners() {
        val r = BaseballRules(1)
        r.hit(2) // runner on second
        repeat(3) { assertEquals(Kind.BALL, r.ball().kind) }
        assertEquals(Kind.WALK, r.ball().kind)
        assertArrayEquals(booleanArrayOf(true, true, false), r.bases) // second wasn't forced
        repeat(4) { r.ball() }
        assertArrayEquals(booleanArrayOf(true, true, true), r.bases)
        repeat(4) { r.ball() }
        assertEquals(1, r.batter.runs) // bases loaded walk forces a run in
    }

    @Test fun hitsMoveRunnersAndRunsAreWorth500() {
        val r = BaseballRules(1)
        assertEquals(100, r.hit(1).points)
        val d = r.hit(2) // runner from first goes to third
        assertEquals(200, d.points)
        assertArrayEquals(booleanArrayOf(false, true, true), r.bases)
        val hr = r.hit(4)
        assertEquals(3, hr.runs)
        assertEquals(400 + 3 * BaseballRules.RUN_POINTS, hr.points)
        assertArrayEquals(booleanArrayOf(false, false, false), r.bases)
        assertEquals(100 + 200 + 400 + 1500, r.batter.score)
    }

    @Test fun threeOutsEndsTheTurnAndTheNextPlayerBats() {
        val r = BaseballRules(2)
        r.hit(1)
        repeat(3) { r.fieldedOut(advanceRunners = true) }
        assertTrue(r.turnOver)
        assertArrayEquals(booleanArrayOf(false, false, false), r.bases)
        assertTrue(r.nextPlayer())
        assertEquals(2, r.batter.number)
        assertFalse(r.turnOver)
        r.hit(4)
        repeat(9) { r.strike() }
        assertTrue(r.gameOver)
        assertFalse(r.nextPlayer())
        assertEquals(2, r.winner()?.number)
    }

    @Test fun aTurnEndsAfterTooManyBatters() {
        val r = BaseballRules(1, maxBatters = 5)
        repeat(5) { r.hit(1) }
        assertTrue(r.turnOver)
        assertTrue(r.gameOver)
    }

    @Test fun pitchTypesHaveTheirOwnSpeedsAndBreaks() {
        val cfg = BaseballConfig.of(Difficulty.PRO)
        val rng = Random(3)
        val fast = Pitcher.choose(cfg, rng, 1f, PitchType.FASTBALL)
        val slow = Pitcher.choose(cfg, rng, 1f, PitchType.SLOWBALL)
        assertTrue(fast.speed > slow.speed * 1.6f)
        // Every pitch reaches the spot it was aimed at.
        for (t in PitchType.entries) {
            val p = Pitcher.choose(cfg, rng, 1f, t)
            val end = p.positionAt(p.timeToPlate, Vec3())
            assertEquals("$t x", p.plate.x, end.x, 1e-3f)
            assertEquals("$t y", p.plate.y, end.y, 1e-3f)
        }
        // A slider moves little early and a lot late; a curve bends steadily.
        fun bendAt(p: com.openplay.games.baseball.Pitch, f: Float): Float {
            val straightX = p.release.x + (p.plate.x - p.release.x) * f
            return p.positionAt(p.timeToPlate * f, Vec3()).x - straightX
        }
        val slider = Pitcher.choose(cfg, rng, 1f, PitchType.SLIDER)
        val curve = Pitcher.choose(cfg, rng, 1f, PitchType.CURVEBALL)
        // Both are bending away from a right-handed batter (toward +x) at the end: the path bows the other way midway.
        assertTrue(bendAt(slider, 0.5f) < 0f && bendAt(curve, 0.5f) < 0f)
        assertTrue(abs(bendAt(slider, 0.25f)) / abs(bendAt(slider, 0.75f)) < abs(bendAt(curve, 0.25f)) / abs(bendAt(curve, 0.75f)) - 0.15f)
    }

    @Test fun rookiesMostlySeeStrikes() {
        val cfg = BaseballConfig.of(Difficulty.ROOKIE)
        val rng = Random(5)
        val pitches = (1..200).map { Pitcher.choose(cfg, rng, 1f) }
        val strikes = pitches.count { it.isStrike }
        assertTrue("strikes $strikes", strikes > 160)
        assertTrue(pitches.all { it.type == PitchType.FASTBALL || it.type == PitchType.SLOWBALL })
    }

    // --- Fielding ---

    private val start = Vec3(0f, 0.8f, 0f)

    @Test fun aHighFlyToCenterIsCaught() {
        val plan = Fielding.plan(start, 26f, 55f, 0f, BaseballConfig.of(Difficulty.ALL_STAR))!!
        assertEquals(Fielding.Result.CATCH, plan.result)
        assertEquals("CF", Fielding.POSITIONS[plan.fielder].name)
    }

    @Test fun aGrounderToTheInfieldIsThrownOut() {
        val plan = Fielding.plan(start, 22f, -6f, -14f, BaseballConfig.of(Difficulty.ALL_STAR))!!
        assertEquals(Fielding.Result.GROUND_OUT, plan.result)
        assertTrue(Fielding.POSITIONS[plan.fielder].infield)
    }

    @Test fun aLineDriveInTheGapIsAHit() {
        val plan = Fielding.plan(start, 30f, 14f, -13f, BaseballConfig.of(Difficulty.ALL_STAR))!!
        assertEquals(Fielding.Result.HIT, plan.result)
        assertTrue(plan.bases >= 1)
    }

    @Test fun homeRunsAndFoulsAreNotFielded() {
        val cfg = BaseballConfig.of(Difficulty.PRO)
        assertNull(Fielding.plan(start, 40f, 32f, 0f, cfg))
        assertNull(Fielding.plan(start, 25f, 25f, 60f, cfg))
        assertTrue(Field.isFair(10f, 30f))
    }
}
