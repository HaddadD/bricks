package ca.wilsonlam.bricks

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import ca.wilsonlam.bricks.game.Achievement
import ca.wilsonlam.bricks.game.PowerUp
import ca.wilsonlam.bricks.game.Toast
import ca.wilsonlam.bricks.ui.BricksTheme
import ca.wilsonlam.bricks.ui.GameScreen
import ca.wilsonlam.bricks.ui.GamesUi
import ca.wilsonlam.bricks.ui.UpdateRequired
import ca.wilsonlam.bricks.ui.WorldwideSheet

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as BricksApp

        // A phone plays in portrait, as the iPhone app does; a tablet turns any way.
        if (resources.configuration.smallestScreenWidthDp < 600) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        app.updates.attach(this)
        val startWithSettings = BuildConfig.DEBUG && savedInstanceState == null && applyDebugFlags(app)
        val startWithWorldwide = BuildConfig.DEBUG && savedInstanceState == null && intent.extras?.getString("worldwide") == "true"

        setContent {
            val dark = app.settings.isDark
            // The status and navigation bar icons follow the app's own dark mode setting.
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                )
            }
            val game by app.snapshot
            val earned by app.earned
            val playGames = app.playGames
            var showingWorldwide by rememberSaveable { mutableStateOf(startWithWorldwide) }
            val worldwideVersion by app.worldwideVersion
            val games = GamesUi(
                available = playGames.enabled || playGames.preview != null,
                signedIn = playGames.signedIn || playGames.preview == "preview",
                earned = earned,
                onSignIn = { playGames.signIn() },
                onAchievements = { playGames.showAchievements() },
                onLeaderboards = { playGames.showLeaderboards() },
                onWorldwide = { showingWorldwide = true },
            )
            val update by app.updates.screen
            BricksTheme(dark, app.settings.festive) {
                Box(Modifier.fillMaxSize()) {
                    game?.let { GameScreen(it, app.model, app.settings, app.effects, startWithSettings, games) }
                    if (showingWorldwide) {
                        WorldwideSheet(app.worldwide, worldwideVersion, onSignIn = { playGames.signIn() }, onDismiss = { showingWorldwide = false })
                    }
                    // A required update covers the game, which stays saved underneath.
                    update?.let {
                        UpdateRequired(
                            it,
                            onUpdate = { app.updates.update(this@MainActivity) },
                            onAllowInstalls = { app.updates.allowInstalls(this@MainActivity) },
                            onFallback = { app.updates.openFallback(this@MainActivity) },
                            onUninstall = { app.updates.uninstall(this@MainActivity) },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Checks Play Games sign-in, then reads Saved Games (GameSync.refresh on iOS).
        (application as BricksApp).playGames.resumed(this)
        // Launch and coming back: is an update required? (UpdateCheck.check on iOS)
        (application as BricksApp).updates.resumed(this)
        // Anything the worldwide board didn't get (offline, too soon) goes now.
        (application as BricksApp).worldwide.flush()
    }

    override fun onStop() {
        super.onStop()
        // Going to the background: the game so far onto the leaderboards, and into
        // Saved Games.
        val app = application as BricksApp
        app.progress.checkpoint()
        app.cloudSync.syncNow()
    }

    override fun onDestroy() {
        (application as BricksApp).playGames.destroyed(this)
        super.onDestroy()
    }

    /**
     * Debug builds take launch extras that seed a state to look at, like the iPhone app's
     * DEBUG launch arguments:
     *
     *     adb shell am start -n ca.wilsonlam.bricks/.MainActivity --es seed demo
     *
     * `seed`: demo, gameover, combo:<n>, celebrate:<n>, toast, bomb, rotate.
     * `dark` / `float`: true or false. `settings`: true opens the settings sheet.
     * `playgames`: `preview` shows the signed-in Play Games buttons without signing in;
     * `signedout` shows the sign-in buttons.
     * `update`: `required` shows the update screen without checking (iOS's -updateRequired).
     * Returns whether to open settings.
     */
    private fun applyDebugFlags(app: BricksApp): Boolean {
        val extras = intent.extras ?: return false
        extras.getString("dark")?.let { app.settings.isDark = it == "true" }
        extras.getString("float")?.let { app.settings.floatPieces = it == "true" }
        extras.getString("festive")?.let { app.settings.festive = it == "true" }
        val model = app.model
        extras.getString("playgames")?.let { app.playGames.preview = it }
        if (extras.getString("update") == "required") app.updates.preview()
        if (extras.getString("update") == "play") app.updates.previewMoveToPlay()
        val seed = extras.getString("seed")
        if (seed != null) app.staged = true
        when {
            seed == null -> Unit
            seed == "demo" -> model.seedDemoBoard()
            seed == "gameover" -> {
                model.seedGameOver()
                // As iOS's -gameOver: a few achievements on the card.
                app.earned.value = listOf(Achievement.DOUBLE, Achievement.CROSSROADS, Achievement.LINES_50, Achievement.GIFTS_1, Achievement.HAMMER)
            }
            seed.startsWith("combo:") -> { model.seedDemoBoard(); model.seedCombo(seed.substringAfter(':').toInt()) }
            seed.startsWith("celebrate:") -> { model.seedDemoBoard(); model.seedCelebration(seed.substringAfter(':').toInt()) }
            seed == "toast" -> { model.seedDemoBoard(); model.seedToast(Toast.PowerUpWon(PowerUp.BOMB), PowerUp.BOMB) }
            seed == "bomb" -> { model.seedDemoBoard(); model.tapPowerUp(PowerUp.BOMB); model.applyTargetedPower(3, 2) }
            seed == "rotate" -> { model.seedDemoBoard(); model.testSetPowerUp(PowerUp.ROTATE, 2); model.tapPowerUp(PowerUp.ROTATE) }
        }
        return extras.getString("settings") == "true"
    }
}
