package com.openplay.games.dance

import com.openplay.audio.Sfx
import com.openplay.audio.Wave
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.Shapes
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import com.openplay.pose.BodyMapper
import com.openplay.pose.Joint
import com.openplay.util.approach
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Dance Party!: a cartoon dance coach grooves to a beat-synced pop song on stage, striking
 * clear dance moves every bar while the player mirrors their moves in front of the camera.
 *
 * Matching a move fills the player's spotlight meter and scores Perfect, Great, or Good with
 * streak bonuses. All eight moves keep arms uncrossed so the hands-free X-arms exit gesture
 * never false-triggers while dancing.
 */
class DanceGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("dance", "Dance Party!", settings, scores) {

    override val howToPlay = "Watch the dance coach groove to the music\n" +
        "and match each move before the beat finishes!"
    override val bestPosition = "Stand centered 2-3 m back, facing the TV,\nwith your whole body in view and room to groove!"
    override val tagline = "Match moves to the music"

    /**
     * One choreographed dance move. Target coach arm positions are in torso-lengths relative to
     * the coach's shoulder midpoint (screen-left is -x, screen-right is +x, up is +y).
     */
    enum class Move(
        val label: String,
        val cue: String,
        val leX: Float, val leY: Float, val lwX: Float, val lwY: Float,
        val reX: Float, val reY: Float, val rwX: Float, val rwY: Float,
        val lean: Float = 0f,
        val duck: Float = 0f,
    ) {
        HANDS_UP(
            "HANDS UP!", "Both hands high!",
            -0.46f, 0.36f, -0.38f, 0.88f,
            0.46f, 0.36f, 0.38f, 0.88f,
        ),
        T_POSE(
            "AIRPLANE!", "Stretch both arms wide!",
            -0.62f, 0.02f, -1.12f, 0.06f,
            0.62f, 0.02f, 1.12f, 0.06f,
        ),
        LEFT_HIGH(
            "REACH LEFT!", "Left arm up, right down!",
            -0.44f, 0.38f, -0.34f, 0.92f,
            0.45f, -0.36f, 0.42f, -0.78f,
            lean = -0.06f,
        ),
        RIGHT_HIGH(
            "REACH RIGHT!", "Right arm up, left down!",
            -0.45f, -0.36f, -0.42f, -0.78f,
            0.44f, 0.38f, 0.34f, 0.92f,
            lean = 0.06f,
        ),
        FLEX(
            "SUPER FLEX!", "Elbows wide, hands up!",
            -0.68f, -0.02f, -0.68f, 0.56f,
            0.68f, -0.02f, 0.68f, 0.56f,
        ),
        DISCO_RIGHT(
            "DISCO RIGHT!", "Point high right!",
            -0.52f, -0.38f, -0.26f, -0.78f,
            0.58f, 0.34f, 0.96f, 0.82f,
            lean = 0.1f,
        ),
        DISCO_LEFT(
            "DISCO LEFT!", "Point high left!",
            -0.58f, 0.34f, -0.96f, 0.82f,
            0.52f, -0.38f, 0.26f, -0.78f,
            lean = -0.1f,
        ),
        GROOVE_LOW(
            "DROP LOW!", "Bend knees and groove!",
            -0.6f, -0.18f, -0.92f, -0.08f,
            0.6f, -0.18f, 0.92f, -0.08f,
            duck = 0.28f,
        ),
    }

    private class Tuning(
        val bpm: Float,
        val totalMoves: Int,
        val pool: List<Move>,
        val matchThreshold: Float,
        val holdTarget: Float,
    )

    private class MusicNote(var x: Float, var y: Float, var vx: Float, var vy: Float, var age: Float, val r: Float, val g: Float, val b: Float)

    private lateinit var stageShader: GlProgram
    private lateinit var tune: Tuning

    // Routine and rhythm clock.
    val routine = ArrayList<Move>()
    var moveIndex = 0
        private set
    val currentMove: Move
        get() = routine.getOrElse(moveIndex) { Move.HANDS_UP }
    val nextMove: Move?
        get() = routine.getOrNull(moveIndex + 1)

    var matchedMoves = 0
        private set
    var perfectMoves = 0
        private set
    var streak = 0
        private set
    var bestStreak = 0
        private set

    /** Instantaneous pose match quality 0..1 for the current move. */
    var matchNow = 0f
        private set
    /** Progress 0..1 toward locking in the current move. */
    var moveFill = 0f
        private set

    private var songTime = 0f
    private var lastStep = -1
    private var beatPulse = 0f
    private var barBeat = 0
    private var moveTime = 0f
    private var matchedSeconds = 0f
    private var lockedIn = false
    private var standShoulderY = Float.NaN
    private var standTorso = 0.25f
    private var touchPulse = 0f

    // Smoothed animated coach pose so transitions between dance moves feel fluid.
    private val coachPos = FloatArray(10) // leX, leY, lwX, lwY, reX, reY, rwX, rwY, lean, duck
    private var previewClock = 0f
    private var previewMove = Move.HANDS_UP
    private val notes = ArrayList<MusicNote>()

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        stageShader = gl.shaders.program("fullscreen.vert", "dance.frag")
    }

    // --- Round flow -----------------------------------------------------------------------------

    override fun startRound() {
        tune = tuningFor(difficulty)
        routine.clear()
        var prev: Move? = null
        repeat(tune.totalMoves) {
            val choices = tune.pool.filter { it != prev }
            val pick = choices[rng.nextInt(choices.size)]
            routine += pick
            prev = pick
        }
        moveIndex = 0
        matchedMoves = 0
        perfectMoves = 0
        streak = 0
        bestStreak = 0
        matchNow = 0f
        moveFill = 0f
        songTime = 0f
        lastStep = -1
        beatPulse = 0f
        barBeat = 0
        moveTime = 0f
        matchedSeconds = 0f
        lockedIn = false
        standShoulderY = Float.NaN
        standTorso = 0.25f
        touchPulse = 0f
        snapCoachTo(currentMove)
    }

    private fun tuningFor(d: Difficulty) = when (d) {
        Difficulty.ROOKIE -> Tuning(
            bpm = 92f, totalMoves = 14,
            pool = listOf(Move.HANDS_UP, Move.T_POSE, Move.LEFT_HIGH, Move.RIGHT_HIGH, Move.FLEX),
            matchThreshold = 0.55f, holdTarget = 0.45f,
        )
        Difficulty.ALL_STAR -> Tuning(
            bpm = 108f, totalMoves = 18,
            pool = Move.entries,
            matchThreshold = 0.62f, holdTarget = 0.55f,
        )
        Difficulty.PRO -> Tuning(
            bpm = 122f, totalMoves = 22,
            pool = Move.entries,
            matchThreshold = 0.7f, holdTarget = 0.62f,
        )
    }

    override fun statusText() = "Move ${minOf(moveIndex + 1, routine.size.coerceAtLeast(1))}/${routine.size.coerceAtLeast(1)}"

    override fun updateAlways(dt: Float) {
        if (!::tune.isInitialized) tune = tuningFor(difficulty)
        val body = frame.input.body
        body.anchorOffsetX = aspect * 0.19f
        body.anchorY = 0.29f
        body.torsoOnScreen = 0.23f

        beatPulse = (beatPulse - dt * 3.8f).coerceAtLeast(0f)
        touchPulse = (touchPulse - dt).coerceAtLeast(0f)

        // Update floating musical notes.
        for (n in notes) {
            n.age += dt
            n.x += (n.vx + sin(frame.time * 4f + n.y * 8f) * 0.04f) * dt
            n.y += n.vy * dt
        }
        notes.removeAll { it.age > 1.6f }

        // Animate the dance coach smoothly toward the active move (or preview moves on the title screen).
        val target = if (phase == Phase.PLAYING) currentMove else {
            previewClock += dt
            if (previewClock > 1.8f) {
                previewClock = 0f
                val all = Move.entries
                previewMove = all[(previewMove.ordinal + 1) % all.size]
            }
            previewMove
        }
        val k = approach(10f, dt)
        coachPos[0] += (target.leX - coachPos[0]) * k
        coachPos[1] += (target.leY - coachPos[1]) * k
        coachPos[2] += (target.lwX - coachPos[2]) * k
        coachPos[3] += (target.lwY - coachPos[3]) * k
        coachPos[4] += (target.reX - coachPos[4]) * k
        coachPos[5] += (target.reY - coachPos[5]) * k
        coachPos[6] += (target.rwX - coachPos[6]) * k
        coachPos[7] += (target.rwY - coachPos[7]) * k
        coachPos[8] += (target.lean - coachPos[8]) * k
        coachPos[9] += (target.duck - coachPos[9]) * k
    }

    override fun updatePlaying(dt: Float) {
        val beatSeconds = 60f / tune.bpm
        val stepSeconds = beatSeconds * 0.5f // 8th-note sequencer grid
        val barSeconds = beatSeconds * BEATS_PER_MOVE

        songTime += dt
        moveTime += dt

        // Advance the music sequencer on every 8th note.
        val step = (songTime / stepSeconds).toInt()
        if (step > lastStep) {
            lastStep = step
            playMusicStep(step, stepSeconds)
        }
        barBeat = ((moveTime / beatSeconds).toInt()).coerceIn(0, BEATS_PER_MOVE - 1)

        // Track standing shoulder height for Drop Low detection (only update while upright).
        updateStandingHeight()

        // Evaluate how well the player matches the current dance move.
        val input = frame.input
        if (!input.hasBody && input.taps > 0) touchPulse = 0.65f
        val rawMatch = when {
            input.hasBody -> evaluateMatch(currentMove, input.body)
            touchPulse > 0f -> 0.95f
            else -> 0f
        }
        matchNow += (rawMatch - matchNow) * approach(14f, dt)

        // Grace beat at the start of each move doesn't penalize, but matching early still counts!
        if (rawMatch >= tune.matchThreshold) {
            matchedSeconds += dt
        }
        moveFill = (matchedSeconds / tune.holdTarget).coerceIn(0f, 1f)

        // Instant joyful sparkle once the player locks in the pose cleanly.
        if (!lockedIn && moveFill >= 1f) {
            lockedIn = true
            frame.sound.play(Sfx.POP, 0.7f, 0.35f)
            spawnNotes(aspect * 0.69f, 0.58f, 4)
        }

        // End of this 4-beat bar: score the move and transition to the next!
        if (moveTime >= barSeconds) {
            scoreCurrentMove()
            moveIndex++
            if (moveIndex >= routine.size) {
                endRound(overMessage())
                return
            }
            moveTime -= barSeconds
            matchedSeconds = 0f
            moveFill = 0f
            lockedIn = false
        }
    }

    private fun scoreCurrentMove() {
        val px = aspect * 0.69f
        val py = 0.64f
        val holdRatio = matchedSeconds / tune.holdTarget
        when {
            holdRatio >= 1.0f -> {
                matchedMoves++
                perfectMoves++
                streak++
                bestStreak = maxOf(bestStreak, streak)
                val bonus = if (streak >= 3) minOf(streak, 8) * 15 else 0
                addScore(150 + bonus, px, py, 0.45f, 1f, 0.65f)
                banner("PERFECT!", if (streak >= 3) "$streak in a row!" else currentMove.label, 0.45f, 1f, 0.65f, 0.9f)
                frame.sound.play(Sfx.CHIME, 0.7f)
                if (streak % 4 == 0) {
                    frame.sound.play(Sfx.CHEER, 0.5f)
                    confetti(px, 0.65f, 35)
                }
            }
            holdRatio >= 0.6f -> {
                matchedMoves++
                streak++
                bestStreak = maxOf(bestStreak, streak)
                val bonus = if (streak >= 3) minOf(streak, 8) * 10 else 0
                addScore(100 + bonus, px, py, 1f, 0.92f, 0.35f)
                floater("GREAT!", px, py + 0.08f, 0.06f, 1f, 0.92f, 0.35f)
                frame.sound.play(Sfx.POP, 0.6f)
            }
            holdRatio >= 0.3f -> {
                matchedMoves++
                streak++
                bestStreak = maxOf(bestStreak, streak)
                addScore(50, px, py, 0.6f, 0.9f, 1f)
                floater("GOOD!", px, py + 0.08f, 0.055f, 0.6f, 0.9f, 1f)
                frame.sound.play(Sfx.CLICK, 0.6f)
            }
            else -> {
                streak = 0
                floater("Keep grooving!", px, py, 0.048f, 1f, 0.75f, 0.55f)
            }
        }
    }

    private fun overMessage(): String {
        val total = routine.size.coerceAtLeast(1)
        val pct = matchedMoves * 100 / total
        return when {
            pct >= 85 -> "Dance Superstar! $matchedMoves/$total moves!"
            pct >= 55 -> "Awesome moves! $matchedMoves/$total matched!"
            matchedMoves > 0 -> "Fun groove! $matchedMoves/$total moves!"
            else -> "Great warm-up! Dance again?"
        }
    }

    override fun drawOverDetails() {
        label("Score $score", aspect / 2f, 0.58f, 0.1f)
        label("$matchedMoves / ${routine.size} moves   ·   $perfectMoves perfect   ·   Best streak $bestStreak", aspect / 2f, 0.5f, 0.042f, 0.85f, 0.95f, 1f)
    }

    // --- Beat-synced synthesized pop song -------------------------------------------------------

    /** Plays one 8th-note step of a joyful, looping 4-bar kids dance song (C - G - Am - F). */
    private fun playMusicStep(step: Int, stepSec: Float) {
        val inBar = step % 8
        val bar = (step / 8) % 4
        val chorus = ((step / 32) % 2) == 1
        val snd = frame.sound

        // Pulse stage lights and spawn musical notes on every quarter-note beat.
        if (inBar % 2 == 0) {
            beatPulse = 1f
            spawnNotes(aspect * 0.31f, 0.66f, 1)
        }

        // Drums: four-on-the-floor kick, bright clap on 2 & 4, crisp offbeat hi-hats.
        if (inBar == 0 || inBar == 4 || (chorus && inBar == 6)) snd.play(Sfx.KICK, 0.65f, 0f)
        if (inBar == 2 || inBar == 6) snd.play(Sfx.CLAP, 0.45f, 0f)
        if (inBar % 2 == 1) snd.play(Sfx.HIHAT, 0.3f, if (inBar == 1 || inBar == 5) -0.25f else 0.25f)

        // Bouncy disco octave bassline following C -> G -> Am -> F.
        val bassRoot = BASS_ROOTS[bar]
        val bassFreq = if (inBar % 2 == 0) bassRoot else bassRoot * 2f
        if (inBar == 0 || inBar == 2 || inBar == 4 || inBar == 5 || inBar == 6) {
            snd.playNote(bassFreq, stepSec * 0.85f, Wave.TRIANGLE, 0.28f, -0.15f)
        }

        // Chord stabs on beats 2 & 4.
        if (inBar == 2 || inBar == 6) {
            val chord = CHORDS[bar]
            for (f in chord) snd.playNote(f, stepSec * 0.75f, Wave.SINE, 0.09f, 0.2f)
        }

        // Catchy lead melody (verse vs higher chorus phrase).
        val pattern = if (chorus) MELODY_CHORUS[bar] else MELODY_VERSE[bar]
        val noteHz = pattern[inBar]
        if (noteHz > 0f) {
            snd.playNote(noteHz, stepSec * 1.1f, if (chorus) Wave.SQUARE else Wave.SINE, if (chorus) 0.13f else 0.2f, 0.1f)
        }
    }

    private fun spawnNotes(x: Float, y: Float, count: Int) {
        repeat(count) {
            val c = NOTE_COLORS[rng.nextInt(NOTE_COLORS.size)]
            notes += MusicNote(
                x + (rng.nextFloat() - 0.5f) * 0.18f,
                y + (rng.nextFloat() - 0.5f) * 0.08f,
                (rng.nextFloat() - 0.5f) * 0.06f,
                0.12f + rng.nextFloat() * 0.1f,
                0f, c[0], c[1], c[2],
            )
        }
    }

    // --- Pose matching --------------------------------------------------------------------------

    private fun updateStandingHeight() {
        val pose = frame.input.pose ?: return
        val ls = Joint.LEFT_SHOULDER; val rs = Joint.RIGHT_SHOULDER
        val lh = Joint.LEFT_HIP; val rh = Joint.RIGHT_HIP
        if (!pose.visible(ls) || !pose.visible(rs)) return
        val sy = (pose.y(ls) + pose.y(rs)) * 0.5f
        val torso = if (pose.visible(lh) && pose.visible(rh)) {
            abs(sy - (pose.y(lh) + pose.y(rh)) * 0.5f)
        } else abs(pose.x(ls) - pose.x(rs)) * pose.imageAspect * 1.35f
        if (standShoulderY.isNaN()) {
            standShoulderY = sy
            standTorso = torso.coerceAtLeast(0.05f)
        } else if (sy > standShoulderY - standTorso * 0.15f) {
            // Gently track standing height while upright, never while squatting.
            standShoulderY += (sy - standShoulderY) * 0.015f
            standTorso += (torso.coerceAtLeast(0.05f) - standTorso) * 0.015f
        }
    }

    /**
     * Scores how well the player's current body pose matches [move] (0..1).
     * Uses screen-left vs screen-right wrists so matching always works like a mirror.
     */
    fun evaluateMatch(move: Move, body: BodyMapper): Float {
        val ls = Joint.LEFT_SHOULDER.ordinal; val rs = Joint.RIGHT_SHOULDER.ordinal
        val lw = Joint.LEFT_WRIST.ordinal; val rw = Joint.RIGHT_WRIST.ordinal
        val le = Joint.LEFT_ELBOW.ordinal; val re = Joint.RIGHT_ELBOW.ordinal
        if (!body.visible[ls] || !body.visible[rs] || !body.visible[lw] || !body.visible[rw]) return 0f
        val t = body.torsoOnScreen
        val shX = (body.sx[ls] + body.sx[rs]) * 0.5f
        val shY = (body.sy[ls] + body.sy[rs]) * 0.5f

        // Assign screen-left and screen-right limbs so visual mirroring works regardless of camera mirror flag.
        val leftFirst = body.sx[lw] <= body.sx[rw]
        val swL = if (leftFirst) lw else rw
        val swR = if (leftFirst) rw else lw
        val seL = if (leftFirst) le else re
        val seR = if (leftFirst) re else le

        val lx = (body.sx[swL] - shX) / t
        val ly = (body.sy[swL] - shY) / t
        val rx = (body.sx[swR] - shX) / t
        val ry = (body.sy[swR] - shY) / t

        fun ramp(value: Float, low: Float, high: Float) = ((value - low) / (high - low)).coerceIn(0f, 1f)
        fun near(value: Float, target: Float, tol: Float) = (1f - abs(value - target) / tol).coerceIn(0f, 1f)

        return when (move) {
            Move.HANDS_UP -> {
                val lUp = ramp(ly, 0.15f, 0.55f)
                val rUp = ramp(ry, 0.15f, 0.55f)
                minOf(lUp, rUp) * 0.6f + (lUp + rUp) * 0.2f
            }
            Move.T_POSE -> {
                val lOut = ramp(-lx, 0.38f, 0.85f)
                val rOut = ramp(rx, 0.38f, 0.85f)
                val lLvl = near(ly, 0f, 0.55f)
                val rLvl = near(ry, 0f, 0.55f)
                (lOut * lLvl + rOut * rLvl) * 0.5f
            }
            Move.LEFT_HIGH -> {
                val lUp = ramp(ly, 0.18f, 0.58f)
                val rDown = ramp(-ry, 0.05f, 0.45f)
                minOf(lUp, rDown) * 0.65f + (lUp + rDown) * 0.175f
            }
            Move.RIGHT_HIGH -> {
                val rUp = ramp(ry, 0.18f, 0.58f)
                val lDown = ramp(-ly, 0.05f, 0.45f)
                minOf(rUp, lDown) * 0.65f + (rUp + lDown) * 0.175f
            }
            Move.FLEX -> {
                val lWide = ramp(-lx, 0.25f, 0.62f)
                val rWide = ramp(rx, 0.25f, 0.62f)
                val lUp = ramp(ly, 0.08f, 0.42f)
                val rUp = ramp(ry, 0.08f, 0.42f)
                val elbowBonus = if (body.visible[seL] && body.visible[seR]) {
                    val lb = ramp((body.sy[swL] - body.sy[seL]) / t, 0.05f, 0.35f)
                    val rb = ramp((body.sy[swR] - body.sy[seR]) / t, 0.05f, 0.35f)
                    (lb + rb) * 0.5f
                } else 0.8f
                ((lWide * lUp + rWide * rUp) * 0.5f) * (0.4f + 0.6f * elbowBonus)
            }
            Move.DISCO_RIGHT -> {
                val rOut = ramp(rx, 0.28f, 0.72f)
                val rUp = ramp(ry, 0.15f, 0.55f)
                val lDown = ramp(-ly, 0.05f, 0.45f)
                minOf(rOut * rUp, lDown) * 0.6f + (rOut * rUp + lDown) * 0.2f
            }
            Move.DISCO_LEFT -> {
                val lOut = ramp(-lx, 0.28f, 0.72f)
                val lUp = ramp(ly, 0.15f, 0.55f)
                val rDown = ramp(-ry, 0.05f, 0.45f)
                minOf(lOut * lUp, rDown) * 0.6f + (lOut * lUp + rDown) * 0.2f
            }
            Move.GROOVE_LOW -> {
                val pose = frame.input.pose
                val dropScore = if (pose != null && !standShoulderY.isNaN() && pose.visible(Joint.LEFT_SHOULDER) && pose.visible(Joint.RIGHT_SHOULDER)) {
                    val sy = (pose.y(Joint.LEFT_SHOULDER) + pose.y(Joint.RIGHT_SHOULDER)) * 0.5f
                    ramp((standShoulderY - sy) / standTorso, 0.1f, 0.3f)
                } else 0f
                val armsLowWide = ramp(-lx, 0.35f, 0.7f) * ramp(rx, 0.35f, 0.7f) * ramp(-ly, 0.05f, 0.4f) * ramp(-ry, 0.05f, 0.4f)
                maxOf(dropScore, armsLowWide * 0.85f)
            }
        }
    }

    private fun snapCoachTo(m: Move) {
        coachPos[0] = m.leX; coachPos[1] = m.leY; coachPos[2] = m.lwX; coachPos[3] = m.lwY
        coachPos[4] = m.reX; coachPos[5] = m.reY; coachPos[6] = m.rwX; coachPos[7] = m.rwY
        coachPos[8] = m.lean; coachPos[9] = m.duck
    }

    // --- Drawing --------------------------------------------------------------------------------

    override fun drawBackground() {
        if (backdrop("bg_dance")) return
        stageShader.use()
        stageShader.set1f("uTime", frame.time)
        stageShader.set1f("uAspect", aspect)
        stageShader.set1f("uBeat", beatPulse)
        stageShader.set1f("uEnergy", (streak / 6f).coerceIn(0f, 1f))
        gl.drawFullscreen()
    }

    override fun drawWorld() {
        val coachX = aspect * 0.31f
        val playerX = aspect * 0.69f

        // Neon spotlights on the dance floor beneath Coach and Player.
        val coachPulse = 0.22f + 0.03f * beatPulse
        shape(Shapes.GLOW, coachX, 0.12f, coachPulse * 1.4f, 1f, 0.35f, 0.85f, 0.45f)
        shape(Shapes.RING, coachX, 0.12f, coachPulse * 0.65f, 1f, 0.5f, 0.95f, 0.75f, p1 = 0.14f)

        val matchGlow = matchNow.coerceIn(0f, 1f)
        val pr = 0.25f + 0.2f * (1f - matchGlow)
        val pg = 0.65f + 0.35f * matchGlow
        val pb = 1f - 0.55f * matchGlow
        shape(Shapes.GLOW, playerX, 0.12f, (0.24f + 0.06f * matchGlow) * 1.4f, pr, pg, pb, 0.4f + 0.35f * matchGlow)
        shape(Shapes.RING, playerX, 0.12f, 0.15f, pr, pg, pb, 0.6f, p1 = 0.14f)

        // Draw the Dance Coach on the left and the Player on the right.
        drawCoach(coachX, if (phase == Phase.PLAYING) 1f else 0.88f)
        drawAvatar(PLAYER_DANCER, if (phase == Phase.PLAYING) 1f else 0.85f, excited = matchNow > 0.65f || lockedIn)

        // Floating musical notes.
        for (n in notes) {
            val a = (1f - n.age / 1.6f).coerceIn(0f, 1f)
            shape(Shapes.DISC, n.x, n.y, 0.014f, n.r, n.g, n.b, a)
            capsule(n.x + 0.011f, n.y, n.x + 0.011f, n.y + 0.042f, 0.0035f, n.r, n.g, n.b, a)
            capsule(n.x + 0.011f, n.y + 0.042f, n.x + 0.03f, n.y + 0.034f, 0.004f, n.r, n.g, n.b, a)
        }

        // Labels under Coach & Player, plus active move prompt and match ring during play.
        if (phase == Phase.PLAYING) {
            label("COACH", coachX, 0.045f, 0.035f, 1f, 0.65f, 0.95f, 0.9f)
            label("YOU", playerX, 0.045f, 0.035f, 0.55f, 0.95f, 1f, 0.9f)
            drawDanceHud()
        }
    }

    /** Draws the animated Dance Coach character grooving to the beat on the left spotlight. */
    private fun drawCoach(cx: Float, alpha: Float) {
        val t = 0.23f
        val bounce = sin(frame.time * 7f) * 0.008f + beatPulse * 0.022f
        val duck = coachPos[9] * t
        val lean = coachPos[8] * t

        val hipX = cx
        val hipY = 0.29f - duck * 0.65f + bounce
        val shX = cx + lean
        val shY = hipY + t - duck * 0.25f
        val shHalf = t * 0.34f
        val hipHalf = t * 0.24f

        val lsX = shX - shHalf; val rsX = shX + shHalf
        val lhX = hipX - hipHalf; val rhX = hipX + hipHalf
        val kneeSpread = t * (0.28f + coachPos[9] * 0.45f)
        val kneeY = (hipY + 0.1f) * 0.5f - duck * 0.2f
        val ankleY = 0.1f
        val shoe = floatArrayOf(0.15f, 0.12f, 0.16f)
        val look = COACH

        // Legs and sneakers.
        capsule(lhX, hipY, hipX - kneeSpread, kneeY, t * 0.1f, look.pants[0], look.pants[1], look.pants[2], alpha)
        capsule(hipX - kneeSpread, kneeY, hipX - t * 0.26f, ankleY, t * 0.09f, look.pants[0], look.pants[1], look.pants[2], alpha)
        capsule(rhX, hipY, hipX + kneeSpread, kneeY, t * 0.1f, look.pants[0], look.pants[1], look.pants[2], alpha)
        capsule(hipX + kneeSpread, kneeY, hipX + t * 0.26f, ankleY, t * 0.09f, look.pants[0], look.pants[1], look.pants[2], alpha)
        capsule(hipX - t * 0.26f, ankleY - t * 0.03f, hipX - t * 0.38f, ankleY - t * 0.05f, t * 0.06f, shoe[0], shoe[1], shoe[2], alpha)
        capsule(hipX + t * 0.26f, ankleY - t * 0.03f, hipX + t * 0.38f, ankleY - t * 0.05f, t * 0.06f, shoe[0], shoe[1], shoe[2], alpha)
        capsule(lhX, hipY, rhX, hipY, t * 0.12f, look.pants[0], look.pants[1], look.pants[2], alpha)

        // Short neck behind collar, torso, and normal cartoon head with dance headphones!
        val width = t * 0.3f
        val collarY = shY + width * 0.65f
        val hr = t * 0.23f
        val headX = shX + sin(frame.time * 4f) * t * 0.02f
        val headY = collarY + hr * 1.16f + beatPulse * t * 0.03f
        capsule(shX, collarY - t * 0.05f, headX, headY - hr * 0.45f, t * 0.072f, look.skin[0] * 0.9f, look.skin[1] * 0.9f, look.skin[2] * 0.9f, alpha)
        capsule(shX, shY - width * 0.35f, hipX, hipY + width * 0.2f, width, look.shirt[0], look.shirt[1], look.shirt[2], alpha)
        // Little glowing star emblem on the Coach's shirt.
        shape(Shapes.STAR, (shX + hipX) * 0.5f, (shY + hipY) * 0.5f + t * 0.04f, t * 0.14f, 1f, 0.92f, 0.35f, alpha, angle = sin(frame.time * 3f) * 0.15f)
        drawCharacterHead(headX, headY, hr, look, alpha, excited = streak >= 2 || beatPulse > 0.5f)

        // Arms animated from the smoothed move offsets.
        val leX = shX + coachPos[0] * t; val leY = shY + coachPos[1] * t
        val lwX = shX + coachPos[2] * t; val lwY = shY + coachPos[3] * t
        val reX = shX + coachPos[4] * t; val reY = shY + coachPos[5] * t
        val rwX = shX + coachPos[6] * t; val rwY = shY + coachPos[7] * t
        capsule(lsX, shY, leX, leY, t * 0.085f, look.shirt[0], look.shirt[1], look.shirt[2], alpha)
        capsule(leX, leY, lwX, lwY, t * 0.07f, look.skin[0], look.skin[1], look.skin[2], alpha)
        shape(Shapes.DISC, lwX, lwY, t * 0.095f, look.skin[0], look.skin[1], look.skin[2], alpha)
        capsule(rsX, shY, reX, reY, t * 0.085f, look.shirt[0], look.shirt[1], look.shirt[2], alpha)
        capsule(reX, reY, rwX, rwY, t * 0.07f, look.skin[0], look.skin[1], look.skin[2], alpha)
        shape(Shapes.DISC, rwX, rwY, t * 0.095f, look.skin[0], look.skin[1], look.skin[2], alpha)
    }

    /** Draws the current dance move prompt, beat dots, match meter, and next-move preview. */
    private fun drawDanceHud() {
        val cx = aspect / 2f
        val move = currentMove

        // Center-top move callout banner.
        panel(cx, 0.875f, 0.62f, 0.145f, 0.028f, 0.1f, 0.06f, 0.24f, 0.84f, rim = 0.9f)
        val pop = 1f + beatPulse * 0.08f
        label(move.label, cx, 0.908f, 0.062f * pop, 1f, 0.9f, 0.35f)
        label(move.cue, cx, 0.848f, 0.034f, 0.88f, 0.95f, 1f)

        // Four beat dots below the move banner.
        for (b in 0 until BEATS_PER_MOVE) {
            val bx = cx + (b - (BEATS_PER_MOVE - 1) / 2f) * 0.055f
            val on = b == barBeat
            val past = b < barBeat
            val r = if (on) 0.016f + beatPulse * 0.005f else 0.011f
            val (cr, cg, cb) = when {
                on -> Triple(0.45f, 1f, 0.65f)
                past -> Triple(1f, 0.8f, 0.35f)
                else -> Triple(0.55f, 0.55f, 0.7f)
            }
            shape(Shapes.DISC, bx, 0.77f, r, cr, cg, cb, if (on || past) 1f else 0.45f)
        }

        // Next move preview chip (upper right under status).
        nextMove?.let { nm ->
            val nx = aspect - 0.22f
            val ny = 0.835f
            panel(nx, ny, 0.34f, 0.075f, 0.02f, 0.08f, 0.08f, 0.2f, 0.75f, rim = 0.6f)
            label("Next: ${nm.label}", nx, ny, 0.032f, 0.85f, 0.85f, 1f)
        }

        // Match progress ring between Coach and Player (hidden while exit overlay is visible).
        if (exitProgress > 0.12f) return
        val mx = cx
        val my = 0.35f
        shape(Shapes.RING, mx, my, 0.068f, 1f, 1f, 1f, 0.22f, p1 = 0.14f)
        val fillColor = if (lockedIn) Triple(0.4f, 1f, 0.55f) else Triple(0.4f, 0.9f, 1f)
        shape(Shapes.PROGRESS, mx, my, 0.068f, fillColor.first, fillColor.second, fillColor.third, 1f, p1 = moveFill)
        if (lockedIn) {
            shape(Shapes.STAR, mx, my, 0.036f * (1f + beatPulse * 0.15f), 1f, 0.92f, 0.35f)
        } else {
            label("${(moveFill * 100).toInt()}%", mx, my, 0.036f, 1f, 1f, 1f)
        }
        if (streak >= 2) {
            label("x$streak", mx, my - 0.095f, 0.042f, 1f, 0.85f, 0.35f)
        }
    }

    companion object {
        const val BEATS_PER_MOVE = 4

        val COACH = Avatar(
            shirt = floatArrayOf(0.95f, 0.28f, 0.65f),
            pants = floatArrayOf(0.2f, 0.18f, 0.42f),
            hat = floatArrayOf(0.25f, 0.92f, 0.95f),
            hatStyle = 2,
            hair = floatArrayOf(0.22f, 0.12f, 0.28f),
        )

        val PLAYER_DANCER = Avatar(
            shirt = floatArrayOf(0.25f, 0.82f, 0.92f),
            pants = floatArrayOf(0.22f, 0.22f, 0.48f),
            hat = floatArrayOf(1f, 0.42f, 0.72f),
            hatStyle = 2,
            hair = floatArrayOf(0.32f, 0.2f, 0.12f),
        )

        private val NOTE_COLORS = arrayOf(
            floatArrayOf(1f, 0.45f, 0.85f),
            floatArrayOf(0.35f, 0.95f, 1f),
            floatArrayOf(1f, 0.9f, 0.35f),
            floatArrayOf(0.5f, 1f, 0.6f),
        )

        // C3, G2, A2, F2 bass roots (Hz).
        private val BASS_ROOTS = floatArrayOf(130.81f, 98.00f, 110.00f, 87.31f)
        // Bright major/minor triads (Hz): C, G, Am, F.
        private val CHORDS = arrayOf(
            floatArrayOf(261.63f, 329.63f, 392.00f),
            floatArrayOf(196.00f, 246.94f, 293.66f),
            floatArrayOf(220.00f, 261.63f, 329.63f),
            floatArrayOf(174.61f, 220.00f, 261.63f),
        )
        // 8th-note upbeat kids dance melodies per bar (0 = rest).
        private val MELODY_VERSE = arrayOf(
            floatArrayOf(523.25f, 0f, 659.25f, 587.33f, 523.25f, 0f, 392.00f, 0f),
            floatArrayOf(587.33f, 0f, 659.25f, 587.33f, 493.88f, 0f, 392.00f, 0f),
            floatArrayOf(523.25f, 0f, 659.25f, 783.99f, 659.25f, 0f, 523.25f, 0f),
            floatArrayOf(698.46f, 0f, 659.25f, 587.33f, 523.25f, 0f, 587.33f, 0f),
        )
        private val MELODY_CHORUS = arrayOf(
            floatArrayOf(783.99f, 0f, 783.99f, 880.00f, 1046.50f, 0f, 783.99f, 0f),
            floatArrayOf(783.99f, 659.25f, 587.33f, 659.25f, 783.99f, 0f, 587.33f, 0f),
            floatArrayOf(880.00f, 0f, 880.00f, 783.99f, 659.25f, 0f, 523.25f, 0f),
            floatArrayOf(698.46f, 783.99f, 880.00f, 783.99f, 659.25f, 0f, 523.25f, 0f),
        )
    }
}
