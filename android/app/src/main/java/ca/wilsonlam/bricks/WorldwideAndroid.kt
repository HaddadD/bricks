package ca.wilsonlam.bricks

import android.os.Handler
import android.os.Looper
import ca.wilsonlam.bricks.game.HttpReply
import ca.wilsonlam.bricks.game.WorldwideHttp
import ca.wilsonlam.bricks.game.WorldwideWorker
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** The leaderboard Worker (leaderboard/ in the repo). */
object WorldwideServer {
    const val BASE_URL = "https://bricks-leaderboard.wilsonlam-ca.workers.dev"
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

/** One background thread for the network, results back on the main looper. */
class AndroidWorker : WorldwideWorker {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    override fun background(work: () -> Unit) { executor.execute(work) }
    override fun main(action: () -> Unit) { main.post(action) }
    override fun mainAfter(delayMillis: Long, action: () -> Unit) { main.postDelayed(action, delayMillis) }
}
