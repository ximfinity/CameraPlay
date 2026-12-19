package com.openplay.engine

/** How hard the games are. Each level is tuned for an age range. */
enum class Difficulty(val label: String, val ages: String) {
    ROOKIE("Rookie", "ages 5-7"),
    ALL_STAR("All-Star", "ages 8-10"),
    PRO("Pro", "ages 11-12+"),
}

/** Settings the phone's control panel changes while a game runs (read on the render thread). */
class GameSettings {
    @Volatile var difficulty = Difficulty.ROOKIE
    @Volatile var showSkeleton = true
    /** The small camera window with the tracked skeleton and "step back / come closer" tips. */
    @Volatile var showCameraWindow = true
    /** Pitches per game. */
    @Volatile var pitchesPerGame = 10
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
