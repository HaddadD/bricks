package ca.wilsonlam.bricks

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import ca.wilsonlam.bricks.game.Achievement
import ca.wilsonlam.bricks.game.CloudSync
import ca.wilsonlam.bricks.game.GameModel
import ca.wilsonlam.bricks.game.PlayerProgress
import ca.wilsonlam.bricks.game.Scheduler
import ca.wilsonlam.bricks.game.Worldwide
import ca.wilsonlam.bricks.game.WorldwideAuth
import ca.wilsonlam.bricks.ui.GameSnapshot

/**
 * Holds the one game for the life of the process, so rotating the screen or switching
 * dark mode never rebuilds it. The model is plain Kotlin; this wires it to the main
 * thread's clock, SharedPreferences, and the sounds and haptics, and to Google Play
 * Games: achievement stats and leaderboards (PlayerProgress), and Saved Games (CloudSync).
 *
 * Everything the player would want back after reinstalling — the game, best score,
 * power-ups, stats and settings — lives in the "bricks" preferences file, which Auto
 * Backup carries (res/xml/backup_rules.xml). What Play Games has been sent lives apart in
 * "playgames", which isn't backed up: it belongs to the account and is resent on sign-in.
 */
class BricksApp : Application() {

    lateinit var model: GameModel
        private set
    lateinit var settings: Settings
        private set
    lateinit var effects: Effects
        private set
    lateinit var playGames: PlayGames
        private set
    lateinit var progress: PlayerProgress
        private set
    lateinit var cloudSync: CloudSync
        private set

    /** Required updates from this build's channel: Google Play, or GitHub releases. */
    lateinit var updates: ChannelUpdates
        private set

    /** The worldwide board (game/Worldwide.kt): shared with every platform, for players signed in to Play Games. */
    lateinit var worldwide: Worldwide
        private set
    /** Moves on with every change to [worldwide], so its screen redraws. */
    val worldwideVersion = mutableStateOf(0)

    /** Achievements earned this game, for the game-over card. */
    val earned = mutableStateOf<List<Achievement>>(emptyList())

    /** A debug launch staged a board to look at: keep it off Saved Games. */
    var staged = false

    /** What the screen draws, refreshed on every change the model makes. */
    val snapshot = mutableStateOf<GameSnapshot?>(null)

    override fun onCreate() {
        super.onCreate()
        val store = PrefsStore(getSharedPreferences("bricks", Context.MODE_PRIVATE))
        val sent = PrefsStore(getSharedPreferences("playgames", Context.MODE_PRIVATE))
        val main = Handler(Looper.getMainLooper())
        val scheduler = Scheduler { delay, action -> main.postDelayed(action, delay) }
        effects = Effects(this)
        // A phone has a short side under 600dp; float pieces start on there, off on a tablet.
        val isPhone = resources.configuration.smallestScreenWidthDp < 600
        settings = Settings(store, isPhone, effects)
        model = GameModel(store, scheduler, effects = effects)
        model.onChange = { snapshot.value = GameSnapshot.of(model) }
        // Switching Christmas off puts the board's holly and pine back to pastels.
        settings.onFestiveChanged = { model.retheme(it) }
        snapshot.value = GameSnapshot.of(model)
        updates = channelUpdates(this)

        // Play Games. With games-ids.xml's placeholders it stays off: the SDK is never
        // started and nothing is sent, but the stats are still kept for later.
        playGames = PlayGames(this)
        playGames.initialize()

        // The worldwide board. A player signed in to Play Games is on it, and each game they
        // finish goes to it; a staged debug board never does. Without Play Games, or before
        // play_games_server.xml has the server's client ID, the board can only be read.
        val serverClientId = getString(R.string.play_games_server_client_id)
        val auth = if (playGames.enabled && Worldwide.isServerClientId(serverClientId)) {
            WorldwideAuth { done -> playGames.serverAuthCode(serverClientId, done) }
        } else null
        worldwide = Worldwide(
            store = store,
            http = HttpWorldwide("BRICKS-Android/${BuildConfig.VERSION_NAME}"),
            auth = auth,
            worker = AndroidWorker(),
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        )
        worldwide.onChange = { worldwideVersion.value += 1 }
        model.onProgress = { if (!staged) worldwide.progress(it) }
        model.onFinished = { if (!staged) worldwide.submit(it) }

        progress = PlayerProgress(store, scheduler, games = playGames, sentStore = sent)
        progress.onChange = { earned.value = progress.earnedThisGame }
        progress.attach(model)
        earned.value = progress.earnedThisGame
        cloudSync = CloudSync(model, progress, settings, scheduler, marks = sent)
        cloudSync.attach()
        playGames.onStatus = { signedIn, changed ->
            cloudSync.cloud = if (signedIn && !staged) playGames else null
            // Just signed in: everything earned so far goes up (GameCenter.authenticated).
            if (signedIn && changed) progress.resync()
            // Launch, coming back, or signing in: pick up a game saved elsewhere, or after
            // a reinstall, and offer this one.
            if (signedIn) cloudSync.syncNow()
            // Signed in: onto the worldwide board, and anything waiting goes. Signed out:
            // nothing more is sent.
            worldwide.playGamesStatus(signedIn)
        }
    }
}
