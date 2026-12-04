package ca.wilsonlam.bricks.game

/** Where saves and settings go. SharedPreferences on Android, a map in the tests. */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun getInt(key: String, default: Int): Int
    fun putInt(key: String, value: Int)
    fun getBoolean(key: String): Boolean?
    fun putBoolean(key: String, value: Boolean)
    fun getLong(key: String, default: Long): Long
    fun putLong(key: String, value: Long)
    fun contains(key: String): Boolean
}

class MemoryStore : KeyValueStore {
    val values = HashMap<String, Any>()
    override fun getString(key: String) = values[key] as? String
    override fun putString(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
    override fun getInt(key: String, default: Int) = values[key] as? Int ?: default
    override fun putInt(key: String, value: Int) { values[key] = value }
    override fun getBoolean(key: String) = values[key] as? Boolean
    override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    override fun getLong(key: String, default: Long) = values[key] as? Long ?: default
    override fun putLong(key: String, value: Long) { values[key] = value }
    override fun contains(key: String) = values.containsKey(key)
}

/**
 * Runs something a little later on the game's thread — the clear and blast animations
 * finishing, a toast going away. The app posts to the main looper; the tests run a
 * virtual clock they move on by hand.
 */
fun interface Scheduler {
    fun after(delayMillis: Long, action: () -> Unit)
}

/** The sounds and haptics the rules ask for. Everything defaults to doing nothing. */
interface GameEffects {
    fun place() {}
    fun lineClear() {}
    fun powerUp() {}
    fun gameOver() {}
    fun milestone() {}
    fun hapticTap() {}
    fun hapticClear(lines: Int) {}
    fun hapticReward() {}
}

/** What achievements would be measured on. Port of `GameEvent` in Achievements.swift. */
sealed interface GameEvent {
    /** A fresh board. */
    data object NewGame : GameEvent
    /** A piece went down; `family` is [Shape.family]. */
    data class Placed(val family: Int) : GameEvent
    /** That piece completed lines. */
    data class Cleared(
        val rows: Int, val cols: Int, val gifts: Int, val filled: Int, val emptied: Boolean, val points: Int,
    ) : GameEvent
    /** That piece completed nothing. */
    data object Missed : GameEvent
    data class Score(val score: Int) : GameEvent
    /** A gift was won; `stock` is how many of each power-up the player then holds. */
    data class GiftClaimed(val stock: List<Int>) : GameEvent
    /** `bricks` is how many the hammer or bomb removed (0 for the others). */
    data class UsedPowerUp(val power: String, val bricks: Int) : GameEvent
    /** A milestone celebration, by its index in the celebration list. */
    data class Celebration(val index: Int) : GameEvent
    data object GameOver : GameEvent
}

/**
 * The short-lived banner shown when a gift is collected or a power-up fires. The UI turns
 * each into its localized text.
 */
sealed interface Toast {
    /** "+%lld pts" for a multi-line clear. */
    data class Points(val award: Int) : Toast
    /** "%lld pts!" when a milestone is passed. */
    data class Milestone(val points: Int) : Toast
    data object GiftAppeared : Toast
    /** "+100 bonus!" when a gift is claimed with every power-up full. */
    data object Bonus : Toast
    /** "%@ +1" for the power-up a gift paid. */
    data class PowerUpWon(val power: PowerUp) : Toast
    data object Shuffled : Toast
    data object NothingToUndo : Toast
    data object MoveUndone : Toast
}
