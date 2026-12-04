package ca.wilsonlam.bricks

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import ca.wilsonlam.bricks.game.HttpReply
import ca.wilsonlam.bricks.game.IntegrityTokens
import ca.wilsonlam.bricks.game.WorldwideHttp
import ca.wilsonlam.bricks.game.WorldwideWorker
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityManager.PrepareIntegrityTokenRequest
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenProvider
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenRequest
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The leaderboard Worker (leaderboard/ in the repo). */
object WorldwideServer {
    const val BASE_URL = "https://bricks-leaderboard.wilsonlam-ca.workers.dev"

    /**
     * The Google Cloud project Play Integrity tokens are made for: BRICKS!'s Play Games
     * project (regal-eon-175508). The server decodes them with a service account from the
     * same project. See android/README.md, Worldwide board.
     */
    const val CLOUD_PROJECT_NUMBER = 1017526365047L
}

/** HttpURLConnection to the Worker. Never logs bodies or paths: they carry the player ID. */
class HttpWorldwide(private val userAgent: String) : WorldwideHttp {
    override fun send(method: String, path: String, body: String?): HttpReply {
        val connection = URL(WorldwideServer.BASE_URL + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code >= 400) connection.errorStream else connection.inputStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val retry = connection.getHeaderField("Retry-After")?.toLongOrNull()
            return HttpReply(code, text, retry)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e)
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Play Integrity standard requests. The token provider is prepared once (warmed at launch)
 * and asked for a token bound to each request's hash. Anything that fails gives null, and
 * the request goes without a proof, which the server refuses while it requires one.
 */
class PlayIntegrity(context: Context) : IntegrityTokens {
    companion object { private const val TAG = "Worldwide" }

    private val manager = IntegrityManagerFactory.createStandard(context.applicationContext)
    @Volatile private var provider: StandardIntegrityTokenProvider? = null

    /** Off the main thread, at launch, so the first game's token is quick. */
    fun warm() {
        Executors.newSingleThreadExecutor().execute { runCatching { prepare() } }
    }

    @Synchronized
    private fun prepare(): StandardIntegrityTokenProvider {
        provider?.let { return it }
        val request = PrepareIntegrityTokenRequest.builder().setCloudProjectNumber(WorldwideServer.CLOUD_PROJECT_NUMBER).build()
        return try {
            Tasks.await(manager.prepareIntegrityToken(request), 30, TimeUnit.SECONDS).also { provider = it }
        } catch (e: Exception) {
            Log.w(TAG, "Play Integrity unavailable: ${e.cause?.message ?: e.message}")
            throw e
        }
    }

    override fun token(requestHash: String): String? {
        repeat(2) { attempt ->
            try {
                val request = StandardIntegrityTokenRequest.builder().setRequestHash(requestHash).build()
                return Tasks.await(prepare().request(request), 30, TimeUnit.SECONDS).token()
            } catch (e: Exception) {
                // A provider can go stale; make a fresh one and try once more.
                provider = null
                if (attempt == 1) Log.w(TAG, "No integrity token: ${e.cause?.message ?: e.message}")
            }
        }
        return null
    }
}

/** One background thread for the network, results back on the main looper. */
class AndroidWorker : WorldwideWorker {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    override fun background(work: () -> Unit) { executor.execute(work) }
    override fun main(action: () -> Unit) { main.post(action) }
    override fun mainAfter(delayMillis: Long, action: () -> Unit) { main.postDelayed(action, delayMillis) }
}
