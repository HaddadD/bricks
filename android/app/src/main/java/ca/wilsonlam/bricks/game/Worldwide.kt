package ca.wilsonlam.bricks.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64

/**
 * The worldwide board: one high-score board for every BRICKS! player, on Apple devices and
 * Android, kept by the leaderboard Worker (leaderboard/README.md in the repo). Play Games
 * stays as it is; this sits next to it.
 *
 * Opt-in: nothing is sent until the player picks a nickname. The player ID the server
 * hands back is their credential, so it is never shown or logged. Scores are signed with
 * a Play Integrity token bound to the exact request (`requestHash`); the server refuses
 * any it can't verify.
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
 * Who the player is on the board. Travels in Saved Games so a reinstall (or the switch
 * from the GitHub copy to Google Play's) keeps the same entry. [changedAt] decides which
 * of two copies wins, so leaving (a null [playerId]) on one device isn't undone by an
 * older copy elsewhere.
 */
@Serializable
data class WorldwideIdentity(
    val playerId: String? = null,
    val nickname: String? = null,
    val changedAt: Long = 0,
) {
    companion object {
        /** The newer of two identities; null loses to anything. */
        fun newer(a: WorldwideIdentity?, b: WorldwideIdentity?): WorldwideIdentity? = when {
            a == null -> b
            b == null -> a
            b.changedAt > a.changedAt -> b
            else -> a
        }
    }
}

/**
 * The bytes the server hashes: object keys sorted, no whitespace, strings escaped as
 * `JSON.stringify` does (only `"`, `\` and control characters; `/` and non-ASCII as they
 * are), integers only. See "Canonical JSON" in leaderboard/README.md.
 */
object CanonicalJson {
    fun encode(element: JsonElement): String = StringBuilder().also { write(element, it) }.toString()

    private fun write(e: JsonElement, out: StringBuilder) {
        when (e) {
            is JsonNull -> out.append("null")
            is JsonObject -> {
                out.append('{')
                e.keys.sorted().forEachIndexed { i, key ->
                    if (i > 0) out.append(',')
                    string(key, out)
                    out.append(':')
                    write(e.getValue(key), out)
                }
                out.append('}')
            }
            is JsonArray -> {
                out.append('[')
                e.forEachIndexed { i, item -> if (i > 0) out.append(','); write(item, out) }
                out.append(']')
            }
            is JsonPrimitive -> when {
                e.isString -> string(e.content, out)
                e.booleanOrNull != null -> out.append(e.content)
                else -> {
                    val n = e.content.toLongOrNull() ?: throw IllegalArgumentException("Only integers can be signed")
                    out.append(n.toString())
                }
            }
        }
    }

    private fun string(s: String, out: StringBuilder) {
        out.append('"')
        for (ch in s) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (ch < ' ') out.append("\\u%04x".format(ch.code)) else out.append(ch)
            }
        }
        out.append('"')
    }

    /** base64url (no padding) of SHA-256 of the canonical bytes: Play Integrity's `requestHash`. */
    fun requestHash(body: JsonObject): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(encode(body).toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }
}

/** One answer from the server. */
data class HttpReply(val code: Int, val body: String, val retryAfterSeconds: Long? = null)

/** The network, blocking: HttpURLConnection in the app, a fake in the tests. Throws IOException when offline. */
fun interface WorldwideHttp {
    fun send(method: String, path: String, body: String?): HttpReply
}

/** A Play Integrity token bound to [requestHash], or null when one can't be had. Blocking. */
fun interface IntegrityTokens {
    fun token(requestHash: String): String?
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

/**
 * How joining or renaming went. [GONE]: the server no longer has this player (they left
 * on another device, or were removed), so this device has forgotten them too.
 */
enum class NicknameResult { OK, NOT_ALLOWED, LENGTH, CHARACTERS, TOO_MANY, UNVERIFIED, OFFLINE, GONE }

/** Something the board screen should tell the player. */
enum class WorldwideNotice {
    /** The server couldn't verify this device, so its scores can't go on the board. */
    UNVERIFIED,
    /** The server no longer has this player; the join screen says why it's back. */
    GONE,
}

class Worldwide(
    private val store: KeyValueStore,
    private val http: WorldwideHttp,
    private val integrity: IntegrityTokens,
    private val worker: WorldwideWorker,
    private val appVersion: String,
    private val now: () -> Long = System::currentTimeMillis,
) : SyncedIdentity {
    companion object {
        const val PLATFORM = "android"
        const val IDENTITY_KEY = "bricks.worldwide.identity"
        const val QUEUE_KEY = "bricks.worldwide.queue"
        const val NOTICE_KEY = "bricks.worldwide.notice"
        const val MIN_NICKNAME = 3
        const val MAX_NICKNAME = 16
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

        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** Nickname length as the server counts it, roughly: characters, not UTF-16 units. */
        fun nicknameLength(s: String): Int = s.trim().codePointCount(0, s.trim().length)
    }

    @Serializable
    private data class Pending(val body: String, val attempts: Int = 0)

    var identity: WorldwideIdentity = store.getString(IDENTITY_KEY)
        ?.let { runCatching { json.decodeFromString(WorldwideIdentity.serializer(), it) }.getOrNull() }
        ?: WorldwideIdentity()
        private set

    val joined: Boolean get() = identity.playerId != null

    var notice: WorldwideNotice? = store.getString(NOTICE_KEY)?.let { runCatching { WorldwideNotice.valueOf(it) }.getOrNull() }
        private set

    /** Every change to what the screen shows. */
    var onChange: (() -> Unit)? = null
    /** The identity changed here: Saved Games should carry it. */
    var onIdentityChanged: (() -> Unit)? = null

    private var queue: MutableList<Pending> = store.getString(QUEUE_KEY)
        ?.let { runCatching { json.decodeFromString<List<Pending>>(it) }.getOrNull()?.toMutableList() }
        ?: mutableListOf()
    private var flushing = false
    /** "Too soon" answers in a row. */
    private var tooSoon = 0

    val pendingCount: Int get() = queue.size

    // MARK: - Identity

    private fun setIdentity(id: WorldwideIdentity, fromCloud: Boolean = false) {
        identity = id
        store.putString(IDENTITY_KEY, json.encodeToString(WorldwideIdentity.serializer(), id))
        // Games queued for another player (or none) don't belong to this one.
        if (queue.removeAll { playerOf(it.body) != id.playerId }) saveQueue()
        // Joining (or leaving) answers whatever the screen was saying.
        setNotice(null)
        if (!fromCloud) onIdentityChanged?.invoke()
        onChange?.invoke()
    }

    /** The server said this player doesn't exist: forget them, and say so on the join screen. */
    private fun gone() {
        setIdentity(WorldwideIdentity(changedAt = now()))
        setNotice(WorldwideNotice.GONE)
    }

    /** What Saved Games carries: nothing until the player has joined (or left) once. */
    override fun export(): WorldwideIdentity? = identity.takeIf { it.changedAt > 0 }

    /** Saved Games had a newer identity (another device, or before a reinstall). */
    override fun adopt(other: WorldwideIdentity?) {
        val newer = WorldwideIdentity.newer(identity, other) ?: return
        if (newer != identity) {
            setIdentity(newer, fromCloud = true)
            flush()
        }
    }

    private fun setNotice(n: WorldwideNotice?) {
        if (notice == n) return
        notice = n
        store.putString(NOTICE_KEY, n?.name)
        onChange?.invoke()
    }

    /** Opts in with [nickname]. */
    fun join(nickname: String, done: (NicknameResult) -> Unit) {
        val name = nickname.trim()
        local(name)?.let { return done(it) }
        val body = buildJsonObject { put("nickname", name) }.toString()
        worker.background {
            val reply = try { http.send("POST", "/v1/players", body) } catch (e: IOException) { null }
            worker.main {
                val result = nicknameResult(reply)
                if (reply != null && reply.code == 201) {
                    val o = parse(reply.body)
                    val id = o?.string("playerId")
                    if (id == null) return@main done(NicknameResult.OFFLINE)
                    setIdentity(WorldwideIdentity(id, o.string("nickname") ?: name, now()))
                    flush()
                }
                done(result)
            }
        }
    }

    /** Changes the nickname. Signed, so it needs a device the server can verify. */
    fun rename(nickname: String, done: (NicknameResult) -> Unit) {
        val name = nickname.trim()
        val id = identity.playerId ?: return done(NicknameResult.OFFLINE)
        local(name)?.let { return done(it) }
        val unsigned = buildJsonObject {
            put("action", "rename"); put("playerId", id); put("platform", PLATFORM)
            put("nickname", name); put("ts", now() / 1000)
        }
        worker.background {
            val reply = try { http.send("PATCH", "/v1/players/$id", signed(unsigned).toString()) } catch (e: IOException) { null }
            worker.main {
                if (reply?.code == 404) {
                    if (identity.playerId == id) gone()
                    return@main done(NicknameResult.GONE)
                }
                if (reply?.code == 200 && identity.playerId == id) {
                    setIdentity(identity.copy(nickname = parse(reply.body)?.string("nickname") ?: name, changedAt = now()))
                }
                done(nicknameResult(reply))
            }
        }
    }

    /** Leaves the board: the server deletes the player and every score. */
    fun leave(done: (Boolean) -> Unit) {
        val id = identity.playerId ?: return done(true)
        val body = buildJsonObject {
            put("action", "delete"); put("playerId", id); put("platform", PLATFORM); put("ts", now() / 1000)
        }.toString()
        worker.background {
            val reply = try { http.send("DELETE", "/v1/players/$id", body) } catch (e: IOException) { null }
            worker.main {
                // 404: already gone. Either way this device forgets it.
                val ok = reply != null && (reply.code == 200 || reply.code == 404)
                if (ok && identity.playerId == id) setIdentity(WorldwideIdentity(changedAt = now()))
                done(ok)
            }
        }
    }

    private fun local(name: String): NicknameResult? {
        val n = nicknameLength(name)
        return if (n < MIN_NICKNAME || n > MAX_NICKNAME) NicknameResult.LENGTH else null
    }

    private fun nicknameResult(reply: HttpReply?): NicknameResult {
        reply ?: return NicknameResult.OFFLINE
        return when (reply.code) {
            200, 201 -> NicknameResult.OK
            422 -> when (parse(reply.body)?.string("reason")) {
                "length" -> NicknameResult.LENGTH
                "characters" -> NicknameResult.CHARACTERS
                else -> NicknameResult.NOT_ALLOWED
            }
            429 -> NicknameResult.TOO_MANY
            401, 403 -> NicknameResult.UNVERIFIED.also { setNotice(WorldwideNotice.UNVERIFIED) }
            else -> NicknameResult.OFFLINE
        }
    }

    // MARK: - Scores

    /** A game just ended (or was abandoned). Sent if the player has joined; kept until it goes. */
    fun submit(game: FinishedGame) {
        val id = identity.playerId ?: return
        if (game.moves <= 0 || game.score <= 0) return
        val body = buildJsonObject {
            put("playerId", id)
            put("platform", PLATFORM)
            put("appVersion", appVersion)
            put("score", game.score)
            put("lines", game.lines)
            put("moves", game.moves)
            put("durationSeconds", game.durationSeconds)
            put("gameId", game.gameId)
            put("endedAt", game.endedAt)
        }
        queue.add(Pending(body.toString()))
        saveQueue()
        flush()
    }

    /** Sends whatever is waiting, one at a time. Called after a game, on joining and on resume. */
    fun flush() {
        if (flushing || queue.isEmpty() || !joined) return
        flushing = true
        sendNext()
    }

    private fun sendNext() {
        val item = queue.firstOrNull()
        if (item == null || !joined) { flushing = false; return }
        val unsigned = parse(item.body)
        val endedAt = unsigned?.get("endedAt")?.let { (it as? JsonPrimitive)?.content?.toLongOrNull() } ?: 0
        if (unsigned == null || now() - endedAt * 1000 > MAX_AGE_MS || item.attempts >= MAX_ATTEMPTS) {
            drop(item); return sendNext()
        }
        worker.background {
            val reply = try { http.send("POST", "/v1/scores", signed(unsigned).toString()) } catch (e: IOException) { null }
            worker.main { handle(item, reply) }
        }
    }

    private fun handle(item: Pending, reply: HttpReply?) {
        if (reply?.code == 429) {
            // One game every 5 seconds: wait as asked and carry on with the rest, unless it
            // keeps saying so (another device of this player's posting too), then next time.
            if (++tooSoon > MAX_TOO_SOON) { tooSoon = 0; flushing = false; return }
            val wait = (reply.retryAfterSeconds ?: 5L).coerceIn(1L, MAX_WAIT_SECONDS)
            worker.mainAfter(wait * 1000) { sendNext() }
            return
        }
        tooSoon = 0
        when (reply?.code) {
            null -> { flushing = false; return }        // offline: next time
            201 -> {
                drop(item)
                val verified = parse(reply.body)?.get("verified")?.let { (it as? JsonPrimitive)?.booleanOrNull } ?: true
                setNotice(if (verified) null else WorldwideNotice.UNVERIFIED)
            }
            409 -> drop(item)                            // this game is on the board already
            404 -> {                                     // the player is gone (left elsewhere, or removed)
                gone()
                flushing = false; return
            }
            401, 403 -> {                                // couldn't verify this device: try again later
                setNotice(WorldwideNotice.UNVERIFIED)
                bump(item)
                flushing = false; return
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

    /** [unsigned] with a Play Integrity proof bound to it, or `{"kind":"none"}` without one. */
    private fun signed(unsigned: JsonObject): JsonObject {
        val token = runCatching { integrity.token(CanonicalJson.requestHash(unsigned)) }.getOrNull()
        val proof = if (token != null) buildJsonObject { put("kind", "playintegrity"); put("token", token) }
        else buildJsonObject { put("kind", "none") }
        return JsonObject(unsigned + ("proof" to proof))
    }

    // MARK: - Boards

    /** The top 100 of [kind], and where the player stands on it. */
    fun board(kind: WorldwideBoardKind, done: (BoardResult) -> Unit) {
        val id = identity.playerId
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

    private fun parse(s: String): JsonObject? = runCatching { Json.parseToJsonElement(s).jsonObject }.getOrNull()
    private fun playerOf(body: String): String? = parse(body)?.string("playerId")
    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
}
