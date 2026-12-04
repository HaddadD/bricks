package ca.wilsonlam.bricks.game

import org.junit.Test

/** Play Games as the game drives it: what gets reported when, and the placeholder switch. */
class PlayGamesTest : Checks() {

    /** Records every call, like Play Games would receive them. */
    class FakeGames(override var isSignedIn: Boolean = true) : GamesService {
        val steps = LinkedHashMap<Achievement, Int>()
        val unlocked = ArrayList<Achievement>()
        val scores = ArrayList<Pair<Leaderboard, Long>>()
        var calls = 0
        override fun setSteps(achievement: Achievement, steps: Int) { calls++; this.steps[achievement] = steps }
        override fun unlock(achievement: Achievement) { calls++; unlocked.add(achievement) }
        override fun submitScore(leaderboard: Leaderboard, value: Long) { calls++; scores.add(leaderboard to value) }
    }

    private val day = 1_772_753_400_000L

    @Test
    fun placeholdersSwitchPlayGamesOff() {
        check(!PlayGamesConfig.isConfigured("REPLACE_ME"), "the placeholder project id leaves Play Games off")
        check(!PlayGamesConfig.isConfigured("") && !PlayGamesConfig.isConfigured(null), "so does a blank one")
        check(!PlayGamesConfig.isConfigured("000000000000"), "and zeros")
        check(!PlayGamesConfig.isConfigured("12345"), "and something too short to be a project id")
        check(!PlayGamesConfig.isConfigured("1234567890ab"), "and anything that isn't a number")
        check(PlayGamesConfig.isConfigured("123456789012") && PlayGamesConfig.isConfigured(" 987654321098 "),
            "a numeric project id switches it on")
        check(PlayGamesConfig.isPlaceholder("REPLACE_ME") && PlayGamesConfig.isPlaceholder("") && PlayGamesConfig.isPlaceholder(null),
            "placeholder achievement ids are recognised")
        check(!PlayGamesConfig.isPlaceholder("CgkIxxxxxxxxEAIQAQ"), "real ones aren't")
        val ids = java.io.File("src/main/res/values/games-ids.xml").readText()
        val project = Regex("""name="game_services_project_id"[^>]*>([^<]*)<""").find(ids)?.groupValues?.get(1)
        check(PlayGamesConfig.isConfigured(project), "games-ids.xml carries the real project id, so Play Games is on")
        val values = Regex("""<string name="([^"]+)"[^>]*>([^<]*)<""").findAll(ids).map { it.groupValues[1] to it.groupValues[2] }.toList()
        check(values.size == 49, "games-ids.xml has the project id, 44 achievements and 4 leaderboards (got ${values.size})")
        check(values.none { (_, v) -> PlayGamesConfig.isPlaceholder(v) }, "and no placeholder is left in it")
        check(NoGames.let { !it.isSignedIn }, "with Play Games off nothing is ever signed in")
    }

    @Test
    fun offlineAndSignedOut() {
        // Play Games off or signed out: the game plays, stats are kept, nothing is sent.
        val games = FakeGames(isSignedIn = false)
        val m = fresh()
        val p = PlayerProgress(store, clock, games, now = { day })
        p.attach(m)
        clearLine(m, 0)
        pump(1.0)
        check(games.calls == 0, "signed out, nothing goes to Play Games")
        check(p.stats.lines == 1 && p.stats.pieces == 1, "but the stats are kept")
        check(PlayerProgress(store, clock, NoGames).stats == p.stats, "and saved, so a relaunch has them")
        check(Achievement.LINES_1 in p.earnedThisGame && Achievement.PIECES_1 in p.earnedThisGame,
            "the game-over card still knows what this game earned")
    }

    @Test
    fun reportingAndSignIn() {
        val games = FakeGames(isSignedIn = false)
        val m = fresh()
        val p = PlayerProgress(store, clock, games, sentStore = MemoryStore(), now = { day })
        p.attach(m)
        clearLine(m, 0)
        clearLine(m, 1)
        pump(1.0)
        check(games.calls == 0, "nothing sent before signing in")

        // Signing in sends everything so far (GameCenter.authenticated on iOS).
        games.isSignedIn = true
        p.resync()
        check(Achievement.LINES_1 in games.unlocked && Achievement.PIECES_1 in games.unlocked,
            "after sign-in the earned standard achievements are unlocked")
        check(games.steps[Achievement.LINES_50] == 2 && games.steps[Achievement.PIECES_500] == 2,
            "and incremental progress goes up as steps (${games.steps})")
        check(games.steps[Achievement.SCORE_100] == m.score, "score achievements count points (${games.steps[Achievement.SCORE_100]} vs ${m.score})")
        check(Achievement.DOUBLE !in games.unlocked && Achievement.PURIST !in games.unlocked, "nothing unearned is unlocked")
        check(games.steps.values.all { it > 0 } && Achievement.LINES_5000 in games.steps, "every step count sent is real progress")

        // Later progress is batched: a burst of events goes out once, after half a second.
        val before = games.calls
        val statsBefore = p.stats
        clearLine(m, 2)
        check(games.calls == before, "a report waits a moment for the rest of the turn")
        pump(1.0)
        check(games.steps[Achievement.LINES_50] == 3, "then sends the new step count")
        val sentOnce = games.calls - before
        val moved = Achievement.entries.count { it.steps(p.stats) != it.steps(statsBefore) }
        check(sentOnce == moved && moved > 0, "only what moved is sent, once ($sentOnce calls for $moved achievements)")
        check(games.unlocked.count { it == Achievement.LINES_1 } == 1, "an achievement already unlocked isn't sent again")

        // Signing in again (or another account) sends it all again; Play Games ignores repeats.
        val again = games.calls
        p.resync()
        check(games.calls > again, "a fresh sign-in resends all the progress")
    }

    @Test
    fun leaderboards() {
        val games = FakeGames()
        val m = fresh()
        val p = PlayerProgress(store, clock, games, sentStore = MemoryStore(), now = { day })
        p.attach(m)
        clearLine(m, 0)
        check(games.scores.isEmpty(), "scores wait for the game to end")
        p.checkpoint()
        check(games.scores.map { it.first }.toSet() == Leaderboard.entries.toSet(), "going to the background submits all four boards")
        check(games.scores.first { it.first == Leaderboard.HIGH_SCORE }.second == m.score.toLong(), "High Score is this game's score")
        check(games.scores.first { it.first == Leaderboard.GAME_LINES }.second == 1L, "Most Lines in a Game counts this game's lines")
        check(games.scores.first { it.first == Leaderboard.BEST_MOVE }.second == 11L, "Biggest Move is the best piece (1 + 10 cleared)")
        check(games.scores.first { it.first == Leaderboard.LIFETIME_LINES }.second == 1L, "Lifetime Lines is the running total")

        games.scores.clear()
        m.newGame()
        check(games.scores.any { it.first == Leaderboard.HIGH_SCORE && it.second > 0 }, "an abandoned game's score still goes up, before the reset")
        games.scores.clear()
        p.checkpoint()
        check(games.scores.map { it.first } == listOf(Leaderboard.LIFETIME_LINES), "an empty new game submits only the lifetime total")

        // Game over submits too: a full board, and a shuffle that can't help.
        games.scores.clear()
        for (r in 0 until 10) for (c in 0 until 10) m.testSetCell(r, c, 0)
        m.testSetPowerUp(PowerUp.SHUFFLE, 1)
        m.tapPowerUp(PowerUp.SHUFFLE)
        check(m.isGameOver, "the game is lost")
        check(games.scores.any { it.first == Leaderboard.LIFETIME_LINES }, "game over submits the boards")
    }

    @Test
    fun earnedThisGame() {
        val m = fresh()
        val p = PlayerProgress(store, clock, NoGames, now = { day })
        p.attach(m)
        var heard = 0
        p.onChange = { heard++ }
        clearLine(m, 0)
        check(p.earnedThisGame.containsAll(listOf(Achievement.PIECES_1, Achievement.LINES_1)), "this game's achievements are listed")
        check(heard > 0, "and the card hears about them")
        val count = p.earnedThisGame.size
        clearLine(m, 1)
        check(p.earnedThisGame.size == count, "an achievement is listed once")
        m.newGame()
        check(p.earnedThisGame.isEmpty(), "a new game starts the list over")
    }

    @Test
    fun bestScoreFromBefore() {
        store.putInt(GameModel.BEST_KEY, 3000)
        val m = model()
        val p = PlayerProgress(store, clock, NoGames)
        p.attach(m)
        check(p.stats.bestScore == 3000, "a best score from before achievements counts towards them")
        check(Achievement.SCORE_2500.isDone(p.stats) && !Achievement.SCORE_5000.isDone(p.stats), "High Roller, not Brick Star")
    }
}
