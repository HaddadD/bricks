package ca.wilsonlam.bricks.game

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import java.io.File

/**
 * The Play Games catalog and the rules for earning it: the achievement section of
 * tests/main.swift, plus what Play Console accepts and the files that must agree with it.
 */
class AchievementsTest : Checks() {

    private var ps = PlayerStats()

    private fun feed(vararg events: GameEvent, day: String = "2026-10-30", device: String = "android") {
        for (e in events) ps = ps.record(e, device, day)
    }

    private fun done(a: Achievement) = a.isDone(ps)

    @Test
    fun catalog() {
        val all = Achievement.entries
        check(all.size == 44, "44 achievements on Android: iOS's 49 less the five device ones (${all.size})")
        check(all.none { it.rawValue.startsWith("device.") }, "no Play on iPhone/iPad/Mac/TV/Vision achievements")
        check(all.none { it.rawValue in setOf("direct_hit", "double_delivery", "device.watch") },
            "Direct Hit, Double Delivery and On Your Wrist stay gone")
        val total = all.sumOf { it.points }
        check(total == 880, "achievements total 880 points (got $total)")
        check(total <= Achievement.MAX_TOTAL_POINTS, "within Play Games' 1,000 points")
        check(all.all { it.points in 5..200 && it.points % 5 == 0 }, "every achievement is worth a multiple of 5, at most 200")
        check(all.map { it.rawValue }.toSet().size == all.size, "ids are unique")
        check(all.map { it.resourceName }.toSet().size == all.size, "resource names are unique")
        check(all.all { it.title.length <= 100 && it.goal.length <= 500 }, "names and goals fit Play Console's limits")
        check(all.all { Achievement.palette.containsKey(it.color) }, "every badge colour is in the palette")
        check(PlayerStats.CELEBRATION_COUNT == Palette.celebrationCount, "Light Show counts every celebration colour")
        check(Achievement.SCORE_100.vendorId == "ca.wilsonlam.bricks.score.100", "vendor ids are the Game Center ids")
        check(Achievement.GAME_LINES_50.resourceName == "achievement_game_lines_50", "resource names: dots become underscores")
        check(Achievement.HAMMER.resourceName == "achievement_power_hammer", "power-ups keep their prefix")
    }

    @Test
    fun incrementalSteps() {
        val incremental = Achievement.entries.filter { it.isIncremental }
        check(incremental.size == 25, "25 incremental achievements (${incremental.size})")
        check(incremental.all { it.totalSteps in 2..Achievement.MAX_STEPS }, "every incremental one has 2 to 10,000 steps")
        check(Achievement.entries.filter { !it.isIncremental }.all { it.totalSteps == 1 }, "standard ones are a single step")
        check(!Achievement.LINES_1.isIncremental && !Achievement.PIECES_1.isIncremental && !Achievement.GIFTS_1.isIncremental,
            "a goal of one is a standard achievement")
        check(Achievement.DOUBLE.let { !it.isIncremental } && !Achievement.PURIST.isIncremental && !Achievement.HAMMER.isIncremental,
            "one-off feats are standard achievements")
        check(Achievement.SCORE_25000.totalSteps == 2500, "Legend of the Grid counts its 25,000 points in steps of ten")
        check(Achievement.LINES_5000.totalSteps == 5000 && Achievement.GAMES_200.totalSteps == 200 &&
            Achievement.DAYS_30.totalSteps == 30 && Achievement.LIGHT_SHOW.totalSteps == 7, "steps are the goal")

        val s = PlayerStats(bestScore = 12_345, lines = 73, days = setOf("a", "b", "c"), celebrations = setOf(0, 3))
        check(Achievement.SCORE_25000.steps(s) == 1234, "12,345 points is 1,234 steps of Legend of the Grid")
        check(Achievement.SCORE_10000.steps(s) == 10_000 && Achievement.SCORE_10000.isDone(s), "steps are capped at the total")
        check(Achievement.SCORE_100.steps(s) == 100, "and so is every smaller score")
        check(Achievement.LINES_50.steps(s) == 50 && Achievement.LINES_250.steps(s) == 73, "lines count one step each")
        check(Achievement.DAYS_7.steps(s) == 3 && Achievement.LIGHT_SHOW.steps(s) == 2, "days and colours seen count too")
        check(Achievement.LINES_1.steps(s) == 1 && Achievement.DOUBLE.steps(s) == 0, "a standard one is 1 once earned, 0 before")
        check(Achievement.LIGHT_SHOW.percent(s) == 200.0 / 7, "percent still reads as Game Center's")
        check(Achievement.entries.all { it.steps(PlayerStats()) == 0 }, "nothing has progress on a fresh install")
    }

    @Test
    fun rulesEventByEvent() {
        // tests/main.swift's "Achievement rules, event by event".
        feed(GameEvent.Placed(0), GameEvent.Missed, GameEvent.Score(1))
        check(done(Achievement.PIECES_1) && !done(Achievement.LINES_1) && "android" in ps.devices,
            "a first piece earns First Brick and notes the device")
        feed(GameEvent.Placed(1), GameEvent.Cleared(1, 1, 0, 30, false, 42), GameEvent.Score(60))
        check(done(Achievement.LINES_1) && done(Achievement.DOUBLE) && done(Achievement.CROSSROADS) && !done(Achievement.TRIPLE),
            "a row and a column at once: Double and Crossroads")
        check(Achievement.LINES_50.percent(ps) == 4.0 && Achievement.LINES_50.steps(ps) == 2, "Tidy shows progress (2 of 50 lines)")
        repeat(4) { feed(GameEvent.Placed(2), GameEvent.Cleared(1, 0, 0, 20, false, 13)) }
        check(done(Achievement.STREAK_5) && Achievement.STREAK_10.steps(ps) == 5, "five clearing pieces in a row: On a Roll")
        feed(GameEvent.Placed(0), GameEvent.Missed)
        check(ps.game.streak == 0 && ps.bestStreak == 5, "a piece that clears nothing ends the streak, keeping the best")
        feed(GameEvent.Placed(3), GameEvent.Cleared(1, 0, 2, 74, true, 14))
        check(done(Achievement.CLOSE_CALL) && done(Achievement.CLEAN_SLATE), "a clear from a nearly full board that empties it")
        for (f in 4..8) feed(GameEvent.Placed(f), GameEvent.Missed)
        check(done(Achievement.FULL_SET), "all nine kinds of piece in one game: Full Set")
        feed(GameEvent.Score(2600))
        check(done(Achievement.PURIST) && done(Achievement.SCORE_2500) && !done(Achievement.SCORE_5000), "2,500 without power-ups: Purist")
        feed(GameEvent.UsedPowerUp("bomb", 9))
        check(done(Achievement.BOMB), "using the bomb: Kaboom")
        check("direct_hit" !in ps.feats, "nine bricks with one bomb earns nothing more (Direct Hit is gone)")
        for (p in listOf("hammer", "shuffle", "rotate", "undo")) feed(GameEvent.UsedPowerUp(p, 1))
        check(done(Achievement.TOOLBOX), "all five power-ups in one game: Toolbox")
        feed(GameEvent.Score(2700))
        check(ps.game.score == 2700, "a power-up after Purist doesn't take it back")
        feed(GameEvent.GiftClaimed(listOf(5, 5, 5, 5, 4)))
        check(!done(Achievement.FULLY_STOCKED) && done(Achievement.GIFTS_1), "one power-up short isn't Fully Stocked")
        feed(GameEvent.GiftClaimed(listOf(5, 5, 5, 5, 5)))
        check(done(Achievement.FULLY_STOCKED), "five of everything: Fully Stocked")
        feed(GameEvent.GameOver, GameEvent.NewGame)
        check(ps.games == 1 && ps.game == PlayerStats.GameStats(), "game over then a new game counts one game")
        feed(GameEvent.NewGame)
        check(ps.games == 1, "an untouched board doesn't count as a game")
        feed(GameEvent.Placed(0), GameEvent.NewGame)
        check(ps.games == 2, "an abandoned game with a piece on it counts")
        feed(GameEvent.Score(100))
        check(ps.bestScore == 2700, "a lower score doesn't lower the best")
        feed(GameEvent.Placed(0), day = "2026-10-31")
        check(ps.days.size == 2 && Achievement.DAYS_7.steps(ps) == 2, "a second day")
        for (i in 0 until 7) feed(GameEvent.Celebration(i))
        check(done(Achievement.LIGHT_SHOW), "every celebration colour: Light Show")
        check(Leaderboard.HIGH_SCORE.value(ps) == 100L && Leaderboard.LIFETIME_LINES.value(ps) == ps.lines.toLong(),
            "leaderboards take this game's score and lifetime lines")
        check(Leaderboard.BEST_MOVE.value(PlayerStats().record(GameEvent.Cleared(2, 0, 0, 40, false, 37), "android", "d")) == 37L,
            "Biggest Move is the most points one piece made")
    }

    @Test
    fun days() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        // 2026-03-05 23:30 UTC.
        val millis = 1_772_753_400_000L
        check(PlayerStats.day(millis, utc) == "2026-3-5", "days are written y-m-d, unpadded, as on iOS")
        check(PlayerStats.day(millis, java.util.TimeZone.getTimeZone("Asia/Tokyo")) == "2026-3-6", "in the device's time zone")
    }

    @Test
    fun statsSurviveARelaunch() {
        val s = PlayerStats(lines = 12, days = setOf("2026-1-1"), feats = setOf("cross"), game = PlayerStats.GameStats(score = 40, families = setOf(1, 2)))
        val back = PlayerProgress.decodeStats(PlayerProgress.encodeStats(s))
        check(back == s, "stats round-trip through their saved form")
        check(PlayerProgress.decodeStats("{\"lines\":3}") == PlayerStats(lines = 3), "a save missing fields reads with defaults")
        check(PlayerProgress.decodeStats("not stats") == null, "a garbled save reads as nothing")
    }

    /** The catalog as android/play-games/catalog.json lists it. */
    private fun expectedCatalog(): JsonObject = buildJsonObject {
        put("achievements", buildJsonArray {
            for (a in Achievement.entries) add(buildJsonObject {
                put("vendorId", a.vendorId)
                put("resourceName", a.resourceName)
                put("name", a.title)
                put("goal", a.goal)
                put("points", a.points)
                put("hidden", a.hidden)
                put("incremental", a.isIncremental)
                if (a.isIncremental) put("steps", a.totalSteps) else put("steps", JsonNull)
            })
        })
        put("leaderboards", buildJsonArray {
            for (b in Leaderboard.entries) add(buildJsonObject {
                put("vendorId", b.vendorId)
                put("resourceName", b.resourceName)
                put("name", b.title)
                put("description", b.description)
                put("order", "LARGER_IS_BETTER")
            })
        })
    }

    @Test
    fun catalogFileAndIds() {
        val file = File("../play-games/catalog.json")
        val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }
        val expected = expectedCatalog()
        // BRICKS_WRITE_CATALOG=1 ./gradlew test rewrites it from the enum.
        if (System.getenv("BRICKS_WRITE_CATALOG") == "1") {
            file.parentFile.mkdirs()
            file.writeText(pretty.encodeToString(JsonObject.serializer(), expected) + "\n")
        }
        val actual = runCatching { Json.parseToJsonElement(file.readText()) }.getOrNull()
        check(actual == expected, "play-games/catalog.json matches the catalog (BRICKS_WRITE_CATALOG=1 to rewrite it)")
        val listed = (actual as? JsonObject)?.get("achievements") as? JsonArray
        check(listed?.size == 44, "catalog.json lists 44 achievements")
        check(listed?.sumOf { ((it as JsonObject)["points"] as JsonPrimitive).content.toInt() } == 880, "worth 880 points")

        val ids = File("src/main/res/values/games-ids.xml").readText()
        val names = Regex("""<string name="([a-z0-9_]+)" translatable="false">""").findAll(ids).map { it.groupValues[1] }.toList()
        val wanted = listOf("game_services_project_id") + Achievement.entries.map { it.resourceName } + Leaderboard.entries.map { it.resourceName }
        check(names.sorted() == wanted.sorted(), "games-ids.xml has exactly the project id, every achievement and every leaderboard")
        check(Leaderboard.entries.map { it.resourceName } ==
            listOf("leaderboard_high_score", "leaderboard_most_lines_in_a_game", "leaderboard_biggest_move", "leaderboard_lifetime_lines"),
            "the four leaderboards")
    }
}
