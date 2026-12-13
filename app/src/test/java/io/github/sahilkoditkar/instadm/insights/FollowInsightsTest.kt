package io.github.sahilkoditkar.instadm.insights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowInsightsTest {

    private fun snap(
        followers: Set<String>,
        following: Set<String>,
        at: Long = 1_000,
        complete: Boolean = true,
    ) = Snapshot(at, followers, following, complete, complete)

    @Test
    fun comparesTheTwoLists() {
        val i = FollowInsights.from(snap(setOf("ana", "ben", "cara"), setOf("ben", "cara", "dev", "eli")))
        assertEquals(listOf("dev", "eli"), i.notFollowingYouBack)
        assertEquals(listOf("ana"), i.youDontFollowBack)
        assertEquals(listOf("ben", "cara"), i.mutuals)
        assertEquals(3, i.followerCount)
        assertEquals(4, i.followingCount)
        assertTrue(i.complete)
        assertNull(i.unfollowedYouSinceLast)
    }

    @Test
    fun showsWhoLeftSinceLastFullCheck() {
        val before = snap(setOf("ana", "ben", "cara"), setOf("ben"), at = 1)
        val now = snap(setOf("ben", "cara", "zed"), setOf("ben"), at = 2)
        val i = FollowInsights.from(now, before)
        assertEquals(listOf("ana"), i.unfollowedYouSinceLast)
        assertEquals(listOf("zed"), i.newFollowersSinceLast)
        assertEquals(1L, i.previousCheckAt)
    }

    @Test
    fun noUnfollowListWhenEitherCheckWasCutShort() {
        val partialBefore = snap(setOf("ana"), setOf(), at = 1, complete = false)
        val now = snap(setOf("ben"), setOf())
        assertNull(FollowInsights.from(now, partialBefore).unfollowedYouSinceLast)
        val partialNow = snap(setOf("ben"), setOf(), complete = false)
        val i = FollowInsights.from(partialNow, snap(setOf("ana"), setOf()))
        assertNull(i.unfollowedYouSinceLast)
        assertFalse(i.complete)
    }

    @Test
    fun snapshotRoundTripsAndDropsJunk() {
        val s = Snapshot(42, setOf("ana", "b.e_n"), setOf("cara"), true, false)
        assertEquals(s, Snapshot.fromJson(s.toJson()))
        val dirty = """{"checkedAt":5,"followers":["Ana","@ben","<script>","..","x y"],"following":[]}"""
        assertEquals(setOf("ana", "ben"), Snapshot.fromJson(dirty)!!.followers)
        assertNull(Snapshot.fromJson("not json"))
        assertNull(Snapshot.fromJson(null))
    }
}
