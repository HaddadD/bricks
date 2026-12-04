package ca.wilsonlam.bricks.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * When BRICKS! is out on Google Play for everyone, the GitHub copy stops and asks the
 * player to switch to Google Play's: uninstall this copy, then install from Google Play.
 * (The two are signed differently, so Google Play can't update over the GitHub copy.)
 *
 * Two things must both be true, so Wilson decides when, and players are never sent to a
 * page that isn't there:
 *
 * 1. **The switch:** a published GitHub release tagged `android-play` exists on
 *    HaddadD/bricks. Wilson creates it once the Play production release is live; deleting
 *    it turns the switch off again.
 * 2. **The page is live:** the public Play listing answers 200 and is BRICKS!'s. While
 *    the app is only in closed testing it answers 404.
 *
 * Anything else — offline, rate limited, a captive portal, a page that isn't what's
 * expected — lets the player in (fail open), as the update checks do.
 */
object PlayMove {
    const val TAG = "android-play"
    const val PACKAGE = "ca.wilsonlam.bricks"
    const val TAG_URL = "https://api.github.com/repos/${GitHubReleases.REPO}/releases/tags/$TAG"
    /** The public page; `hl=en` only for checking it, so the answer doesn't vary. */
    const val LISTING_URL = "https://play.google.com/store/apps/details?id=$PACKAGE"
    const val MARKET_URL = "market://details?id=$PACKAGE"

    /** One GET: the status code and the body. Throws when there is no answer. */
    fun interface Fetch {
        fun get(url: String): Pair<Int, String>
    }

    fun required(fetch: Fetch): Boolean = try {
        switchOn(fetch) && listingLive(fetch)
    } catch (e: Exception) {
        false
    }

    private fun switchOn(fetch: Fetch): Boolean {
        val (code, body) = fetch.get(TAG_URL)
        if (code != 200) return false
        val o = Json.parseToJsonElement(body) as? JsonObject ?: return false
        val tag = (o["tag_name"] as? JsonPrimitive)?.content
        val draft = (o["draft"] as? JsonPrimitive)?.booleanOrNull
        return tag == TAG && draft != true
    }

    private fun listingLive(fetch: Fetch): Boolean {
        val (code, body) = fetch.get("$LISTING_URL&hl=en")
        return code == 200 && body.contains("id=$PACKAGE")
    }
}
