package ca.wilsonlam.bricks

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ca.wilsonlam.bricks.game.KeyValueStore
import ca.wilsonlam.bricks.game.Palette
import ca.wilsonlam.bricks.game.SyncedSettings

/** SharedPreferences behind the game's store, so saves land in the app's own data. */
class PrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String?) { prefs.edit().putString(key, value).apply() }
    override fun getInt(key: String, default: Int) = prefs.getInt(key, default)
    override fun putInt(key: String, value: Int) { prefs.edit().putInt(key, value).apply() }
    override fun getBoolean(key: String): Boolean? = if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    override fun putBoolean(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
    override fun getLong(key: String, default: Long) = prefs.getLong(key, default)
    override fun putLong(key: String, value: Long) { prefs.edit().putLong(key, value).apply() }
    override fun contains(key: String) = prefs.contains(key)
}

/**
 * The handful of preferences behind the gear icon. Port of Settings.swift: each one is
 * written straight away, so a choice survives quitting the app the same way a game does.
 */
class Settings(private val store: KeyValueStore, isPhone: Boolean, private val effects: Effects) : SyncedSettings {

    private object Key {
        const val DARK = "bricks.darkMode"
        const val VIBRATIONS = "bricks.vibrations"
        const val FLOAT_PIECES = "bricks.floatPieces"
        const val SOUNDS = "bricks.sounds"
        const val FESTIVE = "bricks.festive"
    }

    /**
     * Called when the Christmas theme is switched, with the value it is switching to, so
     * the board can put its pastels back. Set once the model exists.
     */
    var onFestiveChanged: ((Boolean) -> Unit)? = null

    /**
     * The Christmas theme: every repaint dresses the board in red and green instead of a
     * rainbow or a single colour, and the background, gift marks, banners, toasts, the
     * wordmark and the filled buttons follow. On by default; switching it off puts the
     * pastels back. Mirrored into `Palette.festive`, which the rules read.
     */
    private var festiveState by mutableStateOf(store.getBoolean(Key.FESTIVE) ?: true)
    var festive: Boolean
        get() = festiveState
        set(value) {
            festiveState = value
            store.putBoolean(Key.FESTIVE, value)
            Palette.festive = value
            onFestiveChanged?.invoke(value)
        }

    private var darkState by mutableStateOf(store.getBoolean(Key.DARK) ?: false)
    var isDark: Boolean
        get() = darkState
        set(value) { darkState = value; store.putBoolean(Key.DARK, value) }

    // Vibrations and sounds default to on.
    private var vibrationsState by mutableStateOf(store.getBoolean(Key.VIBRATIONS) ?: true)
    var vibrations: Boolean
        get() = vibrationsState
        set(value) { vibrationsState = value; store.putBoolean(Key.VIBRATIONS, value); effects.hapticsEnabled = value }

    /**
     * Whether a dragged piece floats above the finger instead of sitting under it. On by
     * default on a phone, where a finger covers more of the small cells; off on a tablet.
     */
    private var floatState by mutableStateOf(store.getBoolean(Key.FLOAT_PIECES) ?: isPhone)
    var floatPieces: Boolean
        get() = floatState
        set(value) { floatState = value; store.putBoolean(Key.FLOAT_PIECES, value) }

    private var soundsState by mutableStateOf(store.getBoolean(Key.SOUNDS) ?: true)
    var sounds: Boolean
        get() = soundsState
        set(value) { soundsState = value; store.putBoolean(Key.SOUNDS, value); effects.soundsEnabled = value }

    init {
        effects.hapticsEnabled = vibrationsState
        effects.soundsEnabled = soundsState
        Palette.festive = festiveState
    }

    private val all = listOf(Key.DARK, Key.VIBRATIONS, Key.FLOAT_PIECES, Key.SOUNDS, Key.FESTIVE)

    /** The settings the player has actually set, for the Saved Games snapshot. */
    override fun export(): Map<String, Boolean> =
        all.mapNotNull { key -> store.getBoolean(key)?.let { key to it } }.toMap()

    /** After a reinstall: takes the saved choice for anything not set on this device yet. */
    override fun adoptMissing(values: Map<String, Boolean>) {
        for ((key, value) in values) {
            if (store.getBoolean(key) != null) continue
            when (key) {
                Key.DARK -> isDark = value
                Key.VIBRATIONS -> vibrations = value
                Key.FLOAT_PIECES -> floatPieces = value
                Key.SOUNDS -> sounds = value
                Key.FESTIVE -> festive = value
            }
        }
    }
}
