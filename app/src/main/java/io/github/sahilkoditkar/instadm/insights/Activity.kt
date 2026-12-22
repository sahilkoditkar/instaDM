package io.github.sahilkoditkar.instadm.insights

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * The rest of Insights, beyond the follower lists: your DMs, your posts and
 * your audience over time. All of it is built from what the page script
 * noted while you were on those pages (see instadm-page.js, "Passive
 * readers"), kept only on the phone. Pure Kotlin + org.json, unit-tested.
 */

private const val DAY_MS = 24L * 60 * 60 * 1000

/** The calendar day where you are, not in Greenwich: a chat at 1 am is today's. */
internal fun localDay(at: Long, zone: ZoneId): Long = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toEpochDay()

/** One chat row as the page script read it off your inbox. */
data class InboxRow(
    val key: String,
    val name: String,
    val user: String?,
    /** How long ago the chat was last active, as Instagram shows it ("3d" = 259200). */
    val agoSec: Long,
    /** The unit Instagram showed it in, in seconds (a "2w" could be up to 20 days). */
    val unitSec: Long,
    /** When the row was read. */
    val at: Long,
) {
    companion object {
        fun fromJson(o: JSONObject): InboxRow? {
            val key = o.optString("key").takeIf { it.isNotBlank() && it.length <= 120 } ?: return null
            return InboxRow(
                key = key,
                name = o.optString("name").trim().take(80).ifEmpty { return null },
                user = Snapshot.normalize(o.optString("user").takeIf { o.has("user") && !o.isNull("user") }),
                agoSec = o.optLong("agoSec", -1).takeIf { it >= 0 } ?: return null,
                unitSec = o.optLong("unitSec", 60).coerceIn(1, 31_536_000),
                at = o.optLong("at", 0).takeIf { it > 0 } ?: return null,
            )
        }
    }
}

/** A chat and the days you've been seen talking in it. */
data class DmThread(val key: String, val name: String, val user: String?, val lastAt: Long, val days: List<Long>)

/**
 * Your chats over time. Instagram's inbox only shows when each chat was last
 * active, so activity is recorded each time that moves on: a chat you talk
 * in on many days collects many days here. It takes a few weeks of opening
 * the app for "your circle" and "drifting" to mean much.
 */
data class DmHistory(val threads: Map<String, DmThread> = emptyMap()) {

    fun record(rows: List<InboxRow>, zone: ZoneId = ZoneId.systemDefault()): DmHistory {
        if (rows.isEmpty()) return this
        val out = threads.toMutableMap()
        for (r in rows) {
            val lastAt = r.at - r.agoSec * 1000
            val day = localDay(lastAt, zone)
            val old = out[r.key]
            out[r.key] = when {
                old == null -> DmThread(r.key, r.name, r.user, lastAt, listOf(day))
                // Moved on by more than Instagram's rounding: new activity.
                lastAt > old.lastAt + maxOf(r.unitSec * 1000, 60 * 60 * 1000L) ->
                    old.copy(name = r.name, user = r.user ?: old.user, lastAt = lastAt,
                        days = (old.days + day).distinct().sorted().takeLast(MAX_DAYS))
                else -> old.copy(name = r.name, user = r.user ?: old.user)
            }
        }
        return DmHistory(out)
    }

    fun toJson(): String = JSONObject().put("v", 1).put("threads", JSONArray().apply {
        threads.values.forEach { t ->
            put(JSONObject().put("key", t.key).put("name", t.name).put("user", t.user ?: JSONObject.NULL)
                .put("lastAt", t.lastAt).put("days", JSONArray(t.days)))
        }
    }).toString()

    companion object {
        const val MAX_DAYS = 400

        fun fromJson(text: String?): DmHistory = try {
            val arr = JSONObject(text ?: return DmHistory()).optJSONArray("threads") ?: JSONArray()
            DmHistory((0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val days = o.optJSONArray("days") ?: JSONArray()
                DmThread(
                    key = o.optString("key").ifEmpty { return@mapNotNull null },
                    name = o.optString("name"),
                    user = o.optString("user").takeIf { !o.isNull("user") && it.isNotEmpty() },
                    lastAt = o.optLong("lastAt"),
                    days = (0 until days.length()).map { days.optLong(it) },
                )
            }.associateBy { it.key })
        } catch (_: Exception) {
            DmHistory()
        }
    }
}

object DmInsights {
    data class Ranked(val thread: DmThread, val activeDays: Int)

    /** Who you talk to most: days with activity in the last [windowDays], most first. */
    fun circle(h: DmHistory, now: Long, windowDays: Int = 30, limit: Int = 10, zone: ZoneId = ZoneId.systemDefault()): List<Ranked> {
        val from = localDay(now, zone) - windowDays
        return h.threads.values
            .map { Ranked(it, it.days.count { d -> d > from }) }
            .filter { it.activeDays > 0 }
            .sortedWith(compareByDescending<Ranked> { it.activeDays }.thenByDescending { it.thread.lastAt })
            .take(limit)
    }

    /**
     * Chats that have gone quiet: nothing for a month, but active within the
     * last year. The ones you used to talk in most come first.
     */
    fun drifting(h: DmHistory, now: Long, limit: Int = 15): List<DmThread> =
        h.threads.values
            .filter { now - it.lastAt in (30 * DAY_MS)..(365 * DAY_MS) }
            .sortedWith(compareByDescending<DmThread> { it.days.size }.thenByDescending { it.lastAt })
            .take(limit)
}

/** One of your posts, as far as the app has seen it. */
data class Post(
    val code: String,
    /** yyyy-mm-dd, from the grid's picture description or the post page. */
    val date: String?,
    val reel: Boolean,
    val likes: Int?,
    val comments: Int?,
    val likers: Set<String>,
)

/** Your posts: codes and dates from your profile grid, counts and likers from opening them. */
data class PostLog(val posts: Map<String, Post> = emptyMap()) {

    fun mergeGrid(items: List<Triple<String, String?, Boolean>>): PostLog {
        if (items.isEmpty()) return this
        val out = posts.toMutableMap()
        for ((code, date, reel) in items) {
            val old = out[code]
            out[code] = old?.copy(date = date ?: old.date, reel = reel) ?: Post(code, date, reel, null, null, emptySet())
        }
        return PostLog(out)
    }

    /** A post page you opened. Only kept if it's yours (in your grid, or the page says so). */
    fun mergePost(code: String, mine: Boolean, likes: Int?, comments: Int?, date: String?): PostLog {
        val old = posts[code]
        if (old == null && !mine) return this
        val base = old ?: Post(code, null, false, null, null, emptySet())
        return PostLog(posts + (code to base.copy(
            likes = likes ?: base.likes,
            comments = comments ?: base.comments,
            date = base.date ?: date,
        )))
    }

    fun mergeLikers(code: String, names: Set<String>): PostLog {
        val old = posts[code] ?: return this
        if (names.isEmpty()) return this
        return PostLog(posts + (code to old.copy(likers = old.likers + names)))
    }

    fun toJson(): String = JSONObject().put("v", 1).put("posts", JSONArray().apply {
        posts.values.forEach { p ->
            put(JSONObject().put("code", p.code).put("date", p.date ?: JSONObject.NULL).put("reel", p.reel)
                .put("likes", p.likes ?: JSONObject.NULL).put("comments", p.comments ?: JSONObject.NULL)
                .put("likers", JSONArray(p.likers.sorted())))
        }
    }).toString()

    companion object {
        val CODE = Regex("[A-Za-z0-9_-]{4,64}")
        private val DATE = Regex("\\d{4}-\\d{2}-\\d{2}")

        /** A real calendar date: "2026-02-31" fits the pattern but would crash the screen later. */
        fun isDate(s: String): Boolean =
            DATE.matches(s) && try { LocalDate.parse(s); true } catch (_: Exception) { false }

        fun fromJson(text: String?): PostLog = try {
            val arr = JSONObject(text ?: return PostLog()).optJSONArray("posts") ?: JSONArray()
            PostLog((0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val code = o.optString("code").takeIf { CODE.matches(it) } ?: return@mapNotNull null
                Post(
                    code = code,
                    date = o.optString("date").takeIf { !o.isNull("date") && isDate(it) },
                    reel = o.optBoolean("reel"),
                    likes = if (o.isNull("likes")) null else o.optInt("likes"),
                    comments = if (o.isNull("comments")) null else o.optInt("comments"),
                    likers = Snapshot.names(o.optJSONArray("likers")),
                )
            }.associateBy { it.code })
        } catch (_: Exception) {
            PostLog()
        }
    }
}

object PostInsights {
    data class Fan(val name: String, val liked: Int)

    fun dated(log: PostLog) = log.posts.values.mapNotNull { p -> p.date?.let { LocalDate.parse(it) to p } }

    /** Posts per year, newest year first. */
    fun perYear(log: PostLog): List<Pair<Int, Int>> =
        dated(log).groupingBy { it.first.year }.eachCount().toList().sortedByDescending { it.first }

    /** Posts per month (Jan..Dec) in [year]. */
    fun perMonth(log: PostLog, year: Int): IntArray {
        val out = IntArray(12)
        dated(log).filter { it.first.year == year }.forEach { out[it.first.monthValue - 1]++ }
        return out
    }

    /** Your longest stretch without posting, between two dated posts: (from, to). */
    fun longestGap(log: PostLog): Pair<LocalDate, LocalDate>? =
        dated(log).map { it.first }.sorted().zipWithNext().maxByOrNull { (a, b) -> b.toEpochDay() - a.toEpochDay() }

    fun topPosts(log: PostLog, limit: Int = 10): List<Post> =
        log.posts.values.filter { it.likes != null }.sortedByDescending { it.likes }.take(limit)

    /** Average likes by weekday, once at least [min] dated posts have like counts. Best first. */
    fun bestDays(log: PostLog, min: Int = 8): List<Pair<DayOfWeek, Int>>? {
        val withLikes = dated(log).filter { it.second.likes != null }
        if (withLikes.size < min) return null
        return withLikes.groupBy { it.first.dayOfWeek }
            .map { (d, ps) -> d to ps.map { it.second.likes!! }.average().toInt() }
            .sortedByDescending { it.second }
    }

    /** Posts whose likes list you've read. */
    fun withLikers(log: PostLog) = log.posts.values.filter { it.likers.isNotEmpty() }

    fun topFans(log: PostLog, limit: Int = 20): List<Fan> =
        withLikers(log).flatMap { it.likers }.groupingBy { it }.eachCount()
            .map { Fan(it.key, it.value) }
            .sortedWith(compareByDescending<Fan> { it.liked }.thenBy { it.name })
            .take(limit)

    /**
     * Followers who liked none of the posts whose likes you've read. Only
     * once you've read the likes on at least [minPosts] posts, or it'd just
     * be "everyone".
     */
    fun silentFollowers(log: PostLog, followers: Set<String>, minPosts: Int = 5): List<String>? {
        val read = withLikers(log)
        if (read.size < minPosts || followers.isEmpty()) return null
        val likers = read.flatMap { it.likers }.toSet()
        return (followers - likers).sorted()
    }
}

/** A change in your followers between two complete checks. */
data class FollowEvent(val at: Long, val gained: List<String>, val lost: List<String>)

/**
 * Your audience over time: every change between complete follower checks,
 * and since when each one-way follow (you follow them, they don't follow
 * back) has been one-way.
 */
data class Timeline(val events: List<FollowEvent> = emptyList(), val oneWaySince: Map<String, Long> = emptyMap()) {

    fun update(previous: Snapshot?, now: Snapshot): Timeline {
        var events = events
        if (previous != null && previous.followersComplete && now.followersComplete && now.checkedAt > previous.checkedAt) {
            val gained = (now.followers - previous.followers).sorted()
            val lost = (previous.followers - now.followers).sorted()
            if (gained.isNotEmpty() || lost.isNotEmpty()) {
                events = (events + FollowEvent(now.checkedAt, gained, lost)).takeLast(MAX_EVENTS)
            }
        }
        val oneWay = if (now.followersComplete && now.followingComplete) {
            (now.following - now.followers).associateWith { oneWaySince[it] ?: now.checkedAt }
        } else {
            oneWaySince // can't tell from a partial check
        }
        return Timeline(events, oneWay)
    }

    fun toJson(): String = JSONObject().put("v", 1)
        .put("events", JSONArray().apply {
            events.forEach { e ->
                put(JSONObject().put("at", e.at).put("gained", JSONArray(e.gained)).put("lost", JSONArray(e.lost)))
            }
        })
        .put("oneWaySince", JSONObject().apply { oneWaySince.forEach { (k, v) -> put(k, v) } })
        .toString()

    companion object {
        const val MAX_EVENTS = 500

        fun fromJson(text: String?): Timeline = try {
            val o = JSONObject(text ?: return Timeline())
            val ev = o.optJSONArray("events") ?: JSONArray()
            val ow = o.optJSONObject("oneWaySince") ?: JSONObject()
            Timeline(
                events = (0 until ev.length()).mapNotNull { i ->
                    val e = ev.optJSONObject(i) ?: return@mapNotNull null
                    FollowEvent(e.optLong("at"), Snapshot.names(e.optJSONArray("gained")).sorted(),
                        Snapshot.names(e.optJSONArray("lost")).sorted())
                },
                oneWaySince = ow.keys().asSequence().mapNotNull { k -> Snapshot.normalize(k)?.let { it to ow.optLong(k) } }.toMap(),
            )
        } catch (_: Exception) {
            Timeline()
        }
    }
}

/** The card at the top of Insights: the last seven days at a glance. */
data class Weekly(
    val gained: List<String>,
    val lost: List<String>,
    /** Who you talked to most this week. */
    val talkedMost: List<String>,
    val drifting: Int,
    val postsThisWeek: Int,
    val postsThisYear: Int,
) {
    companion object {
        fun from(now: Long, timeline: Timeline, dms: DmHistory, posts: PostLog, zone: ZoneId = ZoneId.systemDefault()): Weekly {
            val weekAgo = now - 7 * DAY_MS
            val recent = timeline.events.filter { it.at >= weekAgo }
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val dated = PostInsights.dated(posts).map { it.first }
            return Weekly(
                gained = recent.flatMap { it.gained }.distinct(),
                lost = recent.flatMap { it.lost }.distinct(),
                talkedMost = DmInsights.circle(dms, now, windowDays = 7, limit = 3, zone = zone).map { it.thread.name },
                drifting = DmInsights.drifting(dms, now, limit = Int.MAX_VALUE).size,
                postsThisWeek = dated.count { !it.isBefore(today.minusDays(6)) && !it.isAfter(today) },
                postsThisYear = dated.count { it.year == today.year },
            )
        }
    }
}
