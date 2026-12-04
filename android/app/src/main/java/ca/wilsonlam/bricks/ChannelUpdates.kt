package ca.wilsonlam.bricks

import androidx.activity.ComponentActivity
import androidx.compose.runtime.State
import ca.wilsonlam.bricks.update.UpdateScreen

/**
 * Required updates, the Android side of UpdateCheck.swift. Each build channel has its own
 * (`channelUpdates` in src/play and src/github):
 *
 * - **play** — Google Play copies update only from Google Play, through Play's In-App
 *   Updates, with Play's own full-screen update first and this app's screen if the
 *   player backs out of it.
 * - **github** — the APK on GitHub releases updates itself from the newest `android-`
 *   release there.
 *
 * Debug builds never check. Anything that fails lets the player in.
 */
interface ChannelUpdates {
    /** The update screen, or null while the game may be played. */
    val screen: State<UpdateScreen?>

    /** From `onCreate`, before the activity starts (Play registers its result callback here). */
    fun attach(activity: ComponentActivity) {}

    /** From `onResume`: checks, at most hourly, and picks up where an update left off. */
    fun resumed(activity: ComponentActivity)

    /** The Update button. */
    fun update(activity: ComponentActivity)

    /** The button that sends the player to Settings to allow installing apps (GitHub). */
    fun allowInstalls(activity: ComponentActivity) {}

    /** The fallback link: the Play Store page, or the release's download page. */
    fun openFallback(activity: ComponentActivity)

    /** Debug builds: shows the screen without checking (`--es update required`). */
    fun preview()

    /** The GitHub copy's "Uninstall this copy" step (update/PlayMove.kt). */
    fun uninstall(activity: ComponentActivity) {}

    /** Debug builds: shows the switch-to-Google-Play screen (`--es update play`). */
    fun previewMoveToPlay() {}
}
