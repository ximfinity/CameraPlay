package com.openplay.engine

/** How hard the games are. Each level is tuned for an age range. */
enum class Difficulty(val label: String, val ages: String) {
    ROOKIE("Rookie", "ages 5-7"),
    ALL_STAR("All-Star", "ages 8-10"),
    PRO("Pro", "ages 11-12+"),
}

/** One game's own settings (read on the render thread, changed from the control panel or title screen). */
class GameOptions {
    @Volatile var difficulty = Difficulty.ROOKIE
    /** 1, or 2 to take turns and see who scores more (games that offer it). */
    @Volatile var players = 1
    /** Batter Up!: bat from the left side. Off means a right-handed stance, always. */
    @Volatile var leftHanded = false
    /** Per-game mode or music track id (e.g. "classic"/"derby"/"targets"/"streak" or "disco"/"custom"). */
    @Volatile var mode = ""
    /** Optional secondary per-game setting id (e.g. Silly Mirrors auto-cycle mode: "category"/"mix"/"off"). */
    @Volatile var option = ""
}

/** Settings the phone's control panel (and on-screen pills) change while a game runs. Each game keeps its own [of]. */
class GameSettings {
    /** The small camera window with the tracked skeleton and "step back / come closer" tips. */
    @Volatile var showCameraWindow = true
    /** Display name of a local audio file picked on the phone for Dance Party's "My Music" mode, if any. */
    @Volatile var customSongName: String? = null
    /** Called (possibly from the GL thread) when a game's difficulty/mode is changed on screen so Android can persist it. */
    @Volatile var onGameChanged: ((String) -> Unit)? = null
    /** True on Android when bundled studio OGG tracks in assets/music/ are available via MediaPlayer. */
    @Volatile var hasBundledMusic = false
    /** Called when a game starts or stops a bundled soundtrack asset (e.g. "music/saber_cyber.ogg"). */
    @Volatile var onMusicTrack: ((assetPath: String?, playing: Boolean) -> Unit)? = null
    /** Called when Dance Party or Beat Slasher starts/stops active play in My Music mode. */
    @Volatile var onDancePlayback: ((playing: Boolean, customMode: Boolean) -> Unit)? = null
    /** Called when a camera-mirror game enters/leaves so Android can provide higher-resolution RGBA camera frames. */
    @Volatile var onCameraModeChanged: ((highRes: Boolean) -> Unit)? = null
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
