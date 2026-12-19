package com.openplay.games.baseball

/** One player's line on the scoreboard. */
class PlayerStats(val number: Int) {
    var score = 0
    var runs = 0
    var hits = 0
    var homeRuns = 0
    var outs = 0
    var walks = 0
    var strikeouts = 0
    /** Plate appearances finished this turn. */
    var batters = 0
    var targets = 0
    var done = false
}

/**
 * The count, the outs, the runners and the score, kept apart from the game loop so the rules can
 * be tested on their own. Each player bats until three outs (or [maxBatters] batters, so a
 * hot streak can't go on forever), then the next player steps up.
 *
 * Scoring: a single is 100, a double 200, a triple 300, a home run 400, plus [RUN_POINTS] for
 * every run that crosses the plate (the batter's own on a home run too).
 */
class BaseballRules(playerCount: Int, val maxBatters: Int = 12) {

    enum class Kind(val label: String) {
        BALL("BALL"), WALK("WALK!"), STRIKE("STRIKE!"), STRIKEOUT("STRIKE THREE!"), FOUL("FOUL BALL"),
        SINGLE("SINGLE!"), DOUBLE("DOUBLE!"), TRIPLE("TRIPLE!"), HOME_RUN("HOME RUN!"), OUT("OUT!"),
    }

    /** A runner moving from base [from] to base [to]: 0 = home (the batter), 1-3 the bases, 4 = scored. */
    class Advance(val from: Int, val to: Int)

    class Play(val kind: Kind, val runs: Int, val points: Int, val moves: List<Advance>, val endsAtBat: Boolean, val endsTurn: Boolean)

    val players = List(playerCount.coerceIn(1, 4)) { PlayerStats(it + 1) }
    var current = 0
        private set
    val batter get() = players[current]
    var balls = 0
        private set
    var strikes = 0
        private set
    /** Runners on first, second and third. */
    val bases = BooleanArray(3)
    val turnOver get() = batter.done
    val gameOver get() = players.all { it.done }

    /** Plays one pitch outside the zone that wasn't swung at. */
    fun ball(): Play {
        balls++
        if (balls < 4) return play(Kind.BALL)
        batter.walks++
        // Walk: the batter takes first and pushes along only the runners who are forced.
        val moves = ArrayList<Advance>()
        var forced = true
        for (b in 1..3) {
            if (!forced) break
            if (bases[b - 1]) moves += Advance(b, b + 1) else forced = false
        }
        moves += Advance(0, 1)
        return finish(Kind.WALK, moves, 0)
    }

    /** A called strike or a swing and a miss. */
    fun strike(): Play {
        strikes++
        if (strikes < 3) return play(Kind.STRIKE)
        batter.strikeouts++
        return out(Kind.STRIKEOUT, advanceRunners = false)
    }

    /** A foul ball: a strike, except it can't be the third one. */
    fun foul(): Play {
        if (strikes < 2) strikes++
        return play(Kind.FOUL)
    }

    /** A hit for [count] bases (4 = home run): every runner moves up as far as the batter. */
    fun hit(count: Int): Play {
        val n = count.coerceIn(1, 4)
        batter.hits++
        if (n == 4) batter.homeRuns++
        val moves = ArrayList<Advance>()
        for (b in 3 downTo 1) if (bases[b - 1]) moves += Advance(b, minOf(b + n, 4))
        moves += Advance(0, n)
        val kind = when (n) { 1 -> Kind.SINGLE; 2 -> Kind.DOUBLE; 3 -> Kind.TRIPLE; else -> Kind.HOME_RUN }
        return finish(kind, moves, HIT_POINTS[n - 1])
    }

    /**
     * The batter is out (caught or thrown out). On a ground ball ([advanceRunners]) the runners
     * move up a base, unless it's the third out.
     */
    fun fieldedOut(advanceRunners: Boolean) = out(Kind.OUT, advanceRunners)

    /** Starts the next player's turn. Returns false when everyone has batted. */
    fun nextPlayer(): Boolean {
        val next = players.indexOfFirst { !it.done }
        if (next < 0) return false
        current = next
        clearBases()
        return true
    }

    /** The leader, or null for a tie. */
    fun winner(): PlayerStats? {
        val top = players.maxOf { it.score }
        val leaders = players.filter { it.score == top }
        return if (leaders.size == 1) leaders[0] else null
    }

    private fun out(kind: Kind, advanceRunners: Boolean): Play {
        batter.outs++
        val moves = ArrayList<Advance>()
        if (advanceRunners && batter.outs < 3) for (b in 3 downTo 1) if (bases[b - 1]) moves += Advance(b, b + 1)
        return finish(kind, moves, 0)
    }

    private fun play(kind: Kind) = Play(kind, 0, 0, emptyList(), endsAtBat = false, endsTurn = false)

    private fun finish(kind: Kind, moves: List<Advance>, hitPoints: Int): Play {
        var runs = 0
        val next = BooleanArray(3)
        val moved = moves.map { it.from }.toSet()
        for (b in 1..3) if (bases[b - 1] && b !in moved) next[b - 1] = true
        for (m in moves) if (m.to >= 4) runs++ else if (m.to >= 1) next[m.to - 1] = true
        next.copyInto(bases)
        val points = hitPoints + runs * RUN_POINTS
        batter.runs += runs
        batter.score += points
        batter.batters++
        balls = 0
        strikes = 0
        val ends = batter.outs >= 3 || batter.batters >= maxBatters
        if (ends) {
            batter.done = true
            clearBases()
        }
        return Play(kind, runs, points, moves, endsAtBat = true, endsTurn = ends)
    }

    private fun clearBases() {
        bases.fill(false)
        balls = 0
        strikes = 0
    }

    companion object {
        const val RUN_POINTS = 500
        val HIT_POINTS = intArrayOf(100, 200, 300, 400)
    }
}
