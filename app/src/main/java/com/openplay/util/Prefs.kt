package com.openplay.util

import android.content.Context
import com.openplay.engine.Difficulty
import com.openplay.engine.GameSettings
import com.openplay.engine.ScoreStore

/** Settings and high scores, kept on the phone. */
class Prefs(context: Context) : ScoreStore {
    private val p = context.getSharedPreferences("openplay", Context.MODE_PRIVATE)

    var frontCamera: Boolean
        get() = p.getBoolean("frontCamera", true)
        set(v) = p.edit().putBoolean("frontCamera", v).apply()

    var wideLens: Boolean
        get() = p.getBoolean("wideLens", true)
        set(v) = p.edit().putBoolean("wideLens", v).apply()

    var mirror: Boolean
        get() = p.getBoolean("mirror", true)
        set(v) = p.edit().putBoolean("mirror", v).apply()

    var sound: Boolean
        get() = p.getBoolean("sound", true)
        set(v) = p.edit().putBoolean("sound", v).apply()

    var firstRun: Boolean
        get() = p.getBoolean("firstRun", true)
        set(v) = p.edit().putBoolean("firstRun", v).apply()

    var customSongUri: String?
        get() = p.getString("dance/customSongUri", null)
        set(v) = p.edit().putString("dance/customSongUri", v).apply()

    var customSongName: String?
        get() = p.getString("dance/customSongName", null)
        set(v) = p.edit().putString("dance/customSongName", v).apply()

    /** Loads the camera window switch and each game's own settings ([gameIds]). */
    fun load(settings: GameSettings, gameIds: List<String>) {
        settings.showCameraWindow = p.getBoolean("cameraWindow", true)
        settings.customSongName = customSongName
        // Before settings were per game there was one difficulty for all games: start from it.
        val oldDifficulty = p.getString("difficulty", null)
        for (id in gameIds) {
            val o = settings.of(id)
            o.difficulty = Difficulty.entries.firstOrNull { it.name == (p.getString("difficulty/$id", null) ?: oldDifficulty) }
                ?: Difficulty.ROOKIE
            o.players = p.getInt("players/$id", if (id == "baseball") p.getInt("players", 1) else 1).coerceIn(1, 2)
            o.leftHanded = p.getBoolean("leftHanded/$id", false)
            o.mode = p.getString("mode/$id", "") ?: ""
            o.option = p.getString("option/$id", "") ?: ""
        }
    }

    fun saveCameraWindow(settings: GameSettings) {
        p.edit().putBoolean("cameraWindow", settings.showCameraWindow).apply()
    }

    fun saveGame(settings: GameSettings, gameId: String) {
        val o = settings.of(gameId)
        p.edit()
            .putString("difficulty/$gameId", o.difficulty.name)
            .putInt("players/$gameId", o.players)
            .putBoolean("leftHanded/$gameId", o.leftHanded)
            .putString("mode/$gameId", o.mode)
            .putString("option/$gameId", o.option)
            .apply()
    }

    override fun best(gameId: String, difficulty: Difficulty) = p.getInt("best/$gameId/${difficulty.name}", 0)

    override fun saveBest(gameId: String, difficulty: Difficulty, score: Int) {
        p.edit().putInt("best/$gameId/${difficulty.name}", score).apply()
    }
}
