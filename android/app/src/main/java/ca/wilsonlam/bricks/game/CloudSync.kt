package ca.wilsonlam.bricks.game

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.max

/**
 * What the Play Games Saved Games snapshot holds: the game in progress and when it was
 * saved, the best score, the achievement stats, and the settings. The Android side of
 * GameSync.swift's iCloud package, plus the stats and settings so a reinstall gets
 * everything back.
 */
@Serializable
data class CloudSave(
    val version: Int = 1,
    /** The game in progress, as [GameModel.savedGame] writes it; null before the first move. */
    val game: String? = null,
    /** When [game] was saved, in milliseconds. */
    val savedAt: Long = 0,
    val best: Int = 0,
    val stats: PlayerStats = PlayerStats(),
    /** The settings the player has chosen, by key; a missing key was never set. */
    val settings: Map<String, Boolean> = emptyMap(),
    /** The worldwide board's player, so a reinstall keeps the same entry; the newer copy wins. */
    val worldwide: WorldwideIdentity? = null,
) {
    /** Whether [other]'s game in progress is the one to keep over this one's. */
    fun loses(other: CloudSave): Boolean = other.game != null && (game == null || other.savedAt > savedAt)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /**
         * Two saves as one, the GameSync.swift way: whichever game was saved last wins,
         * the best score is the best of both, and the stats take the larger of every
         * counter (sets joined). Settings: [mine] wins where both have one. Used for this
         * device against the cloud, and for two cloud versions in conflict.
         */
        fun merge(mine: CloudSave, theirs: CloudSave?): CloudSave {
            if (theirs == null) return mine
            val theirsWins = mine.loses(theirs)
            val winner = if (theirsWins) theirs else mine
            return CloudSave(
                game = winner.game,
                savedAt = winner.savedAt,
                best = max(max(mine.best, theirs.best), max(mine.stats.bestScore, theirs.stats.bestScore)),
                stats = mine.stats.merged(theirs.stats, otherGameWins = theirsWins),
                settings = theirs.settings + mine.settings,
                worldwide = WorldwideIdentity.newer(mine.worldwide, theirs.worldwide),
            )
        }

        /**
         * How to settle two cloud versions written while apart ([mine] is the server's,
         * [theirs] the conflicting one). Null means an empty snapshot; [mineUnreadable] and
         * [theirsUnreadable] mark a version this build can't read — a failed read, or a save
         * from a newer build. That version is kept exactly as it is: writing the readable
         * one over it would throw away a game this build simply doesn't understand.
         */
        fun resolve(mine: CloudSave?, mineUnreadable: Boolean, theirs: CloudSave?, theirsUnreadable: Boolean): Resolution {
            if (mineUnreadable) return Resolution.KeepMine
            if (theirsUnreadable) return Resolution.KeepTheirs
            val resolved = if (mine == null) theirs else merge(mine, theirs)
            return if (resolved == null) Resolution.KeepMine else Resolution.Write(resolved)
        }

        fun encode(save: CloudSave): ByteArray = json.encodeToString(serializer(), save).toByteArray(Charsets.UTF_8)

        /** Null for an empty snapshot (just created: there's nothing saved yet) or one this build can't read. */
        fun decode(bytes: ByteArray?): CloudSave? {
            if (bytes == null || bytes.isEmpty()) return null
            return runCatching { json.decodeFromString(serializer(), bytes.toString(Charsets.UTF_8)) }.getOrNull()
        }
    }

    /** What [resolve] settles a Saved Games conflict with. */
    sealed interface Resolution {
        /** The server's version, unchanged. */
        data object KeepMine : Resolution
        /** The conflicting version, unchanged. */
        data object KeepTheirs : Resolution
        /** Both versions merged into a new one. */
        data class Write(val save: CloudSave) : Resolution
    }
}

/**
 * Saved Games as the game sees it. The app's implementation opens the one snapshot,
 * resolving any conflict with [CloudSave.merge]; the tests use an in-memory fake.
 */
interface CloudSaves {
    /**
     * Reads the snapshot and hands what it holds to [merge] (null when nothing has been
     * saved yet). Whatever [merge] returns is written back; null writes nothing. [done]
     * hears whether the read (and any write) worked. There is no way to write without
     * reading first, so a fresh install can't overwrite a save it hasn't seen.
     */
    fun sync(merge: (CloudSave?) -> CloudSave?, done: (Boolean) -> Unit)
}

/** The settings that travel in the save. */
interface SyncedSettings {
    /** The settings the player has set, by key. */
    fun export(): Map<String, Boolean>
    /** Takes the saved value of any setting not set on this device yet (a fresh install). */
    fun adoptMissing(values: Map<String, Boolean>)
}

/** The worldwide board's identity, as it travels in the save. */
interface SyncedIdentity {
    fun export(): WorldwideIdentity?
    /** Takes [other] if it is newer than this device's. */
    fun adopt(other: WorldwideIdentity?)
}

/**
 * Keeps the game, best score, stats and settings in the Play Games snapshot. Port of
 * GameSync.swift with Saved Games in place of iCloud: read on launch and on coming back
 * to the foreground, written soon after moves, straight away on game over and on going
 * to the background. Whichever device played last wins the game in progress; the best
 * score and stats are the best of them all. Signed out or offline, nothing changes: the
 * local save stays the source of truth and goes up at the next sync.
 */
class CloudSync(
    private val model: GameModel,
    private val progress: PlayerProgress,
    private val settings: SyncedSettings,
    private val scheduler: Scheduler,
    /**
     * Where this install notes that it has read Saved Games. Not backed up, so a reinstall
     * starts without the note.
     */
    private val marks: KeyValueStore,
    /** Null while signed out (or with Play Games off): nothing is read or written. */
    var cloud: CloudSaves? = null,
    /** The worldwide board's player, or null to leave it out. */
    private val identity: SyncedIdentity? = null,
) {
    companion object {
        /** Moves in quick succession go up as one write. */
        const val SAVE_DELAY_MS = 4_000L
        const val READ_KEY = "bricks.cloud.read"
    }

    private var syncing = false
    private var again = false
    private var saveToken = 0

    /** The last sync's outcome, for the tests and the logs. */
    var lastSyncOk: Boolean? = null
        private set

    /** Listens to the model's saves: a game over goes up at once, a move soon after. */
    fun attach() {
        val previous = model.onSaved
        model.onSaved = { data, at ->
            previous?.invoke(data, at)
            if (model.isGameOver) syncNow() else saveSoon()
        }
    }

    /** What this device has, as a snapshot would hold it. */
    fun local(): CloudSave = CloudSave(
        game = model.savedGame,
        savedAt = model.savedAt,
        best = model.best,
        stats = progress.stats,
        settings = settings.export(),
        worldwide = identity?.export(),
    )

    fun saveSoon() {
        if (cloud == null) return
        saveToken += 1
        val token = saveToken
        scheduler.after(SAVE_DELAY_MS) { if (token == saveToken) syncNow() }
    }

    /** Reads the snapshot, takes anything newer from it, and writes back what it's missing. */
    fun syncNow() {
        val cloud = cloud ?: return
        saveToken += 1   // this sync covers any write that was waiting
        if (syncing) { again = true; return }
        syncing = true
        cloud.sync(::reconcile) { ok ->
            lastSyncOk = ok
            syncing = false
            if (again) { again = false; syncNow() }
        }
    }

    /**
     * Takes what [saved] has that this device doesn't, and returns what to write back:
     * null when the snapshot already has everything this device has.
     */
    internal fun reconcile(saved: CloudSave?): CloudSave? {
        // Until this install has read Saved Games once, whatever it has is a fresh start
        // (a reinstall, perhaps a piece placed before sign-in finished): it counts as older
        // than any saved game, so the cloud's comes back whole rather than being replaced.
        val firstRead = !marks.contains(READ_KEY)
        val mine = local().let { if (firstRead) it.copy(savedAt = -1) else it }
        if (saved != null) {
            val merged = CloudSave.merge(mine, saved)
            val cloudGameWins = mine.loses(saved)
            if (cloudGameWins && merged.game != null) {
                model.adopt(merged.game, merged.savedAt, merged.best, force = firstRead)
            } else if (merged.best > model.best) {
                model.adopt("", 0, merged.best)
            }
            progress.adopt(merged.stats)
            settings.adoptMissing(saved.settings)
            identity?.adopt(merged.worldwide)
        }
        marks.putBoolean(READ_KEY, true)
        val now = local()
        return if (now == saved) null else now
    }
}
