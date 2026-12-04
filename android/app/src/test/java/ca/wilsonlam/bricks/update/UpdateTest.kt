package ca.wilsonlam.bricks.update

import ca.wilsonlam.bricks.game.Checks
import org.junit.Test
import java.io.IOException
import java.time.Instant

/** Required updates: the version rule, GitHub's releases list, the day's grace, and failing open. */
class UpdateTest : Checks() {

    private val hour = UpdateRules.HOUR_MILLIS
    private val now = Instant.parse("2026-12-05T12:00:00Z").toEpochMilli()

    /** A release as GitHub's API lists it, with only the fields the app reads (and a few it doesn't). */
    private fun release(
        tag: String,
        published: String? = "2026-12-01T10:00:00Z",
        draft: Boolean = false,
        prerelease: Boolean = true,
        apk: String? = "BRICKS-${tag.substringAfter('-')}.apk",
    ): String {
        val assets = if (apk == null) "[]" else """
            [{"name": "checksums.txt", "size": 80, "browser_download_url": "https://example.com/checksums.txt"},
             {"name": "$apk", "size": 2187101, "content_type": "application/vnd.android.package-archive",
              "browser_download_url": "https://github.com/HaddadD/bricks/releases/download/$tag/$apk"}]"""
        return """
            {"id": 1, "tag_name": "$tag", "name": "BRICKS! $tag", "draft": $draft, "prerelease": $prerelease,
             "created_at": "2026-12-01T09:00:00Z", "published_at": ${published?.let { "\"$it\"" } ?: "null"},
             "html_url": "https://github.com/HaddadD/bricks/releases/tag/$tag", "author": {"login": "x"},
             "assets": $assets}"""
    }

    private fun list(vararg releases: String) = releases.joinToString(",", "[", "]")

    @Test
    fun olderThan() {
        val v = AppVersion
        check(v.isOlder("1.1", "1.1.1"), "1.1 is older than 1.1.1")
        check(v.isOlder("1.1.0", "1.1.1"), "1.1.0 is older than 1.1.1")
        check(!v.isOlder("1.1.1", "1.1.1"), "a version isn't older than itself")
        check(!v.isOlder("1.1", "1.1.0") && !v.isOlder("1.1.0", "1.1"), "1.1 equals 1.1.0")
        check(v.isOlder("1.9", "1.10"), "1.10 is newer than 1.9, compared as numbers")
        check(!v.isOlder("1.10", "1.9"), "and not the other way round")
        check(v.isOlder("1.9.9", "2"), "a major version beats every minor one")
        check(!v.isOlder("2.0", "1.99.99"), "2.0 isn't older than 1.99.99")
        check(v.isOlder("1.1", "1.1.0.1"), "a fourth part counts")
        check(!v.isOlder(" 1.2 ", "1.2"), "spaces around parts are ignored")
    }

    @Test
    fun tags() {
        val r = GitHubReleases
        check(r.versionFromTag("android-1.1.1") == "1.1.1", "android-1.1.1 is 1.1.1")
        check(r.versionFromTag("android-1.1") == "1.1", "android-1.1 is 1.1")
        check(r.versionFromTag("android-2") == "2", "android-2 is 2")
        check(r.versionFromTag("android-v1.2") == "1.2", "a v before the number is allowed")
        check(r.versionFromTag("android-1.10.0") == "1.10.0", "multi-digit parts")
        check(r.versionFromTag("mac-1.7.2") == null, "another platform's tag isn't Android's")
        check(r.versionFromTag("ios-1.7.2") == null && r.versionFromTag("tv-1.6") == null, "nor iOS's or tvOS's")
        check(r.versionFromTag("1.1.1") == null && r.versionFromTag("v1.1.1") == null, "an untagged version isn't Android's")
        check(r.versionFromTag("android-") == null, "android- with no version is ignored")
        check(r.versionFromTag("android-beta") == null, "android-beta is ignored")
        check(r.versionFromTag("android-1.2-rc1") == null, "a release candidate suffix is ignored")
        check(r.versionFromTag("android-1..2") == null && r.versionFromTag("android-1.2.") == null, "malformed numbers are ignored")
        check(r.versionFromTag("Android-1.2") == null, "the prefix is lower case, as tagged")
    }

    @Test
    fun choosingTheNewestAndroidRelease() {
        val json = list(
            release("mac-1.7.2", published = "2026-12-04T10:00:00Z", prerelease = false, apk = null),
            release("android-1.3", draft = true, published = null),
            release("android-1.1.1", published = "2026-12-02T01:47:17Z"),
            release("ios-1.8", published = "2026-12-03T10:00:00Z", prerelease = false, apk = null),
            release("android-1.1", published = "2026-12-02T01:15:54Z"),
            release("android-nightly", published = "2026-12-04T11:00:00Z"),
        )
        val parsed = GitHubReleases.parse(json)
        check(parsed.map { it.tag } == listOf("android-1.1.1", "android-1.1"),
            "only published android- releases are read (got ${parsed.map { it.tag }})")
        val newest = GitHubReleases.newest(parsed)
        check(newest?.tag == "android-1.1.1", "the newest is android-1.1.1, not the draft 1.3 or the Mac release")
        check(newest?.version == "1.1.1", "its version comes from the tag")
        check(newest?.publishedAt == Instant.parse("2026-12-02T01:47:17Z").toEpochMilli(), "published_at is when it came out")
        check(newest?.apkName == "BRICKS-1.1.1.apk", "the .apk asset is found among the others")
        check(newest?.apkUrl == "https://github.com/HaddadD/bricks/releases/download/android-1.1.1/BRICKS-1.1.1.apk", "with its download URL")
        check(newest?.apkSize == 2187101L, "and its size")
        check(newest?.pageUrl == "https://github.com/HaddadD/bricks/releases/tag/android-1.1.1", "the release page is the fallback")

        val outOfOrder = GitHubReleases.parse(list(
            release("android-1.9", published = "2026-12-03T00:00:00Z"),
            release("android-1.10", published = "2026-12-01T00:00:00Z"),
            release("android-1.2", published = "2026-12-04T00:00:00Z"),
        ))
        check(GitHubReleases.newest(outOfOrder)?.tag == "android-1.10", "newest means the highest version, 1.10 over 1.9, whatever the order")
        val retagged = GitHubReleases.parse(list(
            release("android-1.2", published = "2026-12-01T00:00:00Z"),
            release("android-1.2.0", published = "2026-12-02T00:00:00Z"),
        ))
        check(GitHubReleases.newest(retagged)?.tag == "android-1.2.0", "the same version twice: the later one")
        val stable = GitHubReleases.parse(list(release("android-1.4", prerelease = false)))
        check(stable.size == 1, "a full release counts as well as a pre-release")
        check(GitHubReleases.newest(GitHubReleases.parse("[]")) == null, "no releases, nothing newer")
        check(GitHubReleases.newest(GitHubReleases.parse(list(release("mac-1.7.2")))) == null, "only other platforms, nothing newer")
    }

    @Test
    fun graceDay() {
        val released = now - 10 * hour
        check(!UpdateRules.isRequired("1.1", "1.1.1", released, now), "out 10 hours: not required yet")
        check(!UpdateRules.isRequired("1.1", "1.1.1", now - 24 * hour, now), "out exactly a day: not yet")
        check(UpdateRules.isRequired("1.1", "1.1.1", now - 24 * hour - 1, now), "just over a day: required")
        check(UpdateRules.isRequired("1.1", "1.1.1", now - 30 * 24 * hour, now), "a month: required")
        check(!UpdateRules.isRequired("1.1.1", "1.1.1", now - 30 * 24 * hour, now), "the same version is never required")
        check(!UpdateRules.isRequired("1.2", "1.1.1", now - 30 * 24 * hour, now), "nor an older one")
        check(!UpdateRules.isRequired("1.1", "1.1.1", now + hour, now), "a release dated in the future (a wrong clock) waits")
        check(UpdateRules.isRequired("1.1", "1.1.1", now - 10 * hour, now, graceMillis = 0), "a build with no grace (bricks.updateGraceHours=0) needs it at once")

        fun requires(installed: String, published: String, at: Long = now) =
            GitHubUpdateCheck({ list(release("android-1.1.1", published = published)) }, installed, { at }).requiredRelease()
        check(requires("1.1", "2026-12-04T13:00:00Z") == null, "the check: 1.1.1 out 23 hours lets 1.1 in")
        check(requires("1.1", "2026-12-04T11:59:00Z")?.version == "1.1.1", "and 24 hours and a minute later requires it")
        check(requires("1.1.1", "2026-11-01T00:00:00Z") == null, "the newest copy is never stopped")
        check(requires("1.2", "2026-11-01T00:00:00Z") == null, "nor one newer than any release (a local build)")

        val clock = longArrayOf(now)
        val throttle = CheckThrottle { clock[0] }
        check(throttle.due(), "the first check runs")
        clock[0] += 59 * 60 * 1000
        check(!throttle.due(), "another within the hour doesn't")
        clock[0] += 60 * 1000
        check(throttle.due(), "an hour later it does")
        check(!throttle.due(), "and that counts as the latest")
    }

    @Test
    fun anOlderReleasePastItsGrace() {
        val feed = ReleaseFeed {
            list(release("android-1.2", published = "2026-12-05T11:00:00Z"), release("android-1.1", published = "2026-12-01T00:00:00Z"))
        }
        val required = GitHubUpdateCheck(feed, "1.0", { now }).requiredRelease()
        check(required?.version == "1.2",
            "1.1 is past its day while 1.2 is an hour old: 1.0 must update, straight to the newest (${required?.version})")
        check(GitHubUpdateCheck(feed, "1.1", { now }).requiredRelease() == null, "1.1 waits out 1.2's day")
    }

    @Test
    fun pagesPastOtherPlatforms() {
        val mac = (1..GitHubReleases.PER_PAGE).map { release("mac-1.$it") }
        val pages = mapOf(
            1 to list(*mac.toTypedArray()),
            2 to list(release("mac-0.9"), release("android-1.1", published = "2026-12-01T00:00:00Z")),
        )
        val asked = ArrayList<Int>()
        val feed = ReleaseFeed { page -> asked.add(page); pages[page] ?: "[]" }
        check(GitHubUpdateCheck(feed, "1.0", { now }).requiredRelease()?.tag == "android-1.1",
            "an Android release behind a full page of Mac releases is still found")
        check(asked == listOf(1, 2), "reading stops at the page that has it ($asked)")

        asked.clear()
        val endless = ReleaseFeed { page -> asked.add(page); list(*mac.toTypedArray()) }
        check(GitHubUpdateCheck(endless, "1.0", { now }).requiredRelease() == null, "no Android release at all lets the player in")
        check(asked.size == GitHubReleases.MAX_PAGES, "after reading at most ${GitHubReleases.MAX_PAGES} pages (${asked.size})")

        asked.clear()
        val short = ReleaseFeed { page -> asked.add(page); list(release("mac-1.8")) }
        GitHubUpdateCheck(short, "1.0", { now }).requiredRelease()
        check(asked == listOf(1), "a short page is the last one ($asked)")
    }

    @Test
    fun playRule() {
        val p = UpdateRules
        check(!p.playForcesUpdate(available = true, immediateAllowed = true, stalenessDays = null, priority = 0), "Play just learned of it: not yet")
        check(!p.playForcesUpdate(true, true, 0, 0), "known for less than a day: not yet")
        check(p.playForcesUpdate(true, true, 1, 0), "known for a day: required")
        check(p.playForcesUpdate(true, true, 9, 0), "known for longer: required")
        check(p.playForcesUpdate(true, true, null, 4) && p.playForcesUpdate(true, true, 0, 5), "priority 4 or 5: required at once")
        check(!p.playForcesUpdate(true, true, 0, 3), "priority 3 waits for the day")
        check(!p.playForcesUpdate(false, true, 5, 5), "no update: nothing to do")
        check(!p.playForcesUpdate(true, false, 5, 5), "an update Play can't install as immediate lets the player in")
    }

    @Test
    fun errorsLetThePlayerIn() {
        fun required(feed: ReleaseFeed, installed: String = "1.0") =
            GitHubUpdateCheck(feed, installed, { now }).requiredRelease()
        check(required({ throw IOException("offline") }) == null, "offline lets the player in")
        check(required({ throw java.net.SocketTimeoutException("10 s") }) == null, "a timeout lets the player in")
        check(required({ "" }) == null, "an empty answer lets the player in")
        check(required({ "<html>rate limited</html>" }) == null, "an HTML error page lets the player in")
        check(required({ """{"message": "API rate limit exceeded", "documentation_url": "https://docs.github.com"}""" }) == null,
            "GitHub's rate-limit JSON lets the player in")
        check(required({ "[{\"tag_name\": 5}]" }) == null, "a release with the wrong types lets the player in")
        check(required({ list(release("android-1.1.1", apk = null)) }) == null, "a release with no APK to install lets the player in")
        check(required({ list(release("android-1.1.1", published = "yesterday")) }) == null, "a date that won't parse lets the player in")
        check(required({ list(release("android-1.1.1", published = null)) }) == null, "a release with no date lets the player in")
        check(required({ throw IllegalStateException("anything") }) == null, "any other failure lets the player in")
        check(required({ list(release("android-1.1.1")) })?.tag == "android-1.1.1", "while a good answer does require the update")
    }
}
