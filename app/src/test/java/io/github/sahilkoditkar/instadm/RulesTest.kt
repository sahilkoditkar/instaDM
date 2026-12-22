package io.github.sahilkoditkar.instadm

import io.github.sahilkoditkar.instadm.HarvestPacer.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    @Test fun lockAsksAtStartAndAfterBeingAway() {
        val l = LockRules(enabled = true, graceMs = 60_000)
        assertTrue(l.returned(0))
        l.unlock()
        l.left(1_000); assertFalse("a short trip out", l.returned(30_000))
        l.left(40_000); assertTrue(l.returned(100_000))
        // Cancelling the unlock screen leaves it locked, however fast you come back.
        l.left(100_100); assertTrue(l.returned(100_200))
        l.unlock(); assertFalse(l.locked)
    }

    @Test fun lockCountsFromTheFirstTimeYouLeft() {
        val l = LockRules(true, 60_000); l.unlock()
        l.left(0); l.left(59_000)
        assertTrue(l.returned(61_000))
    }

    @Test fun lockOffNeverCovers() {
        val l = LockRules(false)
        assertFalse(l.returned(0)); l.left(0); assertFalse(l.returned(9_999_999))
    }

    @Test fun pacerSlowsDownWhenNothingHappens() {
        val p = HarvestPacer()
        assertEquals(5_000L, p.next(Result.SAME)); assertEquals(10_000L, p.next(Result.SAME)); assertEquals(10_000L, p.next(Result.SAME))
        assertEquals(2_500L, p.next(Result.NEW))
        repeat(6) { p.next(Result.NOTHING_TO_READ) }
        assertEquals(40_000L, p.delayMs)
        // App health's "half a minute of finding nothing" keeps its meaning.
        assertEquals(2_500L, p.next(Result.MISSED))
        p.next(Result.NOTHING_TO_READ); p.pageChanged(); assertEquals(2_500L, p.delayMs)
    }

    @Test fun focusCountsByDayAndSurvivesSaving() {
        val f = FocusLog()
        repeat(3) { f.add(100, UrlPolicy.Detour.REELS) }; f.add(98, UrlPolicy.Detour.EXPLORE); f.add(90, UrlPolicy.Detour.FEED)
        val g = FocusLog(f.toJson())
        assertEquals(listOf(0, 0, 0, 0, 1, 0, 3), g.lastDays(100))
        assertEquals(UrlPolicy.Detour.REELS, g.top(100))
        assertNull(FocusLog().top(100))
        assertEquals(0, FocusLog("not json").lastDays(100).sum())
        (1..200L).forEach { g.add(it, UrlPolicy.Detour.FEED) }
        assertTrue("old days are dropped", g.toJson().length < 3_000)
    }

    @Test fun unreadComesFromTheTitle() {
        assertEquals(3, Unread.fromTitle("(3) Instagram • Chats"))
        assertEquals(99, Unread.fromTitle("(99+) Instagram"))
        listOf("Instagram • Chats", "Instagram (3)", "", null).forEach { assertEquals(0, Unread.fromTitle(it)) }
    }

    @Test fun updatesComeOnlyFromThisRepository() {
        fun json(url: String) = """{"body":"versionCode: 99","name":"n","assets":[{"name":"x.apk","browser_download_url":"$url"}]}"""
        assertNull(UpdateCheck.newer(json("https://github.com/someone/else/releases/download/1/x.apk"), 1))
        assertEquals(99L, UpdateCheck.newer(json("https://github.com/sahilkoditkar/instadm/releases/download/build-9/InstaDM.apk"), 1)?.versionCode)
        assertNull("an endless answer is dropped", UpdateCheck.readCapped(java.io.StringReader("x".repeat(1_100_000))))
        assertEquals("ok", UpdateCheck.readCapped(java.io.StringReader("ok")))
    }
}
