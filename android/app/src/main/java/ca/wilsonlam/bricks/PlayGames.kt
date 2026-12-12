package ca.wilsonlam.bricks

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ca.wilsonlam.bricks.game.Achievement
import ca.wilsonlam.bricks.game.CloudSave
import ca.wilsonlam.bricks.game.CloudSaves
import ca.wilsonlam.bricks.game.GamesService
import ca.wilsonlam.bricks.game.Leaderboard
import ca.wilsonlam.bricks.game.PlayGamesConfig
import com.google.android.gms.games.PlayGames as Pgs
import com.google.android.gms.games.PlayGamesSdk
import com.google.android.gms.games.SnapshotsClient
import com.google.android.gms.games.snapshot.Snapshot
import com.google.android.gms.games.snapshot.SnapshotMetadataChange
import com.google.android.gms.tasks.Task
import java.lang.ref.WeakReference

/**
 * Google Play Games Services v2: sign-in, achievements, leaderboards and Saved Games.
 * Port of the GameKit half of GameCenter.swift, and the iCloud half of GameSync.swift.
 *
 * With the placeholder ids in games-ids.xml (anything but a numeric project id) Play
 * Games is off: the SDK is never initialised, nothing is called, and every method here
 * does nothing. Signed out, the same — the game keeps everything locally and reports it
 * all once the player signs in.
 *
 * v2 signs players in by itself at launch if they've used Play Games before; nobody is
 * prompted. A player who isn't signed in gets the sign-in button where iOS shows its
 * Game Center button.
 */
class PlayGames(private val context: Context) : GamesService, CloudSaves {

    companion object {
        private const val TAG = "PlayGames"
        /** The one Saved Games snapshot. */
        const val SNAPSHOT = "bricks-save"
        /** Rounds of conflict resolution before giving up until the next sync. */
        private const val MAX_CONFLICT_ROUNDS = 3
    }

    /** False with placeholder ids: Play Games is never touched. */
    val enabled: Boolean = PlayGamesConfig.isConfigured(context.getString(R.string.game_services_project_id))

    var signedIn by mutableStateOf(false)
        private set
    override val isSignedIn: Boolean get() = signedIn

    /**
     * Debug builds' `--es playgames preview` (or `signedout`): shows the signed-in buttons
     * (or the sign-in ones) without Play Games, for screenshots (iOS's
     * `-gameCenterPreview`). Nothing is sent.
     */
    var preview by mutableStateOf<String?>(null)

    /** Hears every sign-in check: whether signed in, and whether that just changed. */
    var onStatus: ((signedIn: Boolean, changed: Boolean) -> Unit)? = null

    private var activity: WeakReference<Activity>? = null
    /** The activity, for anything that shows a screen: not once it is on its way out. */
    private val current: Activity? get() = activity?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
    /**
     * The activity, for background calls (Saved Games, achievements, leaderboards), right
     * up to onDestroy. Leaving with Back marks it finishing before onStop, which is exactly
     * when the last game is synced and checkpointed.
     */
    private val alive: Activity? get() = activity?.get()?.takeUnless { it.isDestroyed }

    /** Called once from the Application. */
    fun initialize() {
        if (!enabled) {
            Log.i(TAG, "Play Games is off: games-ids.xml still has placeholder ids")
            return
        }
        PlayGamesSdk.initialize(context)
    }

    /** The activity came to the foreground: check sign-in (v2 signs in automatically). */
    fun resumed(activity: Activity) {
        this.activity = WeakReference(activity)
        if (!enabled) return
        Pgs.getGamesSignInClient(activity).isAuthenticated().addOnCompleteListener { task ->
            update(task.isSuccessful && task.result?.isAuthenticated == true)
        }
    }

    fun destroyed(activity: Activity) {
        if (this.activity?.get() === activity) this.activity = null
    }

    /** The sign-in button: asks Play Games to sign the player in. */
    fun signIn() {
        val activity = current ?: return
        if (!enabled) return
        Pgs.getGamesSignInClient(activity).signIn().addOnCompleteListener { task ->
            update(task.isSuccessful && task.result?.isAuthenticated == true)
        }
    }

    /**
     * A one-time server auth code for the signed-in player, for the worldwide board's
     * server to swap for their Play Games ID and name. [serverClientId] is the Web OAuth
     * client of the Play Games project. Null when signed out or when Play Games says no;
     * [done] runs on the main thread.
     */
    fun serverAuthCode(serverClientId: String, done: (String?) -> Unit) {
        val activity = alive
        if (!enabled || !signedIn || activity == null) return done(null)
        try {
            Pgs.getGamesSignInClient(activity).requestServerSideAccess(serverClientId, /* forceRefreshToken = */ false)
                .addOnCompleteListener { task ->
                    if (!task.isSuccessful) Log.w(TAG, "No server auth code", task.exception)
                    done(if (task.isSuccessful) task.result else null)
                }
        } catch (e: Exception) {
            Log.w(TAG, "No server auth code", e)
            done(null)
        }
    }

    private fun update(now: Boolean) {
        val changed = now != signedIn
        signedIn = now
        // A Play Games hiccup after sign-in must never crash the game.
        try {
            onStatus?.invoke(now, changed)
        } catch (e: Exception) {
            Log.w(TAG, "Play Games status update failed", e)
        }
    }

    // MARK: - Screens

    fun showAchievements() {
        val activity = current ?: return
        if (!signedIn) return
        show(Pgs.getAchievementsClient(activity).achievementsIntent, activity)
    }

    fun showLeaderboards() {
        val activity = current ?: return
        if (!signedIn) return
        show(Pgs.getLeaderboardsClient(activity).allLeaderboardsIntent, activity)
    }

    private fun show(intent: Task<Intent>, activity: Activity) {
        intent.addOnSuccessListener { runCatching { activity.startActivityForResult(it, 9001) } }
            .addOnFailureListener { Log.w(TAG, "Couldn't open Play Games", it) }
    }

    // MARK: - Achievements and leaderboards (GamesService)

    private fun id(resource: Int): String? =
        context.getString(resource).takeUnless { PlayGamesConfig.isPlaceholder(it) }

    override fun setSteps(achievement: Achievement, steps: Int) {
        val activity = alive ?: return
        val id = id(GameIds.of(achievement)) ?: return
        if (signedIn) Pgs.getAchievementsClient(activity).setSteps(id, steps)
    }

    override fun unlock(achievement: Achievement) {
        val activity = alive ?: return
        val id = id(GameIds.of(achievement)) ?: return
        if (signedIn) Pgs.getAchievementsClient(activity).unlock(id)
    }

    override fun submitScore(leaderboard: Leaderboard, value: Long) {
        val activity = alive ?: return
        val id = id(GameIds.of(leaderboard)) ?: return
        if (signedIn) Pgs.getLeaderboardsClient(activity).submitScore(id, value)
    }

    // MARK: - Saved Games (CloudSaves)

    override fun sync(merge: (CloudSave?) -> CloudSave?, done: (Boolean) -> Unit) {
        val activity = alive
        if (activity == null || !signedIn) return done(false)
        val client = Pgs.getSnapshotsClient(activity)
        client.open(SNAPSHOT, true, SnapshotsClient.RESOLUTION_POLICY_MANUAL)
            .addOnSuccessListener { safely(done) { opened(client, it, merge, done, 0) } }
            .addOnFailureListener { Log.w(TAG, "Couldn't open the saved game", it); done(false) }
    }

    private fun opened(
        client: SnapshotsClient,
        result: SnapshotsClient.DataOrConflict<Snapshot>,
        merge: (CloudSave?) -> CloudSave?,
        done: (Boolean) -> Unit,
        round: Int,
    ) {
        // getConflict() throws unless there is one, so ask isConflict first.
        val conflict = if (result.isConflict) result.conflict else null
        if (conflict != null) {
            // Two devices wrote while apart. Settle it by the same rule as everything
            // else: the newer game, the best of the rest. Then carry on with the result.
            if (round >= MAX_CONFLICT_ROUNDS) return done(false)
            val mine = read(conflict.snapshot)
            val theirs = read(conflict.conflictingSnapshot)
            // A side this build can't read is kept as it is; the next round then finds it
            // unreadable and leaves it alone, as below.
            val resolving = when (val r = CloudSave.resolve(
                (mine as? Contents.Save)?.save, mine == Contents.Unreadable,
                (theirs as? Contents.Save)?.save, theirs == Contents.Unreadable,
            )) {
                CloudSave.Resolution.KeepMine -> client.resolveConflict(conflict.conflictId, conflict.snapshot)
                CloudSave.Resolution.KeepTheirs -> client.resolveConflict(conflict.conflictId, conflict.conflictingSnapshot)
                is CloudSave.Resolution.Write -> {
                    val contents = conflict.resolutionSnapshotContents
                    contents.writeBytes(CloudSave.encode(r.save))
                    client.resolveConflict(conflict.conflictId, conflict.snapshot.metadata.snapshotId, change(r.save), contents)
                }
            }
            resolving
                .addOnSuccessListener { safely(done) { opened(client, it, merge, done, round + 1) } }
                .addOnFailureListener { Log.w(TAG, "Couldn't resolve a saved game conflict", it); done(false) }
            return
        }

        val snapshot = result.data ?: return done(false)
        val saved = when (val contents = read(snapshot)) {
            Contents.Empty -> null
            is Contents.Save -> contents.save
            Contents.Unreadable -> {
                // A read that failed, or a save from a newer build: never write over it.
                client.discardAndClose(snapshot)
                return done(false)
            }
        }
        val write = try {
            merge(saved)
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't merge the saved game", e)
            client.discardAndClose(snapshot)
            return done(false)
        }
        if (write == null) {
            client.discardAndClose(snapshot)
            return done(true)
        }
        snapshot.snapshotContents.writeBytes(CloudSave.encode(write))
        client.commitAndClose(snapshot, change(write))
            .addOnSuccessListener { done(true) }
            .addOnFailureListener { Log.w(TAG, "Couldn't write the saved game", it); done(false) }
    }

    /**
     * Saved Games must never take the game down: anything the Play Games library throws
     * while a save is read, merged or written is logged and the sync just doesn't happen.
     */
    private inline fun safely(noinline done: (Boolean) -> Unit, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "Saved game sync failed", e)
            done(false)
        }
    }

    /** What a snapshot holds. Only an empty one counts as "nothing saved yet". */
    private sealed interface Contents {
        data object Empty : Contents
        data class Save(val save: CloudSave) : Contents
        data object Unreadable : Contents
    }

    private fun read(snapshot: Snapshot): Contents {
        val bytes = try {
            snapshot.snapshotContents.readFully()
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't read the saved game", e)
            return Contents.Unreadable
        }
        if (bytes == null || bytes.isEmpty()) return Contents.Empty
        return CloudSave.decode(bytes)?.let { Contents.Save(it) } ?: Contents.Unreadable
    }

    private fun change(save: CloudSave?): SnapshotMetadataChange =
        SnapshotMetadataChange.Builder()
            .setDescription(context.getString(R.string.bricks))
            .setProgressValue((save?.best ?: 0).toLong())
            .build()
}
