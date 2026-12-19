package com.openplay.games

import com.openplay.engine.Difficulty
import com.openplay.pose.BodyPose
import com.openplay.pose.Joint
import com.openplay.pose.PoseCoach
import com.openplay.pose.PoseCoach.Advice
import com.openplay.testing.Harness
import org.junit.Assert.assertEquals
import org.junit.Test

class PoseCoachTest {

    /** A standing body: feet at [feet], head at [head], hips centred on [cx] (image units, y up). */
    private fun body(feet: Float, head: Float, cx: Float = 0.5f, withFeet: Boolean = true): BodyPose {
        val hgt = head - feet
        fun at(f: Float) = feet + hgt * f
        val p = mutableMapOf(
            Joint.NOSE to (cx to at(1f)),
            Joint.LEFT_SHOULDER to (cx - 0.06f to at(0.8f)), Joint.RIGHT_SHOULDER to (cx + 0.06f to at(0.8f)),
            Joint.LEFT_HIP to (cx - 0.04f to at(0.5f)), Joint.RIGHT_HIP to (cx + 0.04f to at(0.5f)),
            Joint.LEFT_WRIST to (cx - 0.1f to at(0.5f)), Joint.RIGHT_WRIST to (cx + 0.1f to at(0.5f)),
        )
        if (withFeet) { p[Joint.LEFT_ANKLE] = cx - 0.05f to feet; p[Joint.RIGHT_ANKLE] = cx + 0.05f to feet }
        return BodyPose.of(p.filterValues { it.second in 0f..1f }, 4f / 3f, 0L)
    }

    @Test fun adviceForWhereThePlayerStands() {
        assertEquals(Advice.NOBODY, PoseCoach.assess(null))
        assertEquals(Advice.GOOD, PoseCoach.assess(body(0.08f, 0.8f)))
        assertEquals(Advice.TOO_FAR, PoseCoach.assess(body(0.3f, 0.6f)))
        assertEquals(Advice.TOO_CLOSE, PoseCoach.assess(body(-0.4f, 0.9f, withFeet = false)))
        assertEquals(Advice.TOO_CLOSE, PoseCoach.assess(body(0.02f, 0.99f)))
        assertEquals(Advice.MOVE_RIGHT, PoseCoach.assess(body(0.08f, 0.8f, cx = 0.15f)))
        assertEquals(Advice.MOVE_LEFT, PoseCoach.assess(body(0.08f, 0.8f, cx = 0.85f)))
    }

    @Test fun adviceDoesNotFlickerOnOneOddFrame() {
        val coach = PoseCoach()
        repeat(30) { coach.update(body(0.08f, 0.8f), 1f / 30f) }
        assertEquals(Advice.GOOD, coach.advice)
        coach.update(body(0.3f, 0.6f), 1f / 30f)
        assertEquals(Advice.GOOD, coach.advice)
        repeat(20) { coach.update(body(0.3f, 0.6f), 1f / 30f) }
        assertEquals(Advice.TOO_FAR, coach.advice)
    }

    @Test fun theBotStandsInAGoodSpotAndIsToldWhenItMoves() {
        val h = Harness(Difficulty.ROOKIE)
        h.bot.raiseHandsToStart = false
        h.runSeconds(1.5f)
        assertEquals(Advice.GOOD, h.engine.frame.input.coach.advice)
        h.bot.standScale = 0.5f
        h.runSeconds(1.5f)
        assertEquals(Advice.TOO_FAR, h.engine.frame.input.coach.advice)
        h.bot.standScale = 1.8f
        h.runSeconds(1.5f)
        assertEquals(Advice.TOO_CLOSE, h.engine.frame.input.coach.advice)
    }
}
