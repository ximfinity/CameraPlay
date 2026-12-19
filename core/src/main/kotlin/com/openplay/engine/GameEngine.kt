package com.openplay.engine

import com.openplay.audio.SoundOutput
import com.openplay.games.CameraGame
import com.openplay.games.baseball.BaseballGame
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
) {
    val games: List<CameraGame> = listOf(BaseballGame(settings, scores))
    var game: CameraGame = games[0]
        private set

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
            ready = true
        } catch (t: Throwable) {
            fail(t)
        }
        sound.setAmbience(game.ambience)
        lastNanos = 0L
    }

    fun onSurfaceChanged(width: Int, height: Int) {
        this.width = width.coerceAtLeast(1)
        this.height = height.coerceAtLeast(1)
        if (ready) game.onResize(this.width, this.height)
    }

    fun drawFrame(now: Long) {
        val dt = if (lastNanos == 0L) 1f / 60f else ((now - lastNanos) / 1e9f).coerceIn(0f, 0.1f)
        lastNanos = now
        frame.dt = dt
        frame.time += dt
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
                game.update(frame)
                game.draw()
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
        lastError = "${game.title}: ${t.message}"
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

        val down = touches.poll(touch)
        input.taps = touch[3].toInt()
        input.fingerDown = down
        if (down) {
            input.fingerX = touch[0]
            input.fingerY = touch[1]
            // A finger is a bat handle: the bat points away from the batter's body (screen bottom middle).
            val scale = input.body.torsoOnScreen
            input.newSamples += HandSample.toward(now, touch[0], touch[1], touch[0] - aspect / 2f, touch[1] - 0.05f, scale, input.body.levelAt(touch[1]))
            input.usingTouch = true
        }
    }
}
