package com.openplay.games.mirror

import com.openplay.audio.Sfx
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.games.CameraGame
import com.openplay.games.HoverButton
import com.openplay.games.Shapes
import com.openplay.gl.GLES30
import com.openplay.gl.GlProgram
import com.openplay.gl.GlResources
import com.openplay.pose.CameraImage
import com.openplay.pose.Joint
import com.openplay.util.approach
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Silly Mirrors & Cameras: a hands-free funhouse mirror, Time-Warp Scan freeze-frame studio,
 * live Emoji Face booth, and Wild Camera Lens playground.
 *
 * Four categories selectable on the start screen or live during play:
 *  1. Mirrors      — Giant Head, Tiny Face, Wiggly Wave, Swirl Vortex, Tall & Skinny,
 *                    Wide & Squishy, Twin Mirror, and 6-way Kaleidoscope.
 *  2. Time Warp    — Freeze-frame pan scans in Vertical, Horizontal, Diagonal (\ and /), and
 *                    Radial directions with a glowing laser line and Polaroid reveal.
 *  3. Emoji Faces  — 7 face-tracked cartoon emoji masks & props (Laughing Cry, Cool Shades,
 *                    Heart Eyes, Silly Clown, Space Alien, Robo Bot, Royal Kitty).
 *  4. Wild Lenses  — Quad Clone pop-art, Rainbow Thermal, 8-Bit Pixel, Comic Hero, Neon X-Ray,
 *                    Ghost Trail motion echo, and Upside-Down World.
 */
class MirrorGame(settings: GameSettings, scores: ScoreStore) :
    CameraGame("mirror", "Silly Mirrors", settings, scores) {

    enum class Category(val id: String, val label: String, val desc: String) {
        MIRRORS(
            "mirrors", "Mirrors",
            "Step in front of 8 wacky funhouse mirrors!\n" +
                "Stretch, squish, swirl, and bubble-head yourself live!",
        ),
        TIME_WARP(
            "scan", "Time Warp",
            "Freeze-frame laser scans — Vertical, Horizontal, Diagonal & Radial!\n" +
                "Move slowly behind the cyan laser to bend reality!",
        ),
        EMOJI(
            "emoji", "Emoji Faces",
            "Replace your face with silly cartoon emojis, shades & crowns!\n" +
                "Wave your hands to toss floating stickers!",
        ),
        WILD(
            "wild", "Wild Lenses",
            "Crazy camera tricks: 4-way Pop Art, Heat Vision, 8-Bit, Comic,\n" +
                "Neon X-Ray, Rainbow Ghost Trails, and Upside-Down World!",
        ),
    }

    enum class Effect(
        val category: Category,
        val title: String,
        val tip: String,
        val shaderId: Int,
        val scanMode: Int = 0,
    ) {
        // Funhouse Mirrors (shader 0..7)
        GIANT_HEAD(Category.MIRRORS, "GIANT HEAD", "Step closer for a mega bobblehead!", 0),
        PINCH_FACE(Category.MIRRORS, "TINY FACE", "Squeak! Your face shrank!", 1),
        WIGGLY_WAVE(Category.MIRRORS, "WIGGLY WAVE", "Wiggle like underwater jelly!", 2),
        SWIRL_VORTEX(Category.MIRRORS, "SWIRL VORTEX", "Spin around in a whirlpool!", 3),
        TALL_SKINNY(Category.MIRRORS, "TALL & SKINNY", "Stretch up like a spaghetti giant!", 4),
        WIDE_SQUISHY(Category.MIRRORS, "WIDE & SQUISHY", "Super wide pancake mirror!", 5),
        DOUBLE_MIRROR(Category.MIRRORS, "TWIN MIRROR", "Wave one arm or peek off-center!", 6),
        KALEIDOSCOPE(Category.MIRRORS, "KALEIDOSCOPE", "Make crazy shapes in 6D!", 7),

        // Time-Warp Freeze-Frame Scans (shader 10..14, scanMode 1..5)
        SCAN_VERTICAL(Category.TIME_WARP, "VERTICAL SCAN", "Move behind the top-to-bottom laser!", 10, scanMode = 2),
        SCAN_HORIZONTAL(Category.TIME_WARP, "HORIZONTAL SCAN", "Stretch or clone across left-to-right!", 11, scanMode = 1),
        SCAN_DIAG_DR(Category.TIME_WARP, "DIAGONAL SCAN", "Twist along the diagonal laser sweep!", 12, scanMode = 3),
        SCAN_DIAG_DL(Category.TIME_WARP, "FLIP DIAGONAL", "Warp reality on the reverse diagonal!", 13, scanMode = 4),
        SCAN_RADIAL(Category.TIME_WARP, "RADIAL SCAN", "Pose as the freeze ring bursts outward!", 14, scanMode = 5),

        // Live Emoji Face Replacements (shader 20..26)
        EMOJI_LAUGH(Category.EMOJI, "LAUGHING CRY", "Wave your hands for happy sparkles!", 20),
        EMOJI_COOL(Category.EMOJI, "COOL SHADES", "Strike your coolest pose!", 21),
        EMOJI_HEART(Category.EMOJI, "HEART EYES", "Wave your hands to toss floating hearts!", 22),
        EMOJI_CLOWN(Category.EMOJI, "SILLY CLOWN", "Honk! Make your goofiest circus face!", 23),
        EMOJI_ALIEN(Category.EMOJI, "SPACE ALIEN", "Take me to your playground!", 24),
        EMOJI_ROBOT(Category.EMOJI, "ROBO BOT", "Do the robot dance! Beep boop!", 25),
        EMOJI_CROWN_CAT(Category.EMOJI, "ROYAL KITTY", "Golden crown + twitching cat ears!", 26),

        // Wild Camera Lenses (shader 30..36)
        QUAD_CLONE(Category.WILD, "QUAD CLONE", "Four pop-art versions of you!", 30),
        THERMAL(Category.WILD, "HEAT VISION", "Glowing rainbow thermal camera!", 31),
        PIXEL_8BIT(Category.WILD, "8-BIT PIXEL", "Jump into a retro video game!", 32),
        COMIC_POP(Category.WILD, "COMIC HERO", "Strike a comic-book superhero pose!", 33),
        NEON_XRAY(Category.WILD, "NEON X-RAY", "Glowing laser outlines in the dark!", 34),
        GHOST_TRAIL(Category.WILD, "GHOST TRAIL", "Wave fast to paint rainbow echoes!", 35, scanMode = 7),
        UPSIDE_DOWN(Category.WILD, "UPSIDE DOWN", "Walk on the ceiling!", 36),
    }

    enum class ScanState { SCANNING, FROZEN }

    /** Hands-free filter cycling mode so young kids never need to reach for buttons. */
    enum class AutoMode(val id: String, val label: String, val startLabel: String) {
        /** Automatically cycles through every filter in the active category. */
        CATEGORY("category", "Auto: ON", "Auto: Category"),
        /** Automatically tours all 27 filters across Mirrors, Time Warp, Emojis, and Wild Lenses. */
        ALL_MIX("mix", "Auto: Mix", "Auto: Mix All"),
        /** Stays on the current filter until switched manually. */
        OFF("off", "Auto: OFF", "Manual"),
    }

    private class Sticker(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var age: Float, val kind: Int, val r: Float, val g: Float, val b: Float,
    )

    val category: Category
        get() = Category.entries.firstOrNull { it.id == selectedModeId } ?: Category.MIRRORS

    private val configuredAutoMode: AutoMode
        get() = AutoMode.entries.firstOrNull { it.id == selectedOptionId } ?: AutoMode.CATEGORY

    override val offersDifficulty = false
    override val offersCameraWindowSetting = false
    override val modeSectionLabel = "Camera category"
    override val startModes = Category.entries.map { ModeOption(it.id, it.label) }
    override val optionSectionLabel = "Auto-cycle"
    override val startOptions = AutoMode.entries.map { ModeOption(it.id, it.startLabel) }
    override val howToPlay: String get() = "${category.desc}\nPick a category & auto-cycle style above, or switch live anytime!"
    override val bestPosition = "Stand 1.5-2.5 m back, facing the TV,\nwith your face and arms clearly in view!"
    override val tagline = "Funny lenses & scans"
    override val backgroundMusicAsset = "music/mirror_pop.ogg"

    // Hand cursor stays live during play so players can pick tricks hands-free; hide redundant corner preview while live.
    override val showCursor: Boolean get() = true
    override val showCornerCameraWindow: Boolean get() = phase != Phase.PLAYING

    // Active trick & stats (exposed for tests and HUD).
    var activeEffect: Effect = Effect.GIANT_HEAD
        private set
    var scanState: ScanState = ScanState.SCANNING
        private set
    var scanProgress: Float = 0f
        private set
    var manualFreeze: Boolean = false
        private set
    var snapsTaken: Int = 0
        private set
    var autoMode: AutoMode = AutoMode.CATEGORY
        private set
    var autoTimer: Float = 0f
        private set
    val triedEffects = HashSet<Effect>()

    private lateinit var mirrorShader: GlProgram
    private var liveTexture = 0
    private var scanTexture = 0
    private var liveImageNanos = -1L
    private var imgAspect = 4f / 3f

    // CPU freeze-frame buffer (used for Time-Warp Scans, Freeze Snaps, and Ghost Trail echoes).
    private var scanBuffer: ByteArray? = null
    private var scanW = 0
    private var scanH = 0
    private var scanDirty = false
    private var prevScanProgress = 0f
    private var scanHoldTimer = 0f
    private var manualFreezeTimer = 0f
    private var flash = 0f

    // Smoothed tracked face in screen UV (0..1) and radius in screen-height units.
    private var faceUvX = 0.5f
    private var faceUvY = 0.58f
    private var faceRadius = 0.14f
    private var faceTilt = 0f
    private var hasFace = false
    private var frozenFaceUvX = 0.5f
    private var frozenFaceUvY = 0.58f
    private var frozenFaceRadius = 0.14f
    private var frozenFaceTilt = 0f
    private var frozenHasFace = false

    // Hand sticker bursts when waving in Emoji Faces / Wild Lenses.
    private val stickers = ArrayList<Sticker>()
    private var lastLHandX = Float.NaN
    private var lastRHandX = Float.NaN
    private var stickerCooldown = 0f

    // Preview cycling on attract screen so kids immediately see funhouse action behind the title card!
    private var previewClock = 0f

    // Hands-free / tap play controls.
    private val playHomeBtn = HoverButton(0.95f)
    private val prevBtn = HoverButton(BTN_HOLD)
    private val nextBtn = HoverButton(BTN_HOLD)
    private val actionBtn = HoverButton(BTN_HOLD)
    private val autoBtn = HoverButton(BTN_HOLD)
    private val shuffleBtn = HoverButton(BTN_HOLD)
    private val categoryBtn = HoverButton(BTN_HOLD)

    override fun onSurfaceCreated(gl: GlResources) {
        super.onSurfaceCreated(gl)
        mirrorShader = gl.shaders.program("fullscreen.vert", "mirror.frag")
        val ids = IntArray(2)
        GLES30.glGenTextures(2, ids, 0)
        liveTexture = ids[0]
        scanTexture = ids[1]
        for (tex in ids) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
        liveImageNanos = -1L
        scanDirty = false
    }

    override fun onShow() {
        super.onShow()
        settings.onCameraModeChanged?.invoke(true)
        resetButtons()
        previewClock = 0f
        activeEffect = effectsFor(category).first()
    }

    override fun onHide() {
        settings.onCameraModeChanged?.invoke(false)
        super.onHide()
    }

    private fun resetButtons() {
        playHomeBtn.reset()
        prevBtn.reset()
        nextBtn.reset()
        actionBtn.reset()
        autoBtn.reset()
        shuffleBtn.reset()
        categoryBtn.reset()
    }

    // --- Round flow -----------------------------------------------------------------------------

    override fun startRound() {
        triedEffects.clear()
        stickers.clear()
        snapsTaken = 0
        manualFreeze = false
        manualFreezeTimer = 0f
        flash = 0f
        autoMode = configuredAutoMode
        autoTimer = 0f
        resetButtons()
        selectEffect(effectsFor(category).first(), playSound = false)
    }

    private fun effectsFor(cat: Category) = Effect.entries.filter { it.category == cat }

    private fun distortionStrength() = 1.05f

    private fun scanDuration() = 5.0f

    /** Seconds each filter stays active before Auto-Cycle advances to the next silly trick. */
    fun autoInterval(): Float = 8.0f

    /** Switches to [effect], resetting scan/freeze/auto timers and awarding discovery points for new tricks. */
    fun selectEffect(effect: Effect, playSound: Boolean = true) {
        activeEffect = effect
        manualFreeze = false
        manualFreezeTimer = 0f
        autoTimer = 0f
        if (effect.category == Category.TIME_WARP) {
            startScan()
        } else {
            scanProgress = 0f
            prevScanProgress = 0f
            scanState = ScanState.SCANNING
        }
        if (effect == Effect.GHOST_TRAIL) {
            frame.input.cameraImage?.let { seedBufferFrom(it) }
        }
        if (phase == Phase.PLAYING && triedEffects.add(effect)) {
            score += 25
            recordBest()
        }
        if (playSound) frame.sound.play(Sfx.BOING, 0.55f)
    }

    /** Cycles to the previous or next effect within the active category (or wraps around). */
    fun stepEffect(delta: Int) {
        val list = effectsFor(activeEffect.category)
        val idx = list.indexOf(activeEffect).coerceAtLeast(0)
        val next = list[(idx + delta + list.size) % list.size]
        selectEffect(next)
    }

    /** Cycles through all 27 effects across all categories when in [AutoMode.ALL_MIX]. */
    private fun stepAutoEffect() {
        if (autoMode == AutoMode.ALL_MIX) {
            val all = Effect.entries
            val next = all[(all.indexOf(activeEffect) + 1) % all.size]
            settings.of(id).mode = next.category.id
            selectEffect(next)
        } else {
            stepEffect(1)
        }
    }

    /** Cycles Auto-Cycle mode: Auto: ON (Category) -> Auto: Mix (All 27) -> Auto: OFF. */
    fun toggleAutoMode() {
        val modes = AutoMode.entries
        autoMode = modes[(autoMode.ordinal + 1) % modes.size]
        settings.of(id).option = autoMode.id
        settings.onGameChanged?.invoke(id)
        autoTimer = 0f
        frame.sound.play(Sfx.CLICK, 0.75f)
        val sub = when (autoMode) {
            AutoMode.CATEGORY -> "Cycling ${activeEffect.category.label} every ${autoInterval().toInt()}s"
            AutoMode.ALL_MIX -> "Mixing all 27 tricks every ${autoInterval().toInt()}s!"
            AutoMode.OFF -> "Manual mode — pick tricks anytime"
        }
        banner(autoMode.label, sub, 0.45f, 1f, 0.8f, 1.3f)
    }

    /** Switches to the next category (Mirrors -> Time Warp -> Emoji Faces -> Wild Lenses). */
    fun cycleCategory() {
        val cats = Category.entries
        val nextCat = cats[(activeEffect.category.ordinal + 1) % cats.size]
        settings.of(id).mode = nextCat.id
        settings.onGameChanged?.invoke(id)
        selectEffect(effectsFor(nextCat).first())
    }

    /** Picks a random effect across all 27 silly tricks. */
    fun pickRandomEffect() {
        val others = Effect.entries.filter { it != activeEffect }
        val pick = others[rng.nextInt(others.size)]
        settings.of(id).mode = pick.category.id
        selectEffect(pick)
    }

    /** Starts (or restarts) a Time-Warp freeze-frame laser sweep from 0% to 100%. */
    fun startScan() {
        scanState = ScanState.SCANNING
        scanProgress = 0f
        prevScanProgress = 0f
        scanHoldTimer = 0f
        frame.input.cameraImage?.let { seedBufferFrom(it) }
    }

    /** Freezes or unfreezes a manual Polaroid snapshot in Mirrors, Emoji Faces, or Wild Lenses. */
    fun toggleManualFreeze() {
        if (activeEffect.category == Category.TIME_WARP) {
            frame.sound.play(Sfx.CLICK, 0.7f)
            startScan()
            return
        }
        if (manualFreeze) {
            manualFreeze = false
            manualFreezeTimer = 0f
            frame.sound.play(Sfx.CLICK, 0.6f)
        } else {
            frame.input.cameraImage?.let { seedBufferFrom(it) }
            manualFreeze = true
            manualFreezeTimer = FREEZE_HOLD_SECONDS
            frozenFaceUvX = faceUvX
            frozenFaceUvY = faceUvY
            frozenFaceRadius = faceRadius
            frozenFaceTilt = faceTilt
            frozenHasFace = hasFace
            celebrateSnap("SNAP!")
        }
    }

    private fun celebrateSnap(title: String) {
        snapsTaken++
        flash = 0.9f
        frame.sound.play(Sfx.SHUTTER, 0.85f)
        confetti(aspect / 2f, 0.56f, 45)
        addScore(100, aspect / 2f, 0.65f, 1f, 0.92f, 0.35f)
        recordBest()
        banner(title, activeEffect.title, 0.45f, 1f, 0.85f, 1.3f)
    }

    // --- Button layout boxes (screen units: x in 0..aspect, y in 0..1) --------------------------

    fun prevBox() = floatArrayOf(0.025f, 0.43f, 0.21f, 0.57f)
    fun nextBox() = floatArrayOf(aspect - 0.21f, 0.43f, aspect - 0.025f, 0.57f)
    fun actionBox() = floatArrayOf(aspect / 2f - 0.41f, 0.022f, aspect / 2f - 0.155f, 0.112f)
    fun autoBox() = floatArrayOf(aspect / 2f - 0.135f, 0.022f, aspect / 2f + 0.135f, 0.112f)
    fun shuffleBox() = floatArrayOf(aspect / 2f + 0.155f, 0.022f, aspect / 2f + 0.41f, 0.112f)
    fun categoryBox() = floatArrayOf(aspect - 0.34f, 0.875f, aspect - 0.025f, 0.965f)
    fun playHomeBox() = floatArrayOf(0.03f, 0.875f, 0.23f, 0.965f)

    // --- Frame updates --------------------------------------------------------------------------

    override fun updateAlways(dt: Float) {
        flash = (flash - dt * 2.6f).coerceAtLeast(0f)
        stickerCooldown = (stickerCooldown - dt).coerceAtLeast(0f)

        // Sync live camera texture aspect and track the player's face in cover-fit screen UVs.
        val img = frame.input.cameraImage
        if (img != null && img.width > 0 && img.height > 0) {
            imgAspect = img.width.toFloat() / img.height.toFloat()
        } else {
            frame.input.pose?.let { imgAspect = it.imageAspect }
        }
        updateFaceTracking(dt)
        updateStickers(dt)

        // On the title screen, gently preview the chosen category's effects behind the card.
        if (phase == Phase.ATTRACT) {
            val catEffects = effectsFor(category)
            if (activeEffect.category != category) {
                activeEffect = catEffects.first()
                previewClock = 0f
            } else if (category == Category.MIRRORS || category == Category.WILD) {
                previewClock += dt
                if (previewClock > 4.0f) {
                    previewClock = 0f
                    val i = (catEffects.indexOf(activeEffect) + 1) % catEffects.size
                    activeEffect = catEffects[i]
                }
            }
        }
    }

    private var lastObservedModeId = ""

    override fun updatePlaying(dt: Float) {
        // Apply live Category or Auto-Cycle changes made in the Settings drawer.
        val desiredAuto = configuredAutoMode
        if (desiredAuto != autoMode) {
            autoMode = desiredAuto
            autoTimer = 0f
        }
        val modeId = selectedModeId
        if (modeId != lastObservedModeId) {
            lastObservedModeId = modeId
            if (category != activeEffect.category) {
                selectEffect(effectsFor(category).first(), playSound = false)
            }
        }
        val img = frame.input.cameraImage

        // 1. Update Time-Warp Scan sweep, Ghost Trail echo, or Manual Freeze timer.
        when {
            activeEffect.category == Category.TIME_WARP -> {
                if (scanState == ScanState.SCANNING) {
                    prevScanProgress = scanProgress
                    scanProgress = (scanProgress + dt / scanDuration()).coerceAtMost(1f)
                    if (img != null) {
                        sweepScanBuffer(img, activeEffect.scanMode, prevScanProgress, scanProgress)
                    }
                    if (scanProgress >= 1f) {
                        scanState = ScanState.FROZEN
                        scanHoldTimer = SCAN_HOLD_SECONDS
                        celebrateSnap("FROZEN!")
                    }
                } else {
                    scanHoldTimer -= dt
                    if (scanHoldTimer <= 0f) {
                        if (autoMode != AutoMode.OFF) stepAutoEffect() else startScan()
                    }
                }
            }
            activeEffect == Effect.GHOST_TRAIL && !manualFreeze -> {
                if (img != null && img.timestampNanos != liveImageNanos) {
                    blendGhostBuffer(img)
                }
            }
            manualFreeze -> {
                manualFreezeTimer -= dt
                if (manualFreezeTimer <= 0f) manualFreeze = false
            }
        }

        // 2. Hands-free Auto-Cycle timer (pauses cleanly during manual freeze or Time-Warp scans).
        if (autoMode != AutoMode.OFF && activeEffect.category != Category.TIME_WARP && !manualFreeze) {
            autoTimer += dt
            if (autoTimer >= autoInterval()) {
                stepAutoEffect()
            }
        }

        // 3. Spawn playful stickers when waving hands in Emoji Faces mode.
        if (activeEffect.category == Category.EMOJI && !manualFreeze) {
            checkHandWaveStickers()
        }

        // 4. Hands-free + tap play controls (disabled while holding X-arms exit gesture).
        val allowHover = exitProgress < 0.05f
        fun checkBtn(box: FloatArray, btn: HoverButton): Boolean {
            val inside = allowHover && cursorIn(box[0], box[1], box[2], box[3])
            val tapped = tappedIn(box[0], box[1], box[2], box[3])
            val fired = btn.update(inside, tapped, dt)
            if (inside) cursorProgress = maxOf(cursorProgress, btn.progress)
            return fired
        }

        if (checkBtn(playHomeBox(), playHomeBtn)) {
            frame.sound.play(Sfx.CLICK)
            wantsHome = true
            return
        }
        if (checkBtn(prevBox(), prevBtn)) stepEffect(-1)
        if (checkBtn(nextBox(), nextBtn)) stepEffect(1)
        if (checkBtn(categoryBox(), categoryBtn)) cycleCategory()
        if (checkBtn(actionBox(), actionBtn)) toggleManualFreeze()
        if (checkBtn(autoBox(), autoBtn)) toggleAutoMode()
        if (checkBtn(shuffleBox(), shuffleBtn)) pickRandomEffect()
    }

    /** Maps normalized camera image coordinates (0..1, bottom-to-top) to cover-fit screen UV (0..1). */
    private fun imgToScreenUvX(ix: Float): Float =
        if (aspect > imgAspect) ix else (ix - 0.5f) * (imgAspect / aspect) + 0.5f

    private fun imgToScreenUvY(iy: Float): Float =
        if (aspect > imgAspect) (iy - 0.5f) * (aspect / imgAspect) + 0.5f else iy

    private fun updateFaceTracking(dt: Float) {
        val pose = frame.input.pose
        if (pose != null && pose.visible(Joint.NOSE)) {
            val nx = imgToScreenUvX(pose.x(Joint.NOSE)).coerceIn(0.05f, 0.95f)
            val ny = imgToScreenUvY(pose.y(Joint.NOSE)).coerceIn(0.08f, 0.95f)
            var estRadius = 0.14f
            var tilt = 0f
            if (pose.visible(Joint.LEFT_SHOULDER) && pose.visible(Joint.RIGHT_SHOULDER)) {
                val lsx = imgToScreenUvX(pose.x(Joint.LEFT_SHOULDER)) * aspect
                val lsy = imgToScreenUvY(pose.y(Joint.LEFT_SHOULDER))
                val rsx = imgToScreenUvX(pose.x(Joint.RIGHT_SHOULDER)) * aspect
                val rsy = imgToScreenUvY(pose.y(Joint.RIGHT_SHOULDER))
                val shDist = hypot(rsx - lsx, rsy - lsy)
                estRadius = (shDist * 0.44f).coerceIn(0.085f, 0.27f)
                // Keep head tilt subtle and natural even if mirrored.
                val dx = if (rsx >= lsx) rsx - lsx else lsx - rsx
                val dy = if (rsx >= lsx) rsy - lsy else lsy - rsy
                tilt = atan2(dy, dx.coerceAtLeast(0.01f)).coerceIn(-0.45f, 0.45f)
            }
            val k = if (hasFace) approach(18f, dt) else 1f
            faceUvX += (nx - faceUvX) * k
            faceUvY += (ny - faceUvY) * k
            faceRadius += (estRadius - faceRadius) * approach(12f, dt)
            faceTilt += (tilt - faceTilt) * approach(12f, dt)
            hasFace = true
        } else {
            hasFace = false
        }
    }

    private fun checkHandWaveStickers() {
        val pose = frame.input.pose ?: return
        if (stickerCooldown > 0f) return
        fun check(j: Joint, prevX: Float): Float {
            if (!pose.visible(j)) return Float.NaN
            val sx = imgToScreenUvX(pose.x(j)) * aspect
            val sy = imgToScreenUvY(pose.y(j))
            if (!prevX.isNaN() && abs(sx - prevX) > 0.025f && sy > 0.35f) {
                spawnStickers(sx, sy, 2)
                stickerCooldown = 0.18f
            }
            return sx
        }
        lastLHandX = check(Joint.LEFT_WRIST, lastLHandX)
        lastRHandX = check(Joint.RIGHT_WRIST, lastRHandX)
    }

    private fun spawnStickers(x: Float, y: Float, count: Int) {
        val kind = when (activeEffect) {
            Effect.EMOJI_HEART -> 1
            Effect.EMOJI_LAUGH -> 2
            else -> 0
        }
        repeat(count) {
            val c = STICKER_COLORS[rng.nextInt(STICKER_COLORS.size)]
            stickers += Sticker(
                x + (rng.nextFloat() - 0.5f) * 0.08f,
                y + (rng.nextFloat() - 0.5f) * 0.05f,
                (rng.nextFloat() - 0.5f) * 0.14f,
                0.18f + rng.nextFloat() * 0.14f,
                0f, kind, c[0], c[1], c[2],
            )
        }
    }

    private fun updateStickers(dt: Float) {
        for (s in stickers) {
            s.age += dt
            s.x += s.vx * dt
            s.y += s.vy * dt
        }
        stickers.removeAll { it.age > 1.3f }
    }

    // --- CPU Freeze-Frame Scan & Ghost Trail buffer management ----------------------------------

    private fun ensureBuffer(w: Int, h: Int): ByteArray {
        val needed = w * h * 4
        var buf = scanBuffer
        if (buf == null || buf.size != needed || scanW != w || scanH != h) {
            buf = ByteArray(needed)
            scanBuffer = buf
            scanW = w
            scanH = h
        }
        return buf
    }

    private fun seedBufferFrom(img: CameraImage) {
        val buf = ensureBuffer(img.width, img.height)
        System.arraycopy(img.rgba, 0, buf, 0, minOf(buf.size, img.rgba.size))
        scanDirty = true
    }

    /**
     * Copies live camera pixels into [scanBuffer] for every pixel whose Time-Warp scan coordinate
     * falls inside `[fromProgress - margin, toProgress]`, creating a crisp edge-to-edge freeze!
     */
    internal fun sweepScanBuffer(img: CameraImage, scanMode: Int, fromProgress: Float, toProgress: Float) {
        val w = img.width
        val h = img.height
        if (w <= 0 || h <= 0) return
        val buf = ensureBuffer(w, h)
        val src = img.rgba
        if (src.size < w * h * 4) return

        // Precompute cover-fit inverse coefficients (image UV -> screen UV).
        val wideScreen = aspect > imgAspect
        val scaleX = if (wideScreen) 1f else imgAspect / aspect
        val scaleY = if (wideScreen) aspect / imgAspect else 1f
        val maxRadial = 0.5f * sqrt(aspect * aspect + 1f)
        val low = (fromProgress - 0.014f).coerceAtLeast(-0.02f)
        val high = if (toProgress >= 0.999f) 1.05f else toProgress

        var copied = false
        for (oy in 0 until h) {
            val iy = 1f - (oy + 0.5f) / h
            val svy = (iy - 0.5f) * scaleY + 0.5f
            val rowOff = oy * w * 4
            for (ox in 0 until w) {
                val ix = (ox + 0.5f) / w
                val svx = (ix - 0.5f) * scaleX + 0.5f
                val sc = when (scanMode) {
                    1 -> svx
                    2 -> 1f - svy
                    3 -> (svx + (1f - svy)) * 0.5f
                    4 -> ((1f - svx) + (1f - svy)) * 0.5f
                    5 -> {
                        val dx = (svx - 0.5f) * aspect
                        val dy = svy - 0.5f
                        sqrt(dx * dx + dy * dy) / maxRadial
                    }
                    else -> 0f
                }
                if (sc in low..high) {
                    val o = rowOff + ox * 4
                    buf[o] = src[o]
                    buf[o + 1] = src[o + 1]
                    buf[o + 2] = src[o + 2]
                    buf[o + 3] = src[o + 3]
                    copied = true
                }
            }
        }
        if (copied) scanDirty = true
    }

    /** Exponential decay blend into [scanBuffer] for silky rainbow Ghost Trails. */
    private fun blendGhostBuffer(img: CameraImage) {
        val w = img.width
        val h = img.height
        if (w <= 0 || h <= 0) return
        val firstInit = scanBuffer == null || scanW != w || scanH != h
        val buf = ensureBuffer(w, h)
        val src = img.rgba
        if (firstInit) {
            System.arraycopy(src, 0, buf, 0, minOf(buf.size, src.size))
        } else {
            val n = minOf(buf.size, src.size)
            var i = 0
            while (i < n) {
                val oldR = buf[i].toInt() and 0xFF
                val oldG = buf[i + 1].toInt() and 0xFF
                val oldB = buf[i + 2].toInt() and 0xFF
                val newR = src[i].toInt() and 0xFF
                val newG = src[i + 1].toInt() and 0xFF
                val newB = src[i + 2].toInt() and 0xFF
                // Retain ~83% of previous frame so fast movements paint long dreamy trails.
                buf[i] = ((oldR * 5 + newR) / 6).toByte()
                buf[i + 1] = ((oldG * 5 + newG) / 6).toByte()
                buf[i + 2] = ((oldB * 5 + newB) / 6).toByte()
                buf[i + 3] = -1
                i += 4
            }
        }
        scanDirty = true
    }

    // --- Drawing --------------------------------------------------------------------------------

    override fun drawBackground() {
        val img = frame.input.cameraImage
        if (img != null && img.timestampNanos != liveImageNanos) {
            liveImageNanos = img.timestampNanos
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, liveTexture)
            GLES30.glTexImage2DRgba(img.width, img.height, img.rgba)
        }
        val buf = scanBuffer
        if (scanDirty && buf != null && scanW > 0 && scanH > 0) {
            scanDirty = false
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + 1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, scanTexture)
            GLES30.glTexImage2DRgba(scanW, scanH, buf)
        }

        val eff = activeEffect
        val shaderScanMode = when {
            phase != Phase.PLAYING -> 0
            eff.category == Category.TIME_WARP && buf != null -> eff.scanMode
            eff.category == Category.TIME_WARP -> eff.scanMode
            manualFreeze && buf != null -> 6
            eff == Effect.GHOST_TRAIL && buf != null -> 7
            else -> 0
        }

        mirrorShader.use()
        mirrorShader.texture("uTex", 0, liveTexture)
        mirrorShader.texture("uScanTex", 1, if (buf != null) scanTexture else liveTexture)
        mirrorShader.set1f("uAspect", aspect)
        mirrorShader.set1f("uImgAspect", imgAspect)
        mirrorShader.set1f("uTime", frame.time)
        mirrorShader.set1f("uHasImage", if (img != null && liveImageNanos >= 0) 1f else 0f)
        mirrorShader.set1f("uEffect", eff.shaderId.toFloat())
        mirrorShader.set1f("uStrength", distortionStrength())
        val fx = if (manualFreeze) frozenFaceUvX else faceUvX
        val fy = if (manualFreeze) frozenFaceUvY else faceUvY
        val fr = if (manualFreeze) frozenFaceRadius else faceRadius
        val fh = if (manualFreeze) frozenHasFace else hasFace
        mirrorShader.set4f("uFace", fx, fy, fr * 1.45f, if (fh) 1f else 0f)
        mirrorShader.set1f("uScanMode", shaderScanMode.toFloat())
        mirrorShader.set1f("uScanProgress", if (eff.category == Category.TIME_WARP && phase == Phase.PLAYING) scanProgress else 0f)
        mirrorShader.set1f("uFlash", flash)
        gl.drawFullscreen()
    }

    override fun drawWorld() {
        // Draw live tracked Emoji Face mask over the player's face (also visible as preview on Attract!).
        if (activeEffect.category == Category.EMOJI) {
            val showFace = if (manualFreeze) frozenHasFace else hasFace
            val fx = (if (manualFreeze) frozenFaceUvX else faceUvX) * aspect
            val fy = if (manualFreeze) frozenFaceUvY else faceUvY
            val fr = if (manualFreeze) frozenFaceRadius else faceRadius
            val tilt = if (manualFreeze) frozenFaceTilt else faceTilt
            if (showFace) {
                drawEmojiFace(activeEffect, fx, fy, fr * 1.25f, tilt)
            } else if (phase == Phase.PLAYING) {
                // No pose detected yet — draw a playful bouncing preview emoji in the center.
                val bob = sin(frame.time * 3f) * 0.02f
                drawEmojiFace(activeEffect, aspect * 0.5f, 0.56f + bob, 0.16f, sin(frame.time * 2f) * 0.08f)
            }
        }

        // Floating stickers tossed by waving hands!
        for (s in stickers) {
            val a = (1f - s.age / 1.3f).coerceIn(0f, 1f)
            val sz = 0.026f * (0.8f + 0.4f * sin(s.age * 8f))
            when (s.kind) {
                1 -> shape(Shapes.HEART, s.x, s.y, sz, 1f, 0.25f, 0.45f, a)
                2 -> shape(Shapes.DISC, s.x, s.y, sz * 0.9f, 1f, 0.88f, 0.25f, a)
                else -> shape(Shapes.STAR, s.x, s.y, sz, s.r, s.g, s.b, a, angle = s.age * 3f)
            }
        }

        // Playful floating stars along the ceiling in Upside-Down World!
        if (phase == Phase.PLAYING && activeEffect == Effect.UPSIDE_DOWN) {
            for (k in 0..4) {
                val sx = aspect * (0.14f + k * 0.18f) + sin(frame.time * 1.5f + k) * 0.03f
                val sy = 0.2f + (k % 2) * 0.05f + cos(frame.time * 2f + k) * 0.015f
                shape(Shapes.STAR, sx, sy, 0.022f, 1f, 0.92f, 0.35f, 0.85f, angle = frame.time + k)
            }
        }
    }

    /** Custom HUD during Silly Mirrors gameplay: clean translucent edge buttons and bottom effect banner so faces stay 100% clear. */
    override fun drawHud() {
        if (phase != Phase.PLAYING) return
        val cx = aspect / 2f

        // Top-left Home button.
        drawControlPill(playHomeBox(), "Home", playHomeBtn.progress, 0.08f, 0.12f, 0.22f, 0.035f)

        // Top-right Category switcher pill.
        drawControlPill(categoryBox(), "Mode: ${activeEffect.category.label}", categoryBtn.progress, 0.36f, 0.18f, 0.58f, 0.029f)

        // Left & Right Prev / Next trick pills.
        drawControlPill(prevBox(), "< Prev", prevBtn.progress, 0.12f, 0.22f, 0.42f, 0.036f)
        drawControlPill(nextBox(), "Next >", nextBtn.progress, 0.12f, 0.22f, 0.42f, 0.036f)

        // Bottom-center Active Effect Title & Tip pill (auto-sized, sits above Freeze/Auto/Random so top face/crown area is unobstructed).
        val list = effectsFor(activeEffect.category)
        val idx = list.indexOf(activeEffect) + 1
        val titleStr = if (autoMode == AutoMode.ALL_MIX) {
            val allIdx = Effect.entries.indexOf(activeEffect) + 1
            "${activeEffect.title}  ($allIdx/${Effect.entries.size})"
        } else {
            "${activeEffect.title}  ($idx/${list.size})"
        }
        val autoActive = autoMode != AutoMode.OFF && activeEffect.category != Category.TIME_WARP && !manualFreeze
        val secsLeft = ((autoInterval() - autoTimer).coerceAtLeast(0f).toInt() + 1)
        val sub = when {
            activeEffect.category == Category.TIME_WARP && scanState == ScanState.SCANNING ->
                "Scanning ${(scanProgress * 100).toInt()}% · ${activeEffect.tip}"
            activeEffect.category == Category.TIME_WARP && scanState == ScanState.FROZEN ->
                if (autoMode != AutoMode.OFF) "FROZEN! Next trick in ${scanHoldTimer.toInt() + 1}s..."
                else "FROZEN! Next scan in ${scanHoldTimer.toInt() + 1}s..."
            manualFreeze -> "SNAPSHOT FROZEN! Hover Live! to unfreeze"
            autoActive -> "Next in ${secsLeft}s · ${activeEffect.tip}"
            else -> activeEffect.tip
        }
        val titleH = 0.038f
        val subH = 0.025f
        val pillW = (maxOf(labelWidth(titleStr, titleH), labelWidth(sub, subH)) + 0.1f).coerceIn(0.64f, aspect - 0.16f)
        panel(cx, 0.178f, pillW, 0.10f, 0.024f, 0.06f, 0.08f, 0.16f, 0.80f, rim = 0.84f)
        label(titleStr, cx, 0.200f, titleH, 1f, 0.92f, 0.35f)
        label(sub, cx, 0.158f, subH, 0.88f, 0.95f, 1f)
        // Smooth glowing Auto-Cycle countdown strip inside the bottom edge of the title pill!
        if (autoActive) {
            val frac = (autoTimer / autoInterval()).coerceIn(0f, 1f)
            val barW = pillW - 0.08f
            val bx0 = cx - barW * 0.5f
            val by = 0.135f
            capsule(bx0, by, bx0 + barW, by, 0.003f, 0.5f, 0.6f, 0.8f, 0.25f)
            val (cr, cg, cb) = if (autoMode == AutoMode.ALL_MIX) Triple(0.85f, 0.45f, 1f) else Triple(0.32f, 0.96f, 0.68f)
            if (frac > 0.01f) capsule(bx0, by, bx0 + barW * frac, by, 0.0038f, cr, cg, cb, 0.95f)
        }

        // Bottom-center Freeze / Scan Again + Auto-Cycle + Random Shuffle pills.
        val actText = when {
            activeEffect.category == Category.TIME_WARP -> "Scan Again"
            manualFreeze -> "Live!"
            else -> "Freeze!"
        }
        val (ar, ag, ab) = when {
            activeEffect.category == Category.TIME_WARP -> Triple(0.12f, 0.52f, 0.65f)
            manualFreeze -> Triple(0.2f, 0.62f, 0.35f)
            else -> Triple(0.72f, 0.22f, 0.45f)
        }
        val (aur, aug, aub) = when (autoMode) {
            AutoMode.CATEGORY -> Triple(0.14f, 0.54f, 0.36f)
            AutoMode.ALL_MIX -> Triple(0.48f, 0.22f, 0.68f)
            AutoMode.OFF -> Triple(0.14f, 0.18f, 0.30f)
        }
        drawControlPill(actionBox(), actText, actionBtn.progress, ar, ag, ab, 0.031f)
        drawControlPill(autoBox(), autoMode.label, autoBtn.progress, aur, aug, aub, 0.031f)
        drawControlPill(shuffleBox(), "Random!", shuffleBtn.progress, 0.55f, 0.35f, 0.12f, 0.031f)
    }

    private fun drawControlPill(
        b: FloatArray, text: String, progress: Float,
        r: Float, g: Float, bl: Float, fontH: Float,
    ) {
        val px = (b[0] + b[2]) / 2f
        val py = (b[1] + b[3]) / 2f
        val pw = b[2] - b[0]
        val ph = b[3] - b[1]
        val hot = progress > 0f
        panel(px, py, pw, ph, 0.024f, r, g, bl, if (hot) 0.92f else 0.76f, rim = if (hot) 1f else 0.7f)
        label(text, px, py, fontH, 1f, 1f, 1f)
        if (hot) {
            capsule(b[0] + 0.018f, b[1] + 0.008f, b[0] + 0.018f + (pw - 0.036f) * progress, b[1] + 0.008f, 0.005f, 0.45f, 1f, 0.65f)
        }
    }

    // --- Live Face-Tracked Cartoon Emoji Masks --------------------------------------------------

    private fun drawEmojiFace(eff: Effect, cx: Float, cy: Float, r: Float, tilt: Float) {
        val c = cos(tilt)
        val s = sin(tilt)
        fun ox(dx: Float, dy: Float) = cx + (dx * c - dy * s) * r
        fun oy(dx: Float, dy: Float) = cy + (dx * s + dy * c) * r

        when (eff) {
            Effect.EMOJI_LAUGH -> {
                // Glossy golden emoji face with joyful squinted eyes, huge grin, and bouncing tears!
                shape(Shapes.DISC, cx, cy, r, 1f, 0.84f, 0.18f)
                shape(Shapes.RING, cx, cy, r, 0.92f, 0.62f, 0.08f, 0.8f, p1 = 0.06f)
                // Happy squinted >< eyes.
                for (side in listOf(-1f, 1f)) {
                    shape(Shapes.SMILE, ox(side * 0.36f, 0.16f), oy(side * 0.36f, 0.16f), r * 0.24f, 0.25f, 0.14f, 0.06f, p1 = 0.22f, p2 = -0.65f, angle = tilt)
                    // Bouncing blue laugh tears!
                    val tearBounce = abs(sin(frame.time * 6f + side)) * 0.08f
                    shape(Shapes.DISC, ox(side * 0.68f, -0.02f - tearBounce), oy(side * 0.68f, -0.02f - tearBounce), r * 0.19f, 0.24f, 0.76f, 1f)
                    shape(Shapes.DISC, ox(side * 0.62f, 0.05f - tearBounce), oy(side * 0.62f, 0.05f - tearBounce), r * 0.07f, 0.85f, 0.96f, 1f)
                }
                // Wide laughing mouth with white teeth and pink tongue.
                shape(Shapes.DOME, ox(0f, -0.14f), oy(0f, -0.14f), r * 0.56f, 0.38f, 0.08f, 0.1f, p1 = 0.88f, p2 = 0f, angle = tilt + PI.toFloat())
                shape(Shapes.ROUND_RECT, ox(0f, -0.18f), oy(0f, -0.18f), r * 0.44f, 1f, 1f, 1f, p1 = 0.18f, p2 = 0.1f, angle = tilt)
                shape(Shapes.DISC, ox(0f, -0.46f), oy(0f, -0.46f), r * 0.2f, 1f, 0.42f, 0.52f)
            }
            Effect.EMOJI_COOL -> {
                // Bright yellow cool face + oversized glossy sunglasses with moving glare!
                shape(Shapes.DISC, cx, cy, r, 1f, 0.85f, 0.2f)
                shape(Shapes.RING, cx, cy, r, 0.9f, 0.62f, 0.08f, 0.75f, p1 = 0.06f)
                // Sunglasses bridge & frames.
                capsule(ox(-0.88f, 0.2f), oy(-0.88f, 0.2f), ox(0.88f, 0.2f), oy(0.88f, 0.2f), r * 0.08f, 0.08f, 0.08f, 0.12f)
                for (side in listOf(-1f, 1f)) {
                    val lx = ox(side * 0.42f, 0.14f)
                    val ly = oy(side * 0.42f, 0.14f)
                    shape(Shapes.ROUND_RECT, lx, ly, r * 0.4f, 0.08f, 0.1f, 0.16f, p1 = 0.72f, p2 = 0.28f, p3 = 0.5f, angle = tilt)
                    // Animated shiny cyan glare stripe on lens.
                    val shimmer = sin(frame.time * 3.5f) * 0.08f
                    capsule(
                        ox(side * 0.42f - 0.16f + shimmer, 0.28f), oy(side * 0.42f - 0.16f + shimmer, 0.28f),
                        ox(side * 0.42f + 0.04f + shimmer, 0.04f), oy(side * 0.42f + 0.04f + shimmer, 0.04f),
                        r * 0.045f, 0.55f, 0.92f, 1f, 0.75f,
                    )
                }
                // Cool lopsided smirk.
                shape(Shapes.SMILE, ox(0.06f, -0.34f), oy(0.06f, -0.34f), r * 0.36f, 0.26f, 0.14f, 0.06f, p1 = 0.18f, p2 = 0.55f, angle = tilt + 0.12f)
            }
            Effect.EMOJI_HEART -> {
                // Big pulsing heart eyes!
                shape(Shapes.DISC, cx, cy, r, 1f, 0.85f, 0.22f)
                shape(Shapes.RING, cx, cy, r, 0.92f, 0.62f, 0.1f, 0.75f, p1 = 0.06f)
                val pulse = 1f + 0.14f * abs(sin(frame.time * 5.5f))
                for (side in listOf(-1f, 1f)) {
                    shape(Shapes.HEART, ox(side * 0.38f, 0.16f), oy(side * 0.38f, 0.16f), r * 0.36f * pulse, 0.96f, 0.16f, 0.32f, angle = tilt - side * 0.12f)
                    shape(Shapes.DISC, ox(side * 0.58f, -0.18f), oy(side * 0.58f, -0.18f), r * 0.16f, 1f, 0.48f, 0.56f, 0.45f)
                }
                shape(Shapes.SMILE, ox(0f, -0.32f), oy(0f, -0.32f), r * 0.44f, 0.38f, 0.1f, 0.12f, p1 = 0.2f, p2 = 0.72f, angle = tilt)
            }
            Effect.EMOJI_CLOWN -> {
                // Rainbow curly hair puffs on both sides!
                val puffs = listOf(
                    Triple(-0.92f, 0.35f, floatArrayOf(1f, 0.22f, 0.28f)),
                    Triple(-0.98f, 0.02f, floatArrayOf(1f, 0.65f, 0.12f)),
                    Triple(-0.82f, 0.64f, floatArrayOf(0.25f, 0.78f, 1f)),
                    Triple(0.92f, 0.35f, floatArrayOf(0.25f, 0.85f, 0.42f)),
                    Triple(0.98f, 0.02f, floatArrayOf(0.72f, 0.32f, 0.98f)),
                    Triple(0.82f, 0.64f, floatArrayOf(1f, 0.88f, 0.2f)),
                )
                for ((px, py, col) in puffs) {
                    shape(Shapes.DISC, ox(px, py), oy(px, py), r * 0.34f, col[0], col[1], col[2])
                }
                // White clown face, star cheeks, bright red squeaky nose, huge red smile!
                shape(Shapes.DISC, cx, cy, r * 0.96f, 0.98f, 0.97f, 0.95f)
                for (side in listOf(-1f, 1f)) {
                    shape(Shapes.DISC, ox(side * 0.34f, 0.24f), oy(side * 0.34f, 0.24f), r * 0.15f, 0.12f, 0.14f, 0.22f)
                    shape(Shapes.DISC, ox(side * 0.31f, 0.29f), oy(side * 0.31f, 0.29f), r * 0.05f, 1f, 1f, 1f)
                    shape(Shapes.STAR, ox(side * 0.56f, -0.06f), oy(side * 0.56f, -0.06f), r * 0.16f, 0.25f, 0.72f, 1f, angle = frame.time * 2f)
                }
                val honk = 1f + 0.1f * sin(frame.time * 7f)
                shape(Shapes.DISC, ox(0f, -0.02f), oy(0f, -0.02f), r * 0.25f * honk, 0.96f, 0.14f, 0.18f)
                shape(Shapes.DISC, ox(-0.07f, 0.06f), oy(-0.07f, 0.06f), r * 0.07f, 1f, 0.85f, 0.85f, 0.85f)
                shape(Shapes.SMILE, ox(0f, -0.4f), oy(0f, -0.4f), r * 0.52f, 0.95f, 0.14f, 0.2f, p1 = 0.22f, p2 = 0.72f, angle = tilt)
            }
            Effect.EMOJI_ALIEN -> {
                // Wiggly twin space antennas!
                val wig = sin(frame.time * 7f) * 0.12f
                for (side in listOf(-1f, 1f)) {
                    val tipX = side * 0.55f + wig * side
                    capsule(ox(side * 0.32f, 0.75f), oy(side * 0.32f, 0.75f), ox(tipX, 1.32f), oy(tipX, 1.32f), r * 0.05f, 0.35f, 0.92f, 0.32f)
                    shape(Shapes.GLOW, ox(tipX, 1.34f), oy(tipX, 1.34f), r * 0.26f, 0.45f, 1f, 0.55f, 0.65f)
                    shape(Shapes.DISC, ox(tipX, 1.34f), oy(tipX, 1.34f), r * 0.13f, 0.7f, 1f, 0.45f)
                }
                // Classic neon green pear-shaped alien head with giant slanted glossy eyes!
                shape(Shapes.DISC, ox(0f, 0.08f), oy(0f, 0.08f), r * 0.96f, 0.42f, 0.92f, 0.34f)
                shape(Shapes.DISC, ox(0f, -0.35f), oy(0f, -0.35f), r * 0.64f, 0.42f, 0.92f, 0.34f)
                for (side in listOf(-1f, 1f)) {
                    shape(Shapes.ROUND_RECT, ox(side * 0.38f, 0.12f), oy(side * 0.38f, 0.12f), r * 0.34f, 0.06f, 0.08f, 0.12f, p1 = 0.6f, p2 = 0.48f, angle = tilt - side * 0.45f)
                    shape(Shapes.DISC, ox(side * 0.32f, 0.2f), oy(side * 0.32f, 0.2f), r * 0.08f, 0.75f, 1f, 0.85f, 0.9f)
                }
                shape(Shapes.SMILE, ox(0f, -0.45f), oy(0f, -0.45f), r * 0.28f, 0.12f, 0.35f, 0.12f, p1 = 0.18f, p2 = 0.55f, angle = tilt)
            }
            Effect.EMOJI_ROBOT -> {
                // Blinking radio antenna on top!
                capsule(ox(0f, 0.88f), oy(0f, 0.88f), ox(0f, 1.32f), oy(0f, 1.32f), r * 0.055f, 0.65f, 0.72f, 0.82f)
                val blink = if (sin(frame.time * 8f) > 0f) 1f else 0.35f
                shape(Shapes.GLOW, ox(0f, 1.35f), oy(0f, 1.35f), r * 0.3f * blink, 1f, 0.25f, 0.25f, 0.75f)
                shape(Shapes.DISC, ox(0f, 1.35f), oy(0f, 1.35f), r * 0.12f, 1f, 0.28f, 0.25f)
                // Metallic boxy robot head + ear bolts.
                for (side in listOf(-1f, 1f)) {
                    shape(Shapes.ROUND_RECT, ox(side * 1.02f, 0.04f), oy(side * 1.02f, 0.04f), r * 0.18f, 0.95f, 0.75f, 0.2f, p1 = 1.4f, p2 = 0.2f, angle = tilt)
                }
                shape(Shapes.ROUND_RECT, cx, cy, r * 0.98f, 0.58f, 0.68f, 0.78f, p1 = 0.92f, p2 = 0.2f, p3 = 0.8f, angle = tilt)
                // Glowing cyan visor eyes.
                shape(Shapes.ROUND_RECT, ox(0f, 0.18f), oy(0f, 0.18f), r * 0.76f, 0.08f, 0.14f, 0.22f, p1 = 0.34f, p2 = 0.15f, angle = tilt)
                for (side in listOf(-1f, 1f)) {
                    shape(Shapes.GLOW, ox(side * 0.35f, 0.18f), oy(side * 0.35f, 0.18f), r * 0.28f, 0.2f, 0.95f, 1f, 0.65f)
                    shape(Shapes.DISC, ox(side * 0.35f, 0.18f), oy(side * 0.35f, 0.18f), r * 0.14f, 0.45f, 1f, 1f)
                }
                // LED speaker mouth grille.
                shape(Shapes.ROUND_RECT, ox(0f, -0.36f), oy(0f, -0.36f), r * 0.54f, 0.12f, 0.16f, 0.22f, p1 = 0.28f, p2 = 0.1f, angle = tilt)
                for (k in -2..2) {
                    val lit = abs(sin(frame.time * 6f + k))
                    shape(Shapes.ROUND_RECT, ox(k * 0.18f, -0.36f), oy(k * 0.18f, -0.36f), r * 0.06f, 0.3f, 0.95f, 0.55f, 0.5f + 0.5f * lit, p1 = 1.4f, p2 = 0.2f, angle = tilt)
                }
            }
            Effect.EMOJI_CROWN_CAT -> {
                // Leaves the player's REAL eyes & mouth visible while adding a Golden Crown, twitching Cat Ears, nose & whiskers!
                val twitch = sin(frame.time * 6f) * 0.06f
                // Twitching cat ears on top-left & top-right of head.
                for (side in listOf(-1f, 1f)) {
                    shape(Shapes.DOME, ox(side * 0.68f, 0.84f), oy(side * 0.68f, 0.84f), r * 0.36f, 0.22f, 0.18f, 0.28f, p1 = 1.25f, angle = tilt - side * (0.42f + twitch))
                    shape(Shapes.DOME, ox(side * 0.66f, 0.86f), oy(side * 0.66f, 0.86f), r * 0.22f, 1f, 0.55f, 0.72f, p1 = 1.15f, angle = tilt - side * (0.42f + twitch))
                }
                // Golden royal crown centered between the cat ears!
                shape(Shapes.ROUND_RECT, ox(0f, 1.02f), oy(0f, 1.02f), r * 0.48f, 1f, 0.82f, 0.18f, p1 = 0.34f, p2 = 0.1f, p3 = 0.7f, angle = tilt)
                for (k in -1..1) {
                    shape(Shapes.STAR, ox(k * 0.32f, 1.24f), oy(k * 0.32f, 1.24f), r * (if (k == 0) 0.22f else 0.17f), 1f, 0.88f, 0.22f, angle = tilt)
                }
                shape(Shapes.DISC, ox(0f, 1.02f), oy(0f, 1.02f), r * 0.09f, 0.95f, 0.18f, 0.38f)
                shape(Shapes.DISC, ox(-0.28f, 1.02f), oy(-0.28f, 1.02f), r * 0.07f, 0.22f, 0.85f, 1f)
                shape(Shapes.DISC, ox(0.28f, 1.02f), oy(0.28f, 1.02f), r * 0.07f, 0.22f, 0.85f, 1f)
                // Cute pink kitty nose & 6 whiskers!
                shape(Shapes.HEART, ox(0f, -0.02f), oy(0f, -0.02f), r * 0.16f, 1f, 0.45f, 0.68f, angle = tilt + PI.toFloat())
                for (side in listOf(-1f, 1f)) {
                    for (w in -1..1) {
                        capsule(
                            ox(side * 0.28f, -0.06f + w * 0.08f), oy(side * 0.28f, -0.06f + w * 0.08f),
                            ox(side * 0.88f, -0.04f + w * 0.18f), oy(side * 0.88f, -0.04f + w * 0.18f),
                            r * 0.028f, 1f, 0.96f, 0.98f, 0.92f,
                        )
                    }
                }
            }
            else -> Unit
        }
    }

    companion object {
        const val BTN_HOLD = 0.65f
        const val SCAN_HOLD_SECONDS = 4.0f
        const val FREEZE_HOLD_SECONDS = 4.0f
        private val STICKER_COLORS = arrayOf(
            floatArrayOf(1f, 0.45f, 0.85f),
            floatArrayOf(0.35f, 0.95f, 1f),
            floatArrayOf(1f, 0.9f, 0.3f),
            floatArrayOf(0.45f, 1f, 0.55f),
        )
    }
}
