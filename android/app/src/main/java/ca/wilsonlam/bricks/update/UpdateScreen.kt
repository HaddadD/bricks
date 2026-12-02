package ca.wilsonlam.bricks.update

/** Where the update screen is in its work. */
enum class UpdatePhase {
    /** Waiting for the player to tap Update. */
    READY,
    /** Fetching the new APK (GitHub copies). */
    DOWNLOADING,
    /** Handed to the system installer (GitHub copies). */
    INSTALLING,
    /** Android won't let BRICKS! install apps until the player allows it in Settings. */
    NEEDS_PERMISSION,
    /** Something went wrong; Update tries again, and the fallback link is offered. */
    FAILED,
}

/** The other way to get the update, offered under the button. */
enum class UpdateFallback { GOOGLE_PLAY, DOWNLOAD_PAGE }

/**
 * What the "update required" screen shows. It covers the game while it's up; the game
 * stays saved underneath.
 */
data class UpdateScreen(
    /** The version to update to, or null when the channel doesn't say (Google Play). */
    val version: String?,
    val phase: UpdatePhase = UpdatePhase.READY,
    /** Download progress, 0 to 1, or null while the size isn't known. */
    val progress: Float? = null,
    /** The fallback link, or null to show none. */
    val fallback: UpdateFallback? = null,
    /**
     * The GitHub copy must be swapped for Google Play's (update/PlayMove.kt): the screen
     * shows the two steps, uninstall and get it on Google Play, instead of Update.
     */
    val moveToPlay: Boolean = false,
)
