package com.openplay.engine

import com.openplay.audio.SoundOutput
import com.openplay.games.CameraGame
import com.openplay.games.HomeScreen
import com.openplay.games.Screen
import com.openplay.games.baseball.BaseballGame
import com.openplay.games.bubbles.BubbleGame
import com.openplay.games.dance.DanceGame
import com.openplay.games.fruit.FruitGame
import com.openplay.games.goalie.SuperGoalieGame
import com.openplay.games.golf.GolfGame
import com.openplay.games.hoops.HoopsGame
import com.openplay.games.knight.DragonKnightGame
import com.openplay.games.mirror.MirrorGame
import com.openplay.games.racer.TurboKartGame
import com.openplay.games.saber.BeatSlasherGame
import com.openplay.games.temple.TempleGame
import com.openplay.gl.GLES30
import com.openplay.gl.GlResources
import com.openplay.gl.ShaderSource
import com.openplay.pose.HandSample
import com.openplay.pose.CameraImageSource
import com.openplay.pose.PoseSmoother
import com.openplay.pose.PoseSource

/**
 * The platform-independent frame loop (the GL thread on Android):
 *  1. Gather input: the newest camera pose (mapped onto the screen as the player's ghost) and
 *     finger drags, both turned into hand samples for swing detection.
 *  2. The game updates, then draws straight to the screen.
 *
 * Platforms supply the GL backend, shader files, sound output, poses and touches.
 */
class GameEngine(
    private val sound: SoundOutput,
    private val poses: PoseSource,
    val touches: TouchInput,
    val settings: GameSettings,
    scores: ScoreStore,
    private val images: CameraImageSource = CameraImageSource { null },
    /** Start on the home screen (false: straight into the first game, for tests). */
    startAtHome: Boolean = true,
    /** Optional live room-audio beat & tempo detector (used by Dance Party & Beat Slasher My Music mode). */
    private val audioBeat: com.openplay.audio.AudioBeatSource = com.openplay.audio.AudioBeatSource.None,
) {
    val games: List<CameraGame> = listOf(
        BaseballGame(settings, scores),
        TempleGame(settings, scores),
        BubbleGame(settings, scores),
        HoopsGame(settings, scores),
        FruitGame(settings, scores),
        GolfGame(settings, scores),
        DanceGame(settings, scores),
        MirrorGame(settings, scores),
        BeatSlasherGame(settings, scores),
        TurboKartGame(settings, scores),
        SuperGoalieGame(settings, scores),
        DragonKnightGame(settings, scores),
    )
    /** The menu of games, driven by a raised hand. */
    val home = HomeScreen(settings, games)
    /** What's on screen now. */
    var screen: Screen = if (startAtHome) home else games[0]
        private set
    /** The game being played, or the last one picked. */
    var game: CameraGame = games[0]
        private set
    @Volatile var atHome = startAtHome
        private set
    /** When true (e.g. settings panel open), game logic and timers pause while the frame keeps drawing. */
    @Volatile var paused = false

    /** Opens the game with this [id] at its title screen. */
    fun open(id: String) {
        val g = games.firstOrNull { it.id == id } ?: return
        game = g
        show(g)
    }

    /** Back to the home screen. */
    fun goHome() = show(home)

    @Volatile private var homeRequested = false
    /** Any thread: go back to the home screen at the next frame (the phone's Back button). */
    fun requestHome() { homeRequested = true }

    private fun show(s: Screen) {
        if (screen !== s) {
            screen.onHide()
            screen.releaseArt()
        }
        screen = s
        atHome = s === home
        val body = frame.input.body
        body.anchorOffsetX = 0f
        body.anchorY = 0.12f
        body.torsoOnScreen = 0.26f
        s.onShow()
        sound.setAmbience(s.ambience)
    }

    var onError: (Throwable) -> Unit = {}
    @Volatile var fps = 0f
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var poseSeen = false
        private set

    val frame = FrameState()
    private var width = 1
    private var height = 1
    private var lastNanos = 0L
    private var lastPoseNanos = 0L
    private var fpsFrames = 0
    private var fpsStart = 0L
    private var ready = false
    private var failed = false
    private val touch = FloatArray(4)
    private val smoother = PoseSmoother()
    private var lastSmoothed: com.openplay.pose.BodyPose? = null

    /** Call on every new GL context. [shaders] reads a shader file by name. */
    fun onSurfaceCreated(shaders: (String) -> String) {
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_DITHER)
        failed = false
        try {
            val gl = GlResources(ShaderSource(shaders))
            for (g in games) g.onSurfaceCreated(gl)
            home.onSurfaceCreated(gl)
            ready = true
        } catch (t: Throwable) {
            fail(t)
        }
        sound.setAmbience(screen.ambience)
        lastNanos = 0L
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        if (ready) screen.onResize(this.width, this.height)
    }

    fun drawFrame(now: Long) {
        val dt = if (lastNanos == 0L) 1f / 60f else ((now - lastNanos) / 1e9f).coerceIn(0f, 0.1f)
        lastNanos = now
        frame.dt = if (paused) 0f else dt
        if (!paused) frame.time += dt
        frame.nanoTime = now
        frame.widthPx = width
        frame.heightPx = height
        frame.aspect = width.toFloat() / height
        frame.sound = sound

        gatherInput(now)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (ready && !failed) {
            try {
                // Screen changes asked for last frame happen before this frame's update.
                val g = screen
                if (homeRequested) { homeRequested = false; if (!atHome) goHome() }
                when {
                    g === home && home.chosen != null -> { val id = home.chosen!!; home.chosen = null; open(id) }
                    g is CameraGame && g.wantsHome -> { g.wantsHome = false; goHome() }
                }
                if (!paused) screen.update(frame)
                screen.draw()
            } catch (t: Throwable) {
                fail(t)
            }
        }

        fpsFrames++
        if (now - fpsStart >= 1_000_000_000L) {
            fps = fpsFrames * 1e9f / (now - fpsStart)
            fpsFrames = 0
            fpsStart = now
        }
    }

    private fun fail(t: Throwable) {
        failed = true
        lastError = "${screen.title}: ${t.message}"
        onError(t)
    }

    private fun gatherInput(now: Long) {
        val input = frame.input
        input.newSamples.clear()
        val aspect = frame.aspect

        val raw = poses.latest(now)
        var pose = lastSmoothed
        if (raw != null && raw.timestampNanos != lastPoseNanos) {
            lastPoseNanos = raw.timestampNanos
            pose = smoother.smooth(raw)
            lastSmoothed = pose
            poseSeen = true
            val sample = input.body.update(pose, aspect)
            if (sample != null) {
                input.newSamples += sample
                input.usingTouch = false
            }
        }
        input.secondsSincePose = if (lastPoseNanos == 0L) 999f else (now - lastPoseNanos) / 1e9f
        if (input.secondsSincePose > 1f) {
            input.body.reset()
            smoother.reset()
        }
        input.pose = if (input.secondsSincePose < 0.5f) pose else null
        input.coach.update(input.pose, frame.dt)
        input.cameraImage = images.latest()
        input.cameraActive = input.cameraImage != null || lastPoseNanos != 0L
        input.audioBeat = audioBeat.latest(now)

        val down = touches.poll(touch)
        input.taps = touch[3].toInt()
        input.fingerDown = down
        if (down || input.taps > 0) {
            input.fingerX = touch[0]
            input.fingerY = touch[1]
        }
        if (down) {
            // A finger is a bat handle: the bat points away from the batter's body (screen bottom middle).
            val scale = input.body.torsoOnScreen
            input.newSamples += HandSample.toward(now, touch[0], touch[1], touch[0] - aspect / 2f, touch[1] - 0.05f, scale, input.body.levelAt(touch[1]))
            input.usingTouch = true
        }
        input.cursor.update(input.pose, down, input.fingerX, input.fingerY, aspect, frame.dt)
    }
}
