package com.openplay.games.temple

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
import com.openplay.util.approach
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Temple Quest: a jungle adventure in four challenges, played with the whole body.
 *
 *  1. **River crossing**: paddle the raft across by pulling your arms down, left then right.
 *  2. **Temple wall**: climb by reaching up to the glowing stone with the hand on its side.
 *  3. **Boulder run**: step left or right to dodge boulders and duck under logs.
 *  4. **The golden monkey**: grab the statue's pieces with your hand and stack them on the
 *     pedestal in order (base, legs, body, arms, head) to open the treasure door.
 *
 * Every challenge has a time limit; finishing one earns a gem and a time bonus, and the next
 * challenge starts either way, so nobody gets stuck.
 */
class TempleGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("temple", "Temple Quest", settings, scores) {

    enum class Mode(val id: String, val label: String, val stage: Stage?, val desc: String) {
        FULL(
            "full", "Full Quest", null,
            "Four jungle challenges: paddle, climb, dodge,\nand build the golden monkey statue to open the treasure door.",
        ),
        RIVER(
            "river", "River", Stage.RIVER,
            "Jungle river raft sprint!\nPull your arms down like paddles (left, right) to race past crocodiles.",
        ),
        CLIMB(
            "climb", "Climb", Stage.CLIMB,
            "Temple wall climb challenge!\nReach high to the glowing stone with the matching hand.",
        ),
        RUN(
            "run", "Boulders", Stage.RUN,
            "Torchlit Mayan boulder corridor!\nStep left or right to dodge boulders and duck under hanging logs.",
        ),
        IDOL(
            "idol", "Statue", Stage.IDOL,
            "Golden monkey shrine puzzle!\nHold your hand on each piece and stack it bottom to top on the pedestal.",
        ),
    }

    val mode: Mode
        get() = Mode.entries.firstOrNull { it.id == selectedModeId } ?: Mode.FULL

    override val modeSectionLabel = "Quest mode"
    override val difficultyHelp = "Tunes stage timers, climbing speed & boulder pace."
    override val startModes = Mode.entries.map { ModeOption(it.id, it.label) }
    override val howToPlay: String get() = mode.desc
    override fun scoreKey(): String = if (mode == Mode.FULL) id else "${id}_${mode.id}"
    override val bestPosition = "Stand centered 2-3 m back, facing the TV, with room\nto step left or right, reach high, and duck down."
    override val tagline = "Paddle, climb, dodge, build the idol"
    override val backgroundMusicAsset = "music/temple_pop.ogg"
    override val ambience = Ambience.JUNGLE

    enum class Stage(val title: String, val tip: String) {
        RIVER("Cross the river!", "Pull your arms down like paddles: left, right, left..."),
        CLIMB("Climb the temple wall!", "Reach up to the glowing stone with the hand on that side"),
        RUN("Dodge the boulders!", "Step left or right, and duck under the logs!"),
        IDOL("Build the golden monkey!", "Hold your hand on a piece to grab it. Base first!"),
    }

    enum class StageState { INTRO, ACTIVE, DONE }

    var stage = Stage.RIVER
        private set
    var stageState = StageState.INTRO
        private set
    private var stageTime = 0f
    private var timeLeft = 0f
    /** Challenges finished in time this game (gems). */
    var gems = 0
        private set
    private val gemWon = BooleanArray(Stage.entries.size)

    private lateinit var tune: Tuning
    private lateinit var sceneShader: GlProgram

    // River.
    /** 0 = start bank, 1 = across. */
    var raft = 0f
        private set
    private var raftSpeed = 0f
    private var lastStrokeSide = 0
    var strokes = 0
        private set
    private val armedL = BooleanArray(2) // per wrist: raised high enough to pull
    private var paddleSide = 1f
    private var paddleFlash = 0f
    private class Drop(var x: Float, var y: Float, var vx: Float, var vy: Float, var age: Float = 0f)
    private val drops = ArrayList<Drop>()

    // Climb.
    var climbed = 0
        private set
    /** Which side of the screen the next hold is on: -1 left, +1 right. */
    val nextHoldSide get() = if (climbed % 2 == 0) -1 else 1
    private var climbShown = 0f
    private val climbArmed = booleanArrayOf(true, true)

    // Run.
    enum class ObstacleKind { ROCK, LOG }
    class Obstacle(val kind: ObstacleKind, val lane: Int) {
        /** 1 = far away down the corridor, 0 = at the player. */
        var d = 1f
        var resolved = false
        var hit = false
    }
    val obstacles = ArrayList<Obstacle>()
    private var spawned = 0
    private var spawnClock = 0f
    var dodged = 0
        private set
    var bonks = 0
        private set
    /** The player's lean (-1 left .. 1 right, in lanes) and whether they're ducking. */
    var lean = 0f
        private set
    var ducking = false
        private set
    private var standX = Float.NaN
    private var standShoulderY = Float.NaN
    private var standTorso = 0.25f
    private var runScroll = 0f
    private var shownLean = 0f
    private var duckAmount = 0f
    private var bonkFlash = 0f

    // Idol.
    class Piece(val index: Int, val homeX: Float, val homeY: Float) {
        var x = homeX
        var y = homeY
        var placed = false
        var grab = 0f
    }
    val pieces = ArrayList<Piece>()
    var held: Piece? = null
        private set
    /** The next piece to stack (0 = base .. 4 = head); 5 when the statue is complete. */
    var nextPiece = 0
        private set
    private var lostHand = 0f
    private var door = 0f
    private var idolGlow = 0f
    private var wrongFlash = 0f

    private class Tuning(
        val riverSeconds: Float, val strokePush: Float,
        val climbSeconds: Float, val holds: Int,
        val obstacles: Int, val gap: Float, val travel: Float,
        val idolSeconds: Float,
    )

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        sceneShader = gl.shaders.program("fullscreen.vert", "temple.frag")
    }

    // --- Flow -------------------------------------------------------------------------------

    override fun startRound() {
        tune = when (difficulty) {
            Difficulty.ROOKIE -> Tuning(35f, 0.075f, 35f, 8, 8, 2.8f, 2.4f, 90f)
            Difficulty.ALL_STAR -> Tuning(28f, 0.062f, 30f, 10, 10, 2.2f, 2.0f, 70f)
            Difficulty.PRO -> Tuning(22f, 0.05f, 25f, 12, 12, 1.7f, 1.6f, 50f)
        }
        gems = 0
        gemWon.fill(false)
        startStage(mode.stage ?: Stage.RIVER)
    }

    private fun startStage(s: Stage) {
        stage = s
        stageState = StageState.INTRO
        stageTime = 0f
        timeLeft = when (s) {
            Stage.RIVER -> tune.riverSeconds
            Stage.CLIMB -> tune.climbSeconds
            Stage.RUN -> 999f
            Stage.IDOL -> tune.idolSeconds
        }
        raft = 0f; raftSpeed = 0f; lastStrokeSide = 0; strokes = 0; armedL.fill(false); drops.clear()
        climbed = 0; climbShown = 0f; climbArmed.fill(true)
        obstacles.clear(); spawned = 0; spawnClock = 0f; dodged = 0; bonks = 0; lean = 0f; ducking = false
        standX = Float.NaN; standShoulderY = Float.NaN
        pieces.clear(); held = null; nextPiece = 0; door = 0f; idolGlow = 0f
        if (s == Stage.IDOL) layOutPieces()
        banner(s.title, s.tip, 1f, 0.85f, 0.3f, INTRO_SECONDS)
        frame.sound.play(Sfx.CHIME)
    }

    private fun finishStage(won: Boolean, bonus: Int) {
        stageState = StageState.DONE
        stageTime = 0f
        if (won) {
            gems++
            gemWon[stage.ordinal] = true
            val pts = STAGE_POINTS + bonus
            addScore(pts, aspect / 2f, 0.45f)
            banner(if (stage == Stage.IDOL) "THE DOOR OPENS!" else "CHALLENGE COMPLETE!", "Gem earned! +$pts", 0.5f, 1f, 0.6f, DONE_SECONDS)
            frame.sound.play(Sfx.FANFARE, 0.7f)
            confetti(aspect / 2f, 0.6f, 70)
        } else {
            val sub = if (mode.stage != null) "Try again to win the gem!" else "On to the next challenge"
            banner("TIME'S UP!", sub, 1f, 0.6f, 0.3f, DONE_SECONDS)
            frame.sound.play(Sfx.AWW, 0.5f)
        }
    }

    override fun updatePlaying(dt: Float) {
        stageTime += dt
        when (stageState) {
            StageState.INTRO -> {
                configureBody()
                if (stageTime > INTRO_SECONDS) {
                    stageState = StageState.ACTIVE
                    stageTime = 0f
                    frame.sound.play(Sfx.BEEP)
                }
            }
            StageState.ACTIVE -> {
                configureBody()
                if (stage != Stage.RUN) {
                    timeLeft -= dt
                    if (timeLeft <= 0f) {
                        timeLeft = 0f
                        finishStage(false, 0)
                        return
                    }
                }
                when (stage) {
                    Stage.RIVER -> updateRiver(dt)
                    Stage.CLIMB -> updateClimb(dt)
                    Stage.RUN -> updateRun(dt)
                    Stage.IDOL -> updateIdol(dt)
                }
            }
            StageState.DONE -> {
                configureBody()
                if (stage == Stage.IDOL) door = (door + dt * 0.5f).coerceAtMost(1f)
                if (stageTime > DONE_SECONDS + (if (stage == Stage.IDOL && gemWon[Stage.IDOL.ordinal]) 1.5f else 0f)) {
                    val next = if (mode.stage != null) null else Stage.entries.getOrNull(stage.ordinal + 1)
                    if (next != null) startStage(next) else endRound(overMessage())
                }
            }
        }
    }

    override fun updateAlways(dt: Float) {
        if (!::tune.isInitialized) startTuningDefaults()
        paddleFlash = (paddleFlash - dt * 3f).coerceAtLeast(0f)
        bonkFlash = (bonkFlash - dt * 2f).coerceAtLeast(0f)
        wrongFlash = (wrongFlash - dt).coerceAtLeast(0f)
        for (d in drops) { d.age += dt; d.vy -= 1.5f * dt; d.x += d.vx * dt; d.y += d.vy * dt }
        drops.removeAll { it.age > 0.8f }
        climbShown += (climbed - climbShown) * approach(6f, dt)
        idolGlow = if (nextPiece >= 5) (idolGlow + dt).coerceAtMost(1f) else 0f
        if (phase != Phase.PLAYING) configureBody()
    }

    private fun startTuningDefaults() {
        tune = Tuning(30f, 0.06f, 30f, 10, 10, 2.2f, 2.0f, 70f)
    }

    private fun overMessage() = when (gems) {
        4 -> "All four gems! Temple treasure found!"
        0 -> "What an adventure! Try again?"
        else -> "$gems of 4 gems. Great exploring!"
    }

    override fun drawOverDetails() {
        label("Score $score", aspect / 2f, 0.58f, 0.1f)
        val names = listOf("River", "Wall", "Boulders", "Monkey")
        for (i in 0 until 4) {
            val x = aspect / 2f + (i - 1.5f) * 0.2f
            drawGem(x, 0.5f, 0.025f, i, gemWon[i])
            label(names[i], x, 0.465f, 0.03f, 0.9f, 0.9f, 1f, if (gemWon[i]) 1f else 0.5f)
        }
    }

    /** Where the player's cartoon explorer stands in each scene. */
    private fun configureBody() {
        val body = frame.input.body
        when {
            phase != Phase.PLAYING -> { body.anchorOffsetX = aspect * 0.3f; body.anchorY = 0.15f; body.torsoOnScreen = 0.2f }
            stage == Stage.RIVER -> {
                body.anchorOffsetX = raftX() - aspect / 2f
                body.anchorY = RAFT_Y + 0.2f
                body.torsoOnScreen = 0.17f
            }
            stage == Stage.CLIMB -> { body.anchorOffsetX = 0f; body.anchorY = 0.22f; body.torsoOnScreen = 0.2f }
            stage == Stage.RUN -> {
                body.anchorOffsetX = shownLean * LANE_W
                body.anchorY = 0.2f - duckAmount * 0.08f
                body.torsoOnScreen = 0.2f
            }
            else -> { body.anchorOffsetX = -aspect * 0.36f; body.anchorY = 0.24f; body.torsoOnScreen = 0.15f }
        }
    }

    // --- River ------------------------------------------------------------------------------

    private fun raftX() = aspect * (0.16f + 0.68f * raft)

    private fun updateRiver(dt: Float) {
        val side = strokeSide()
        if (side != 0) {
            strokes++
            val alternate = side != lastStrokeSide
            raftSpeed += tune.strokePush * (if (alternate) 1f else 0.55f) * 2.2f
            lastStrokeSide = side
            paddleSide = side.toFloat()
            paddleFlash = 1f
            frame.sound.play(Sfx.SPLASH, 0.8f, side * 0.5f)
            score += 10
            val px = raftX() + side * 0.12f
            repeat(8) { drops += Drop(px, RAFT_Y - 0.02f, (rng.nextFloat() - 0.5f) * 0.3f - 0.1f, 0.3f + rng.nextFloat() * 0.3f) }
        }
        raft += raftSpeed * dt
        raftSpeed *= 1f - (1.6f * dt).coerceAtMost(1f)
        if (raft >= 1f) {
            raft = 1f
            finishStage(true, (timeLeft * 20f).toInt())
        }
    }

    /**
     * One paddle stroke per arm pull: a wrist raised to shoulder height and then pulled down
     * past the hips. Returns -1 (left side of the screen), +1 (right) or 0.
     */
    private fun strokeSide(): Int {
        val input = frame.input
        if (!input.hasBody) return 0
        val b = input.body
        val t = b.torsoOnScreen
        val shY = (b.sy[Joint.LEFT_SHOULDER.ordinal] + b.sy[Joint.RIGHT_SHOULDER.ordinal]) / 2f
        val hipY = b.anchorY
        val cx = b.anchorOffsetX + aspect / 2f
        var result = 0
        for ((i, w) in listOf(Joint.LEFT_WRIST, Joint.RIGHT_WRIST).withIndex()) {
            if (!b.visible[w.ordinal]) continue
            val y = b.sy[w.ordinal]
            if (y > shY - 0.1f * t) armedL[i] = true
            else if (armedL[i] && y < hipY + 0.25f * t) {
                armedL[i] = false
                result = if (b.sx[w.ordinal] < cx) -1 else 1
            }
        }
        return result
    }

    // --- Climb ------------------------------------------------------------------------------

    private fun updateClimb(dt: Float) {
        val input = frame.input
        if (!input.hasBody) return
        val b = input.body
        val t = b.torsoOnScreen
        val n = Joint.NOSE.ordinal
        val shY = (b.sy[Joint.LEFT_SHOULDER.ordinal] + b.sy[Joint.RIGHT_SHOULDER.ordinal]) / 2f
        val headY = if (b.visible[n]) b.sy[n] else shY + t * 0.35f
        val cx = (b.sx[Joint.LEFT_SHOULDER.ordinal] + b.sx[Joint.RIGHT_SHOULDER.ordinal]) / 2f
        for ((i, w) in listOf(Joint.LEFT_WRIST, Joint.RIGHT_WRIST).withIndex()) {
            if (!b.visible[w.ordinal]) continue
            val y = b.sy[w.ordinal]
            val x = b.sx[w.ordinal]
            if (y < shY) climbArmed[i] = true
            val onSide = if (nextHoldSide < 0) x < cx else x > cx
            if (climbArmed[i] && onSide && y > headY + 0.04f * t) {
                climbArmed[i] = false
                climbed++
                score += 25
                frame.sound.play(Sfx.THUD, 0.6f, nextHoldSide * -0.4f)
                floater("+25", aspect / 2f + nextHoldSide * -0.25f, 0.72f, 0.05f, 1f, 0.9f, 0.4f)
                if (climbed >= tune.holds) {
                    finishStage(true, (timeLeft * 20f).toInt())
                    return
                }
            }
        }
    }

    // --- Boulder run ------------------------------------------------------------------------

    private fun updateRun(dt: Float) {
        readLean()
        shownLean += (lean - shownLean) * approach(8f, dt)
        duckAmount += ((if (ducking) 1f else 0f) - duckAmount) * approach(10f, dt)
        runScroll += dt * 1.2f
        spawnClock -= dt
        if (spawned < tune.obstacles && spawnClock <= 0f) {
            spawnClock = tune.gap
            spawned++
            val kind = if (rng.nextFloat() < 0.3f) ObstacleKind.LOG else ObstacleKind.ROCK
            obstacles += Obstacle(kind, if (kind == ObstacleKind.LOG) 0 else rng.nextInt(3) - 1)
            frame.sound.play(Sfx.THUD, 0.3f)
        }
        val playerLane = laneOf(lean)
        for (o in obstacles) {
            o.d -= dt / tune.travel
            if (!o.resolved && o.d <= 0.05f) {
                o.resolved = true
                val safe = when (o.kind) {
                    ObstacleKind.ROCK -> playerLane != o.lane
                    ObstacleKind.LOG -> ducking
                }
                if (safe) {
                    dodged++
                    score += 50
                    floater(if (o.kind == ObstacleKind.LOG) "Ducked! +50" else "Dodged! +50", aspect / 2f + shownLean * LANE_W, 0.62f, 0.05f, 0.5f, 1f, 0.6f)
                    frame.sound.play(Sfx.SWOOSH, 0.6f)
                } else {
                    o.hit = true
                    bonks++
                    bonkFlash = 1f
                    floater("Bonk!", aspect / 2f + shownLean * LANE_W, 0.62f, 0.06f, 1f, 0.5f, 0.4f)
                    frame.sound.play(Sfx.BONK)
                }
            }
        }
        obstacles.removeAll { it.d < -0.15f }
        if (spawned >= tune.obstacles && obstacles.isEmpty()) {
            val won = bonks <= tune.obstacles / 3
            finishStage(won, dodged * 20)
        }
    }

    private fun laneOf(lean: Float) = when {
        lean < -0.5f -> -1
        lean > 0.5f -> 1
        else -> 0
    }

    /** Lean from where the player stood when the run began; ducking from how far the shoulders dropped. */
    private fun readLean() {
        val pose = frame.input.pose ?: return
        val a = pose.imageAspect
        val ls = Joint.LEFT_SHOULDER; val rs = Joint.RIGHT_SHOULDER
        val lh = Joint.LEFT_HIP; val rh = Joint.RIGHT_HIP
        if (!pose.visible(ls) || !pose.visible(rs)) return
        val sx = (pose.x(ls) + pose.x(rs)) / 2f * a
        val sy = (pose.y(ls) + pose.y(rs)) / 2f
        val torso = if (pose.visible(lh) && pose.visible(rh)) {
            hypot(sx - (pose.x(lh) + pose.x(rh)) / 2f * a, sy - (pose.y(lh) + pose.y(rh)) / 2f)
        } else abs(pose.x(ls) - pose.x(rs)) * a * 1.35f
        if (standX.isNaN()) {
            standX = sx; standShoulderY = sy; standTorso = torso.coerceAtLeast(0.05f)
        }
        lean = ((sx - standX) / standTorso / LANE_TORSOS).coerceIn(-1.4f, 1.4f)
        ducking = sy < standShoulderY - standTorso * 0.28f
        // Slowly follow the standing height (people drift), but never while ducking.
        if (!ducking) standShoulderY += (sy - standShoulderY) * 0.01f
    }

    // --- Idol -------------------------------------------------------------------------------

    private fun layOutPieces() {
        // Pieces wait on stone shelves around the room, in a jumbled order.
        val spots = listOf(
            aspect * 0.18f to 0.55f, aspect * 0.82f to 0.62f, aspect * 0.3f to 0.78f,
            aspect * 0.72f to 0.32f, aspect * 0.86f to 0.78f,
        ).shuffled(rng)
        for (i in 0 until 5) pieces += Piece(i, spots[i].first, spots[i].second)
    }

    /** Where piece [i] sits on the statue once placed. */
    fun slotOf(i: Int): Pair<Float, Float> =
        if (artRoom) aspect * ART_PEDESTAL_X to SLOT_Y[i] + ART_PEDESTAL_LIFT else aspect * 0.52f to SLOT_Y[i]

    /** True once the generated statue-room art is showing: the statue stands on its pedestal. */
    private var artRoom = false

    private fun updateIdol(dt: Float) {
        val c = frame.input.cursor
        val h = held
        if (h == null) {
            for (p in pieces) {
                if (p.placed) { p.grab = 0f; continue }
                p.x += (p.homeX - p.x) * approach(6f, dt)
                p.y += (p.homeY - p.y) * approach(6f, dt)
                val over = c.active && hypot(c.x - p.x, c.y - p.y) < GRAB_RADIUS
                p.grab = if (over) p.grab + dt / GRAB_SECONDS else (p.grab - dt * 2f).coerceAtLeast(0f)
                if (over) cursorProgressFor(p.grab)
                if (p.grab >= 1f) {
                    p.grab = 0f
                    held = p
                    lostHand = 0f
                    frame.sound.play(Sfx.CLICK)
                    break
                }
            }
            return
        }
        // Carrying a piece: it follows the hand.
        if (c.active) {
            lostHand = 0f
            h.x += (c.x - h.x) * approach(14f, dt)
            h.y += (c.y - h.y) * approach(14f, dt)
        } else {
            lostHand += dt
            if (lostHand > 0.8f) { held = null; return }
        }
        val (sx, sy) = slotOf(h.index)
        val nextSlot = slotOf(nextPiece)
        if (h.index == nextPiece && hypot(h.x - sx, h.y - sy) < DROP_RADIUS) {
            h.placed = true
            h.x = sx; h.y = sy
            held = null
            nextPiece++
            score += 100
            floater("+100", sx + 0.15f, sy, 0.06f, 1f, 0.9f, 0.3f)
            frame.sound.play(Sfx.CHIME)
            if (nextPiece >= 5) {
                frame.sound.play(Sfx.BIG_CHEER, 0.7f)
                finishStage(true, (timeLeft * 15f).toInt())
            }
        } else if (h.index != nextPiece && hypot(h.x - nextSlot.first, h.y - nextSlot.second) < DROP_RADIUS) {
            // The wrong piece: it slips back to its shelf.
            held = null
            wrongFlash = 1.5f
            frame.sound.play(Sfx.BONK, 0.6f)
            floater("Not yet! The ${PIECE_NAMES[nextPiece]} goes next", aspect * 0.52f, 0.86f, 0.045f, 1f, 0.7f, 0.4f)
        }
    }

    private fun cursorProgressFor(p: Float) {
        cursorProgress = p.coerceIn(0f, 1f)
    }

    override val showCursor get() = super.showCursor || (phase == Phase.PLAYING && stage == Stage.IDOL && stageState == StageState.ACTIVE)

    // --- Drawing ----------------------------------------------------------------------------

    override fun drawBackground() {
        val scene = if (phase == Phase.PLAYING) stage.ordinal else 3
        // The statue room is still, so generated art can stand in for it (the moving scenes
        // keep their drawn, scrolling backdrops so the player sees themselves go).
        if (scene == 3 && backdrop("bg_idol")) {
            artRoom = true
            panel(aspect / 2f, 0.5f, aspect * 1.1f, 1.1f, 0f, 0.03f, 0.02f, 0f, 0.25f) // a little darker, so words read
            val opening = if (phase == Phase.PLAYING && stage == Stage.IDOL) door else 0f
            if (opening > 0f) {
                // The treasure door: golden light pours out behind the statue.
                shape(Shapes.GLOW, aspect * 0.5f, 0.62f, 0.25f + opening * 0.9f, 1f, 0.85f, 0.35f, 0.75f * opening)
                shape(Shapes.GLOW, aspect * 0.5f, 0.62f, 0.1f + opening * 0.35f, 1f, 1f, 0.85f, opening)
            }
            return
        }
        if (scene == 0 && backdrop("bg_river")) return
        if (scene == 1 && scrollingWall("bg_climb", climbShown * HOLD_GAP)) return
        sceneShader.use()
        sceneShader.set1f("uTime", frame.time)
        sceneShader.set1f("uAspect", aspect)
        sceneShader.set1f("uScene", scene.toFloat())
        sceneShader.set1f("uClimb", climbShown * HOLD_GAP)
        sceneShader.set1f("uScroll", runScroll)
        sceneShader.set1f("uDoor", if (phase == Phase.PLAYING && stage == Stage.IDOL) door else 0f)
        sceneShader.set1f("uLean", shownLean * LANE_W)
        gl.drawFullscreen()
    }

    /**
     * Fills the screen with art [name] scrolled down by [scroll] (screen heights), tiled
     * upward with every other copy mirrored top to bottom so the seams always match.
     */
    private fun scrollingWall(name: String, scroll: Float): Boolean {
        val ia = imageAspect(name)
        if (ia <= 0f) return false
        val h = maxOf(1f, aspect / ia)
        val first = kotlin.math.floor((scroll - 0.5f * h) / h).toInt() - 1
        for (k in first..first + 3) {
            val y = 0.5f + k * h - scroll
            if (y < -h || y > 1f + h) continue
            val mirrored = k and 1 == 1
            image(name, aspect / 2f, y, h, angle = if (mirrored) 3.1415927f else 0f, flip = mirrored)
        }
        return true
    }

    override fun drawWorld() {
        if (phase != Phase.PLAYING) {
            // Title and game-over: the statue room with the finished golden monkey.
            drawPedestal()
            val (_, baseY) = slotOf(0)
            val (_, headY) = slotOf(4)
            val top = headY + PIECE_ART_H[4] / 2f
            val bottom = baseY - PIECE_ART_H[0] / 2f
            val glow = 0.5f + 0.5f * sin(frame.time * 2f)
            if (hasImage("idol_full")) shape(Shapes.GLOW, aspect * 0.52f, (top + bottom) / 2f, 0.25f, 1f, 0.85f, 0.3f, 0.3f + 0.2f * glow)
            if (!image("idol_full", aspect * 0.52f, (top + bottom) / 2f, top - bottom)) {
                for (i in 0 until 5) { val (x, y) = slotOf(i); drawPiece(i, x, y, 1f) }
            }
            drawAvatar(EXPLORER, 0.9f)
            return
        }
        when (stage) {
            Stage.RIVER -> drawRiver()
            Stage.CLIMB -> drawClimb()
            Stage.RUN -> drawRun()
            Stage.IDOL -> drawIdol()
        }
    }

    private fun drawRiver() {
        // Gentle golden jungle fireflies drifting across the sunlit canopy.
        for (i in 0 until 7) {
            val fx = aspect * (0.08f + i * 0.14f) + sin(frame.time * (0.7f + i * 0.13f) + i * 2.1f) * 0.05f
            val fy = 0.48f + (i % 3) * 0.13f + kotlin.math.cos(frame.time * 1.1f + i) * 0.03f
            val pulse = 0.45f + 0.55f * sin(frame.time * 3.5f + i * 1.9f)
            shape(Shapes.GLOW, fx, fy, 0.038f, 1f, 0.94f, 0.52f, 0.32f * pulse)
            shape(Shapes.DISC, fx, fy, 0.0055f, 1f, 0.98f, 0.72f, 0.85f * pulse)
        }
        // Crocodiles lurking (with gentle water ripple rings around them).
        for (k in 0 until 3) {
            val x = aspect * (0.3f + k * 0.2f) + sin(frame.time * 0.3f + k) * 0.04f
            val y = 0.08f + k * 0.07f + sin(frame.time * 1.5f + k * 2f) * 0.006f
            val rip = (frame.time * 0.7f + k * 0.37f) % 1f
            panel(x, y - 0.006f, 0.10f + rip * 0.08f, 0.018f + rip * 0.012f, 0.012f, 0.75f, 0.95f, 1f, (1f - rip) * 0.24f)
            if (image("croc", x, y + 0.01f, 0.07f + k * 0.008f)) continue
            capsule(x - 0.05f, y, x + 0.05f, y - 0.004f, 0.016f, 0.25f, 0.45f, 0.2f)
            shape(Shapes.DISC, x - 0.03f, y + 0.014f, 0.012f, 0.3f, 0.5f, 0.22f)
            shape(Shapes.DISC, x - 0.03f, y + 0.017f, 0.005f, 1f, 0.9f, 0.3f)
            shape(Shapes.DISC, x - 0.005f, y + 0.014f, 0.012f, 0.3f, 0.5f, 0.22f)
            shape(Shapes.DISC, x - 0.005f, y + 0.017f, 0.005f, 1f, 0.9f, 0.3f)
        }
        val rx = raftX()
        val bob = sin(frame.time * 2f) * 0.005f
        // Shimmering white foam wakes & soft water reflection beneath the raft.
        panel(rx, RAFT_Y + bob - 0.055f, 0.38f, 0.042f, 0.021f, 0.04f, 0.16f, 0.22f, 0.32f)
        for (w in 0..2) {
            val phaseW = (frame.time * 1.1f + w * 0.33f) % 1f
            val wx = rx - 0.14f - phaseW * 0.18f
            val wy = RAFT_Y - 0.04f + (w - 1) * 0.016f
            capsule(wx - 0.035f, wy, wx + 0.035f, wy, 0.004f, 0.82f, 0.96f, 1f, (1f - phaseW) * 0.45f)
        }
        val raftArt = imageAspect("raft")
        if (raftArt > 0f) image("raft", rx, RAFT_Y + bob - 0.02f, 0.36f / raftArt)
        else {
            for (k in -2..2) capsule(rx - 0.16f, RAFT_Y + bob + k * 0.012f - 0.02f, rx + 0.16f, RAFT_Y + bob + k * 0.012f - 0.02f, 0.012f, 0.55f - k * 0.02f, 0.36f, 0.18f)
            capsule(rx - 0.12f, RAFT_Y + bob - 0.05f, rx - 0.12f, RAFT_Y + bob + 0.01f, 0.008f, 0.4f, 0.25f, 0.12f)
            capsule(rx + 0.12f, RAFT_Y + bob - 0.05f, rx + 0.12f, RAFT_Y + bob + 0.01f, 0.008f, 0.4f, 0.25f, 0.12f)
        }
        drawAvatar(EXPLORER)
        // The paddle dips on the side of the last stroke with shimmering splash ripples.
        val px = rx + paddleSide * 0.11f
        val dip = paddleFlash
        if (dip > 0.05f) {
            panel(px + paddleSide * 0.055f, RAFT_Y - 0.06f, 0.06f + (1f - dip) * 0.11f, 0.022f, 0.011f, 0.85f, 0.97f, 1f, dip * 0.55f)
        }
        capsule(px, RAFT_Y + 0.22f - dip * 0.06f, px + paddleSide * 0.05f, RAFT_Y - 0.04f - dip * 0.04f, 0.008f, 0.6f, 0.42f, 0.22f)
        shape(Shapes.ROUND_RECT, px + paddleSide * 0.055f, RAFT_Y - 0.06f - dip * 0.04f, 0.022f, 0.55f, 0.38f, 0.2f, p1 = 1.6f, p2 = 0.5f)
        for (d in drops) {
            val da = (1f - d.age / 0.8f).coerceIn(0f, 1f)
            shape(Shapes.GLOW, d.x, d.y, 0.018f, 0.7f, 0.95f, 1f, da * 0.35f)
            shape(Shapes.DISC, d.x, d.y, 0.007f, 0.8f, 0.96f, 1f, da)
        }
        drawProgress(raft, "River")
    }

    private fun drawClimb() {
        // Handholds: alternating sides, the next one glowing with an inviting golden emerald aura.
        val baseY = 0.62f
        for (i in 0 until tune.holds) {
            val side = if (i % 2 == 0) -1 else 1
            val y = baseY + (i - climbShown) * HOLD_GAP
            if (y < -0.1f || y > 1.1f) continue
            val x = aspect / 2f + side * 0.2f
            val next = i == climbed
            val done = i < climbed
            if (next) {
                val pulse = 0.5f + 0.5f * sin(frame.time * 6f)
                shape(Shapes.GLOW, x, y, 0.12f, 1f, 0.88f, 0.32f, 0.45f + 0.35f * pulse)
                shape(Shapes.RING, x, y, 0.068f + 0.012f * pulse, 1f, 0.92f, 0.45f, 0.65f, p1 = 0.12f)
            }
            if (!image("handhold", x, y, 0.14f, r = if (done) 0.7f else 1f, g = if (done) 0.7f else 1f, b = if (done) 0.7f else 1f))
            panel(x, y, 0.1f, 0.055f, 0.02f, if (done) 0.45f else 0.62f, if (done) 0.42f else 0.55f, if (done) 0.38f else 0.42f, 1f, rim = 1f)
            if (next) {
                shape(Shapes.HAND, x, y + 0.08f + 0.012f * sin(frame.time * 5f), 0.032f, 1f, 0.92f, 0.5f, 1f, p1 = if (side > 0) 1f else 0f)
                val tip = if (side < 0) "Left hand up!" else "Right hand up!"
                panel(x, y - 0.064f, 0.25f, 0.048f, 0.016f, 0.06f, 0.08f, 0.12f, 0.78f, rim = 0.65f)
                label(tip, x, y - 0.064f, 0.032f, 1f, 0.92f, 0.4f)
            }
        }
        drawAvatar(EXPLORER)
        drawProgress(climbed / tune.holds.toFloat(), "Wall")
    }

    private fun drawRun() {
        // Subtle corridor speed lines along the far edges for rush sensation.
        for (i in 0 until 4) {
            val side = if (i % 2 == 0) -1f else 1f
            val tLine = (frame.time * 2.2f + i * 0.27f) % 1f
            val x0 = aspect * 0.5f + side * (0.48f + tLine * 0.36f)
            val y0 = 0.25f + (i / 2) * 0.38f + (tLine - 0.5f) * 0.15f
            capsule(x0, y0, x0 + side * 0.09f, y0 + (y0 - 0.55f) * 0.15f, 0.003f, 1f, 0.82f, 0.42f, (1f - tLine) * 0.35f)
        }
        // Obstacles from far to near, on the corridor floor (matches temple.frag's perspective).
        for (o in obstacles.sortedByDescending { it.d }) {
            val s = runScale(o.d.coerceAtLeast(0f))
            val floorY = HORIZON - FLOOR_DROP * s
            val cx = aspect / 2f
            val a = if (o.d < 0f) (1f + o.d / 0.15f).coerceIn(0f, 1f) else 1f
            when (o.kind) {
                ObstacleKind.ROCK -> {
                    val x = cx + o.lane * LANE_W * s
                    val r = 0.11f * s
                    // Soft flattened elliptical ground shadow under the rolling boulder.
                    panel(x, floorY + r * 0.08f, r * 2.15f, r * 0.55f, r * 0.27f, 0.05f, 0.03f, 0.02f, 0.42f * a)
                    if (image("rock", x, floorY + r, r * 2.1f, a, angle = o.d * 25f)) continue
                    shape(Shapes.DISC, x, floorY + r, r, 0.55f, 0.5f, 0.45f, a)
                    shape(Shapes.DISC, x - r * 0.3f, floorY + r * 1.35f, r * 0.35f, 0.7f, 0.66f, 0.6f, a)
                }
                ObstacleKind.LOG -> {
                    val y = floorY + 0.34f * s
                    // Soft shadow bar cast on the corridor floor below the hanging log.
                    panel(cx, floorY + 0.02f * s, 1.05f * s, 0.045f * s, 0.02f * s, 0.04f, 0.03f, 0.02f, 0.32f * a)
                    val logAspect = imageAspect("log")
                    if (logAspect > 0f) {
                        image("log", cx, y, 1.2f * s / logAspect, a)
                        if (o.d > 0.2f) label("DUCK!", cx, y + 0.08f * s + 0.03f, 0.05f, 1f, 0.85f, 0.3f, a)
                        continue
                    }
                    capsule(cx - 0.55f * s, y, cx + 0.55f * s, y, 0.045f * s, 0.5f, 0.32f, 0.16f, a)
                    capsule(cx - 0.55f * s, y + 0.015f * s, cx + 0.55f * s, y + 0.015f * s, 0.015f * s, 0.65f, 0.45f, 0.25f, a)
                    if (o.d > 0.2f) label("DUCK!", cx, y + 0.08f * s + 0.03f, 0.05f, 1f, 0.85f, 0.3f, a)
                }
            }
        }
        drawAvatar(EXPLORER, if (bonkFlash > 0f) 0.6f + 0.4f * sin(frame.time * 30f) else 1f)
        // Glowing lane indicator pads under the player.
        for (l in -1..1) {
            val x = aspect / 2f + l * LANE_W
            val on = laneOf(lean) == l
            if (on) shape(Shapes.GLOW, x, 0.04f, 0.075f, 1f, 0.84f, 0.32f, 0.45f)
            panel(x, 0.04f, 0.095f, 0.026f, 0.013f, if (on) 1f else 0.7f, if (on) 0.84f else 0.7f, if (on) 0.3f else 0.75f, if (on) 0.88f else 0.25f, rim = if (on) 1f else 0.3f)
        }
        drawProgress(dodged / tune.obstacles.toFloat(), "Dodged $dodged")
    }

    /** Screen scale at corridor distance [d] (1 far .. 0 at the player). */
    private fun runScale(d: Float) = 1f / (1f + d * 7f)

    private fun drawIdol() {
        drawPedestal()
        // Golden temple dust motes shimmering in the sunbeam!
        for (i in 0 until 8) {
            val mx = aspect * (0.18f + i * 0.09f) + sin(frame.time * 0.8f + i * 1.7f) * 0.04f
            val my = 0.22f + ((frame.time * (0.045f + i * 0.005f) + i * 0.17f) % 0.68f)
            val a = 0.35f + 0.45f * sin(frame.time * 3.2f + i * 2.1f)
            shape(Shapes.GLOW, mx, my, 0.026f, 1f, 0.9f, 0.45f, a * 0.4f)
            shape(Shapes.DISC, mx, my, 0.0045f, 1f, 0.95f, 0.7f, a)
        }
        // Magical golden rune glow around the pedestal growing brighter with every piece snapped in!
        if (nextPiece > 0) {
            val prog = nextPiece / 5f
            shape(Shapes.GLOW, aspect * 0.52f, 0.38f, 0.22f + prog * 0.18f, 1f, 0.82f, 0.25f, 0.18f + prog * 0.25f)
        }
        // The ghost of the next piece shows where it goes.
        if (nextPiece < 5) {
            val (sx, sy) = slotOf(nextPiece)
            shape(Shapes.GLOW, sx, sy, 0.11f, 1f, 0.9f, 0.45f, 0.25f + 0.15f * sin(frame.time * 4f))
            drawPiece(nextPiece, sx, sy, 0.25f + 0.15f * sin(frame.time * 4f), ghost = true)
        }
        for (p in pieces) if (p.placed) drawPiece(p.index, p.x, p.y, 1f)
        for (p in pieces) if (!p.placed && p !== held) {
            if (p.grab > 0f) shape(Shapes.GLOW, p.x, p.y, 0.11f, 1f, 0.85f, 0.3f, 0.55f * p.grab)
            panel(p.homeX, p.homeY - 0.06f, 0.16f, 0.022f, 0.008f, 0.36f, 0.31f, 0.25f, 0.92f, rim = 0.7f) // its shelf
            drawPiece(p.index, p.x, p.y, 1f)
        }
        drawAvatar(EXPLORER)
        held?.let {
            shape(Shapes.GLOW, it.x, it.y, 0.13f, 1f, 0.9f, 0.35f, 0.5f)
            drawPiece(it.index, it.x, it.y, 1f)
        }
        if (nextPiece < 5) {
            val tip = "Next: the ${PIECE_NAMES[nextPiece]}"
            val tw = (labelWidth(tip, 0.04f) + 0.1f).coerceIn(0.36f, 0.65f)
            panel(aspect * 0.52f, 0.115f, tw, 0.068f, 0.02f, 0.06f, 0.06f, 0.12f, 0.8f, rim = 0.75f)
            label(tip, aspect * 0.52f, 0.115f, 0.04f, 1f, 0.92f, 0.48f)
        }
        if (idolGlow > 0f) {
            val (x, y) = slotOf(4)
            shape(Shapes.GLOW, x, y, 0.32f * idolGlow, 1f, 0.85f, 0.3f, 0.65f)
        }
        drawProgress(nextPiece / 5f, "Statue")
    }

    private fun drawPedestal() {
        if (artRoom) return // the room art has its own
        val x = aspect * 0.52f
        panel(x, 0.2f, 0.26f, 0.1f, 0.015f, 0.45f, 0.42f, 0.38f, 1f, rim = 1f)
        panel(x, 0.27f, 0.3f, 0.03f, 0.01f, 0.55f, 0.52f, 0.46f, 1f)
    }

    /**
     * The golden monkey statue, in five pieces stacked from the [SLOT_Y] spots: 0 base, 1 legs,
     * 2 body, 3 arms, 4 head (with ruby eyes).
     */
    private fun drawPiece(i: Int, x: Float, y: Float, a: Float, ghost: Boolean = false) {
        val gold = if (ghost) floatArrayOf(1f, 1f, 1f) else floatArrayOf(1f, 0.76f, 0.22f)
        val dark = if (ghost) floatArrayOf(0.9f, 0.9f, 0.9f) else floatArrayOf(0.78f, 0.52f, 0.12f)
        val light = if (ghost) floatArrayOf(1f, 1f, 1f) else floatArrayOf(1f, 0.92f, 0.6f)
        if (!ghost) shape(Shapes.GLOW, x, y, 0.07f, 1f, 0.8f, 0.3f, 0.25f * a)
        if (image(PIECE_ART[i], x, y, PIECE_ART_H[i], a, flash = if (ghost) 0.85f else 0f)) return
        when (i) {
            0 -> { // base: a carved block
                panel(x, y, 0.2f, 0.06f, 0.012f, dark[0], dark[1], dark[2], a, rim = 1f)
                for (k in -2..2) shape(Shapes.DISC, x + k * 0.035f, y, 0.008f, light[0], light[1], light[2], a)
            }
            1 -> { // legs: crossed, sitting
                capsule(x - 0.07f, y - 0.01f, x + 0.03f, y + 0.02f, 0.025f, gold[0], gold[1], gold[2], a)
                capsule(x + 0.07f, y - 0.01f, x - 0.03f, y + 0.02f, 0.025f, dark[0], dark[1], dark[2], a)
                shape(Shapes.DISC, x - 0.08f, y - 0.015f, 0.022f, light[0], light[1], light[2], a)
                shape(Shapes.DISC, x + 0.08f, y - 0.015f, 0.022f, light[0], light[1], light[2], a)
            }
            2 -> { // body with a round belly
                capsule(x, y - 0.03f, x, y + 0.04f, 0.06f, gold[0], gold[1], gold[2], a)
                shape(Shapes.DISC, x, y - 0.01f, 0.04f, light[0], light[1], light[2], a)
            }
            3 -> { // arms raised, hands together over the belly
                capsule(x - 0.075f, y + 0.035f, x - 0.03f, y - 0.03f, 0.018f, dark[0], dark[1], dark[2], a)
                capsule(x + 0.075f, y + 0.035f, x + 0.03f, y - 0.03f, 0.018f, dark[0], dark[1], dark[2], a)
                shape(Shapes.DISC, x - 0.022f, y - 0.035f, 0.018f, light[0], light[1], light[2], a)
                shape(Shapes.DISC, x + 0.022f, y - 0.035f, 0.018f, light[0], light[1], light[2], a)
                capsule(x - 0.075f, y + 0.035f, x + 0.075f, y + 0.035f, 0.012f, dark[0], dark[1], dark[2], a)
            }
            4 -> { // head: ears, face, ruby eyes
                shape(Shapes.DISC, x - 0.06f, y + 0.005f, 0.025f, dark[0], dark[1], dark[2], a)
                shape(Shapes.DISC, x + 0.06f, y + 0.005f, 0.025f, dark[0], dark[1], dark[2], a)
                shape(Shapes.DISC, x, y, 0.05f, gold[0], gold[1], gold[2], a)
                shape(Shapes.DISC, x, y - 0.015f, 0.03f, light[0], light[1], light[2], a)
                val ruby = if (ghost) floatArrayOf(1f, 1f, 1f) else floatArrayOf(0.9f, 0.1f, 0.2f)
                shape(Shapes.DISC, x - 0.018f, y + 0.014f, 0.009f, ruby[0], ruby[1], ruby[2], a)
                shape(Shapes.DISC, x + 0.018f, y + 0.014f, 0.009f, ruby[0], ruby[1], ruby[2], a)
                capsule(x - 0.012f, y - 0.028f, x + 0.012f, y - 0.028f, 0.004f, 0.5f, 0.3f, 0.1f, a)
            }
        }
    }

    /** A glass-framed bar along the top showing how far through this challenge the player is. */
    private fun drawProgress(k: Float, name: String) {
        val cx = aspect / 2f
        val x0 = cx - 0.27f
        val x1 = cx + 0.27f
        panel(cx, 0.928f, 0.62f, 0.092f, 0.024f, 0.06f, 0.08f, 0.14f, 0.80f, rim = 0.78f)
        val y = 0.946f
        capsule(x0, y, x1, y, 0.011f, 0.16f, 0.14f, 0.12f, 0.85f)
        if (k > 0f) capsule(x0, y, x0 + (x1 - x0) * k.coerceIn(0f, 1f), y, 0.0085f, 1f, 0.84f, 0.3f)
        label(name, cx, 0.904f, 0.032f, 1f, 0.95f, 0.82f, 0.95f)
    }

    private fun drawGem(x: Float, y: Float, s: Float, i: Int, on: Boolean) {
        val c = GEM_COLORS[i]
        if (on) shape(Shapes.GLOW, x, y, s * 2.5f, c[0], c[1], c[2], 0.5f)
        val gemArt = if (on) image("gem", x, y, s * 2.8f, 1f, r = 0.5f + c[0] * 0.5f, g = 0.5f + c[1] * 0.5f, b = 0.5f + c[2] * 0.5f)
            else image("gem", x, y, s * 2.8f, 0.6f, r = 0.3f, g = 0.3f, b = 0.35f)
        if (gemArt) return
        shape(Shapes.ROUND_RECT, x, y, s, if (on) c[0] else 0.3f, if (on) c[1] else 0.3f, if (on) c[2] else 0.35f, 1f, p1 = 1f, p2 = 0.25f, angle = 0.785f)
    }

    override fun drawHud() {
        val scoreStr = "Score $score"
        val sw = (labelWidth(scoreStr, 0.048f) + 0.08f).coerceIn(0.28f, 0.44f)
        val sx = 0.03f + sw * 0.5f
        panel(sx, 0.935f, sw, 0.072f, 0.022f, 0.06f, 0.09f, 0.16f, 0.82f, rim = 0.78f)
        label(scoreStr, sx, 0.935f, 0.048f, 1f, 0.96f, 0.6f)

        // Gem + countdown timer pill on the top right (compact height clears the upper idol shelf).
        val hasClock = stageState == StageState.ACTIVE && stage != Stage.RUN
        val gw = 0.31f
        val gh = if (hasClock) 0.094f else 0.070f
        val gx = aspect - 0.03f - gw * 0.5f
        val gy = 0.982f - gh * 0.5f
        panel(gx, gy, gw, gh, 0.022f, 0.06f, 0.09f, 0.16f, 0.82f, rim = 0.78f)
        val gemY = if (hasClock) gy + 0.017f else gy
        for (i in 0 until 4) drawGem(gx - 0.09f + i * 0.06f, gemY, 0.0155f, i, gemWon[i])
        if (hasClock) {
            val s = timeLeft.toInt()
            val warn = timeLeft < 10f
            label("%d:%02d".format(s / 60, s % 60), gx, gy - 0.024f, 0.034f, 1f, if (warn) 0.48f else 0.96f, if (warn) 0.38f else 1f)
        }
    }

    companion object {
        const val INTRO_SECONDS = 2.8f
        const val DONE_SECONDS = 2.2f
        const val STAGE_POINTS = 500
        const val RAFT_Y = 0.2f
        const val HOLD_GAP = 0.17f
        const val LANE_W = 0.36f
        /** How far (in torsos) a step to the side has to go to change lane. */
        const val LANE_TORSOS = 0.9f
        const val HORIZON = 0.58f
        const val FLOOR_DROP = 0.55f
        const val GRAB_RADIUS = 0.08f
        const val GRAB_SECONDS = 0.5f
        const val DROP_RADIUS = 0.09f
        val SLOT_Y = floatArrayOf(0.32f, 0.385f, 0.46f, 0.48f, 0.57f)
        val PIECE_NAMES = listOf("base", "legs", "body", "arms", "head")
        /** Generated art for each statue piece, and how tall it's drawn. */
        val PIECE_ART = PIECE_NAMES.map { "idol_$it" }
        /** Where the pedestal is in the statue-room art (`bg_idol`), as a share of the width, and how much higher than the drawn one. */
        const val ART_PEDESTAL_X = 0.505f
        const val ART_PEDESTAL_LIFT = 0.08f
        val PIECE_ART_H = floatArrayOf(0.08f, 0.075f, 0.11f, 0.12f, 0.11f)
        private val GEM_COLORS = listOf(
            floatArrayOf(0.3f, 0.7f, 1f), floatArrayOf(0.4f, 1f, 0.5f), floatArrayOf(1f, 0.4f, 0.35f), floatArrayOf(1f, 0.85f, 0.25f),
        )
        val EXPLORER = Avatar(
            shirt = floatArrayOf(0.78f, 0.68f, 0.45f), pants = floatArrayOf(0.42f, 0.36f, 0.25f),
            hat = floatArrayOf(0.85f, 0.75f, 0.5f), hatStyle = 1,
        )
    }
}
