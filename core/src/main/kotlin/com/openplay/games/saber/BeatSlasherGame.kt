package com.openplay.games.saber

import com.openplay.audio.Sfx
import com.openplay.audio.Wave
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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Neon Beat Slasher: a 3D cyberpunk rhythm slasher inspired by Beat Saber & Starri.
 *
 * Glowing cyan (left hand) and magenta (right hand) rhythm cubes, golden power orbs, and red
 * overhead/side laser barriers zoom down a glossy ray-traced 3D neon tunnel in lockstep with
 * either 3 built-in synthwave tracks OR live Spotify / YouTube Music audio via OpenPlay's
 * real-time room-audio BeatTracker!
 */
class BeatSlasherGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("saber", "Beat Slasher", settings, scores) {

    enum class Track(val id: String, val label: String, val bpm: Float, val assetPath: String?) {
        CYBER("cyber", "Cyber Pulse", 138f, "music/saber_cyber.ogg"),
        HYPER("hyper", "Hyper Drift", 152f, "music/saber_hyper.ogg"),
        OVERDRIVE("overdrive", "Neon Overdrive", 170f, "music/saber_overdrive.ogg"),
        CUSTOM("custom", "My Music", 120f, null),
    }

    enum class CutDir(val dx: Float, val dy: Float) {
        ANY(0f, 0f),
        DOWN(0f, -1f),
        UP(0f, 1f),
        LEFT(-1f, 0f),
        RIGHT(1f, 0f),
    }

    enum class NoteKind { LEFT_CYAN, RIGHT_MAGENTA, GOLD_ORB, WALL_DUCK, WALL_LEFT, WALL_RIGHT }

    class Note(
        val lane: Int,       // -1 left, 0 center, +1 right
        val row: Int,        // 0 low (chest), 1 high (shoulder/head)
        val kind: NoteKind,
        val dir: CutDir,
        var z: Float,
    ) {
        var resolved = false
        var hit = false
    }

    private class Shard(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var size: Float, var angle: Float, var spin: Float, var age: Float,
        val r: Float, val g: Float, val b: Float, val glow: Boolean = false,
    )

    private class SlashTrail {
        val x = FloatArray(10)
        val y = FloatArray(10)
        var n = 0
        var tipX = 0f
        var tipY = 0f
        var baseX = 0f
        var baseY = 0f
        var vx = 0f
        var vy = 0f
        var speed = 0f
        var has = false
        var lastX = 0f
        var lastY = 0f
        var lastTime = -1f
    }

    private data class Tuning(
        val roundSeconds: Float,
        val speed: Float,
        val beatsPerNote: Float,
        val requireDir: Boolean,
        val wallChance: Float,
        val minSlashSpeed: Float,
    )

    val track: Track
        get() = Track.entries.firstOrNull { it.id == selectedModeId } ?: Track.CYBER

    override val modeSectionLabel = "Music track"
    override val difficultyHelp = "Tunes highway speed, directional cuts & laser wall frequency."
    override val startModes = Track.entries.map { ModeOption(it.id, it.label) }
    override val howToPlay: String
        get() = when (track) {
            Track.CUSTOM -> {
                val song = settings.customSongName?.takeIf { it.isNotBlank() }
                if (song != null) "Slash cubes to \"$song\"!\nCyan = Left saber, Magenta = Right saber, duck red walls!"
                else "Play Spotify / YouTube in the background — live BPM beat lock!\nSlash cyan & magenta cubes with dual sabers and duck red walls!"
            }
            else -> "Slash incoming 3D neon cubes to ${track.label} (${track.bpm.toInt()} BPM)!\nCyan = Left hand, Magenta = Right hand, duck red laser walls!"
        }
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nwith space to swing both arms wide and duck!"
    override val tagline = "3D neon rhythm sabers"

    // Exposed state for HUD & tests.
    val notes = ArrayList<Note>()
    var slashed = 0
        private set
    var missed = 0
        private set
    var dodgedWalls = 0
        private set
    var streak = 0
        private set
    var bestStreak = 0
        private set
    var liveBpm = 138f
        private set
    var liveBeatLocked = false
        private set

    private val cam = Camera3D()
    private val tmp = Vec3()
    private val proj = FloatArray(4)
    private val shards = ArrayList<Shard>()
    private val fxRng = Random(4201)
    private val sabers = arrayOf(SlashTrail(), SlashTrail())
    private lateinit var tunnelShader: GlProgram

    private var activeTrack = Track.CYBER
    private var tune = tuningFor(Difficulty.ROOKIE)
    private var timeLeft = 60f
    private var scrollDist = 0f
    private var musicClock = 0f
    private var musicStep = 0
    private var beatPulse = 0f
    private var beatAccum = 0f
    private var lastAudioBeatCount = 0
    private var slashFlashL = 0f
    private var slashFlashR = 0f
    private var hitShake = 0f
    private var wallHitFlash = 0f
    private var standShoulderY = Float.NaN
    private var standCenterX = Float.NaN
    private var standTorso = 0.26f
    private val eqBands = FloatArray(4)

    private fun tuningFor(d: Difficulty) = when (d) {
        Difficulty.ROOKIE -> Tuning(60f, 16.5f, 2.0f, requireDir = false, wallChance = 0.10f, minSlashSpeed = 0.45f)
        Difficulty.ALL_STAR -> Tuning(65f, 20.5f, 1.5f, requireDir = true, wallChance = 0.16f, minSlashSpeed = 0.65f)
        Difficulty.PRO -> Tuning(70f, 25.0f, 1.0f, requireDir = true, wallChance = 0.22f, minSlashSpeed = 0.85f)
    }

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        tunnelShader = gl.shaders.program("fullscreen.vert", "saber.frag")
    }

    override fun onPhaseChanged(phase: Phase) {
        val playing = phase == Phase.PLAYING
        val isCustom = track == Track.CUSTOM
        settings.onDancePlayback?.invoke(playing || phase == Phase.COUNTDOWN, isCustom)
        settings.onMusicTrack?.invoke(if (playing && !isCustom) activeTrack.assetPath else null, playing && !isCustom)
    }

    override fun startRound() {
        activeTrack = track
        tune = tuningFor(difficulty)
        notes.clear()
        shards.clear()
        slashed = 0
        missed = 0
        dodgedWalls = 0
        streak = 0
        bestStreak = 0
        timeLeft = tune.roundSeconds
        musicClock = 0f
        musicStep = 0
        beatPulse = 0f
        beatAccum = 0f
        liveBpm = activeTrack.bpm
        liveBeatLocked = false
        lastAudioBeatCount = frame.input.audioBeat.beatCount
        slashFlashL = 0f
        slashFlashR = 0f
        hitShake = 0f
        wallHitFlash = 0f
        standShoulderY = Float.NaN
        standCenterX = Float.NaN
        eqBands.fill(0.25f)
        sabers.forEach { it.has = false; it.n = 0; it.lastTime = -1f }
        // Pre-seed two approaching cubes so the highway is immediately exciting!
        notes += Note(-1, 0, NoteKind.LEFT_CYAN, if (tune.requireDir) CutDir.DOWN else CutDir.ANY, 26f)
        notes += Note(1, 0, NoteKind.RIGHT_MAGENTA, if (tune.requireDir) CutDir.DOWN else CutDir.ANY, 34f)
    }

    override fun statusText(): String {
        val mult = multiplier()
        val multTxt = if (mult > 1) "x$mult · " else ""
        return "$multTxt${timeLeft.toInt()} s"
    }

    private fun multiplier() = when {
        streak >= 20 -> 8
        streak >= 10 -> 4
        streak >= 4 -> 2
        else -> 1
    }

    override fun updateAlways(dt: Float) {
        val body = frame.input.body
        body.anchorOffsetX = 0f
        body.anchorY = 0.08f
        body.torsoOnScreen = 0.28f

        val speed = if (phase == Phase.PLAYING) tune.speed else 10.5f
        scrollDist += speed * dt
        beatPulse = (beatPulse - dt * 3.2f).coerceAtLeast(0f)
        slashFlashL = (slashFlashL - dt * 3.8f).coerceAtLeast(0f)
        slashFlashR = (slashFlashR - dt * 3.8f).coerceAtLeast(0f)
        hitShake = (hitShake - dt * 5.0f).coerceAtLeast(0f)
        wallHitFlash = (wallHitFlash - dt * 2.5f).coerceAtLeast(0f)

        // Update 3D camera (gentle cinematic sway + impact shake).
        val sway = sin(frame.time * 0.9f) * 0.08f
        val shakeX = sin(frame.time * 55f) * 0.06f * hitShake
        val shakeY = cos(frame.time * 47f) * 0.05f * hitShake
        cam.aspect = aspect
        cam.fovDegrees = 56f
        cam.position.set(sway + shakeX, 1.55f + shakeY, -1.6f)
        cam.target.set(sway * 0.25f, 1.25f, 22f)
        cam.update()

        // Smooth decay of EQ bands when idle or between synth hits.
        for (i in 0..3) eqBands[i] = (eqBands[i] - dt * 2.2f).coerceAtLeast(0.14f)
        if (phase != Phase.PLAYING) {
            val idleBeat = 0.5f + 0.5f * sin(frame.time * 6.0f)
            eqBands[0] = maxOf(eqBands[0], 0.35f + 0.4f * idleBeat)
            eqBands[1] = maxOf(eqBands[1], 0.3f + 0.35f * sin(frame.time * 4.5f + 1f).coerceAtLeast(0f))
            eqBands[2] = maxOf(eqBands[2], 0.3f + 0.35f * sin(frame.time * 7.2f + 2f).coerceAtLeast(0f))
            eqBands[3] = maxOf(eqBands[3], 0.25f + 0.35f * sin(frame.time * 9.5f).coerceAtLeast(0f))
        }

        // Update flying sliced neon shards.
        for (s in shards) {
            s.age += dt
            s.vy -= 1.35f * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
            s.angle += s.spin * dt
        }
        shards.removeAll { it.age > 0.72f }

        // Keep saber visuals live during countdown/playing.
        if (phase == Phase.PLAYING || phase == Phase.COUNTDOWN) {
            updateSabers(dt)
        }
    }

    override fun updatePlaying(dt: Float) {
        timeLeft -= dt
        if (timeLeft <= 0f) {
            timeLeft = 0f
            endRound(when {
                slashed >= 35 -> "Neon Legend! $slashed cubes slashed!"
                slashed >= 15 -> "Awesome rhythm! $slashed slashed!"
                else -> "$slashed cubes slashed! Ready for an encore?"
            })
            return
        }

        // 1. Live Spotify / room-audio beat sync OR built-in synthwave engine.
        val audio = frame.input.audioBeat
        val liveMic = activeTrack == Track.CUSTOM && audio.signalActive
        if (liveMic) {
            liveBpm += (audio.bpm.coerceIn(76f, 168f) - liveBpm) * approach(4f, dt)
            liveBeatLocked = audio.confidence >= 0.35f
            eqBands[0] = maxOf(eqBands[0], audio.bass)
            eqBands[1] = maxOf(eqBands[1], audio.midLow)
            eqBands[2] = maxOf(eqBands[2], audio.midHigh)
            eqBands[3] = maxOf(eqBands[3], audio.treble)
            if (audio.beatCount > lastAudioBeatCount) {
                lastAudioBeatCount = audio.beatCount
                beatPulse = maxOf(beatPulse, 0.95f)
                onBeatTick()
            } else if (!liveBeatLocked) {
                advanceSynthClock(dt, silent = true)
            }
        } else {
            liveBeatLocked = false
            liveBpm = activeTrack.bpm
            advanceSynthClock(dt, silent = activeTrack == Track.CUSTOM)
        }

        // 2. Track player body baseline for wall ducking / sidestepping.
        val body = frame.input.body
        val ls = Joint.LEFT_SHOULDER.ordinal
        val rs = Joint.RIGHT_SHOULDER.ordinal
        if (frame.input.hasBody && body.visible[ls] && body.visible[rs]) {
            val sx = (body.sx[ls] + body.sx[rs]) * 0.5f
            val sy = (body.sy[ls] + body.sy[rs]) * 0.5f
            if (standShoulderY.isNaN()) {
                standShoulderY = sy
                standCenterX = sx
                standTorso = body.torsoOnScreen.coerceAtLeast(0.12f)
            } else {
                // Gently adapt standing height when upright.
                if (sy > standShoulderY - standTorso * 0.18f) {
                    standShoulderY += (sy - standShoulderY) * approach(0.4f, dt)
                }
            }
        }

        // 3. Advance 3D notes down the highway toward the slash gate (z = HIT_Z).
        val playerDucking = !standShoulderY.isNaN() && frame.input.hasBody && body.visible[ls] && body.visible[rs] &&
            ((body.sy[ls] + body.sy[rs]) * 0.5f) < standShoulderY - standTorso * 0.24f
        val playerOffset = if (!standCenterX.isNaN() && frame.input.hasBody && body.visible[ls] && body.visible[rs]) {
            ((body.sx[ls] + body.sx[rs]) * 0.5f - standCenterX) / standTorso
        } else 0f

        for (n in notes) {
            n.z -= tune.speed * dt
            if (n.resolved) continue

            // Check laser wall collision as it passes the player!
            if (n.kind == NoteKind.WALL_DUCK || n.kind == NoteKind.WALL_LEFT || n.kind == NoteKind.WALL_RIGHT) {
                if (n.z <= HIT_Z + 0.5f) {
                    n.resolved = true
                    val blocked = when (n.kind) {
                        NoteKind.WALL_DUCK -> !playerDucking && frame.input.hasBody
                        NoteKind.WALL_LEFT -> playerOffset < -0.18f && frame.input.hasBody
                        NoteKind.WALL_RIGHT -> playerOffset > 0.18f && frame.input.hasBody
                        else -> false
                    }
                    if (blocked) {
                        streak = 0
                        wallHitFlash = 0.85f
                        hitShake = 0.85f
                        frame.sound.play(Sfx.BONK, 0.7f)
                        floater("OUCH! Dodge walls!", aspect * 0.5f, 0.62f, 0.052f, 1f, 0.35f, 0.35f)
                    } else {
                        dodgedWalls++
                        streak++
                        bestStreak = maxOf(bestStreak, streak)
                        addScore(50 * multiplier(), aspect * 0.5f, 0.62f, 0.45f, 1f, 0.75f)
                        frame.sound.play(Sfx.SWOOSH, 0.5f)
                    }
                }
                continue
            }

            // Check saber slash collision when cube is inside the generous 3D hit window!
            if (n.z in (HIT_Z - 1.55f)..(HIT_Z + 2.35f)) {
                val p = projectNote(n)
                if (p != null) {
                    val nx = p[0]
                    val ny = p[1]
                    val hitR = (0.68f * p[3]).coerceIn(0.08f, 0.18f)
                    val hitIdx = checkSaberHit(n, nx, ny, hitR)
                    if (hitIdx >= 0) {
                        n.resolved = true
                        n.hit = true
                        onCubeSlashed(n, nx, ny, hitIdx)
                        continue
                    }
                }
            }

            // Missed note behind the player.
            if (n.z < HIT_Z - 1.75f) {
                n.resolved = true
                missed++
                streak = 0
                frame.sound.play(Sfx.THUD, 0.35f)
            }
        }
        notes.removeAll { it.z < -2.2f || (it.resolved && it.hit) }
    }

    private fun advanceSynthClock(dt: Float, silent: Boolean) {
        val eighthSec = 30f / liveBpm.coerceIn(72f, 170f)
        musicClock += dt
        while (musicClock >= eighthSec) {
            musicClock -= eighthSec
            playSynthStep(musicStep++, eighthSec, silent)
        }
    }

    private fun midiToHz(midi: Int): Float = (440.0 * Math.pow(2.0, (midi - 69) / 12.0)).toFloat()

    private fun playSynthStep(step: Int, stepSec: Float, silent: Boolean) {
        val inBar = step % 8
        val bar = (step / 8) % 4
        if (inBar % 2 == 0) {
            beatPulse = 1f
            eqBands[0] = maxOf(eqBands[0], 0.92f)
            onBeatTick()
        }
        if (inBar == 2 || inBar == 6) eqBands[2] = maxOf(eqBands[2], 0.88f)
        if (inBar % 2 == 1) eqBands[3] = maxOf(eqBands[3], 0.78f)
        if (silent || settings.hasBundledMusic) {
            eqBands[1] = maxOf(eqBands[1], 0.74f)
            return
        }

        val snd = frame.sound
        if (inBar == 0 || inBar == 4) {
            snd.play(Sfx.KICK, 0.68f, 0f)
            eqBands[0] = 1f
        }
        if (inBar == 2 || inBar == 6) {
            snd.play(Sfx.CLAP, 0.44f, 0f)
            eqBands[2] = 0.90f
        }
        if (inBar % 2 == 1) {
            snd.play(Sfx.HIHAT, 0.28f, if (inBar == 1 || inBar == 5) -0.3f else 0.3f)
            eqBands[3] = 0.78f
        }
        val bassRoot = when (activeTrack) {
            Track.CYBER -> intArrayOf(45, 48, 50, 52)[bar]      // A minor synthwave
            Track.HYPER -> intArrayOf(48, 53, 55, 50)[bar]      // C electro
            Track.OVERDRIVE -> intArrayOf(50, 53, 57, 55)[bar]  // D trance
            Track.CUSTOM -> 48
        }
        val bassPitch = if (inBar % 2 == 1) bassRoot + 12 else bassRoot
        snd.playNote(midiToHz(bassPitch), stepSec * 0.85f, Wave.SQUARE, 0.20f)
        eqBands[1] = maxOf(eqBands[1], 0.78f)
        if (inBar == 0 || inBar == 3 || inBar == 6) {
            val lead = bassRoot + 24 + intArrayOf(0, 3, 7, 10, 12)[(step + bar) % 5]
            snd.playNote(midiToHz(lead), stepSec * 0.9f, Wave.TRIANGLE, 0.18f, pan = if (inBar == 3) -0.35f else 0.35f)
            eqBands[2] = maxOf(eqBands[2], 0.85f)
        }
    }

    private fun onBeatTick() {
        beatAccum += 1f
        if (beatAccum < tune.beatsPerNote) return
        beatAccum -= tune.beatsPerNote

        // Don't overcrowd the highway.
        if (notes.count { !it.resolved } >= 6) return
        val spawnZ = SPAWN_Z

        // Occasional laser barrier wall for full-body ducking / sidestepping.
        if (rng.nextFloat() < tune.wallChance && notes.none { it.z > spawnZ - 14f && isWall(it.kind) }) {
            val wallKind = when (rng.nextInt(3)) {
                0 -> NoteKind.WALL_DUCK
                1 -> NoteKind.WALL_LEFT
                else -> NoteKind.WALL_RIGHT
            }
            notes += Note(0, 1, wallKind, CutDir.ANY, spawnZ)
            return
        }

        // Golden bonus star orb (~11% chance).
        if (rng.nextFloat() < 0.11f) {
            val lane = rng.nextInt(3) - 1
            notes += Note(lane, 1, NoteKind.GOLD_ORB, CutDir.ANY, spawnZ)
            return
        }

        // Left Cyan or Right Magenta rhythm cube with directional slash arrow.
        val isRight = rng.nextBoolean()
        val kind = if (isRight) NoteKind.RIGHT_MAGENTA else NoteKind.LEFT_CYAN
        val lane = if (isRight) (if (rng.nextFloat() < 0.75f) 1 else 0) else (if (rng.nextFloat() < 0.75f) -1 else 0)
        val row = if (rng.nextFloat() < 0.55f) 0 else 1
        val dir = if (!tune.requireDir) CutDir.ANY else when (rng.nextInt(4)) {
            0 -> CutDir.DOWN
            1 -> CutDir.UP
            2 -> if (isRight) CutDir.RIGHT else CutDir.LEFT
            else -> CutDir.DOWN
        }
        notes += Note(lane, row, kind, dir, spawnZ)
    }

    private fun isWall(k: NoteKind) = k == NoteKind.WALL_DUCK || k == NoteKind.WALL_LEFT || k == NoteKind.WALL_RIGHT

    private fun updateSabers(dt: Float) {
        val input = frame.input
        val now = frame.time

        fun feed(saber: SlashTrail, bx: Float, by: Float, tx: Float, ty: Float) {
            saber.baseX = bx; saber.baseY = by
            saber.tipX = tx; saber.tipY = ty
            if (saber.lastTime >= 0f && now > saber.lastTime) {
                val span = (now - saber.lastTime).coerceIn(1f / 120f, 0.2f)
                val dvx = (tx - saber.lastX) / span
                val dvy = (ty - saber.lastY) / span
                saber.vx = saber.vx * 0.35f + dvx * 0.65f
                saber.vy = saber.vy * 0.35f + dvy * 0.65f
                saber.speed = hypot(saber.vx, saber.vy)
            }
            saber.lastX = tx; saber.lastY = ty; saber.lastTime = now
            saber.has = true
            val limit = saber.x.size
            if (saber.n < limit) {
                saber.x[saber.n] = tx; saber.y[saber.n] = ty; saber.n++
            } else {
                for (k in 0 until limit - 1) { saber.x[k] = saber.x[k + 1]; saber.y[k] = saber.y[k + 1] }
                saber.x[limit - 1] = tx; saber.y[limit - 1] = ty
            }
        }

        if (input.hasBody) {
            val b = input.body
            val t = b.torsoOnScreen
            val pairs = arrayOf(
                Triple(0, Joint.LEFT_ELBOW.ordinal, Joint.LEFT_WRIST.ordinal),
                Triple(1, Joint.RIGHT_ELBOW.ordinal, Joint.RIGHT_WRIST.ordinal),
            )
            for ((idx, el, wr) in pairs) {
                if (b.visible[wr]) {
                    val wx = b.sx[wr]; val wy = b.sy[wr]
                    val ex = if (b.visible[el]) b.sx[el] else wx
                    val ey = if (b.visible[el]) b.sy[el] else wy - 0.1f
                    val dx = wx - ex; val dy = wy - ey
                    val len = hypot(dx, dy).coerceAtLeast(0.001f)
                    val bladeLen = t * 0.92f
                    val tx = wx + (dx / len) * bladeLen
                    val ty = wy + (dy / len) * bladeLen
                    feed(sabers[idx], wx, wy, tx, ty)
                } else {
                    sabers[idx].has = false
                    sabers[idx].n = (sabers[idx].n - 1).coerceAtLeast(0)
                }
            }
        } else if (input.fingerDown) {
            val side = if (input.fingerX < aspect * 0.5f) 0 else 1
            val s = sabers[side]
            feed(s, input.fingerX, (input.fingerY - 0.14f).coerceAtLeast(0.02f), input.fingerX, input.fingerY)
            sabers[1 - side].has = false
        } else {
            for (s in sabers) {
                s.speed = (s.speed - dt * 6f).coerceAtLeast(0f)
                if (s.n > 0) s.n--
            }
        }
    }

    private fun checkSaberHit(n: Note, nx: Float, ny: Float, hitR: Float): Int {
        // Determine which saber(s) can slice this note (any saber works on Gold Orbs or Rookie!).
        val allowed = when {
            n.kind == NoteKind.GOLD_ORB || difficulty == Difficulty.ROOKIE -> intArrayOf(0, 1)
            n.kind == NoteKind.LEFT_CYAN -> intArrayOf(0)
            else -> intArrayOf(1)
        }
        val minSpd = if (frame.input.fingerDown) 0.25f else tune.minSlashSpeed
        for (i in allowed) {
            val s = sabers[i]
            if (!s.has) continue
            // Distance from cube center to the saber blade segment [base -> tip].
            val d = pointToSegDist(nx, ny, s.baseX, s.baseY, s.tipX, s.tipY)
            if (d <= hitR && s.speed >= minSpd) {
                // On All-Star/Pro, reward clean directional slashes (still forgiving within 105° cone).
                if (n.dir != CutDir.ANY && s.speed > 0.01f) {
                    val align = (s.vx * n.dir.dx + s.vy * n.dir.dy) / s.speed
                    if (align < -0.25f) continue
                }
                return i
            }
        }
        return -1
    }

    private fun pointToSegDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l2 = dx * dx + dy * dy
        if (l2 < 1e-6f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    private fun onCubeSlashed(n: Note, nx: Float, ny: Float, saberIdx: Int) {
        slashed++
        streak++
        bestStreak = maxOf(bestStreak, streak)
        if (saberIdx == 0) slashFlashL = 1f else slashFlashR = 1f
        hitShake = if (n.kind == NoteKind.GOLD_ORB) 0.75f else 0.35f

        val perfect = abs(n.z - HIT_Z) < 0.75f
        val basePts = when {
            n.kind == NoteKind.GOLD_ORB -> 250
            perfect -> 120
            else -> 80
        }
        val pts = basePts * multiplier()
        val (cr, cg, cb) = noteColor(n.kind)
        addScore(pts, nx, ny + 0.07f, cr, cg, cb)
        if (n.kind == NoteKind.GOLD_ORB) {
            banner("MEGA SLASH!", "+$pts", 1f, 0.92f, 0.32f, 0.9f)
            frame.sound.play(Sfx.CHIME, 0.9f)
            confetti(nx, ny, 35)
        } else if (perfect) {
            floater("PERFECT!", nx, ny + 0.13f, 0.044f, 0.45f, 1f, 0.72f)
            frame.sound.play(Sfx.SWOOSH, 0.85f, ((nx / aspect) * 2f - 1f).coerceIn(-1f, 1f))
        } else {
            frame.sound.play(Sfx.SWOOSH, 0.7f, ((nx / aspect) * 2f - 1f).coerceIn(-1f, 1f))
        }
        if (streak > 0 && streak % 10 == 0) {
            banner("FEVER x${multiplier()}!", "$streak streak!", 0.35f, 1f, 0.85f, 1.1f)
            frame.sound.play(Sfx.CHEER, 0.6f)
        }

        // Burst into 2 sliced glowing cube halves + sparkling neon plasma shards!
        for (side in listOf(-1f, 1f)) {
            shards += Shard(
                nx + side * 0.025f, ny,
                side * (0.38f + fxRng.nextFloat() * 0.25f), 0.28f + fxRng.nextFloat() * 0.22f,
                0.048f, side * 0.25f, side * 5.5f, 0f, cr, cg, cb, glow = false,
            )
        }
        repeat(12) {
            val a = fxRng.nextFloat() * PI.toFloat() * 2f
            val spd = 0.28f + fxRng.nextFloat() * 0.55f
            shards += Shard(
                nx, ny, cos(a) * spd, sin(a) * spd + 0.12f,
                0.014f + fxRng.nextFloat() * 0.014f, a, 8f, 0f, cr, cg, cb, glow = true,
            )
        }
    }

    private fun noteWorldX(lane: Int) = lane * LANE_SPACING
    private fun noteWorldY(row: Int) = if (row == 0) 1.05f else 1.72f

    private fun projectNote(n: Note): FloatArray? {
        tmp.set(noteWorldX(n.lane), noteWorldY(n.row), n.z)
        return if (cam.project(tmp, proj)) proj else null
    }

    private fun noteColor(k: NoteKind): Triple<Float, Float, Float> = when (k) {
        NoteKind.LEFT_CYAN -> Triple(0.14f, 0.92f, 1.0f)
        NoteKind.RIGHT_MAGENTA -> Triple(1.0f, 0.22f, 0.78f)
        NoteKind.GOLD_ORB -> Triple(1.0f, 0.88f, 0.25f)
        else -> Triple(1.0f, 0.22f, 0.28f)
    }

    // --- Drawing --------------------------------------------------------------------------------

    override fun drawBackground() {
        tunnelShader.use()
        tunnelShader.set1f("uTime", frame.time)
        tunnelShader.set3f("uCamPos", cam.position.x, cam.position.y, cam.position.z)
        tunnelShader.set3f("uCamRight", cam.right.x, cam.right.y, cam.right.z)
        tunnelShader.set3f("uCamUp", cam.up.x, cam.up.y, cam.up.z)
        tunnelShader.set3f("uCamFwd", cam.forward.x, cam.forward.y, cam.forward.z)
        tunnelShader.set1f("uTanHalfFov", cam.tanHalfFov)
        tunnelShader.set1f("uAspect", aspect)
        tunnelShader.set1f("uScroll", scrollDist)
        tunnelShader.set1f("uBeat", beatPulse)
        tunnelShader.set1f("uCombo", (streak / 20f).coerceIn(0f, 1f))
        tunnelShader.set4f("uBands", eqBands[0], eqBands[1], eqBands[2], eqBands[3])
        tunnelShader.set2f("uSlashFlash", slashFlashL, slashFlashR)
        gl.drawFullscreen()
    }

    override fun drawWorld() {
        // Draw notes back-to-front by world Z so closer 3D objects cleanly overlap farther ones!
        val sorted = notes.filter { !it.resolved || !it.hit }.sortedByDescending { it.z }
        for (n in sorted) {
            if (isWall(n.kind)) drawLaserWall(n) else drawRhythmCube(n)
        }

        // Draw exploded neon cube halves & plasma sparks.
        for (s in shards) {
            val a = (1f - s.age / 0.72f).coerceIn(0f, 1f)
            if (s.glow) {
                shape(Shapes.GLOW, s.x, s.y, s.size * 2.2f, s.r, s.g, s.b, a * 0.75f)
                shape(Shapes.DISC, s.x, s.y, s.size * 0.55f, 1f, 1f, 1f, a)
            } else {
                shape(Shapes.GLOW, s.x, s.y, s.size * 1.9f, s.r, s.g, s.b, a * 0.4f)
                shape(Shapes.ROUND_RECT, s.x, s.y, s.size, s.r, s.g, s.b, a, angle = s.angle, p1 = 0.55f, p2 = 0.18f, p3 = 1f)
            }
        }

        // Draw dual 3D glowing energy sabers & multi-frame slash ribbons!
        if (phase == Phase.PLAYING || phase == Phase.COUNTDOWN) {
            drawSaber(sabers[0], 0.12f, 0.92f, 1.0f)
            drawSaber(sabers[1], 1.0f, 0.22f, 0.78f)
        }

        // Red impact flash if player clipped a laser wall.
        if (wallHitFlash > 0f) {
            panel(aspect * 0.5f, 0.5f, aspect * 1.1f, 1.1f, 0f, 1f, 0.15f, 0.2f, wallHitFlash * 0.35f)
        }

        if (phase == Phase.PLAYING) {
            drawSaberHud()
        }
    }

    private fun drawRhythmCube(n: Note) {
        val wx = noteWorldX(n.lane)
        val wy = noteWorldY(n.row)
        val fog = (1f - (n.z / SPAWN_Z)).coerceIn(0.18f, 1f)
        val (cr, cg, cb) = noteColor(n.kind)

        // Real projected glossy floor reflection underneath the flying cube!
        tmp.set(wx, 0.02f, n.z)
        if (cam.project(tmp, proj)) {
            val rx = proj[0]; val ry = proj[1]; val rs = proj[3]
            shape(Shapes.GLOW, rx, ry, (0.58f * rs).coerceIn(0.015f, 0.18f), cr, cg, cb, 0.38f * fog)
        }

        tmp.set(wx, wy, n.z)
        if (!cam.project(tmp, proj)) return
        val sx = proj[0]; val sy = proj[1]; val sc = proj[3]
        val size = (0.48f * sc).coerceIn(0.016f, 0.175f)
        val inZone = n.z in (HIT_Z - 1.2f)..(HIT_Z + 2.5f)
        val pulse = 1f + beatPulse * 0.09f + (if (inZone) 0.12f else 0f)

        // Outer neon bloom aura.
        shape(Shapes.GLOW, sx, sy, size * 2.4f * pulse, cr, cg, cb, (0.42f + 0.3f * beatPulse) * fog)

        if (n.kind == NoteKind.GOLD_ORB) {
            shape(Shapes.DISC, sx, sy, size * 0.85f * pulse, 1f, 0.85f, 0.22f, fog)
            shape(Shapes.STAR, sx, sy, size * 0.65f * pulse, 1f, 1f, 0.85f, fog, angle = frame.time * 2.4f)
            shape(Shapes.RING, sx, sy, size * 1.15f * pulse, 1f, 0.92f, 0.4f, fog * 0.8f, p1 = 0.14f)
            return
        }

        // 3D beveled cube illusion: darker rear depth side + bright neon front face + crisp specular rim!
        val depthOffX = (aspect * 0.5f - sx) * 0.09f
        val depthOffY = (0.52f - sy) * 0.09f
        panel(sx + depthOffX, sy + depthOffY, size * 1.72f * pulse, size * 1.72f * pulse, size * 0.32f, cr * 0.35f, cg * 0.35f, cb * 0.45f, 0.92f * fog, rim = 0.5f)
        panel(sx, sy, size * 1.65f * pulse, size * 1.65f * pulse, size * 0.30f, cr * 0.78f, cg * 0.78f, cb * 0.88f, 0.96f * fog, rim = 1.0f)
        panel(sx, sy + size * 0.12f, size * 1.15f * pulse, size * 0.88f * pulse, size * 0.22f, 1f, 1f, 1f, 0.16f * fog)

        // Crisp white directional slash chevron (or glowing center core for ANY-cut cubes).
        if (n.dir == CutDir.ANY) {
            shape(Shapes.DISC, sx, sy, size * 0.34f * pulse, 1f, 1f, 1f, 0.95f * fog)
        } else {
            val ang = atan2(n.dir.dy, n.dir.dx)
            val tipX = sx + cos(ang) * size * 0.42f
            val tipY = sy + sin(ang) * size * 0.42f
            val wing1 = ang + 2.35f
            val wing2 = ang - 2.35f
            val arm = size * 0.48f
            val thick = (size * 0.12f).coerceAtLeast(0.003f)
            capsule(tipX, tipY, tipX + cos(wing1) * arm, tipY + sin(wing1) * arm, thick, 1f, 1f, 1f, 0.96f * fog)
            capsule(tipX, tipY, tipX + cos(wing2) * arm, tipY + sin(wing2) * arm, thick, 1f, 1f, 1f, 0.96f * fog)
        }
    }

    private fun drawLaserWall(n: Note) {
        val fog = (1f - (n.z / SPAWN_Z)).coerceIn(0.15f, 1f)
        val (wx, wy, ww, wh, cue) = when (n.kind) {
            NoteKind.WALL_DUCK -> arrayOf(0f, 1.95f, 3.6f, 0.95f, "DUCK!")
            NoteKind.WALL_LEFT -> arrayOf(-1.0f, 1.35f, 1.55f, 2.3f, "STEP RIGHT!")
            else -> arrayOf(1.0f, 1.35f, 1.55f, 2.3f, "STEP LEFT!")
        }
        tmp.set(wx as Float, wy as Float, n.z)
        if (!cam.project(tmp, proj)) return
        val sx = proj[0]; val sy = proj[1]; val sc = proj[3]
        val w = ((ww as Float) * sc).coerceIn(0.04f, aspect * 0.95f)
        val h = ((wh as Float) * sc).coerceIn(0.04f, 0.65f)
        val pulse = 0.72f + 0.28f * sin(frame.time * 14f)
        panel(sx, sy, w, h, 0.025f, 1f, 0.12f, 0.22f, 0.42f * fog * pulse, rim = 1f)
        // Bright glowing laser frame rails.
        capsule(sx - w * 0.48f, sy - h * 0.48f, sx + w * 0.48f, sy - h * 0.48f, 0.006f, 1f, 0.45f, 0.5f, 0.95f * fog)
        capsule(sx - w * 0.48f, sy + h * 0.48f, sx + w * 0.48f, sy + h * 0.48f, 0.006f, 1f, 0.45f, 0.5f, 0.95f * fog)
        if (n.z < 24f) {
            label(cue as String, sx, sy, (0.048f * (sc * 2.2f).coerceIn(0.6f, 1.15f)), 1f, 0.95f, 0.55f, fog)
        }
    }

    private fun drawSaber(s: SlashTrail, r: Float, g: Float, b: Float) {
        if (!s.has) return
        // Multi-frame glowing neon slash ribbon!
        if (s.n >= 2) {
            for (i in 1 until s.n) {
                val frac = i.toFloat() / s.n
                capsule(
                    s.x[i - 1], s.y[i - 1], s.x[i], s.y[i],
                    0.018f * frac, r, g, b, frac * 0.52f, Shapes.GLOW_CAPSULE,
                )
            }
        }
        // Metallic hilt + blazing outer plasma halo + pure hot-white saber core!
        val dx = s.tipX - s.baseX; val dy = s.tipY - s.baseY
        val hiltX = s.baseX - dx * 0.18f; val hiltY = s.baseY - dy * 0.18f
        capsule(hiltX, hiltY, s.baseX, s.baseY, 0.015f, 0.24f, 0.26f, 0.34f, 1f)
        capsule(s.baseX, s.baseY, s.tipX, s.tipY, 0.032f, r, g, b, 0.55f, Shapes.GLOW_CAPSULE)
        capsule(s.baseX, s.baseY, s.tipX, s.tipY, 0.012f, 1f, 1f, 1f, 0.98f)
        shape(Shapes.GLOW, s.tipX, s.tipY, 0.055f, r, g, b, 0.72f)
    }

    private fun drawSaberHud() {
        val cx = aspect * 0.5f
        // Compact glass Rhythm & Combo Telemetry Strip at top center!
        val w = 0.56f
        panel(cx, 0.935f, w, 0.072f, 0.022f, 0.06f, 0.05f, 0.17f, 0.85f, rim = 0.9f)
        val bpmLabel = if (activeTrack == Track.CUSTOM && liveBeatLocked) "${liveBpm.toInt()} BPM · LIVE LOCK"
        else if (activeTrack == Track.CUSTOM) "${liveBpm.toInt()} BPM · LISTENING"
        else "${liveBpm.toInt()} BPM · ${activeTrack.label}"
        label(bpmLabel, cx - 0.06f, 0.935f, 0.028f, 0.45f, 0.96f, 1f)

        // Pulsing beat orb on the right of the telemetry pill.
        val bx = cx + w * 0.39f
        shape(Shapes.GLOW, bx, 0.935f, 0.032f + beatPulse * 0.014f, 1f, 0.28f, 0.8f, 0.5f + 0.45f * beatPulse)
        shape(Shapes.DISC, bx, 0.935f, 0.012f + beatPulse * 0.004f, 1f, 0.92f, 0.5f, 1f)

        if (streak >= 3) {
            val sx = aspect - 0.17f
            panel(sx, 0.845f, 0.25f, 0.062f, 0.02f, 0.12f, 0.06f, 0.26f, 0.85f, rim = 0.95f)
            label("STREAK $streak · x${multiplier()}", sx, 0.845f, 0.029f, 1f, 0.9f, 0.35f)
        }
    }

    override fun drawOverDetails() {
        label("Score $score", aspect * 0.5f, 0.58f, 0.1f)
        label("$slashed slashed   ·   Best streak $bestStreak   ·   $dodgedWalls walls dodged", aspect * 0.5f, 0.5f, 0.042f, 0.7f, 0.95f, 1f)
    }

    companion object {
        const val SPAWN_Z = 44f
        const val HIT_Z = 1.65f
        const val LANE_SPACING = 0.95f
    }
}
