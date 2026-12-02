package ca.wilsonlam.bricks

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import ca.wilsonlam.bricks.update.CheckThrottle
import ca.wilsonlam.bricks.update.UpdateFallback
import ca.wilsonlam.bricks.update.UpdatePhase
import ca.wilsonlam.bricks.update.UpdateRules
import ca.wilsonlam.bricks.update.UpdateScreen
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import com.google.android.play.core.ktx.isImmediateUpdateAllowed
import com.google.android.play.core.ktx.requestAppUpdateInfo
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import com.google.android.play.core.install.model.ActivityResult as PlayResult

/** The Google Play build gets its updates from Google Play. */
fun channelUpdates(app: Application): ChannelUpdates = PlayUpdates(app)

/**
 * Google Play's In-App Updates. Once Play has known about a newer version for a day (or
 * it's released at priority 4 or 5), the update is required: Play's own full-screen
 * immediate update starts, and if the player backs out of it, or it fails, this app's
 * update screen covers the game, with Update to start Play's again and a link to the
 * Play Store page.
 *
 * Only a copy Google Play installed asks: a sideloaded or debug one has nothing for Play
 * to update, as UpdateCheck.swift skips TestFlight and Xcode builds. A Play error lets
 * the player in.
 */
class PlayUpdates(private val app: Application) : ChannelUpdates {

    companion object {
        private const val TAG = "PlayUpdates"
        private const val PLAY_STORE = "com.android.vending"
    }

    private val state = mutableStateOf<UpdateScreen?>(null)
    override val screen: State<UpdateScreen?> get() = state

    private val scope = MainScope()
    private val throttle = CheckThrottle(now = System::currentTimeMillis)
    private val manager: AppUpdateManager by lazy { AppUpdateManagerFactory.create(app) }
    private var launcher: ActivityResultLauncher<IntentSenderRequest>? = null

    /** Play's update screen is up. */
    private var flowShowing = false

    private val enabled: Boolean by lazy { !BuildConfig.DEBUG && installedByPlay() }

    override fun attach(activity: ComponentActivity) {
        launcher = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            flowShowing = false
            // RESULT_OK: Play installs the update and restarts the app. Anything else leaves
            // this app's screen over the game.
            when (result.resultCode) {
                Activity.RESULT_OK -> Unit
                PlayResult.RESULT_IN_APP_UPDATE_FAILED -> show(UpdatePhase.FAILED)
                else -> show(UpdatePhase.READY)
            }
        }
    }

    override fun resumed(activity: ComponentActivity) {
        if (!enabled || flowShowing) return
        if (state.value != null) {
            // The screen is up. An update Play was already installing carries on (Google's
            // DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS); otherwise the player taps Update.
            scope.launch {
                val info = info() ?: return@launch
                if (info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS) start(info)
            }
            return
        }
        if (!throttle.due()) return
        scope.launch {
            val info = info() ?: return@launch
            val inProgress = info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
            val forced = UpdateRules.playForcesUpdate(
                available = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE,
                immediateAllowed = info.isImmediateUpdateAllowed,
                stalenessDays = info.clientVersionStalenessDays(),
                priority = info.updatePriority(),
            )
            Log.i(TAG, "Play: availability ${info.updateAvailability()}, code ${info.availableVersionCode()}, " +
                "${info.clientVersionStalenessDays()} days, priority ${info.updatePriority()} -> ${if (forced || inProgress) "required" else "fine"}")
            if (forced || inProgress) {
                show(UpdatePhase.READY)
                start(info)
            }
        }
    }

    override fun update(activity: ComponentActivity) {
        show(UpdatePhase.READY)
        scope.launch {
            // Each update flow needs fresh info from Play.
            val info = info()
            val startable = info != null && (
                info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS ||
                    (info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE && info.isImmediateUpdateAllowed)
                )
            if (startable) start(info!!) else show(UpdatePhase.FAILED)
        }
    }

    override fun openFallback(activity: ComponentActivity) {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${app.packageName}")).setPackage(PLAY_STORE)
        try {
            activity.startActivity(market)
        } catch (e: ActivityNotFoundException) {
            runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${app.packageName}")))
            }
        }
    }

    override fun preview() = show(UpdatePhase.READY)

    private fun show(phase: UpdatePhase) {
        state.value = UpdateScreen(version = null, phase = phase, fallback = UpdateFallback.GOOGLE_PLAY)
    }

    private suspend fun info(): AppUpdateInfo? = try {
        manager.requestAppUpdateInfo()
    } catch (e: Exception) {
        // Not installed from Play for this account, Play missing or out of date, offline.
        Log.i(TAG, "No update info from Play: $e")
        null
    }

    private fun start(info: AppUpdateInfo) {
        val launcher = launcher ?: return show(UpdatePhase.FAILED)
        flowShowing = try {
            manager.startUpdateFlowForResult(info, launcher, AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE))
        } catch (e: Exception) {
            Log.w(TAG, "Couldn't start Play's update", e)
            false
        }
        if (!flowShowing) show(UpdatePhase.FAILED)
    }

    private fun installedByPlay(): Boolean = runCatching {
        val installer = if (Build.VERSION.SDK_INT >= 30) {
            app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            app.packageManager.getInstallerPackageName(app.packageName)
        }
        Log.i(TAG, "Installed by $installer")
        installer == PLAY_STORE
    }.getOrDefault(false)
}
