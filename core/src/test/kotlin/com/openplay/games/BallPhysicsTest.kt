package com.openplay.games

import com.openplay.games.baseball.BattedBall
import com.openplay.games.baseball.Field
import com.openplay.games.baseball.Pitch
import com.openplay.three.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BallPhysicsTest {

    private fun fly(exit: Float, launch: Float, spray: Float = 0f): BattedBall {
        val b = BattedBall(Vec3(0f, 0.8f, 0f), exit, launch, spray)
        var n = 0
        while (!b.settled && n++ < 5000) b.step(1f / 60f)
        return b
    }

    @Test fun pitchCrossesThePlateWhereAimedAndOnTime() {
        for (curve in listOf(0f, 2f, -2f)) {
            val p = Pitch(Vec3(-0.25f, 1.55f, 13.2f), Vec3(0.1f, 0.7f, 0f), 12f, curve)
            val at = p.positionAt(p.timeToPlate, Vec3())
            assertEquals(0.1f, at.x, 1e-3f)
            assertEquals(0.7f, at.y, 1e-3f)
            assertEquals(0f, at.z, 1e-3f)
        }
    }

    @Test fun bigSwingsClearTheFenceAndSmallOnesStayIn() {
        val hr = fly(40f, 30f)
        assertTrue("40 m/s at 30° should be a home run (carried ${hr.carryDistance} m)", hr.homeRun)
        val liner = fly(24f, 18f)
        assertFalse(liner.homeRun)
        assertTrue("24 m/s liner carried ${liner.carryDistance} m", liner.carryDistance in 18f..45f)
        val grounder = fly(20f, 2f)
        assertTrue("grounder carried ${grounder.carryDistance} m", grounder.carryDistance < 15f)
    }

    @Test fun ballsHitOverTheLineAreFoul() {
        val b = fly(30f, 25f, spray = 60f)
        val l = b.firstLanding!!
        assertFalse(Field.isFair(l.x, l.z))
        assertTrue(Field.isFair(0f, 30f))
        assertFalse(Field.isFair(-1f, -5f))
    }

    @Test fun wallBallsBounceBackIntoThePark() {
        val b = fly(34f, 8f)
        if (b.hitWall) assertTrue(b.distanceFromPlate < Field.FENCE_RADIUS)
        assertFalse(b.homeRun)
    }
}
