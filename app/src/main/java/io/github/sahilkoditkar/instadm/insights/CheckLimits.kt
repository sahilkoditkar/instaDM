package io.github.sahilkoditkar.instadm.insights

/**
 * When a reading of one list counts as the whole list.
 *
 * You scroll the list yourself and the page script only reads names on
 * screen, so there is no rate limit or daily cap here: Instagram sees you
 * looking at your own lists, nothing more. What matters is only whether a
 * list was read to the end, because comparing a partial list with the last
 * one would show people as unfollowing you who didn't.
 */
object CheckLimits {
    /**
     * Instagram's lists can come up a little short of the count on your
     * profile (deactivated or restricted accounts aren't listed), so tapping
     * Done at the bottom counts as the whole list within this fraction of it.
     */
    const val END_TOLERANCE = 0.95

    /**
     * Whether the whole list was read: the count your profile shows was
     * reached, or you tapped Done having read nearly that many. Anything
     * else (you stopped, left, or tapped Done halfway) is partial.
     */
    fun isComplete(state: String?, reason: String?, read: Int, target: Int): Boolean {
        if (state != "done") return false
        return when (reason) {
            "reached_count" -> true
            "you_finished" -> target <= 0 || read >= target * END_TOLERANCE
            else -> false
        }
    }
}
