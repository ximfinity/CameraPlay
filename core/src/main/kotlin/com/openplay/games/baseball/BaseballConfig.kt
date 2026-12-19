package com.openplay.games.baseball

import com.openplay.engine.Difficulty

/** Per-difficulty tuning for the batting game. */
class BaseballConfig(
    /** Pitch speed range, m/s. */
    val minSpeed: Float,
    val maxSpeed: Float,
    /** How far from perfect timing (seconds, either way) a swing still connects. */
    val timingWindow: Float,
    /** If false, any well-timed swing connects; if true, the bat must also pass near the ball on screen. */
    val needsContact: Boolean,
    /** Extra reach around the bat, in screen heights, when contact is needed. */
    val contactSlack: Float,
    /** Multiplies exit speed (younger players get help reaching the fence). */
    val power: Float,
    /** How far the pitch can stray from the middle of the plate (m). */
    val locationSpread: Float,
    /** Max sideways curve acceleration (m/s²). */
    val maxCurve: Float,
    /** Shows a closing ring over the plate as a timing cue. */
    val timingRing: Boolean,
    /** Distance (m) within which a batted ball pops a bonus target. */
    val targetReach: Float,
    /** Launch-angle limits so young players rarely pop up or chop into the dirt. */
    val minLaunch: Float,
    val maxLaunch: Float,
) {
    companion object {
        fun of(d: Difficulty) = when (d) {
            Difficulty.ROOKIE -> BaseballConfig(
                minSpeed = 9.5f, maxSpeed = 11f, timingWindow = 0.3f, needsContact = false, contactSlack = 0.2f,
                power = 1.15f, locationSpread = 0f, maxCurve = 0f, timingRing = true, targetReach = 3.5f,
                minLaunch = 14f, maxLaunch = 38f,
            )
            Difficulty.ALL_STAR -> BaseballConfig(
                minSpeed = 12f, maxSpeed = 15f, timingWindow = 0.2f, needsContact = true, contactSlack = 0.09f,
                power = 1.08f, locationSpread = 0.15f, maxCurve = 0f, timingRing = true, targetReach = 2.5f,
                minLaunch = 4f, maxLaunch = 48f,
            )
            Difficulty.PRO -> BaseballConfig(
                minSpeed = 15f, maxSpeed = 20f, timingWindow = 0.14f, needsContact = true, contactSlack = 0.05f,
                power = 1f, locationSpread = 0.25f, maxCurve = 2.2f, timingRing = false, targetReach = 1.5f,
                minLaunch = -8f, maxLaunch = 60f,
            )
        }
    }
}
