package ca.wilsonlam.bricks

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import ca.wilsonlam.bricks.update.CheckThrottle
import ca.wilsonlam.bricks.update.GitHubRelease
import ca.wilsonlam.bricks.update.GitHubReleases
import ca.wilsonlam.bricks.update.GitHubUpdateCheck
import ca.wilsonlam.bricks.update.PlayMove
import ca.wilsonlam.bricks.update.ReleaseFeed
import ca.wilsonlam.bricks.update.UpdateFallback
import ca.wilsonlam.bricks.update.UpdatePhase
import ca.wilsonlam.bricks.update.UpdateScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL

/** The GitHub build updates itself from GitHub releases. */
fun channelUpdates(app: Application): ChannelUpdates = GitHubUpdates(app)

/**
 * Self-update for the APK attached to GitHub releases. On launch and on resume, at most
 * hourly, it reads the repo's releases; when the newest `android-` one is newer than this
 * copy and has been out for a day, the update screen covers the game. Update downloads
 * that release's APK to the cache, checks it is BRICKS! with a higher version code, and
 * hands it to the system installer, which asks the player to confirm.
 *
 * Android only lets an app install another once the player allows it ("Install unknown
 * apps"); until then Update explains why and opens that setting, and coming back carries
 * on. Any failure shows a short message and a link to the release's page to download it
 * by hand. A failed check lets the player in.
 */
class GitHubUpdates(private val app: Application) : ChannelUpdates {

    companion object {
        private const val TAG = "GitHubUpdates"
        private const val TIMEOUT_MILLIS = 10_000
    }

    private val state = mutableStateOf<UpdateScreen?>(null)
    override val screen: State<UpdateScreen?> get() = state

    private val scope = MainScope()
    private val throttle = CheckThrottle(now = System::currentTimeMillis)
    private val userAgent = "BRICKS-Android/${BuildConfig.VERSION_NAME}"
    private var release: GitHubRelease? = null
    private var activity = WeakReference<Activity>(null)
    private var work: Job? = null

    override fun resumed(activity: ComponentActivity) {
        this.activity = WeakReference(activity)
        val shown = state.value
        if (shown != null) {
            // Back from Settings with installing allowed: carry on with the update.
            if (shown.phase == UpdatePhase.NEEDS_PERMISSION && canInstall()) download()
            return
        }
        if (BuildConfig.DEBUG || !throttle.due()) return
        val installed = BuildConfig.VERSION_NAME
        val check = GitHubUpdateCheck(
            feed = HttpReleaseFeed(userAgent),
            installedVersion = installed,
            now = System::currentTimeMillis,
            graceMillis = BuildConfig.UPDATE_GRACE_MILLIS,
        )
        scope.launch {
            // Once BRICKS! is on Google Play for everyone (and Wilson has flipped the
            // switch), this copy asks to be swapped for that one instead of updating.
            val moved = withContext(Dispatchers.IO) { PlayMove.required(HttpFetch(userAgent)) }
            Log.i(TAG, "Switch to Google Play: $moved")
            if (moved) {
                if (state.value == null) state.value = UpdateScreen(version = null, moveToPlay = true)
                return@launch
            }
            val required = withContext(Dispatchers.IO) { check.requiredRelease() }
            Log.i(TAG, "Installed $installed; required update: ${required?.tag ?: "none"}")
            if (required != null && state.value == null) {
                release = required
                state.value = UpdateScreen(version = required.version)
            }
        }
    }

    override fun update(activity: ComponentActivity) {
        // Switching to Google Play: this is "Get it on Google Play".
        if (state.value?.moveToPlay == true) return openPlay(activity)
        if (work?.isActive == true) return
        // The debug preview has nothing to download.
        if (release == null) return openFallback(activity)
        if (!canInstall()) return show(UpdatePhase.NEEDS_PERMISSION)
        download()
    }

    override fun allowInstalls(activity: ComponentActivity) {
        try {
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't open the install setting", e)
            show(UpdatePhase.FAILED)
        }
    }

    override fun openFallback(activity: ComponentActivity) {
        runCatching {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release?.pageUrl ?: GitHubReleases.PAGE)))
        }
    }

    override fun preview() {
        state.value = UpdateScreen(version = "9.9")
    }

    override fun previewMoveToPlay() {
        state.value = UpdateScreen(version = null, moveToPlay = true)
    }

    /** BRICKS! in the Play Store app, or its public page in the browser without one. */
    private fun playIntents(): List<Intent> = listOf(
        Intent(Intent.ACTION_VIEW, Uri.parse(PlayMove.MARKET_URL)).setPackage("com.android.vending"),
        Intent(Intent.ACTION_VIEW, Uri.parse(PlayMove.LISTING_URL)),
    )

    private fun openPlay(activity: ComponentActivity) {
        for (intent in playIntents()) {
            if (runCatching { activity.startActivity(intent) }.isSuccess) return
        }
    }

    /**
     * "Uninstall this copy". The app is gone once it's uninstalled, so BRICKS!'s Google
     * Play page opens first, underneath the system's uninstall prompt: once the player
     * confirms, Google Play is right there with Install.
     */
    override fun uninstall(activity: ComponentActivity) {
        val delete = Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))
        for (play in playIntents()) {
            if (play.resolveActivity(app.packageManager) == null) continue
            if (runCatching { activity.startActivities(arrayOf(play, delete)) }.isSuccess) return
        }
        runCatching { activity.startActivity(delete) }
    }

    private fun show(phase: UpdatePhase, progress: Float? = null) {
        val current = state.value ?: UpdateScreen(version = release?.version)
        state.value = current.copy(
            phase = phase,
            progress = progress,
            // Once something has failed, the download page stays on offer.
            fallback = if (phase == UpdatePhase.FAILED) UpdateFallback.DOWNLOAD_PAGE else current.fallback,
        )
    }

    private fun canInstall() = app.packageManager.canRequestPackageInstalls()

    private fun download() {
        val target = release ?: return
        work?.cancel()
        show(UpdatePhase.DOWNLOADING, 0f)
        work = scope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    fetch(target) { fraction ->
                        scope.launch {
                            if (state.value?.phase == UpdatePhase.DOWNLOADING) show(UpdatePhase.DOWNLOADING, fraction)
                        }
                    }
                }
                withContext(Dispatchers.IO) { verify(apk) }
                show(UpdatePhase.INSTALLING)
                withContext(Dispatchers.IO) { install(apk) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update failed", e)
                show(UpdatePhase.FAILED)
            }
        }
    }

    /** Downloads the release's APK into the cache, reporting progress from 0 to 1. */
    private fun fetch(target: GitHubRelease, progress: (Float) -> Unit): File {
        val dir = File(app.cacheDir, "updates")
        dir.deleteRecursively()
        if (!dir.mkdirs()) throw IOException("Can't make $dir")
        val file = File(dir, target.apkName?.takeIf { '/' !in it } ?: "BRICKS.apk")
        Log.i(TAG, "Downloading ${target.apkUrl}")
        val connection = URL(target.apkUrl).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MILLIS
            connection.readTimeout = 3 * TIMEOUT_MILLIS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", userAgent)
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            val total = connection.contentLengthLong.takeIf { it > 0 } ?: target.apkSize
            var done = 0L
            var shown = -1
            connection.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            val percent = (done * 100 / total).toInt()
                            if (percent != shown) { shown = percent; progress(done.toFloat() / total) }
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("Downloaded $done of $total bytes")
            Log.i(TAG, "Downloaded ${file.name}, $done bytes")
            return file
        } finally {
            connection.disconnect()
        }
    }

    /** Refuses anything that isn't BRICKS! with a higher version code than this copy. */
    private fun verify(apk: File) {
        val pm = app.packageManager
        val archive = pm.getPackageArchiveInfo(apk.path, 0) ?: throw IOException("Not an APK")
        if (archive.packageName != app.packageName) throw IOException("The APK is ${archive.packageName}")
        val installed = pm.getPackageInfo(app.packageName, 0)
        if (archive.code() <= installed.code()) {
            throw IOException("The APK is version ${archive.code()}, not newer than ${installed.code()}")
        }
        Log.i(TAG, "Verified ${archive.packageName} ${archive.versionName} (${archive.code()})")
    }

    /** Hands the APK to the system installer; `installStatus` hears back. */
    private fun install(apk: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(apk.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { output ->
                        input.copyTo(output)
                        session.fsync(output)
                    }
                }
                val intent = Intent(app, UpdateInstallReceiver::class.java)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(app, id, intent, flags).intentSender)
            }
        } catch (e: Exception) {
            installer.abandonSession(id)
            throw e
        }
    }

    /** The installer's answer, through `UpdateInstallReceiver`. */
    fun installStatus(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i(TAG, "Install status $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // The system's "Update this app?" prompt.
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirm == null) return show(UpdatePhase.FAILED)
                val shown = activity.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
                try {
                    if (shown != null) shown.startActivity(confirm)
                    else context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    Log.w(TAG, "Couldn't show the install prompt", e)
                    show(UpdatePhase.FAILED)
                }
            }
            // The new version replaces this one, which closes.
            PackageInstaller.STATUS_SUCCESS -> Unit
            // The player turned the prompt down: back to the Update button.
            PackageInstaller.STATUS_FAILURE_ABORTED -> show(UpdatePhase.READY)
            else -> show(UpdatePhase.FAILED)
        }
    }

    private fun PackageInfo.code(): Long =
        if (Build.VERSION.SDK_INT >= 28) longVersionCode else @Suppress("DEPRECATION") versionCode.toLong()
}

/** GitHub's releases list, unauthenticated, with a 10-second timeout. */
/** A plain GET for PlayMove: the status and the body (up to 2 MB). */
private class HttpFetch(private val userAgent: String) : PlayMove.Fetch {
    override fun get(url: String): Pair<Int, String> {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", userAgent)
            if (url.contains("api.github.com")) connection.setRequestProperty("Accept", "application/vnd.github+json")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) return code to ""
            val body = connection.inputStream.bufferedReader().use { r ->
                val buf = CharArray(8192); val out = StringBuilder()
                while (out.length < 2_000_000) { val n = r.read(buf); if (n < 0) break; out.append(buf, 0, n) }
                out.toString()
            }
            return code to body
        } finally {
            connection.disconnect()
        }
    }
}

private class HttpReleaseFeed(private val userAgent: String) : ReleaseFeed {
    override fun fetch(page: Int): String {
        val connection = URL(GitHubReleases.url(page)).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            connection.setRequestProperty("User-Agent", userAgent)
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}

/** Hears back from the system installer for `GitHubUpdates`. Declared in src/github/AndroidManifest.xml. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updates = (context.applicationContext as? BricksApp)?.updates as? GitHubUpdates ?: return
        updates.installStatus(context, intent)
    }
}
