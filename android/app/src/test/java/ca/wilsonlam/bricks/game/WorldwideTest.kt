package ca.wilsonlam.bricks.game

import ca.wilsonlam.bricks.update.PlayMove
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Test
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

/**
 * The worldwide board: canonical JSON and the request hash, the game's counters, the
 * client's handling of every server answer, the identity in Saved Games, and the switch
 * from the GitHub copy to Google Play's.
 */
class WorldwideTest : Checks() {

    // MARK: - Canonical JSON

    @Test
    fun canonicalJson() {
        val body = buildJsonObject {
            put("score", 1200); put("playerId", "Zq3"); put("appVersion", "1.8 (3)")
            put("gameId", "6F1C"); put("endedAt", 1764676800L); put("lines", 40)
            put("moves", 120); put("durationSeconds", 600); put("platform", "ios")
        }
        check(
            CanonicalJson.encode(body) ==
                """{"appVersion":"1.8 (3)","durationSeconds":600,"endedAt":1764676800,"gameId":"6F1C","lines":40,"moves":120,"platform":"ios","playerId":"Zq3","score":1200}""",
            "keys sorted, no whitespace, integers plain (the README's example)",
        )
        val tricky = buildJsonObject { put("n", "a/b \"q\" \\ é 名\n\t\u0001"); put("b", true); put("z", JsonPrimitive(null as String?)) }
        check(
            CanonicalJson.encode(tricky) == "{\"b\":true,\"n\":\"a/b \\\"q\\\" \\\\ é 名\\n\\t\\u0001\",\"z\":null}",
            "escaped as JSON.stringify: / and non-ASCII raw, controls as \\n \\t \\u0001 (got ${CanonicalJson.encode(tricky)})",
        )
        val nested = buildJsonObject { put("b", buildJsonObject { put("y", 1); put("x", 2) }); put("a", 0) }
        check(CanonicalJson.encode(nested) == """{"a":0,"b":{"x":2,"y":1}}""", "nested objects sorted too")

        val expected = Base64.getUrlEncoder().withoutPadding().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(CanonicalJson.encode(body).toByteArray()),
        )
        check(CanonicalJson.requestHash(body) == expected, "requestHash is base64url SHA-256 of the canonical bytes")
        check(!CanonicalJson.requestHash(body).contains('=') && !CanonicalJson.requestHash(body).contains('+'), "with no padding, URL-safe")
        val frac = buildJsonObject { put("x", 1.5) }
        check(runCatching { CanonicalJson.encode(frac) }.isFailure, "fractions can't be signed")
    }

    // MARK: - Counters

    private fun timedModel() = GameModel(store, clock, now = { clock.now })

    @Test
    fun counters() {
        val finished = ArrayList<FinishedGame>()
        val m = timedModel()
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
    }

    private object Inline : WorldwideWorker {
        /** Every wait asked for, in milliseconds; the wait itself is skipped. */
        val waits = ArrayList<Long>()
        override fun background(work: () -> Unit) = work()
        override fun main(action: () -> Unit) = action()
        override fun mainAfter(delayMillis: Long, action: () -> Unit) { waits.add(delayMillis); action() }
    }

    private val id = "Zq3k9V0b0x2WmS8pQf1aLg"
    private var hashes = ArrayList<String>()
    private fun client(server: FakeServer, token: String? = "TOKEN", now: Long = 1_764_676_800_000L) =
        Worldwide(store, server, { hash -> hashes.add(hash); token }, Inline, "1.2 (6)", now = { now })

    private fun game(n: Int = 1, endedAt: Long = 1_764_676_700L) =
        FinishedGame("GAME-$n", score = 500, lines = 20, moves = 50, durationSeconds = 300, endedAt = endedAt)

    private fun body(s: String?) = Json.parseToJsonElement(s!!).jsonObject

    @Test
    fun joinAndSubmit() {
        val server = FakeServer()
        val w = client(server)
        var result: NicknameResult? = null
        w.join("  ab ") { result = it }
        check(result == NicknameResult.LENGTH && server.requests.isEmpty(), "too short is caught before asking")

        server.replies.add(HttpReply(422, """{"error":"invalid_nickname","reason":"blocked"}"""))
        w.join("Rude Word") { result = it }
        check(result == NicknameResult.NOT_ALLOWED && !w.joined, "a blocked name is refused")

        server.replies.add(HttpReply(201, """{"playerId":"$id","nickname":"Brick Layer"}"""))
        w.join("Brick Layer") { result = it }
        check(result == NicknameResult.OK && w.joined && w.identity.nickname == "Brick Layer", "joining keeps the id and name")
        check(server.requests.last().first == "POST" && body(server.requests.last().third)["nickname"]?.jsonPrimitive?.content == "Brick Layer", "POST /v1/players with the nickname")
        check(Worldwide(store, server, { null }, Inline, "x").identity.playerId == id, "the identity survives a relaunch")

        server.replies.add(HttpReply(201, """{"accepted":true,"verified":true}"""))
        w.submit(game())
        val sent = body(server.requests.last().third)
        check(server.requests.last().second == "/v1/scores", "the game goes to /v1/scores")
        check(sent["platform"]?.jsonPrimitive?.content == "android" && sent["appVersion"]?.jsonPrimitive?.content == "1.2 (6)", "as android, with the app version")
        val proof = sent["proof"] as JsonObject
        check(proof["kind"]?.jsonPrimitive?.content == "playintegrity" && proof["token"]?.jsonPrimitive?.content == "TOKEN", "with a Play Integrity proof")
        val unsigned = JsonObject(sent - "proof")
        check(hashes.last() == CanonicalJson.requestHash(unsigned), "bound to the body without its proof")
        check(w.pendingCount == 0 && w.notice == null, "and it's done")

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
        check(Worldwide(store, server, { null }, Inline, "x").pendingCount == 1, "the waiting game survives a relaunch")
        server.replies.add(HttpReply(201, """{"accepted":true,"verified":true}"""))
        w.flush()
        check(w.pendingCount == 0, "and goes when it can")

        // No token, or the server can't verify: the player is told, and it's retried.
        val noToken = client(server, token = null)
        server.replies.add(HttpReply(403, """{"error":"attestation_required"}"""))
        noToken.submit(game(4))
        check((body(server.requests.last().third)["proof"] as JsonObject)["kind"]?.jsonPrimitive?.content == "none", "without a token the proof is none")
        check(noToken.notice == WorldwideNotice.UNVERIFIED && noToken.pendingCount == 1, "403: the device couldn't be verified, kept to retry")
        repeat(Worldwide.MAX_ATTEMPTS - 1) {
            server.replies.add(HttpReply(403, """{"error":"attestation_required"}"""))
            noToken.flush()
        }
        noToken.flush()
        check(noToken.pendingCount == 0, "given up after ${Worldwide.MAX_ATTEMPTS} tries")
        server.replies.add(HttpReply(201, """{"accepted":true,"verified":true}"""))
        noToken.submit(game(5))
        check(noToken.notice == null, "a verified game clears the note")

        // A game too old for the board is dropped without asking.
        val later = client(server, now = 1_764_676_800_000L + 8L * 24 * 3600 * 1000)
        val before = server.requests.size
        later.submit(game(6))
        check(later.pendingCount == 0 && server.requests.size == before, "games over 7 days old are dropped")

        // Unplayable games aren't sent at all.
        w.submit(game(7).copy(score = 0))
        check(server.requests.size == before, "a zero score isn't sent")
    }

    @Test
    fun renameLeaveAndGone() {
        val server = FakeServer()
        val w = client(server)
        server.replies.add(HttpReply(201, """{"playerId":"$id","nickname":"Old"}"""))
        w.join("Old") {}
        var changed = 0
        w.onIdentityChanged = { changed++ }

        server.replies.add(HttpReply(200, """{"playerId":"$id","nickname":"New Name","verified":true}"""))
        var result: NicknameResult? = null
        w.rename("New Name") { result = it }
        val req = server.requests.last()
        check(req.first == "PATCH" && req.second == "/v1/players/$id", "rename is PATCH /v1/players/:id")
        val b = body(req.third)
        check(b["action"]?.jsonPrimitive?.content == "rename" && b["ts"]?.jsonPrimitive?.content == "1764676800", "signed rename with a timestamp")
        check(result == NicknameResult.OK && w.identity.nickname == "New Name" && changed == 1, "renamed, and Saved Games hears of it")

        server.replies.add(HttpReply(403, """{"error":"attestation_required"}"""))
        w.rename("Other") { result = it }
        check(result == NicknameResult.UNVERIFIED && w.identity.nickname == "New Name", "an unverified rename is refused")

        w.submit(game(9))   // offline: waits
        server.replies.add(HttpReply(200, """{"deleted":true}"""))
        var left: Boolean? = null
        w.leave { left = it }
        check(server.requests.last().first == "DELETE", "leaving is DELETE /v1/players/:id")
        check(left == true && !w.joined && w.pendingCount == 0, "leaving forgets the id and drops waiting games")
        check(w.identity.changedAt > 0 && w.export() != null, "and remembers when, so Saved Games carries the leaving")

        // Removed on the server (left on another device, or by Wilson): forget it.
        server.replies.add(HttpReply(201, """{"playerId":"$id","nickname":"Back"}"""))
        w.join("Back") {}
        server.replies.add(HttpReply(404, """{"error":"unknown_player"}"""))
        w.submit(game(10))
        check(!w.joined, "unknown_player: the id is forgotten")
        check(w.notice == WorldwideNotice.GONE, "and the join screen says why it's back")

        // A rename that finds the player gone says so, rather than "check your connection".
        server.replies.add(HttpReply(201, """{"playerId":"$id","nickname":"Again"}"""))
        w.join("Again") {}
        check(w.joined && w.notice == null, "joining again clears the note")
        server.replies.add(HttpReply(404, """{"error":"unknown_player"}"""))
        w.rename("Renamed") { result = it }
        check(result == NicknameResult.GONE, "a rename answered 404 is GONE, not OFFLINE ($result)")
        check(!w.joined && w.notice == WorldwideNotice.GONE, "and the player is forgotten, with the note")
    }

    @Test
    fun aQueueWaitsOutTooSoon() {
        val server = FakeServer()
        val w = client(server)
        server.replies.add(HttpReply(201, """{"playerId":"$id","nickname":"Saver"}"""))
        w.join("Saver") {}
        // Three games played offline.
        for (n in 1..3) w.submit(game(20 + n))
        check(w.pendingCount == 3, "three games wait")

        // Back online: the first goes, the second is too soon, then waits and goes, and so on.
        Inline.waits.clear()
        server.replies.addAll(listOf(
            HttpReply(201, """{"accepted":true,"verified":true}"""),
            HttpReply(429, """{"error":"too_soon","retryAfter":5}""", 5),
            HttpReply(201, """{"accepted":true,"verified":true}"""),
            HttpReply(429, """{"error":"too_soon","retryAfter":60}""", 60),
            HttpReply(201, """{"accepted":true,"verified":true}"""),
        ))
        w.flush()
        check(w.pendingCount == 0, "every waiting game goes in one go (${w.pendingCount} left)")
        check(Inline.waits == listOf(5_000L, Worldwide.MAX_WAIT_SECONDS * 1000),
            "waiting as asked, but never more than ${Worldwide.MAX_WAIT_SECONDS} s (${Inline.waits})")

        // Too soon again and again (another device posting too): the rest waits for next time.
        w.submit(game(30))   // offline: waits
        Inline.waits.clear()
        repeat(Worldwide.MAX_TOO_SOON + 1) { server.replies.add(HttpReply(429, """{"error":"too_soon"}""", 5)) }
        server.replies.add(HttpReply(201, """{"accepted":true,"verified":true}"""))
        w.flush()
        check(w.pendingCount == 1 && Inline.waits.size == Worldwide.MAX_TOO_SOON,
            "gives up after ${Worldwide.MAX_TOO_SOON} waits (${Inline.waits.size}), keeping the game")
        w.flush()
        check(w.pendingCount == 0, "and sends it on the next flush")
    }

    @Test
    fun boards() {
        val server = FakeServer()
        val w = client(server)
        server.replies.add(HttpReply(201, """{"playerId":"$id","nickname":"Mel"}"""))
        w.join("Mel") {}
        server.replies.add(HttpReply(200, """{"board":"weekly","entries":[{"rank":1,"nickname":"Bob","score":4000,"platform":"android","verified":true},{"rank":2,"nickname":"Mel","score":3000,"platform":"android","verified":true}]}"""))
        server.replies.add(HttpReply(200, """{"board":"weekly","me":{"rank":2,"nickname":"Mel","score":3000,"platform":"android","verified":true,"you":true},"entries":[]}"""))
        var r: BoardResult? = null
        w.board(WorldwideBoardKind.WEEKLY) { r = it }
        val loaded = r as? BoardResult.Loaded
        check(loaded != null && loaded.entries.size == 2, "the top of the board loads ($r ${server.requests.map { it.second }})")
        check(loaded?.me?.rank == 2 && loaded.entries[1].you && !loaded.entries[0].you, "with the player's own row picked out")
        check(server.requests.takeLast(2).map { it.second } == listOf("/v1/boards/weekly?limit=100", "/v1/boards/weekly/around/$id?count=0"), "from boards and around")
        w.board(WorldwideBoardKind.ALL_TIME) { r = it }
        check(r == BoardResult.Offline, "offline says so")
    }

    // MARK: - Saved Games

    @Test
    fun identityInSavedGames() {
        val joined = WorldwideIdentity(id, "Me", changedAt = 100)
        val leftLater = WorldwideIdentity(null, null, changedAt = 200)
        check(WorldwideIdentity.newer(joined, leftLater) == leftLater, "leaving later wins over an older join")
        check(WorldwideIdentity.newer(leftLater, joined) == leftLater, "whichever side it's on")
        check(WorldwideIdentity.newer(null, joined) == joined, "a fresh install takes the saved one")
        val merged = CloudSave.merge(CloudSave(worldwide = null), CloudSave(worldwide = joined))
        check(merged.worldwide == joined, "the save carries the identity")
        val round = CloudSave.decode(CloudSave.encode(merged))
        check(round?.worldwide == joined, "and it survives the round trip")
        check(CloudSave.decode("""{"version":1,"best":5}""".toByteArray())?.worldwide == null, "older saves read fine without one")

        val server = FakeServer()
        val w = client(server)
        check(w.export() == null, "nothing to carry before joining")
        w.adopt(joined)
        check(w.joined && w.identity.nickname == "Me", "a reinstall gets its place back from Saved Games")
        w.adopt(WorldwideIdentity("OLDER", "Old", changedAt = 50))
        check(w.identity.playerId == id, "an older copy doesn't replace it")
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
