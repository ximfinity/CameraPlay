package com.openplay.games

import com.openplay.audio.Sfx
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.pose.Joint
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Base for camera games. Handles the shared flow:
 * ATTRACT (title, how to play, raise both hands or tap to start; a Home button back to the menu)
 * -> COUNTDOWN (3, 2, 1) -> PLAYING -> OVER (score, best) -> back to ATTRACT.
 */
abstract class CameraGame(id: String, title: String, settings: GameSettings, private val scores: ScoreStore) :
    Screen(id, title, settings) {

    enum class Phase { ATTRACT, COUNTDOWN, PLAYING, OVER }

    /** A selectable game mode or music track shown as pills on the game's start screen. */
    data class ModeOption(val id: String, val label: String)

    /** Instructions shown on the attract screen; use \n for line breaks. */
    protected abstract val howToPlay: String
    /** Best standing position and ready stance for this game, shown at the start of the game. */
    protected open val bestPosition: String = "Stand centered 2-3 m back, facing the TV with your whole body in view."
    /** True if Rookie / All-Star / Pro difficulty levels apply to this game (false for sandbox modes like Silly Mirrors). */
    open val offersDifficulty: Boolean = true
    /** Short explanation shown in Settings describing what Difficulty changes for this specific game. */
    open val difficultyHelp: String = ""
    /** Heading shown in Settings above [startModes] (e.g. "Game mode", "Music track", "Camera category"). */
    open val modeSectionLabel: String = "Mode"
    /** Optional modes (or music tracks / categories) selectable right on the start screen and in Settings. */
    open val startModes: List<ModeOption> = emptyList()
    /** Heading shown in Settings above [startOptions] (e.g. "Auto-cycle" for Silly Mirrors). */
    open val optionSectionLabel: String = ""
    /** Optional secondary choices shown in Settings (and as Row 2 on the start screen when [offersDifficulty] is false). */
    open val startOptions: List<ModeOption> = emptyList()
    /** One line for the home screen's tile. */
    open val tagline: String = ""
    /** True if the control panel offers two players taking turns for this game. */
    open val offersTwoPlayers: Boolean = false
    /** True if the control panel offers a left-handed stance for this game. */
    open val offersHandedness: Boolean = false
    /** True if the corner camera preview window toggle is relevant to this game (false for full-screen camera games). */
    open val offersCameraWindowSetting: Boolean = true

    /** Key under which high scores are stored (can vary by mode). */
    protected open fun scoreKey(): String = id
    /** The active mode id, falling back to the first [startModes] entry. */
    val selectedModeId: String
        get() {
            val saved = settings.of(id).mode
            return if (startModes.any { it.id == saved }) saved else startModes.firstOrNull()?.id ?: ""
        }
    /** The active secondary option id, falling back to the first [startOptions] entry. */
    val selectedOptionId: String
        get() {
            val saved = settings.of(id).option
            return if (startOptions.any { it.id == saved }) saved else startOptions.firstOrNull()?.id ?: ""
        }

    var phase = Phase.ATTRACT
        private set
    protected var phaseTime = 0f
        private set
    var score = 0
        protected set
    var best = 0
        private set
    protected var difficulty = Difficulty.ROOKIE
        private set
    /** Set when the player picks Home (or holds the exit gesture); the engine goes back to the menu and clears it. */
    var wantsHome = false
    /** 0..1 progress of the hands-free X-arms exit gesture. */
    val exitProgress get() = (exitHold / EXIT_HOLD).coerceIn(0f, 1f)

    private var overMessage = ""
    private var newBest = false
    private var lastCount = -1
    private var startHold = 0f
    private var exitHold = 0f
    private var pendingFanfare = -1f
    private var bestLoadedFor: Pair<Difficulty, String>? = null
    private var shownScore = 0
    private var scoreBounce = 0f
    private val homeButton = HoverButton()
    private val diffButtons = List(Difficulty.entries.size) { HoverButton(PILL_HOLD) }
    private val modeButtons = List(MAX_START_MODES) { HoverButton(PILL_HOLD) }
    private val modePrevButton = HoverButton(PILL_HOLD)
    private val modeNextButton = HoverButton(PILL_HOLD)
    private val optionButtons = List(MAX_START_MODES) { HoverButton(PILL_HOLD) }
    private var modePage = 0
    private var lastSyncedModeId = ""

    private class Banner(val text: String, val sub: String, val r: Float, val g: Float, val b: Float, val seconds: Float, var age: Float = 0f)
    private var banner: Banner? = null

    override val showCursor get() = phase == Phase.ATTRACT || phase == Phase.OVER
    override val smallCameraWindow get() = phase == Phase.PLAYING
    override val cameraTipAboveWindow get() = phase != Phase.ATTRACT

    override fun onShow() {
        super.onShow()
        if (phase != Phase.ATTRACT) setPhase(Phase.ATTRACT)
        wantsHome = false
        exitHold = 0f
        homeButton.reset()
        diffButtons.forEach { it.reset() }
        modeButtons.forEach { it.reset() }
        optionButtons.forEach { it.reset() }
    }

    override fun onHide() {
        super.onHide()
        if (phase != Phase.ATTRACT) setPhase(Phase.ATTRACT)
    }

    // --- Hooks for games ------------------------------------------------------------------------

    protected abstract fun startRound()
    protected abstract fun updatePlaying(dt: Float)
    /** Called every frame in every phase, before [updatePlaying] (animations that never stop). */
    protected open fun updateAlways(dt: Float) {}
    /** Adds the game's shapes and labels for this frame (all phases). */
    protected abstract fun drawWorld()
    /** Text in the top-right corner while playing, e.g. "Pitch 3 of 10". */
    protected open fun statusText(): String = ""

    /** Optional bundled instrumental background music asset path played automatically while [Phase.PLAYING]. */
    open val backgroundMusicAsset: String? = null

    /** Called whenever the game transitions between ATTRACT, COUNTDOWN, PLAYING, and OVER. */
    protected open fun onPhaseChanged(phase: Phase) {
        val asset = backgroundMusicAsset ?: return
        val playing = phase == Phase.PLAYING
        settings.onMusicTrack?.invoke(if (playing) asset else null, playing)
    }

    /** Ends the round now. */
    protected fun endRound(message: String) {
        if (phase != Phase.PLAYING) return
        overMessage = message
        newBest = score > best && score > 0
        if (newBest) {
            best = score
            scores.saveBest(scoreKey(), difficulty, score)
        }
        setPhase(Phase.OVER)
        if (newBest) pendingFanfare = 0.5f else frame.sound.play(Sfx.BEEP, 0.8f)
    }

    /** Saves [score] as the new best immediately (used by open-ended sandbox games). */
    protected fun recordBest() {
        if (score > best) {
            best = score
            scores.saveBest(scoreKey(), difficulty, score)
        }
    }

    // --- Helpers --------------------------------------------------------------------------------

    protected fun addScore(points: Int, x: Float, y: Float, r: Float = 1f, g: Float = 0.95f, b: Float = 0.4f) {
        score += points
        floater("+$points", x, y, 0.07f, r, g, b)
    }

    /** A big message across the middle of the screen ("HOME RUN!"). */
    protected fun banner(text: String, sub: String = "", r: Float = 1f, g: Float = 0.85f, b: Float = 0.2f, seconds: Float = 2f) {
        banner = Banner(text, sub, r, g, b, seconds)
    }

    /** Colors and hat of the cartoon kid drawn for the player. */
    class Avatar(
        val shirt: FloatArray, val pants: FloatArray, val hat: FloatArray,
        /** 0 = baseball cap, 1 = explorer's hat, 2 = hair + dance headphones. */
        val hatStyle: Int = 0,
        val skin: FloatArray = floatArrayOf(0.96f, 0.78f, 0.62f),
        val hair: FloatArray = floatArrayOf(0.32f, 0.2f, 0.12f),
    )

    /**
     * Draws a friendly, well-proportioned cartoon head (ears, eyes with highlights, eyebrows,
     * rosy cheeks, curved smile, hair, and hat/headphones cleanly above the forehead).
     */
    protected fun drawCharacterHead(headX: Float, headY: Float, hr: Float, look: Avatar, alpha: Float = 1f, excited: Boolean = false) {
        val sk = look.skin
        val hc = look.hat
        val hrCol = look.hair
        // Back hair gives soft volume behind the ears and temples.
        shape(Shapes.DISC, headX, headY + hr * 0.16f, hr * 1.03f, hrCol[0], hrCol[1], hrCol[2], alpha)
        // Ears on both sides of the head.
        shape(Shapes.DISC, headX - hr * 0.94f, headY - hr * 0.03f, hr * 0.24f, sk[0] * 0.92f, sk[1] * 0.92f, sk[2] * 0.92f, alpha)
        shape(Shapes.DISC, headX + hr * 0.94f, headY - hr * 0.03f, hr * 0.24f, sk[0] * 0.92f, sk[1] * 0.92f, sk[2] * 0.92f, alpha)
        // Face.
        shape(Shapes.DISC, headX, headY, hr, sk[0], sk[1], sk[2], alpha)
        // Soft rosy cheeks.
        shape(Shapes.DISC, headX - hr * 0.56f, headY - hr * 0.2f, hr * 0.19f, 0.96f, 0.52f, 0.54f, 0.28f * alpha)
        shape(Shapes.DISC, headX + hr * 0.56f, headY - hr * 0.2f, hr * 0.19f, 0.96f, 0.52f, 0.54f, 0.28f * alpha)
        // Expressive eyes: sclera, dark pupils, and bright catchlights.
        for (side in listOf(-1f, 1f)) {
            val ex = headX + side * hr * 0.34f
            val ey = headY + hr * 0.06f
            shape(Shapes.DISC, ex, ey, hr * 0.2f, 1f, 1f, 1f, alpha)
            shape(Shapes.DISC, ex, ey - hr * 0.01f, hr * 0.115f, 0.12f, 0.12f, 0.16f, alpha)
            shape(Shapes.DISC, ex - hr * 0.045f, ey + hr * 0.055f, hr * 0.045f, 1f, 1f, 1f, alpha)
        }
        // Eyebrows cleanly above the eyes.
        val browLift = if (excited) hr * 0.05f else 0f
        capsule(headX - hr * 0.5f, headY + hr * 0.31f + browLift, headX - hr * 0.18f, headY + hr * 0.34f + browLift, hr * 0.045f, hrCol[0], hrCol[1], hrCol[2], alpha)
        capsule(headX + hr * 0.18f, headY + hr * 0.34f + browLift, headX + hr * 0.5f, headY + hr * 0.31f + browLift, hr * 0.045f, hrCol[0], hrCol[1], hrCol[2], alpha)
        // Cute little nose.
        shape(Shapes.DISC, headX, headY - hr * 0.12f, hr * 0.075f, sk[0] * 0.85f, sk[1] * 0.85f, sk[2] * 0.85f, alpha)
        // Happy curved smile.
        val smileCurve = if (excited) 0.72f else 0.52f
        shape(Shapes.SMILE, headX, headY - hr * 0.34f, hr * 0.4f, 0.58f, 0.2f, 0.22f, alpha, p1 = 0.17f, p2 = smileCurve)

        // Hat or hair + headphones, sitting cleanly above the forehead (never covering the eyes).
        when (look.hatStyle) {
            1 -> { // Explorer's hat
                shape(Shapes.DOME, headX, headY + hr * 0.48f, hr * 0.96f, hc[0], hc[1], hc[2], alpha, p1 = 0.82f, p2 = 0f)
                capsule(headX - hr * 0.88f, headY + hr * 0.54f, headX + hr * 0.88f, headY + hr * 0.54f, hr * 0.085f, 0.36f, 0.22f, 0.12f, alpha)
                capsule(headX - hr * 1.45f, headY + hr * 0.46f, headX + hr * 1.45f, headY + hr * 0.46f, hr * 0.11f, hc[0] * 0.86f, hc[1] * 0.86f, hc[2] * 0.86f, alpha)
            }
            2 -> { // Hair bangs + sporty dance headphones
                shape(Shapes.DOME, headX, headY + hr * 0.42f, hr * 1.05f, hrCol[0], hrCol[1], hrCol[2], alpha, p1 = 0.78f, p2 = -0.14f)
                // Headphone headband arching over the crown.
                shape(Shapes.DOME, headX, headY + hr * 0.54f, hr * 1.15f, hc[0], hc[1], hc[2], alpha, p1 = 0.72f, p2 = 0f)
                shape(Shapes.DOME, headX, headY + hr * 0.5f, hr * 1.0f, hrCol[0], hrCol[1], hrCol[2], alpha, p1 = 0.68f, p2 = -0.1f)
                // Ear cups on both sides.
                panel(headX - hr * 1.08f, headY + hr * 0.02f, hr * 0.34f, hr * 0.62f, hr * 0.14f, hc[0], hc[1], hc[2], alpha, rim = 0.8f)
                panel(headX + hr * 1.08f, headY + hr * 0.02f, hr * 0.34f, hr * 0.62f, hr * 0.14f, hc[0], hc[1], hc[2], alpha, rim = 0.8f)
            }
            else -> { // Baseball cap
                shape(Shapes.DOME, headX, headY + hr * 0.43f, hr * 1.04f, hc[0], hc[1], hc[2], alpha, p1 = 0.78f, p2 = -0.1f)
                shape(Shapes.DISC, headX, headY + hr * 1.22f, hr * 0.1f, hc[0] * 0.82f, hc[1] * 0.82f, hc[2] * 0.82f, alpha)
                capsule(headX - hr * 0.92f, headY + hr * 0.44f, headX + hr * 1.28f, headY + hr * 0.4f, hr * 0.105f, hc[0] * 0.82f, hc[1] * 0.82f, hc[2] * 0.82f, alpha)
            }
        }
    }

    /**
     * Draws the player as a cartoon kid, posed like them, where [com.openplay.pose.BodyMapper]
     * put their body on screen.
     */
    protected fun drawAvatar(look: Avatar, alpha: Float = 1f, excited: Boolean = false) {
        val input = frame.input
        if (!input.hasBody) return
        val body = input.body
        val sx = body.sx
        val sy = body.sy
        val v = body.visible
        val t = body.torsoOnScreen
        fun ok(j: Joint) = v[j.ordinal]
        fun x(j: Joint) = sx[j.ordinal]
        fun y(j: Joint) = sy[j.ordinal]
        fun stick(a: Joint, b: Joint, w: Float, c: FloatArray) {
            if (ok(a) && ok(b)) capsule(x(a), y(a), x(b), y(b), w, c[0], c[1], c[2], alpha)
        }
        val ls = Joint.LEFT_SHOULDER; val rs = Joint.RIGHT_SHOULDER
        val lh = Joint.LEFT_HIP; val rh = Joint.RIGHT_HIP
        if (!ok(ls) || !ok(rs)) return
        val nx = (x(ls) + x(rs)) / 2f
        val ny = (y(ls) + y(rs)) / 2f
        val hx = if (ok(lh) && ok(rh)) (x(lh) + x(rh)) / 2f else nx
        val hy = if (ok(lh) && ok(rh)) (y(lh) + y(rh)) / 2f else ny - t
        val shoe = floatArrayOf(0.15f, 0.13f, 0.17f)
        val sole = floatArrayOf(0.95f, 0.96f, 0.98f)
        val la = Joint.LEFT_ANKLE; val ra = Joint.RIGHT_ANKLE

        // Soft ground contact shadow anchoring the avatar cleanly on the floor/raft/ground.
        if (ok(la) && ok(ra)) {
            val footX = (x(la) + x(ra)) * 0.5f
            val footY = minOf(y(la), y(ra)) - t * 0.055f
            panel(footX, footY, t * 0.92f, t * 0.20f, t * 0.10f, 0f, 0f, 0f, 0.28f * alpha)
        }

        // Legs and two-tone sneakers with crisp white soles.
        stick(lh, Joint.LEFT_KNEE, t * 0.098f, look.pants); stick(Joint.LEFT_KNEE, la, t * 0.088f, look.pants)
        stick(rh, Joint.RIGHT_KNEE, t * 0.098f, look.pants); stick(Joint.RIGHT_KNEE, ra, t * 0.088f, look.pants)
        for (a in listOf(la, ra)) if (ok(a)) {
            val side = if (x(a) < hx) -1f else 1f
            capsule(x(a), y(a) - t * 0.048f, x(a) + side * t * 0.13f, y(a) - t * 0.056f, t * 0.034f, sole[0], sole[1], sole[2], alpha)
            capsule(x(a), y(a) - t * 0.026f, x(a) + side * t * 0.115f, y(a) - t * 0.038f, t * 0.052f, shoe[0], shoe[1], shoe[2], alpha)
        }
        if (ok(lh) && ok(rh)) capsule(x(lh), y(lh), x(rh), y(rh), t * 0.125f, look.pants[0], look.pants[1], look.pants[2], alpha)

        val width = (hypot(x(ls) - x(rs), y(ls) - y(rs)) * 0.44f).coerceIn(t * 0.21f, t * 0.36f)
        val collarY = ny + width * 0.62f
        val hr = t * 0.23f
        val n = Joint.NOSE
        val headX = nx + (if (ok(n)) x(n) - nx else 0f).coerceIn(-t * 0.15f, t * 0.15f)
        // Keep the head snugly proportioned above the collar while preserving subtle head nod/bob.
        val noseLift = if (ok(n)) ((y(n) - ny) - t * 0.48f).coerceIn(-t * 0.04f, t * 0.05f) else 0f
        val headY = collarY + hr * 1.16f + noseLift

        // Short neck drawn behind the shirt collar so it never overlaps the chest.
        capsule(nx, collarY - t * 0.05f, headX, headY - hr * 0.45f, t * 0.072f, look.skin[0] * 0.9f, look.skin[1] * 0.9f, look.skin[2] * 0.9f, alpha)

        // Tucked-in shirt torso (hem meets the belt cleanly with zero sliver peeking below!).
        val beltY = hy + t * 0.06f
        val waistY = beltY + width * 0.92f
        val torsoTopY = ny - width * 0.28f
        capsule(nx, torsoTopY, hx, waistY, width, look.shirt[0], look.shirt[1], look.shirt[2], alpha)
        // Pants upper waist panel right under the belt so the transition from shirt to pants is razor-clean.
        panel(hx, hy + t * 0.02f, width * 1.88f, t * 0.14f, t * 0.04f, look.pants[0], look.pants[1], look.pants[2], alpha)

        // Crisp shirt collar trim (or neckerchief/accent trim matching the avatar style).
        val collarCol = if (look.shirt[0] > 0.9f && look.shirt[1] > 0.9f && look.shirt[2] > 0.9f) look.hat else floatArrayOf(0.97f, 0.97f, 1f)
        capsule(nx - width * 0.42f, collarY - t * 0.075f, nx + width * 0.42f, collarY - t * 0.075f, t * 0.032f, collarCol[0], collarCol[1], collarCol[2], alpha)

        // Outfit personality detail on the chest: safari strap for explorer, sporty band/star for others.
        val midX = (nx + hx) * 0.5f
        val midY = (ny + hy) * 0.56f
        when (look.hatStyle) {
            1 -> { // Explorer diagonal satchel strap
                capsule(nx - width * 0.65f, ny + t * 0.04f, hx + width * 0.68f, beltY + t * 0.05f, t * 0.032f, 0.42f, 0.26f, 0.13f, alpha)
            }
            2 -> { // Dancer glowing star emblem
                shape(Shapes.STAR, midX, midY + t * 0.03f, t * 0.135f, 1f, 0.92f, 0.35f, alpha)
            }
            else -> { // Sporty horizontal jersey accent stripe
                capsule(midX - width * 0.78f, midY + t * 0.04f, midX + width * 0.78f, midY + t * 0.04f, t * 0.032f, look.hat[0], look.hat[1], look.hat[2], alpha * 0.88f)
            }
        }

        // Clean horizontal leather belt + gleaming gold buckle dividing shirt and pants.
        capsule(hx - width * 0.92f, beltY, hx + width * 0.92f, beltY, t * 0.040f, 0.16f, 0.14f, 0.18f, alpha)
        capsule(hx - t * 0.045f, beltY, hx + t * 0.045f, beltY, t * 0.044f, 0.98f, 0.85f, 0.30f, alpha)

        // Head and hat.
        drawCharacterHead(headX, headY, hr, look, alpha, excited)

        // Arms: subtly shaded raglan sleeve to the elbow, skin forearm, sporty wristband, and hand.
        val sleeve = floatArrayOf(look.shirt[0] * 0.88f, look.shirt[1] * 0.88f, look.shirt[2] * 0.90f)
        stick(ls, Joint.LEFT_ELBOW, t * 0.085f, sleeve); stick(Joint.LEFT_ELBOW, Joint.LEFT_WRIST, t * 0.068f, look.skin)
        stick(rs, Joint.RIGHT_ELBOW, t * 0.085f, sleeve); stick(Joint.RIGHT_ELBOW, Joint.RIGHT_WRIST, t * 0.068f, look.skin)
        for ((e, w) in listOf(Joint.LEFT_ELBOW to Joint.LEFT_WRIST, Joint.RIGHT_ELBOW to Joint.RIGHT_WRIST)) {
            if (ok(e) && ok(w)) {
                val bx = x(e) + (x(w) - x(e)) * 0.82f
                val by = y(e) + (y(w) - y(e)) * 0.82f
                shape(Shapes.DISC, bx, by, t * 0.072f, look.hat[0], look.hat[1], look.hat[2], alpha)
            }
            if (ok(w)) shape(Shapes.DISC, x(w), y(w), t * 0.092f, look.skin[0], look.skin[1], look.skin[2], alpha)
        }
    }

    // --- Frame plumbing -------------------------------------------------------------------------

    private fun setPhase(p: Phase) {
        phase = p
        phaseTime = 0f
        lastCount = -1
        startHold = 0f
        onPhaseChanged(p)
    }

    /** Screen box (x0, y0, x1, y1) of difficulty pill [i] on the attract screen. */
    fun difficultyBox(i: Int): FloatArray {
        val n = Difficulty.entries.size
        val w = 0.34f
        val gap = 0.03f
        val total = n * w + (n - 1) * gap
        val x0 = aspect / 2f - total / 2f + i * (w + gap)
        val cy = DIFF_Y
        val hh = DIFF_H / 2f
        return floatArrayOf(x0, cy - hh, x0 + w, cy + hh)
    }

    private val modesPaged: Boolean
        get() = startModes.size > MAX_START_MODES

    /** Number of start-screen mode pages (1 unless [startModes] has more than [MAX_START_MODES] entries). */
    val modePageCount: Int
        get() = if (modesPaged) (startModes.size + MODE_PAGE_SIZE - 1) / MODE_PAGE_SIZE else 1

    /** Current zero-based page of [startModes] shown on the attract screen. */
    val currentModePage: Int
        get() = modePage.coerceIn(0, modePageCount - 1)

    /** The slice of [startModes] currently visible on the attract screen. */
    fun visibleStartModes(): List<ModeOption> {
        if (!modesPaged) return startModes.take(MAX_START_MODES)
        val p = currentModePage
        val from = p * MODE_PAGE_SIZE
        return startModes.subList(from, minOf(from + MODE_PAGE_SIZE, startModes.size))
    }

    private fun syncModePageToSelection() {
        val cur = selectedModeId
        if (cur != lastSyncedModeId) {
            lastSyncedModeId = cur
            if (modesPaged) {
                val idx = startModes.indexOfFirst { it.id == cur }
                if (idx >= 0) modePage = idx / MODE_PAGE_SIZE
            }
        }
    }

    private fun modeRowLayout(): FloatArray {
        val visible = visibleStartModes()
        val n = visible.size.coerceIn(1, MAX_START_MODES)
        val gap = if (modesPaged) 0.02f else 0.024f
        val arrowW = if (modesPaged) 0.088f else 0f
        val sideReserve = if (modesPaged) 2f * (arrowW + gap) + 0.10f else 0.14f
        val w = minOf(0.32f, (aspect - sideReserve - gap * (n - 1)) / n)
        val pillsTotal = n * w + (n - 1) * gap
        val startX = aspect / 2f - pillsTotal / 2f
        val cy = if (offersDifficulty) MODE_Y else DIFF_Y
        val hh = (if (offersDifficulty) MODE_H else DIFF_H) / 2f
        return floatArrayOf(startX, w, gap, cy, hh, pillsTotal, arrowW)
    }

    /** Screen box (x0, y0, x1, y1) of mode pill [i] on the current attract-screen page. */
    fun modeBox(i: Int): FloatArray {
        val l = modeRowLayout()
        val x0 = l[0] + i * (l[1] + l[2])
        return floatArrayOf(x0, l[3] - l[4], x0 + l[1], l[3] + l[4])
    }

    /** Screen box (x0, y0, x1, y1) of the previous-page arrow when [startModes] is paged. */
    fun modePagePrevBox(): FloatArray {
        val l = modeRowLayout()
        val x1 = l[0] - l[2]
        return floatArrayOf(x1 - l[6], l[3] - l[4], x1, l[3] + l[4])
    }

    /** Screen box (x0, y0, x1, y1) of the next-page arrow when [startModes] is paged. */
    fun modePageNextBox(): FloatArray {
        val l = modeRowLayout()
        val x0 = l[0] + l[5] + l[2]
        return floatArrayOf(x0, l[3] - l[4], x0 + l[6], l[3] + l[4])
    }

    /** Screen box (x0, y0, x1, y1) of secondary option pill [i] (shown on Row 2 when [offersDifficulty] is false). */
    fun optionBox(i: Int): FloatArray {
        val n = startOptions.size.coerceIn(1, MAX_START_MODES)
        val gap = 0.028f
        val w = minOf(0.36f, (aspect - 0.16f - gap * (n - 1)) / n)
        val total = n * w + (n - 1) * gap
        val x0 = aspect / 2f - total / 2f + i * (w + gap)
        val cy = MODE_Y
        val hh = MODE_H / 2f
        return floatArrayOf(x0, cy - hh, x0 + w, cy + hh)
    }

    /** Applies a difficulty or mode change from the control panel or start-screen pills. */
    private fun syncDifficulty() {
        val d = if (offersDifficulty) settings.of(id).difficulty else Difficulty.ROOKIE
        val key = scoreKey()
        val cur = d to key
        if (bestLoadedFor != cur) {
            val diffChanged = offersDifficulty && bestLoadedFor != null && bestLoadedFor!!.first != d
            bestLoadedFor = cur
            difficulty = d
            best = scores.best(key, d)
            if (diffChanged && phase != Phase.ATTRACT) setPhase(Phase.ATTRACT)
        }
    }

    override fun updateScreen(dt: Float) {
        phaseTime += dt
        syncDifficulty()
        val input = frame.input

        // Hands-free exit gesture: hold arms crossed in an X over the chest to return Home from any phase.
        if (shownFor > 0.8f && input.hasBody && input.body.armsCrossed()) {
            val wasVisible = exitHold >= EXIT_SHOW_DELAY
            exitHold += dt
            if (!wasVisible && exitHold >= EXIT_SHOW_DELAY) frame.sound.play(Sfx.CLICK, 0.5f)
            if (exitHold >= EXIT_HOLD) {
                exitHold = 0f
                frame.sound.play(Sfx.CHIME, 0.7f)
                onPhaseChanged(Phase.ATTRACT)
                wantsHome = true
                return
            }
        } else {
            exitHold = (exitHold - dt * 2.5f).coerceAtLeast(0f)
        }

        val wantsStart = input.taps > 0 || input.body.handsUp() && input.hasBody

        if (phase == Phase.ATTRACT || phase == Phase.OVER) {
            val inside = cursorIn(HOME_X0, HOME_Y0, HOME_X1, HOME_Y1) && !input.body.handsUp() && exitHold < EXIT_SHOW_DELAY
            val tapped = tappedIn(HOME_X0, HOME_Y0, HOME_X1, HOME_Y1)
            if (homeButton.update(inside, tapped, dt)) {
                frame.sound.play(Sfx.CLICK)
                onPhaseChanged(Phase.ATTRACT)
                wantsHome = true
                return
            }
            if (inside) cursorProgress = homeButton.progress
        }

        // Pre-game Difficulty, Mode, and Option selector pills on the attract screen (hover with hand or tap).
        var pillConsumedTap = false
        var hoveringPill = false
        if (phase == Phase.ATTRACT) {
            val allowHover = shownFor > 0.5f && !input.body.handsUp() && exitHold < EXIT_SHOW_DELAY
            if (offersDifficulty) {
                Difficulty.entries.forEachIndexed { i, d ->
                    val b = difficultyBox(i)
                    val inside = allowHover && cursorIn(b[0], b[1], b[2], b[3])
                    val tapped = tappedIn(b[0], b[1], b[2], b[3])
                    if (tapped) pillConsumedTap = true
                    if (inside) hoveringPill = true
                    val isSelected = settings.of(id).difficulty == d
                    if (diffButtons[i].update(inside && !isSelected, tapped, dt)) {
                        if (!isSelected) {
                            settings.of(id).difficulty = d
                            settings.onGameChanged?.invoke(id)
                            syncDifficulty()
                            frame.sound.play(Sfx.CLICK, 0.8f)
                        }
                    }
                    if (inside && !isSelected) cursorProgress = maxOf(cursorProgress, diffButtons[i].progress)
                }
            }
            syncModePageToSelection()
            val modes = visibleStartModes()
            val currentMode = selectedModeId
            modes.forEachIndexed { i, m ->
                val b = modeBox(i)
                val inside = allowHover && cursorIn(b[0], b[1], b[2], b[3])
                val tapped = tappedIn(b[0], b[1], b[2], b[3])
                if (tapped) pillConsumedTap = true
                if (inside) hoveringPill = true
                val isSelected = currentMode == m.id
                if (modeButtons[i].update(inside && !isSelected, tapped, dt)) {
                    if (!isSelected) {
                        settings.of(id).mode = m.id
                        lastSyncedModeId = m.id
                        settings.onGameChanged?.invoke(id)
                        syncDifficulty()
                        frame.sound.play(Sfx.CLICK, 0.8f)
                    }
                }
                if (inside && !isSelected) cursorProgress = maxOf(cursorProgress, modeButtons[i].progress)
            }
            if (modesPaged) {
                val pb = modePagePrevBox()
                val pIn = allowHover && cursorIn(pb[0], pb[1], pb[2], pb[3])
                val pTap = tappedIn(pb[0], pb[1], pb[2], pb[3])
                if (pTap) pillConsumedTap = true
                if (pIn) hoveringPill = true
                if (modePrevButton.update(pIn, pTap, dt)) {
                    modePage = (currentModePage - 1 + modePageCount) % modePageCount
                    frame.sound.play(Sfx.CLICK, 0.8f)
                }
                if (pIn) cursorProgress = maxOf(cursorProgress, modePrevButton.progress)

                val nb = modePageNextBox()
                val nIn = allowHover && cursorIn(nb[0], nb[1], nb[2], nb[3])
                val nTap = tappedIn(nb[0], nb[1], nb[2], nb[3])
                if (nTap) pillConsumedTap = true
                if (nIn) hoveringPill = true
                if (modeNextButton.update(nIn, nTap, dt)) {
                    modePage = (currentModePage + 1) % modePageCount
                    frame.sound.play(Sfx.CLICK, 0.8f)
                }
                if (nIn) cursorProgress = maxOf(cursorProgress, modeNextButton.progress)
            }
            if (!offersDifficulty && startOptions.isNotEmpty()) {
                val opts = startOptions.take(MAX_START_MODES)
                val currentOpt = selectedOptionId
                opts.forEachIndexed { i, opt ->
                    val b = optionBox(i)
                    val inside = allowHover && cursorIn(b[0], b[1], b[2], b[3])
                    val tapped = tappedIn(b[0], b[1], b[2], b[3])
                    if (tapped) pillConsumedTap = true
                    if (inside) hoveringPill = true
                    val isSelected = currentOpt == opt.id
                    if (optionButtons[i].update(inside && !isSelected, tapped, dt)) {
                        if (!isSelected) {
                            settings.of(id).option = opt.id
                            settings.onGameChanged?.invoke(id)
                            frame.sound.play(Sfx.CLICK, 0.8f)
                        }
                    }
                    if (inside && !isSelected) cursorProgress = maxOf(cursorProgress, optionButtons[i].progress)
                }
            }
        }

        val startTap = input.taps > 0 && !tappedIn(HOME_X0, HOME_Y0, HOME_X1, HOME_Y1) && !pillConsumedTap

        when (phase) {
            Phase.ATTRACT -> {
                val before = startHold
                val starting = startTap || (input.body.handsUp() && input.hasBody && !hoveringPill)
                startHold = if (starting) startHold + dt else (startHold - dt * 2f).coerceAtLeast(0f)
                if (startTap) startHold = START_HOLD
                if (starting && before == 0f) frame.sound.play(Sfx.CLICK, 0.5f)
                if (startHold >= START_HOLD && phaseTime > 0.5f) {
                    frame.sound.play(Sfx.CLICK)
                    score = 0
                    shownScore = 0
                    banner = null
                    startRound()
                    setPhase(Phase.COUNTDOWN)
                }
            }
            Phase.COUNTDOWN -> {
                val n = 3 - phaseTime.toInt()
                if (n != lastCount && n > 0) {
                    lastCount = n
                    frame.sound.play(Sfx.BEEP, 0.7f)
                }
                if (phaseTime >= 3f) {
                    frame.sound.play(Sfx.CHIME)
                    setPhase(Phase.PLAYING)
                }
            }
            Phase.PLAYING -> {}
            Phase.OVER -> {
                if (pendingFanfare >= 0f) {
                    pendingFanfare -= dt
                    if (pendingFanfare < 0f) {
                        frame.sound.play(Sfx.FANFARE)
                        confetti(aspect / 2f, 0.55f, 80)
                    }
                }
                if (phaseTime > OVER_SECONDS || (phaseTime > 2.5f && (wantsStart && !tappedIn(HOME_X0, HOME_Y0, HOME_X1, HOME_Y1)))) setPhase(Phase.ATTRACT)
            }
        }
        updateAlways(dt)
        if (phase == Phase.PLAYING) updatePlaying(dt)

        if (score != shownScore) {
            shownScore = score
            scoreBounce = 1f
        }
        scoreBounce = (scoreBounce - dt * 3f).coerceAtLeast(0f)
        banner?.let { it.age += dt; if (it.age > it.seconds) banner = null }
    }

    override fun drawScreen() {
        drawWorld()
        when (phase) {
            Phase.ATTRACT -> drawAttract()
            Phase.COUNTDOWN -> {
                val n = 3 - phaseTime.toInt()
                val k = phaseTime % 1f
                label(n.coerceAtLeast(1).toString(), aspect / 2f, 0.5f, 0.24f * (1.3f - 0.3f * k), 1f, 1f, 1f, 1f - k * 0.5f)
                label("Get ready!", aspect / 2f, 0.8f, 0.06f, 0.6f, 1f, 0.7f)
                drawCountdownPositionTip()
                drawHud()
            }
            Phase.PLAYING -> {
                drawHud()
                drawExitHint()
            }
            Phase.OVER -> {
                drawTrophy()
                label(overMessage, aspect / 2f, 0.72f, 0.11f, 1f, 0.9f, 0.3f)
                drawOverDetails()
                if (newBest) label("NEW HIGH SCORE!", aspect / 2f, 0.43f, 0.07f, 0.5f, 1f, 0.6f)
                else label("High score $best", aspect / 2f, 0.43f, 0.06f, 0.8f, 0.8f, 0.8f)
                if (phaseTime > 2.5f) label("Raise both hands to play again", aspect / 2f, 0.3f, 0.05f, 0.8f, 0.9f, 1f, 0.6f + 0.4f * sin(phaseTime * 4f))
            }
        }
        if (phase == Phase.ATTRACT || phase == Phase.OVER) drawHomeButton()

        if (exitHold < EXIT_SHOW_DELAY) {
            banner?.let { bn ->
                val pop = 1f + 0.4f * kotlin.math.exp(-bn.age * 8f) * cos(bn.age * 20f)
                val fade = ((bn.seconds - bn.age) / 0.3f).coerceIn(0f, 1f)
                label(bn.text, aspect / 2f, 0.66f, 0.13f * pop, bn.r, bn.g, bn.b, fade)
                if (bn.sub.isNotEmpty()) label(bn.sub, aspect / 2f, 0.54f, 0.06f, 1f, 1f, 1f, fade)
            }
        } else {
            drawExitOverlay()
        }
    }

    /** Shows the game's best-position reminder during the 3-2-1 countdown. */
    private fun drawCountdownPositionTip() {
        val cx = aspect / 2f
        val tipLines = bestPosition.split('\n').mapIndexed { i, line -> if (i == 0) "Best position: $line" else line }
        val fontH = 0.032f
        val maxW = tipLines.maxOf { labelWidth(it, fontH) }
        val pillW = (maxW + 0.12f).coerceIn(0.8f, aspect - 0.1f)
        val h = 0.062f + (tipLines.size - 1) * 0.038f
        val y = 0.71f
        panel(cx, y, pillW, h, 0.022f, 0.05f, 0.1f, 0.18f, 0.8f, rim = 0.7f)
        tipLines.forEachIndexed { i, line ->
            val ly = y + (tipLines.size - 1) * 0.019f - i * 0.038f
            label(line, cx, ly, fontH, 0.75f, 1f, 0.82f)
        }
    }

    /** Unobtrusive reminder in the bottom-right corner that crossing arms exits to Home. */
    private fun drawExitHint() {
        val w = 0.28f
        val cx = aspect - w / 2f - 0.025f
        val cy = 0.05f
        panel(cx, cy, w, 0.055f, 0.018f, 0.05f, 0.08f, 0.15f, 0.55f, rim = 0.4f)
        // Little X icon on the left side of the pill.
        val ix = cx - w / 2f + 0.03f
        capsule(ix - 0.012f, cy - 0.012f, ix + 0.012f, cy + 0.012f, 0.0035f, 1f, 0.8f, 0.4f, 0.9f)
        capsule(ix - 0.012f, cy + 0.012f, ix + 0.012f, cy - 0.012f, 0.0035f, 1f, 0.8f, 0.4f, 0.9f)
        labelLeft("X arms: Home", ix + 0.022f, cy, 0.03f, 0.9f, 0.93f, 1f, 0.85f)
    }

    /** Progress ring shown while the player holds their arms crossed in an X to go Home. */
    private fun drawExitOverlay() {
        val cx = aspect / 2f
        val cy = 0.5f
        val p = ((exitHold - EXIT_SHOW_DELAY) / (EXIT_HOLD - EXIT_SHOW_DELAY)).coerceIn(0f, 1f)
        panel(cx, cy, 0.62f, 0.34f, 0.035f, 0.06f, 0.09f, 0.18f, 0.9f, rim = 1f)
        shape(Shapes.RING, cx, cy + 0.03f, 0.075f, 1f, 1f, 1f, 0.25f, p1 = 0.12f)
        shape(Shapes.PROGRESS, cx, cy + 0.03f, 0.075f, 1f, 0.78f, 0.3f, 1f, p1 = p)
        // Crossed arms X icon inside the progress ring.
        capsule(cx - 0.028f, cy + 0.002f, cx + 0.028f, cy + 0.058f, 0.008f, 1f, 0.88f, 0.45f)
        capsule(cx - 0.028f, cy + 0.058f, cx + 0.028f, cy + 0.002f, 0.008f, 1f, 0.88f, 0.45f)
        label("Going Home...", cx, cy - 0.085f, 0.048f, 1f, 0.95f, 0.75f)
        label("Keep arms crossed in an X", cx, cy - 0.13f, 0.032f, 0.85f, 0.9f, 1f, 0.9f)
    }

    /** The win screen's trophy (and a medal for a new high score) rising in behind the words. */
    private fun drawTrophy() {
        val k = (phaseTime / 0.6f).coerceIn(0f, 1f)
        val ease = 1f - (1f - k) * (1f - k)
        val glow = 0.5f + 0.5f * sin(phaseTime * 2.5f)
        if (hasImage("trophy")) {
            val x = aspect * 0.13f
            val y = 0.56f + 0.02f * sin(phaseTime * 1.8f)
            shape(Shapes.GLOW, x, y, 0.3f * ease, 1f, 0.85f, 0.35f, 0.35f + 0.2f * glow)
            image("trophy", x, y - (1f - ease) * 0.3f, 0.38f * ease, ease)
        }
        if (newBest && hasImage("medal")) {
            val x = aspect * 0.87f
            val pop = 1f + 0.25f * kotlin.math.exp(-phaseTime * 5f) * cos(phaseTime * 18f)
            shape(Shapes.GLOW, x, 0.56f, 0.22f * ease, 0.6f, 1f, 0.6f, 0.3f + 0.2f * glow)
            image("medal", x, 0.56f, 0.26f * ease * pop, ease, angle = sin(phaseTime * 2f) * 0.12f)
        }
    }

    private fun drawHomeButton() {
        val hot = homeButton.progress > 0f
        val cx = (HOME_X0 + HOME_X1) / 2f
        val cy = (HOME_Y0 + HOME_Y1) / 2f
        panel(cx, cy, HOME_X1 - HOME_X0, HOME_Y1 - HOME_Y0, 0.03f, 0.08f, 0.12f, 0.22f, if (hot) 0.9f else 0.7f, rim = 1f)
        // A little house.
        val hx = HOME_X0 + 0.04f
        shape(Shapes.ROUND_RECT, hx, cy - 0.008f, 0.017f, 1f, 0.9f, 0.5f, 1f, p1 = 0.8f, p2 = 0.1f)
        shape(Shapes.ROUND_RECT, hx, cy + 0.012f, 0.016f, 1f, 0.6f, 0.3f, 1f, p1 = 1f, p2 = 0.1f, angle = 0.785f)
        labelLeft("Home", hx + 0.03f, cy, 0.045f, 1f, 1f, 1f)
    }

    /** The final score on the game-over screen, under the message. */
    protected open fun drawOverDetails() {
        label("Score $score", aspect / 2f, 0.56f, 0.1f)
    }

    /** Score and status while playing (and during the countdown), framed in crisp broadcast glass pills. */
    protected open fun drawHud() {
        val bounce = 1f + scoreBounce * 0.25f
        val scoreStr = "Score $score"
        val bestStr = if (best > 0) "Best $best" else ""
        val scoreW = maxOf(labelWidth(scoreStr, 0.048f), if (bestStr.isNotEmpty()) labelWidth(bestStr, 0.028f) else 0f) + 0.08f
        val pillW = scoreW.coerceIn(0.28f, 0.46f)
        val pillH = if (best > 0) 0.105f else 0.074f
        val pillX = 0.03f + pillW * 0.5f
        val pillY = 0.975f - pillH * 0.5f
        panel(pillX, pillY, pillW, pillH, 0.022f, 0.06f, 0.09f, 0.17f, 0.82f, rim = 0.78f)
        if (best > 0) {
            label(scoreStr, pillX, pillY + 0.017f, 0.046f * bounce, 1f, 0.96f, 0.6f)
            label(bestStr, pillX, pillY - 0.026f, 0.027f, 0.78f, 0.85f, 0.95f, 0.9f)
        } else {
            label(scoreStr, pillX, pillY, 0.048f * bounce, 1f, 0.96f, 0.6f)
        }
        val status = statusText()
        if (status.isNotEmpty()) {
            val stW = (labelWidth(status, 0.042f) + 0.08f).coerceIn(0.22f, 0.46f)
            val stX = aspect - 0.03f - stW * 0.5f
            val stY = 0.935f
            panel(stX, stY, stW, 0.072f, 0.022f, 0.06f, 0.09f, 0.17f, 0.82f, rim = 0.78f)
            label(status, stX, stY, 0.042f, 0.95f, 0.98f, 1f)
        }
    }

    private fun drawAttract() {
        val cx = aspect / 2f
        label(title, cx, 0.895f, 0.105f, 1f, 0.9f, 0.3f)
        if (best > 0) {
            val bx = aspect - 0.18f
            panel(bx, 0.915f, 0.24f, 0.065f, 0.02f, 0.08f, 0.1f, 0.2f, 0.72f, rim = 0.7f)
            label("Best $best", bx, 0.915f, 0.034f, 1f, 0.9f, 0.45f)
        }

        // Pre-game Difficulty selector pills (only for games where skill levels apply).
        if (offersDifficulty) {
            Difficulty.entries.forEachIndexed { i, d ->
                val b = difficultyBox(i)
                val px = (b[0] + b[2]) / 2f
                val py = (b[1] + b[3]) / 2f
                val pw = b[2] - b[0]
                val ph = b[3] - b[1]
                val selected = difficulty == d
                val prog = diffButtons[i].progress
                val (r, g, bl) = if (selected) Triple(0.18f, 0.58f, 0.36f) else Triple(0.08f, 0.12f, 0.22f)
                panel(px, py, pw, ph, 0.022f, r, g, bl, if (selected || prog > 0f) 0.92f else 0.74f, rim = if (selected) 1f else 0.55f)
                label("${d.label} (${d.ages.removePrefix("ages ")})", px, py, 0.03f, if (selected) 1f else 0.85f, if (selected) 1f else 0.9f, if (selected) 0.92f else 1f)
                if (prog > 0f) capsule(b[0] + 0.02f, b[1] + 0.008f, b[0] + 0.02f + (pw - 0.04f) * prog, b[1] + 0.008f, 0.005f, 0.45f, 1f, 0.6f)
            }
        }

        // Mode / Category / Music selector pills (with hands-free < / > paging when > MAX_START_MODES).
        syncModePageToSelection()
        val modes = visibleStartModes()
        val hasModes = modes.isNotEmpty()
        if (hasModes) {
            val curMode = selectedModeId
            val baseFontH = if (modes.size >= 5) 0.026f else 0.029f
            modes.forEachIndexed { i, m ->
                val b = modeBox(i)
                val px = (b[0] + b[2]) / 2f
                val py = (b[1] + b[3]) / 2f
                val pw = b[2] - b[0]
                val ph = b[3] - b[1]
                val selected = curMode == m.id
                val prog = modeButtons[i].progress
                val (r, g, bl) = if (selected) Triple(0.45f, 0.25f, 0.72f) else Triple(0.08f, 0.1f, 0.2f)
                panel(px, py, pw, ph, 0.02f, r, g, bl, if (selected || prog > 0f) 0.92f else 0.72f, rim = if (selected) 1f else 0.5f)
                val wAt1 = labelWidth(m.label, 1f).coerceAtLeast(0.01f)
                val fitH = minOf(baseFontH, (pw - 0.032f) / wAt1)
                label(m.label, px, py, fitH, if (selected) 1f else 0.85f, if (selected) 0.96f else 0.88f, 1f)
                if (prog > 0f) capsule(b[0] + 0.02f, b[1] + 0.007f, b[0] + 0.02f + (pw - 0.04f) * prog, b[1] + 0.007f, 0.005f, 0.7f, 0.55f, 1f)
            }
            if (modesPaged) {
                for ((b, btn, glyph) in listOf(
                    Triple(modePagePrevBox(), modePrevButton, "<"),
                    Triple(modePageNextBox(), modeNextButton, ">"),
                )) {
                    val px = (b[0] + b[2]) / 2f
                    val py = (b[1] + b[3]) / 2f
                    val pw = b[2] - b[0]
                    val ph = b[3] - b[1]
                    val prog = btn.progress
                    panel(px, py, pw, ph, 0.02f, 0.14f, 0.16f, 0.34f, if (prog > 0f) 0.94f else 0.8f, rim = 0.75f)
                    label(glyph, px, py, 0.034f, 0.92f, 0.95f, 1f)
                    if (prog > 0f) capsule(b[0] + 0.014f, b[1] + 0.007f, b[0] + 0.014f + (pw - 0.028f) * prog, b[1] + 0.007f, 0.005f, 0.7f, 0.55f, 1f)
                }
            }
        }

        // Optional Row 2 pills for games without difficulty levels (e.g. Silly Mirrors Auto-Cycle).
        val opts = if (!offersDifficulty) startOptions.take(MAX_START_MODES) else emptyList()
        val hasOpts = opts.isNotEmpty()
        if (hasOpts) {
            val curOpt = selectedOptionId
            opts.forEachIndexed { i, opt ->
                val b = optionBox(i)
                val px = (b[0] + b[2]) / 2f
                val py = (b[1] + b[3]) / 2f
                val pw = b[2] - b[0]
                val ph = b[3] - b[1]
                val selected = curOpt == opt.id
                val prog = optionButtons[i].progress
                val (r, g, bl) = if (selected) Triple(0.14f, 0.55f, 0.52f) else Triple(0.08f, 0.11f, 0.2f)
                panel(px, py, pw, ph, 0.02f, r, g, bl, if (selected || prog > 0f) 0.92f else 0.72f, rim = if (selected) 1f else 0.5f)
                label(opt.label, px, py, 0.028f, if (selected) 1f else 0.85f, if (selected) 0.98f else 0.9f, 1f)
                if (prog > 0f) capsule(b[0] + 0.02f, b[1] + 0.007f, b[0] + 0.02f + (pw - 0.04f) * prog, b[1] + 0.007f, 0.005f, 0.4f, 1f, 0.85f)
            }
        }

        val hasSecondRow = (offersDifficulty && hasModes) || hasOpts

        // Translucent backing card for instructions + best standing position so text reads cleanly over any art.
        val howLines = howToPlay.split('\n')
        val posLines = bestPosition.split('\n').mapIndexed { i, line -> if (i == 0) "Best position: $line" else line }
        val howFont = if (hasSecondRow) 0.036f else 0.039f
        val posFont = if (hasSecondRow) 0.029f else 0.031f
        val neededW = maxOf(
            howLines.maxOf { labelWidth(it, howFont) } + 0.14f,
            posLines.maxOf { labelWidth(it, posFont) } + 0.18f,
        )
        val cardW = neededW.coerceIn(1.1f, aspect - 0.08f)
        val cardTop = if (hasSecondRow) 0.655f else 0.725f
        val cardBot = if (hasSecondRow) 0.37f else 0.39f
        val cardY = (cardTop + cardBot) / 2f
        panel(cx, cardY, cardW, cardTop - cardBot, 0.028f, 0.05f, 0.08f, 0.16f, 0.74f, rim = 0.65f)

        val howStartY = if (hasSecondRow) 0.61f else 0.672f
        val howStep = if (hasSecondRow) 0.046f else 0.052f
        howLines.forEachIndexed { i, line ->
            label(line, cx, howStartY - i * howStep, howFont, 0.96f, 0.97f, 1f)
        }

        // Highlighted Best Position callout at the bottom of the card.
        val posH = (if (hasSecondRow) 0.06f else 0.066f) + (posLines.size - 1) * 0.035f
        val posY = cardBot + 0.015f + posH / 2f
        panel(cx, posY, cardW - 0.06f, posH, 0.018f, 0.1f, 0.26f, 0.2f, 0.84f, rim = 0.85f)
        posLines.forEachIndexed { i, line ->
            val ly = posY + (posLines.size - 1) * 0.017f - i * 0.034f
            label(line, cx, ly, posFont, 0.75f, 1f, 0.82f)
        }

        // Start prompt: a pulsing pair of hands with a progress ring.
        val cy = 0.175f
        val pulse = 0.5f + 0.5f * sin(phaseTime * 4f)
        val input = frame.input
        val advice = input.coach.advice
        val msg = when {
            input.hasBody && advice.good -> "Raise both hands to start!"
            input.cameraActive && !advice.good -> advice.message
            input.hasBody -> "Raise both hands to start!"
            else -> "Raise both hands (or tap) to start"
        }
        label(msg, cx, 0.305f, 0.05f, 1f, 1f, 1f, 0.7f + 0.3f * pulse)
        shape(Shapes.RING, cx, cy, 0.066f, 1f, 1f, 1f, 0.25f, p1 = 0.12f)
        shape(Shapes.PROGRESS, cx, cy, 0.066f, 0.4f, 1f, 0.5f, 1f, p1 = startHold / START_HOLD)
        shape(Shapes.HAND, cx - 0.024f, cy + 0.003f * pulse, 0.028f, 1f, 0.95f, 0.85f, 1f, angle = 0.25f)
        shape(Shapes.HAND, cx + 0.024f, cy + 0.003f * pulse, 0.028f, 1f, 0.95f, 0.85f, 1f, p1 = 1f, angle = -0.25f)

        // Subtle reminder of the hands-free exit gesture.
        label("Cross arms in an X anytime to go Home", cx, 0.052f, 0.031f, 0.85f, 0.9f, 1f, 0.8f)
    }

    companion object {
        const val START_HOLD = 1.0f
        /** Hold hand over a difficulty or mode pill for this long to switch it. */
        const val PILL_HOLD = 0.75f
        const val MAX_START_MODES = 5
        const val MODE_PAGE_SIZE = 4
        const val DIFF_Y = 0.788f
        const val DIFF_H = 0.064f
        const val MODE_Y = 0.706f
        const val MODE_H = 0.058f
        /** Hold arms crossed in an X for this long to exit back to the home screen. */
        const val EXIT_HOLD = 1.8f
        /** Brief delay before showing the exit ring so quick swipes never flash it. */
        const val EXIT_SHOW_DELAY = 0.25f
        const val OVER_SECONDS = 9f
        // The Home button, top left.
        const val HOME_X0 = 0.03f
        const val HOME_X1 = 0.25f
        const val HOME_Y0 = 0.87f
        const val HOME_Y1 = 0.97f
    }
}

/** Shape ids understood by shape.frag. */
object Shapes {
    const val DISC = 0
    /** p1 = thickness (fraction of radius). */
    const val RING = 1
    /** p1 = fill 0..1 clockwise from the top. */
    const val PROGRESS = 4
    const val STAR = 5
    /** Additive soft glow. */
    const val GLOW = 11
    /** Shaded ball (optic green with white seams); p1 = spin angle. */
    const val BALL = 20
    /** Solid stick; p1 = radius / size (see Screen.capsule). */
    const val CAPSULE = 21
    /** Wooden bat, handle at the -x end; p1 = radius / size. */
    const val BAT = 23
    /** Bullseye bonus target; p1 = pop progress 0..1, p2 = golden. */
    const val TARGET = 24
    /** Glowing stick. */
    const val GLOW_CAPSULE = 25
    /** Glowing dot. */
    const val GLOW_DISC = 26
    /** Cartoon hand (open palm); p1 = 1 mirrors it. */
    const val HAND = 27
    /** Rounded panel as wide as the sprite; p1 = half-height, p2 = corner radius (fractions of size), p3 = rim 0..1. */
    const val ROUND_RECT = 28
    /** Soap bubble with a rainbow sheen; p1 = pop progress 0..1. */
    const val BUBBLE = 29
    /** Basketball; p1 = spin angle. */
    const val BASKETBALL = 30
    /** Fruit; p1 = kind (0 melon, 1 orange, 2 apple, 3 lemon, 4 golden), p2 = 0 whole, 1 or 2 a half (cut along the sprite's y axis). */
    const val FRUIT = 31
    /** A prickly cactus ball (don't slice it). */
    const val CACTUS = 32
    /** Upper hemisphere dome for caps, hats and hair; p1 = height/width, p2 = bottom curve. */
    const val DOME = 33
    /** Curved smile arc; p1 = thickness, p2 = curvature (+ = smile). */
    const val SMILE = 34
    /** Glossy heart for Heart Eyes emoji and fun stickers. */
    const val HEART = 35
}
