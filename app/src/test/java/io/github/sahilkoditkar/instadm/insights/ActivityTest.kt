package io.github.sahilkoditkar.instadm.insights

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset

class ActivityTest {

    private val day = 24L * 60 * 60 * 1000
    private val t0 = LocalDate.of(2026, 6, 1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + 12 * 3600_000

    private fun row(key: String, agoSec: Long, unitSec: Long, at: Long, name: String = key) =
        InboxRow(key, name, null, agoSec, unitSec, at)

    @Test
    fun coarseTimesDontLookLikeNewActivity() {
        // "2w" seen today and again two days later: Instagram still says 2w, nothing new.
        var h = DmHistory().record(listOf(row("a", 14 * day / 1000, 7 * day / 1000, t0)))
        h = h.record(listOf(row("a", 14 * day / 1000, 7 * day / 1000, t0 + 2 * day)))
        assertEquals(1, h.threads.getValue("a").days.size)
        // "3d" today, "4d" tomorrow: the same message.
        h = DmHistory().record(listOf(row("b", 3 * 86400, 86400, t0)))
        h = h.record(listOf(row("b", 4 * 86400, 86400, t0 + day)))
        assertEquals(1, h.threads.getValue("b").days.size)
    }

    @Test
    fun newMessagesAddDays() {
        var h = DmHistory().record(listOf(row("a", 3 * 3600, 3600, t0)))
        h = h.record(listOf(row("a", 0, 60, t0 + day)))
        h = h.record(listOf(row("a", 5 * 60, 60, t0 + 3 * day)))
        assertEquals(3, h.threads.getValue("a").days.size)
    }

    @Test
    fun circleRanksByActiveDaysAndDriftingByHistory() {
        var h = DmHistory()
        for (d in 0 until 10) h = h.record(listOf(row("close", 0, 60, t0 + d * day)))
        h = h.record(listOf(row("once", 0, 60, t0 + 5 * day)))
        // An old friend: talked a lot, but not for 2 months.
        for (d in 0 until 6) h = h.record(listOf(row("old", 0, 60, t0 - (90 - d) * day)))
        h = h.record(listOf(row("acquaintance", 60 * 86400, 86400, t0 + 9 * day)))
        val now = t0 + 10 * day
        val circle = DmInsights.circle(h, now)
        assertEquals(listOf("close", "once"), circle.map { it.thread.key })
        assertEquals(10, circle[0].activeDays)
        assertEquals(listOf("old", "acquaintance"), DmInsights.drifting(h, now).map { it.key })
    }

    @Test
    fun dmHistoryRoundTrips() {
        val h = DmHistory().record(listOf(InboxRow("t:1", "Alex K", "alex.k", 3600, 3600, t0)))
        assertEquals(h, DmHistory.fromJson(h.toJson()))
        assertEquals(DmHistory(), DmHistory.fromJson("not json"))
    }

    @Test
    fun inboxRowsAreChecked() {
        val ok = JSONObject("""{"key":"t:1","name":"Alex","user":"Alex.K","agoSec":60,"unitSec":60,"at":5}""")
        assertEquals("alex.k", InboxRow.fromJson(ok)!!.user)
        assertNull(InboxRow.fromJson(JSONObject("""{"key":"","name":"A","agoSec":1,"at":5}""")))
        assertNull(InboxRow.fromJson(JSONObject("""{"key":"t:1","name":"A","agoSec":-1,"at":5}""")))
    }

    private fun posts(): PostLog {
        var log = PostLog().mergeGrid(listOf(
            Triple("AAAA1", "2025-03-03", false), // Monday
            Triple("AAAA2", "2025-03-10", false), // Monday
            Triple("AAAA3", "2025-07-05", true),  // Saturday
            Triple("AAAA4", "2024-12-25", false), // Wednesday
            Triple("AAAA5", null, true),
        ))
        log = log.mergePost("AAAA1", mine = false, likes = 100, comments = 5, date = null)
        log = log.mergePost("AAAA2", mine = false, likes = 300, comments = 9, date = null)
        log = log.mergePost("AAAA3", mine = false, likes = 50, comments = null, date = null)
        return log
    }

    @Test
    fun postsPerYearMonthAndGap() {
        val log = posts()
        assertEquals(listOf(2025 to 3, 2024 to 1), PostInsights.perYear(log))
        assertEquals(2, PostInsights.perMonth(log, 2025)[2])
        assertEquals(LocalDate.of(2025, 3, 10) to LocalDate.of(2025, 7, 5), PostInsights.longestGap(log))
        assertEquals(listOf("AAAA2", "AAAA1", "AAAA3"), PostInsights.topPosts(log).map { it.code })
        assertNull(PostInsights.bestDays(log)) // too few posts with likes yet
        assertEquals(DayOfWeek.MONDAY, PostInsights.bestDays(log, min = 3)!!.first().first)
    }

    @Test
    fun onlyYourOwnPostsAreKept() {
        val log = posts()
        assertEquals(log, log.mergePost("SOMEONES", mine = false, likes = 9, comments = 1, date = null))
        assertEquals(7, log.mergePost("MINE1", mine = true, likes = 7, comments = 1, date = "2026-01-01").posts["MINE1"]!!.likes)
        assertEquals(log, log.mergeLikers("SOMEONES", setOf("a")))
    }

    @Test
    fun fansAndSilentFollowers() {
        var log = posts()
        log = log.mergeLikers("AAAA1", setOf("ann", "bob"))
        log = log.mergeLikers("AAAA2", setOf("ann", "cat"))
        log = log.mergeLikers("AAAA2", setOf("ann")) // read again: no double count
        assertEquals(listOf("ann" to 2, "bob" to 1, "cat" to 1), PostInsights.topFans(log).map { it.name to it.liked })
        assertNull(PostInsights.silentFollowers(log, setOf("ann", "dan")))
        assertEquals(listOf("dan"), PostInsights.silentFollowers(log, setOf("ann", "dan"), minPosts = 2))
        assertEquals(log, PostLog.fromJson(log.toJson()))
    }

    private fun snap(at: Long, followers: Set<String>, following: Set<String>, complete: Boolean = true) =
        Snapshot(at, followers, following, complete, complete)

    @Test
    fun timelineRecordsChangesAndOneWayAge() {
        val a = snap(t0, setOf("ann", "bob"), setOf("ann", "zed", "yan"))
        var tl = Timeline().update(null, a)
        assertEquals(emptyList<FollowEvent>(), tl.events)
        assertEquals(mapOf("zed" to t0, "yan" to t0), tl.oneWaySince)
        val b = snap(t0 + 3 * day, setOf("ann", "cat"), setOf("ann", "zed", "cat"))
        tl = tl.update(a, b)
        assertEquals(listOf(FollowEvent(t0 + 3 * day, listOf("cat"), listOf("bob"))), tl.events)
        assertEquals(mapOf("zed" to t0), tl.oneWaySince) // still one-way since the first check
        // A partial check changes nothing.
        val c = snap(t0 + 4 * day, setOf("ann"), setOf("ann"), complete = false)
        assertEquals(tl, tl.update(b, c))
        assertEquals(tl, Timeline.fromJson(tl.toJson()))
    }

    @Test
    fun weeklySummary() {
        val now = t0 + 10 * day
        val tl = Timeline(listOf(
            FollowEvent(now - 2 * day, listOf("new1"), listOf("gone1")),
            FollowEvent(now - 20 * day, listOf("old"), emptyList()),
        ))
        var dms = DmHistory()
        for (d in 0 until 3) dms = dms.record(listOf(row("t:1", 0, 60, now - d * day, "Priya")))
        val log = PostLog().mergeGrid(listOf(Triple("AAAA1", "2026-06-09", false), Triple("AAAA2", "2026-01-02", false)))
        val w = Weekly.from(now, tl, dms, log, ZoneOffset.UTC)
        assertEquals(listOf("new1"), w.gained)
        assertEquals(listOf("gone1"), w.lost)
        assertEquals(listOf("Priya"), w.talkedMost)
        assertEquals(1, w.postsThisWeek)
        assertEquals(2, w.postsThisYear)
    }
}
