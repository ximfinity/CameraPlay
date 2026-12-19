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

    var mirror: Boolean
        get() = p.getBoolean("mirror", true)
        set(v) = p.edit().putBoolean("mirror", v).apply()

    var sound: Boolean
        get() = p.getBoolean("sound", true)
        set(v) = p.edit().putBoolean("sound", v).apply()

    var firstRun: Boolean
        get() = p.getBoolean("firstRun", true)
        set(v) = p.edit().putBoolean("firstRun", v).apply()

    fun load(settings: GameSettings) {
        settings.difficulty = Difficulty.entries.firstOrNull { it.name == p.getString("difficulty", null) } ?: Difficulty.ROOKIE
        settings.players = p.getInt("players", 1).coerceIn(1, 2)
        settings.showCameraWindow = p.getBoolean("cameraWindow", true)
    }

    fun save(settings: GameSettings) {
        p.edit()
            .putString("difficulty", settings.difficulty.name)
            .putInt("players", settings.players)
            .putBoolean("cameraWindow", settings.showCameraWindow)
            .apply()
    }

    override fun best(gameId: String, difficulty: Difficulty) = p.getInt("best/$gameId/${difficulty.name}", 0)

    override fun saveBest(gameId: String, difficulty: Difficulty, score: Int) {
        p.edit().putInt("best/$gameId/${difficulty.name}", score).apply()
    }
}
