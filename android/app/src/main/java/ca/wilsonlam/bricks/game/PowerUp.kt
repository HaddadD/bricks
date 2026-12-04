package ca.wilsonlam.bricks.game

/** The five power-ups, in the order the bar shows them. Port of PowerUp.swift. */
enum class PowerUp(val rawValue: String, val tintHex: Int) {
    HAMMER("hammer", 0xFFB59E),
    BOMB("bomb", 0xFFA8C5),
    SHUFFLE("shuffle", 0x8FDDE7),
    ROTATE("rotate", 0xA8E6B8),
    UNDO("undo", 0xC8AEF0);

    /** Instant power-ups fire the moment they are tapped; the others wait for a target. */
    val isInstant: Boolean get() = this == SHUFFLE || this == UNDO

    /**
     * What to do next once armed, for a touch screen. The bomb's is only its first step —
     * aiming. Confirming it is [Hint.BOMB_CONFIRM].
     */
    val targetHint: Hint?
        get() = when (this) {
            HAMMER -> Hint.HAMMER_TARGET
            BOMB -> Hint.BOMB_TARGET
            ROTATE -> Hint.ROTATE_TARGET
            SHUFFLE, UNDO -> null
        }

    companion object {
        const val MAX_PER_TYPE = 5

        fun fromRaw(raw: String): PowerUp? = entries.firstOrNull { it.rawValue == raw }
    }
}

/**
 * The banner an armed power-up shows. The UI maps each to its string resource
 * ("Tap a brick to smash it" and so on).
 */
enum class Hint { HAMMER_TARGET, BOMB_TARGET, ROTATE_TARGET, BOMB_CONFIRM }
