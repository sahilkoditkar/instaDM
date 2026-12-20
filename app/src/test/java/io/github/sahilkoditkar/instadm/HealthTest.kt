package io.github.sahilkoditkar.instadm

import io.github.sahilkoditkar.instadm.Health.Feature
import io.github.sahilkoditkar.instadm.Health.State
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthTest {

    private fun inbox(rows: Int) = JSONObject("""{"page":"inbox","stats":{"inboxRows":$rows}}""")

    @Test
    fun aReaderThatKeepsFindingNothingIsFlagged() {
        val h = Health()
        h.noteHarvest(1_000, inbox(5))
        assertEquals(State.WORKING, h.state(Feature.INBOX_READER))
        repeat(Health.MISS_LIMIT - 1) { h.noteHarvest(2_000L + it, inbox(0)) }
        assertEquals("a few empty looks are normal", State.WORKING, h.state(Feature.INBOX_READER))
        h.noteHarvest(9_000, inbox(0))
        assertEquals(State.SUSPECT, h.state(Feature.INBOX_READER))
        h.noteHarvest(100_000, inbox(3))
        assertEquals("working again clears it", State.WORKING, h.state(Feature.INBOX_READER))
    }

    @Test
    fun partsNotUsedYetAreNotSeenNotBroken() {
        val h = Health()
        assertEquals(State.NOT_SEEN, h.state(Feature.SPEED))
        h.noteHarvest(1_000, JSONObject("""{"page":null}"""))
        assertEquals(State.NOT_SEEN, h.state(Feature.INBOX_READER))
    }

    @Test
    fun pageCountersCountOnlyWhenTheyChange() {
        val h = Health()
        val first = JSONObject("""{"tabLinks":3,"tabBar":1,"removed":0,"reelSwipesBlocked":2,"speedHolds":0}""")
        h.notePage(1_000, first, null)
        assertEquals(State.WORKING, h.state(Feature.TAB_BAR))
        assertEquals(State.WORKING, h.state(Feature.REEL_LOCK))
        assertEquals(State.NOT_SEEN, h.state(Feature.SPEED))
        assertEquals(State.NOT_SEEN, h.state(Feature.BANNERS))
        val noBar = JSONObject("""{"tabLinks":3,"tabBar":0}""")
        repeat(Health.MISS_LIMIT) { h.notePage(2_000L + it, noBar, first) }
        assertEquals(State.SUSPECT, h.state(Feature.TAB_BAR))
    }

    @Test
    fun savedAndRestored() {
        val h = Health()
        h.worked(Feature.STORIES, 123_456)
        repeat(Health.MISS_LIMIT) { h.missed(Feature.BACK_CLOSE, 200_000L + it) }
        assertTrue(h.dirty)
        val again = Health(h.toJson())
        assertFalse(h.dirty)
        assertEquals(123_456L, again.record(Feature.STORIES).worked)
        assertEquals(State.SUSPECT, again.state(Feature.BACK_CLOSE))
        assertEquals(State.NOT_SEEN, Health("not json").state(Feature.STORIES))
    }
}
