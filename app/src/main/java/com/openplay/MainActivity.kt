package com.openplay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Display
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.openplay.audio.AudioBeatDetector
import com.openplay.audio.SoundEngine
import com.openplay.databinding.ActivityMainBinding
import com.openplay.engine.Difficulty
import com.openplay.engine.GameEngine
import com.openplay.engine.GameRenderer
import com.openplay.engine.GameSettings
import com.openplay.engine.TouchInput
import com.openplay.ui.CastController
import com.openplay.ui.TvPresentation
import com.openplay.util.Prefs
import com.openplay.vision.CameraController
import com.openplay.vision.PosePipeline
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Wires the app together: the game renderer, camera + ML Kit pose, sound, the TV output and the
 * settings panel (the gear in the corner). Runs full-screen, landscape, screen always on.
 *
 * Two ways onto the TV: mirror the whole phone screen (Screen Cast / Smart View), or connect the
 * TV as a second display (HDMI / USB-C, or a wireless display Android presents to), in which case
 * the game plays on the TV and the phone becomes the remote.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var renderer: GameRenderer
    private lateinit var camera: CameraController
    private lateinit var cast: CastController
    private val sound = SoundEngine()
    private val beatDetector = AudioBeatDetector()
    private val settings = GameSettings()
    private val touches = TouchInput()
    private val poses = PosePipeline()
    private var presentation: TvPresentation? = null
    /** False after the player stops showing on a TV, so the same display isn't grabbed again. */
    private var autoPresent = true
    private var cameraRunning = false
    private var customPlayer: MediaPlayer? = null
    private var wantCustomMusic = false
    private var assetPlayer: MediaPlayer? = null
    private var currentAssetPath: String? = null
    private var wantAssetMusicPath: String? = null
    private var askedAudioPermission = false
    private var activityResumed = false

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else {
            toast(getString(R.string.permission_camera_denied))
            showHint(getString(R.string.no_camera_hint), 8000)
        }
    }

    private val audioPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) syncBeatListener()
    }

    private val pickSongLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Some document providers only grant temporary access; still playable for this session.
        }
        val name = queryDisplayName(uri) ?: "Custom Song"
        releaseCustomMusic()
        prefs.customSongUri = uri.toString()
        prefs.customSongName = name
        settings.customSongName = name
        settings.of("dance").mode = "custom"
        prefs.saveGame(settings, "dance")
        updateCustomSongUi()
        toast(getString(R.string.song_current, name))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        configureWindow()

        prefs = Prefs(this)
        val engine = GameEngine(sound, poses, touches, settings, prefs, poses, audioBeat = beatDetector)
        prefs.load(settings, engine.games.map { it.id })
        settings.hasBundledMusic = true
        settings.onGameChanged = { id -> prefs.saveGame(settings, id) }
        settings.onMusicTrack = { assetPath, playing ->
            runOnUiThread {
                wantAssetMusicPath = if (playing) assetPath else null
                syncAssetMusic()
            }
        }
        settings.onDancePlayback = { playing, customMode ->
            runOnUiThread {
                wantCustomMusic = playing && customMode
                syncCustomMusic()
                syncBeatListener()
            }
        }
        settings.onCameraModeChanged = { highRes -> poses.highRes = highRes }
        poses.mirror = prefs.mirror
        poses.thumbnails = settings.showCameraWindow
        sound.enabled = prefs.sound

        renderer = GameRenderer(applicationContext, engine)
        binding.glView.start(renderer, touches)
        camera = CameraController(this, this)

        cast = CastController(this) { display -> onTvDisplayChanged(display) }
        binding.tvPad.setOnTouchListener { v, ev ->
            presentation?.forwardTouch(ev, v.width, v.height)
            true
        }
        bindControls()
        // Back goes to the home screen first, then leaves the app.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    binding.controlPanel.visibility == View.VISIBLE -> togglePanel()
                    !engine.atHome -> engine.requestHome()
                    else -> finish()
                }
            }
        })

        if (prefs.firstRun) {
            prefs.firstRun = false
            showHint(getString(R.string.first_run_hint), 7000)
        }
        ensureCameraThenStart()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    if (binding.controlPanel.visibility == View.VISIBLE) updateStatus()
                    delay(500)
                }
            }
        }
    }

    // --- Window -----------------------------------------------------------------------------

    private fun configureWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        cast.start()
    }

    override fun onStop() {
        cast.stop()
        stopPresenting()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        hideSystemBars()
        presentation?.onResume() ?: binding.glView.onResume()
        sound.start()
        syncAssetMusic()
        syncCustomMusic()
        syncBeatListener()
    }

    override fun onPause() {
        activityResumed = false
        syncAssetMusic()
        syncCustomMusic()
        syncBeatListener()
        presentation?.onPause() ?: binding.glView.onPause()
        sound.stop()
        super.onPause()
    }

    override fun onDestroy() {
        beatDetector.stop()
        releaseAssetMusic()
        releaseCustomMusic()
        poses.close()
        camera.shutdown()
        super.onDestroy()
    }

    // --- Camera -----------------------------------------------------------------------------

    private fun ensureCameraThenStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        poses.start(lifecycleScope)
        lifecycleScope.launch {
            cameraRunning = try {
                camera.start(poses, prefs.frontCamera, prefs.wideLens)
            } catch (t: Throwable) {
                false
            }
            if (!cameraRunning) showHint(getString(R.string.no_camera_hint), 8000)
        }
    }

    private fun restartCamera() {
        if (!cameraRunning) return
        camera.stop()
        poses.stop()
        startCamera()
    }

    // --- Controls ---------------------------------------------------------------------------

    private fun bindControls() = with(binding) {
        menuButton.setOnClickListener { togglePanel() }
        closeButton.setOnClickListener { togglePanel() }
        backHomeButton.setOnClickListener {
            renderer.engine.requestHome()
            togglePanel()
        }
        castButton.setOnClickListener { onCastClicked() }
        versionText.text = getString(R.string.version_label, BuildConfig.VERSION_NAME)

        // Game settings: when opened from Home, pick any game to configure; when opened inside a game,
        // focus directly on that game's relevant options.
        for (g in renderer.engine.games) {
            val chip = (layoutInflater.inflate(R.layout.item_game_chip, gameGroup, false) as com.google.android.material.chip.Chip).apply {
                id = View.generateViewId()
                text = g.title
                tag = g.id
            }
            gameGroup.addView(chip)
        }
        gameGroup.setOnCheckedStateChangeListener { group, ids ->
            val chip = ids.firstOrNull()?.let { group.findViewById<View>(it) } ?: return@setOnCheckedStateChangeListener
            showGameSettings(chip.tag as String)
        }
        modeGroup.setOnCheckedStateChangeListener { group, ids ->
            val id = panelGame ?: return@setOnCheckedStateChangeListener
            val chip = ids.firstOrNull()?.let { group.findViewById<View>(it) } ?: return@setOnCheckedStateChangeListener
            val modeId = chip.tag as? String ?: return@setOnCheckedStateChangeListener
            settings.of(id).mode = modeId
            prefs.saveGame(settings, id)
        }
        optionGroup.setOnCheckedStateChangeListener { group, ids ->
            val id = panelGame ?: return@setOnCheckedStateChangeListener
            val chip = ids.firstOrNull()?.let { group.findViewById<View>(it) } ?: return@setOnCheckedStateChangeListener
            val optId = chip.tag as? String ?: return@setOnCheckedStateChangeListener
            settings.of(id).option = optId
            prefs.saveGame(settings, id)
        }
        difficultyGroup.setOnCheckedStateChangeListener { _, ids ->
            val id = panelGame ?: return@setOnCheckedStateChangeListener
            settings.of(id).difficulty = when (ids.firstOrNull()) {
                allStarChip.id -> Difficulty.ALL_STAR
                proChip.id -> Difficulty.PRO
                else -> Difficulty.ROOKIE
            }
            prefs.saveGame(settings, id)
        }
        twoPlayerSwitch.setOnCheckedChangeListener { _, checked ->
            val id = panelGame ?: return@setOnCheckedChangeListener
            settings.of(id).players = if (checked) 2 else 1
            prefs.saveGame(settings, id)
        }
        leftHandedSwitch.setOnCheckedChangeListener { _, checked ->
            val id = panelGame ?: return@setOnCheckedChangeListener
            settings.of(id).leftHanded = checked
            prefs.saveGame(settings, id)
        }
        pickSongButton.setOnClickListener {
            pickSongLauncher.launch(arrayOf("audio/*"))
        }
        clearSongButton.setOnClickListener {
            releaseCustomMusic()
            prefs.customSongUri = null
            prefs.customSongName = null
            settings.customSongName = null
            updateCustomSongUi()
        }
        selectPanelGame(renderer.engine.game.id)

        (if (prefs.frontCamera) frontChip else backChip).isChecked = true
        cameraGroup.setOnCheckedStateChangeListener { _, ids ->
            val front = ids.firstOrNull() != backChip.id
            if (front == prefs.frontCamera) return@setOnCheckedStateChangeListener
            prefs.frontCamera = front
            restartCamera()
        }

        wideLensSwitch.isChecked = prefs.wideLens
        wideLensSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked == prefs.wideLens) return@setOnCheckedChangeListener
            prefs.wideLens = checked
            restartCamera()
        }

        cameraWindowSwitch.isChecked = settings.showCameraWindow
        cameraWindowSwitch.setOnCheckedChangeListener { _, checked ->
            settings.showCameraWindow = checked
            poses.thumbnails = checked
            prefs.saveCameraWindow(settings)
        }
        mirrorSwitch.isChecked = prefs.mirror
        mirrorSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.mirror = checked
            poses.mirror = checked
        }
        soundSwitch.isChecked = prefs.sound
        soundSwitch.setOnCheckedChangeListener { _, checked ->
            prefs.sound = checked
            sound.enabled = checked
            syncAssetMusic()
            syncCustomMusic()
        }
    }

    /** The game whose settings the panel shows. */
    private var panelGame: String? = null

    private fun selectPanelGame(id: String) {
        for (i in 0 until binding.gameGroup.childCount) {
            val chip = binding.gameGroup.getChildAt(i) as com.google.android.material.chip.Chip
            if (chip.tag == id) chip.isChecked = true
        }
        showGameSettings(id)
    }

    /** Fills the game settings controls with only the options relevant to [id]. */
    private fun showGameSettings(id: String) = with(binding) {
        panelGame = null // don't save while the controls are being filled in
        val inGame = !renderer.engine.atHome
        val g = renderer.engine.games.first { it.id == id }
        val o = settings.of(id)

        panelTitle.text = if (inGame) g.title else getString(R.string.app_name)
        backHomeButton.visibility = if (inGame) View.VISIBLE else View.GONE
        gamePickerSection.visibility = if (inGame) View.GONE else View.VISIBLE

        // Primary mode / category / track chips relevant to this game.
        modeGroup.removeAllViews()
        if (g.startModes.isNotEmpty()) {
            modeSection.visibility = View.VISIBLE
            modeSectionTitle.text = g.modeSectionLabel
            val activeMode = g.selectedModeId
            for (m in g.startModes) {
                val chip = (layoutInflater.inflate(R.layout.item_game_chip, modeGroup, false) as com.google.android.material.chip.Chip).apply {
                    this.id = View.generateViewId()
                    text = m.label
                    tag = m.id
                    isChecked = m.id == activeMode
                }
                modeGroup.addView(chip)
            }
        } else {
            modeSection.visibility = View.GONE
        }

        // Secondary game-specific options (e.g., Auto-cycle for Silly Mirrors).
        optionGroup.removeAllViews()
        if (g.startOptions.isNotEmpty()) {
            optionSection.visibility = View.VISIBLE
            optionSectionTitle.text = g.optionSectionLabel
            val activeOpt = g.selectedOptionId
            for (opt in g.startOptions) {
                val chip = (layoutInflater.inflate(R.layout.item_game_chip, optionGroup, false) as com.google.android.material.chip.Chip).apply {
                    this.id = View.generateViewId()
                    text = opt.label
                    tag = opt.id
                    isChecked = opt.id == activeOpt
                }
                optionGroup.addView(chip)
            }
        } else {
            optionSection.visibility = View.GONE
        }

        // Difficulty levels (hidden completely for sandbox modes like Silly Mirrors).
        difficultySection.visibility = if (g.offersDifficulty) View.VISIBLE else View.GONE
        if (g.offersDifficulty) {
            when (o.difficulty) {
                Difficulty.ROOKIE -> rookieChip
                Difficulty.ALL_STAR -> allStarChip
                Difficulty.PRO -> proChip
            }.isChecked = true
            if (g.difficultyHelp.isNotEmpty()) {
                difficultyHelpText.text = g.difficultyHelp
                difficultyHelpText.visibility = View.VISIBLE
            } else {
                difficultyHelpText.visibility = View.GONE
            }
        }

        twoPlayerSwitch.visibility = if (g.offersTwoPlayers) View.VISIBLE else View.GONE
        twoPlayerSwitch.isChecked = o.players == 2
        leftHandedSwitch.visibility = if (g.offersHandedness) View.VISIBLE else View.GONE
        leftHandedSwitch.isChecked = o.leftHanded
        val usesMusic = id == "dance" || id == "saber"
        danceMusicSection.visibility = if (usesMusic) View.VISIBLE else View.GONE
        if (usesMusic) updateCustomSongUi()

        // Hide the corner skeleton preview toggle while in full-screen camera games (Silly Mirrors).
        cameraWindowSwitch.visibility = if (inGame && !g.offersCameraWindowSetting) View.GONE else View.VISIBLE
        panelGame = id
    }

    private fun updateCustomSongUi() = with(binding) {
        val name = prefs.customSongName?.takeIf { it.isNotBlank() }
        if (name != null) {
            customSongText.text = getString(R.string.song_current, name)
            clearSongButton.visibility = View.VISIBLE
        } else {
            customSongText.text = getString(R.string.song_background)
            clearSongButton.visibility = View.GONE
        }
    }

    // --- Dance Party! local audio file playback ---------------------------------------------

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.substringBeforeLast('.') else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun syncCustomMusic() {
        val uriStr = prefs.customSongUri
        val shouldPlay = wantCustomMusic && activityResumed && !renderer.engine.paused && prefs.sound && !uriStr.isNullOrBlank()
        if (!shouldPlay) {
            if (!wantCustomMusic || uriStr.isNullOrBlank()) {
                releaseCustomMusic()
            } else {
                try {
                    customPlayer?.takeIf { it.isPlaying }?.pause()
                } catch (_: IllegalStateException) {
                    releaseCustomMusic()
                }
            }
            return
        }
        val existing = customPlayer
        if (existing != null) {
            try {
                if (!existing.isPlaying) existing.start()
            } catch (_: IllegalStateException) {
                releaseCustomMusic()
            }
            return
        }
        try {
            val mp = MediaPlayer()
            mp.setDataSource(this, Uri.parse(uriStr))
            mp.isLooping = true
            mp.setVolume(0.85f, 0.85f)
            mp.prepare()
            mp.start()
            customPlayer = mp
        } catch (_: Throwable) {
            releaseCustomMusic()
            toast(getString(R.string.song_pick_failed))
        }
    }

    private fun releaseCustomMusic() {
        val mp = customPlayer ?: return
        customPlayer = null
        try {
            if (mp.isPlaying) mp.stop()
        } catch (_: Throwable) {
        }
        try {
            mp.release()
        } catch (_: Throwable) {
        }
    }

    /** Plays, pauses, or releases the bundled high-BPM studio OGG soundtrack for the active game. */
    private fun syncAssetMusic() {
        val path = wantAssetMusicPath
        val shouldPlay = !path.isNullOrBlank() && activityResumed && !renderer.engine.paused && prefs.sound
        if (!shouldPlay) {
            if (path.isNullOrBlank()) {
                releaseAssetMusic()
            } else {
                try {
                    assetPlayer?.takeIf { it.isPlaying }?.pause()
                } catch (_: IllegalStateException) {
                    releaseAssetMusic()
                }
            }
            return
        }
        val existing = assetPlayer
        if (existing != null && currentAssetPath == path) {
            try {
                if (!existing.isPlaying) existing.start()
            } catch (_: IllegalStateException) {
                releaseAssetMusic()
            }
            return
        }
        releaseAssetMusic()
        try {
            assets.openFd(path!!).use { afd ->
                val mp = MediaPlayer()
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                mp.isLooping = true
                val vol = if (path.endsWith("_pop.ogg")) 0.45f else 0.76f
                mp.setVolume(vol, vol)
                mp.prepare()
                mp.start()
                assetPlayer = mp
                currentAssetPath = path
            }
        } catch (_: Throwable) {
            releaseAssetMusic()
        }
    }

    private fun releaseAssetMusic() {
        val mp = assetPlayer ?: return
        assetPlayer = null
        currentAssetPath = null
        try {
            if (mp.isPlaying) mp.stop()
        } catch (_: Throwable) {
        }
        try {
            mp.release()
        } catch (_: Throwable) {
        }
    }

    /** Starts/stops live microphone beat & tempo tracking while Dance Party / Beat Slasher My Music plays. */
    private fun syncBeatListener() {
        val shouldListen = wantCustomMusic && activityResumed && !renderer.engine.paused
        if (!shouldListen) {
            beatDetector.stop()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beatDetector.start()
        } else if (!askedAudioPermission) {
            askedAudioPermission = true
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun togglePanel() {
        val panel = binding.controlPanel
        val show = panel.visibility != View.VISIBLE
        panel.visibility = if (show) View.VISIBLE else View.GONE
        binding.menuButton.visibility = if (show) View.GONE else View.VISIBLE
        renderer.engine.paused = show
        syncAssetMusic()
        syncCustomMusic()
        syncBeatListener()
        if (show) {
            // Open on the settings of the game being played (or picked last).
            selectPanelGame(renderer.engine.game.id)
            updateStatus()
            updateCastButton()
            panel.scrollTo(0, 0)
        }
    }

    private fun updateStatus() {
        val engine = renderer.engine
        val cam = when {
            !cameraRunning -> "camera off"
            engine.frame.input.hasBody -> "player in view"
            else -> "looking for a player"
        }
        val lens = if (cameraRunning) String.format(Locale.US, " · %.1fx lens", camera.activeZoomRatio) else ""
        val err = engine.lastError?.let { "\n⚠ $it" } ?: ""
        binding.statusText.text = String.format(
            Locale.US, "%.0f fps · %s%s\npose %.0f/s, %d ms%s",
            engine.fps, cam, lens, poses.posesPerSecond, poses.lastInferenceMs, err,
        )
    }

    // --- TV ---------------------------------------------------------------------------------

    private fun onCastClicked() {
        val display = cast.display
        when {
            presentation != null -> {
                autoPresent = false
                stopPresenting()
            }
            display != null -> {
                autoPresent = true
                startPresenting(display)
            }
            else -> {
                autoPresent = true
                toast(getString(R.string.cast_settings_toast))
                cast.openCastSettings()
            }
        }
    }

    private fun onTvDisplayChanged(display: Display?) {
        val current = presentation
        if (current != null && (display == null || current.display.displayId != display.displayId)) stopPresenting()
        if (display != null && presentation == null && autoPresent) startPresenting(display)
        updateCastButton()
    }

    /** Moves the game to the TV; the phone becomes the remote. */
    private fun startPresenting(display: Display) {
        if (presentation != null) return
        binding.glView.onPause()
        binding.glView.visibility = View.GONE
        val p = TvPresentation(this, display, renderer, touches)
        try {
            p.show()
        } catch (e: WindowManager.InvalidDisplayException) {
            binding.glView.visibility = View.VISIBLE
            binding.glView.onResume()
            return
        }
        presentation = p
        binding.tvPad.text = getString(R.string.tv_pad_hint, display.name)
        binding.tvPad.visibility = View.VISIBLE
        updateCastButton()
    }

    private fun stopPresenting() {
        val p = presentation ?: return
        presentation = null
        p.dismiss()
        binding.tvPad.visibility = View.GONE
        binding.glView.visibility = View.VISIBLE
        binding.glView.onResume()
        updateCastButton()
    }

    private fun updateCastButton() {
        val display = cast.display
        binding.castButton.text = when {
            presentation != null -> getString(R.string.cast_stop, presentation?.display?.name ?: "")
            display != null -> getString(R.string.cast_start, display.name)
            else -> getString(R.string.cast)
        }
    }

    // --- Hints ------------------------------------------------------------------------------

    private fun showHint(text: String, autoHideMs: Long) {
        binding.hintText.text = text
        binding.hintText.visibility = View.VISIBLE
        binding.hintText.removeCallbacks(hideHint)
        binding.hintText.postDelayed(hideHint, autoHideMs)
    }

    private val hideHint = Runnable { binding.hintText.visibility = View.GONE }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
