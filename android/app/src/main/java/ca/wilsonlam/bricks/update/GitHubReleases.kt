package ca.wilsonlam.bricks.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant

/** One Android release on GitHub, with what the updater needs from it. */
data class GitHubRelease(
    val tag: String,
    val version: String,
    /** `published_at`, in milliseconds. */
    val publishedAt: Long,
    /** The release's web page, the fallback when the download or install fails. */
    val pageUrl: String,
    val apkName: String?,
    val apkUrl: String?,
    val apkSize: Long,
)

/**
 * Reads the GitHub releases list (`GET /repos/HaddadD/bricks/releases`). The repo holds
 * every platform's releases; Android's are the ones tagged `android-<version>`, and
 * they're marked pre-release, which counts.
 */
object GitHubReleases {
    const val REPO = "HaddadD/bricks"
    /** Releases per page of the list; GitHub's maximum. */
    const val PER_PAGE = 100
    /**
     * Pages read at most. The list is newest first and holds every platform's releases
     * (the Mac ships one with every build), so Android's can sit past the first page.
     */
    const val MAX_PAGES = 5
    fun url(page: Int) = "https://api.github.com/repos/$REPO/releases?per_page=$PER_PAGE&page=$page"
    const val PAGE = "https://github.com/$REPO/releases"
    const val TAG_PREFIX = "android-"

    private val dotted = Regex("""\d+(\.\d+)*""")

    /** `android-1.1.1` → "1.1.1"; anything else (another platform, `android-beta`) → null. */
    fun versionFromTag(tag: String): String? {
        if (!tag.startsWith(TAG_PREFIX)) return null
        val version = tag.removePrefix(TAG_PREFIX).removePrefix("v")
        return if (dotted.matches(version)) version else null
    }

    /** Every published Android release in the list, skipping drafts and other platforms. Throws on JSON that isn't a list. */
    fun parse(json: String): List<GitHubRelease> = parsePage(json).first

    /** [parse], plus how many entries the page had in all, so a short page says it was the last. */
    fun parsePage(json: String): Pair<List<GitHubRelease>, Int> {
        val list = Json.parseToJsonElement(json) as? JsonArray
            ?: throw IllegalArgumentException("Not a list of releases")
        return list.mapNotNull { (it as? JsonObject)?.let(::release) } to list.size
    }

    private fun release(o: JsonObject): GitHubRelease? {
        if (o.bool("draft") != false) return null
        val tag = o.string("tag_name") ?: return null
        val version = versionFromTag(tag) ?: return null
        val published = o.string("published_at")
            ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
            ?: return null
        val apk = (o["assets"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { it.string("name")?.endsWith(".apk", ignoreCase = true) == true }
        return GitHubRelease(
            tag = tag,
            version = version,
            publishedAt = published,
            pageUrl = o.string("html_url") ?: PAGE,
            apkName = apk?.string("name"),
            apkUrl = apk?.string("browser_download_url"),
            apkSize = (apk?.get("size") as? JsonPrimitive)?.longOrNull ?: -1,
        )
    }

    /** The newest Android release: the highest version, the later one if two share it. */
    fun newest(releases: List<GitHubRelease>): GitHubRelease? =
        releases.fold(null as GitHubRelease?) { best, r ->
            when {
                best == null -> r
                AppVersion.isOlder(best.version, r.version) -> r
                AppVersion.isOlder(r.version, best.version) -> best
                r.publishedAt > best.publishedAt -> r
                else -> best
            }
        }

    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.bool(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull
}

/**
 * Where the releases list comes from, one page (from 1) at a time: GitHub's API in the
 * app, a string in the tests. Throws when it can't be had.
 */
fun interface ReleaseFeed {
    fun fetch(page: Int): String
}

/**
 * The GitHub copy's version of UpdateCheck.check(): the release this copy must update
 * to, or null to let the player in. Anything that goes wrong (offline, rate limited, a
 * page that isn't JSON, a release without an APK to install) lets them in.
 */
class GitHubUpdateCheck(
    private val feed: ReleaseFeed,
    private val installedVersion: String,
    private val now: () -> Long,
    private val graceMillis: Long = UpdateRules.GRACE_MILLIS,
) {
    /**
     * Required once any release newer than this copy is past its day of grace, even while
     * a still newer one is inside it; the update then installs the newest there is, so the
     * player isn't asked again a day later.
     */
    fun requiredRelease(): GitHubRelease? = try {
        val releases = releases()
        val t = now()
        val due = releases.any { UpdateRules.isRequired(installedVersion, it.version, it.publishedAt, t, graceMillis) }
        if (!due) null
        else GitHubReleases.newest(releases.filter { it.apkUrl != null && AppVersion.isOlder(installedVersion, it.version) })
    } catch (e: Exception) {
        null
    }

    /**
     * The Android releases, on as many pages as it takes: reading stops at the last page,
     * or once a page has shown a release this copy needn't look past — one no newer than
     * it, or one already past its grace (the list is newest first, so what follows is older).
     */
    private fun releases(): List<GitHubRelease> {
        val all = ArrayList<GitHubRelease>()
        for (page in 1..GitHubReleases.MAX_PAGES) {
            val (found, size) = GitHubReleases.parsePage(feed.fetch(page))
            all += found
            val t = now()
            val enough = found.any { !AppVersion.isOlder(installedVersion, it.version) || t - it.publishedAt > graceMillis }
            if (enough || size < GitHubReleases.PER_PAGE) break
        }
        return all
    }
}
