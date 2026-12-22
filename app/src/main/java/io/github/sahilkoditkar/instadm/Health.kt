package io.github.sahilkoditkar.instadm

import org.json.JSONObject

/**
 * When each part of the app last worked, so you can tell when Instagram has
 * changed its website and something quietly stopped. Kept on the phone only:
 * times and counts, never names or messages.
 *
 * Some parts can tell they *should* have worked: a reader that was on the
 * right page, or a Back that couldn't close the viewer. Those count as a
 * "miss"; after [MISS_LIMIT] misses in a row, the part is flagged.
 */
class Health(saved: String? = null) {

    enum class Feature(val key: String) {
        SCRIPT("script"),
        TAB_BAR("tabbar"),
        BANNERS("banners"),
        USERNAME("username"),
        REEL_LOCK("reellock"),
        SPEED("speed"),
        BACK_CLOSE("backclose"),
        STORIES("stories"),
        SHARED_ITEMS("shared"),
        HOP_PROFILES("hop"),
        INBOX_READER("inbox"),
        GRID_READER("grid"),
        POST_READER("post"),
        LIKES_READER("likes"),
        STORY_VIEWERS("storyviewers"),
        FOLLOW_CHECK("followcheck"),
    }

    enum class State { WORKING, SUSPECT, NOT_SEEN }

    data class Record(val worked: Long = 0, val misses: Int = 0, val lastMiss: Long = 0)

    private val records = mutableMapOf<Feature, Record>()

    /** True when something changed since the last [toJson]. */
    var dirty = false
        private set

    init {
        val o = try { saved?.let(::JSONObject) } catch (_: Exception) { null }
        if (o != null) {
            Feature.entries.forEach { f ->
                o.optJSONObject(f.key)?.let {
                    records[f] = Record(it.optLong("w"), it.optInt("m"), it.optLong("lm"))
                }
            }
        }
    }

    fun record(f: Feature): Record = records[f] ?: Record()

    fun worked(f: Feature, now: Long) {
        val r = record(f)
        // Saving every few seconds isn't needed: a minute's precision will do.
        if (r.worked > 0 && r.misses == 0 && now - r.worked < 60_000) return
        records[f] = Record(worked = now)
        dirty = true
    }

    /** All misses since this was created. */
    private var misses = 0

    fun missed(f: Feature, now: Long) {
        misses++
        val r = record(f)
        records[f] = r.copy(misses = r.misses + 1, lastMiss = now)
        if (r.misses + 1 <= MISS_LIMIT || now - r.lastMiss >= 60_000) dirty = true
    }

    fun state(f: Feature): State {
        val r = record(f)
        return when {
            r.misses >= MISS_LIMIT -> State.SUSPECT
            r.worked == 0L -> State.NOT_SEEN
            else -> State.WORKING
        }
    }

    fun toJson(): String {
        dirty = false
        val o = JSONObject()
        records.forEach { (f, r) ->
            o.put(f.key, JSONObject().put("w", r.worked).put("m", r.misses).put("lm", r.lastMiss))
        }
        return o.toString()
    }

    /**
     * What the page script reported this tick (see health() in
     * instadm-page.js), compared with the tick before. Its counters start
     * again from 0 when a page loads. True if a part missed.
     */
    fun notePage(now: Long, page: JSONObject, previous: JSONObject?): Boolean {
        val before = misses
        // Changed since last tick (a smaller number means the page reloaded
        // and it has happened again since).
        fun grew(key: String): Boolean {
            val v = page.optInt(key)
            return v > 0 && v != (previous?.optInt(key) ?: 0)
        }
        worked(Feature.SCRIPT, now)
        if (page.optInt("tabLinks") >= 2) {
            if (page.optInt("tabBar") > 0) worked(Feature.TAB_BAR, now) else missed(Feature.TAB_BAR, now)
        }
        if (grew("removed")) worked(Feature.BANNERS, now)
        if (grew("reelSwipesBlocked")) worked(Feature.REEL_LOCK, now)
        if (grew("speedHolds")) worked(Feature.SPEED, now)
        return misses > before
    }

    /** What the Insights readers got this tick (harvest() in instadm-page.js). True if one missed. */
    fun noteHarvest(now: Long, harvest: JSONObject): Boolean {
        val before = misses
        val st = harvest.optJSONObject("stats")
        when (harvest.optString("page")) {
            "inbox" -> if ((st?.optInt("inboxRows") ?: 0) > 0) worked(Feature.INBOX_READER, now) else missed(Feature.INBOX_READER, now)
            "grid" -> if ((st?.optInt("gridItems") ?: 0) > 0) worked(Feature.GRID_READER, now) else missed(Feature.GRID_READER, now)
            "post" -> harvest.optJSONObject("post")?.takeIf { it.optBoolean("mine") }?.let { p ->
                if (!p.isNull("likes") || !p.isNull("comments") || !p.isNull("date")) worked(Feature.POST_READER, now)
                else missed(Feature.POST_READER, now)
            }
            "story" -> harvest.optJSONObject("story")?.takeIf { it.optBoolean("listOpen") }?.let { st ->
                val names = st.optJSONArray("viewers")?.length() ?: 0
                if (names > 0) worked(Feature.STORY_VIEWERS, now) else missed(Feature.STORY_VIEWERS, now)
            }
            "likers" -> {
                val names = harvest.optJSONObject("likers")?.optJSONArray("names")?.length() ?: 0
                if (names > 0) worked(Feature.LIKES_READER, now) else missed(Feature.LIKES_READER, now)
            }
        }
        return misses > before
    }

    companion object {
        /** About half a minute of a reader on its page finding nothing (ticks are 2.5 s). */
        const val MISS_LIMIT = 12
    }
}
