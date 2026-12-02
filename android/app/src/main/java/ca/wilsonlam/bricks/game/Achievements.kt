package ca.wilsonlam.bricks.game

import kotlinx.serialization.Serializable
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min

/**
 * The Google Play Games catalog and the rules for earning it, with no Play Games or UI in
 * sight. Port of Achievements.swift: the same achievements, names, goals, points and
 * progress, less the "Play on iPhone/iPad/Mac/Apple TV/Vision Pro" ones, which can't be
 * earned on Android. (Double Delivery, On Your Wrist and Direct Hit are gone from both.)
 *
 * Progress becomes Play Games steps. Anything measured against a count, the way the Swift
 * `of(value, goal)` measures it, is an incremental achievement whose steps are that count
 * (capped at the goal). Play Games wants at least 2 steps and at most 10,000, so a goal of
 * 1 is a standard achievement, and Legend of the Grid counts its 25,000 points in steps of
 * 10. One-off feats (`flag(...)` on iOS) are standard achievements, unlocked once.
 *
 * `android/play-games/catalog.json` lists the same catalog for setting it up in Play
 * Console; a test keeps the two in step.
 */
enum class Achievement(
    /** The Game Center id after "ca.wilsonlam.bricks.", e.g. "score.100". */
    val rawValue: String,
    val title: String,
    /** Shown before it's earned (hidden ones show only once earned). */
    val goal: String,
    val points: Int,
    /** The palette colour of its badge, as on iOS. */
    val color: String,
    val hidden: Boolean = false,
    /** What the progress is counted against; 1 for a one-off. */
    private val target: Int = 1,
    /** Points, lines… per Play Games step, so the steps stay within 10,000. */
    private val unit: Int = 1,
    private val measure: (PlayerStats) -> Int,
) {
    // Score in one game
    SCORE_100("score.100", "Off the Ground", "Score 100 points in one game.", 5, "cornflower", target = 100, measure = { it.bestScore }),
    SCORE_500("score.500", "Warming Up", "Score 500 points in one game.", 10, "cornflower", target = 500, measure = { it.bestScore }),
    SCORE_1000("score.1000", "Party Time", "Score 1,000 points in one game.", 15, "cornflower", target = 1000, measure = { it.bestScore }),
    SCORE_2500("score.2500", "High Roller", "Score 2,500 points in one game.", 20, "cornflower", target = 2500, measure = { it.bestScore }),
    SCORE_5000("score.5000", "Brick Star", "Score 5,000 points in one game.", 30, "cornflower", target = 5000, measure = { it.bestScore }),
    SCORE_10000("score.10000", "Five Digits", "Score 10,000 points in one game.", 40, "cornflower", target = 10000, measure = { it.bestScore }),
    SCORE_25000("score.25000", "Legend of the Grid", "Score 25,000 points in one game.", 60, "butter", target = 25000, unit = 10, measure = { it.bestScore }),

    // Lines, ever
    LINES_1("lines.1", "First Clear", "Clear a line.", 5, "mint", target = 1, measure = { it.lines }),
    LINES_50("lines.50", "Tidy", "Clear 50 lines.", 10, "mint", target = 50, measure = { it.lines }),
    LINES_250("lines.250", "Neat Freak", "Clear 250 lines.", 15, "mint", target = 250, measure = { it.lines }),
    LINES_1000("lines.1000", "Line Cleaner", "Clear 1,000 lines.", 25, "mint", target = 1000, measure = { it.lines }),
    LINES_5000("lines.5000", "Sweeper Supreme", "Clear 5,000 lines.", 40, "mint", target = 5000, measure = { it.lines }),

    // Lines in one game
    GAME_LINES_50("game_lines.50", "Long Haul", "Clear 50 lines in one game.", 20, "aqua", target = 50, measure = { it.bestGameLines }),
    GAME_LINES_150("game_lines.150", "Marathon", "Clear 150 lines in one game.", 35, "aqua", target = 150, measure = { it.bestGameLines }),

    // One piece
    DOUBLE("combo.2", "Double", "Clear 2 lines with one piece.", 10, "blush", measure = { flag(it.biggestClear >= 2) }),
    TRIPLE("combo.3", "Triple", "Clear 3 lines with one piece.", 15, "blush", measure = { flag(it.biggestClear >= 3) }),
    QUAD("combo.4", "Quad", "Clear 4 lines with one piece.", 25, "blush", measure = { flag(it.biggestClear >= 4) }),
    SPECTACULAR("combo.5", "Spectacular", "Clear 5 or more lines with one piece.", 35, "blush", hidden = true, measure = { flag(it.biggestClear >= 5) }),
    CROSSROADS("cross", "Crossroads", "Clear a row and a column with one piece.", 10, "lilac", measure = { it.feat("cross") }),
    CLEAN_SLATE("clean_slate", "Clean Slate", "Clear every brick off the board.", 40, "aqua", hidden = true, measure = { it.feat("clean_slate") }),
    CLOSE_CALL("close_call", "Close Call", "Clear a line with 70 or more squares filled.", 20, "apricot", hidden = true, measure = { it.feat("close_call") }),

    // Clearing with piece after piece
    STREAK_5("streak.5", "On a Roll", "Clear lines with 5 pieces in a row.", 20, "coral", target = 5, measure = { it.bestStreak }),
    STREAK_10("streak.10", "Unstoppable", "Clear lines with 10 pieces in a row.", 30, "coral", target = 10, measure = { it.bestStreak }),

    // Pieces
    PIECES_1("pieces.1", "First Brick", "Place a piece.", 5, "butter", target = 1, measure = { it.pieces }),
    PIECES_500("pieces.500", "Builder", "Place 500 pieces.", 10, "butter", target = 500, measure = { it.pieces }),
    PIECES_5000("pieces.5000", "Architect", "Place 5,000 pieces.", 30, "butter", target = 5000, measure = { it.pieces }),
    FULL_SET("full_set", "Full Set", "Place all nine kinds of piece in one game.", 15, "butter", measure = { it.feat("full_set") }),

    // Coming back
    GAMES_10("games.10", "Regular", "Play 10 games.", 10, "lilac", target = 10, measure = { it.games }),
    GAMES_50("games.50", "Devoted", "Play 50 games.", 20, "lilac", target = 50, measure = { it.games }),
    GAMES_200("games.200", "Brick Addict", "Play 200 games.", 40, "lilac", target = 200, measure = { it.games }),
    DAYS_7("days.7", "Week of Bricks", "Play on 7 different days.", 15, "cornflower", target = 7, measure = { it.days.size }),
    DAYS_30("days.30", "Habit Forming", "Play on 30 different days.", 30, "cornflower", target = 30, measure = { it.days.size }),

    // Gifts
    GIFTS_1("gifts.1", "Unwrapped", "Claim a gift.", 5, "coral", target = 1, measure = { it.gifts }),
    GIFTS_25("gifts.25", "Gift Hunter", "Claim 25 gifts.", 15, "coral", target = 25, measure = { it.gifts }),
    GIFTS_100("gifts.100", "Santa's Helper", "Claim 100 gifts.", 30, "coral", target = 100, measure = { it.gifts }),
    FULLY_STOCKED("fully_stocked", "Fully Stocked", "Hold 5 of every power-up.", 30, "apricot", hidden = true, measure = { it.feat("fully_stocked") }),

    // Power-ups
    HAMMER("power.hammer", "Smash", "Use a hammer.", 5, "coral", measure = { flag("hammer" in it.powerUpsUsed) }),
    BOMB("power.bomb", "Kaboom", "Use a bomb.", 5, "blush", measure = { flag("bomb" in it.powerUpsUsed) }),
    SHUFFLE("power.shuffle", "Fresh Hand", "Use a shuffle.", 5, "aqua", measure = { flag("shuffle" in it.powerUpsUsed) }),
    ROTATE("power.rotate", "Twist", "Use a rotate.", 5, "mint", measure = { flag("rotate" in it.powerUpsUsed) }),
    UNDO("power.undo", "Second Thoughts", "Use an undo.", 5, "lilac", measure = { flag("undo" in it.powerUpsUsed) }),
    TOOLBOX("toolbox", "Toolbox", "Use all five power-ups in one game.", 15, "apricot", measure = { it.feat("toolbox") }),
    PURIST("purist", "Purist", "Score 2,500 in a game without using a power-up.", 30, "cornflower", measure = { it.feat("purist") }),

    // Celebrations
    LIGHT_SHOW("light_show", "Light Show", "See every celebration colour.", 20, "lilac", target = PlayerStats.CELEBRATION_COUNT, measure = { it.celebrations.size });

    /** The iOS identifier, e.g. "ca.wilsonlam.bricks.score.100" (Play Console's vendor id column). */
    val vendorId: String get() = PREFIX + rawValue

    /** The string resource in games-ids.xml that holds this achievement's Play Games id. */
    val resourceName: String get() = "achievement_" + rawValue.replace('.', '_')

    /** Counted in steps (setSteps) rather than unlocked once. */
    val isIncremental: Boolean get() = target >= 2

    /** Play Games steps to complete it: 1 for a standard achievement. */
    val totalSteps: Int get() = if (isIncremental) target / unit else 1

    /** Steps done so far, 0…[totalSteps]. */
    fun steps(s: PlayerStats): Int = min(totalSteps, max(0, measure(s)) / if (isIncremental) unit else 1)

    fun isDone(s: PlayerStats): Boolean = steps(s) >= totalSteps

    /** How far along the player is, 0…100, as Game Center takes it (Achievements.swift's `percent`). */
    fun percent(s: PlayerStats): Double = min(100.0, max(0, measure(s)) * 100.0 / target)

    companion object {
        const val PREFIX = "ca.wilsonlam.bricks."

        /** Play Games limits: steps per incremental achievement, and points in all. */
        const val MAX_STEPS = 10_000
        const val MAX_TOTAL_POINTS = 1_000

        private fun flag(done: Boolean) = if (done) 1 else 0
        private fun PlayerStats.feat(raw: String) = flag(raw in feats)

        /** Theme's brick colours by name (face, shade), which the badge colours pick from. */
        val palette: Map<String, Pair<Int, Int>> = mapOf(
            "blush" to (0xFFA8C5 to 0xE98BA9), "coral" to (0xFFB59E to 0xE99A82), "apricot" to (0xFFCF9E to 0xE9B482),
            "butter" to (0xF3DE84 to 0xDCC46A), "mint" to (0xA8E6B8 to 0x8DCB9D), "aqua" to (0x8FDDE7 to 0x74C2CC),
            "cornflower" to (0xA6BDF7 to 0x8BA2DC), "lilac" to (0xC8AEF0 to 0xAD93D5),
        )
    }
}

/**
 * The leaderboards. iOS's Today's Best and This Week are separate boards there; on Play
 * Games they're the daily and weekly tabs every leaderboard has, so High Score covers all
 * three.
 */
enum class Leaderboard(val rawValue: String, val title: String, val description: String, val resourceName: String) {
    HIGH_SCORE("lb.high_score", "High Score", "Your best game ever.", "leaderboard_high_score"),
    GAME_LINES("lb.game_lines", "Most Lines in a Game", "The most lines cleared in one game.", "leaderboard_most_lines_in_a_game"),
    BEST_MOVE("lb.best_move", "Biggest Move", "The most points from a single piece.", "leaderboard_biggest_move"),
    LIFETIME_LINES("lb.lifetime_lines", "Lifetime Lines", "Every line you've ever cleared.", "leaderboard_lifetime_lines");

    /** The iOS identifier, e.g. "ca.wilsonlam.bricks.lb.high_score". */
    val vendorId: String get() = Achievement.PREFIX + rawValue

    /** The score to submit: this game's, or the lifetime total (Play Games keeps the best, which is the latest). */
    fun value(s: PlayerStats): Long = when (this) {
        HIGH_SCORE -> s.game.score
        GAME_LINES -> s.game.lines
        BEST_MOVE -> s.game.bestMove
        LIFETIME_LINES -> s.lines
    }.toLong()
}

/** Everything the achievements are measured against, kept across launches. Port of `PlayerStats`. */
@Serializable
data class PlayerStats(
    val bestScore: Int = 0,
    val bestGameLines: Int = 0,
    val lines: Int = 0,
    val pieces: Int = 0,
    val games: Int = 0,
    val gifts: Int = 0,
    /** Most lines one piece has cleared. */
    val biggestClear: Int = 0,
    val bestStreak: Int = 0,
    /** Days with at least one piece placed, as "y-m-d". */
    val days: Set<String> = emptySet(),
    val celebrations: Set<Int> = emptySet(),
    val powerUpsUsed: Set<String> = emptySet(),
    /** Platforms the player has placed a piece on ("android" here). */
    val devices: Set<String> = emptySet(),
    /** One-off achievements, by raw value. */
    val feats: Set<String> = emptySet(),
    val game: GameStats = GameStats(),
) {
    @Serializable
    data class GameStats(
        val score: Int = 0,
        val lines: Int = 0,
        val pieces: Int = 0,
        val streak: Int = 0,
        val bestMove: Int = 0,
        val families: Set<Int> = emptySet(),
        val powerUps: Set<String> = emptySet(),
        /** Already counted in `games`, by game over. */
        val counted: Boolean = false,
    )

    /** The stats after one more thing happened. */
    fun record(event: GameEvent, device: String, day: String): PlayerStats = when (event) {
        GameEvent.NewGame -> countGame().copy(game = GameStats())

        is GameEvent.Placed -> {
            val families = game.families + event.family
            copy(
                pieces = pieces + 1,
                game = game.copy(pieces = game.pieces + 1, families = families),
                feats = if (families.size >= 9) feats + Achievement.FULL_SET.rawValue else feats,
                days = days + day,
                devices = devices + device,
            )
        }

        is GameEvent.Cleared -> {
            val count = event.rows + event.cols
            val gameLines = game.lines + count
            val streak = game.streak + 1
            var f = feats
            if (event.rows > 0 && event.cols > 0) f = f + Achievement.CROSSROADS.rawValue
            if (event.emptied) f = f + Achievement.CLEAN_SLATE.rawValue
            if (event.filled >= 70) f = f + Achievement.CLOSE_CALL.rawValue
            copy(
                lines = lines + count,
                bestGameLines = max(bestGameLines, gameLines),
                biggestClear = max(biggestClear, count),
                bestStreak = max(bestStreak, streak),
                feats = f,
                game = game.copy(lines = gameLines, streak = streak, bestMove = max(game.bestMove, event.points)),
            )
        }

        GameEvent.Missed -> copy(game = game.copy(streak = 0))

        is GameEvent.Score -> copy(
            game = game.copy(score = event.score),
            bestScore = max(bestScore, event.score),
            feats = if (event.score >= 2500 && game.powerUps.isEmpty()) feats + Achievement.PURIST.rawValue else feats,
        )

        is GameEvent.GiftClaimed -> copy(
            gifts = gifts + 1,
            feats = if (event.stock.isNotEmpty() && event.stock.all { it >= 5 }) feats + Achievement.FULLY_STOCKED.rawValue else feats,
        )

        is GameEvent.UsedPowerUp -> {
            val used = game.powerUps + event.power
            copy(
                powerUpsUsed = powerUpsUsed + event.power,
                game = game.copy(powerUps = used),
                feats = if (used.size >= 5) feats + Achievement.TOOLBOX.rawValue else feats,
            )
        }

        is GameEvent.Celebration -> copy(celebrations = celebrations + event.index)

        GameEvent.GameOver -> countGame()
    }

    /** A game counts once, when it ends or is abandoned with a piece on the board. */
    private fun countGame(): PlayerStats {
        if (game.counted || game.pieces == 0) return this
        return copy(games = games + 1, game = game.copy(counted = true))
    }

    /**
     * Two devices' stats as one: the larger of every counter and every set joined, so
     * nothing earned on either is lost. `game` (the game in progress) comes from whichever
     * side's game won — [other]'s when `otherGameWins`.
     */
    fun merged(other: PlayerStats, otherGameWins: Boolean): PlayerStats = PlayerStats(
        bestScore = max(bestScore, other.bestScore),
        bestGameLines = max(bestGameLines, other.bestGameLines),
        lines = max(lines, other.lines),
        pieces = max(pieces, other.pieces),
        games = max(games, other.games),
        gifts = max(gifts, other.gifts),
        biggestClear = max(biggestClear, other.biggestClear),
        bestStreak = max(bestStreak, other.bestStreak),
        days = days + other.days,
        celebrations = celebrations + other.celebrations,
        powerUpsUsed = powerUpsUsed + other.powerUpsUsed,
        devices = devices + other.devices,
        feats = feats + other.feats,
        game = if (otherGameWins) other.game else game,
    )

    companion object {
        /** The milestone celebration colours there are (Theme.celebrations on iOS). */
        const val CELEBRATION_COUNT = 7

        /** A day as "y-m-d", unpadded, in the device's time zone, as iOS writes it. */
        fun day(millis: Long, zone: TimeZone = TimeZone.getDefault()): String {
            val c = Calendar.getInstance(zone).apply { timeInMillis = millis }
            return "${c.get(Calendar.YEAR)}-${c.get(Calendar.MONTH) + 1}-${c.get(Calendar.DAY_OF_MONTH)}"
        }
    }
}
