package ca.wilsonlam.bricks.update

/**
 * Dotted version numbers ("1.1", "1.10.2"), compared part by part as numbers so 1.10 is
 * newer than 1.9 and 1.1 equals 1.1.0. Port of AppVersion.swift.
 */
object AppVersion {
    fun isOlder(version: String, than: String): Boolean {
        val a = parts(version)
        val b = parts(than)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x < y
        }
        return false
    }

    private fun parts(version: String): List<Int> =
        version.split('.').map { it.trim().toIntOrNull() ?: 0 }
}

/**
 * The rule UpdateCheck.swift applies to App Store copies, shared by both Android channels:
 * a copy older than the newest version on its own channel must update, once that version
 * has been out for a day. The day covers the time a release takes to reach everyone, so
 * nobody is locked out by an update they can't get yet.
 */
object UpdateRules {
    const val HOUR_MILLIS = 60 * 60 * 1000L
    const val GRACE_MILLIS = 24 * HOUR_MILLIS

    fun isRequired(
        installed: String,
        latest: String,
        releasedAt: Long,
        now: Long,
        graceMillis: Long = GRACE_MILLIS,
    ): Boolean = now - releasedAt > graceMillis && AppVersion.isOlder(installed, latest)

    /**
     * Google Play's side of the same rule. Play doesn't say when a version was released,
     * only how many days this device has known about it (`clientVersionStalenessDays`),
     * which stands in for the day's grace; a release marked priority 4 or 5 in the Play
     * Developer API is required at once. An update that can't be installed as an
     * immediate one lets the player in.
     */
    fun playForcesUpdate(
        available: Boolean,
        immediateAllowed: Boolean,
        stalenessDays: Int?,
        priority: Int,
    ): Boolean = available && immediateAllowed && ((stalenessDays ?: 0) >= 1 || priority >= 4)
}

/** Lets a check through at most once an hour, as UpdateCheck.swift does. */
class CheckThrottle(
    private val intervalMillis: Long = UpdateRules.HOUR_MILLIS,
    private val now: () -> Long,
) {
    private var last: Long? = null

    /** Whether a check may run now; if so, it counts as the latest one. */
    fun due(): Boolean {
        val t = now()
        last?.let { if (t - it < intervalMillis) return false }
        last = t
        return true
    }
}
