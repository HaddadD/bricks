package ca.wilsonlam.bricks.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException

/**
 * The worldwide board: one high-score board for every BRICKS! player, on Apple devices and
 * Android, kept by the leaderboard Worker (leaderboard/README.md in the repo). A score that
 * can go to Google Play Games can go on it: a player signed in to Play Games is on the
 * board under their Play Games name, which the server fetches from Google with a one-time
 * server auth code. Signed out, the board can still be read, and nothing is sent.
 *
 * The player ID the server hands back is the player's credential, so it is never shown
 * or logged.
 */

/**
 * Counters for the game in progress, kept in the saved game so they survive a relaunch
 * and a Saved Games hand-off. A game saved by a build without them has none, so it is
 * never sent: its move count wouldn't be honest.
 */
@Serializable
data class RunStats(
    /** Made when the game starts; the server takes each game once. */
    val gameId: String,
    /** Every successful placement, including ones later undone. */
    val moves: Int = 0,
    /** Every line cleared, including undone ones. */
    val lines: Int = 0,
    /** Active play time: the gaps between actions, each capped (see [GameModel.MAX_IDLE_MS]). */
    val activeMillis: Long = 0,
    /** When the last action happened, in milliseconds. */
    val lastActionAt: Long = 0,
    /** This game has been handed to the board already (game over, or abandoned). */
    val reported: Boolean = false,
)

/** A finished game, as the board takes it. */
data class FinishedGame(
    val gameId: String,
    val score: Int,
    val lines: Int,
    val moves: Int,
    val durationSeconds: Long,
    /** Unix seconds. */
    val endedAt: Long,
)

/**
 * Who the player is on the board, as it last answered a sign-in. A player from the nickname
 * board (1.2.1 and earlier) is read from the same place: their ID is sent with the first
 * sign-in, so the server can carry that entry and its scores over to the Play Games account.
 */
@Serializable
data class WorldwideIdentity(
    val playerId: String? = null,
    val nickname: String? = null,
)

/** One answer from the server. */
data class HttpReply(val code: Int, val body: String, val retryAfterSeconds: Long? = null)

/** The network, blocking: HttpURLConnection in the app, a fake in the tests. Throws IOException when offline. */
fun interface WorldwideHttp {
    fun send(method: String, path: String, body: String?): HttpReply
}

/**
 * A one-time Play Games server auth code for the signed-in player, or null when Play Games
 * can't give one. Asked on the main thread; [done] runs on the main thread too.
 */
fun interface WorldwideAuth {
    fun authCode(done: (String?) -> Unit)
}

/** Where the work runs: network calls off the main thread, results back on it. */
interface WorldwideWorker {
    fun background(work: () -> Unit)
    fun main(action: () -> Unit)
    /** [action] on the main thread after [delayMillis], without holding up the network thread meanwhile. */
    fun mainAfter(delayMillis: Long, action: () -> Unit)
}

enum class WorldwideBoardKind(val path: String) { ALL_TIME("alltime"), WEEKLY("weekly") }

data class BoardEntry(
    val rank: Int,
    val nickname: String,
    val score: Int,
    val platform: String,
    val you: Boolean = false,
)

sealed interface BoardResult {
    data class Loaded(val entries: List<BoardEntry>, val me: BoardEntry?) : BoardResult
    data object Offline : BoardResult
}

class Worldwide(
    private val store: KeyValueStore,
    private val http: WorldwideHttp,
    /** Play Games' server auth codes; null when this build can't sign in, and the board is read-only. */
    private val auth: WorldwideAuth?,
    private val worker: WorldwideWorker,
    private val appVersion: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val PLATFORM = "android"
        const val IDENTITY_KEY = "bricks.worldwide.identity"
        const val QUEUE_KEY = "bricks.worldwide.queue"
        /** What 1.2.1 and earlier kept the board's last message under; no longer used. */
        const val OLD_NOTICE_KEY = "bricks.worldwide.notice"
        /** Tries before a game that keeps failing is given up on. */
        const val MAX_ATTEMPTS = 5
        /** The server takes games that ended up to 7 days ago. */
        const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000
        /**
         * The longest wait for "too soon" before sending the next game. The server takes one
         * game every 5 seconds, so a queue of games saved up offline goes out 5 seconds apart.
         */
        const val MAX_WAIT_SECONDS = 10L
        /** "Too soon" this many times in a row and the rest waits for the next flush. */
        const val MAX_TOO_SOON = 3
        /** How long a rate-limited sign-in waits when the server doesn't say. */
        const val SIGN_IN_RETRY_SECONDS = 60L

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Whether the Web OAuth client ID in play_games_server.xml has been filled in. */
        fun isServerClientId(id: String): Boolean = id.isNotBlank() && !id.startsWith("REPLACE_")
    }

    /**
     * A finished game waiting to go. [body] has no player ID: it goes in when sent.
     * [playerId] is who was signed in when the game was played; null means signed in to
     * Play Games before the board had answered, so it belongs to whoever that turns out to be.
     */
    @Serializable
    private data class Pending(val body: String, val attempts: Int = 0, val playerId: String? = null)

    var identity: WorldwideIdentity = store.getString(IDENTITY_KEY)
        ?.let { runCatching { json.decodeFromString(WorldwideIdentity.serializer(), it) }.getOrNull() }
        ?: WorldwideIdentity()
        private set

    /** Every change to what the screen shows. */
    var onChange: (() -> Unit)? = null

    /** This build can sign in to the board (Play Games on, and the server client ID set). */
    val canSignIn: Boolean get() = auth != null

    /** What Play Games last said. */
    var playGamesSignedIn = false
        private set

    /** The board has answered this sign-in to Play Games: games go up. */
    private var confirmed = false

    /** On the board as [WorldwideIdentity.nickname]: signed in to Play Games, and the board has answered. */
    val signedIn: Boolean get() = canSignIn && canPost

    /** The board turned this sign-in down; it tries again the next time the app starts. */
    var signInFailed = false
        private set

    private var signingIn = false
    /** A rate-limited sign-in waits until then (milliseconds). */
    private var signInNotBefore = 0L
    /** Moves on with every sign-out, so an answer for an older sign-in is never taken. */
    private var session = 0
    /** A score was refused for want of a sign-in, and the board was signed in to again for it. */
    private var signedInAgainForScore = false

    private var queue: MutableList<Pending> = store.getString(QUEUE_KEY)
        ?.let { runCatching { json.decodeFromString<List<Pending>>(it) }.getOrNull() }
        // Games queued by 1.2.1 and earlier have the player ID in the body.
        ?.map { if (it.playerId == null) it.copy(playerId = playerOf(it.body)) else it }?.toMutableList()
        ?: mutableListOf()
    private var flushing = false
    /** "Too soon" answers in a row. */
    private var tooSoon = 0

    val pendingCount: Int get() = queue.size

    init {
        store.putString(OLD_NOTICE_KEY, null)
    }

    // MARK: - Signing in

    /**
     * What Play Games says on launch, on coming back and after the sign-in button. Signed
     * in, the board is signed in to once per sign-in (so a changed Play Games name is picked
     * up on the next launch) and anything waiting goes. Signed out, nothing more is sent;
     * waiting games stay until the player signs in again.
     */
    fun playGamesStatus(isSignedIn: Boolean) {
        if (!isSignedIn) {
            val was = playGamesSignedIn
            playGamesSignedIn = false
            confirmed = false
            lastProgress = null
            session++
            if (was) onChange?.invoke()
            return
        }
        if (!playGamesSignedIn) {
            playGamesSignedIn = true
            onChange?.invoke()
        }
        if (confirmed) flush() else signIn()
    }

    private fun signIn() {
        val auth = auth ?: return
        if (!playGamesSignedIn || confirmed || signingIn || signInFailed || now() < signInNotBefore) return
        signingIn = true
        val asked = session
        auth.authCode { code ->
            if (code == null || asked != session) {
                // Play Games couldn't give a code (or the player signed out): next resume.
                signingIn = false
                return@authCode
            }
            val body = buildJsonObject {
                put("platform", PLATFORM)
                putJsonObject("identity") { put("kind", "playgames"); put("authCode", code) }
                // A player from the nickname board (or this account's own): the server
                // carries that entry, scores and all, over to the Play Games account.
                identity.playerId?.let { put("playerId", it) }
            }.toString()
            worker.background {
                val reply = try { http.send("POST", "/v1/players", body) } catch (e: IOException) { null }
                worker.main { signInDone(reply, asked) }
            }
        }
    }

    private fun signInDone(reply: HttpReply?, asked: Int) {
        signingIn = false
        when (reply?.code) {
            200, 201 -> {
                val o = parse(reply.body)
                val id = o?.string("playerId") ?: return   // not an answer: next resume
                // Signed out (and perhaps in again, to another account) meanwhile: this
                // answer was for then.
                if (asked != session) return signIn()
                val name = o.string("nickname") ?: identity.nickname.takeIf { identity.playerId == id }
                // Games played under another player are another Play Games account's.
                if (queue.removeAll { it.playerId != null && it.playerId != id }) saveQueue()
                setIdentity(WorldwideIdentity(id, name))
                confirmed = true
                onChange?.invoke()
                flush()
            }
            400, 401 -> {
                // The code (or the request) was refused: not again until the next launch.
                signInFailed = true
                onChange?.invoke()
            }
            429 -> signInNotBefore = now() + (retryAfter(reply) ?: SIGN_IN_RETRY_SECONDS) * 1000
            else -> Unit   // offline, 503 identity_unavailable, other trouble: next resume
        }
    }

    private fun setIdentity(id: WorldwideIdentity) {
        identity = id
        store.putString(IDENTITY_KEY, json.encodeToString(WorldwideIdentity.serializer(), id))
        onChange?.invoke()
    }

    // MARK: - Scores

    private val canPost: Boolean get() = playGamesSignedIn && confirmed && identity.playerId != null

    /**
     * A game just ended (or was abandoned). Kept for the board only if it could go to Play
     * Games, that is with the player signed in; sent as soon as the board has them.
     */
    fun submit(game: FinishedGame) {
        if (!canSignIn || !playGamesSignedIn) return
        if (game.moves <= 0 || game.score <= 0) return
        queue.add(Pending(scoreBody(game).toString(), playerId = if (confirmed) identity.playerId else null))
        saveQueue()
        flush()
    }

    private var lastProgress: FinishedGame? = null

    /** Best effort only. Final scores always have priority and their own durable queue. */
    fun progress(game: FinishedGame) {
        if (!canPost || flushing || game.moves <= 0 || game.score <= 0) return
        val id = identity.playerId ?: return
        val previous = lastProgress
        if (previous != null && previous.gameId == game.gameId &&
            (game.score <= previous.score || game.endedAt - previous.endedAt < 60)) return
        lastProgress = game
        val body = scoreBody(game, id).toString()
        worker.background {
            try { http.send("POST", "/v1/progress", body) } catch (_: IOException) { /* next snapshot */ }
        }
    }

    private fun scoreBody(game: FinishedGame, livePlayer: String? = null) =
        buildJsonObject {
            put("platform", PLATFORM)
            put("appVersion", appVersion)
            put("score", game.score)
            put("lines", game.lines)
            put("moves", game.moves)
            put("durationSeconds", game.durationSeconds)
            put("gameId", game.gameId)
            if (livePlayer == null) put("endedAt", game.endedAt)
            else {
                put("savedAt", game.endedAt)
                put("playerId", livePlayer)
            }
        }

    /** Sends whatever is waiting, one at a time. Called after a game, on signing in and on resume. */
    fun flush() {
        if (flushing || queue.isEmpty() || !canPost) return
        flushing = true
        sendNext()
    }

    private fun sendNext() {
        val item = queue.firstOrNull()
        val id = identity.playerId
        if (item == null || id == null || !canPost) { flushing = false; return }
        val stored = parse(item.body)
        val endedAt = (stored?.get("endedAt") as? JsonPrimitive)?.longOrNull ?: 0
        val otherPlayer = item.playerId != null && item.playerId != id
        if (stored == null || otherPlayer || now() - endedAt * 1000 > MAX_AGE_MS || item.attempts >= MAX_ATTEMPTS) {
            drop(item); return sendNext()
        }
        val body = JsonObject(stored - "playerId" - "proof" + ("playerId" to JsonPrimitive(id))).toString()
        worker.background {
            val reply = try { http.send("POST", "/v1/scores", body) } catch (e: IOException) { null }
            worker.main { handle(item, reply) }
        }
    }

    private fun handle(item: Pending, reply: HttpReply?) {
        if (reply?.code == 429) {
            // One game every 5 seconds: wait as asked and carry on with the rest, unless it
            // keeps saying so (another device of this player's posting too), then next time.
            if (++tooSoon > MAX_TOO_SOON) { tooSoon = 0; flushing = false; return }
            val wait = (retryAfter(reply) ?: 5L).coerceIn(1L, MAX_WAIT_SECONDS)
            worker.mainAfter(wait * 1000) { sendNext() }
            return
        }
        tooSoon = 0
        when (reply?.code) {
            null -> { flushing = false; return }        // offline: next time
            201, 409 -> {                                // on the board (409: it was already)
                drop(item)
                signedInAgainForScore = false
            }
            404 -> {
                // The board no longer has this player: forget them and sign in afresh. The
                // games kept for them were played on this Play Games account, so they go up
                // as whoever the board makes it now.
                flushing = false
                confirmed = false
                val gone = identity.playerId
                queue.replaceAll { if (it.playerId == gone) it.copy(playerId = null) else it }
                saveQueue()
                setIdentity(WorldwideIdentity())
                signIn()
                return
            }
            401, 403 -> {
                // signin_required: this player has no Play Games account on the board.
                // Sign in again, offering this ID so the board can join them, and try once
                // more; refused again, it waits for the next launch.
                flushing = false
                confirmed = false
                if (signedInAgainForScore) {
                    bump(item)
                    signInFailed = true
                    onChange?.invoke()
                } else {
                    signedInAgainForScore = true
                    onChange?.invoke()
                    signIn()
                }
                return
            }
            in 500..599 -> { bump(item); flushing = false; return }
            else -> drop(item)                           // 400, 422: never going to be taken
        }
        sendNext()
    }

    private fun drop(item: Pending) { queue.remove(item); saveQueue() }

    private fun bump(item: Pending) {
        val i = queue.indexOf(item)
        if (i >= 0) { queue[i] = item.copy(attempts = item.attempts + 1); saveQueue() }
    }

    private fun saveQueue() {
        store.putString(QUEUE_KEY, if (queue.isEmpty()) null else json.encodeToString(queue.toList()))
    }

    // MARK: - Boards

    /** The top 100 of [kind], and where the player stands on it when signed in. */
    fun board(kind: WorldwideBoardKind, done: (BoardResult) -> Unit) {
        val id = identity.playerId?.takeIf { signedIn }
        worker.background {
            val result = try {
                val top = http.send("GET", "/v1/boards/${kind.path}?limit=100", null)
                if (top.code != 200) throw IOException("HTTP ${top.code}")
                var entries = parseEntries(parse(top.body)?.get("entries"))
                var me: BoardEntry? = null
                if (id != null) {
                    val around = http.send("GET", "/v1/boards/${kind.path}/around/$id?count=0", null)
                    if (around.code == 200) me = parse(around.body)?.get("me")?.let { entry(it) }?.copy(you = true)
                }
                me?.let { mine ->
                    entries = entries.map { if (it.rank == mine.rank && it.nickname == mine.nickname && it.score == mine.score) it.copy(you = true) else it }
                }
                BoardResult.Loaded(entries, me)
            } catch (e: Exception) {
                BoardResult.Offline
            }
            worker.main { done(result) }
        }
    }

    private fun parseEntries(e: JsonElement?): List<BoardEntry> =
        (e as? JsonArray)?.mapNotNull { entry(it) } ?: emptyList()

    private fun entry(e: JsonElement): BoardEntry? {
        val o = e as? JsonObject ?: return null
        return BoardEntry(
            rank = o.int("rank") ?: return null,
            nickname = o.string("nickname") ?: return null,
            score = o.int("score") ?: return null,
            platform = o.string("platform") ?: "",
            you = (o["you"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }

    // MARK: - JSON helpers

    /** Retry-After, from the header or the body's retryAfter. */
    private fun retryAfter(reply: HttpReply): Long? =
        reply.retryAfterSeconds ?: (parse(reply.body)?.get("retryAfter") as? JsonPrimitive)?.longOrNull

    private fun parse(s: String): JsonObject? = runCatching { Json.parseToJsonElement(s).jsonObject }.getOrNull()
    private fun playerOf(body: String): String? = parse(body)?.string("playerId")
    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
}
