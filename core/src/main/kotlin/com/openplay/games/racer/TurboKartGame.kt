package com.openplay.games.racer

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.Shapes
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import com.openplay.pose.Joint
import com.openplay.util.approach
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Turbo Kart Racer: a 3D arcade highway racer inspired by Mario Kart & Miniacs!
 *
 * Hold up an invisible steering wheel and rotate your hands (or lean left/right) to carve
 * through sweeping 3D curves, collect curving arcs of golden coins, hit glowing cyan boost
 * pads, overtake rival turbo karts, and raise both hands high when your Nitro tank fills to
 * unleash blazing supersonic NITRO BOOST!
 */
class TurboKartGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("racer", "Turbo Kart", settings, scores) {

    enum class Circuit(val id: String, val label: String, val theme: Float, val bpm: Float, val musicAsset: String, val desc: String) {
        COAST(
            "coast", "Sunset Coast", 0f, 146f, "music/racer_coast.ogg",
            "Steer an imaginary wheel (or lean) along the tropical sunset coast!\n" +
                "Grab coins, hit boost pads, pass rivals, and raise both hands for NITRO!",
        ),
        CANYON(
            "canyon", "Canyon Rush", 1f, 156f, "music/racer_canyon.ogg",
            "Carve through towering red-rock mesas at high speed!\n" +
                "Collect golden coin arcs and dodge cones to set a canyon record!",
        ),
        TOKYO(
            "tokyo", "Neon Tokyo", 2f, 164f, "music/racer_tokyo.ogg",
            "Midnight cyberpunk expressway with glowing neon curves!\n" +
                "Chain boost pads and overtake rivals under the city skyline!",
        ),
        TIME_TRIAL(
            "trial", "Boost Blitz", 0f, 174f, "music/racer_blitz.ogg",
            "Pure speed rush packed with extra boost pads & coin chains!\n" +
                "Keep your Nitro burning to hit supersonic top speed!",
        ),
    }

    enum class PropKind { COIN, BOOST_PAD, RIVAL, CONE }

    class RoadProp(
        val kind: PropKind,
        var roadU: Float,    // -0.72 .. +0.72 lateral lane position
        var z: Float,        // distance ahead of player (meters, 0..160)
        val speed: Float = 0f,
    ) {
        var resolved = false
    }

    private class Spark(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var age: Float, val r: Float, val g: Float, val b: Float,
    )

    private data class Tuning(
        val roundSeconds: Float,
        val cruiseSpeed: Float,
        val boostBonus: Float,
        val curveAmp: Float,
        val obstacleChance: Float,
    )

    val circuit: Circuit
        get() = Circuit.entries.firstOrNull { it.id == selectedModeId } ?: Circuit.COAST

    override val modeSectionLabel = "Circuit"
    override val difficultyHelp = "Tunes top speed, curve sharpness & rival traffic density."
    override val startModes = Circuit.entries.map { ModeOption(it.id, it.label) }
    override val howToPlay: String get() = circuit.desc
    override fun scoreKey(): String = if (circuit == Circuit.COAST) id else "${id}_${circuit.id}"
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nholding both hands up like a steering wheel (or lean to turn)!"
    override val tagline = "3D motion kart racing"

    // Exposed state for HUD & tests.
    val props = ArrayList<RoadProp>()
    var playerU = 0f
        private set
    var speedKmh = 120f
        private set
    var distanceMeters = 0f
        private set
    var coins = 0
        private set
    var passes = 0
        private set
    var nitroCharge = 0.5f
        private set
    var boostTime = 0f
        private set

    private lateinit var roadShader: GlProgram
    private val sparks = ArrayList<Spark>()
    private val fxRng = Random(5102)
    private var activeCircuit = Circuit.COAST
    private var tune = tuningFor(Difficulty.ROOKIE)
    private var timeLeft = 60f
    private var steerInput = 0f
    private var currentCurve = 0f
    private var spawnClock = 0f
    private var spinOut = 0f
    private var boostPulse = 0f
    private var standCenterX = Float.NaN
    private var standTorso = 0.26f

    private fun tuningFor(d: Difficulty) = when (d) {
        Difficulty.ROOKIE -> Tuning(60f, 52f, 26f, 0.55f, 0.24f)
        Difficulty.ALL_STAR -> Tuning(65f, 64f, 32f, 0.78f, 0.34f)
        Difficulty.PRO -> Tuning(70f, 76f, 38f, 1.0f, 0.44f)
    }

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        roadShader = gl.shaders.program("fullscreen.vert", "racer.frag")
    }

    override fun onPhaseChanged(phase: Phase) {
        val playing = phase == Phase.PLAYING
        settings.onMusicTrack?.invoke(if (playing) activeCircuit.musicAsset else null, playing)
    }

    override fun startRound() {
        activeCircuit = circuit
        tune = tuningFor(difficulty)
        props.clear()
        sparks.clear()
        playerU = 0f
        speedKmh = 110f
        distanceMeters = 0f
        coins = 0
        passes = 0
        nitroCharge = 0.6f
        boostTime = 0f
        timeLeft = tune.roundSeconds
        steerInput = 0f
        currentCurve = 0f
        spawnClock = 0.4f
        spinOut = 0f
        boostPulse = 0f
        standCenterX = Float.NaN
        // Seed an inviting coin arc + boost pad + rival right ahead!
        for (k in 0 until 4) props += RoadProp(PropKind.COIN, 0f, 32f + k * 7f)
        props += RoadProp(PropKind.BOOST_PAD, 0.55f, 74f)
        props += RoadProp(PropKind.RIVAL, -0.52f, 96f, speed = 28f)
    }

    override fun statusText() = "${speedKmh.toInt()} km/h · ${timeLeft.toInt()} s"

    override fun updateAlways(dt: Float) {
        val body = frame.input.body
        body.anchorOffsetX = 0f
        body.anchorY = 0.06f
        body.torsoOnScreen = 0.25f

        if (phase != Phase.PLAYING) {
            // Scenic rolling attract preview!
            distanceMeters += 36f * dt
            currentCurve = sin(frame.time * 0.45f) * 0.55f
        }
        boostPulse = (boostPulse - dt * 2.4f).coerceAtLeast(0f)

        for (s in sparks) {
            s.age += dt
            s.vy -= 0.8f * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
        }
        sparks.removeAll { it.age > 0.55f }
    }

    override fun updatePlaying(dt: Float) {
        timeLeft -= dt
        if (timeLeft <= 0f) {
            timeLeft = 0f
            endRound(when {
                passes >= 8 || coins >= 35 -> "Grand Prix Champion! ${distanceMeters.toInt()} m!"
                coins >= 15 -> "Awesome driving! $coins coins & $passes passes!"
                else -> "Great drive! ${distanceMeters.toInt()} m raced!"
            })
            return
        }

        // 1. Read intuitive dual steering: imaginary steering wheel rotation + torso lean + touch drag!
        var rawSteer = 0f
        var wantsNitro = false
        val input = frame.input
        if (input.hasBody) {
            val b = input.body
            val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
            val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
            if (b.visible[ls] && b.visible[rs]) {
                val cx = (b.sx[ls] + b.sx[rs]) * 0.5f
                if (standCenterX.isNaN()) {
                    standCenterX = cx
                    standTorso = b.torsoOnScreen.coerceAtLeast(0.12f)
                }
                val lean = ((cx - standCenterX) / (standTorso * 0.72f)).coerceIn(-1.2f, 1.2f)
                rawSteer += lean * 0.75f
            }
            if (b.visible[lw] && b.visible[rw]) {
                // Steering wheel tilt: left hand higher tilts wheel clockwise -> steer right!
                val wheelTilt = ((b.sy[lw] - b.sy[rw]) / (standTorso * 0.55f)).coerceIn(-1.2f, 1.2f)
                rawSteer += wheelTilt * 0.85f
                if (b.handsUp()) wantsNitro = true
            }
        } else if (input.fingerDown) {
            rawSteer = ((input.fingerX / aspect) * 2f - 1f).coerceIn(-1f, 1f) * 1.25f
            if (input.fingerY > 0.72f) wantsNitro = true
        }
        steerInput += (rawSteer.coerceIn(-1.2f, 1.2f) - steerInput) * approach(10f, dt)

        // Trigger Nitro Boost when meter >= 60% and player raises both hands!
        if (wantsNitro && nitroCharge >= 0.6f && boostTime <= 0f) {
            triggerBoost(3.2f, "NITRO BOOST!")
            nitroCharge = 0f
        }

        // 2. Smooth winding 3D road curves & kart speed physics.
        val targetCurve = (sin(distanceMeters * 0.0085f) * 0.65f + sin(distanceMeters * 0.019f + 1.2f) * 0.35f) * tune.curveAmp
        currentCurve += (targetCurve - currentCurve) * approach(2.5f, dt)

        boostTime = (boostTime - dt).coerceAtLeast(0f)
        spinOut = (spinOut - dt).coerceAtLeast(0f)

        val offRoad = abs(playerU) > 0.96f
        val targetWorldSpeed = when {
            spinOut > 0f -> tune.cruiseSpeed * 0.45f
            boostTime > 0f -> tune.cruiseSpeed + tune.boostBonus
            offRoad -> tune.cruiseSpeed * 0.72f
            else -> tune.cruiseSpeed
        }
        val worldSpeed = speedKmh / 2.6f
        val nextWorldSpeed = worldSpeed + (targetWorldSpeed - worldSpeed) * approach(3.5f, dt)
        speedKmh = nextWorldSpeed * 2.6f
        distanceMeters += nextWorldSpeed * dt

        // Centrifugal curve pull gently nudges you outward, steering carves cleanly back!
        val centrifugal = -currentCurve * (nextWorldSpeed / 70f) * 0.42f
        playerU = (playerU + (steerInput * 1.65f + centrifugal) * dt).coerceIn(-1.18f, 1.18f)

        // Passive distance score + exhaust drift sparks!
        if (boostTime > 0f && fxRng.nextFloat() < dt * 28f) {
            val side = if (fxRng.nextBoolean()) -0.055f else 0.055f
            sparks += Spark(
                aspect * 0.5f + side, 0.16f,
                side * 2.5f + (fxRng.nextFloat() - 0.5f) * 0.18f, -0.15f - fxRng.nextFloat() * 0.12f,
                0f, 0.25f, 0.92f, 1f,
            )
        }

        // 3. Spawn curving coin arcs, boost pads, rival karts, and traffic cones.
        spawnClock -= dt
        if (spawnClock <= 0f) {
            spawnClock = if (activeCircuit == Circuit.TIME_TRIAL) 0.85f else 1.05f
            spawnWave()
        }

        // 4. Advance props & check 3D collisions at player kart z = PLAYER_Z.
        for (p in props) {
            val relSpeed = nextWorldSpeed - p.speed
            p.z -= relSpeed * dt
            if (p.resolved) continue

            if (p.z <= PLAYER_Z + 2.2f && p.z >= PLAYER_Z - 2.0f) {
                val du = abs(p.roadU - playerU)
                when (p.kind) {
                    PropKind.COIN -> if (du < 0.30f) {
                        p.resolved = true
                        coins++
                        nitroCharge = (nitroCharge + 0.14f).coerceAtMost(1f)
                        addScore(50, aspect * 0.5f, 0.32f, 1f, 0.92f, 0.3f)
                        frame.sound.play(Sfx.POP, 0.65f, p.roadU.coerceIn(-1f, 1f))
                        burstSparks(aspect * 0.5f, 0.24f, 1f, 0.9f, 0.3f, 8)
                    }
                    PropKind.BOOST_PAD -> if (du < 0.34f) {
                        p.resolved = true
                        triggerBoost(2.6f, "TURBO PAD!")
                        addScore(100, aspect * 0.5f, 0.36f, 0.25f, 1f, 0.95f)
                    }
                    PropKind.RIVAL -> if (du < 0.30f && p.z in (PLAYER_Z - 1.2f)..(PLAYER_Z + 1.8f)) {
                        p.resolved = true
                        if (boostTime > 0f) {
                            passes++
                            addScore(200, aspect * 0.5f, 0.38f, 0.45f, 1f, 0.7f)
                            floater("TURBO PASS! +200", aspect * 0.5f, 0.48f, 0.05f, 0.45f, 1f, 0.75f)
                            frame.sound.play(Sfx.CHIME, 0.8f)
                            burstSparks(aspect * 0.5f, 0.28f, 0.3f, 0.95f, 1f, 14)
                        } else {
                            spinOut = 0.75f
                            frame.sound.play(Sfx.BONK, 0.75f)
                            floater("BUMP!", aspect * 0.5f, 0.45f, 0.055f, 1f, 0.45f, 0.3f)
                        }
                    }
                    PropKind.CONE -> if (du < 0.25f && p.z in (PLAYER_Z - 1.0f)..(PLAYER_Z + 1.6f)) {
                        p.resolved = true
                        if (boostTime > 0f) {
                            addScore(75, aspect * 0.5f, 0.35f, 1f, 0.7f, 0.25f)
                            frame.sound.play(Sfx.CRACK, 0.6f)
                            burstSparks(aspect * 0.5f, 0.25f, 1f, 0.55f, 0.15f, 10)
                        } else {
                            spinOut = 0.65f
                            frame.sound.play(Sfx.THUD, 0.75f)
                            floater("WATCH OUT!", aspect * 0.5f, 0.45f, 0.05f, 1f, 0.55f, 0.3f)
                        }
                    }
                }
            } else if (!p.resolved && p.kind == PropKind.RIVAL && p.z < PLAYER_Z - 2.0f) {
                // Clean overtake!
                p.resolved = true
                passes++
                nitroCharge = (nitroCharge + 0.22f).coerceAtMost(1f)
                addScore(150, aspect * 0.5f, 0.38f, 0.45f, 1f, 0.68f)
                floater("CLEAN PASS! +150", aspect * 0.5f, 0.46f, 0.048f, 0.45f, 1f, 0.75f)
                frame.sound.play(Sfx.SWOOSH, 0.7f)
            }
        }
        props.removeAll { it.z < -4f || (it.resolved && it.kind != PropKind.RIVAL) }
    }

    private fun triggerBoost(seconds: Float, callout: String) {
        boostTime = maxOf(boostTime, seconds)
        boostPulse = 1f
        frame.sound.play(Sfx.FANFARE, 0.55f)
        banner(callout, "${(speedKmh + 60f).toInt()} km/h!", 0.25f, 0.96f, 1f, 1.0f)
        burstSparks(aspect * 0.5f, 0.20f, 0.25f, 0.95f, 1f, 16)
    }

    private fun spawnWave() {
        val lanes = floatArrayOf(-0.62f, 0f, 0.62f)
        val roll = rng.nextFloat()
        val boostProb = if (activeCircuit == Circuit.TIME_TRIAL) 0.28f else 0.16f
        when {
            roll < boostProb -> {
                val lane = lanes[rng.nextInt(3)]
                props += RoadProp(PropKind.BOOST_PAD, lane, SPAWN_Z)
                props += RoadProp(PropKind.COIN, lane, SPAWN_Z + 12f)
                props += RoadProp(PropKind.COIN, lane, SPAWN_Z + 20f)
            }
            roll < boostProb + tune.obstacleChance -> {
                val obsLane = lanes[rng.nextInt(3)]
                val isRival = rng.nextFloat() < 0.62f
                props += if (isRival) {
                    RoadProp(PropKind.RIVAL, obsLane, SPAWN_Z, speed = tune.cruiseSpeed * 0.48f)
                } else {
                    RoadProp(PropKind.CONE, obsLane, SPAWN_Z)
                }
                // Place helpful coins in a safe passing lane!
                val safeLane = lanes.first { abs(it - obsLane) > 0.3f }
                for (k in 0 until 3) props += RoadProp(PropKind.COIN, safeLane, SPAWN_Z - 6f + k * 7f)
            }
            else -> {
                // Curving golden coin chain!
                val startLane = lanes[rng.nextInt(3)]
                val endLane = lanes[rng.nextInt(3)]
                for (k in 0 until 4) {
                    val t = k / 3f
                    props += RoadProp(PropKind.COIN, startLane + (endLane - startLane) * t, SPAWN_Z + k * 7f)
                }
            }
        }
    }

    private fun burstSparks(x: Float, y: Float, r: Float, g: Float, b: Float, count: Int) {
        repeat(count) {
            val a = fxRng.nextFloat() * PI.toFloat() * 2f
            val spd = 0.25f + fxRng.nextFloat() * 0.45f
            sparks += Spark(x, y, cos(a) * spd, sin(a) * spd + 0.15f, 0f, r, g, b)
        }
    }

    /** Projects (roadU, z) onto screen coordinates matching racer.frag's exact highway curve! */
    private fun projectRoad(roadU: Float, z: Float): FloatArray? {
        if (z < 1.2f || z > SPAWN_Z + 30f) return null
        val p = (0.62f / z).coerceIn(0.0025f, HORIZON_Y)
        val sy = HORIZON_Y - p
        val depthNorm = (1f - p / HORIZON_Y).coerceIn(0f, 1f)
        val curveShift = currentCurve * depthNorm * depthNorm * 0.42f
        val roadCenterUv = 0.5f + curveShift - playerU * (1f - depthNorm) * 0.34f
        val roadHalfUv = 0.48f * (1f - depthNorm) + 0.022f * depthNorm
        val sx = (roadCenterUv + roadU * roadHalfUv) * aspect
        val scale = (roadHalfUv / 0.48f).coerceIn(0.04f, 1.2f)
        return floatArrayOf(sx, sy, scale, depthNorm)
    }

    // --- Drawing --------------------------------------------------------------------------------

    override fun drawBackground() {
        roadShader.use()
        roadShader.set1f("uTime", frame.time)
        roadShader.set1f("uAspect", aspect)
        roadShader.set1f("uScroll", distanceMeters * 0.42f)
        roadShader.set1f("uPlayerX", playerU)
        roadShader.set1f("uCurve", currentCurve)
        roadShader.set1f("uBoost", if (boostTime > 0f) 1f else boostPulse)
        roadShader.set1f("uTheme", activeCircuit.theme)
        gl.drawFullscreen()
    }

    override fun drawWorld() {
        // 1. Scenic roadside palm trees / canyon spires / neon lamp posts rushing past!
        drawRoadsideScenery()

        // 2. Road props sorted back-to-front by z.
        for (p in props.sortedByDescending { it.z }) {
            if (p.resolved && p.kind != PropKind.RIVAL) continue
            val pr = projectRoad(p.roadU, p.z) ?: continue
            val sx = pr[0]; val sy = pr[1]; val sc = pr[2]
            val fog = (1f - p.z / (SPAWN_Z + 25f)).coerceIn(0.25f, 1f)
            when (p.kind) {
                PropKind.BOOST_PAD -> {
                    val w = 0.24f * sc
                    val h = 0.095f * sc
                    shape(Shapes.GLOW, sx, sy, w * 1.15f, 0.15f, 0.95f, 1f, 0.55f * fog)
                    panel(sx, sy, w, h, h * 0.25f, 0.10f, 0.85f, 1f, 0.92f * fog, rim = 1f)
                    // Glowing yellow chevron arrows!
                    capsule(sx - w * 0.25f, sy - h * 0.15f, sx, sy + h * 0.22f, 0.008f * sc + 0.002f, 1f, 0.95f, 0.35f, fog)
                    capsule(sx + w * 0.25f, sy - h * 0.15f, sx, sy + h * 0.22f, 0.008f * sc + 0.002f, 1f, 0.95f, 0.35f, fog)
                }
                PropKind.COIN -> {
                    val spin = 0.55f + 0.45f * abs(cos(frame.time * 5.5f + p.z * 0.2f))
                    val r = 0.068f * sc
                    val hover = sy + r * 1.25f + sin(frame.time * 5f + p.z) * r * 0.18f
                    panel(sx, sy, r * 1.4f, r * 0.35f, r * 0.17f, 0f, 0f, 0f, 0.32f * fog)
                    shape(Shapes.GLOW, sx, hover, r * 2.1f, 1f, 0.86f, 0.25f, 0.45f * fog)
                    panel(sx, hover, r * 1.7f * spin, r * 1.7f, r * 0.85f, 1f, 0.84f, 0.18f, fog, rim = 1f)
                    panel(sx, hover, r * 0.45f * spin, r * 0.95f, r * 0.2f, 1f, 0.98f, 0.65f, fog)
                }
                PropKind.CONE -> {
                    val h = 0.14f * sc
                    panel(sx, sy, h * 0.9f, h * 0.24f, h * 0.12f, 0f, 0f, 0f, 0.35f * fog)
                    panel(sx, sy + h * 0.12f, h * 0.72f, h * 0.22f, h * 0.06f, 0.98f, 0.42f, 0.08f, fog, rim = 0.7f)
                    capsule(sx, sy + h * 0.18f, sx, sy + h * 0.85f, h * 0.22f, 1f, 0.46f, 0.10f, fog)
                    capsule(sx - h * 0.14f, sy + h * 0.50f, sx + h * 0.14f, sy + h * 0.50f, h * 0.06f, 1f, 1f, 1f, fog)
                }
                PropKind.RIVAL -> {
                    val kh = 0.34f * sc
                    panel(sx, sy + kh * 0.04f, kh * 1.15f, kh * 0.24f, kh * 0.12f, 0f, 0f, 0f, 0.42f * fog)
                    if (!image("kart_rival", sx, sy + kh * 0.44f, kh, fog)) {
                        panel(sx, sy + kh * 0.36f, kh * 0.95f, kh * 0.55f, kh * 0.14f, 0.15f, 0.48f, 0.98f, fog, rim = 1f)
                    }
                    // Rival dual taillights!
                    shape(Shapes.GLOW, sx - kh * 0.24f, sy + kh * 0.28f, kh * 0.24f, 1f, 0.2f, 0.25f, 0.65f * fog)
                    shape(Shapes.GLOW, sx + kh * 0.24f, sy + kh * 0.28f, kh * 0.24f, 1f, 0.2f, 0.25f, 0.65f * fog)
                }
            }
        }

        // 3. Player's AAA 3D Turbo Kart in the foreground!
        drawPlayerKart()

        // 4. Exhaust & collection sparks.
        for (s in sparks) {
            val a = (1f - s.age / 0.55f).coerceIn(0f, 1f)
            shape(Shapes.GLOW, s.x, s.y, 0.032f, s.r, s.g, s.b, a * 0.8f)
            shape(Shapes.DISC, s.x, s.y, 0.009f, 1f, 1f, 1f, a)
        }

        if (phase == Phase.PLAYING) {
            drawRacingHud()
        }
    }

    private fun drawRoadsideScenery() {
        val spacing = 22f
        val offset = distanceMeters % spacing
        for (i in 6 downTo 1) {
            val z = i * spacing - offset + 4f
            for (side in listOf(-1f, 1f)) {
                val pr = projectRoad(side * 1.48f, z) ?: continue
                val sx = pr[0]; val sy = pr[1]; val sc = pr[2]
                val fog = (1f - z / 155f).coerceIn(0.2f, 1f)
                val h = 0.52f * sc
                when {
                    activeCircuit.theme < 0.5f -> {
                        // Lush arched tropical palm trees on the right beach, glowing coastal lamps on the left!
                        if (side > 0f) {
                            val sway = sin(frame.time * 2.1f + i) * h * 0.05f
                            val curveX = h * 0.14f + sway
                            val midX = sx + curveX * 0.42f
                            val midY = sy + h * 0.44f
                            val topX = sx + curveX
                            val topY = sy + h * 0.86f
                            // Ground shadow & tapered 2-segment curved trunk!
                            panel(sx + h * 0.08f, sy, h * 0.42f, h * 0.08f, h * 0.04f, 0f, 0f, 0f, 0.28f * fog)
                            capsule(sx, sy, midX, midY, h * 0.068f, 0.48f, 0.30f, 0.16f, fog)
                            capsule(midX, midY, topX, topY, h * 0.048f, 0.56f, 0.36f, 0.20f, fog)
                            // Arched layered emerald-and-sunlit-lime palm fronds!
                            val frondAngles = floatArrayOf(-2.55f, -1.95f, -1.25f, -0.55f, 0.15f, 0.72f)
                            for (fa in frondAngles) {
                                val fx1 = topX + cos(fa) * h * 0.28f
                                val fy1 = topY + sin(fa) * h * 0.20f + h * 0.10f
                                val fx2 = topX + cos(fa) * h * 0.52f
                                val fy2 = topY + sin(fa) * h * 0.14f - h * 0.06f
                                capsule(topX, topY, fx1, fy1, h * 0.048f, 0.14f, 0.54f, 0.20f, fog)
                                capsule(fx1, fy1, fx2, fy2, h * 0.036f, 0.26f, 0.72f, 0.28f, fog)
                            }
                            // Coconut cluster under the crown.
                            shape(Shapes.DISC, topX - h * 0.03f, topY - h * 0.04f, h * 0.042f, 0.34f, 0.20f, 0.10f, fog)
                            shape(Shapes.DISC, topX + h * 0.035f, topY - h * 0.05f, h * 0.040f, 0.40f, 0.24f, 0.12f, fog)
                        } else {
                            // Sleek coastal boardwalk light post!
                            capsule(sx, sy, sx, sy + h * 0.72f, h * 0.025f, 0.75f, 0.78f, 0.85f, fog)
                            shape(Shapes.GLOW, sx, sy + h * 0.74f, h * 0.24f, 1f, 0.88f, 0.48f, 0.75f * fog)
                        }
                    }
                    activeCircuit.theme < 1.5f -> {
                        // Desert saguaro cacti!
                        capsule(sx, sy, sx, sy + h * 0.65f, h * 0.065f, 0.18f, 0.48f, 0.22f, fog)
                        capsule(sx - h * 0.14f, sy + h * 0.38f, sx + h * 0.14f, sy + h * 0.42f, h * 0.045f, 0.18f, 0.48f, 0.22f, fog)
                    }
                    else -> {
                        // Glowing Cyberpunk Neon Street Pylons!
                        val cr = if (side < 0f) 0.12f else 1.0f
                        val cg = if (side < 0f) 0.92f else 0.20f
                        val cb = if (side < 0f) 1.0f else 0.78f
                        capsule(sx, sy, sx, sy + h * 0.78f, h * 0.03f, 0.18f, 0.18f, 0.28f, fog)
                        capsule(sx, sy + h * 0.2f, sx, sy + h * 0.78f, h * 0.016f, cr, cg, cb, 0.95f * fog, Shapes.GLOW_CAPSULE)
                        shape(Shapes.GLOW, sx, sy + h * 0.78f, h * 0.28f, cr, cg, cb, 0.75f * fog)
                    }
                }
            }
        }
    }

    private fun drawPlayerKart() {
        val kx = aspect * 0.5f + steerInput * 0.045f
        val bounce = sin(distanceMeters * 0.9f) * 0.005f
        val ky = 0.205f + bounce
        val kh = 0.31f
        val bankAngle = if (spinOut > 0f) spinOut * 11f else -steerInput * 0.14f

        // Ground contact shadow + underglow!
        panel(kx, 0.095f, 0.34f, 0.065f, 0.032f, 0f, 0f, 0f, 0.48f)
        if (boostTime > 0f) {
            shape(Shapes.GLOW, kx, 0.12f, 0.28f, 0.2f, 0.92f, 1f, 0.55f + 0.25f * sin(frame.time * 24f))
        }

        // Sleek 3D Red-and-Gold Turbo Kart sprite!
        if (!image("kart_player", kx, ky, kh, angle = bankAngle)) {
            panel(kx, ky, 0.28f, 0.18f, 0.05f, 0.92f, 0.18f, 0.18f, 1f, rim = 1f)
        }

        // Roaring twin exhaust plasma flames!
        val flameScale = if (boostTime > 0f) 1.0f + 0.35f * sin(frame.time * 36f) else 0.32f + 0.12f * sin(frame.time * 24f)
        for (side in listOf(-0.055f, 0.055f)) {
            val ex = kx + side
            val ey = ky - 0.032f
            val r = if (boostTime > 0f) 0.22f else 1.0f
            val g = if (boostTime > 0f) 0.92f else 0.55f
            val b = if (boostTime > 0f) 1.0f else 0.15f
            shape(Shapes.GLOW, ex, ey, 0.065f * flameScale, r, g, b, 0.85f)
            shape(Shapes.DISC, ex, ey, 0.020f * flameScale, 1f, 0.98f, 0.85f, 0.95f)
        }
    }

    private fun drawRacingHud() {
        // Sleek glass Nitro & Speedometer Dashboard in bottom-center!
        val cx = aspect * 0.5f
        val py = 0.048f
        val barW = 0.50f
        panel(cx, py, barW, 0.062f, 0.022f, 0.06f, 0.08f, 0.16f, 0.86f, rim = 0.9f)

        val fill = if (boostTime > 0f) (boostTime / 3.2f).coerceIn(0f, 1f) else nitroCharge
        val x0 = cx - barW * 0.44f
        val x1 = cx + barW * 0.44f
        capsule(x0, py - 0.014f, x1, py - 0.014f, 0.008f, 1f, 1f, 1f, 0.18f)
        if (fill > 0.01f) {
            val ready = nitroCharge >= 0.6f || boostTime > 0f
            val (r, g, b) = if (boostTime > 0f) Triple(0.22f, 0.96f, 1f)
            else if (ready) Triple(0.38f, 1f, 0.58f)
            else Triple(1f, 0.78f, 0.25f)
            capsule(x0, py - 0.014f, x0 + (x1 - x0) * fill, py - 0.014f, 0.008f, r, g, b, 0.95f)
        }
        val nitroText = when {
            boostTime > 0f -> "NITRO ACTIVE!"
            nitroCharge >= 0.6f -> "NITRO READY — RAISE HANDS!"
            else -> "Coins $coins  ·  Passes $passes  ·  ${distanceMeters.toInt()} m"
        }
        label(nitroText, cx, py + 0.011f, 0.024f, if (nitroCharge >= 0.6f || boostTime > 0f) 0.45f else 0.92f, 1f, if (boostTime > 0f) 1f else 0.72f)
    }

    override fun drawOverDetails() {
        label("Score $score", aspect * 0.5f, 0.58f, 0.1f)
        label("${distanceMeters.toInt()} m raced   ·   $coins coins   ·   $passes rival passes", aspect * 0.5f, 0.5f, 0.042f, 0.85f, 0.95f, 1f)
    }

    companion object {
        const val HORIZON_Y = 0.56f
        const val PLAYER_Z = 3.2f
        const val SPAWN_Z = 145f
    }
}
