package com.openplay.games.baseball

import com.openplay.engine.Difficulty

/** Per-difficulty tuning for the batting game. */
class BaseballConfig(
    /** The pitcher's base speed (m/s); each pitch type throws at a multiple of it. */
    val baseSpeed: Float,
    /** Pitches the pitcher mixes in at this level. */
    val pitchTypes: List<PitchType>,
    /** How much the breaking balls bend (1 = full movement). */
    val breakScale: Float,
    /** Chance a pitch is thrown in the strike zone (the rest are balls, unless swung at). */
    val strikeChance: Float,
    /** How far from perfect timing (seconds, either way) a swing still connects. */
    val timingWindow: Float,
    /** If false, any well-timed swing connects; if true, the bat must also be at the ball's height. */
    val needsContact: Boolean,
    /** How far (m) the bat's height may be from the ball's and still hit it, when contact is needed. */
    val contactSlack: Float,
    /** Multiplies exit speed (younger players get help reaching the fence). */
    val power: Float,
    /** Shows a closing ring over the plate as a timing cue. */
    val timingRing: Boolean,
    /** Distance (m) within which a batted ball pops a bonus target. */
    val targetReach: Float,
    /** Launch-angle limits so young players rarely pop up or chop into the dirt. */
    val minLaunch: Float,
    val maxLaunch: Float,
    /** Fielders' running speed (m/s) and throwing speed (m/s). */
    val fielderSpeed: Float,
    val throwSpeed: Float,
    /** Seconds the batter takes to run to first base. */
    val runnerToFirst: Float,
) {
    companion object {
        fun of(d: Difficulty) = when (d) {
            Difficulty.ROOKIE -> BaseballConfig(
                baseSpeed = 9.5f, pitchTypes = listOf(PitchType.FASTBALL, PitchType.SLOWBALL), breakScale = 0.5f,
                strikeChance = 0.9f, timingWindow = 0.3f, needsContact = false, contactSlack = 1f,
                power = 1.08f, timingRing = true, targetReach = 3.5f, minLaunch = 12f, maxLaunch = 38f,
                fielderSpeed = 2.0f, throwSpeed = 11f, runnerToFirst = 3.6f,
            )
            Difficulty.ALL_STAR -> BaseballConfig(
                baseSpeed = 12f, pitchTypes = listOf(PitchType.FASTBALL, PitchType.SLOWBALL, PitchType.CURVEBALL), breakScale = 0.8f,
                strikeChance = 0.75f, timingWindow = 0.2f, needsContact = true, contactSlack = 0.24f,
                power = 1.02f, timingRing = true, targetReach = 2.5f, minLaunch = 2f, maxLaunch = 48f,
                fielderSpeed = 4.4f, throwSpeed = 15f, runnerToFirst = 3.9f,
            )
            Difficulty.PRO -> BaseballConfig(
                baseSpeed = 15f, pitchTypes = PitchType.entries.toList(), breakScale = 1f,
                strikeChance = 0.65f, timingWindow = 0.14f, needsContact = true, contactSlack = 0.16f,
                power = 0.98f, timingRing = false, targetReach = 1.5f, minLaunch = -8f, maxLaunch = 60f,
                fielderSpeed = 5.2f, throwSpeed = 19f, runnerToFirst = 4.1f,
            )
        }
    }
}
