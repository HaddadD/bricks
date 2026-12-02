package ca.wilsonlam.bricks.game

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Google Play Games as the game sees it. The app's implementation (PlayGames.kt) talks to
 * the Play Games SDK; the tests use a recording fake. Every call is fire-and-forget.
 */
interface GamesService {
    val isSignedIn: Boolean
    /** An incremental achievement's progress. Idempotent, and Play Games caps it at the total. */
    fun setSteps(achievement: Achievement, steps: Int)
    fun unlock(achievement: Achievement)
    fun submitScore(leaderboard: Leaderboard, value: Long)
}

/** Play Games switched off: placeholder ids, or the JVM tests. Nothing is sent anywhere. */
object NoGames : GamesService {
    override val isSignedIn = false
    override fun setSteps(achievement: Achievement, steps: Int) {}
    override fun unlock(achievement: Achievement) {}
    override fun submitScore(leaderboard: Leaderboard, value: Long) {}
}

/** Whether games-ids.xml holds real Play Console values yet. */
object PlayGamesConfig {
    /**
     * A Play Games project id is the number Play Console shows (e.g. "123456789012").
     * Anything else — the "REPLACE_ME" placeholder, a blank, zeros — means Play Games
     * isn't set up, and the app leaves the SDK alone entirely.
     */
    fun isConfigured(appId: String?): Boolean {
        val id = appId?.trim() ?: return false
        return id.length >= 6 && id.all { it in '0'..'9' } && id.any { it != '0' }
    }

    /** An achievement or leaderboard id still waiting for its real value. */
    fun isPlaceholder(id: String?): Boolean = id.isNullOrBlank() || id.startsWith("REPLACE_ME")
}

/**
 * Keeps the player's stats from the game's events, saves them, and passes achievement
 * progress and leaderboard scores on to Play Games. Port of PlayerProgress in
 * GameCenter.swift. Works the same signed out: progress is kept locally and reported in
 * full once the player signs in ([resync]).
 */
class PlayerProgress(
    private val store: KeyValueStore,
    private val scheduler: Scheduler,
    var games: GamesService = NoGames,
    /** Bookkeeping of what Play Games has been sent; kept apart so it isn't backed up. */
    private val sentStore: KeyValueStore = store,
    private val now: () -> Long = System::currentTimeMillis,
    private val device: String = "android",
) {
    companion object {
        const val STATS_KEY = "bricks.playerStats"
        const val SENT_KEY = "bricks.pgs.sent"
        /** A burst of events (a clear, a gift, a score) goes out as one report. */
        const val REPORT_DELAY_MS = 500L

        private val json = Json { ignoreUnknownKeys = true }
        private val sentSerializer = MapSerializer(String.serializer(), Int.serializer())

        fun decodeStats(data: String?): PlayerStats? =
            data?.let { runCatching { json.decodeFromString(PlayerStats.serializer(), it) }.getOrNull() }

        fun encodeStats(stats: PlayerStats): String = json.encodeToString(PlayerStats.serializer(), stats)
    }

    var stats: PlayerStats = decodeStats(store.getString(STATS_KEY)) ?: PlayerStats()
        private set

    /** Achievements completed since this game started, for the game-over card. */
    var earnedThisGame: List<Achievement> = emptyList()
        private set

    /** Hears every change to [earnedThisGame]. */
    var onChange: (() -> Unit)? = null

    /** Steps last sent for each achievement, so only progress goes out. */
    private val sent: MutableMap<String, Int> =
        sentStore.getString(SENT_KEY)?.let { runCatching { json.decodeFromString(sentSerializer, it) }.getOrNull() }
            ?.toMutableMap() ?: mutableMapOf()

    private var reportToken = 0

    /**
     * Starts listening to the game. A best score from before achievements existed still
     * counts towards the score ones.
     */
    fun attach(model: GameModel) {
        stats = stats.copy(bestScore = maxOf(stats.bestScore, model.best), game = stats.game.copy(score = model.score))
        save()
        val previous = model.onEvent
        model.onEvent = { event -> previous?.invoke(event); record(event) }
        report()
    }

    fun record(event: GameEvent) {
        // An abandoned game's scores still go on the leaderboards, before they're reset.
        if (event == GameEvent.NewGame) submitScores()

        val before = Achievement.entries.filter { it.isDone(stats) }.toSet()
        stats = stats.record(event, device, PlayerStats.day(now()))
        val newlyEarned = Achievement.entries.filter { it !in before && it.isDone(stats) }

        when (event) {
            GameEvent.NewGame -> earnedThisGame = emptyList()
            GameEvent.GameOver -> submitScores()
            else -> Unit
        }
        if (newlyEarned.isNotEmpty() || event == GameEvent.NewGame) {
            earnedThisGame = earnedThisGame + newlyEarned
            onChange?.invoke()
        }
        save()
        report()
    }

    /** Going to the background: put the game so far on the leaderboards. */
    fun checkpoint() = submitScores()

    /**
     * Takes stats merged with another device's (the Saved Games snapshot), then reports
     * whatever that completed.
     */
    fun adopt(merged: PlayerStats) {
        if (merged == stats) return
        stats = merged
        save()
        report()
    }

    /**
     * Just signed in: send every achievement's progress again, whatever was sent before
     * (it may have been another account, or lost offline). setSteps and unlock are
     * idempotent, so resending costs nothing. Port of GameCenter.authenticated().
     */
    fun resync() {
        sent.clear()
        sendAchievements()
        submitScores()
    }

    /** Debounced: the next [REPORT_DELAY_MS] of events go out together. */
    private fun report() {
        if (!games.isSignedIn) return
        reportToken += 1
        val token = reportToken
        scheduler.after(REPORT_DELAY_MS) {
            if (token == reportToken) sendAchievements()
        }
    }

    private fun sendAchievements() {
        if (!games.isSignedIn) return
        var changed = false
        for (a in Achievement.entries) {
            val steps = a.steps(stats)
            if (steps <= 0 || steps <= (sent[a.rawValue] ?: 0)) continue
            if (a.isIncremental) games.setSteps(a, steps) else games.unlock(a)
            sent[a.rawValue] = steps
            changed = true
        }
        if (changed) sentStore.putString(SENT_KEY, json.encodeToString(sentSerializer, sent))
    }

    private fun submitScores() {
        if (!games.isSignedIn) return
        for (board in Leaderboard.entries) {
            val value = board.value(stats)
            if (value > 0) games.submitScore(board, value)
        }
    }

    private fun save() = store.putString(STATS_KEY, encodeStats(stats))
}
