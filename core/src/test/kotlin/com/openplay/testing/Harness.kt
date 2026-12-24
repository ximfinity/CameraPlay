package com.openplay.testing

import com.openplay.audio.Ambience
import com.openplay.audio.Sfx
import com.openplay.audio.SoundOutput
import com.openplay.engine.Difficulty
import com.openplay.engine.GameEngine
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore
import com.openplay.engine.TouchInput
import com.openplay.gl.GLES30
import java.io.File

/** Counts the sounds a game plays. */
class SoundLog : SoundOutput {
    val played = ArrayList<Sfx>()
    var notesPlayed = 0
        private set
    override fun play(sfx: Sfx, volume: Float, pan: Float) { played += sfx }
    override fun playNote(freqHz: Float, duration: Float, wave: com.openplay.audio.Wave, volume: Float, pan: Float) { notesPlayed++ }
    override fun setAmbience(ambience: Ambience) = Unit
    fun clear() { played.clear(); notesPlayed = 0 }
}

/** Runs the real engine headlessly at a fixed frame rate with a [BatterBot] in front of the camera. */
class Harness(
    difficulty: Difficulty = Difficulty.ROOKIE,
    /** The game to open, or null to start on the home screen. */
    gameId: String? = "baseball",
    val width: Int = 1280,
    val height: Int = 720,
) {
    val gl = RecordingGl()
    val sound = SoundLog()
    val settings = GameSettings()
    lateinit var engine: GameEngine
    val bot = BatterBot({ engine })
    val explorer = ExplorerBot()
    /** True to have the [explorer] in front of the camera instead of the baseball [bot]. */
    var useExplorer = gameId != "baseball"
    /** Optional synthetic audio beat feed for testing Dance Party My Music / Spotify mode. */
    var audioBeatSource: com.openplay.audio.AudioBeatSource = com.openplay.audio.AudioBeatSource.None
    val aspect get() = width.toFloat() / height
    var now = 1_000_000_000L
        private set

    init {
        GLES30.backend = gl
        // Every harness plays out the same way, whatever ran before it.
        com.openplay.games.ScreenSeeds.reset(SEED)
        for (id in GAME_IDS) settings.of(id).difficulty = difficulty
        engine = GameEngine(
            sound,
            { now -> if (useExplorer) explorer.latest(now) else bot.latest(now) },
            TouchInput(), settings, ScoreStore.InMemory(),
            { if (useExplorer) explorer.latest() else bot.latest() },
            startAtHome = gameId == null,
            audioBeat = com.openplay.audio.AudioBeatSource { now -> audioBeatSource.latest(now) },
        )
        engine.onSurfaceCreated { name -> File(SHADERS, name).readText() }
        engine.onSurfaceChanged(width, height)
        if (gameId != null && gameId != "baseball") engine.open(gameId)
    }

    fun step(frames: Int = 1) {
        repeat(frames) {
            now += FRAME_NANOS
            engine.drawFrame(now)
            engine.lastError?.let { throw AssertionError("Engine failed: $it") }
        }
    }

    fun runSeconds(seconds: Float) = step((seconds * 60f).toInt())

    /** Steps until [condition] holds, failing after [maxSeconds]. */
    fun runUntil(maxSeconds: Float, condition: () -> Boolean) {
        var n = 0
        while (!condition()) {
            step()
            if (++n > maxSeconds * 60f) throw AssertionError("Condition not reached in $maxSeconds s")
        }
    }

    fun capture(name: String) {
        now += FRAME_NANOS
        gl.beginCapture(name)
        engine.drawFrame(now)
        gl.endCapture(name)
    }

    companion object {
        const val FRAME_NANOS = 16_666_667L
        /** Seed for the games' random numbers in tests. */
        const val SEED = 20261222L
        /** Every game, so a difficulty given to the harness applies to all of them. */
        val GAME_IDS = listOf("baseball", "temple", "bubbles", "hoops", "fruit", "golf", "dance", "mirror")
        /** The shaders ship as Android assets; tests read the same files. */
        val SHADERS = File("../app/src/main/assets/shaders")
    }
}
