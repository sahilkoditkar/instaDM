package io.github.sahilkoditkar.instadm.insights

import org.json.JSONArray
import org.json.JSONObject

/**
 * One reading of your own followers and following lists, as the app's page
 * script read them off Instagram's pages (see instadm-page.js, "Insights").
 * Kept only on the phone, in the app's private storage.
 *
 * A list is "complete" when the reader got to its end, or to the count your
 * profile shows. An incomplete list (you stopped it, it hit the size cap or
 * Instagram stopped loading) still shows, but comparisons built on it are
 * marked as partial, because someone missing from it may just not have loaded.
 */
data class Snapshot(
    val checkedAt: Long,
    val followers: Set<String>,
    val following: Set<String>,
    val followersComplete: Boolean,
    val followingComplete: Boolean,
) {
    fun toJson(): String = JSONObject()
        .put("v", 1)
        .put("checkedAt", checkedAt)
        .put("followers", JSONArray(followers.sorted()))
        .put("following", JSONArray(following.sorted()))
        .put("followersComplete", followersComplete)
        .put("followingComplete", followingComplete)
        .toString()

    companion object {
        fun fromJson(text: String?): Snapshot? = try {
            val o = JSONObject(text ?: return null)
            Snapshot(
                checkedAt = o.getLong("checkedAt"),
                followers = names(o.optJSONArray("followers")),
                following = names(o.optJSONArray("following")),
                followersComplete = o.optBoolean("followersComplete"),
                followingComplete = o.optBoolean("followingComplete"),
            )
        } catch (_: Exception) {
            null
        }

        /** Usernames from the page script's JSON array: kept only if they look like usernames. */
        fun names(list: JSONArray?): Set<String> =
            if (list == null) emptySet()
            else (0 until list.length()).mapNotNull { normalize(list.optString(it)) }.toSet()

        private val USERNAME = Regex("[a-z0-9._]{1,30}")

        fun normalize(raw: String?): String? {
            val u = raw?.trim()?.removePrefix("@")?.lowercase() ?: return null
            return if (USERNAME.matches(u) && u.any { it.isLetterOrDigit() }) u else null
        }
    }
}

/** What the Insights tab shows, worked out from a reading and the one before it. Pure. */
data class FollowInsights(
    val followerCount: Int,
    val followingCount: Int,
    /** You follow them; they don't follow you. */
    val notFollowingYouBack: List<String>,
    /** They follow you; you don't follow them. */
    val youDontFollowBack: List<String>,
    val mutuals: List<String>,
    /** False when a list was cut short, so the two lists above may hold people who do follow. */
    val complete: Boolean,
    /** Followers last time who aren't followers now. Null without a complete earlier reading. */
    val unfollowedYouSinceLast: List<String>?,
    /** Followers now who weren't last time. Null without a complete earlier reading. */
    val newFollowersSinceLast: List<String>?,
    val previousCheckAt: Long?,
) {
    companion object {
        fun from(now: Snapshot, previous: Snapshot? = null): FollowInsights {
            val followers = now.followers
            val following = now.following
            // "Who left" needs both readings of the followers list to be whole,
            // or a name that simply didn't load would look like an unfollow.
            val before = previous?.takeIf { it.followersComplete && now.followersComplete }
            return FollowInsights(
                followerCount = followers.size,
                followingCount = following.size,
                notFollowingYouBack = (following - followers).sorted(),
                youDontFollowBack = (followers - following).sorted(),
                mutuals = (followers intersect following).sorted(),
                complete = now.followersComplete && now.followingComplete,
                unfollowedYouSinceLast = before?.let { (it.followers - followers).sorted() },
                newFollowersSinceLast = before?.let { (followers - it.followers).sorted() },
                previousCheckAt = before?.checkedAt,
            )
        }
    }
}
