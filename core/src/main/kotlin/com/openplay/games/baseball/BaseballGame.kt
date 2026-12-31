package com.openplay.games.baseball

import com.openplay.audio.Ambience
import com.openplay.audio.Sfx
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.Shapes
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import com.openplay.pose.HandSample
import com.openplay.pose.Swing
import com.openplay.three.Camera3D
import com.openplay.three.Vec3
import com.openplay.util.approach
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Baseball for kids: a pitcher throws fastballs, sliders, curveballs and slowballs, the player
 * swings an imaginary bat in front of the camera, and a cartoon batter in the batter's box swings
 * with them. Balls, strikes and fouls count like the real game: three strikes is an out, four
 * balls a walk, and each player bats until three outs. Fielders chase every ball in play, runners
 * fill the bases, and every run is worth [BaseballRules.RUN_POINTS]. Floating bonus targets over
 * the outfield pay 50 to 300 when a batted ball goes through them. With two players they take
 * turns, and the scoreboard shows who's ahead.
 *
 * The ballpark (grass, dirt, lines, fence, stands, sky, the ball's shadow) is one ray-traced
 * full-screen shader; everything else is projected sprites drawn back to front.
 */
class BaseballGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("baseball", "Batter Up!", settings, scores) {

    /** Selectable gameplay modes shown as pills on Batter Up!'s start screen. */
    enum class Mode(val id: String, val label: String, val desc: String) {
        CLASSIC(
            "classic", "Classic",
            "Hold your hands like a bat and swing when the ball arrives.\n" +
                "Three strikes, you're out! Every run is 500 points.",
        ),
        DERBY(
            "derby", "HR Derby",
            "10 grooved pitches to crush bombs over the fence!\n" +
                "Back-to-back HRs build a streak; pitch 10 is a 2x Money Ball!",
        ),
        TARGETS(
            "targets", "Target Blitz",
            "12 pitches to smash floating targets across the outfield!\n" +
                "Hit targets on consecutive pitches for a combo multiplier!",
        ),
        STREAK(
            "streak", "Heat Streak",
            "Survival pitch machine: every hit makes the next pitch faster!\n" +
                "Crush glowing 2x Fireballs — 3 misses and your run ends.",
        ),
    }

    val mode: Mode
        get() = Mode.entries.firstOrNull { it.id == selectedModeId } ?: Mode.CLASSIC

    override val modeSectionLabel = "Game mode"
    override val difficultyHelp = "Tunes pitch types, swing timing window & fielder speed."
    override val startModes = Mode.entries.map { ModeOption(it.id, it.label) }
    override val howToPlay: String get() = mode.desc
    override fun scoreKey(): String = if (mode == Mode.CLASSIC) id else "${id}_${mode.id}"
    override val bestPosition: String
        get() = if (rightHanded) {
            "Stand 2-3 m back, sideways with your left shoulder to the TV,\nboth hands up by your back shoulder."
        } else {
            "Stand 2-3 m back, sideways with your right shoulder to the TV,\nboth hands up by your back shoulder."
        }
    override val ambience = Ambience.BALLPARK
    override val backgroundMusicAsset = "music/baseball_pop.ogg"
    override val tagline = "Swing to hit home runs"
    override val offersTwoPlayers = true
    override val offersHandedness = true

    enum class PitchState { WAITING, WINDUP, PITCHED, IN_PLAY, RESULT, SWITCH }

    var pitchState = PitchState.WAITING
        private set
    private var stateTime = 0f
    var pitchesThrown = 0
        private set
    var targetsPopped = 0
        private set
    /** Swings that put the ball in play (fair or foul). */
    var contacts = 0
        private set
    lateinit var rules: BaseballRules
        private set
    val hits get() = if (::rules.isInitialized) rules.players.sumOf { it.hits } else 0
    val homeRuns get() = if (::rules.isInitialized) rules.players.sumOf { it.homeRuns } else 0

    // Mode-specific tracking (HR Derby, Target Blitz, Heat Streak).
    private var activeMode = Mode.CLASSIC
    var modePitchesLeft = 0
        private set
    var longestHrFeet = 0
        private set
    var hrStreak = 0
        private set
    var bestHrStreak = 0
        private set
    var targetCombo = 0
        private set
    private var poppedThisPitch = false
    var hitStreak = 0
        private set
    var bestHitStreak = 0
        private set
    var livesLeft = STREAK_LIVES
        private set
    /** True on Derby's pitch 10 Money Ball or Heat Streak's glowing 2x Fireball. */
    var bonusBall = false
        private set

    var pitch: Pitch? = null
        private set
    var releaseNanos = 0L
        private set
    private var swungThisPitch = false
    var batted: BattedBall? = null
        private set
    var lastContact: Contact? = null
        private set
    var plan: Fielding.Plan? = null
        private set
    private var resultCalled = false
    private var callTime = 0f
    private var fielded = false
    /** The batter's stance: right-handed unless the control panel says left-handed. */
    val rightHanded get() = !settings.of(id).leftHanded
    private val side get() = if (rightHanded) 1f else -1f

    private lateinit var config: BaseballConfig
    val targets = ArrayList<BonusTarget>()

    val camera = Camera3D()
    private val camGoalPos = Vec3()
    private val camGoalTarget = Vec3()
    private var camFovGoal = PITCH_FOV

    /** The ball as drawn: on the pitch, the batted ball, or in a fielder's glove. */
    private val ball = Vec3()
    private var ballVisible = false
    private var ballSpin = 0f
    private val trail = ArrayList<Vec3>()

    // Fielders' current spots on the ground.
    private val fx = FloatArray(Fielding.POSITIONS.size) { Fielding.POSITIONS[it].x }
    private val fz = FloatArray(Fielding.POSITIONS.size) { Fielding.POSITIONS[it].z }

    // Runners moving after a play.
    private var moves: List<BaseballRules.Advance> = emptyList()
    private var movesAt = -10f
    private var movesColor = TEAM[0]

    // The cartoon batter follows the player's hands: swing progress 0 (loaded) .. 0.5 (contact) .. 1.
    private var swingProgress = 0f
    private var handLevel = 1f

    private lateinit var field: GlProgram
    private val proj = FloatArray(4)
    private val pa = FloatArray(4)
    private val pb = FloatArray(4)
    private val tmp = Vec3()
    private var switchHold = 0f

    // Visual-only polish FX (isolated RNG so gameplay determinism is untouched).
    private val fxRng = kotlin.random.Random(42)
    private var celebrate = 0f
    private var shockPos: Vec3? = null
    private var shockAge = 1f
    private var shockGold = false
    private class Spark(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var age: Float, val life: Float, val size: Float,
        val r: Float, val g: Float, val b: Float, val gravity: Float, val star: Boolean = false,
    )
    private val sparks = ArrayList<Spark>(96)
    private val batTrail = ArrayList<Pair<Vec3, Vec3>>(6)
    private var lastSwingP = 0f

    class BonusTarget(val home: Vec3, val golden: Boolean, val phase: Float, val points: Int, val scale: Float = 1f) {
        val position = home.copy()
        var popped = 0f // > 0 while the pop animation plays
        val radius get() = (if (golden) 1.6f else 2.2f) * scale
    }

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        field = gl.shaders.program("fullscreen.vert", "ballpark.frag")
    }

    // --- Round flow -----------------------------------------------------------------------------

    private fun targetCount() = if (activeMode == Mode.TARGETS) BLITZ_TARGETS else TARGETS

    override fun startRound() {
        activeMode = mode
        config = BaseballConfig.of(difficulty)
        rules = BaseballRules(settings.of(id).players)
        pitchesThrown = 0
        targetsPopped = 0
        contacts = 0
        longestHrFeet = 0
        hrStreak = 0
        bestHrStreak = 0
        targetCombo = 0
        poppedThisPitch = false
        hitStreak = 0
        bestHitStreak = 0
        livesLeft = STREAK_LIVES
        bonusBall = false
        resetBatterModeCounters()
        targets.clear()
        moves = emptyList()
        sparks.clear()
        batTrail.clear()
        celebrate = 0f
        shockPos = null
        shockAge = 1f
        repeat(targetCount()) { spawnTarget() }
        resetPitch()
    }

    private fun resetBatterModeCounters() {
        modePitchesLeft = when (activeMode) {
            Mode.DERBY -> DERBY_PITCHES
            Mode.TARGETS -> TARGETS_PITCHES
            else -> 0
        }
        hrStreak = 0
        targetCombo = 0
        hitStreak = 0
        livesLeft = STREAK_LIVES
        bonusBall = false
    }

    private fun resetPitch() {
        pitch = null
        batted = null
        plan = null
        lastContact = null
        ballVisible = false
        bonusBall = false
        poppedThisPitch = false
        trail.clear()
        swungThisPitch = false
        resultCalled = false
        fielded = false
        setState(PitchState.WAITING)
    }

    private fun setState(s: PitchState) {
        pitchState = s
        stateTime = 0f
    }

    private fun spawnTarget() {
        val blitz = activeMode == Mode.TARGETS
        val golden = rng.nextFloat() < (if (blitz) 0.25f else 0.15f)
        val spray = (rng.nextFloat() * 2f - 1f) * (if (blitz) 36f else 32f)
        val dist = if (blitz) 18f + rng.nextFloat() * 32f else 22f + rng.nextFloat() * 34f
        val h = if (blitz) 2.8f + rng.nextFloat() * 9.5f else 3.5f + rng.nextFloat() * 12f
        val a = Math.toRadians(spray.toDouble()).toFloat()
        val points = if (golden) 300 else TARGET_POINTS[rng.nextInt(TARGET_POINTS.size)]
        targets += BonusTarget(Vec3(dist * sin(a), h, dist * cos(a)), golden, rng.nextFloat() * 6.28f, points, if (blitz) 1.25f else 1f)
    }

    override fun updateAlways(dt: Float) {
        if (!::config.isInitialized) config = BaseballConfig.of(difficulty)
        val t = frame.time
        celebrate = (celebrate - dt * 0.32f).coerceAtLeast(0f)
        if (shockAge < 0.6f) shockAge += dt
        for (sp in sparks) {
            sp.age += dt
            sp.vy -= sp.gravity * dt
            sp.x += sp.vx * dt
            sp.y += sp.vy * dt
        }
        sparks.removeAll { it.age >= it.life }

        for (tg in targets) {
            tg.position.set(tg.home.x + sin(t * 0.7f + tg.phase) * 0.8f, tg.home.y + sin(t * 1.3f + tg.phase) * 0.6f, tg.home.z)
            if (tg.popped > 0f) tg.popped += dt
        }
        targets.removeAll { it.popped > 0.6f }

        // Swings: a whoosh for every swing, even between pitches. A swing "arrives" when the
        // hands sweep across the middle of the body.
        val input = frame.input
        for (s in input.newSamples) {
            val prev = input.swings.last
            val before = input.swings.current
            val started = input.swings.add(s)
            if (started != null) frame.sound.play(Sfx.SWOOSH, 0.7f)
            val swing = input.swings.current ?: before
            if (prev != null && swing != null) {
                val k = HitJudge.crossing(prev, s, aspect / 2f)
                if (k >= 0f) onCrossing(swing, prev, s, k)
            }
        }
        updateBatterPose(dt)
        updateFielders(dt)
        updateCamera(dt)
    }

    override fun updatePlaying(dt: Float) {
        stateTime += dt
        when (pitchState) {
            PitchState.WAITING -> if (stateTime > WAIT_SECONDS) setState(PitchState.WINDUP)
            PitchState.WINDUP -> if (stateTime > WINDUP_SECONDS) throwPitch()
            PitchState.PITCHED -> {
                val p = pitch ?: return
                val t = (frame.nanoTime - releaseNanos) / 1e9f
                p.positionAt(t, ball)
                ballSpin += dt * 25f
                pushTrail()
                if (ball.z < -0.9f) ballVisible = false // in the catcher's mitt
                // Camera frames arrive late, so wait a moment past the window before calling it.
                if (!resultCalled && t > p.timeToPlate + config.timingWindow + LATE_GRACE) callPitch(p)
                if (resultCalled && stateTime - callTime > 0.1f) setState(PitchState.RESULT)
            }
            PitchState.IN_PLAY -> updateInPlay(dt)
            PitchState.RESULT -> if (stateTime > RESULT_SECONDS) {
                // Popped targets come back for the next pitch.
                while (targets.size < targetCount()) spawnTarget()
                if (activeMode == Mode.TARGETS && !poppedThisPitch) targetCombo = 0
                val turnDone = when (activeMode) {
                    Mode.CLASSIC -> rules.turnOver
                    Mode.DERBY, Mode.TARGETS -> modePitchesLeft <= 0
                    Mode.STREAK -> livesLeft <= 0
                }
                val gameDone = if (activeMode == Mode.CLASSIC) rules.gameOver else (turnDone && rules.current + 1 >= rules.players.size)
                when {
                    gameDone -> {
                        score = rules.players.maxOf { it.score }
                        endRound(overMessage())
                        return
                    }
                    turnDone -> {
                        rules.nextPlayer()
                        resetBatterModeCounters()
                        score = rules.batter.score
                        resetPitch()
                        setState(PitchState.SWITCH)
                        switchHold = 0f
                        banner("PLAYER ${rules.batter.number}", "Step up to the plate!", TEAM[rules.current].r, TEAM[rules.current].g, TEAM[rules.current].b, 2.5f)
                        frame.sound.play(Sfx.FANFARE, 0.6f)
                    }
                    else -> resetPitch()
                }
            }
            PitchState.SWITCH -> {
                // The next player steps in and raises both hands (or taps) when ready.
                val input = frame.input
                val ready = input.taps > 0 || (input.hasBody && input.body.handsUp())
                switchHold = if (ready) switchHold + dt else (switchHold - dt).coerceAtLeast(0f)
                if (stateTime > 1.5f && (switchHold > 0.5f || input.taps > 0) || stateTime > SWITCH_TIMEOUT) {
                    frame.sound.play(Sfx.CLICK)
                    setState(PitchState.WAITING)
                }
            }
        }
        score = rules.batter.score
    }

    private fun throwPitch() {
        pitchesThrown++
        bonusBall = false
        pitch = when (activeMode) {
            Mode.CLASSIC -> Pitcher.choose(config, rng, side)
            Mode.DERBY -> {
                val isMoneyBall = modePitchesLeft == 1
                modePitchesLeft = (modePitchesLeft - 1).coerceAtLeast(0)
                bonusBall = isMoneyBall
                if (isMoneyBall) banner("MONEY BALL!", "Double points!", 1f, 0.85f, 0.2f, 1.3f)
                val t = if (rng.nextFloat() < 0.7f) PitchType.FASTBALL else PitchType.SLOWBALL
                Pitcher.choose(config, rng, side, type = t, forceStrike = true, speedMultiplier = 0.92f)
            }
            Mode.TARGETS -> {
                modePitchesLeft = (modePitchesLeft - 1).coerceAtLeast(0)
                val t = if (rng.nextFloat() < 0.65f) PitchType.FASTBALL else PitchType.SLOWBALL
                Pitcher.choose(config, rng, side, type = t, forceStrike = true, speedMultiplier = 0.94f)
            }
            Mode.STREAK -> {
                val isFireball = hitStreak >= 3 && hitStreak % 4 == 3
                bonusBall = isFireball
                val speedMult = (0.94f + hitStreak * 0.055f + if (isFireball) 0.1f else 0f).coerceAtMost(1.55f)
                val types = when {
                    hitStreak >= 4 -> listOf(PitchType.FASTBALL, PitchType.CURVEBALL, PitchType.SLIDER)
                    hitStreak >= 2 -> listOf(PitchType.FASTBALL, PitchType.CURVEBALL, PitchType.SLOWBALL)
                    else -> listOf(PitchType.FASTBALL, PitchType.SLOWBALL)
                }
                val t = if (isFireball) PitchType.FASTBALL else types[rng.nextInt(types.size)]
                if (isFireball) banner("FIREBALL!", "2x points!", 1f, 0.48f, 0.18f, 1.1f)
                Pitcher.choose(config, rng, side, type = t, forceStrike = true, speedMultiplier = speedMult)
            }
        }
        releaseNanos = frame.nanoTime
        ballVisible = true
        trail.clear()
        frame.sound.play(Sfx.THROW, 0.8f)
        setState(PitchState.PITCHED)
    }

    /** No hit on this pitch: ball, called strike, or swing and a miss. */
    private fun callPitch(p: Pitch) {
        resultCalled = true
        callTime = stateTime
        frame.sound.play(Sfx.MITT)
        if (activeMode != Mode.CLASSIC) {
            when (activeMode) {
                Mode.DERBY -> {
                    hrStreak = 0
                    banner(if (swungThisPitch) "SWING AND A MISS" else "LET IT GO", "$modePitchesLeft pitches left", 1f, 0.55f, 0.4f, 1.3f)
                    if (swungThisPitch) frame.sound.play(Sfx.AWW, 0.35f)
                }
                Mode.TARGETS -> {
                    targetCombo = 0
                    banner(if (swungThisPitch) "MISSED!" else "SWING!", "$modePitchesLeft pitches left", 1f, 0.6f, 0.4f, 1.3f)
                }
                Mode.STREAK -> {
                    livesLeft = (livesLeft - 1).coerceAtLeast(0)
                    hitStreak = 0
                    banner(if (livesLeft == 0) "STREAK OVER!" else "STRIKE!", "$livesLeft ${if (livesLeft == 1) "life" else "lives"} left", 1f, 0.45f, 0.35f, 1.5f)
                    frame.sound.play(Sfx.AWW, if (livesLeft == 0) 0.7f else 0.4f)
                }
                else -> {}
            }
            return
        }
        val play = if (swungThisPitch || p.isStrike) rules.strike() else rules.ball()
        val (r, g, b) = Triple(1f, 0.45f, 0.35f)
        when (play.kind) {
            BaseballRules.Kind.BALL -> banner("BALL ${rules.balls}", "Good eye! That one was outside the zone", 0.5f, 0.85f, 1f, 1.5f)
            BaseballRules.Kind.WALK -> {
                banner("WALK!", "Ball four. Take your base!", 0.5f, 1f, 0.6f, 2f)
                frame.sound.play(Sfx.CHEER, 0.4f)
            }
            BaseballRules.Kind.STRIKE -> {
                val sub = if (swungThisPitch) "Swing and a miss" else "Right down the middle. Swing!"
                banner("STRIKE ${rules.strikes}", sub, r, g, b, 1.5f)
                if (swungThisPitch) frame.sound.play(Sfx.AWW, 0.4f)
            }
            BaseballRules.Kind.STRIKEOUT -> {
                banner("STRIKE THREE!", "You're out!", r, g, b, 2f)
                frame.sound.play(Sfx.AWW, 0.7f)
            }
            else -> {}
        }
        applyPlay(play)
    }

    /** Scores a finished play and starts its runners moving. */
    private fun applyPlay(play: BaseballRules.Play) {
        if (play.moves.isNotEmpty()) {
            moves = play.moves
            movesAt = frame.time
            movesColor = TEAM[rules.current]
        }
        if (play.points > 0) {
            val x = aspect / 2f
            floater("+${play.points}", x, 0.42f, 0.08f, 1f, 0.95f, 0.4f)
            if (play.runs > 0) floater(if (play.runs == 1) "RUN SCORES! +${BaseballRules.RUN_POINTS}" else "${play.runs} RUNS SCORE!", x, 0.34f, 0.055f, 0.6f, 1f, 0.6f)
        }
        if (play.endsTurn && rules.players.size > 1 && !rules.gameOver) {
            floater("3 outs! Switch batters", aspect / 2f, 0.28f, 0.05f)
        }
    }

    /**
     * The hands swept across the body between [prev] and [cur] (at fraction [k]). If a pitch is
     * on its way, that's the swing: judge it against the ball.
     */
    private fun onCrossing(swing: Swing, prev: HandSample, cur: HandSample, k: Float) {
        if (phase != Phase.PLAYING || pitchState != PitchState.PITCHED || resultCalled || swungThisPitch) return
        val p = pitch ?: return
        val crossNanos = prev.nanos + ((cur.nanos - prev.nanos) * k).toLong()
        if (crossNanos < releaseNanos) return
        swungThisPitch = true
        val level = prev.level + (cur.level - prev.level) * k
        val contact = HitJudge.judge(p, releaseNanos, swing, crossNanos, level, rightHanded, config, rng) ?: return
        hit(p, contact)
    }

    private fun hit(p: Pitch, c: Contact) {
        lastContact = c
        contacts++
        if (DEBUG) println("contact err=%.3f exit=%.1f launch=%.1f spray=%.1f off=%.2f".format(c.timingError, c.exitSpeed, c.launchDegrees, c.sprayDegrees, c.heightOffset))
        resultCalled = false
        fielded = false
        val start = p.positionAt(c.pitchTime, Vec3())
        // HR Derby gives solid swings juiced pop for towering home runs!
        val exitSpeed = if (activeMode == Mode.DERBY) c.exitSpeed * 1.24f else c.exitSpeed
        val launch = if (activeMode == Mode.DERBY && c.quality > 0.45f) maxOf(c.launchDegrees, 24f) else c.launchDegrees
        plan = if (activeMode == Mode.DERBY || activeMode == Mode.TARGETS) null else Fielding.plan(start, exitSpeed, launch, c.sprayDegrees, config)
        if (DEBUG) plan.let { println("  plan ${it?.result} ${it?.let { Fielding.POSITIONS[it.fielder].name }} t=${it?.time}") }
        val b = BattedBall(start, exitSpeed, launch, c.sprayDegrees)
        // The camera frame that showed the contact arrived a little late: catch the ball up.
        val behind = ((frame.nanoTime - releaseNanos) / 1e9f - c.pitchTime).coerceIn(0f, 0.3f)
        b.step(behind)
        batted = b
        ball.set(b.position)
        ballVisible = true
        trail.clear()
        frame.sound.play(if (c.quality > 0.6f) Sfx.CRACK else Sfx.TIP, 1f)
        spawnImpactFx(start, c.quality)
        setState(PitchState.IN_PLAY)
    }

    private fun spawnImpactFx(worldPos: Vec3, quality: Float) {
        shockPos = worldPos.copy()
        shockAge = 0f
        shockGold = bonusBall || quality > 0.72f
        if (camera.project(worldPos, proj)) {
            val cx = proj[0]
            val cy = proj[1]
            val count = if (quality > 0.65f || bonusBall) 20 else 10
            repeat(count) {
                val a = fxRng.nextFloat() * 6.283f
                val spd = (0.28f + fxRng.nextFloat() * 0.55f) * (if (quality > 0.65f) 1.25f else 0.8f)
                val gold = shockGold && fxRng.nextFloat() < 0.7f
                sparks += Spark(
                    cx, cy, cos(a) * spd, sin(a) * spd + 0.08f,
                    0f, 0.35f + fxRng.nextFloat() * 0.28f,
                    if (gold) 0.014f else 0.010f,
                    1f, if (gold) 0.88f else 0.96f, if (gold) 0.25f else 0.75f,
                    gravity = 0.7f, star = gold && fxRng.nextFloat() < 0.45f,
                )
            }
        }
        // Subtle dirt dust puffs kicking up from the batter's pivot cleat.
        if (camera.project(tmp.set(-0.8f * side, 0.08f, -0.1f), proj)) {
            repeat(6) {
                sparks += Spark(
                    proj[0] + (fxRng.nextFloat() - 0.5f) * 0.05f, proj[1],
                    (fxRng.nextFloat() - 0.5f) * 0.14f, 0.05f + fxRng.nextFloat() * 0.10f,
                    0f, 0.45f + fxRng.nextFloat() * 0.25f, 0.022f,
                    0.82f, 0.68f, 0.50f, gravity = 0.12f,
                )
            }
        }
    }

    private fun triggerHomeRunFx() {
        celebrate = 1f
        val bursts = arrayOf(
            Triple(aspect * 0.24f, 0.74f, floatArrayOf(1f, 0.35f, 0.45f)),
            Triple(aspect * 0.50f, 0.80f, floatArrayOf(1f, 0.90f, 0.25f)),
            Triple(aspect * 0.76f, 0.74f, floatArrayOf(0.30f, 0.90f, 1f)),
        )
        for ((bx, by, col) in bursts) {
            repeat(18) {
                val a = fxRng.nextFloat() * 6.283f
                val spd = 0.12f + fxRng.nextFloat() * 0.36f
                sparks += Spark(
                    bx, by, cos(a) * spd, sin(a) * spd + 0.06f,
                    0f, 0.75f + fxRng.nextFloat() * 0.45f, 0.015f,
                    col[0], col[1], col[2], gravity = 0.35f, star = true,
                )
            }
        }
    }

    private fun updateInPlay(dt: Float) {
        val b = batted ?: return
        val pl = plan
        if (!fielded) {
            b.step(dt)
            ball.set(b.position)
            ballSpin += dt * 30f
            pushTrail()
            checkTargets(b)
            if (pl != null && b.time >= pl.time) {
                fielded = true
                trail.clear()
                frame.sound.play(Sfx.MITT, 0.8f, pan(ball))
                if (pl.result == Fielding.Result.CATCH) {
                    callOut("Caught by the ${Fielding.POSITIONS[pl.fielder].name}!", advanceRunners = false)
                }
            }
        } else if (pl != null) {
            // The ball is in a glove: thrown to first on a ground ball, back to the infield on a hit.
            val since = b.time - pl.time
            b.step(dt) // keeps the clock running
            val glove = gloveOf(pl.fielder)
            val throwing = pl.result != Fielding.Result.CATCH
            val target = if (pl.result == Fielding.Result.HIT && !Fielding.POSITIONS[pl.fielder].infield) Fielding.base(2) else Fielding.base(1)
            val flight = if (pl.result == Fielding.Result.HIT && !Fielding.POSITIONS[pl.fielder].infield) {
                hypot(target.x - glove.x, target.z - glove.z) / config.throwSpeed
            } else pl.throwTime
            if (throwing && since > Fielding.TRANSFER && Fielding.POSITIONS[pl.fielder].name != "1B") {
                val k = ((since - Fielding.TRANSFER) / flight.coerceAtLeast(0.05f)).coerceIn(0f, 1f)
                ball.set(glove.x + (target.x - glove.x) * k, glove.y + (1.3f - glove.y) * k + sin(k * PI.toFloat()) * flight * 1.5f, glove.z + (target.z - glove.z) * k)
            } else {
                ball.set(glove)
            }
            if (!resultCalled && since > Fielding.TRANSFER + pl.throwTime) {
                if (pl.result == Fielding.Result.GROUND_OUT) callOut("Thrown out at first!", advanceRunners = true)
            }
        }
        if (!resultCalled && b.firstLanding != null && (pl == null || pl.result == Fielding.Result.HIT)) callHit(b, pl)
        val wait = if (b.homeRun) 2.4f else 1.6f
        if (resultCalled && stateTime - callTime > wait || stateTime > 9f) {
            if (!resultCalled) callHit(b, pl)
            setState(PitchState.RESULT)
        }
    }

    private fun callOut(sub: String, advanceRunners: Boolean) {
        resultCalled = true
        callTime = stateTime
        if (activeMode == Mode.STREAK) {
            livesLeft = (livesLeft - 1).coerceAtLeast(0)
            hitStreak = 0
            banner("OUT!", "$sub ($livesLeft ${if (livesLeft == 1) "life" else "lives"} left)", 1f, 0.5f, 0.4f, 1.8f)
            frame.sound.play(Sfx.AWW, 0.6f)
            return
        }
        banner("OUT!", sub, 1f, 0.5f, 0.4f, 2f)
        frame.sound.play(Sfx.AWW, 0.6f)
        applyPlay(rules.fieldedOut(advanceRunners))
    }

    private fun callHit(b: BattedBall, pl: Fielding.Plan?) {
        resultCalled = true
        callTime = stateTime
        val landing = b.firstLanding
        val fair = b.homeRun || (landing != null && Field.isFair(landing.x, landing.z))
        val feet = (b.carryDistance * Field.METERS_TO_FEET).toInt()
        if (!fair) {
            val tip = if ((lastContact?.timingError ?: 0f) < 0f) "a little later" else "a little earlier"
            if (activeMode == Mode.CLASSIC) {
                val play = rules.foul()
                banner("FOUL BALL", if (rules.strikes == 2) "Strike ${rules.strikes}. Swing $tip!" else "Swing $tip!", 1f, 0.8f, 0.4f, 1.6f)
                frame.sound.play(Sfx.AWW, 0.3f)
                applyPlay(play)
            } else {
                if (activeMode == Mode.DERBY) hrStreak = 0
                banner("FOUL BALL", "Swing $tip!", 1f, 0.8f, 0.4f, 1.4f)
                frame.sound.play(Sfx.AWW, 0.3f)
            }
            return
        }
        val bases = when {
            b.homeRun -> 4
            pl != null -> pl.bases
            else -> Fielding.basesFor(b.carryDistance, b.hitWall)
        }
        when (activeMode) {
            Mode.DERBY -> {
                val mult = if (bonusBall) 2 else 1
                rules.batter.hits++
                if (bases == 4) {
                    rules.batter.homeRuns++
                    hrStreak++
                    bestHrStreak = maxOf(bestHrStreak, hrStreak)
                    longestHrFeet = maxOf(longestHrFeet, feet)
                    val pts = (500 + feet + (hrStreak - 1) * 150) * mult
                    rules.batter.score += pts
                    score = rules.batter.score
                    val sub = if (hrStreak >= 2) "$feet ft  ·  $hrStreak HR streak!" else "$feet ft"
                    banner(if (bonusBall) "MONEY BALL HR!" else "HOME RUN!", sub, 1f, 0.85f, 0.2f, 2.4f)
                    floater("+$pts", aspect / 2f, 0.42f, 0.085f, 1f, 0.95f, 0.35f)
                    frame.sound.play(Sfx.BIG_CHEER)
                    frame.sound.play(Sfx.FANFARE, 0.8f)
                    confetti(aspect * 0.3f, 0.7f, 65)
                    confetti(aspect * 0.7f, 0.7f, 65)
                    triggerHomeRunFx()
                } else {
                    hrStreak = 0
                    val pts = 150 * mult
                    rules.batter.score += pts
                    score = rules.batter.score
                    banner("FAIR HIT", "$feet ft — swing higher for a HR!", 0.6f, 1f, 0.6f, 1.6f)
                    floater("+$pts", aspect / 2f, 0.42f, 0.07f, 0.8f, 1f, 0.7f)
                    frame.sound.play(Sfx.CHEER, 0.45f)
                }
                return
            }
            Mode.TARGETS -> {
                rules.batter.hits++
                if (bases == 4) {
                    rules.batter.homeRuns++
                    triggerHomeRunFx()
                }
                val pts = if (bases == 4) 150 else 50
                rules.batter.score += pts
                score = rules.batter.score
                if (!poppedThisPitch) {
                    banner(if (bases == 4) "HOME RUN!" else "NICE HIT!", "$feet ft — aim for the floating targets!", 0.65f, 0.95f, 1f, 1.5f)
                    floater("+$pts", aspect / 2f, 0.42f, 0.065f, 0.75f, 0.95f, 1f)
                }
                frame.sound.play(Sfx.CHEER, if (bases == 4) 0.7f else 0.35f)
                return
            }
            Mode.STREAK -> {
                val mult = if (bonusBall) 2 else 1
                rules.batter.hits++
                if (bases == 4) {
                    rules.batter.homeRuns++
                    longestHrFeet = maxOf(longestHrFeet, feet)
                }
                hitStreak++
                bestHitStreak = maxOf(bestHitStreak, hitStreak)
                val pts = (bases * 100 + hitStreak * 25) * mult
                rules.batter.score += pts
                score = rules.batter.score
                val titleTxt = if (bonusBall) "FIREBALL CRUSHED!" else if (bases == 4) "HOME RUN!" else "STREAK x$hitStreak!"
                banner(titleTxt, "$feet ft  ·  Heat Lv ${hitStreak + 1}", if (bonusBall) 1f else 0.55f, if (bonusBall) 0.55f else 1f, if (bonusBall) 0.2f else 0.6f, 1.9f)
                floater("+$pts", aspect / 2f, 0.42f, 0.08f, 1f, 0.95f, 0.4f)
                if (bases == 4 || bonusBall) {
                    frame.sound.play(Sfx.BIG_CHEER)
                    confetti(aspect * 0.5f, 0.7f, 60)
                    triggerHomeRunFx()
                } else {
                    frame.sound.play(Sfx.CHEER, 0.45f + bases * 0.1f)
                }
                return
            }
            Mode.CLASSIC -> {}
        }
        val play = rules.hit(bases)
        if (bases == 4) {
            longestHrFeet = maxOf(longestHrFeet, feet)
            banner("HOME RUN!", "$feet ft", 1f, 0.85f, 0.2f, 2.6f)
            frame.sound.play(Sfx.BIG_CHEER)
            frame.sound.play(Sfx.FANFARE, 0.8f)
            confetti(aspect * 0.3f, 0.7f, 60)
            confetti(aspect * 0.7f, 0.7f, 60)
            triggerHomeRunFx()
        } else {
            if (bases >= 2) celebrate = maxOf(celebrate, 0.5f)
            val sub = if (pl != null && Fielding.POSITIONS[pl.fielder].infield && bases == 1) "Beat the throw!" else "$feet ft"
            banner(play.kind.label, sub, 0.6f, 1f, 0.6f, 2f)
            frame.sound.play(Sfx.CHEER, 0.4f + bases * 0.15f)
        }
        applyPlay(play)
    }

    private fun checkTargets(b: BattedBall) {
        for (tg in targets) {
            if (tg.popped > 0f) continue
            if (b.position.distanceTo(tg.position) < tg.radius + config.targetReach) {
                tg.popped = 1e-3f
                targetsPopped++
                rules.batter.targets++
                val mult = if (activeMode == Mode.TARGETS) {
                    if (!poppedThisPitch) targetCombo++
                    poppedThisPitch = true
                    minOf(targetCombo, 5)
                } else 1
                val pts = tg.points * mult
                rules.batter.score += pts
                score = rules.batter.score
                if (tg.golden) celebrate = maxOf(celebrate, 0.65f)
                frame.sound.play(Sfx.POP, 1f, pan(tg.position))
                frame.sound.play(Sfx.CHIME, 0.8f)
                if (camera.project(tg.position, proj)) {
                    floater("+$pts", proj[0], proj[1] + 0.05f, 0.07f, 0.5f, 1f, 1f)
                    val tag = when {
                        tg.golden && mult > 1 -> "GOLDEN x$mult!"
                        tg.golden -> "GOLDEN STAR!"
                        mult > 1 -> "COMBO x$mult!"
                        else -> "BONUS!"
                    }
                    floater(tag, proj[0], proj[1] + 0.12f, 0.06f, 1f, 0.9f, 0.3f)
                    confetti(proj[0], proj[1], if (tg.golden) 70 else 35)
                }
            }
        }
    }

    private fun pan(p: Vec3) = (p.x / 30f).coerceIn(-1f, 1f)

    private fun overMessage(): String {
        if (rules.players.size > 1) {
            val w = rules.winner() ?: return "It's a tie!"
            return "Player ${w.number} wins!"
        }
        val me = rules.players[0]
        return when (activeMode) {
            Mode.DERBY -> when {
                me.homeRuns >= 5 -> "${me.homeRuns} HOME RUNS! Derby Champion!"
                me.homeRuns >= 1 -> "${me.homeRuns} HR · Longest $longestHrFeet ft!"
                else -> "Great swings! Try Derby again?"
            }
            Mode.TARGETS -> when {
                me.targets >= 8 -> "${me.targets} targets smashed! Sharpshooter!"
                me.targets > 0 -> "${me.targets} targets hit! Great aim!"
                else -> "Keep aiming for the floating targets!"
            }
            Mode.STREAK -> when {
                bestHitStreak >= 8 -> "$bestHitStreak-hit streak! Unstoppable!"
                bestHitStreak > 0 -> "Best streak: $bestHitStreak hits!"
                else -> "Tough heat! Step back up!"
            }
            Mode.CLASSIC -> when {
                me.homeRuns >= 2 -> "${me.homeRuns} HOME RUNS! Superstar!"
                me.runs > 0 -> "${me.runs} run${if (me.runs > 1) "s" else ""} and ${me.hits} hit${if (me.hits != 1) "s" else ""}!"
                me.hits > 0 -> "${me.hits} hit${if (me.hits != 1) "s" else ""}! Great swinging!"
                else -> "Nice try! Play again?"
            }
        }
    }

    override fun drawOverDetails() {
        if (!::rules.isInitialized) return super.drawOverDetails()
        if (rules.players.size == 1) {
            val me = rules.players[0]
            label("Score ${me.score}", aspect / 2f, 0.58f, 0.1f)
            val detail = when (activeMode) {
                Mode.DERBY -> "${me.homeRuns} HR   ·   Longest $longestHrFeet ft   ·   Best streak $bestHrStreak"
                Mode.TARGETS -> "${me.targets} targets   ·   ${me.hits} hits   ·   ${me.homeRuns} HR"
                Mode.STREAK -> "Best streak $bestHitStreak   ·   ${me.hits} hits   ·   ${me.homeRuns} HR"
                Mode.CLASSIC -> "${me.runs} R   ${me.hits} H   ${me.homeRuns} HR   ${me.targets} stars"
            }
            label(detail, aspect / 2f, 0.5f, 0.043f, 0.85f, 0.9f, 1f)
        } else {
            rules.players.forEachIndexed { i, pl ->
                val c = TEAM[i]
                val x = aspect / 2f + (i - (rules.players.size - 1) / 2f) * 0.55f
                label("Player ${pl.number}", x, 0.6f, 0.055f, c.r * 1.2f, c.g * 1.2f, c.b * 1.2f)
                label("${pl.score}", x, 0.52f, 0.08f)
            }
        }
    }

    // --- The cartoon batter and the fielders ------------------------------------------------

    /** Follows the player's hands: across the body = swing progress, up and down = bat height. */
    private fun updateBatterPose(dt: Float) {
        val input = frame.input
        val s = input.swings.last
        val fresh = s != null && (frame.nanoTime - s.nanos) / 1e9f < 0.6f && (input.hasBody || input.fingerDown)
        val goalP: Float
        val goalLevel: Float
        if (fresh && s != null) {
            val rel = (s.x - aspect / 2f) / s.scale
            goalP = ((0.7f - rel * side) / 1.4f).coerceIn(0f, 1f)
            goalLevel = s.level.coerceIn(-0.3f, 1.6f)
        } else {
            goalP = 0f
            goalLevel = 1f
        }
        swingProgress += (goalP - swingProgress) * approach(30f, dt)
        handLevel += (goalLevel - handLevel) * approach(12f, dt)
    }

    private fun updateFielders(dt: Float) {
        val pl = plan
        val b = batted
        val live = phase == Phase.PLAYING && pitchState == PitchState.IN_PLAY && b != null && pl != null
        for (i in fx.indices) {
            val home = Fielding.POSITIONS[i]
            var gx = home.x
            var gz = home.z
            if (live) {
                val t = b!!.time
                if (i == pl!!.fielder) {
                    // Run to where the ball will be, arriving just in time.
                    val d = hypot(pl.at.x - home.x, pl.at.z - home.z)
                    val go = (config.fielderSpeed * (t - Fielding.REACT).coerceAtLeast(0f)).coerceAtMost((d - 0.5f).coerceAtLeast(0f))
                    if (d > 1e-3f) {
                        gx = home.x + (pl.at.x - home.x) / d * go
                        gz = home.z + (pl.at.z - home.z) / d * go
                    }
                    fx[i] = gx; fz[i] = gz
                    continue
                }
                if (home.name == "1B" && Fielding.POSITIONS[pl.fielder].infield) {
                    // Cover the bag for the throw.
                    val first = Fielding.base(1)
                    gx = first.x - 0.5f; gz = first.z - 0.3f
                } else {
                    // Everyone else drifts toward the ball.
                    gx = home.x + (ball.x - home.x) * 0.15f
                    gz = home.z + (ball.z - home.z) * 0.15f
                }
            }
            val k = approach(if (live) 2.5f else 1.2f, dt)
            fx[i] += (gx - fx[i]) * k
            fz[i] += (gz - fz[i]) * k
        }
    }

    private fun gloveOf(i: Int) = tmp.set(fx[i] - 0.25f, 1.05f, fz[i])

    // --- Camera -----------------------------------------------------------------------------

    private fun updateCamera(dt: Float) {
        camera.aspect = aspect
        val follow = phase == Phase.PLAYING && batted != null && (pitchState == PitchState.IN_PLAY || pitchState == PitchState.RESULT)
        if (follow) {
            val dist = hypot(ball.x, ball.z)
            camGoalTarget.set(ball.x, ball.y * 0.85f + 0.5f, ball.z)
            camGoalPos.set(ball.x * 0.12f, 1.6f + minOf(ball.y, 25f) * 0.12f, -3.5f + minOf(dist, 50f) * 0.08f)
            camFovGoal = (PITCH_FOV - dist * 0.45f).coerceIn(24f, PITCH_FOV)
        } else {
            camGoalPos.set(0f, 1.25f, -3.0f)
            camGoalTarget.set(0f, 1.05f, Field.MOUND_Z)
            camFovGoal = PITCH_FOV
        }
        val k = approach(if (pitchState == PitchState.IN_PLAY) 5f else 2.5f, dt)
        camera.position.lerpTo(camGoalPos, k)
        camera.target.lerpTo(camGoalTarget, approach(if (pitchState == PitchState.IN_PLAY) 7f else 2.5f, dt))
        camera.fovDegrees += (camFovGoal - camera.fovDegrees) * k
        camera.update()
    }

    /** Puts the camera exactly at its pitch position (tests and the first frame). */
    fun snapCamera() {
        camera.aspect = aspect
        camera.position.set(0f, 1.25f, -3.0f)
        camera.target.set(0f, 1.05f, Field.MOUND_Z)
        camera.fovDegrees = PITCH_FOV
        camera.update()
    }

    private fun pushTrail() {
        trail.add(0, ball.copy())
        while (trail.size > TRAIL) trail.removeAt(trail.size - 1)
    }

    // --- Drawing ----------------------------------------------------------------------------

    override fun drawBackground() {
        field.use()
        field.set2f("uResolution", frame.widthPx.toFloat(), frame.heightPx.toFloat())
        field.set1f("uTime", frame.time)
        field.set3f("uCamPos", camera.position.x, camera.position.y, camera.position.z)
        field.set3f("uCamRight", camera.right.x, camera.right.y, camera.right.z)
        field.set3f("uCamUp", camera.up.x, camera.up.y, camera.up.z)
        field.set3f("uCamFwd", camera.forward.x, camera.forward.y, camera.forward.z)
        field.set1f("uTanHalfFov", camera.tanHalfFov)
        field.set1f("uAspect", aspect)
        field.set1f("uFenceR", Field.FENCE_RADIUS)
        field.set1f("uFenceH", Field.FENCE_HEIGHT)
        field.set4f("uBall", ball.x, ball.y, ball.z, if (ballVisible) 1f else 0f)
        field.set1f("uCelebrate", celebrate)
        gl.drawFullscreen()
    }

    /** Soft elliptical contact shadow on the field under a character so they look grounded in 3D. */
    private fun drawGroundShadow(x: Float, z: Float, radius: Float, alpha: Float = 0.34f) {
        if (!camera.project(tmp.set(x, 0.02f, z), proj)) return
        val s = radius * proj[3]
        if (s < 0.002f) return
        shape(Shapes.ROUND_RECT, proj[0], proj[1], s * 1.15f, 0.03f, 0.06f, 0.04f, alpha * 0.55f, p1 = 0.34f, p2 = 0.34f)
        shape(Shapes.ROUND_RECT, proj[0], proj[1], s * 0.78f, 0.02f, 0.04f, 0.03f, alpha, p1 = 0.34f, p2 = 0.34f)
    }

    override fun drawWorld() {
        if (!::config.isInitialized) config = BaseballConfig.of(difficulty)

        // Everything in the park, sorted far to near.
        val items = ArrayList<Item>(32)
        fun depthOf(x: Float, y: Float, z: Float) = if (camera.project(tmp.set(x, y, z), proj)) proj[2] else -1f

        depthOf(0f, 1f, Field.MOUND_Z + 0.3f).let { if (it > 0f) items += Item(it) { drawPitcher() } }
        val pl = plan
        for (i in fx.indices) {
            val d = depthOf(fx[i], 0.7f, fz[i])
            if (d <= 0f) continue
            val chasing = pl != null && i == pl.fielder && pitchState == PitchState.IN_PLAY && !fielded
            val hasBall = pl != null && i == pl.fielder && fielded && pitchState != PitchState.WAITING
            items += Item(d) { drawFigure(fx[i], fz[i], FIELD_TEAM, if (chasing) frame.time * 11f else -1f, gloveUp = hasBall || chasing) }
        }
        addRunners(items)
        for (tg in targets) {
            if (!camera.project(tg.position, proj)) continue
            val x = proj[0]; val y = proj[1]; val s = proj[3]; val d = proj[2]
            // Close to the camera (when it follows a long fly) targets would fill the screen.
            val size = (tg.radius * s).coerceIn(0.012f, 0.09f)
            val near = ((tg.radius * s - 0.09f) / 0.1f).coerceIn(0f, 1f)
            val popped = tg.popped
            items += Item(d) {
                val grow = 1f + popped * 2.5f
                val a = (1f - popped / 0.6f).coerceIn(0f, 1f) * (1f - near * 0.7f)
                val (r, g, b) = if (tg.golden) Triple(1f, 0.8f, 0.15f) else Triple(0.35f, 0.85f, 1f)
                shape(Shapes.GLOW, x, y, size * 2.5f * grow, r, g, b, 0.55f * a)
                val bob = sin(frame.time * 2.2f + tg.phase) * 0.12f
                if (image("target_${tg.points}", x, y, size * 2.3f * grow, a, angle = bob, flash = popped / 0.6f)) return@Item
                shape(Shapes.TARGET, x, y, size * grow, r, g, b, a, p1 = popped / 0.6f, p2 = if (tg.golden) 1f else 0f, angle = frame.time * 0.6f + tg.phase)
                if (popped == 0f && a > 0.5f) label("${tg.points}", x, y - size * 1.55f, (size * 0.8f).coerceIn(0.026f, 0.05f), r, g, b, a)
            }
        }
        if (ballVisible && camera.project(ball, proj)) {
            val bx = proj[0]; val by = proj[1]; val s = proj[3]
            val size = (Field.BALL_RADIUS * s).coerceAtLeast(0.006f)
            val isHardHit = batted != null && (lastContact?.quality ?: 0f) > 0.7f
            val (tr, tg, tb) = when {
                bonusBall && activeMode == Mode.DERBY -> Triple(1f, 0.86f, 0.22f)
                bonusBall -> Triple(1f, 0.42f, 0.14f)
                isHardHit -> Triple(1f, 0.94f, 0.48f)
                else -> Triple(0.75f, 1f, 0.45f)
            }
            val auraScale = if (bonusBall) 4.4f else if (isHardHit) 3.6f else 3.1f
            val auraAlpha = if (bonusBall) 0.65f else if (isHardHit) 0.5f else 0.36f
            items += Item(proj[2] - 0.05f) {
                // Smooth tapered ribbon comet trail with bright white core so fastballs & moonshots pop!
                for (i in 1 until trail.size) {
                    if (!camera.project(trail[i], proj)) continue
                    val k = (1f - i / trail.size.toFloat()).let { it * it }
                    val ts = (Field.BALL_RADIUS * proj[3]).coerceAtLeast(0.005f)
                    shape(Shapes.GLOW, proj[0], proj[1], ts * (if (bonusBall) 3.1f else 2.4f) * (0.4f + 0.6f * k), tr, tg, tb, (if (bonusBall) 0.46f else 0.3f) * k)
                    if (i < 6) shape(Shapes.DISC, proj[0], proj[1], ts * 0.55f * k, 1f, 1f, 0.9f, 0.35f * k)
                }
                shape(Shapes.GLOW, bx, by, size * auraScale, tr, tg, tb, auraAlpha)
                shape(Shapes.BALL, bx, by, size, 1f, if (bonusBall && activeMode == Mode.STREAK) 0.82f else 1f, if (bonusBall) 0.65f else 1f, 1f, p1 = ballSpin)
            }
        }
        val bd = depthOf(-0.8f * side, 0.9f, 0f)
        if (bd > 0f) items += Item(bd) { drawBatter() }
        items.sortByDescending { it.depth }
        items.forEach { it.draw() }

        // Expanding 3D contact shockwave ring when bat cracks the ball!
        shockPos?.let { sp ->
            if (shockAge < 0.42f && camera.project(sp, proj)) {
                val k = shockAge / 0.42f
                val ease = 1f - (1f - k) * (1f - k)
                val rad = (0.04f + ease * 0.19f) * (if (shockGold) 1.25f else 1f)
                val a = (1f - k) * 0.85f
                val (sr, sg, sb) = if (shockGold) Triple(1f, 0.9f, 0.3f) else Triple(1f, 1f, 0.9f)
                shape(Shapes.RING, proj[0], proj[1], rad, sr, sg, sb, a, p1 = 0.14f * (1f - k * 0.5f))
                if (k < 0.35f) shape(Shapes.GLOW, proj[0], proj[1], rad * 1.4f, sr, sg, sb, (1f - k / 0.35f) * 0.55f)
            }
        }

        // Subtle 3D strike-zone preview frame & closing timing ring over home plate.
        val p = pitch
        if (phase == Phase.PLAYING && pitchState == PitchState.PITCHED && p != null && !resultCalled && !swungThisPitch) {
            if (config.timingRing && camera.project(tmp.set(0f, 0.92f, 0f), proj)) {
                val zw = 0.28f * proj[3]
                val zh = 0.38f * proj[3]
                shape(Shapes.ROUND_RECT, proj[0], proj[1], zw, 1f, 1f, 1f, 0.08f, p1 = zh / zw, p2 = 0.08f, p3 = 0.7f)
            }
            if (config.timingRing && camera.project(p.plate, proj)) {
                val t = (frame.nanoTime - releaseNanos) / 1e9f
                val left = (p.timeToPlate - t).coerceAtLeast(0f)
                val ballSize = Field.BALL_RADIUS * proj[3]
                val k = (left / p.timeToPlate).coerceIn(0f, 1f)
                val size = ballSize * (1.35f + k * 4.8f)
                val near = 1f - k
                val inWindow = abs(t - p.timeToPlate) < config.timingWindow
                val (rr, rg, rb) = if (inWindow) Triple(0.45f, 1f, 0.45f) else Triple(1f, 1f - near * 0.55f, 0.28f)
                shape(Shapes.RING, proj[0], proj[1], size, rr, rg, rb, 0.38f + 0.58f * near, p1 = 0.13f)
                shape(Shapes.RING, proj[0], proj[1], ballSize * 1.35f, 1f, 1f, 1f, 0.35f, p1 = 0.1f)
                if (inWindow) label("SWING!", proj[0], proj[1] + size + 0.05f, 0.062f, 1f, 0.94f, 0.32f)
            }
        }

        // Contact sparks, cleat dust puffs, and Home Run sky fireworks!
        for (sp in sparks) {
            val a = (1f - sp.age / sp.life).coerceIn(0f, 1f)
            val sz = sp.size * (if (sp.star) 0.7f + 0.5f * a else 1.2f - 0.4f * a)
            if (sp.star) {
                shape(Shapes.GLOW, sp.x, sp.y, sz * 2.2f, sp.r, sp.g, sp.b, a * 0.45f)
                shape(Shapes.STAR, sp.x, sp.y, sz, sp.r, sp.g, sp.b, a, angle = sp.age * 6f)
            } else {
                shape(Shapes.DISC, sp.x, sp.y, sz, sp.r, sp.g, sp.b, a * 0.75f)
            }
        }

        if (phase == Phase.PLAYING && pitchState == PitchState.SWITCH && stateTime > 1.5f) {
            val pulse = 0.7f + 0.3f * sin(frame.time * 4f)
            label("Raise both hands (or tap) when you're ready", aspect / 2f, 0.42f, 0.05f, 1f, 1f, 1f, pulse)
        }
    }

    private class Item(val depth: Float, val draw: () -> Unit)

    /** Runners on base (or running after a play), in the batting team's color. */
    private fun addRunners(items: ArrayList<Item>) {
        if (!::rules.isInitialized) return
        val since = frame.time - movesAt
        val animating = since < MOVE_SECONDS && moves.isNotEmpty()
        val color = if (animating) movesColor else TEAM[rules.current]
        fun add(x: Float, z: Float, run: Float) {
            if (hypot(x, z) < 4f) return // too close to the camera at the plate
            if (!camera.project(tmp.set(x, 0.7f, z), proj)) return
            items += Item(proj[2]) { drawFigure(x, z, color, run, gloveUp = false) }
        }
        val arriving = if (animating) moves.map { it.to }.toSet() else emptySet()
        for (b in 1..3) {
            if (rules.bases[b - 1] && b !in arriving) {
                val base = Fielding.base(b)
                add(base.x - 0.8f, base.z - 0.4f, -1f)
            }
        }
        if (!animating) return
        val k = smooth(0f, 1f, since / MOVE_SECONDS)
        for (m in moves) {
            val n = m.to - m.from
            if (n <= 0) continue
            val along = k * n
            val j = along.toInt().coerceAtMost(n - 1)
            val f = along - j
            val a = Fielding.base(m.from + j)
            val b = Fielding.base(m.from + j + 1)
            val x = a.x + (b.x - a.x) * f
            val z = a.z + (b.z - a.z) * f
            add(x - 0.8f, z - 0.4f, if (k < 1f) frame.time * 11f else -1f)
        }
    }

    /** Projects a world point; false if it's behind the camera. */
    private fun at(p: Vec3, out: FloatArray) = camera.project(p, out)

    /** A stick between two world points, [radius] in meters. */
    private fun stick(a: Vec3, b: Vec3, radius: Float, c: Color, type: Int = Shapes.CAPSULE, alpha: Float = 1f) {
        if (!at(a, pa) || !at(b, pb)) return
        capsule(pa[0], pa[1], pb[0], pb[1], radius * (pa[3] + pb[3]) * 0.5f, c.r, c.g, c.b, alpha, type)
    }

    private fun ball3(p: Vec3, radius: Float, c: Color, alpha: Float = 1f) {
        if (!at(p, pa)) return
        shape(Shapes.DISC, pa[0], pa[1], radius * pa[3], c.r, c.g, c.b, alpha)
    }

    private fun v(x: Float, y: Float, z: Float) = Vec3(x, y, z)

    /**
     * The batter: a cartoon kid in full baseball uniform (raglan sleeves, crisp jersey number,
     * horizontal belt, team stirrup socks, two-tone cleats, batting gloves, glossy batting helmet,
     * ground shadow, and dynamic bat-swing swoosh ribbon) swinging live with the player.
     */
    private fun drawBatter() {
        val s = side
        val bx = -0.8f * s
        val p = swingProgress
        val playerIdx = if (::rules.isInitialized) rules.current else 0
        val jersey = TEAM[playerIdx]
        val dark = Color(jersey.r * 0.58f, jersey.g * 0.58f, jersey.b * 0.58f)
        val sleeve = Color(jersey.r * 0.78f, jersey.g * 0.78f, jersey.b * 0.78f)
        val trim = Color(0.98f, 0.98f, 0.99f)

        val phi = (p - 0.5f) * 4.2f
        val dhx = cos(phi) * s
        val dhz = sin(phi)
        val elev = 1.25f * (1f - smooth(0f, 0.42f, p)) + 0.65f * smooth(0.72f, 1f, p)
        // Hands up by the back shoulder while loaded, then at the swing height through the zone.
        val hy = HitJudge.batHeight(handLevel).let { it + (maxOf(it, 1.02f) - it) * (1f - smooth(0.08f, 0.42f, p)) }
        val hands = v(bx + dhx * 0.24f, hy, dhz * 0.24f)
        val tip = v(hands.x + dhx * cos(elev) * 0.8f, hands.y + sin(elev) * 0.8f, hands.z + dhz * cos(elev) * 0.8f)

        // Track recent bat arc snapshots while swinging fast to draw a dynamic motion-blur swoosh!
        val fastSwing = abs(p - lastSwingP) > 0.025f || frame.input.swings.current != null
        lastSwingP = p
        if (fastSwing) {
            batTrail.add(0, hands.copy() to tip.copy())
            while (batTrail.size > 5) batTrail.removeAt(batTrail.size - 1)
        } else if (batTrail.isNotEmpty()) {
            batTrail.removeAt(batTrail.size - 1)
        }

        val turn = p * 1.6f
        val hipTurn = p * 0.9f
        val sh = v(bx - 0.02f * s, 1.08f, 0f)
        val hip = v(bx - 0.04f * s, 0.68f, 0f)
        val fs = v(sh.x - s * sin(turn) * 0.17f, sh.y, sh.z + cos(turn) * 0.17f)
        val bs = v(sh.x + s * sin(turn) * 0.17f, sh.y, sh.z - cos(turn) * 0.17f)
        val fh = v(hip.x - s * sin(hipTurn) * 0.1f, hip.y, hip.z + cos(hipTurn) * 0.1f)
        val bh = v(hip.x + s * sin(hipTurn) * 0.1f, hip.y, hip.z - cos(hipTurn) * 0.1f)
        val stride = smooth(0.1f, 0.4f, p) * 0.1f
        val ff = v(bx + 0.03f * s, 0.05f, 0.3f + stride)
        val bf = v(bx - 0.03f * s, 0.05f + smooth(0.6f, 1f, p) * 0.06f, -0.28f)
        val fk = v((fh.x + ff.x) / 2f + 0.1f * s, 0.38f, (fh.z + ff.z) / 2f)
        val bk = v((bh.x + bf.x) / 2f + 0.08f * s + smooth(0.5f, 1f, p) * 0.08f * s, 0.36f, (bh.z + bf.z) / 2f)
        val fSockTop = v((fk.x + ff.x) * 0.5f, (fk.y + ff.y) * 0.5f + 0.04f, (fk.z + ff.z) * 0.5f)
        val bSockTop = v((bk.x + bf.x) * 0.5f, (bk.y + bf.y) * 0.5f + 0.04f, (bk.z + bf.z) * 0.5f)
        val fe = v((fs.x + hands.x) / 2f, (fs.y + hands.y) / 2f - 0.1f, (fs.z + hands.z) / 2f)
        val be = v((bs.x + hands.x) / 2f - 0.06f * s, (bs.y + hands.y) / 2f - 0.08f, (bs.z + hands.z) / 2f)
        val head = v(sh.x + 0.02f * s, sh.y + 0.21f, 0.02f)

        val pants = Color(0.95f, 0.95f, 0.97f)
        val skin = Color(0.96f, 0.78f, 0.62f)
        val hair = Color(0.28f, 0.17f, 0.10f)
        val shoe = Color(0.13f, 0.14f, 0.18f)
        val sole = Color(0.92f, 0.93f, 0.95f)
        val beltCol = Color(0.16f, 0.14f, 0.16f)

        // Ground shadow anchoring the batter cleanly inside the batter's box.
        drawGroundShadow(bx, 0.02f, 0.35f, 0.28f)

        // Far leg: white baseball pants, team-colored stirrup sock, and two-tone cleat.
        stick(fh, fk, 0.075f, pants)
        stick(fk, fSockTop, 0.066f, pants)
        stick(fSockTop, ff, 0.058f, dark)
        stick(v(ff.x, ff.y - 0.018f, ff.z), v(ff.x + 0.085f * s, ff.y - 0.018f, ff.z + 0.05f), 0.034f, sole)
        stick(ff, v(ff.x + 0.085f * s, ff.y, ff.z + 0.05f), 0.048f, shoe)

        // Far arm (raglan sleeve + forearm).
        stick(fs, fe, 0.062f, sleeve); stick(fe, hands, 0.048f, skin)

        // Neck & nape hair behind the jersey collar.
        stick(v(sh.x, sh.y - 0.02f, sh.z), v(head.x, head.y - 0.07f, head.z), 0.054f, skin)

        // White baseball pants pelvis + tucked-in jersey torso + crisp white collar trim.
        stick(fh, bh, 0.108f, pants)
        ball3(v(hip.x, hip.y - 0.01f, hip.z), 0.128f, pants)
        stick(v(hip.x, hip.y + 0.10f, hip.z), v(sh.x, sh.y - 0.04f, sh.z), 0.155f, jersey)
        // Subtle white collar ring at top of jersey.
        stick(v(sh.x - 0.04f * s, sh.y + 0.055f, sh.z - 0.07f), v(sh.x + 0.04f * s, sh.y + 0.055f, sh.z + 0.07f), 0.024f, trim)

        // Near leg: white baseball pants, team stirrup sock, and two-tone cleat.
        stick(bh, bk, 0.075f, pants)
        stick(bk, bSockTop, 0.066f, pants)
        stick(bSockTop, bf, 0.058f, dark)
        stick(v(bf.x, bf.y - 0.018f, bf.z), v(bf.x + 0.085f * s, bf.y - 0.038f, bf.z + 0.05f), 0.034f, sole)
        stick(bf, v(bf.x + 0.085f * s, bf.y - 0.02f, bf.z + 0.05f), 0.048f, shoe)

        // Crisp horizontal baseball belt + brass buckle spanning left-to-right across the waist.
        val beltY = hip.y + 0.055f
        stick(v(hip.x - 0.138f, beltY, hip.z - 0.04f), v(hip.x + 0.138f, beltY, hip.z - 0.04f), 0.025f, beltCol)
        stick(v(hip.x - 0.028f, beltY, hip.z - 0.048f), v(hip.x + 0.028f, beltY, hip.z - 0.048f), 0.027f, Color(0.96f, 0.83f, 0.28f))

        // Crisp jersey number on the batter's back during live play, hidden whenever the bat crosses in front of it.
        if (phase == Phase.PLAYING && at(v(sh.x - 0.04f * s, (sh.y + hip.y) * 0.54f, -0.02f), pa)) {
            val numX = pa[0]; val numY = pa[1]; val numScale = pa[3]
            var batClear = true
            if (at(hands, pb) && at(tip, pa)) {
                val ax = pb[0]; val ay = pb[1]; val bx2 = pa[0]; val by2 = pa[1]
                val dx = bx2 - ax; val dy = by2 - ay
                val len2 = dx * dx + dy * dy
                val tSeg = if (len2 > 1e-6f) (((numX - ax) * dx + (numY - ay) * dy) / len2).coerceIn(0f, 1f) else 0f
                val dist = hypot(numX - (ax + dx * tSeg), numY - (ay + dy * tSeg))
                if (dist < 0.105f) batClear = false
            }
            if (batClear) {
                label(if (playerIdx == 0) "7" else "2", numX, numY, (0.145f * numScale).coerceIn(0.03f, 0.09f), 1f, 1f, 1f, 0.94f)
            }
        }

        // Head, hair at nape, and glossy sculpted batting helmet (with specular highlight & visor brim).
        ball3(head, 0.112f, skin)
        ball3(v(head.x - 0.035f * s, head.y - 0.04f, head.z - 0.035f), 0.068f, hair)
        ball3(v(head.x - 0.012f * s, head.y + 0.045f, head.z - 0.01f), 0.118f, dark)
        // Glossy specular reflection arc on top-left of the batting helmet!
        ball3(v(head.x - 0.045f * s, head.y + 0.095f, head.z - 0.02f), 0.038f, Color(1f, 1f, 1f), 0.28f)
        // Sculpted ear flap + brim facing the pitcher (+z).
        ball3(v(head.x - 0.082f * s, head.y - 0.018f, head.z - 0.018f), 0.048f, dark)
        ball3(v(head.x - 0.098f * s, head.y - 0.018f, head.z - 0.02f), 0.016f, Color(0.08f, 0.08f, 0.1f)) // ear hole
        stick(v(head.x, head.y + 0.042f, head.z + 0.04f), v(head.x + 0.03f * s, head.y + 0.028f, head.z + 0.19f), 0.032f, dark)

        // Near arm (raglan sleeve + forearm) & padded batting gloves.
        stick(bs, be, 0.062f, sleeve); stick(be, hands, 0.048f, skin)
        ball3(v(hands.x - dhx * 0.03f, hands.y, hands.z - dhz * 0.03f), 0.048f, jersey) // wristband cuff
        ball3(hands, 0.056f, trim)

        // Sweeping motion-blur swoosh ribbon behind the bat barrel during fast swings!
        for (i in 1 until batTrail.size) {
            val (hPrev, tPrev) = batTrail[i]
            val k = (1f - i / batTrail.size.toFloat())
            stick(hPrev, tPrev, 0.075f * k, Color(1f, 0.94f, 0.58f), Shapes.GLOW_CAPSULE, 0.26f * k)
        }
        val swinging = frame.input.swings.current != null
        if (swinging) stick(hands, tip, 0.095f, Color(1f, 0.95f, 0.65f), Shapes.GLOW_CAPSULE, 0.4f)
        stick(v(hands.x - (tip.x - hands.x) * 0.12f, hands.y - (tip.y - hands.y) * 0.12f, hands.z - (tip.z - hands.z) * 0.12f), tip, 0.042f, Color(0.86f, 0.63f, 0.35f), Shapes.BAT)
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * A small cartoon player standing (or running, when [run] >= 0) on the field at ground
     * position (x, z), drawn a bit larger than life so they read on a TV.
     */
    private fun drawFigure(x: Float, z: Float, jersey: Color, run: Float, gloveUp: Boolean) {
        if (!camera.project(tmp.set(x, 0f, z), proj)) return
        val m = proj[3] * FIGURE_BOOST
        if (m < 0.002f) return
        val cx = proj[0]
        val cy = proj[1]
        val hop = if (run >= 0f) abs(sin(run)) * 0.12f else 0f
        // Ground contact shadow right under the fielder / runner (shrinks gently on a hop).
        drawGroundShadow(x, z, (0.55f - hop * 0.8f).coerceAtLeast(0.35f), 0.32f)
        if (jersey == FIELD_TEAM) {
            // Generated art when it ships: hops while running, reaches up for a catch.
            val tilt = if (run >= 0f) sin(run) * 0.12f else 0f
            val h = if (gloveUp) 1.5f else 1.3f
            if (image("fielder", cx, cy + (h / 2f + hop) * m, h * m, angle = tilt)) return
        }
        fun px(u: Float) = cx + u * m
        fun py(u: Float) = cy + u * m
        val w = 0.1f * m
        val pants = Color(0.93f, 0.93f, 0.95f)
        val skin = Color(0.96f, 0.78f, 0.62f)
        val swingLeg = if (run >= 0f) sin(run) * 0.22f else 0f
        val bob = if (run >= 0f) abs(sin(run)) * 0.05f else 0f
        val hipY = 0.7f + bob
        val shY = 1.12f + bob
        capsule(px(-0.08f), py(hipY), px(-0.1f + swingLeg), py(0.04f), w * 0.8f, pants.r, pants.g, pants.b)
        capsule(px(0.08f), py(hipY), px(0.1f - swingLeg), py(0.04f), w * 0.8f, pants.r, pants.g, pants.b)
        capsule(px(0f), py(hipY), px(0f), py(shY), w * 1.5f, jersey.r, jersey.g, jersey.b)
        // Arms: the glove hand is up when a catch is coming.
        val gy = if (gloveUp) shY + 0.3f else shY - 0.35f - swingLeg * 0.3f
        capsule(px(-0.16f), py(shY - 0.04f), px(-0.3f), py(gy), w * 0.6f, jersey.r, jersey.g, jersey.b)
        shape(Shapes.DISC, px(-0.32f), py(gy), w * 1.1f, 0.5f, 0.3f, 0.12f)
        capsule(px(0.16f), py(shY - 0.04f), px(0.28f), py(shY - 0.35f + swingLeg * 0.3f), w * 0.6f, jersey.r, jersey.g, jersey.b)
        val headY = shY + 0.2f
        shape(Shapes.DISC, px(0f), py(headY), 0.13f * m, skin.r, skin.g, skin.b)
        capsule(px(-0.12f), py(headY + 0.07f), px(0.12f), py(headY + 0.07f), 0.05f * m, jersey.r * 0.7f, jersey.g * 0.7f, jersey.b * 0.7f)
    }

    /** A friendly cartoon pitcher on the mound, built from sticks; winds up and throws. */
    private fun drawPitcher() {
        tmp.set(0f, 0f, Field.MOUND_Z + 0.3f)
        if (!camera.project(tmp, proj)) return
        val fx = proj[0]
        val fy = proj[1]
        val m = proj[3] * 1.3f // screen units per meter, drawn a bit larger than life to read on a TV
        if (m < 0.003f) return
        fun px(x: Float) = fx + x * m
        fun py(y: Float) = fy + (y + 0.25f) * m // standing on the mound
        // Windup: 0 idle, rises to 1 at release, then follows through.
        val wind = when {
            phase != Phase.PLAYING -> 0f
            pitchState == PitchState.WINDUP -> (stateTime / WINDUP_SECONDS).coerceIn(0f, 1f)
            pitchState == PitchState.PITCHED -> (1f + stateTime * 3f).coerceAtMost(1.6f)
            else -> 0f
        }
        val lean = if (wind <= 1f) sin(wind * PI.toFloat()) * 0.18f else -(wind - 1f) * 0.45f
        val lift = sin(wind.coerceAtMost(1f) * PI.toFloat()) * 0.12f
        // Ground shadow under the pitcher on the mound!
        drawGroundShadow(0f, Field.MOUND_Z + 0.3f, 0.65f, 0.34f)
        if (image("pitcher", px(0f), py(0.95f + lift), 1.95f * m, angle = lean)) return
        val w = 0.11f * m
        val skin = floatArrayOf(0.96f, 0.78f, 0.62f)
        val jersey = floatArrayOf(FIELD_TEAM.r, FIELD_TEAM.g, FIELD_TEAM.b)
        val pants = floatArrayOf(0.93f, 0.93f, 0.95f)

        val bob = sin(frame.time * 2f) * 0.01f
        val hipY = 0.95f
        val shoulderY = 1.45f + bob
        val kneeLift = sin((wind.coerceAtMost(1f)) * PI.toFloat()) * 0.35f
        // Legs
        capsule(px(-0.12f), py(hipY), px(-0.16f), py(0.05f), w * 0.9f, pants[0], pants[1], pants[2])
        capsule(px(0.12f), py(hipY), px(0.16f - kneeLift * 0.3f), py(0.05f + kneeLift), w * 0.9f, pants[0], pants[1], pants[2])
        // Body
        capsule(px(0f), py(hipY), px(0f), py(shoulderY), w * 1.7f, jersey[0], jersey[1], jersey[2])
        // Glove arm
        capsule(px(-0.2f), py(shoulderY - 0.05f), px(-0.4f), py(shoulderY - 0.35f + wind * 0.2f), w * 0.7f, jersey[0], jersey[1], jersey[2])
        shape(Shapes.DISC, px(-0.42f), py(shoulderY - 0.38f + wind * 0.2f), w * 1.3f, 0.45f, 0.27f, 0.12f)
        // Throwing arm swings back, up and over.
        val armA = (-0.6f - wind * 2.6f) // radians from pointing down-right
        val sx = 0.2f
        val ex = sx + cos(armA + 1.2f) * 0.22f
        val ey = shoulderY - 0.05f + sin(armA + 1.2f) * 0.22f
        val hx = ex + cos(armA + 1.6f) * 0.22f
        val hy = ey + sin(armA + 1.6f) * 0.22f
        capsule(px(sx), py(shoulderY - 0.05f), px(ex), py(ey), w * 0.7f, jersey[0], jersey[1], jersey[2])
        capsule(px(ex), py(ey), px(hx), py(hy), w * 0.6f, skin[0], skin[1], skin[2])
        if (pitchState == PitchState.WINDUP || pitchState == PitchState.WAITING || phase != Phase.PLAYING) {
            shape(Shapes.DISC, px(hx), py(hy), Field.BALL_RADIUS * m * 1.2f, 0.6f, 0.95f, 0.2f)
        }
        // Head and cap
        val headY = shoulderY + 0.22f
        shape(Shapes.DISC, px(0f), py(headY), 0.15f * m, skin[0], skin[1], skin[2])
        capsule(px(-0.13f), py(headY + 0.08f), px(0.13f), py(headY + 0.08f), 0.06f * m, jersey[0] * 0.7f, jersey[1] * 0.7f, jersey[2] * 0.7f)
        capsule(px(-0.05f), py(headY + 0.05f), px(0.2f), py(headY + 0.04f), 0.025f * m, jersey[0] * 0.6f, jersey[1] * 0.6f, jersey[2] * 0.6f)
        // Smile and eyes
        shape(Shapes.DISC, px(-0.05f), py(headY + 0.01f), 0.022f * m, 0.1f, 0.1f, 0.1f)
        shape(Shapes.DISC, px(0.05f), py(headY + 0.01f), 0.022f * m, 0.1f, 0.1f, 0.1f)
        capsule(px(-0.05f), py(headY - 0.07f), px(0.05f), py(headY - 0.07f), 0.015f * m, 0.5f, 0.15f, 0.15f)
    }

    // --- Scoreboard -------------------------------------------------------------------------

    override fun drawHud() {
        if (!::rules.isInitialized) return
        val cx = aspect / 2f
        val cy = 0.915f
        val half = 0.53f
        val hh = 0.068f
        val activeTeam = TEAM[rules.current]
        // Crisp TV broadcast navy scoreboard with subtle team-color top accent bar and divider.
        shape(Shapes.ROUND_RECT, cx, cy, half, 0.05f, 0.08f, 0.15f, 0.93f, p1 = hh / half, p2 = 0.025f / half, p3 = 1f)
        capsule(cx - half + 0.03f, cy + hh - 0.005f, cx + half - 0.03f, cy + hh - 0.005f, 0.0045f, activeTeam.r, activeTeam.g, activeTeam.b, 0.95f)
        capsule(cx + 0.03f, cy - hh + 0.015f, cx + 0.03f, cy + hh - 0.018f, 0.002f, 0.7f, 0.8f, 1f, 0.28f)

        // Players: name chip, score and primary stat; the batter's row is lit.
        val left = cx - half + 0.03f
        val rows = rules.players.size
        rules.players.forEachIndexed { i, pl ->
            val y = if (rows == 1) cy else cy + 0.028f - i * 0.056f
            val c = TEAM[i]
            val up = i == rules.current
            val a = if (up || rows == 1) 1f else 0.52f
            shape(Shapes.DISC, left + 0.012f, y, 0.012f, c.r, c.g, c.b, a)
            val name = if (rows == 1) "SCORE" else "P${pl.number}"
            labelLeft(name, left + 0.035f, y, 0.036f, 0.85f, 0.9f, 1f, a)
            labelLeft("${pl.score}", left + 0.035f + labelWidth(name, 0.036f) + 0.025f, y, 0.042f, 1f, 0.95f, 0.45f, a)
            val stat = when (activeMode) {
                Mode.CLASSIC -> "R ${pl.runs}"
                Mode.DERBY -> "HR ${pl.homeRuns}"
                Mode.TARGETS -> "TGT ${pl.targets}"
                Mode.STREAK -> "H ${pl.hits}"
            }
            labelLeft(stat, left + 0.35f, y, 0.034f, 0.78f, 1f, 0.82f, a)
            if (up && rows > 1) shape(Shapes.DISC, left - 0.012f, y, 0.006f, 1f, 0.95f, 0.45f, 0.95f)
        }

        if (activeMode == Mode.CLASSIC) {
            // Count: balls, strikes, outs.
            val cx2 = cx + 0.075f
            fun dots(label: String, y: Float, lit: Int, max: Int, r: Float, g: Float, b: Float) {
                labelLeft(label, cx2, y, 0.032f, 0.85f, 0.9f, 1f)
                for (i in 0 until max) {
                    val x = cx2 + 0.045f + i * 0.03f
                    if (i < lit) shape(Shapes.DISC, x, y, 0.0105f, r, g, b) else shape(Shapes.RING, x, y, 0.0105f, 0.6f, 0.65f, 0.75f, 0.6f, p1 = 0.25f)
                }
            }
            dots("B", cy + 0.038f, rules.balls, 3, 0.35f, 0.92f, 0.45f)
            dots("S", cy - 0.002f, rules.strikes, 2, 1f, 0.78f, 0.2f)
            dots("O", cy - 0.042f, rules.batter.outs, 2, 1f, 0.3f, 0.3f)

            // The bases diamond: lit gold where there's a runner.
            val dx = cx + half - 0.1f
            val dy = cy - 0.005f
            val gap = 0.028f
            val spots = listOf(dx + gap to dy, dx to dy + gap, dx - gap to dy)
            for (i in 0..2) {
                val (x, y) = spots[i]
                val on = rules.bases[i]
                if (on) shape(Shapes.GLOW, x, y, 0.034f, 1f, 0.85f, 0.25f, 0.45f)
                val (r, g, b) = if (on) Triple(1f, 0.88f, 0.28f) else Triple(0.32f, 0.38f, 0.5f)
                shape(Shapes.ROUND_RECT, x, y, 0.016f, r, g, b, if (on) 1f else 0.8f, p1 = 1f, p2 = 0.15f, angle = (PI / 4).toFloat())
            }
            shape(Shapes.ROUND_RECT, dx, dy - gap, 0.011f, 0.9f, 0.92f, 0.96f, 0.75f, p1 = 1f, p2 = 0.1f, angle = (PI / 4).toFloat())
        } else {
            val rx = cx + 0.275f
            when (activeMode) {
                Mode.DERBY -> {
                    label("HR DERBY", rx, cy + 0.026f, 0.036f, 1f, 0.86f, 0.28f)
                    val info = if (hrStreak >= 2) "LEFT $modePitchesLeft  ·  x$hrStreak HR" else "LEFT $modePitchesLeft  ·  ${longestHrFeet}ft"
                    label(info, rx, cy - 0.024f, 0.032f, 0.88f, 0.95f, 1f)
                }
                Mode.TARGETS -> {
                    label("TARGET BLITZ", rx, cy + 0.026f, 0.036f, 0.45f, 0.94f, 1f)
                    val info = "LEFT $modePitchesLeft  ·  x${targetCombo.coerceAtLeast(1)}"
                    label(info, rx, cy - 0.024f, 0.032f, 1f, 0.92f, 0.55f)
                }
                Mode.STREAK -> {
                    label("STREAK x$hitStreak", rx, cy + 0.026f, 0.036f, 1f, 0.58f, 0.28f)
                    val lx = cx + 0.12f
                    labelLeft("LIVES", lx, cy - 0.024f, 0.03f, 0.85f, 0.9f, 1f)
                    for (i in 0 until STREAK_LIVES) {
                        val dx = lx + 0.13f + i * 0.034f
                        if (i < livesLeft) {
                            shape(Shapes.DISC, dx, cy - 0.024f, 0.0115f, 1f, 0.35f, 0.35f)
                        } else {
                            shape(Shapes.RING, dx, cy - 0.024f, 0.0115f, 0.6f, 0.65f, 0.75f, 0.55f, p1 = 0.25f)
                        }
                    }
                }
                Mode.CLASSIC -> Unit
            }
        }

        // Under the board: sleek dark badge pill for bonus ball alerts or incoming pitch speed!
        val p = pitch
        val bonusActive = bonusBall && (pitchState == PitchState.WINDUP || pitchState == PitchState.PITCHED)
        val badgeY = cy - hh - 0.034f
        if (bonusActive) {
            val tag = if (activeMode == Mode.DERBY) "MONEY BALL · 2x POINTS!" else "FIREBALL · 2x POINTS!"
            val (r, g, b) = if (activeMode == Mode.DERBY) Triple(1f, 0.88f, 0.25f) else Triple(1f, 0.48f, 0.18f)
            val bw = labelWidth(tag, 0.038f) + 0.08f
            panel(cx, badgeY, bw, 0.052f, 0.02f, 0.18f, 0.08f, 0.06f, 0.88f, rim = 0.95f)
            label(tag, cx, badgeY, 0.038f, r, g, b)
        } else if (p != null && (pitchState == PitchState.PITCHED || pitchState == PitchState.RESULT && batted == null)) {
            val (r, g, b) = PITCH_COLORS[p.type.ordinal]
            val txt = "${p.type.label}  ${p.mph.toInt()} mph"
            val bw = labelWidth(txt, 0.036f) + 0.08f
            panel(cx, badgeY, bw, 0.05f, 0.02f, 0.05f, 0.08f, 0.15f, 0.82f, rim = 0.65f)
            label(txt, cx, badgeY, 0.036f, r, g, b)
        } else if (phase == Phase.PLAYING && rows > 1 && (pitchState == PitchState.WAITING || pitchState == PitchState.WINDUP)) {
            val txt = "Player ${rules.batter.number} at bat"
            val bw = labelWidth(txt, 0.034f) + 0.08f
            panel(cx, badgeY, bw, 0.048f, 0.02f, 0.05f, 0.08f, 0.15f, 0.78f, rim = 0.55f)
            label(txt, cx, badgeY, 0.034f, 0.92f, 0.95f, 1f)
        }
    }

    class Color(val r: Float, val g: Float, val b: Float)

    companion object {
        var DEBUG = false
        const val TARGETS = 3
        const val BLITZ_TARGETS = 6
        const val DERBY_PITCHES = 10
        const val TARGETS_PITCHES = 12
        const val STREAK_LIVES = 3
        /** Points on ordinary targets (golden ones are worth 300); each has its own badge art. */
        val TARGET_POINTS = intArrayOf(50, 100, 200)
        const val PITCH_FOV = 46f
        const val WAIT_SECONDS = 1.3f
        const val WINDUP_SECONDS = 1.1f
        const val RESULT_SECONDS = 1.6f
        const val SWITCH_TIMEOUT = 20f
        /** Extra wait for camera frames, which reach the game 50-150 ms after they happen. */
        const val LATE_GRACE = 0.2f
        const val TRAIL = 14
        const val FIGURE_BOOST = 1.5f
        const val MOVE_SECONDS = 1.4f
        val TEAM = listOf(Color(0.88f, 0.18f, 0.22f), Color(0.2f, 0.45f, 0.95f), Color(0.95f, 0.65f, 0.15f), Color(0.6f, 0.3f, 0.85f))
        val FIELD_TEAM = Color(0.12f, 0.55f, 0.32f)
        private val PITCH_COLORS = listOf(
            Triple(1f, 0.55f, 0.4f), Triple(0.7f, 0.85f, 1f), Triple(0.75f, 1f, 0.6f), Triple(0.9f, 0.9f, 0.5f),
        )
    }
}
