package ca.wilsonlam.bricks

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import ca.wilsonlam.bricks.game.GameModel
import ca.wilsonlam.bricks.game.Scheduler
import ca.wilsonlam.bricks.ui.GameSnapshot

/**
 * Holds the one game for the life of the process, so rotating the screen or switching
 * dark mode never rebuilds it. The model is plain Kotlin; this wires it to the main
 * thread's clock, SharedPreferences, and the sounds and haptics.
 */
class BricksApp : Application() {

    lateinit var model: GameModel
        private set
    lateinit var settings: Settings
        private set
    lateinit var effects: Effects
        private set

    /** What the screen draws, refreshed on every change the model makes. */
    val snapshot = mutableStateOf<GameSnapshot?>(null)

    override fun onCreate() {
        super.onCreate()
        val store = PrefsStore(getSharedPreferences("bricks", Context.MODE_PRIVATE))
        val main = Handler(Looper.getMainLooper())
        effects = Effects(this)
        // A phone has a short side under 600dp; float pieces start on there, off on a tablet.
        val isPhone = resources.configuration.smallestScreenWidthDp < 600
        settings = Settings(store, isPhone, effects)
        model = GameModel(store, Scheduler { delay, action -> main.postDelayed(action, delay) }, effects = effects)
        model.onChange = { snapshot.value = GameSnapshot.of(model) }
        snapshot.value = GameSnapshot.of(model)
    }
}
