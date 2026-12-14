package io.github.sahilkoditkar.instadm.insights

/**
 * The hard limits on reading your lists, in one place. These are not
 * settings: there is no way to change them in the app. They keep a check
 * well inside what a person does by hand on Instagram's website, so it looks
 * like what it is: you, looking at your own lists, now and then.
 *
 * The page script adds its own caps on pace and size (instadm-page.js,
 * COLLECT_LIMITS): one scroll every 2 to 4 seconds, a 10-second rest every
 * 20 scrolls, at most 1,000 names and 200 scrolls per list.
 */
object CheckLimits {
    /** Lists bigger than this aren't read at all (the profile's count is checked first). */
    const val MAX_LIST = 1000

    /** At most one check a day. */
    const val COOLDOWN_MS = 24L * 60 * 60 * 1000

    /** If Instagram ever shows a "try again later" style message, no checks for a week. */
    const val LOCKOUT_AFTER_LIMIT_MS = 7L * 24 * 60 * 60 * 1000

    sealed class Verdict {
        object Ok : Verdict()
        data class TooSoon(val nextAt: Long) : Verdict()
        data class PausedAfterLimit(val until: Long) : Verdict()
    }

    /**
     * Whether a check may start now. [lastCheckAt] is when the last one
     * started (finished or not); [limitedAt] when Instagram last showed a
     * limit message during one. A clock set back counts as too soon.
     */
    fun canStart(now: Long, lastCheckAt: Long?, limitedAt: Long?): Verdict {
        if (limitedAt != null && now < limitedAt + LOCKOUT_AFTER_LIMIT_MS) {
            return Verdict.PausedAfterLimit(limitedAt + LOCKOUT_AFTER_LIMIT_MS)
        }
        if (lastCheckAt != null && now < lastCheckAt + COOLDOWN_MS) {
            return Verdict.TooSoon(lastCheckAt + COOLDOWN_MS)
        }
        return Verdict.Ok
    }

    /** Whether a list of this size (0 = count not shown) may be read. */
    fun listSizeOk(count: Int): Boolean = count <= MAX_LIST

    /**
     * Instagram's lists can come up a little short of the count on your
     * profile (deactivated or restricted accounts aren't listed), so "the
     * end" counts as the whole list only within this fraction of the count.
     */
    const val END_TOLERANCE = 0.95

    /**
     * Whether the whole list was read: the page script reached the count
     * your profile shows, or reached the end of the list having read nearly
     * that many. Stopping early (slow loading that looked like the end, the
     * size cap, you) is never complete: comparing a partial list with the
     * last one would show people as unfollowing who didn't.
     */
    fun isComplete(state: String?, reason: String?, read: Int, target: Int): Boolean {
        if (state != "done") return false
        return when (reason) {
            "reached_count" -> true
            "end_of_list" -> target <= 0 || read >= target * END_TOLERANCE
            else -> false
        }
    }
}
