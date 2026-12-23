package com.openplay

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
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
    private val settings = GameSettings()
    private val touches = TouchInput()
    private val poses = PosePipeline()
    private var presentation: TvPresentation? = null
    /** False after the player stops showing on a TV, so the same display isn't grabbed again. */
    private var autoPresent = true
    private var cameraRunning = false

    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startCamera() else {
            toast(getString(R.string.permission_camera_denied))
            showHint(getString(R.string.no_camera_hint), 8000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        configureWindow()

        prefs = Prefs(this)
        val engine = GameEngine(sound, poses, touches, settings, prefs, poses)
        prefs.load(settings, engine.games.map { it.id })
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
        hideSystemBars()
        presentation?.onResume() ?: binding.glView.onResume()
        sound.start()
    }

    override fun onPause() {
        presentation?.onPause() ?: binding.glView.onPause()
        sound.stop()
        super.onPause()
    }

    override fun onDestroy() {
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
                camera.start(poses, prefs.frontCamera)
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
        castButton.setOnClickListener { onCastClicked() }
        versionText.text = getString(R.string.version_label, BuildConfig.VERSION_NAME)

        // Game settings: pick a game, then change its own difficulty and options.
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
        selectPanelGame(renderer.engine.game.id)

        (if (prefs.frontCamera) frontChip else backChip).isChecked = true
        cameraGroup.setOnCheckedStateChangeListener { _, ids ->
            val front = ids.firstOrNull() != backChip.id
            if (front == prefs.frontCamera) return@setOnCheckedStateChangeListener
            prefs.frontCamera = front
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

    /** Fills the game settings controls with [id]'s own settings. */
    private fun showGameSettings(id: String) = with(binding) {
        panelGame = null // don't save while the controls are being filled in
        val g = renderer.engine.games.first { it.id == id }
        val o = settings.of(id)
        when (o.difficulty) {
            Difficulty.ROOKIE -> rookieChip
            Difficulty.ALL_STAR -> allStarChip
            Difficulty.PRO -> proChip
        }.isChecked = true
        twoPlayerSwitch.visibility = if (g.offersTwoPlayers) View.VISIBLE else View.GONE
        twoPlayerSwitch.isChecked = o.players == 2
        leftHandedSwitch.visibility = if (g.offersHandedness) View.VISIBLE else View.GONE
        leftHandedSwitch.isChecked = o.leftHanded
        panelGame = id
    }

    private fun togglePanel() {
        val panel = binding.controlPanel
        val show = panel.visibility != View.VISIBLE
        panel.visibility = if (show) View.VISIBLE else View.GONE
        binding.menuButton.visibility = if (show) View.GONE else View.VISIBLE
        renderer.engine.paused = show
        if (show) {
            // Open on the settings of the game being played (or picked last).
            selectPanelGame(renderer.engine.game.id)
            updateStatus()
            updateCastButton()
        }
    }

    private fun updateStatus() {
        val engine = renderer.engine
        val cam = when {
            !cameraRunning -> "camera off"
            engine.frame.input.hasBody -> "player in view"
            else -> "looking for a player"
        }
        val err = engine.lastError?.let { "\n⚠ $it" } ?: ""
        binding.statusText.text = String.format(
            Locale.US, "%.0f fps · %s\npose %.0f/s, %d ms%s",
            engine.fps, cam, poses.posesPerSecond, poses.lastInferenceMs, err,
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
