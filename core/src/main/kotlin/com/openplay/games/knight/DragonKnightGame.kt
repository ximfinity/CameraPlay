package com.openplay.games.knight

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
 * Dragon Knight 3D: first-person medieval sword-and-shield castle defense!
 *
 * Defend the torchlit royal courtyard against charging 3D Goblin Raiders and a towering
 * hovering Crimson Fire Dragon:
 *  - **Right arm**: swing your radiant cyan-gold Excalibur broadsword to slash goblins!
 *  - **Left arm**: raise your hand across your chest to summon the glowing sapphire Aegis Shield
 *    and REFLECT Dragon Fireballs straight back at the Dragon for massive counter damage!
 *  - **Duck**: crouch under fiery Dragon flame sweeps!
 */
class DragonKnightGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("knight", "Dragon Knight", settings, scores) {

    enum class Mode(val id: String, val label: String, val desc: String) {
        SIEGE(
            "siege", "Castle Defense",
            "Defend the royal courtyard! Swing your RIGHT arm to slash goblins,\n" +
                "raise your LEFT arm for the Rune Shield to reflect Dragon fireballs!",
        ),
        BOSS(
            "boss", "Dragon Boss",
            "Epic 1-on-1 duel with the Crimson Fire Dragon!\n" +
                "Reflect fireballs with your LEFT Rune Shield & slash goblins to drain Dragon HP!",
        ),
        ENDLESS(
            "endless", "Endless Siege",
            "Survival knight gauntlet with 5 hearts!\n" +
                "How many goblins and dragon fireballs can you conquer before falling?",
        ),
    }

    enum class ThreatKind { GOBLIN, FIREBALL, REFLECTED_FIREBALL, FLAME_WAVE }

    class Threat(
        val kind: ThreatKind,
        var x: Float,
        var y: Float,
        var z: Float,
        val speed: Float,
    ) {
        var resolved = false
        var defeated = false
    }

    private class Spark(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var age: Float, val r: Float, val g: Float, val b: Float,
    )

    private data class Tuning(
        val roundSeconds: Float,
        val enemySpeed: Float,
        val fireballSpeed: Float,
        val spawnInterval: Float,
        val minSlashSpeed: Float,
        val bossMaxHp: Int,
    )

    val mode: Mode
        get() = Mode.entries.firstOrNull { it.id == selectedModeId } ?: Mode.SIEGE

    override val modeSectionLabel = "Quest mode"
    override val difficultyHelp = "Tunes goblin speed, fireball pace, sword swing threshold & dragon HP."
    override val startModes = Mode.entries.map { ModeOption(it.id, it.label) }
    override val howToPlay: String get() = mode.desc
    override fun scoreKey(): String = if (mode == Mode.SIEGE) id else "${id}_${mode.id}"
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nright hand ready to swing sword, left hand ready to raise shield!"
    override val tagline = "3D sword & shield vs dragon"
    override val ambience = Ambience.JUNGLE
    override val backgroundMusicAsset = "music/knight_pop.ogg"

    // Exposed state for HUD & tests.
    val threats = ArrayList<Threat>()
    var goblinsSlashed = 0
        private set
    var fireballsBlocked = 0
        private set
    var dragonHp = 10
        private set
    var dragonMaxHp = 10
        private set
    var hearts = 5
        private set
    var shieldUp = false
        private set

    private val cam = Camera3D()
    private val tmp = Vec3()
    private val proj = FloatArray(4)
    private val sparks = ArrayList<Spark>()
    private val fxRng = Random(7104)
    private lateinit var castleShader: GlProgram

    // Sword blade kinematics & multi-frame glowing slash ribbon.
    private val swordTrailX = FloatArray(9)
    private val swordTrailY = FloatArray(9)
    private var swordTrailN = 0
    private var swordBaseX = 1.15f
    private var swordBaseY = 0.36f
    private var swordTipX = 1.32f
    private var swordTipY = 0.62f
    private var swordLastX = 1.32f
    private var swordLastY = 0.62f
    private var swordLastTime = -1f
    private var swordSpeed = 0f
    private var hasSword = false

    // Shield screen position.
    private var shieldX = 0.56f
    private var shieldY = 0.48f

    private var activeMode = Mode.SIEGE
    private var tune = tuningFor(Difficulty.ROOKIE)
    private var timeLeft = 65f
    private var spawnClock = 0f
    private var dragonX = 0f
    private var dragonY = 4.5f
    private var dragonHitFlash = 0f
    private var fireGlow = 0f
    private var shieldGlow = 0f
    private var damageFlash = 0f
    private var shake = 0f
    private var standShoulderY = Float.NaN
    private var standTorso = 0.26f

    private fun tuningFor(d: Difficulty) = when (d) {
        Difficulty.ROOKIE -> Tuning(65f, 6.2f, 9.5f, 2.25f, 0.45f, bossMaxHp = 6)
        Difficulty.ALL_STAR -> Tuning(70f, 7.8f, 12.0f, 1.80f, 0.65f, bossMaxHp = 9)
        Difficulty.PRO -> Tuning(75f, 9.6f, 14.8f, 1.42f, 0.85f, bossMaxHp = 12)
    }

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        castleShader = gl.shaders.program("fullscreen.vert", "knight.frag")
    }

    override fun startRound() {
        activeMode = mode
        tune = tuningFor(difficulty)
        threats.clear()
        sparks.clear()
        goblinsSlashed = 0
        fireballsBlocked = 0
        dragonMaxHp = tune.bossMaxHp
        dragonHp = dragonMaxHp
        hearts = MAX_HEARTS
        shieldUp = false
        timeLeft = tune.roundSeconds
        spawnClock = 0.8f
        dragonHitFlash = 0f
        fireGlow = 0f
        shieldGlow = 0f
        damageFlash = 0f
        shake = 0f
        standShoulderY = Float.NaN
        swordTrailN = 0
        swordLastTime = -1f
        swordSpeed = 0f
        // Seed an approaching goblin so action starts right away!
        threats += Threat(ThreatKind.GOBLIN, 0.9f, 0.95f, 17.5f, tune.enemySpeed)
    }

    override fun statusText(): String = when (activeMode) {
        Mode.BOSS -> "♥ $hearts · $fireballsBlocked Blocks"
        Mode.ENDLESS -> "♥ $hearts · $goblinsSlashed KO"
        Mode.SIEGE -> "♥ $hearts · ${timeLeft.toInt()} s"
    }

    override fun updateAlways(dt: Float) {
        val body = frame.input.body
        body.anchorOffsetX = 0f
        body.anchorY = 0.06f
        body.torsoOnScreen = 0.28f

        dragonX = sin(frame.time * 0.72f) * 3.1f
        dragonY = 4.35f + sin(frame.time * 2.1f) * 0.48f
        dragonHitFlash = (dragonHitFlash - dt * 2.5f).coerceAtLeast(0f)
        fireGlow = (fireGlow - dt * 1.4f).coerceAtLeast(0f)
        damageFlash = (damageFlash - dt * 2.2f).coerceAtLeast(0f)
        shake = (shake - dt * 4.5f).coerceAtLeast(0f)

        val sx = sin(frame.time * 52f) * 0.05f * shake
        val sy = cos(frame.time * 44f) * 0.04f * shake
        cam.aspect = aspect
        cam.fovDegrees = 55f
        cam.position.set(sx, 1.55f + sy, -1.8f)
        cam.target.set(0f, 1.65f, 16f)
        cam.update()

        if (phase == Phase.PLAYING || phase == Phase.COUNTDOWN) {
            updateWeapons(dt)
        }
        shieldGlow += ((if (shieldUp) 1f else 0f) - shieldGlow) * approach(9f, dt)

        for (s in sparks) {
            s.age += dt
            s.vy -= 1.15f * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
        }
        sparks.removeAll { it.age > 0.65f }
    }

    private fun updateWeapons(dt: Float) {
        val input = frame.input
        val now = frame.time

        fun feedSword(bx: Float, by: Float, tx: Float, ty: Float) {
            swordBaseX = bx; swordBaseY = by
            swordTipX = tx; swordTipY = ty
            if (swordLastTime >= 0f && now > swordLastTime) {
                val span = (now - swordLastTime).coerceIn(1f / 120f, 0.2f)
                val spd = hypot(tx - swordLastX, ty - swordLastY) / span
                swordSpeed = swordSpeed * 0.35f + spd * 0.65f
            }
            swordLastX = tx; swordLastY = ty; swordLastTime = now
            hasSword = true
            val lim = swordTrailX.size
            if (swordTrailN < lim) {
                swordTrailX[swordTrailN] = tx; swordTrailY[swordTrailN] = ty; swordTrailN++
            } else {
                for (i in 0 until lim - 1) { swordTrailX[i] = swordTrailX[i + 1]; swordTrailY[i] = swordTrailY[i + 1] }
                swordTrailX[lim - 1] = tx; swordTrailY[lim - 1] = ty
            }
        }

        if (input.hasBody) {
            val b = input.body
            val t = b.torsoOnScreen
            val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
            val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
            val re = Joint.RIGHT_ELBOW.ordinal; val lh = Joint.LEFT_HIP.ordinal

            if (b.visible[ls] && b.visible[rs]) {
                val sy = (b.sy[ls] + b.sy[rs]) * 0.5f
                if (standShoulderY.isNaN()) {
                    standShoulderY = sy
                    standTorso = t.coerceAtLeast(0.12f)
                } else if (sy > standShoulderY - standTorso * 0.18f) {
                    standShoulderY += (sy - standShoulderY) * approach(0.35f, dt)
                }
            }

            // Left hand raised to chest/shoulder height summons the radiant Aegis Shield!
            if (b.visible[lw] && b.visible[ls]) {
                val hipY = if (b.visible[lh]) b.sy[lh] else b.sy[ls] - t
                val lifted = b.sy[lw] > hipY + t * 0.42f
                shieldUp = lifted
                shieldX += (b.sx[lw] - shieldX) * approach(16f, dt)
                shieldY += (b.sy[lw] - shieldY) * approach(16f, dt)
            } else {
                shieldUp = false
            }

            // Right hand drives the radiant Excalibur broadsword (blade always rises heroically upward into the courtyard)!
            if (b.visible[rw]) {
                val wx = b.sx[rw]; val wy = b.sy[rw]
                val ex = if (b.visible[re]) b.sx[re] else wx - 0.06f
                val ey = if (b.visible[re]) b.sy[re] else wy - 0.1f
                val dx = (wx - ex) * 0.85f
                val dy = ((wy - ey) * 0.45f + 0.18f).coerceAtLeast(0.08f)
                val len = hypot(dx, dy).coerceAtLeast(0.001f)
                val bladeLen = t * 1.18f
                feedSword(wx, wy, wx + (dx / len) * bladeLen, wy + (dy / len) * bladeLen)
            } else {
                hasSword = false
            }
        } else if (input.fingerDown) {
            // Touch fallback: left 35% of screen raises shield; right side swings sword!
            if (input.fingerX < aspect * 0.35f) {
                shieldUp = true
                shieldX = input.fingerX + 0.06f
                shieldY = input.fingerY
            } else {
                shieldUp = false
                feedSword(input.fingerX - 0.08f, (input.fingerY - 0.14f).coerceAtLeast(0.04f), input.fingerX, input.fingerY)
            }
        } else {
            shieldUp = false
            swordSpeed = (swordSpeed - dt * 6f).coerceAtLeast(0f)
            if (swordTrailN > 0) swordTrailN--
        }
    }

    override fun updatePlaying(dt: Float) {
        if (activeMode == Mode.SIEGE) {
            timeLeft -= dt
            if (timeLeft <= 0f) {
                timeLeft = 0f
                endRound("Kingdom Saved! $goblinsSlashed goblins & $fireballsBlocked fireballs!")
                return
            }
        }

        // Spawn waves of goblins, dragon fireballs, and occasional duck-under flame waves!
        spawnClock -= dt
        if (spawnClock <= 0f) {
            spawnClock = tune.spawnInterval * (0.85f + rng.nextFloat() * 0.3f)
            spawnThreat()
        }

        val body = frame.input.body
        val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
        val ducking = !standShoulderY.isNaN() && frame.input.hasBody && body.visible[ls] && body.visible[rs] &&
            ((body.sy[ls] + body.sy[rs]) * 0.5f) < standShoulderY - standTorso * 0.24f

        val spawned = ArrayList<Threat>()
        for (th in threats) {
            if (th.resolved) continue

            if (th.kind == ThreatKind.REFLECTED_FIREBALL) {
                // Flies straight back toward the hovering Crimson Dragon!
                th.z += 22f * dt
                th.x += (dragonX - th.x) * approach(5f, dt)
                th.y += (dragonY - th.y) * approach(5f, dt)
                if (th.z >= DRAGON_Z - 1.5f) {
                    th.resolved = true
                    th.defeated = true
                    dragonHitFlash = 1f
                    shake = 0.85f
                    dragonHp = (dragonHp - 1).coerceAtLeast(0)
                    addScore(250, aspect * 0.5f, 0.72f, 1f, 0.88f, 0.28f)
                    banner("DRAGON HIT!", if (activeMode == Mode.BOSS) "Dragon HP: $dragonHp/$dragonMaxHp" else "+250 COUNTER!", 1f, 0.88f, 0.32f, 1.0f)
                    frame.sound.play(Sfx.BIG_CHEER, 0.65f)
                    if (cam.project(Vec3(dragonX, dragonY, DRAGON_Z), proj)) {
                        confetti(proj[0], proj[1], 45)
                        burstSparks(proj[0], proj[1], 1f, 0.75f, 0.2f, 16)
                    }
                    if (activeMode == Mode.BOSS && dragonHp <= 0) {
                        addScore(1000, aspect * 0.5f, 0.62f, 1f, 0.92f, 0.35f)
                        endRound("VICTORY! You defeated the Crimson Dragon!")
                        return
                    }
                }
                continue
            }

            // Advance approaching threats toward the knight!
            th.z -= th.speed * dt
            if (th.kind == ThreatKind.FIREBALL) {
                // Aim gently toward player chest height as it rockets from the dragon's mouth.
                val u = ((DRAGON_Z - th.z) / (DRAGON_Z - HIT_Z)).coerceIn(0f, 1f)
                th.y = dragonY * (1f - u) + 1.45f * u
                th.x *= (1f - dt * 0.45f)
                fireGlow = maxOf(fireGlow, 0.55f)
            }

            // 1. Check Sword Slash on Goblin Raiders in melee range (z = 1.4 .. 5.2 m)!
            if (th.kind == ThreatKind.GOBLIN && th.z in 1.2f..5.4f) {
                tmp.set(th.x, th.y, th.z)
                if (cam.project(tmp, proj)) {
                    val gx = proj[0]; val gy = proj[1]; val hitR = (0.95f * proj[3]).coerceIn(0.11f, 0.24f)
                    val minSpd = if (frame.input.fingerDown) 0.25f else tune.minSlashSpeed
                    if (hasSword && swordSpeed >= minSpd && pointToSegDist(gx, gy, swordBaseX, swordBaseY, swordTipX, swordTipY) <= hitR) {
                        th.resolved = true
                        th.defeated = true
                        goblinsSlashed++
                        shake = 0.4f
                        addScore(120, gx, gy + 0.08f, 0.35f, 0.95f, 1f)
                        floater("SLASH! +120", gx, gy + 0.14f, 0.046f, 0.4f, 0.98f, 1f)
                        frame.sound.play(Sfx.SWOOSH, 0.85f, ((gx / aspect) * 2f - 1f).coerceIn(-1f, 1f))
                        burstSparks(gx, gy, 0.35f, 0.95f, 1f, 14)
                        continue
                    }
                }
            }

            // 2. Check Aegis Rune Shield Block on Dragon Fireballs (z = 1.0 .. 4.2 m)!
            if (th.kind == ThreatKind.FIREBALL && th.z in 0.9f..4.4f && shieldUp) {
                th.resolved = true
                th.defeated = true
                fireballsBlocked++
                shake = 0.55f
                frame.sound.play(Sfx.CHIME, 0.9f)
                floater("SHIELD REFLECT!", shieldX, shieldY + 0.12f, 0.052f, 0.35f, 0.92f, 1f)
                burstSparks(shieldX, shieldY, 0.28f, 0.85f, 1f, 16)
                // Launch the reflected cyan-gold fireball straight back at the Crimson Dragon!
                spawned += Threat(ThreatKind.REFLECTED_FIREBALL, th.x, th.y, th.z, 22f)
                continue
            }

            // 3. Check Flame Wave duck!
            if (th.kind == ThreatKind.FLAME_WAVE && th.z <= HIT_Z + 0.6f) {
                th.resolved = true
                if (!ducking && frame.input.hasBody) {
                    takeDamage("DUCK under flame waves!")
                } else {
                    addScore(100, aspect * 0.5f, 0.58f, 0.45f, 1f, 0.72f)
                    floater("CLEAN DUCK! +100", aspect * 0.5f, 0.62f, 0.048f, 0.45f, 1f, 0.72f)
                    frame.sound.play(Sfx.SWOOSH, 0.65f)
                }
                continue
            }

            // 4. Threat reached the player unblocked!
            if (th.z < 0.9f) {
                th.resolved = true
                val msg = if (th.kind == ThreatKind.FIREBALL) "Raise LEFT arm to shield!" else "Swing RIGHT arm to slash!"
                takeDamage(msg)
            }
        }
        threats.removeAll { it.resolved }
        if (spawned.isNotEmpty()) threats.addAll(spawned)
    }

    private fun spawnThreat() {
        if (threats.count { it.kind != ThreatKind.REFLECTED_FIREBALL } >= 4) return
        val r = rng.nextFloat()
        val fireballChance = if (activeMode == Mode.BOSS) 0.56f else 0.36f
        val waveChance = 0.14f
        when {
            r < fireballChance -> {
                fireGlow = 1f
                threats += Threat(ThreatKind.FIREBALL, dragonX * 0.7f, dragonY - 0.3f, DRAGON_Z - 1f, tune.fireballSpeed)
                frame.sound.play(Sfx.THROW, 0.75f)
            }
            r < fireballChance + waveChance -> {
                fireGlow = 0.9f
                threats += Threat(ThreatKind.FLAME_WAVE, 0f, 1.95f, DRAGON_Z - 2f, tune.fireballSpeed * 0.85f)
                frame.sound.play(Sfx.SWOOSH, 0.8f)
            }
            else -> {
                val laneX = floatArrayOf(-1.75f, 0f, 1.75f)[rng.nextInt(3)]
                threats += Threat(ThreatKind.GOBLIN, laneX, 0.95f, 19.5f, tune.enemySpeed)
            }
        }
    }

    private fun takeDamage(hint: String) {
        hearts = (hearts - 1).coerceAtLeast(0)
        damageFlash = 1f
        shake = 0.9f
        frame.sound.play(Sfx.BONK, 0.85f)
        floater(hint, aspect * 0.5f, 0.62f, 0.048f, 1f, 0.42f, 0.32f)
        if (hearts <= 0) {
            endRound("Valiant stand! $goblinsSlashed goblins & $fireballsBlocked blocks!")
        }
    }

    private fun burstSparks(x: Float, y: Float, r: Float, g: Float, b: Float, count: Int) {
        repeat(count) {
            val a = fxRng.nextFloat() * PI.toFloat() * 2f
            val spd = 0.3f + fxRng.nextFloat() * 0.52f
            sparks += Spark(x, y, cos(a) * spd, sin(a) * spd + 0.15f, 0f, r, g, b)
        }
    }

    private fun pointToSegDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        if (l2 < 1e-6f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    // --- Drawing --------------------------------------------------------------------------------

    override fun drawBackground() {
        castleShader.use()
        castleShader.set1f("uTime", frame.time)
        castleShader.set3f("uCamPos", cam.position.x, cam.position.y, cam.position.z)
        castleShader.set3f("uCamRight", cam.right.x, cam.right.y, cam.right.z)
        castleShader.set3f("uCamUp", cam.up.x, cam.up.y, cam.up.z)
        castleShader.set3f("uCamFwd", cam.forward.x, cam.forward.y, cam.forward.z)
        castleShader.set1f("uTanHalfFov", cam.tanHalfFov)
        castleShader.set1f("uAspect", aspect)
        castleShader.set1f("uFire", fireGlow)
        castleShader.set1f("uShield", shieldGlow)
        castleShader.set1f("uDamage", damageFlash)
        gl.drawFullscreen()
    }

    override fun drawWorld() {
        // 1. Towering Hovering Crimson Fire Dragon above the castle gate!
        drawDragonBoss()

        // 2. Approaching 3D Goblin Raiders, Dragon Fireballs, & Flame Waves sorted back-to-front!
        for (th in threats.sortedByDescending { it.z }) {
            when (th.kind) {
                ThreatKind.GOBLIN -> drawGoblin(th)
                ThreatKind.FIREBALL -> drawFireball(th, reflected = false)
                ThreatKind.REFLECTED_FIREBALL -> drawFireball(th, reflected = true)
                ThreatKind.FLAME_WAVE -> drawFlameWave(th)
            }
        }

        // 3. First-person Radiant Excalibur Broadsword & Aegis Rune Shield!
        if (phase == Phase.PLAYING || phase == Phase.COUNTDOWN) {
            drawShield()
            drawSword()
        }

        // 4. Magical slash & counter sparks!
        for (s in sparks) {
            val a = (1f - s.age / 0.65f).coerceIn(0f, 1f)
            shape(Shapes.GLOW, s.x, s.y, 0.036f, s.r, s.g, s.b, a * 0.82f)
            shape(Shapes.DISC, s.x, s.y, 0.01f, 1f, 1f, 1f, a)
        }

        // 5. Boss Dragon HP bar at top-center!
        if (phase == Phase.PLAYING && (activeMode == Mode.BOSS || dragonHitFlash > 0f)) {
            drawBossBar()
        }
    }

    private fun drawDragonBoss() {
        tmp.set(dragonX, dragonY, DRAGON_Z)
        if (!cam.project(tmp, proj)) return
        val sx = proj[0]; val sy = proj[1]; val sc = proj[3]
        val h = (5.2f * sc).coerceIn(0.18f, 0.56f)
        val flapTilt = sin(frame.time * 4.2f) * 0.06f

        // Fiery glow aura behind the hovering dragon!
        shape(Shapes.GLOW, sx, sy, h * 0.95f, 1f, 0.36f, 0.12f, 0.35f + 0.35f * fireGlow)
        if (!image("dragon_boss", sx, sy, h, angle = flapTilt, flash = dragonHitFlash)) {
            shape(Shapes.DISC, sx, sy, h * 0.35f, 0.85f, 0.18f, 0.16f)
        }
    }

    private fun drawGoblin(th: Threat) {
        val bounce = abs(sin(frame.time * 10f + th.x)) * 0.22f
        val fog = (1f - th.z / 24f).coerceIn(0.28f, 1f)
        // Courtyard shadow under the charging goblin!
        tmp.set(th.x, 0.03f, th.z)
        if (cam.project(tmp, proj)) {
            val sw = (1.1f * proj[3]).coerceIn(0.03f, 0.28f)
            panel(proj[0], proj[1], sw, sw * 0.25f, sw * 0.12f, 0f, 0f, 0f, 0.45f * fog)
        }
        tmp.set(th.x, th.y + bounce, th.z)
        if (!cam.project(tmp, proj)) return
        val sx = proj[0]; val sy = proj[1]; val sc = proj[3]
        val h = (1.95f * sc).coerceIn(0.05f, 0.48f)
        if (th.z < 5.6f) {
            // Melee slash-ready ring!
            shape(Shapes.RING, sx, sy, h * 0.56f, 0.35f, 0.95f, 1f, 0.72f, p1 = 0.10f)
        }
        if (!image("goblin_raider", sx, sy, h, fog, angle = sin(frame.time * 10f) * 0.07f)) {
            shape(Shapes.DISC, sx, sy, h * 0.35f, 0.35f, 0.78f, 0.25f, fog)
        }
    }

    private fun drawFireball(th: Threat, reflected: Boolean) {
        tmp.set(th.x, th.y, th.z)
        if (!cam.project(tmp, proj)) return
        val sx = proj[0]; val sy = proj[1]; val sc = proj[3]
        val r = (0.58f * sc).coerceIn(0.025f, 0.18f)
        val (r1, g1, b1) = if (reflected) Triple(0.22f, 0.88f, 1f) else Triple(1f, 0.40f, 0.08f)
        val (r2, g2, b2) = if (reflected) Triple(0.75f, 0.98f, 1f) else Triple(1f, 0.92f, 0.32f)
        shape(Shapes.GLOW, sx, sy, r * 3.0f, r1, g1, b1, 0.78f)
        shape(Shapes.DISC, sx, sy, r * 0.95f, r1, g1, b1, 0.95f)
        shape(Shapes.STAR, sx, sy, r * 0.72f, r2, g2, b2, 0.98f, angle = frame.time * 8f)
        if (!reflected && th.z < 6.5f) {
            label("SHIELD!", sx, sy + r * 1.45f, 0.042f, 0.45f, 0.92f, 1f)
        }
    }

    private fun drawFlameWave(th: Threat) {
        tmp.set(0f, th.y, th.z)
        if (!cam.project(tmp, proj)) return
        val sx = proj[0]; val sy = proj[1]; val sc = proj[3]
        val w = (7.2f * sc).coerceIn(0.2f, aspect * 0.98f)
        val h = (1.1f * sc).coerceIn(0.04f, 0.28f)
        panel(sx, sy, w, h, 0.03f, 1f, 0.38f, 0.08f, 0.52f, rim = 1f)
        capsule(sx - w * 0.48f, sy, sx + w * 0.48f, sy, h * 0.28f, 1f, 0.88f, 0.28f, 0.85f, Shapes.GLOW_CAPSULE)
        label("DUCK!", sx, sy, 0.052f, 1f, 0.96f, 0.6f)
    }

    private fun drawShield() {
        val alpha = if (shieldUp) 0.98f else 0.32f
        val size = if (shieldUp) 0.25f else 0.14f
        val sx = if (shieldUp) shieldX else aspect * 0.22f
        val sy = if (shieldUp) shieldY else 0.22f
        if (shieldUp) {
            // Radiant hexagonal magic barrier aura!
            shape(Shapes.GLOW, sx, sy, size * 1.65f, 0.22f, 0.82f, 1f, 0.55f + 0.18f * sin(frame.time * 12f))
            shape(Shapes.RING, sx, sy, size * 0.82f, 0.45f, 0.95f, 1f, 0.82f, p1 = 0.08f)
        }
        if (!image("knight_shield", sx, sy, size, alpha)) {
            panel(sx, sy, size * 0.78f, size * 0.95f, size * 0.22f, 0.22f, 0.55f, 0.95f, alpha, rim = 1f)
        }
    }

    private fun drawSword() {
        if (!hasSword) return
        // Radiant cyan-gold broadsword slash ribbon!
        if (swordTrailN >= 2) {
            for (i in 1 until swordTrailN) {
                val frac = i.toFloat() / swordTrailN
                capsule(
                    swordTrailX[i - 1], swordTrailY[i - 1], swordTrailX[i], swordTrailY[i],
                    0.020f * frac, 0.35f, 0.90f, 1f, frac * 0.55f, Shapes.GLOW_CAPSULE,
                )
            }
        }
        val dx = swordTipX - swordBaseX; val dy = swordTipY - swordBaseY
        val len = hypot(dx, dy).coerceAtLeast(0.001f)
        val nx = -dy / len; val ny = dx / len
        // Golden crossguard & leather pommel!
        val pomX = swordBaseX - dx * 0.22f; val pomY = swordBaseY - dy * 0.22f
        capsule(pomX, pomY, swordBaseX, swordBaseY, 0.013f, 0.45f, 0.24f, 0.12f, 1f)
        shape(Shapes.DISC, pomX, pomY, 0.018f, 1f, 0.84f, 0.25f, 1f)
        capsule(swordBaseX - nx * 0.048f, swordBaseY - ny * 0.048f, swordBaseX + nx * 0.048f, swordBaseY + ny * 0.048f, 0.011f, 1f, 0.84f, 0.25f, 1f)
        // Gleaming enchanted cyan-silver blade + glowing core!
        capsule(swordBaseX, swordBaseY, swordTipX, swordTipY, 0.032f, 0.28f, 0.86f, 1f, 0.50f, Shapes.GLOW_CAPSULE)
        capsule(swordBaseX, swordBaseY, swordTipX, swordTipY, 0.016f, 0.78f, 0.94f, 1f, 0.98f)
        capsule(swordBaseX, swordBaseY, swordTipX, swordTipY, 0.006f, 1f, 1f, 1f, 1f)
        shape(Shapes.STAR, swordTipX, swordTipY, 0.028f, 0.75f, 0.98f, 1f, 0.9f, angle = frame.time * 5f)
    }

    private fun drawBossBar() {
        val cx = aspect * 0.5f
        val barW = 0.56f
        panel(cx, 0.935f, barW, 0.072f, 0.022f, 0.14f, 0.04f, 0.08f, 0.86f, rim = 0.92f)
        val x0 = cx - barW * 0.44f
        val x1 = cx + barW * 0.44f
        capsule(x0, 0.916f, x1, 0.916f, 0.008f, 1f, 1f, 1f, 0.18f)
        val frac = (dragonHp.toFloat() / dragonMaxHp.coerceAtLeast(1)).coerceIn(0f, 1f)
        if (frac > 0f) {
            capsule(x0, 0.916f, x0 + (x1 - x0) * frac, 0.916f, 0.008f, 1f, 0.30f, 0.16f, 0.96f)
        }
        label("CRIMSON DRAGON  $dragonHp / $dragonMaxHp", cx, 0.948f, 0.024f, 1f, 0.92f, 0.55f)
    }

    override fun drawOverDetails() {
        label("Score $score", aspect * 0.5f, 0.58f, 0.1f)
        label("$goblinsSlashed goblins slashed   ·   $fireballsBlocked fireballs reflected", aspect * 0.5f, 0.5f, 0.042f, 0.75f, 0.95f, 1f)
    }

    companion object {
        const val DRAGON_Z = 19.5f
        const val HIT_Z = 1.4f
        const val MAX_HEARTS = 5
    }
}
