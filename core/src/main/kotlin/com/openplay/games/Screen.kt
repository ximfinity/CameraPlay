package com.openplay.games

import com.openplay.audio.Ambience
import com.openplay.engine.FrameState
import com.openplay.engine.GameSettings
import com.openplay.gl.GLES30
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import com.openplay.gl.ImageRenderer
import com.openplay.gl.SpriteBatch
import com.openplay.gl.TextRenderer
import com.openplay.pose.Joint
import com.openplay.pose.PoseCoach
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * Anything the engine can show: the home screen or a game. Holds the shared drawing kit
 * (shapes, labels, floaters, confetti), the camera window with its "step back" tips, and the
 * hand cursor that menus are driven with.
 *
 * Screens draw in screen units (x in [0, aspect], y in [0, 1]) with [shape] and [label]; shapes
 * are drawn in the order they are added, labels on top of every shape, and the camera window
 * and cursor on top of everything.
 */
abstract class Screen(val id: String, val title: String, protected val settings: GameSettings) {

    open val ambience: Ambience = Ambience.SILENT

    protected var aspect = 16f / 9f
        private set
    protected val rng = Random(nextSeed())
    protected lateinit var frame: FrameState
        private set
    protected lateinit var gl: GlResources
        private set
    /** Seconds since this screen was last opened. */
    protected var shownFor = 0f
        private set

    private class Floater(val text: String, val x: Float, val y: Float, val h: Float, val r: Float, val g: Float, val b: Float, var age: Float = 0f)
    private val floaters = ArrayList<Floater>()

    private class Bit(var x: Float, var y: Float, var vx: Float, var vy: Float, var age: Float, val r: Float, val g: Float, val b: Float, var spin: Float)
    private val confettiBits = ArrayList<Bit>()

    protected val shapes = SpriteBatch(4000)
    /** Shapes drawn over the camera window (its skeleton and arrows) and the cursor. */
    private val overlay = SpriteBatch(300)
    private lateinit var shapeProgram: GlProgram
    private lateinit var windowProgram: GlProgram
    private var windowTexture = 0
    private var windowImageNanos = -1L
    private val text = TextRenderer()
    private class Label(val s: String, val x: Float, val y: Float, val h: Float, val r: Float, val g: Float, val b: Float, val a: Float, val left: Boolean = false)
    private val labels = ArrayList<Label>()
    private val art = ImageRenderer()
    private class Img(
        val at: Int, val name: String, val x: Float, val y: Float, val h: Float, val a: Float,
        val angle: Float, val flip: Boolean, val r: Float, val g: Float, val b: Float, val flash: Float,
    )
    /** Art queued this frame, each drawn after the shapes that were added before it. */
    private val imgs = ArrayList<Img>()
    private val overLabels = ArrayList<Label>()

    open fun onSurfaceCreated(gl: GlResources) {
        this.gl = gl
        shapeProgram = gl.shaders.program("sprite.vert", "shape.frag")
        windowProgram = gl.shaders.program("camera_window.vert", "camera_window.frag")
        text.onSurfaceCreated(gl)
        art.onSurfaceCreated(gl)
        shapes.onSurfaceCreated()
        overlay.onSurfaceCreated()
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        windowTexture = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, windowTexture)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        windowImageNanos = -1L
    }

    open fun onResize(widthPx: Int, heightPx: Int) {}

    /** Called by the engine when this screen comes to the front. */
    open fun onShow() {
        shownFor = 0f
    }

    /** Called by the engine just before switching away to another screen. */
    open fun onHide() {}

    // --- Hooks -----------------------------------------------------------------------------------

    /** Per-frame logic. */
    protected abstract fun updateScreen(dt: Float)
    /** Full-screen background passes (drawn first, e.g. the ray-traced ballpark). */
    protected abstract fun drawBackground()
    /** Adds the screen's shapes and labels for this frame. */
    protected abstract fun drawScreen()
    /** True to draw the hand cursor (menus). */
    protected open val showCursor: Boolean get() = false
    /** Camera window size: bigger on menus and title screens, smaller during play. */
    protected open val smallCameraWindow: Boolean get() = false
    /** True to show the "step back" tip above the camera window (menus show it themselves). */
    protected open val cameraTipAboveWindow: Boolean get() = true
    /** False on full-screen camera games where the whole screen already shows the live feed. */
    protected open val showCornerCameraWindow: Boolean get() = true

    // --- Helpers ---------------------------------------------------------------------------------

    /** Floating text that rises and fades. */
    protected fun floater(text: String, x: Float, y: Float, h: Float = 0.06f, r: Float = 1f, g: Float = 1f, b: Float = 1f) {
        floaters += Floater(text, x, y, h, r, g, b)
    }

    protected fun shape(type: Int, x: Float, y: Float, size: Float, r: Float, g: Float, b: Float, a: Float = 1f, p1: Float = 0f, p2: Float = 0f, p3: Float = 0f, angle: Float = 0f) =
        shapes.add(x, y, angle, size, r, g, b, a, type.toFloat(), p1, p2, p3)

    /** A rounded stick from (x0, y0) to (x1, y1) with the given [radius]. */
    protected fun capsule(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float, r: Float, g: Float, b: Float, a: Float = 1f, type: Int = Shapes.CAPSULE) =
        capsuleIn(shapes, x0, y0, x1, y1, radius, r, g, b, a, type)

    /** A rounded rectangle centred at (x, y), [w] x [h], corner radius [radius]. */
    protected fun panel(x: Float, y: Float, w: Float, h: Float, radius: Float, r: Float, g: Float, b: Float, a: Float = 1f, rim: Float = 0f, angle: Float = 0f) {
        // The shape is drawn in a square as wide as the panel: turn tall panels on their side.
        if (h > w) {
            panel(x, y, h, w, radius, r, g, b, a, rim, angle + 1.5707964f)
            return
        }
        val half = w / 2f
        shape(Shapes.ROUND_RECT, x, y, half, r, g, b, a, p1 = h / 2f / half, p2 = radius / half, p3 = rim, angle = angle)
    }

    private fun capsuleIn(batch: SpriteBatch, x0: Float, y0: Float, x1: Float, y1: Float, radius: Float, r: Float, g: Float, b: Float, a: Float = 1f, type: Int = Shapes.CAPSULE) {
        val half = hypot(x1 - x0, y1 - y0) * 0.5f
        val size = half + radius
        batch.add((x0 + x1) * 0.5f, (y0 + y1) * 0.5f, atan2(y1 - y0, x1 - x0), size, r, g, b, a, type.toFloat(), radius / size)
    }

    protected fun label(s: String, x: Float, y: Float, h: Float, r: Float = 1f, g: Float = 1f, b: Float = 1f, a: Float = 1f) {
        labels += Label(s, x, y, h, r, g, b, a)
    }

    /** A label whose left edge is at [x]. */
    protected fun labelLeft(s: String, x: Float, y: Float, h: Float, r: Float = 1f, g: Float = 1f, b: Float = 1f, a: Float = 1f) {
        labels += Label(s, x, y, h, r, g, b, a, left = true)
    }

    /** Frees this screen's decoded art; GL thread. It reloads if the screen is shown again. */
    fun releaseArt() = art.release()

    /** True if the art file `art/<name>.png` ships with the app. Call while drawing. */
    protected fun hasImage(name: String) = art.has(name)

    /** Width / height of an art file, or 0 if it doesn't ship. Call while drawing. */
    protected fun imageAspect(name: String) = art.aspectOf(name)

    /**
     * Queues the art file [name] centred at ([x], [y]), [height] tall, over the shapes added so far
     * and under those added later. Returns false (drawing nothing) if the file doesn't ship, so
     * the caller can draw its own shapes instead.
     */
    protected fun image(
        name: String, x: Float, y: Float, height: Float, a: Float = 1f, angle: Float = 0f, flip: Boolean = false,
        r: Float = 1f, g: Float = 1f, b: Float = 1f, flash: Float = 0f,
    ): Boolean {
        if (!art.has(name)) return false
        imgs += Img(shapes.count, name, x, y, height, a, angle, flip, r, g, b, flash)
        return true
    }

    /** Queues art [name] to fill the screen (cropping its edges as needed). False if it doesn't ship. */
    protected fun backdrop(name: String, a: Float = 1f): Boolean {
        val ia = art.aspectOf(name)
        if (ia <= 0f) return false
        return image(name, aspect / 2f, 0.5f, maxOf(1f, aspect / ia), a)
    }

    /** Width of a label in screen units. */
    protected fun labelWidth(s: String, h: Float) = text.width(s, h)

    protected fun confetti(x: Float, y: Float, count: Int) {
        repeat(count) {
            val an = rng.nextFloat() * 6.283f
            val v = 0.2f + rng.nextFloat() * 0.6f
            val c = CONFETTI[rng.nextInt(CONFETTI.size)]
            confettiBits += Bit(x, y, cos(an) * v, sin(an) * v + 0.3f, 0f, c[0], c[1], c[2], rng.nextFloat() * 6f)
        }
    }

    /** True if the hand cursor (or a finger) is inside the box. */
    protected fun cursorIn(x0: Float, y0: Float, x1: Float, y1: Float): Boolean {
        val c = frame.input.cursor
        return c.active && c.x in x0..x1 && c.y in y0..y1
    }

    /** True if a tap landed inside the box this frame. */
    protected fun tappedIn(x0: Float, y0: Float, x1: Float, y1: Float): Boolean {
        val i = frame.input
        return i.taps > 0 && i.fingerX in x0..x1 && i.fingerY in y0..y1
    }

    /** Progress (0..1) of the button the cursor is resting on, drawn as a ring around the cursor. */
    protected var cursorProgress = 0f

    // --- Frame plumbing ---------------------------------------------------------------------------

    fun update(frame: FrameState) {
        this.frame = frame
        aspect = frame.aspect
        val dt = frame.dt
        shownFor += dt
        cursorProgress = 0f
        updateScreen(dt)
        floaters.forEach { it.age += dt }
        floaters.removeAll { it.age > 1.2f }
        for (bit in confettiBits) {
            bit.age += dt
            bit.vy -= 0.9f * dt
            bit.vx *= 1f - dt * 0.8f
            bit.x += bit.vx * dt
            bit.y += bit.vy * dt
            bit.spin += dt * 8f
        }
        confettiBits.removeAll { it.age > 2.5f || it.y < -0.1f }
    }

    fun draw() {
        shapes.begin()
        overlay.begin()
        labels.clear()
        overLabels.clear()
        imgs.clear()
        drawBackground()
        drawScreen()
        for (f in floaters) {
            val k = f.age / 1.2f
            label(f.text, f.x, f.y + k * 0.1f, f.h * (1f + 0.3f * (1f - k)), f.r, f.g, f.b, 1f - k * k)
        }
        for (bit in confettiBits) {
            val a = (1f - bit.age / 2.5f).coerceIn(0f, 1f)
            shape(Shapes.DISC, bit.x, bit.y, 0.008f + 0.004f * sin(bit.spin), bit.r, bit.g, bit.b, a)
        }

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        shapeProgram.use()
        shapeProgram.set1f("uAspect", aspect)
        shapeProgram.set2f("uOffset", 0f, 0f)
        shapeProgram.set1f("uTime", frame.time)
        shapes.upload()
        var drawn = 0
        for (img in imgs) {
            if (img.at > drawn) {
                shapeProgram.use()
                shapes.drawRange(drawn, img.at - drawn)
                drawn = img.at
            }
            art.draw(img.name, img.x, img.y, img.h, aspect, img.a, img.angle, img.flip, img.r, img.g, img.b, img.flash)
        }
        shapeProgram.use()
        shapes.drawRange(drawn, shapes.count - drawn)
        for (l in labels) drawLabel(l)
        if (showCornerCameraWindow && settings.showCameraWindow && frame.input.cameraActive) drawCameraWindow()
        if (showCursor) drawCursor()
        shapeProgram.use()
        overlay.draw()
        if (showCursor && frame.input.cursor.active) {
            val c = frame.input.cursor
            art.draw(CURSOR_ART, c.x, c.y, 0.075f, aspect, angle = if (c.left) 0.2f else -0.2f, flip = c.left)
        }
        for (l in overLabels) drawLabel(l)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun drawLabel(l: Label) {
        val x = if (l.left) l.x + text.width(l.s, l.h) / 2f else l.x
        text.draw(l.s, x, l.y, l.h, aspect, l.r, l.g, l.b, l.a)
    }

    /** The hand cursor: a glowing open hand, with a ring that fills while it rests on a button. */
    private fun drawCursor() {
        val c = frame.input.cursor
        if (!c.active) return
        val pulse = 0.85f + 0.15f * sin(frame.time * 5f)
        overlay.add(c.x, c.y, 0f, 0.055f, 1f, 0.95f, 0.6f, 0.5f * pulse, Shapes.GLOW.toFloat())
        if (!art.has(CURSOR_ART)) {
            overlay.add(c.x, c.y, if (c.left) 0.2f else -0.2f, 0.032f, 1f, 0.95f, 0.85f, 1f, Shapes.HAND.toFloat(), if (c.left) 0f else 1f)
        }
        if (cursorProgress > 0f) {
            overlay.add(c.x, c.y, 0f, 0.05f, 1f, 1f, 1f, 0.3f, Shapes.RING.toFloat(), 0.12f)
            overlay.add(c.x, c.y, 0f, 0.05f, 0.4f, 1f, 0.5f, 1f, Shapes.PROGRESS.toFloat(), cursorProgress)
        }
    }

    /**
     * A small live view of the camera in the bottom-left corner with the tracked skeleton on top,
     * framed green when the player is well placed, amber with a tip ("Take a few steps back")
     * when not.
     */
    private fun drawCameraWindow() {
        val input = frame.input
        val image = input.cameraImage
        val advice = input.coach.advice
        val imgAspect = image?.let { it.width.toFloat() / it.height } ?: input.pose?.imageAspect ?: (4f / 3f)
        val w = if (smallCameraWindow) 0.24f else 0.34f
        val h = w / imgAspect
        val x0 = 0.03f
        val y0 = 0.03f
        val border = 0.006f
        val (br, bg, bb) = if (advice.good) Triple(0.3f, 0.9f, 0.4f) else Triple(1f, 0.7f, 0.15f)
        val pulse = if (advice.good) 1f else 0.75f + 0.25f * sin(frame.time * 6f)

        if (image != null && image.timestampNanos != windowImageNanos) {
            windowImageNanos = image.timestampNanos
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, windowTexture)
            GLES30.glTexImage2DRgba(image.width, image.height, image.rgba)
        }
        windowProgram.use()
        windowProgram.set4f("uRect", x0, y0, x0 + w, y0 + h)
        windowProgram.set1f("uAspect", aspect)
        windowProgram.set1f("uBorder", border)
        windowProgram.set4f("uBorderColor", br * pulse, bg * pulse, bb * pulse, 1f)
        windowProgram.set1f("uHasImage", if (image != null && windowImageNanos >= 0) 1f else 0f)
        windowProgram.set1f("uAlpha", 0.95f)
        windowProgram.texture("uTex", 0, windowTexture)
        gl.drawQuad()

        // The skeleton the tracker sees, on the picture.
        input.pose?.let { pose ->
            fun px(j: Joint) = x0 + pose.x(j) * w
            fun py(j: Joint) = y0 + pose.y(j) * h
            val (r, g, b) = if (advice.good) Triple(0.4f, 1f, 0.5f) else Triple(1f, 0.85f, 0.3f)
            for ((a, c) in BONES) {
                if (pose.visible(a) && pose.visible(c)) capsuleIn(overlay, px(a), py(a), px(c), py(c), 0.0035f, r, g, b, 0.95f)
            }
            for (j in Joint.entries) if (pose.visible(j)) overlay.add(px(j), py(j), 0f, 0.006f, 1f, 1f, 1f, 1f, Shapes.DISC.toFloat())
        }

        // An arrow toward the middle when they're off to one side.
        if (advice == PoseCoach.Advice.MOVE_LEFT || advice == PoseCoach.Advice.MOVE_RIGHT) {
            val dir = if (advice == PoseCoach.Advice.MOVE_RIGHT) 1f else -1f
            val cx = x0 + w / 2f + dir * w * 0.05f * sin(frame.time * 5f)
            val cy = y0 + h / 2f
            val len = w * 0.22f
            val tip = cx + dir * len / 2f
            capsuleIn(overlay, cx - dir * len / 2f, cy, tip, cy, 0.008f, 1f, 0.8f, 0.2f)
            capsuleIn(overlay, tip, cy, tip - dir * len * 0.35f, cy + len * 0.3f, 0.008f, 1f, 0.8f, 0.2f)
            capsuleIn(overlay, tip, cy, tip - dir * len * 0.35f, cy - len * 0.3f, 0.008f, 1f, 0.8f, 0.2f)
        }

        // The tip, above the window, when something needs fixing.
        if (!advice.good && cameraTipAboveWindow) {
            val hgt = 0.045f
            overLabels += Label(advice.message, x0, y0 + h + border + hgt * 0.9f, hgt, br, bg, bb, 1f, left = true)
        }
    }

    companion object {
        /** Art for the hand cursor, if it ships. */
        const val CURSOR_ART = "hand_cursor"
        private val BONES = listOf(
            Joint.LEFT_SHOULDER to Joint.RIGHT_SHOULDER, Joint.LEFT_HIP to Joint.RIGHT_HIP,
            Joint.LEFT_SHOULDER to Joint.LEFT_HIP, Joint.RIGHT_SHOULDER to Joint.RIGHT_HIP,
            Joint.LEFT_SHOULDER to Joint.LEFT_ELBOW, Joint.LEFT_ELBOW to Joint.LEFT_WRIST,
            Joint.RIGHT_SHOULDER to Joint.RIGHT_ELBOW, Joint.RIGHT_ELBOW to Joint.RIGHT_WRIST,
            Joint.LEFT_HIP to Joint.LEFT_KNEE, Joint.LEFT_KNEE to Joint.LEFT_ANKLE,
            Joint.RIGHT_HIP to Joint.RIGHT_KNEE, Joint.RIGHT_KNEE to Joint.RIGHT_ANKLE,
        )
        private val CONFETTI = arrayOf(
            floatArrayOf(1f, 0.3f, 0.4f), floatArrayOf(0.3f, 0.8f, 1f), floatArrayOf(1f, 0.85f, 0.2f),
            floatArrayOf(0.5f, 1f, 0.5f), floatArrayOf(0.85f, 0.45f, 1f),
        )
    }
}

/**
 * A button pressed by resting the hand cursor on it for [holdSeconds] (or tapping it). The
 * progress drains when the hand leaves, so passing over a button by accident doesn't press it.
 */
class HoverButton(val holdSeconds: Float = 1.2f) {
    var progress = 0f
        private set

    /** Returns true on the frame the button is pressed. */
    fun update(inside: Boolean, tapped: Boolean, dt: Float): Boolean {
        if (tapped) {
            progress = 0f
            return true
        }
        progress = if (inside) progress + dt / holdSeconds else (progress - dt * 2f / holdSeconds).coerceAtLeast(0f)
        if (progress >= 1f) {
            progress = 0f
            return true
        }
        return false
    }

    fun reset() {
        progress = 0f
    }
}

/**
 * Seeds for each screen's random numbers. Tests set [ScreenSeeds.fixed] so every run plays out
 * the same; the app leaves it null and gets fresh randomness each time.
 */
object ScreenSeeds {
    @Volatile var fixed: Long? = null
        private set
    private val count = java.util.concurrent.atomic.AtomicLong()

    /** From now on, screens get seeds counted from [seed] (null: random again). */
    fun reset(seed: Long?) { fixed = seed; count.set(0) }
    internal fun next(): Long = fixed?.let { it + count.incrementAndGet() * 7919L } ?: Random.nextLong()
}

private fun nextSeed() = ScreenSeeds.next()

