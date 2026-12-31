package ca.wilsonlam.bricks.game

import ca.wilsonlam.bricks.update.PlayMove
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.IOException

/**
 * The worldwide board: the game's counters, signing in with Play Games, the client's
 * handling of every server answer, and the switch from the GitHub copy to Google Play's.
 */
class WorldwideTest : Checks() {

    // MARK: - Counters

    private fun timedModel() = GameModel(store, clock, now = { clock.now })

    @Test
    fun counters() {
        val finished = ArrayList<FinishedGame>()
        val m = timedModel()
        val live = mutableListOf<FinishedGame>()
        m.onProgress = { live.add(it) }
        m.onFinished = { finished.add(it) }
        m.newGame()
        for (power in PowerUp.entries) m.testSetPowerUp(power, 0)
        val firstId = m.run?.gameId
        check(firstId != null, "a new game starts counting")

        m.testSetTray(tray(piece(bar(5)), piece(bar(5)), piece(bar(2))))
        clock.pump(3.0)
        m.place(0, 0, 0)
        clock.pump(4.0)
        m.place(1, 0, 5)        // completes row 0
        pump()
        check(live.last().gameId == firstId && live.last().lines == 1 && finished.isEmpty(), "progress after a clear")
        check(m.run?.moves == 2, "every placement counts (${m.run?.moves})")
        check(m.run?.lines == 1, "every line counts (${m.run?.lines})")

        m.testSetPowerUp(PowerUp.UNDO, 1)
        m.tapPowerUp(PowerUp.UNDO)
        check(m.run?.moves == 2 && m.run?.lines == 1, "an undo doesn't take moves or lines back")

        clock.pump(600.0)       // a ten-minute break
        m.place(2, 5, 0)
        pump()
        val active = m.run?.activeMillis ?: 0
        check(active in 3_000L + 4_000 + GameModel.MAX_IDLE_MS..3_000L + 4_000 + GameModel.MAX_IDLE_MS + 1_500, "a long break counts as two minutes ($active)")

        val relaunched = timedModel()
        check(relaunched.run == m.run, "the counters survive a relaunch")

        // Abandoning a game with moves hands it over once.
        m.newGame()
        check(finished.size == 1, "an abandoned game goes to the board (${finished.size})")
        val g = finished.first()
        check(g.gameId == firstId && g.moves == 3 && g.lines == 1, "with its id and counters")
        check(g.durationSeconds == active / 1000 || g.durationSeconds == (active + 600) / 1000, "and its play time in seconds (${g.durationSeconds})")
        check(m.run?.gameId != firstId && m.run?.moves == 0, "a new game gets a new id and fresh counters")
        m.newGame()
        check(finished.size == 1, "a game with no moves isn't sent")

        // Game over hands it over once; starting again doesn't send it twice.
        for (power in PowerUp.entries) m.testSetPowerUp(power, 0)
        // Two free squares in every row and column, never side by side: two singles go
        // down without clearing anything, and the two-bar then fits nowhere.
        fillBoardExcept(m, (0 until 10).flatMap { listOf(it to it, it to (it + 5) % 10) })
        m.testSetTray(tray(piece(bar(1)), piece(bar(1)), piece(bar(2))))
        m.place(0, 0, 0)
        pump()
        m.place(1, 1, 1)
        pump()
        check(m.isGameOver, "the board is full (tray ${m.tray.map { it?.shape?.cellCount }}, run ${m.run})")
        check(finished.size == 2 && finished[1].moves == 2, "game over sends the game (${finished.size})")
        m.newGame()
        check(finished.size == 2, "and starting again doesn't send it twice")
    }

    @Test
    fun oldSavesAndFirstLaunch() {
        val first = timedModel()
        check(first.run != null, "a first launch's game counts from the start")
        first.testSetTray(tray(piece(bar(2)), null, null))
        first.place(0, 0, 0)
        pump()

        // A save from 1.1.2 has no counters: that game can never be sent.
        store.putString(GameModel.SAVE_KEY, store.getString(GameModel.SAVE_KEY)!!.replace(Regex(""","run":\{[^}]*\}"""), ""))
        val finished = ArrayList<FinishedGame>()
        val old = timedModel()
        old.onFinished = { finished.add(it) }
        check(old.run == null, "an older save has no counters")
        old.testSetTray(tray(piece(bar(2)), null, null))
        old.place(0, 0, 0)
        pump()
        old.newGame()
        check(finished.isEmpty(), "so it isn't sent")
    }

    // MARK: - The client

    private class FakeServer : WorldwideHttp {
        val requests = ArrayList<Triple<String, String, String?>>()
        val replies = ArrayDeque<HttpReply?>()   // null: offline
        override fun send(method: String, path: String, body: String?): HttpReply {
            requests.add(Triple(method, path, body))
            return replies.removeFirstOrNull() ?: throw IOException("offline")
        }
        val signIns get() = requests.filter { it.second == "/v1/players" }
        val scores get() = requests.filter { it.second == "/v1/scores" }
    }

    private object Inline : WorldwideWorker {
        /** Every wait asked for, in milliseconds; the wait itself is skipped. */
        val waits = ArrayList<Long>()
        override fun background(work: () -> Unit) = work()
        override fun main(action: () -> Unit) = action()
        override fun mainAfter(delayMillis: Long, action: () -> Unit) { waits.add(delayMillis); action() }
    }

    /** Play Games' server auth codes: [code] each time (null: Play Games gave none). */
    private class FakeAuth(var code: String? = "AUTH-CODE") : WorldwideAuth {
        var asked = 0
        override fun authCode(done: (String?) -> Unit) { asked++; done(code) }
    }

    private val id = "Zq3k9V0b0x2WmS8pQf1aLg"
    private val other = "Other0000000000000000A"
    private var nowMs = 1_764_676_800_000L
    private fun client(server: FakeServer, auth: WorldwideAuth? = FakeAuth()) =
        Worldwide(store, server, auth, Inline, "1.2 (6)", now = { nowMs })

    private fun welcome(playerId: String = id, nickname: String = "Brick Layer") =
        HttpReply(200, """{"playerId":"$playerId","nickname":"$nickname"}""")

    /** A client signed in to Play Games and to the board as [id]. */
    private fun signedIn(server: FakeServer): Worldwide {
        val w = client(server)
        server.replies.add(welcome())
        w.playGamesStatus(true)
        return w
    }

    private fun game(n: Int = 1, endedAt: Long = 1_764_676_700L) =
        FinishedGame("GAME-$n", score = 500, lines = 20, moves = 50, durationSeconds = 300, endedAt = endedAt)

    private fun body(s: String?) = Json.parseToJsonElement(s!!).jsonObject
    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content

    private val accepted = HttpReply(201, """{"accepted":true,"verified":true}""")

    @Test
    fun signingIn() {
        check(!Worldwide.isServerClientId("REPLACE_WITH_WEB_CLIENT_ID") && !Worldwide.isServerClientId(" "),
            "the placeholder client ID means no sign-in")
        check(Worldwide.isServerClientId("1017526365047-abc.apps.googleusercontent.com"), "a real one does")

        val server = FakeServer()
        val auth = FakeAuth()
        val w = client(server, auth)
        check(w.canSignIn && !w.signedIn && server.requests.isEmpty(), "nothing is sent before Play Games says who's signed in")

        server.replies.add(welcome())
        var changes = 0
        w.onChange = { changes++ }
        w.playGamesStatus(true)
        val req = server.signIns.single()
        check(req.first == "POST", "signing in is POST /v1/players")
        val b = body(req.third)
        val identity = b["identity"] as JsonObject
        check(b.text("platform") == "android" && identity.text("kind") == "playgames" && identity.text("authCode") == "AUTH-CODE",
            "with the platform and the Play Games server auth code ($b)")
        check(b["playerId"] == null, "and no player ID when there's none from before")
        check(w.signedIn && w.identity == WorldwideIdentity(id, "Brick Layer"), "the board's answer is kept")
        check(changes > 0, "and the screen hears of it")
        check(client(server).identity.playerId == id, "the player survives a relaunch")

        // Coming back: no second sign-in in the same run.
        w.playGamesStatus(true)
        check(server.signIns.size == 1 && auth.asked == 1, "once per run (${server.signIns.size})")

        // Signed out: nothing more; signed in again: a fresh sign-in, which follows a new name.
        w.playGamesStatus(false)
        check(!w.signedIn && w.playGamesSignedIn == false, "signed out of Play Games, off the board")
        server.replies.add(welcome(nickname = "New Name"))
        w.playGamesStatus(true)
        check(server.signIns.size == 2 && body(server.signIns.last().third).text("playerId") == id, "signing in again offers the stored player")
        check(w.identity.nickname == "New Name", "a changed Play Games name is picked up")

        // A relaunch signs in again, to pick up a changed name.
        val relaunched = client(server)
        server.replies.add(welcome(nickname = "Newer"))
        relaunched.playGamesStatus(true)
        check(server.signIns.size == 3 && relaunched.identity.nickname == "Newer", "every launch signs in once")
    }

    @Test
    fun signInTrouble() {
        // No code from Play Games: nothing sent; tried again on the next resume.
        var server = FakeServer()
        val auth = FakeAuth(code = null)
        var w = client(server, auth)
        w.playGamesStatus(true)
        check(server.requests.isEmpty() && !w.signedIn && !w.signInFailed, "no code, no request")
        auth.code = "AUTH-CODE"
        server.replies.add(welcome())
        w.playGamesStatus(true)
        check(w.signedIn, "the next resume tries again")

        // Offline, then 503 identity_unavailable: next resume.
        store.values.clear()
        server = FakeServer()
        w = client(server)
        w.playGamesStatus(true)
        check(!w.signedIn && !w.signInFailed && server.signIns.size == 1, "offline: not signed in, not failed")
        server.replies.add(HttpReply(503, """{"error":"identity_unavailable"}"""))
        w.playGamesStatus(true)
        check(!w.signedIn && !w.signInFailed && server.signIns.size == 2, "503: tried on resume, not failed")
        server.replies.add(welcome())
        w.playGamesStatus(true)
        check(w.signedIn, "and goes through when Google answers")

        // 429: waits as asked.
        store.values.clear()
        server = FakeServer()
        w = client(server)
        server.replies.add(HttpReply(429, """{"error":"rate_limited","retryAfter":30}"""))
        w.playGamesStatus(true)
        w.playGamesStatus(true)
        check(server.signIns.size == 1, "rate limited: no retry before the wait is over")
        nowMs += 31_000
        server.replies.add(welcome())
        w.playGamesStatus(true)
        check(server.signIns.size == 2 && w.signedIn, "then tries again")

        // 401 invalid_identity: not again until the next launch, and the sheet says so.
        for (refusal in listOf(HttpReply(401, """{"error":"invalid_identity"}"""), HttpReply(400, """{"error":"bad_request"}"""))) {
            store.values.clear()
            server = FakeServer()
            w = client(server)
            server.replies.add(refusal)
            w.playGamesStatus(true)
            w.playGamesStatus(true)
            w.playGamesStatus(false)
            w.playGamesStatus(true)
            check(server.signIns.size == 1 && !w.signedIn && w.signInFailed, "${refusal.code}: no retry in this run (${server.signIns.size})")
            server.replies.add(welcome())
            val next = client(server)
            next.playGamesStatus(true)
            check(next.signedIn && !next.signInFailed, "${refusal.code}: the next launch tries again")
        }

        // Without Play Games or a client ID: read-only, nothing sent.
        store.values.clear()
        server = FakeServer()
        w = client(server, auth = null)
        w.playGamesStatus(true)
        w.submit(game())
        check(!w.canSignIn && !w.signedIn && server.requests.isEmpty() && w.pendingCount == 0, "no auth: the board is read-only")
    }

    @Test
    fun aPlayerFromTheNicknameBoard() {
        // 1.2.1 joined with a nickname, and left a game waiting (the player ID in its body).
        store.putString(Worldwide.IDENTITY_KEY, """{"playerId":"$id","nickname":"Old Nick","changedAt":100}""")
        store.putString(Worldwide.QUEUE_KEY, """[{"body":"{\"playerId\":\"$id\",\"platform\":\"android\",\"appVersion\":\"1.2.1 (7)\",\"score\":900,\"lines\":30,\"moves\":80,\"durationSeconds\":400,\"gameId\":\"OLD-1\",\"endedAt\":1764676000,\"proof\":{\"kind\":\"none\"}}","attempts":1}]""")
        store.putString(Worldwide.OLD_NOTICE_KEY, "UNVERIFIED")
        val server = FakeServer()
        val w = client(server)
        check(w.identity.playerId == id && !w.signedIn, "the old player is read, but isn't on the board until signed in")
        check(!store.contains(Worldwide.OLD_NOTICE_KEY), "the old notice is cleared")
        w.flush()
        check(server.requests.isEmpty() && w.pendingCount == 1, "nothing goes before signing in")

        server.replies.add(welcome(nickname = "Gamer Name"))
        server.replies.add(accepted)
        w.playGamesStatus(true)
        check(body(server.signIns.single().third).text("playerId") == id, "signing in offers the old player, to carry them over")
        check(w.identity == WorldwideIdentity(id, "Gamer Name"), "carried over under the Play Games name")
        val sent = body(server.scores.single().third)
        check(sent.text("playerId") == id && sent.text("gameId") == "OLD-1" && sent["proof"] == null, "the waiting game goes, without a proof ($sent)")
        check(w.pendingCount == 0, "and is done")
    }

    @Test
    fun anotherAccountDoesNotGetTheGames() {
        val server = FakeServer()
        val w = signedIn(server)
        w.submit(game(1))                 // offline: waits, recorded as [id]
        check(w.pendingCount == 1, "kept for later")
        w.playGamesStatus(false)
        w.submit(game(2))
        check(w.pendingCount == 1, "signed out of Play Games: a game isn't kept for the board")
        w.flush()
        check(server.scores.size == 1, "and nothing is sent while signed out")

        // Someone else signs in to Play Games on this device.
        server.replies.add(welcome(playerId = other, nickname = "Someone Else"))
        w.playGamesStatus(true)
        check(w.identity.playerId == other && w.pendingCount == 0, "the first player's waiting game is dropped, not posted to the second")
        check(server.scores.size == 1, "and never sent")
    }

    @Test
    fun gamesBeforeTheBoardAnswers() {
        // Signed in to Play Games, the board not reached yet: the game waits for whoever it is.
        val server = FakeServer()
        val w = client(server)
        w.playGamesStatus(true)          // offline
        w.submit(game(1))
        check(w.pendingCount == 1 && server.scores.isEmpty(), "kept while the board can't be reached")
        server.replies.add(welcome())
        server.replies.add(accepted)
        w.playGamesStatus(true)
        check(w.pendingCount == 0 && body(server.scores.single().third).text("playerId") == id, "sent once signed in, as that player")
    }

    @Test
    fun liveScores() {
        val server = FakeServer()
        val w = signedIn(server)
        val first = game()
        w.progress(first)
        w.progress(first.copy(score = 510, endedAt = first.endedAt + 10))
        w.progress(first.copy(score = 520, endedAt = first.endedAt + 60))
        val live = server.requests.filter { it.second == "/v1/progress" }
        check(live.size == 2 && w.pendingCount == 0, "offline snapshots are throttled and never block finals")
        val data = body(live.last().third)
        check(data.text("playerId") == id && data.text("savedAt") != null && "endedAt" !in data, "signed live payload")
        server.replies.add(accepted)
        w.submit(first)
        check(server.scores.size == 1, "final game still posts")
        w.playGamesStatus(false)
        w.progress(game(2))
        check(server.requests.last().second == "/v1/scores", "no signed-out progress")
    }

    @Test
    fun submitting() {
        val server = FakeServer()
        val w = signedIn(server)
        server.replies.add(accepted)
        w.submit(game())
        val sent = body(server.scores.single().third)
        check(sent.keys == setOf("playerId", "platform", "appVersion", "score", "lines", "moves", "durationSeconds", "gameId", "endedAt"),
            "the game and nothing else: no proof (${sent.keys})")
        check(sent.text("playerId") == id && sent.text("platform") == "android" && sent.text("appVersion") == "1.2 (6)" && sent.text("score") == "500",
            "as this player, on android, with the app version")
        check(w.pendingCount == 0, "and it's done")

        // Duplicate: already on the board.
        server.replies.add(HttpReply(409, """{"error":"duplicate_game"}"""))
        w.submit(game(2))
        check(w.pendingCount == 0, "a duplicate counts as sent")

        // Offline, then too soon, then through.
        w.submit(game(3))
        check(w.pendingCount == 1, "offline: kept for later")
        server.replies.add(HttpReply(429, """{"error":"too_soon"}""", 5))
        w.flush()
        check(w.pendingCount == 1, "too soon: kept for later")
        check(client(server).pendingCount == 1, "the waiting game survives a relaunch")
        server.replies.add(accepted)
        w.flush()
        check(w.pendingCount == 0, "and goes when it can")

        // Implausible: never going to be taken.
        server.replies.add(HttpReply(422, """{"error":"implausible","reason":"too_fast"}"""))
        w.submit(game(4))
        check(w.pendingCount == 0, "422: dropped")

        // Server trouble: retried, then given up on.
        repeat(Worldwide.MAX_ATTEMPTS) { server.replies.add(HttpReply(500, "")) }
        w.submit(game(5))
        repeat(Worldwide.MAX_ATTEMPTS - 1) { w.flush() }
        check(w.pendingCount == 1, "500s: kept to retry")
        w.flush()
        check(w.pendingCount == 0, "given up after ${Worldwide.MAX_ATTEMPTS} tries")

        // A game too old for the board is dropped without asking.
        nowMs += 8L * 24 * 3600 * 1000
        val before = server.requests.size
        w.submit(game(6))
        check(w.pendingCount == 0 && server.requests.size == before, "games over 7 days old are dropped")

        // Unplayable games aren't sent at all.
        w.submit(game(7, endedAt = nowMs / 1000).copy(score = 0))
        check(server.requests.size == before && w.pendingCount == 0, "a zero score isn't sent")
    }

    @Test
    fun signinRequiredAndUnknownPlayer() {
        // 403 signin_required: sign in again, offering the player, and try once more.
        var server = FakeServer()
        var w = signedIn(server)
        server.replies.add(HttpReply(403, """{"error":"signin_required"}"""))
        server.replies.add(welcome())
        server.replies.add(accepted)
        w.submit(game(1))
        check(server.signIns.size == 2 && body(server.signIns.last().third).text("playerId") == id, "403: signs in again with the stored player")
        check(server.scores.size == 2 && w.pendingCount == 0 && w.signedIn, "and the game goes on the second try")

        // A later 403, after games went up again, is a new problem: it signs in again too.
        // Refused straight after that sign-in, it waits for the next launch, and says so.
        server.replies.add(HttpReply(403, """{"error":"signin_required"}"""))
        server.replies.add(welcome())
        server.replies.add(HttpReply(403, """{"error":"signin_required"}"""))
        w.submit(game(2))
        check(server.signIns.size == 3, "a 403 after a game went up signs in again (${server.signIns.size})")
        check(w.pendingCount == 1 && w.signInFailed && !w.signedIn, "a 403 straight after signing in again stops for this run")
        w.playGamesStatus(true)
        w.flush()
        check(server.requests.size == 7, "with nothing more sent (${server.requests.size})")

        // 404 unknown_player: the player is forgotten and the board signed in to afresh.
        store.values.clear()
        server = FakeServer()
        w = signedIn(server)
        server.replies.add(HttpReply(404, """{"error":"unknown_player"}"""))
        server.replies.add(welcome(playerId = other, nickname = "Fresh"))
        server.replies.add(accepted)
        w.submit(game(3))
        check(body(server.signIns.last().third)["playerId"] == null, "404: signs in again without the lost player")
        check(w.identity.playerId == other && w.signedIn, "and takes the new one")
        check(w.pendingCount == 0 && server.scores.size == 2, "the game goes up as the new player")
        check(body(server.scores.last().third).text("playerId") == other, "under the new player's ID")
    }

    @Test
    fun aQueueWaitsOutTooSoon() {
        val server = FakeServer()
        val w = signedIn(server)
        // Three games played offline.
        for (n in 1..3) w.submit(game(20 + n))
        check(w.pendingCount == 3, "three games wait")

        // Back online: the first goes, the second is too soon, then waits and goes, and so on.
        Inline.waits.clear()
        server.replies.addAll(listOf(
            accepted,
            HttpReply(429, """{"error":"too_soon","retryAfter":5}""", 5),
            accepted,
            HttpReply(429, """{"error":"too_soon","retryAfter":60}"""),
            accepted,
        ))
        w.flush()
        check(w.pendingCount == 0, "every waiting game goes in one go (${w.pendingCount} left)")
        check(Inline.waits == listOf(5_000L, Worldwide.MAX_WAIT_SECONDS * 1000),
            "waiting as asked (header or body), but never more than ${Worldwide.MAX_WAIT_SECONDS} s (${Inline.waits})")

        // Too soon again and again (another device posting too): the rest waits for next time.
        w.submit(game(30))   // offline: waits
        Inline.waits.clear()
        repeat(Worldwide.MAX_TOO_SOON + 1) { server.replies.add(HttpReply(429, """{"error":"too_soon"}""", 5)) }
        server.replies.add(accepted)
        w.flush()
        check(w.pendingCount == 1 && Inline.waits.size == Worldwide.MAX_TOO_SOON,
            "gives up after ${Worldwide.MAX_TOO_SOON} waits (${Inline.waits.size}), keeping the game")
        w.flush()
        check(w.pendingCount == 0, "and sends it on the next flush")
    }

    @Test
    fun boards() {
        val server = FakeServer()
        val w = signedIn(server)
        server.replies.add(HttpReply(200, """{"board":"weekly","entries":[{"rank":1,"nickname":"Bob","score":4000,"platform":"android","verified":true},{"rank":2,"nickname":"Brick Layer","score":3000,"platform":"android","verified":true}]}"""))
        server.replies.add(HttpReply(200, """{"board":"weekly","me":{"rank":2,"nickname":"Brick Layer","score":3000,"platform":"android","verified":true,"you":true},"entries":[]}"""))
        var r: BoardResult? = null
        w.board(WorldwideBoardKind.WEEKLY) { r = it }
        val loaded = r as? BoardResult.Loaded
        check(loaded != null && loaded.entries.size == 2, "the top of the board loads ($r ${server.requests.map { it.second }})")
        check(loaded?.me?.rank == 2 && loaded.entries[1].you && !loaded.entries[0].you, "with the player's own row picked out")
        check(server.requests.takeLast(2).map { it.second } == listOf("/v1/boards/weekly?limit=100", "/v1/boards/weekly/around/$id?count=0"), "from boards and around")
        w.board(WorldwideBoardKind.ALL_TIME) { r = it }
        check(r == BoardResult.Offline, "offline says so")

        // Signed out: the board can still be read, without asking where the player stands.
        w.playGamesStatus(false)
        server.replies.add(HttpReply(200, """{"board":"alltime","entries":[]}"""))
        w.board(WorldwideBoardKind.ALL_TIME) { r = it }
        check(r == BoardResult.Loaded(emptyList(), null) && server.requests.last().second == "/v1/boards/alltime?limit=100", "signed out: just the top")
    }

    // MARK: - Saved Games

    @Test
    fun savedGamesNoLongerCarryThePlayer() {
        // 1.2.1 put the nickname player in the save; it still reads, and isn't written back.
        val old = """{"version":1,"best":5,"worldwide":{"playerId":"$id","nickname":"Me","changedAt":100}}"""
        val save = CloudSave.decode(old.toByteArray())
        check(save?.best == 5, "a save with the old player still reads")
        check(!String(CloudSave.encode(save!!)).contains("worldwide"), "and the player isn't written back")
    }

    // MARK: - Switching to Google Play

    @Test
    fun playMove() {
        val tagJson = """{"tag_name":"android-play","draft":false}"""
        val listing = """<html>…<a href="/store/apps/details?id=ca.wilsonlam.bricks">BRICKS!</a>…</html>"""
        fun answers(tag: Pair<Int, String>?, page: Pair<Int, String>?) = PlayMove.Fetch { url ->
            (if (url == PlayMove.TAG_URL) tag else page) ?: throw IOException("offline")
        }
        check(!PlayMove.required(answers(404 to "", 200 to listing)), "no switch: keep playing (even with the page live)")
        check(!PlayMove.required(answers(200 to tagJson, 404 to "")), "switch on but the page isn't public yet: keep playing")
        check(PlayMove.required(answers(200 to tagJson, 200 to listing)), "switch on and the page is live: move to Google Play")
        check(!PlayMove.required(answers(null, null)), "offline: keep playing")
        check(!PlayMove.required(answers(200 to tagJson, null)), "page unreachable: keep playing")
        check(!PlayMove.required(answers(200 to "<html>Sign in to the Wi-Fi</html>", 200 to "<html>Sign in</html>")), "a captive portal: keep playing")
        check(!PlayMove.required(answers(200 to tagJson, 200 to "<html>Sign in to the Wi-Fi</html>")), "a portal in place of the page: keep playing")
        check(!PlayMove.required(answers(200 to """{"tag_name":"android-1.2"}""", 200 to listing)), "another release's tag doesn't count")
        check(!PlayMove.required(answers(200 to """{"tag_name":"android-play","draft":true}""", 200 to listing)), "nor a draft")
    }
}
