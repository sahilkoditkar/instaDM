package io.github.sahilkoditkar.instadm.insights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class StoriesTest {

    private val day = 24L * 60 * 60 * 1000

    private fun log(vararg viewers: Set<String>): StoryLog {
        var l = StoryLog()
        viewers.forEachIndexed { i, v -> l = l.merge("3500000000000${100 + i}", null, null, v, now = i * day) }
        return l
    }

    @Test
    fun mergeAddsViewersAndKeepsTheBiggestCount() {
        var l = StoryLog().merge("350000000000012345", "2026-12-20", 40, setOf("a", "b"), now = 1)
        l = l.merge("350000000000012345", null, null, setOf("b", "c"), now = 2)
        val s = l.stories.getValue("350000000000012345")
        assertEquals(setOf("a", "b", "c"), s.viewers)
        assertEquals(40, s.count)
        assertEquals("2026-12-20", s.date)
        assertEquals(1L, s.firstSeen)
        assertSame("nothing new: same log", l, l.merge("350000000000012345", null, 12, setOf("a"), now = 3))
        assertSame("bad id ignored", l, l.merge("abc", null, 1, setOf("x"), now = 3))
        assertEquals(l, StoryLog.fromJson(l.toJson()))
    }

    @Test
    fun regularsSilentAndStopped() {
        val l = log(
            setOf("ana", "ben", "cat", "dan"),
            setOf("ana", "ben", "cat", "dan"),
            setOf("ana", "ben", "cat", "dan"),
            setOf("ana", "ben", "eve"),
            setOf("ana", "ben"),
            setOf("ana", "ben", "eve"),
            setOf("ana", "eve"),
        )
        assertEquals(listOf("ana", "ben"), StoryInsights.regulars(l)!!.map { it.name })
        assertEquals(listOf("cat", "dan"), StoryInsights.stoppedWatching(l)!!.map { it.name })
        val dms = DmHistory(mapOf("t:1" to DmThread("t:1", "Ana", "ana", lastAt = 10 * day, days = listOf(10 * day))))
        assertEquals(listOf("ben"), StoryInsights.silentWatchers(l, dms, now = 11 * day)!!.map { it.name })
    }

    @Test
    fun tooFewStoriesSaysNothingYet() {
        val l = log(setOf("ana"), setOf("ana"))
        assertNull(StoryInsights.regulars(l))
        assertNull(StoryInsights.stoppedWatching(l))
        assertNull(StoryInsights.viewsTrend(StoryLog()))
        assertEquals(1 to null, StoryInsights.viewsTrend(l))
    }
}
