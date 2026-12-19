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
import com.openplay.three.Camera3D
import com.openplay.three.Vec3
import com.openplay.util.approach
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Home Run Derby for kids: a pitcher throws, the player swings an imaginary bat in front of the
 * camera, and the ball flies out over a 3D ballpark. Floating bonus targets over the outfield pay
 * extra when a batted ball goes through them. Ten pitches per game.
 *
 * The ballpark (grass, dirt, lines, fence, stands, sky, the ball's shadow) is one ray-traced
 * full-screen shader; everything else is projected sprites drawn back to front.
 */
class BaseballGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("baseball", "Home Run Derby", settings, scores) {

    override val howToPlay = "Stand back so the camera sees your whole body.\n" +
        "Hold your hands together like a bat, and swing\n" +
        "when the ball reaches you. Hit the stars for bonus points!"
    override val ambience = Ambience.BALLPARK

    enum class PitchState { WAITING, WINDUP, PITCHED, IN_PLAY, RESULT }

    var pitchState = PitchState.WAITING
        private set
    private var stateTime = 0f
    var pitchesThrown = 0
        private set
    var hits = 0
        private set
    var homeRuns = 0
        private set
    var targetsPopped = 0
        private set
    private var streak = 0

    var pitch: Pitch? = null
        private set
    var releaseNanos = 0L
        private set
    private var swungThisPitch = false
    private var mittPlayed = false
    var batted: BattedBall? = null
        private set
    var lastContact: Contact? = null
        private set
    private var resultCalled = false
    private var landedAt = -1f
    private var pendingSwing: com.openplay.pose.Swing? = null
    private var lastSwingSample: HandSample? = null

    private lateinit var config: BaseballConfig
    val targets = ArrayList<BonusTarget>()

    val camera = Camera3D()
    private val camGoalPos = Vec3()
    private val camGoalTarget = Vec3()
    private var camFovGoal = PITCH_FOV

    private val ball = Vec3()
    private var ballVisible = false
    private var ballSpin = 0f
    private val trail = ArrayList<Vec3>()

    private lateinit var field: GlProgram
    private val proj = FloatArray(4)
    private val tmp = Vec3()

    class BonusTarget(val home: Vec3, val golden: Boolean, val phase: Float) {
        val position = home.copy()
        var popped = 0f // > 0 while the pop animation plays
        val points get() = if (golden) 1000 else 250
        val radius get() = if (golden) 1.6f else 2.2f
    }

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        field = gl.shaders.program("fullscreen.vert", "ballpark.frag")
    }

    // --- Round flow -----------------------------------------------------------------------------

    override fun startRound() {
        config = BaseballConfig.of(difficulty)
        pitchesThrown = 0
        hits = 0
        homeRuns = 0
        targetsPopped = 0
        streak = 0
        targets.clear()
        repeat(TARGETS) { spawnTarget() }
        resetPitch()
    }

    private fun resetPitch() {
        pitch = null
        batted = null
        lastContact = null
        ballVisible = false
        trail.clear()
        swungThisPitch = false
        mittPlayed = false
        resultCalled = false
        landedAt = -1f
        pendingSwing = null
        setState(PitchState.WAITING)
    }

    private fun setState(s: PitchState) {
        pitchState = s
        stateTime = 0f
    }

    override fun statusText() = "Pitch ${(pitchesThrown).coerceAtLeast(1)} of ${settings.pitchesPerGame}"

    private fun spawnTarget() {
        val golden = rng.nextFloat() < 0.15f
        val spray = (rng.nextFloat() * 2f - 1f) * 32f
        val dist = 22f + rng.nextFloat() * 34f
        val h = 3.5f + rng.nextFloat() * 12f
        val a = Math.toRadians(spray.toDouble()).toFloat()
        targets += BonusTarget(Vec3(dist * sin(a), h, dist * cos(a)), golden, rng.nextFloat() * 6.28f)
    }

    override fun updateAlways(dt: Float) {
        if (!::config.isInitialized) config = BaseballConfig.of(difficulty)
        val t = frame.time
        for (tg in targets) {
            tg.position.set(tg.home.x + sin(t * 0.7f + tg.phase) * 0.8f, tg.home.y + sin(t * 1.3f + tg.phase) * 0.6f, tg.home.z)
            if (tg.popped > 0f) tg.popped += dt
        }
        targets.removeAll { it.popped > 0.6f }
        updateCamera(dt)

        // Swings: a whoosh for every swing, even between pitches.
        val input = frame.input
        for (s in input.newSamples) {
            val prev = input.swings.last
            val started = input.swings.add(s)
            if (started != null) frame.sound.play(Sfx.SWOOSH, 0.7f)
            if (phase == Phase.PLAYING && prev != null) onHandSample(prev, s)
            lastSwingSample = s
        }
    }

    override fun updatePlaying(dt: Float) {
        stateTime += dt
        when (pitchState) {
            PitchState.WAITING -> if (stateTime > WAIT_SECONDS) {
                if (pitchesThrown >= settings.pitchesPerGame) {
                    endRound(overMessage())
                    return
                }
                setState(PitchState.WINDUP)
            }
            PitchState.WINDUP -> if (stateTime > WINDUP_SECONDS) throwPitch()
            PitchState.PITCHED -> {
                val p = pitch ?: return
                val t = (frame.nanoTime - releaseNanos) / 1e9f
                p.positionAt(t, ball)
                ballSpin += dt * 25f
                pushTrail()
                if (!mittPlayed && ball.z < -0.9f) {
                    mittPlayed = true
                    ballVisible = false
                    frame.sound.play(Sfx.MITT)
                }
                // Camera frames arrive late, so wait a moment past the window before calling it.
                if (!resultCalled && t > p.timeToPlate + config.timingWindow + LATE_GRACE) {
                    resultCalled = true
                    streak = 0
                    if (swungThisPitch) {
                        banner("STRIKE!", "Swing and a miss", 1f, 0.45f, 0.35f, 1.6f)
                        frame.sound.play(Sfx.AWW, 0.5f)
                    } else {
                        banner("STRIKE!", "Swing when the ball gets to you", 1f, 0.45f, 0.35f, 1.6f)
                    }
                }
                if (resultCalled && mittPlayed) setState(PitchState.RESULT)
            }
            PitchState.IN_PLAY -> {
                val b = batted ?: return
                b.step(dt)
                ball.set(b.position)
                ballSpin += dt * 30f
                pushTrail()
                checkTargets(b)
                if (!resultCalled && b.firstLanding != null) callHit(b)
                // Don't wait for every roll to stop: a short look at where it landed is enough.
                val landedFor = if (b.firstLanding != null) stateTime - landedAt else 0f
                if (b.firstLanding != null && landedAt < 0f) landedAt = stateTime
                if (b.settled || landedFor > (if (b.homeRun) 2.2f else 1.4f) || stateTime > 6f) {
                    if (!resultCalled) callHit(b)
                    setState(PitchState.RESULT)
                }
            }
            PitchState.RESULT -> if (stateTime > RESULT_SECONDS) {
                // Popped targets come back for the next pitch.
                while (targets.size < TARGETS) spawnTarget()
                resetPitch()
            }
        }
    }

    private fun throwPitch() {
        pitchesThrown++
        val speed = config.minSpeed + rng.nextFloat() * (config.maxSpeed - config.minSpeed)
        val spread = config.locationSpread
        val plate = Vec3((rng.nextFloat() * 2f - 1f) * spread, 0.75f + (rng.nextFloat() * 2f - 1f) * spread * 0.8f, 0f)
        val curve = if (config.maxCurve > 0f && rng.nextFloat() < 0.4f) (rng.nextFloat() * 2f - 1f) * config.maxCurve else 0f
        pitch = Pitch(Vec3(-0.25f, 1.55f, Field.MOUND_Z - 0.8f), plate, speed, curve)
        releaseNanos = frame.nanoTime
        ballVisible = true
        trail.clear()
        frame.sound.play(Sfx.THROW, 0.8f)
        setState(PitchState.PITCHED)
    }

    /**
     * Every new hand position while a pitch is live is a chance to connect. When the bat has to
     * meet the ball, each sample's sweep is tested as it arrives. When timing is all that counts
     * (Rookie), a swing is judged at the moment the ball reaches the plate, or where it ended if
     * it finished early, so a swing that starts a bit early still connects squarely.
     */
    private fun onHandSample(prev: HandSample, cur: HandSample) {
        if (pitchState != PitchState.PITCHED || resultCalled) return
        val p = pitch ?: return
        val t = (cur.nanos - releaseNanos) / 1e9f
        val swing = frame.input.swings.current
        if (swing == null) {
            // A timing-only swing that ended before the ball arrived: judge where it finished.
            val done = pendingSwing
            if (done != null && done.finished) {
                pendingSwing = null
                val n = done.samples.size
                if (n >= 2) HitJudge.judge(p, releaseNanos, done, done.samples[n - 2], done.samples[n - 1], camera, config, rng)?.let { hit(p, it) }
            }
            return
        }
        if (t > p.timeToPlate - config.timingWindow) swungThisPitch = true
        if (!config.needsContact && t < p.timeToPlate) {
            pendingSwing = swing
            return
        }
        pendingSwing = null
        val contact = HitJudge.judge(p, releaseNanos, swing, prev, cur, camera, config, rng) ?: return
        hit(p, contact)
    }

    private fun hit(p: Pitch, c: Contact) {
        lastContact = c
        resultCalled = false
        val start = p.positionAt(c.pitchTime, Vec3())
        val b = BattedBall(start, c.exitSpeed, c.launchDegrees, c.sprayDegrees)
        // The camera frame that showed the contact arrived a little late: catch the ball up.
        val behind = ((frame.nanoTime - releaseNanos) / 1e9f - c.pitchTime).coerceIn(0f, 0.3f)
        b.step(behind)
        batted = b
        ballVisible = true
        trail.clear()
        frame.sound.play(if (c.quality > 0.6f) Sfx.CRACK else Sfx.TIP, 1f)
        setState(PitchState.IN_PLAY)
    }

    private fun callHit(b: BattedBall) {
        resultCalled = true
        val landing = b.firstLanding
        val fair = b.homeRun || (landing != null && Field.isFair(landing.x, landing.z))
        val feet = (b.carryDistance * Field.METERS_TO_FEET).roundToInt()
        val x = aspect / 2f
        if (!fair) {
            streak = 0
            banner("FOUL BALL", "Swing a little ${if (lastContact?.timingError ?: 0f < 0f) "later" else "earlier"}!", 1f, 0.8f, 0.4f, 1.6f)
            addScore(25, x, 0.45f)
            frame.sound.play(Sfx.AWW, 0.4f)
            return
        }
        hits++
        streak++
        val (name, points) = when {
            b.homeRun -> "HOME RUN!" to 500 + ((b.carryDistance - Field.FENCE_RADIUS).coerceAtLeast(0f) * 5f).toInt()
            b.carryDistance < 22f -> "SINGLE!" to 100
            b.carryDistance < 40f -> "DOUBLE!" to 200
            else -> "TRIPLE!" to 300
        }
        val bonus = if (streak >= 3) minOf(25 * (streak - 2), 100) else 0
        val sub = "$feet ft" + if (bonus > 0) "  ·  $streak in a row! +$bonus" else ""
        if (b.homeRun) {
            homeRuns++
            banner(name, sub, 1f, 0.85f, 0.2f, 2.6f)
            frame.sound.play(Sfx.BIG_CHEER)
            frame.sound.play(Sfx.FANFARE, 0.8f)
            confetti(aspect * 0.3f, 0.7f, 60)
            confetti(aspect * 0.7f, 0.7f, 60)
        } else {
            banner(name, sub, 0.6f, 1f, 0.6f, 2f)
            frame.sound.play(Sfx.CHEER, 0.4f + points / 600f)
        }
        addScore(points + bonus, x, 0.42f)
    }

    private fun checkTargets(b: BattedBall) {
        for (tg in targets) {
            if (tg.popped > 0f) continue
            if (b.position.distanceTo(tg.position) < tg.radius + config.targetReach) {
                tg.popped = 1e-3f
                targetsPopped++
                frame.sound.play(Sfx.POP, 1f, pan(tg.position))
                frame.sound.play(Sfx.CHIME, 0.8f)
                if (camera.project(tg.position, proj)) {
                    addScore(tg.points, proj[0], proj[1] + 0.05f, 0.5f, 1f, 1f)
                    floater(if (tg.golden) "GOLDEN STAR!" else "BONUS!", proj[0], proj[1] + 0.12f, 0.06f, 1f, 0.9f, 0.3f)
                    confetti(proj[0], proj[1], if (tg.golden) 70 else 35)
                } else {
                    score += tg.points
                }
            }
        }
    }

    private fun pan(p: Vec3) = (p.x / 30f).coerceIn(-1f, 1f)

    private fun overMessage() = when {
        homeRuns >= 3 -> "$homeRuns HOME RUNS! Superstar!"
        homeRuns > 0 -> "$hits hits, $homeRuns home run${if (homeRuns > 1) "s" else ""}!"
        hits > 0 -> "$hits hits! Great swinging!"
        else -> "Nice try! Play again?"
    }

    // --- Camera -----------------------------------------------------------------------------

    private fun updateCamera(dt: Float) {
        camera.aspect = aspect
        val b = batted
        if (pitchState == PitchState.IN_PLAY && b != null || (pitchState == PitchState.RESULT && b != null)) {
            val ball = b!!.position
            val dist = b.distanceFromPlate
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
        gl.drawFullscreen()
    }

    override fun drawWorld() {
        if (!::config.isInitialized) config = BaseballConfig.of(difficulty)
        drawPitcher()

        // Bonus targets and the ball, far to near.
        class Item(val depth: Float, val draw: () -> Unit)
        val items = ArrayList<Item>(targets.size + 1)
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
                shape(Shapes.GLOW, x, y, size * 2.4f * grow, r, g, b, 0.5f * a)
                shape(Shapes.TARGET, x, y, size * grow, r, g, b, a, p1 = popped / 0.6f, p2 = if (tg.golden) 1f else 0f, angle = frame.time * 0.6f + tg.phase)
            }
        }
        if (ballVisible && camera.project(ball, proj)) {
            val bx = proj[0]; val by = proj[1]; val s = proj[3]
            val size = (Field.BALL_RADIUS * s).coerceAtLeast(0.006f)
            items += Item(proj[2]) {
                // Comet trail so a fast ball is easy to follow.
                for (i in 1 until trail.size) {
                    if (!camera.project(trail[i], proj)) continue
                    val k = 1f - i / trail.size.toFloat()
                    shape(Shapes.GLOW, proj[0], proj[1], (Field.BALL_RADIUS * proj[3]).coerceAtLeast(0.006f) * 2.2f, 1f, 1f, 0.9f, 0.25f * k)
                }
                shape(Shapes.GLOW, bx, by, size * 3f, 1f, 1f, 0.85f, 0.35f)
                shape(Shapes.BALL, bx, by, size, 1f, 1f, 1f, 1f, p1 = ballSpin)
            }
        }
        items.sortByDescending { it.depth }
        items.forEach { it.draw() }

        // Timing cue: a ring over the plate that closes onto the ball as it arrives.
        val p = pitch
        if (config.timingRing && phase == Phase.PLAYING && pitchState == PitchState.PITCHED && p != null && !resultCalled) {
            val t = (frame.nanoTime - releaseNanos) / 1e9f
            val left = (p.timeToPlate - t).coerceAtLeast(0f)
            if (camera.project(p.plate, proj)) {
                val ballSize = Field.BALL_RADIUS * proj[3]
                val k = (left / p.timeToPlate).coerceIn(0f, 1f)
                val size = ballSize * (1.4f + k * 5f)
                val near = 1f - k
                shape(Shapes.RING, proj[0], proj[1], size, 1f, 1f - near * 0.6f, 0.3f, 0.35f + 0.6f * near, p1 = 0.12f)
                if (abs(t - p.timeToPlate) < config.timingWindow) label("SWING!", proj[0], proj[1] + size + 0.05f, 0.06f, 1f, 0.9f, 0.3f)
            }
        }

        // The ghost fades while the camera follows the ball, so it doesn't block the view.
        val following = pitchState == PitchState.IN_PLAY || (pitchState == PitchState.RESULT && batted != null)
        drawGhost(if (following && phase == Phase.PLAYING) 0.35f else if (phase == Phase.PLAYING || phase == Phase.COUNTDOWN) 1f else 0.6f)
        drawBat()
    }

    /** The bat in the player's hands (camera ghost or finger). */
    private fun drawBat() {
        val input = frame.input
        val s = input.swings.last ?: return
        val fresh = (frame.nanoTime - s.nanos) / 1e9f < 0.5f
        if (!fresh || (!input.hasBody && !input.fingerDown)) return
        val len = s.scale * HitJudge.BAT_LENGTH
        val x0 = s.x - s.dirX * s.scale * 0.12f
        val y0 = s.y - s.dirY * s.scale * 0.12f
        val x1 = s.x + s.dirX * len
        val y1 = s.y + s.dirY * len
        val swinging = input.swings.current != null
        if (swinging) capsule(x0, y0, x1, y1, s.scale * 0.16f, 1f, 0.95f, 0.7f, 0.35f, Shapes.GLOW_CAPSULE)
        capsule(x0, y0, x1, y1, s.scale * 0.065f, 0.85f, 0.62f, 0.35f, 1f, Shapes.BAT)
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
        val w = 0.11f * m
        val skin = floatArrayOf(0.96f, 0.78f, 0.62f)
        val jersey = floatArrayOf(0.85f, 0.15f, 0.2f)
        val pants = floatArrayOf(0.93f, 0.93f, 0.95f)

        // Windup: 0 idle, rises to 1 at release, then follows through.
        val wind = when {
            phase != Phase.PLAYING -> 0f
            pitchState == PitchState.WINDUP -> (stateTime / WINDUP_SECONDS).coerceIn(0f, 1f)
            pitchState == PitchState.PITCHED -> (1f + stateTime * 3f).coerceAtMost(1.6f)
            else -> 0f
        }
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
            shape(Shapes.DISC, px(hx), py(hy), Field.BALL_RADIUS * m * 1.2f, 1f, 1f, 1f)
        }
        // Head and cap
        val headY = shoulderY + 0.22f
        shape(Shapes.DISC, px(0f), py(headY), 0.15f * m, skin[0], skin[1], skin[2])
        capsule(px(-0.13f), py(headY + 0.08f), px(0.13f), py(headY + 0.08f), 0.06f * m, jersey[0] * 0.8f, jersey[1], jersey[2])
        capsule(px(-0.05f), py(headY + 0.05f), px(0.2f), py(headY + 0.04f), 0.025f * m, jersey[0] * 0.7f, jersey[1], jersey[2])
        // Smile and eyes
        shape(Shapes.DISC, px(-0.05f), py(headY + 0.01f), 0.022f * m, 0.1f, 0.1f, 0.1f)
        shape(Shapes.DISC, px(0.05f), py(headY + 0.01f), 0.022f * m, 0.1f, 0.1f, 0.1f)
        capsule(px(-0.05f), py(headY - 0.07f), px(0.05f), py(headY - 0.07f), 0.015f * m, 0.5f, 0.15f, 0.15f)
    }

    companion object {
        const val TARGETS = 3
        const val PITCH_FOV = 46f
        const val WAIT_SECONDS = 1.3f
        const val WINDUP_SECONDS = 1.1f
        const val RESULT_SECONDS = 1.6f
        /** Extra wait for camera frames, which reach the game 50-150 ms after they happen. */
        const val LATE_GRACE = 0.2f
        const val TRAIL = 10
    }
}
