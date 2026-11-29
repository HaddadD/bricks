package ca.wilsonlam.bricks

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import ca.wilsonlam.bricks.game.PowerUp
import ca.wilsonlam.bricks.game.Toast
import ca.wilsonlam.bricks.ui.BricksTheme
import ca.wilsonlam.bricks.ui.GameScreen

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as BricksApp

        // A phone plays in portrait, as the iPhone app does; a tablet turns any way.
        if (resources.configuration.smallestScreenWidthDp < 600) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }

        val startWithSettings = BuildConfig.DEBUG && savedInstanceState == null && applyDebugFlags(app)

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
            BricksTheme(dark) {
                game?.let { GameScreen(it, app.model, app.settings, app.effects, startWithSettings) }
            }
        }
    }

    /**
     * Debug builds take launch extras that seed a state to look at, like the iPhone app's
     * DEBUG launch arguments:
     *
     *     adb shell am start -n ca.wilsonlam.bricks/.MainActivity --es seed demo
     *
     * `seed`: demo, gameover, combo:<n>, celebrate:<n>, toast, bomb, rotate.
     * `dark` / `float`: true or false. `settings`: true opens the settings sheet.
     * Returns whether to open settings.
     */
    private fun applyDebugFlags(app: BricksApp): Boolean {
        val extras = intent.extras ?: return false
        extras.getString("dark")?.let { app.settings.isDark = it == "true" }
        extras.getString("float")?.let { app.settings.floatPieces = it == "true" }
        val model = app.model
        val seed = extras.getString("seed")
        when {
            seed == null -> Unit
            seed == "demo" -> model.seedDemoBoard()
            seed == "gameover" -> model.seedGameOver()
            seed.startsWith("combo:") -> { model.seedDemoBoard(); model.seedCombo(seed.substringAfter(':').toInt()) }
            seed.startsWith("celebrate:") -> { model.seedDemoBoard(); model.seedCelebration(seed.substringAfter(':').toInt()) }
            seed == "toast" -> { model.seedDemoBoard(); model.seedToast(Toast.PowerUpWon(PowerUp.BOMB), PowerUp.BOMB) }
            seed == "bomb" -> { model.seedDemoBoard(); model.tapPowerUp(PowerUp.BOMB); model.applyTargetedPower(3, 2) }
            seed == "rotate" -> { model.seedDemoBoard(); model.testSetPowerUp(PowerUp.ROTATE, 2); model.tapPowerUp(PowerUp.ROTATE) }
        }
        return extras.getString("settings") == "true"
    }
}
