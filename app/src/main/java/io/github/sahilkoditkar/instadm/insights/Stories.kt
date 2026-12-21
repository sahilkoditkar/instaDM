package io.github.sahilkoditkar.instadm.insights

import org.json.JSONArray
import org.json.JSONObject

/*
 * Who views your stories, from the viewer lists you open on your own stories
 * (see instadm-page.js, readStory). Only the stories whose list you opened
 * count; Instagram keeps a story's viewer list for about two days. Kept only
 * on the phone. Pure Kotlin + org.json, unit-tested.
 */

private const val DAY_MS = 24L * 60 * 60 * 1000

data class Story(
    /** Instagram's story id: a number that grows with time. */
    val id: String,
    /** yyyy-mm-dd if the page showed it. */
    val date: String?,
    /** Viewers, from "Seen by N" or the list's length, whichever is larger. */
    val count: Int?,
    val viewers: Set<String>,
    /** When InstaDM first saw this story. */
    val firstSeen: Long,
) {
    val order: Long get() = id.toLongOrNull() ?: 0L
}

data class StoryLog(val stories: Map<String, Story> = emptyMap()) {

    fun merge(id: String, date: String?, count: Int?, viewers: Set<String>, now: Long): StoryLog {
        if (!ID.matches(id)) return this
        val old = stories[id] ?: Story(id, null, null, emptySet(), now)
        val names = old.viewers + viewers
        val best = listOfNotNull(old.count, count, names.size.takeIf { it > 0 }).maxOrNull()
        val next = old.copy(date = old.date ?: date, count = best, viewers = names)
        if (next == stories[id]) return this
        val all = stories + (id to next)
        // Keep the newest MAX stories.
        val kept = if (all.size <= MAX) all else all.values.sortedByDescending { it.order }.take(MAX).associateBy { it.id }
        return StoryLog(kept)
    }

    fun toJson(): String = JSONObject().put("v", 1).put("stories", JSONArray().apply {
        stories.values.sortedBy { it.order }.forEach { s ->
            put(JSONObject().put("id", s.id).put("date", s.date ?: JSONObject.NULL)
                .put("count", s.count ?: JSONObject.NULL).put("seen", s.firstSeen)
                .put("viewers", JSONArray(s.viewers.sorted())))
        }
    }).toString()

    companion object {
        val ID = Regex("\\d{5,25}")
        const val MAX = 200

        fun fromJson(text: String?): StoryLog = try {
            val arr = JSONObject(text ?: return StoryLog()).optJSONArray("stories") ?: JSONArray()
            StoryLog((0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id").takeIf { ID.matches(it) } ?: return@mapNotNull null
                Story(
                    id = id,
                    date = o.optString("date").takeIf { !o.isNull("date") && PostLog.DATE.matches(it) },
                    count = if (o.isNull("count")) null else o.optInt("count"),
                    viewers = Snapshot.names(o.optJSONArray("viewers")),
                    firstSeen = o.optLong("seen"),
                )
            }.associateBy { it.id })
        } catch (_: Exception) {
            StoryLog()
        }
    }
}

object StoryInsights {
    data class Watcher(val name: String, val seen: Int, val of: Int)

    /** Stories whose viewer list you opened, oldest first. */
    fun withViewers(log: StoryLog): List<Story> =
        log.stories.values.filter { it.viewers.isNotEmpty() }.sortedBy { it.order }

    private fun watchers(stories: List<Story>): List<Watcher> =
        stories.flatMap { it.viewers }.groupingBy { it }.eachCount()
            .map { (name, n) -> Watcher(name, n, stories.size) }
            .sortedWith(compareByDescending<Watcher> { it.seen }.thenBy { it.name })

    /** Who watched at least [share] of your last [last] stories. Null until [min] stories are read. */
    fun regulars(log: StoryLog, min: Int = 4, last: Int = 20, share: Double = 0.75): List<Watcher>? {
        val recent = withViewers(log).takeLast(last)
        if (recent.size < min) return null
        return watchers(recent).filter { it.seen >= share * recent.size }
    }

    /**
     * Who watches most of your stories but hasn't been seen in your chats for
     * [quietDays] days (or ever, as far as InstaDM knows).
     */
    fun silentWatchers(log: StoryLog, dms: DmHistory, now: Long, min: Int = 4, last: Int = 20, quietDays: Int = 60): List<Watcher>? {
        val recent = withViewers(log).takeLast(last)
        if (recent.size < min) return null
        val talking = dms.threads.values
            .filter { it.user != null && now - it.lastAt <= quietDays * DAY_MS }
            .mapNotNull { it.user }.toSet()
        return watchers(recent).filter { it.seen >= 0.5 * recent.size && it.name !in talking }
    }

    /** Who watched at least [minEarlier] earlier stories but none of your last [recent]. */
    fun stoppedWatching(log: StoryLog, recent: Int = 4, minEarlier: Int = 3): List<Watcher>? {
        val all = withViewers(log)
        if (all.size < recent + minEarlier) return null
        val lately = all.takeLast(recent).flatMap { it.viewers }.toSet()
        val before = all.dropLast(recent)
        return watchers(before).filter { it.seen >= minEarlier && it.name !in lately }
    }

    /** Average views of your last [n] stories, and of the [n] before them (null if too few). */
    fun viewsTrend(log: StoryLog, n: Int = 5): Pair<Int, Int?>? {
        val counted = log.stories.values.filter { it.count != null }.sortedBy { it.order }
        if (counted.isEmpty()) return null
        val last = counted.takeLast(n)
        val before = counted.dropLast(n).takeLast(n)
        return last.map { it.count!! }.average().toInt() to before.takeIf { it.size == n }?.map { it.count!! }?.average()?.toInt()
    }
}
