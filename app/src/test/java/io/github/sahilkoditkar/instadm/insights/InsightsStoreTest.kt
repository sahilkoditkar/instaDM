package io.github.sahilkoditkar.instadm.insights

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneId

class InsightsStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun store(user: String = "me") = InsightsStore(tmp.root, user)
    private fun snap(at: Long, followers: Set<String>, whole: Boolean = true) = Snapshot(at, followers, setOf("a"), whole, true)

    @Test fun aCheckEndedEarlyDoesntHideWhoLeft() {
        store().apply {
            saveCheck(snap(1, setOf("a", "b", "c")))
            saveCheck(snap(2, setOf("a"), whole = false))
            assertTrue(timeline.events.isEmpty())
        }
        // Also after the app was closed in between.
        val s = store()
        s.saveCheck(snap(3, setOf("a", "b")))
        assertEquals(listOf(FollowEvent(3, emptyList(), listOf("c"))), s.timeline.events)
        assertEquals(listOf("c"), FollowInsights.from(s.current()!!, s.previous()).unfollowedYouSinceLast)
    }

    @Test fun writesInTheBackgroundInOrder() {
        val waiting = ArrayDeque<Runnable>()
        val s = InsightsStore(tmp.root, "me") { waiting.addLast(it) }
        s.saveCheck(snap(1, setOf("a")))
        assertEquals("in memory at once", 1L, s.current()!!.checkedAt)
        assertNull("not on disk yet", store().current())
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        assertEquals(1L, store().current()!!.checkedAt)
    }

    @Test fun exportComesBackTheSame() {
        val s = store()
        s.saveCheck(snap(1, setOf("a", "b"))); s.saveCheck(snap(2, setOf("a", "c")))
        s.harvest(JSONObject("""{"inbox":[{"key":"t:1","name":"Al","user":null,"agoSec":60,"unitSec":60,"at":1700000000000}],"grid":[{"code":"Cabcd","date":"2026-03-04","reel":false}]}"""))
        val text = s.export()
        tmp.root.resolve("insights").deleteRecursively()
        val t = store()
        assertEquals(InsightsStore.Import.DONE, t.import(text))
        val back = store() // from disk
        assertEquals(s.dms, back.dms); assertEquals(s.posts, back.posts); assertEquals(s.timeline, back.timeline)
        assertEquals(s.current(), back.current()); assertEquals(s.previous(), back.previous())
    }

    @Test fun importRefusesOtherFilesAndAccounts() {
        val s = store(); s.saveCheck(snap(1, setOf("a")))
        assertEquals(InsightsStore.Import.OTHER_ACCOUNT, store("you").import(s.export()))
        listOf("", "[]", "{}", """{"app":"Other","v":1,"user":"me"}""").forEach { assertEquals(InsightsStore.Import.NOT_A_BACKUP, s.import(it)) }
        assertEquals("nothing lost", 1L, s.current()!!.checkedAt)
    }

    @Test fun impossibleDatesAreDropped() {
        assertTrue(PostLog.isDate("2026-02-28")); assertFalse(PostLog.isDate("2026-02-31")); assertFalse(PostLog.isDate("2026-13-01"))
        val s = store()
        s.harvest(JSONObject("""{"grid":[{"code":"Cabcd","date":"2026-02-31","reel":false}]}"""))
        assertTrue(PostInsights.dated(s.posts).isEmpty()) // used to throw when Insights opened
    }

    @Test fun aChatAtNightBelongsToYourDay() {
        val zone = ZoneId.of("Asia/Kolkata")
        fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
        fun row(t: Long) = InboxRow("t:1", "Al", null, 0, 60, t)
        // 23:30 and, after midnight, 01:30: two days in India, one in Greenwich.
        val h = DmHistory().record(listOf(row(at("2026-05-01T23:30"))), zone).record(listOf(row(at("2026-05-02T01:30"))), zone)
        assertEquals(2, h.threads.values.single().days.size)
        assertEquals(2, DmInsights.circle(h, at("2026-05-02T09:00"), zone = zone).single().activeDays)
    }
}
