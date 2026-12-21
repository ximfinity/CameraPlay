package com.openplay.engine

/** How hard the games are. Each level is tuned for an age range. */
enum class Difficulty(val label: String, val ages: String) {
    ROOKIE("Rookie", "ages 5-7"),
    ALL_STAR("All-Star", "ages 8-10"),
    PRO("Pro", "ages 11-12+"),
}

/** One game's own settings (read on the render thread, changed from the control panel). */
class GameOptions {
    @Volatile var difficulty = Difficulty.ROOKIE
    /** 1, or 2 to take turns and see who scores more (games that offer it). */
    @Volatile var players = 1
    /** Batter Up!: bat from the left side. Off means a right-handed stance, always. */
    @Volatile var leftHanded = false
}

/** Settings the phone's control panel changes while a game runs. Each game keeps its own [of]. */
class GameSettings {
    /** The small camera window with the tracked skeleton and "step back / come closer" tips. */
    @Volatile var showCameraWindow = true
    private val perGame = java.util.concurrent.ConcurrentHashMap<String, GameOptions>()

    /** The settings of the game with this id. */
    fun of(gameId: String): GameOptions = perGame.getOrPut(gameId) { GameOptions() }
}

/** Where high scores are kept between runs (SharedPreferences on Android). */
interface ScoreStore {
    fun best(gameId: String, difficulty: Difficulty): Int
    fun saveBest(gameId: String, difficulty: Difficulty, score: Int)

    class InMemory : ScoreStore {
        private val map = HashMap<String, Int>()
        override fun best(gameId: String, difficulty: Difficulty) = map["$gameId/$difficulty"] ?: 0
        override fun saveBest(gameId: String, difficulty: Difficulty, score: Int) { map["$gameId/$difficulty"] = score }
    }
}
