package com.openplay.games.goalie

import com.openplay.audio.Ambience
import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.Shapes
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import com.openplay.pose.Joint
import com.openplay.three.Camera3D
import com.openplay.three.Vec3
import com.openplay.util.approach
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Super Goalie 3D: first-person championship penalty defense!
 *
 * Stand inside the goal looking out over a ray-traced twilight stadium pitch while an animated
 * 3D striker blasts curving banana kicks, chip lobs, laser drives, and blazing 2x fireballs
 * straight at the net. Stretch both hands, step, jump, or dive to punch the ball back onto the
 * pitch with heroic glowing goalkeeper gloves!
 */
class SuperGoalieGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("goalie", "Super Goalie", settings, scores) {

    enum class Mode(val id: String, val label: String, val desc: String) {
        SHOOTOUT(
            "shootout", "10 Kicks",
            "World Cup penalty shootout — stop 10 shots to claim the trophy!\n" +
                "Stretch both hands, step, or jump to block curving shots & fireballs!",
        ),
        SURVIVAL(
            "survival", "Survival",
            "Endless keeper challenge with 3 lives — shots get faster every save!\n" +
                "Chain saves for huge streak bonuses before 3 goals slip past!",
        ),
        BLITZ(
            "blitz", "Fireball Blitz",
            "60-second rapid-fire barrage packed with 2x Blazing Fireballs!\n" +
                "Fast reflexes and diving double-hand saves rack up mega scores!",
        ),
    }

    enum class ShotType(val label: String, val points: Int, val fireball: Boolean = false) {
        DRIVE("POWER SHOT!", 100),
        CURVE("CURVEBALL!", 140),
        LOB("CHIP LOB!", 130),
        FIREBALL("2x FIREBALL!", 250, fireball = true),
    }

    enum class KickState { WINDUP, FLYING, SAVED, GOAL }

    private class Spark(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var age: Float, val r: Float, val g: Float, val b: Float,
    )

    private data class Tuning(
        val flightSeconds: Float,
        val curveStrength: Float,
        val gloveRadius: Float,
        val showTargetRing: Boolean,
        val windupSeconds: Float,
    )

    val mode: Mode
        get() = Mode.entries.firstOrNull { it.id == selectedModeId } ?: Mode.SHOOTOUT

    override val modeSectionLabel = "Match mode"
    override val difficultyHelp = "Tunes shot speed, curve bend, save reach & target ring hints."
    override val startModes = Mode.entries.map { ModeOption(it.id, it.label) }
    override val howToPlay: String get() = mode.desc
    override fun scoreKey(): String = if (mode == Mode.SHOOTOUT) id else "${id}_${mode.id}"
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nwith room to step wide, reach overhead, and dive low!"
    override val tagline = "3D stadium goalie saves"
    override val ambience = Ambience.BALLPARK
    override val backgroundMusicAsset = "music/goalie_pop.ogg"

    // Exposed state for HUD & tests.
    var kickState = KickState.WINDUP
        private set
    var shotType = ShotType.DRIVE
        private set
    var kicksFaced = 0
        private set
    var saves = 0
        private set
    var goalsAllowed = 0
        private set
    var streak = 0
        private set
    var bestStreak = 0
        private set

    // Live 3D soccer ball state in stadium meters (goal line at z = 0, penalty spot at z = 11 m).
    val ballPos = Vec3(0f, 0.25f, SPOT_Z)
    private val ballVel = Vec3()
    private val targetPos = Vec3()
    private val cam = Camera3D()
    private val tmp = Vec3()
    private val proj = FloatArray(4)
    private val ballTrailX = FloatArray(10)
    private val ballTrailY = FloatArray(10)
    private var ballTrailN = 0
    private val sparks = ArrayList<Spark>()
    private val fxRng = Random(6103)
    private lateinit var stadiumShader: GlProgram

    private var activeMode = Mode.SHOOTOUT
    private var tune = tuningFor(Difficulty.ROOKIE)
    private var stateTime = 0f
    private var flightT = 0f
    private var flightDur = 1.2f
    private var curveAmt = 0f
    private var lobApex = 0.6f
    private var ballSpin = 0f
    private var timeLeft = 60f
    private var celebrate = 0f
    private var goalFlash = 0f
    private var saveShake = 0f

    // Smoothed goalkeeper hands in screen coordinates (x in 0..aspect, y in 0..1).
    private var leftGloveX = 0.68f
    private var leftGloveY = 0.42f
    private var rightGloveX = 1.08f
    private var rightGloveY = 0.42f
    private var bodyCenterX = 0.88f
    private var bodyCenterY = 0.36f
    private var hasGloves = false

    private fun tuningFor(d: Difficulty) = when (d) {
        Difficulty.ROOKIE -> Tuning(1.38f, 0.7f, 0.145f, showTargetRing = true, windupSeconds = 1.25f)
        Difficulty.ALL_STAR -> Tuning(1.10f, 1.35f, 0.122f, showTargetRing = true, windupSeconds = 1.05f)
        Difficulty.PRO -> Tuning(0.86f, 2.0f, 0.102f, showTargetRing = false, windupSeconds = 0.85f)
    }

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        stadiumShader = gl.shaders.program("fullscreen.vert", "goalie.frag")
    }

    override fun startRound() {
        activeMode = mode
        tune = tuningFor(difficulty)
        kicksFaced = 0
        saves = 0
        goalsAllowed = 0
        streak = 0
        bestStreak = 0
        timeLeft = BLITZ_SECONDS
        celebrate = 0f
        goalFlash = 0f
        saveShake = 0f
        sparks.clear()
        ballTrailN = 0
        leftGloveX = aspect * 0.38f; leftGloveY = 0.44f
        rightGloveX = aspect * 0.62f; rightGloveY = 0.44f
        bodyCenterX = aspect * 0.5f; bodyCenterY = 0.36f
        startWindup()
    }

    private fun startWindup() {
        kickState = KickState.WINDUP
        stateTime = 0f
        ballTrailN = 0
        ballPos.set(0f, BALL_R, SPOT_Z)
        val fireChance = if (activeMode == Mode.BLITZ) 0.42f else 0.18f
        val r = rng.nextFloat()
        shotType = when {
            r < fireChance -> ShotType.FIREBALL
            r < fireChance + 0.30f -> ShotType.CURVE
            r < fireChance + 0.54f -> ShotType.LOB
            else -> ShotType.DRIVE
        }
        // Pick an exciting, reachable target inside the 3D goal mouth (x in -2.3..2.3, y in 0.42..2.05).
        val spreadX = when (difficulty) {
            Difficulty.ROOKIE -> 1.55f
            Difficulty.ALL_STAR -> 2.05f
            Difficulty.PRO -> 2.35f
        }
        val tx = (rng.nextFloat() * 2f - 1f) * spreadX
        val ty = when (shotType) {
            ShotType.LOB -> 1.55f + rng.nextFloat() * 0.52f
            else -> 0.48f + rng.nextFloat() * 1.48f
        }
        targetPos.set(tx, ty, GOAL_Z)
        curveAmt = if (shotType == ShotType.CURVE || shotType == ShotType.FIREBALL) {
            (if (rng.nextBoolean()) 1f else -1f) * tune.curveStrength
        } else 0f
        lobApex = if (shotType == ShotType.LOB) 1.55f else 0.55f
        val speedRamp = if (activeMode == Mode.SURVIVAL) (1f - minOf(saves, 14) * 0.025f) else 1f
        val typeMul = when (shotType) {
            ShotType.FIREBALL -> 0.88f
            ShotType.LOB -> 1.15f
            else -> 1f
        }
        flightDur = (tune.flightSeconds * speedRamp * typeMul).coerceAtLeast(0.62f)
    }

    override fun statusText(): String = when (activeMode) {
        Mode.SHOOTOUT -> "Saves $saves · ${minOf(kicksFaced + 1, SHOOTOUT_KICKS)}/$SHOOTOUT_KICKS"
        Mode.SURVIVAL -> "Saves $saves · ♥ ${(SURVIVAL_LIVES - goalsAllowed).coerceAtLeast(0)}"
        Mode.BLITZ -> "Saves $saves · ${timeLeft.toInt()} s"
    }

    override fun updateAlways(dt: Float) {
        val body = frame.input.body
        body.anchorOffsetX = 0f
        body.anchorY = 0.05f
        body.torsoOnScreen = 0.28f

        celebrate = (celebrate - dt * 1.35f).coerceAtLeast(0f)
        goalFlash = (goalFlash - dt * 1.8f).coerceAtLeast(0f)
        saveShake = (saveShake - dt * 4.5f).coerceAtLeast(0f)

        // Update 3D first-person goalkeeper camera looking out from inside the goal!
        val sx = sin(frame.time * 48f) * 0.05f * saveShake
        val sy = cos(frame.time * 42f) * 0.04f * saveShake
        cam.aspect = aspect
        cam.fovDegrees = 54f
        cam.position.set(sx, 1.35f + sy, -2.15f)
        cam.target.set(0f, 1.18f, 12f)
        cam.update()

        // Track goalkeeper gloves smoothly from wrists (or finger tap/drag).
        updateGloves(dt)

        for (s in sparks) {
            s.age += dt
            s.vy -= 1.2f * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
        }
        sparks.removeAll { it.age > 0.65f }
    }

    private fun updateGloves(dt: Float) {
        val input = frame.input
        val pose = input.pose
        if (pose != null) {
            fun mapX(u: Float) = (((u - 0.5f) * 1.48f) + 0.5f).coerceIn(0.05f, 0.95f) * aspect
            fun mapY(v: Float) = ((v - 0.14f) / 0.76f).coerceIn(0.08f, 0.92f)
            if (pose.visible(Joint.LEFT_WRIST)) {
                leftGloveX += (mapX(pose.x(Joint.LEFT_WRIST)) - leftGloveX) * approach(22f, dt)
                leftGloveY += (mapY(pose.y(Joint.LEFT_WRIST)) - leftGloveY) * approach(22f, dt)
                hasGloves = true
            }
            if (pose.visible(Joint.RIGHT_WRIST)) {
                rightGloveX += (mapX(pose.x(Joint.RIGHT_WRIST)) - rightGloveX) * approach(22f, dt)
                rightGloveY += (mapY(pose.y(Joint.RIGHT_WRIST)) - rightGloveY) * approach(22f, dt)
                hasGloves = true
            }
            if (pose.visible(Joint.LEFT_SHOULDER) && pose.visible(Joint.RIGHT_SHOULDER)) {
                bodyCenterX = mapX((pose.x(Joint.LEFT_SHOULDER) + pose.x(Joint.RIGHT_SHOULDER)) * 0.5f)
                bodyCenterY = mapY((pose.y(Joint.LEFT_SHOULDER) + pose.y(Joint.RIGHT_SHOULDER)) * 0.5f - 0.08f)
            }
        } else if (input.hasBody) {
            val b = input.body
            val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
            val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
            if (b.visible[lw]) {
                leftGloveX += (b.sx[lw] - leftGloveX) * approach(20f, dt)
                leftGloveY += (b.sy[lw] - leftGloveY) * approach(20f, dt)
                hasGloves = true
            }
            if (b.visible[rw]) {
                rightGloveX += (b.sx[rw] - rightGloveX) * approach(20f, dt)
                rightGloveY += (b.sy[rw] - rightGloveY) * approach(20f, dt)
                hasGloves = true
            }
            if (b.visible[ls] && b.visible[rs]) {
                bodyCenterX = (b.sx[ls] + b.sx[rs]) * 0.5f
                bodyCenterY = (b.sy[ls] + b.sy[rs]) * 0.5f - b.torsoOnScreen * 0.25f
            }
        } else if (input.fingerDown) {
            // Touch fallback: leap both gloves right to where you tap/drag!
            leftGloveX += ((input.fingerX - 0.055f) - leftGloveX) * approach(26f, dt)
            leftGloveY += (input.fingerY - leftGloveY) * approach(26f, dt)
            rightGloveX += ((input.fingerX + 0.055f) - rightGloveX) * approach(26f, dt)
            rightGloveY += (input.fingerY - rightGloveY) * approach(26f, dt)
            bodyCenterX = input.fingerX
            bodyCenterY = input.fingerY - 0.1f
            hasGloves = true
        }
    }

    override fun updatePlaying(dt: Float) {
        if (activeMode == Mode.BLITZ) {
            timeLeft -= dt
            if (timeLeft <= 0f) {
                timeLeft = 0f
                endRound(when {
                    saves >= 16 -> "Brick Wall! $saves blazing saves!"
                    saves >= 8 -> "Golden Gloves! $saves saves!"
                    else -> "$saves saves! Ready for rematch?"
                })
                return
            }
        }

        stateTime += dt
        when (kickState) {
            KickState.WINDUP -> {
                val windup = if (activeMode == Mode.BLITZ) tune.windupSeconds * 0.65f else tune.windupSeconds
                if (stateTime >= windup) {
                    kickState = KickState.FLYING
                    stateTime = 0f
                    flightT = 0f
                    kicksFaced++
                    frame.sound.play(Sfx.KICK, 0.85f)
                    if (shotType.fireball) {
                        banner("2x FIREBALL!", "BLOCK IT!", 1f, 0.62f, 0.18f, 0.75f)
                    }
                }
            }
            KickState.FLYING -> {
                flightT += dt / flightDur
                val u = flightT.coerceIn(0f, 1f)
                val x = targetPos.x * u + sin(u * PI.toFloat()) * curveAmt
                val y = BALL_R + (targetPos.y - BALL_R) * u + sin(u * PI.toFloat()) * lobApex
                val z = SPOT_Z + (GOAL_Z - SPOT_Z) * u
                ballPos.set(x, y, z)
                ballSpin += (14f + abs(curveAmt) * 8f) * dt

                if (cam.project(ballPos, proj)) {
                    pushTrail(proj[0], proj[1])
                    // Check heroic glove or diving torso save when the ball reaches the save window!
                    if (u >= 0.78f && checkSave(proj[0], proj[1])) {
                        onSave(proj[0], proj[1])
                        return
                    }
                }

                if (flightT >= 1.03f) {
                    onGoalAllowed()
                }
            }
            KickState.SAVED -> {
                // Rebound physics bouncing cleanly back onto the pitch!
                ballVel.y -= 9.8f * dt
                ballPos.x += ballVel.x * dt
                ballPos.y += ballVel.y * dt
                ballPos.z += ballVel.z * dt
                if (ballPos.y < BALL_R) {
                    ballPos.y = BALL_R
                    ballVel.y = abs(ballVel.y) * 0.55f
                }
                ballSpin -= 10f * dt
                if (stateTime >= (if (activeMode == Mode.BLITZ) 0.85f else 1.25f)) {
                    advanceOrEnd()
                }
            }
            KickState.GOAL -> {
                ballPos.z -= 4f * dt
                ballPos.y = (ballPos.y - 2.5f * dt).coerceAtLeast(BALL_R)
                if (stateTime >= (if (activeMode == Mode.BLITZ) 0.85f else 1.25f)) {
                    advanceOrEnd()
                }
            }
        }
    }

    private fun checkSave(bx: Float, by: Float): Boolean {
        if (!hasGloves) return false
        val r = tune.gloveRadius
        if (hypot(bx - leftGloveX, by - leftGloveY) <= r) return true
        if (hypot(bx - rightGloveX, by - rightGloveY) <= r) return true
        // Diving body/chest save (if the player stepped right in front of the ball!).
        if (frame.input.hasBody && hypot(bx - bodyCenterX, by - bodyCenterY) <= r * 0.92f) return true
        return false
    }

    private fun onSave(sx: Float, sy: Float) {
        kickState = KickState.SAVED
        stateTime = 0f
        saves++
        streak++
        bestStreak = maxOf(bestStreak, streak)
        celebrate = 1f
        saveShake = 0.75f

        // Punch the ball dramatically back up and out onto the field!
        ballVel.set(ballPos.x * 1.8f + (fxRng.nextFloat() - 0.5f) * 3f, 4.8f, 9.5f)

        val bonus = if (streak >= 3) minOf(streak, 8) * 25 else 0
        val pts = shotType.points + bonus
        addScore(pts, sx, sy + 0.08f, 0.45f, 1f, 0.65f)
        val title = when {
            shotType.fireball -> "SUPER SAVE!"
            streak >= 3 -> "GREAT SAVE! x$streak"
            else -> "SAVED!"
        }
        banner(title, if (bonus > 0) "+$pts (Streak Bonus!)" else shotType.label, 0.4f, 1f, 0.6f, 0.95f)
        frame.sound.play(if (shotType.fireball || streak >= 3) Sfx.CHEER else Sfx.CHIME, 0.8f)
        confetti(sx, sy, if (shotType.fireball) 45 else 24)
        repeat(14) {
            val a = fxRng.nextFloat() * PI.toFloat() * 2f
            val spd = 0.3f + fxRng.nextFloat() * 0.5f
            val r = if (shotType.fireball) 1f else 0.45f
            val g = if (shotType.fireball) 0.75f else 1f
            val b = if (shotType.fireball) 0.2f else 0.65f
            sparks += Spark(sx, sy, cos(a) * spd, sin(a) * spd + 0.1f, 0f, r, g, b)
        }
    }

    private fun onGoalAllowed() {
        kickState = KickState.GOAL
        stateTime = 0f
        goalsAllowed++
        streak = 0
        goalFlash = 1f
        frame.sound.play(Sfx.AWW, 0.7f)
        banner("GOAL!", "Shake it off — get the next one!", 1f, 0.42f, 0.35f, 0.95f)
    }

    private fun advanceOrEnd() {
        when (activeMode) {
            Mode.SHOOTOUT -> if (kicksFaced >= SHOOTOUT_KICKS) {
                endRound(when {
                    saves >= 9 -> "Golden Glove Legend! $saves / $SHOOTOUT_KICKS saves!"
                    saves >= 6 -> "Great keeping! $saves / $SHOOTOUT_KICKS saves!"
                    else -> "$saves of $SHOOTOUT_KICKS shots saved!"
                })
                return
            }
            Mode.SURVIVAL -> if (goalsAllowed >= SURVIVAL_LIVES) {
                endRound("Wall of Steel! $saves saves in a row!")
                return
            }
            Mode.BLITZ -> {}
        }
        startWindup()
    }

    private fun pushTrail(x: Float, y: Float) {
        val lim = ballTrailX.size
        if (ballTrailN < lim) {
            ballTrailX[ballTrailN] = x; ballTrailY[ballTrailN] = y; ballTrailN++
        } else {
            for (i in 0 until lim - 1) { ballTrailX[i] = ballTrailX[i + 1]; ballTrailY[i] = ballTrailY[i + 1] }
            ballTrailX[lim - 1] = x; ballTrailY[lim - 1] = y
        }
    }

    // --- Drawing --------------------------------------------------------------------------------

    override fun drawBackground() {
        stadiumShader.use()
        stadiumShader.set1f("uTime", frame.time)
        stadiumShader.set3f("uCamPos", cam.position.x, cam.position.y, cam.position.z)
        stadiumShader.set3f("uCamRight", cam.right.x, cam.right.y, cam.right.z)
        stadiumShader.set3f("uCamUp", cam.up.x, cam.up.y, cam.up.z)
        stadiumShader.set3f("uCamFwd", cam.forward.x, cam.forward.y, cam.forward.z)
        stadiumShader.set1f("uTanHalfFov", cam.tanHalfFov)
        stadiumShader.set1f("uAspect", aspect)
        val ballVis = if (phase == Phase.PLAYING) 1f else 0f
        stadiumShader.set4f("uBall", ballPos.x, ballPos.y, ballPos.z, ballVis)
        stadiumShader.set1f("uCelebrate", celebrate)
        stadiumShader.set1f("uGoalFlash", goalFlash)
        gl.drawFullscreen()
    }

    override fun drawWorld() {
        // 1. Animated 3D striker standing at the penalty spot (z = 11.8 m)!
        drawStriker()

        // 2. Subtle telegraphed save target ring on the goal plane while the shot is flying.
        if (phase == Phase.PLAYING && kickState == KickState.FLYING && tune.showTargetRing) {
            if (cam.project(targetPos, proj)) {
                val tx = proj[0]; val ty = proj[1]
                val shrink = (1.55f - flightT * 0.72f).coerceIn(0.75f, 1.55f)
                val cr = if (shotType.fireball) 1f else 0.35f
                val cg = if (shotType.fireball) 0.72f else 1f
                val cb = if (shotType.fireball) 0.2f else 0.75f
                shape(Shapes.RING, tx, ty, 0.088f * shrink, cr, cg, cb, 0.72f, p1 = 0.14f)
                shape(Shapes.GLOW, tx, ty, 0.11f, cr, cg, cb, 0.26f)
            }
        }

        // 3. Flying 3D soccer ball + fiery/curveball trail!
        if (phase == Phase.PLAYING) {
            drawSoccerBall()
        }

        // 4. Foreground 3D white stadium goal frame framing the goal mouth!
        drawGoalFrame()

        // 5. Heroic goalkeeper gloves tracked live to your hands!
        if (phase == Phase.PLAYING || phase == Phase.COUNTDOWN) {
            drawGloves()
        }

        // 6. Save shockwave sparks!
        for (s in sparks) {
            val a = (1f - s.age / 0.65f).coerceIn(0f, 1f)
            shape(Shapes.GLOW, s.x, s.y, 0.036f, s.r, s.g, s.b, a * 0.8f)
            shape(Shapes.DISC, s.x, s.y, 0.01f, 1f, 1f, 1f, a)
        }
    }

    private fun drawStriker() {
        val runStep = if (kickState == KickState.WINDUP) (stateTime / tune.windupSeconds).coerceIn(0f, 1f) else 1f
        val strikerZ = SPOT_Z + 2.4f - runStep * 1.95f
        tmp.set(-0.35f + runStep * 0.25f, 0.0f, strikerZ)
        if (!cam.project(tmp, proj)) return
        val sx = proj[0]; val sy = proj[1]; val sc = proj[3]
        val h = 1.65f * sc

        // Ground shadow under the striker.
        panel(sx, sy + h * 0.02f, h * 0.55f, h * 0.10f, h * 0.05f, 0f, 0f, 0f, 0.38f)

        // Athletic championship striker (crimson & gold kit, white shorts, striped socks, cleats)!
        val kickSwing = if (kickState == KickState.FLYING && flightT < 0.35f) 0.25f else sin(frame.time * 8f) * 0.05f * runStep
        val hipY = sy + h * 0.42f
        val kneeY = sy + h * 0.24f
        val shY = sy + h * 0.72f
        // Legs: white shorts -> tanned knees -> crimson socks -> dark cleats.
        capsule(sx - h * 0.07f, hipY, sx - h * 0.09f, kneeY, h * 0.055f, 0.96f, 0.96f, 0.98f)
        capsule(sx + h * 0.07f, hipY, sx + h * (0.10f + kickSwing * 0.45f), kneeY + h * kickSwing * 0.35f, h * 0.055f, 0.96f, 0.96f, 0.98f)
        capsule(sx - h * 0.09f, kneeY, sx - h * 0.10f, sy + h * 0.06f, h * 0.036f, 0.88f, 0.16f, 0.20f)
        capsule(sx + h * 0.10f + h * kickSwing * 0.45f, kneeY + h * kickSwing * 0.35f, sx + h * (0.13f + kickSwing), sy + h * (0.08f + kickSwing * 0.8f), h * 0.036f, 0.88f, 0.16f, 0.20f)
        panel(sx - h * 0.10f, sy + h * 0.045f, h * 0.11f, h * 0.055f, h * 0.025f, 0.12f, 0.14f, 0.18f, 1f)
        panel(sx + h * (0.13f + kickSwing), sy + h * (0.065f + kickSwing * 0.8f), h * 0.11f, h * 0.055f, h * 0.025f, 0.12f, 0.14f, 0.18f, 1f)
        // Jersey torso with golden V-collar & chest sash.
        panel(sx, (shY + hipY) * 0.52f, h * 0.25f, h * 0.30f, h * 0.08f, 0.88f, 0.14f, 0.18f, 1f, rim = 0.35f)
        capsule(sx - h * 0.10f, shY - h * 0.05f, sx + h * 0.10f, hipY + h * 0.07f, h * 0.026f, 1f, 0.86f, 0.24f)
        // Sleeves + forearms out for dynamic kicking balance!
        capsule(sx - h * 0.12f, shY - h * 0.02f, sx - h * 0.20f, shY - h * 0.10f, h * 0.046f, 0.88f, 0.14f, 0.18f)
        capsule(sx + h * 0.12f, shY - h * 0.02f, sx + h * 0.20f, shY - h * 0.08f, h * 0.046f, 0.88f, 0.14f, 0.18f)
        capsule(sx - h * 0.19f, shY - h * 0.09f, sx - h * 0.29f, shY - h * 0.18f, h * 0.032f, 0.95f, 0.78f, 0.62f)
        capsule(sx + h * 0.19f, shY - h * 0.07f, sx + h * 0.29f, shY - h * 0.13f, h * 0.032f, 0.95f, 0.78f, 0.62f)
        // Head + hair + eyes.
        val headY = shY + h * 0.15f
        shape(Shapes.DISC, sx, headY, h * 0.105f, 0.96f, 0.78f, 0.62f)
        shape(Shapes.DOME, sx, headY + h * 0.04f, h * 0.112f, 0.22f, 0.14f, 0.09f, p1 = 0.8f, p2 = -0.1f)
        shape(Shapes.DISC, sx - h * 0.032f, headY + h * 0.01f, h * 0.015f, 0.1f, 0.1f, 0.14f)
        shape(Shapes.DISC, sx + h * 0.032f, headY + h * 0.01f, h * 0.015f, 0.1f, 0.1f, 0.14f)
    }

    private fun drawSoccerBall() {
        // Glowing trajectory ribbon behind the ball!
        if (kickState == KickState.FLYING && ballTrailN >= 2) {
            val (tr, tg, tb) = when {
                shotType.fireball -> Triple(1f, 0.52f, 0.12f)
                shotType == ShotType.CURVE -> Triple(0.28f, 0.92f, 1f)
                else -> Triple(0.95f, 0.98f, 1f)
            }
            for (i in 1 until ballTrailN) {
                val frac = i.toFloat() / ballTrailN
                capsule(
                    ballTrailX[i - 1], ballTrailY[i - 1], ballTrailX[i], ballTrailY[i],
                    (if (shotType.fireball) 0.030f else 0.015f) * frac,
                    tr, tg, tb, frac * (if (shotType.fireball) 0.72f else 0.42f), Shapes.GLOW_CAPSULE,
                )
            }
        }

        if (!cam.project(ballPos, proj)) return
        val bx = proj[0]; val by = proj[1]; val sc = proj[3]
        val dia = (BALL_R * 2.5f * sc).coerceIn(0.025f, 0.30f)

        if (shotType.fireball && kickState == KickState.FLYING) {
            shape(Shapes.GLOW, bx, by, dia * 1.45f, 1f, 0.45f, 0.10f, 0.75f)
            shape(Shapes.GLOW, bx, by, dia * 0.95f, 1f, 0.92f, 0.30f, 0.65f)
        } else {
            shape(Shapes.GLOW, bx, by, dia * 0.85f, 0.9f, 0.98f, 1f, 0.28f)
        }

        if (!image("soccer_ball", bx, by, dia, angle = ballSpin)) {
            shape(Shapes.DISC, bx, by, dia * 0.5f, 0.96f, 0.97f, 0.98f)
            shape(Shapes.DISC, bx, by, dia * 0.2f, 0.12f, 0.12f, 0.15f)
        }
    }

    private fun drawGoalFrame() {
        // Crisp 3D white metallic crossbar & goalposts framing the camera edges!
        val postL = 0.04f; val postR = aspect - 0.04f; val barY = 0.865f
        // Subtle net corner diagonal mesh!
        for (i in 0..4) {
            val off = i * 0.028f
            capsule(postL, barY - off, postL + off + 0.04f, barY, 0.002f, 1f, 1f, 1f, 0.22f)
            capsule(postR, barY - off, postR - off - 0.04f, barY, 0.002f, 1f, 1f, 1f, 0.22f)
        }
        // White metallic goalposts & crossbar with specular highlight!
        capsule(postL, 0.0f, postL, barY, 0.018f, 0.92f, 0.94f, 0.97f, 0.95f)
        capsule(postR, 0.0f, postR, barY, 0.018f, 0.92f, 0.94f, 0.97f, 0.95f)
        capsule(postL, barY, postR, barY, 0.018f, 0.94f, 0.96f, 0.98f, 0.95f)
        capsule(postL, barY + 0.005f, postR, barY + 0.005f, 0.005f, 1f, 1f, 1f, 0.95f)
    }

    private fun drawGloves() {
        val gSize = 0.165f
        val pulse = if (kickState == KickState.FLYING && flightT > 0.65f) 1.08f else 1f
        // Left goalkeeper glove (mirrored horizontally so thumbs point inward naturally!).
        shape(Shapes.GLOW, leftGloveX, leftGloveY, gSize * 0.95f, 0.45f, 1f, 0.35f, 0.35f)
        if (!image("goalie_glove", leftGloveX, leftGloveY, gSize * pulse, flip = true, angle = 0.12f)) {
            shape(Shapes.HAND, leftGloveX, leftGloveY, gSize * 0.45f, 0.55f, 1f, 0.35f, p1 = 1f)
        }
        // Right goalkeeper glove!
        shape(Shapes.GLOW, rightGloveX, rightGloveY, gSize * 0.95f, 0.45f, 1f, 0.35f, 0.35f)
        if (!image("goalie_glove", rightGloveX, rightGloveY, gSize * pulse, flip = false, angle = -0.12f)) {
            shape(Shapes.HAND, rightGloveX, rightGloveY, gSize * 0.45f, 0.55f, 1f, 0.35f)
        }
    }

    override fun drawOverDetails() {
        label("Score $score", aspect * 0.5f, 0.58f, 0.1f)
        label("$saves saves   ·   $goalsAllowed goals allowed   ·   Best streak $bestStreak", aspect * 0.5f, 0.5f, 0.042f, 0.75f, 1f, 0.8f)
    }

    companion object {
        const val SPOT_Z = 11.0f
        const val GOAL_Z = 0.15f
        const val BALL_R = 0.24f
        const val SHOOTOUT_KICKS = 10
        const val SURVIVAL_LIVES = 3
        const val BLITZ_SECONDS = 60f
    }
}
