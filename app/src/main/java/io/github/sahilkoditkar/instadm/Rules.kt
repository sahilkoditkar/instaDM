package io.github.sahilkoditkar.instadm

import org.json.JSONObject

/*
 * Small decisions the activity makes, kept apart from it (no Android types)
 * so they're unit-tested.
 */

/**
 * When the app lock asks again: each time the app starts, and when you come
 * back after being away longer than [graceMs]. A short trip out (picking a
 * photo, opening a link) doesn't ask. Times are from a clock that can't be
 * changed in settings (elapsedRealtime).
 */
class LockRules(var enabled: Boolean, private val graceMs: Long = 60_000) {
    private var unlocked = false
    private var leftAt: Long? = null

    val locked get() = enabled && !unlocked

    fun left(now: Long) { if (leftAt == null) leftAt = now }

    /** Coming back: true if the app must stay covered until you unlock it. */
    fun returned(now: Long): Boolean {
        leftAt?.let { if (now - it >= graceMs) unlocked = false }
        leftAt = null
        return locked
    }

    fun unlock() { unlocked = true; leftAt = null }
}

/**
 * How long to wait before reading the page again for Insights and App
 * health. Quick while there's something new to read; slower and slower while
 * nothing changes, so an open chat costs almost nothing. Any page change
 * makes it quick again.
 */
class HarvestPacer {
    enum class Result { NEW, SAME, MISSED, NOTHING_TO_READ }

    var delayMs = FAST_MS
        private set

    fun pageChanged() { delayMs = FAST_MS }

    fun next(r: Result): Long {
        delayMs = when (r) {
            Result.NEW -> FAST_MS
            // Keep the pace: App health counts misses in a row at this rate.
            Result.MISSED -> FAST_MS
            Result.SAME -> (delayMs * 2).coerceAtMost(SAME_MAX_MS)
            Result.NOTHING_TO_READ -> (delayMs * 2).coerceAtMost(IDLE_MAX_MS)
        }
        return delayMs
    }

    companion object {
        const val FAST_MS = 2_500L
        const val SAME_MAX_MS = 10_000L
        const val IDLE_MAX_MS = 40_000L
    }
}

/**
 * How often InstaDM turned you back from the feed, Reels, Explore and so on:
 * a count per day and kind, nothing about which page. Phone only.
 */
class FocusLog(saved: String? = null) {
    private val days = sortedMapOf<Long, MutableMap<UrlPolicy.Detour, Int>>()

    init {
        try {
            val o = JSONObject(saved ?: "{}")
            o.keys().forEach { k ->
                val day = k.toLongOrNull() ?: return@forEach
                val d = o.optJSONObject(k) ?: return@forEach
                UrlPolicy.Detour.entries.forEach { kind ->
                    d.optInt(kind.name).takeIf { it > 0 }?.let { days.getOrPut(day) { mutableMapOf() }[kind] = it }
                }
            }
        } catch (_: Exception) { days.clear() }
    }

    fun add(day: Long, kind: UrlPolicy.Detour) {
        val d = days.getOrPut(day) { mutableMapOf() }
        d[kind] = (d[kind] ?: 0) + 1
        while (days.size > KEEP_DAYS) days.remove(days.firstKey())
    }

    /** Detours on each of the last [n] days, oldest first, ending [today]. */
    fun lastDays(today: Long, n: Int = 7): List<Int> =
        (today - n + 1..today).map { days[it]?.values?.sum() ?: 0 }

    /** The kind you were turned back from most in the last [n] days. */
    fun top(today: Long, n: Int = 7): UrlPolicy.Detour? {
        val sum = mutableMapOf<UrlPolicy.Detour, Int>()
        days.tailMap(today - n + 1).values.forEach { d -> d.forEach { (k, v) -> sum[k] = (sum[k] ?: 0) + v } }
        return sum.maxByOrNull { it.value }?.key
    }

    fun toJson(): String = JSONObject().apply {
        days.forEach { (day, d) -> put(day.toString(), JSONObject().apply { d.forEach { (k, v) -> put(k.name, v) } }) }
    }.toString()

    private companion object { const val KEEP_DAYS = 60 }
}

/** Instagram puts unread chats in its page title: "(3) Instagram • Chats". */
object Unread {
    private val TITLE = Regex("""^\((\d{1,3})\+?\)""")
    fun fromTitle(title: String?): Int = TITLE.find(title?.trim().orEmpty())?.groupValues?.get(1)?.toInt() ?: 0
}
