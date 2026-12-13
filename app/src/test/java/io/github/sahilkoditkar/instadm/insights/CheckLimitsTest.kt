package io.github.sahilkoditkar.instadm.insights

import io.github.sahilkoditkar.instadm.insights.CheckLimits.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckLimitsTest {
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour

    @Test
    fun firstCheckIsAllowed() = assertEquals(Verdict.Ok, CheckLimits.canStart(10 * day, null, null))

    @Test
    fun onceADay() {
        val last = 10 * day
        assertEquals(Verdict.TooSoon(last + day), CheckLimits.canStart(last + 23 * hour, last, null))
        assertEquals(Verdict.Ok, CheckLimits.canStart(last + day, last, null))
    }

    @Test
    fun aWeekOffAfterInstagramSaysSlowDown() {
        val limited = 10 * day
        assertEquals(Verdict.PausedAfterLimit(limited + 7 * day), CheckLimits.canStart(limited + 3 * day, limited, limited))
        assertEquals(Verdict.Ok, CheckLimits.canStart(limited + 7 * day, limited, limited))
    }

    @Test
    fun clockSetBackStillWaits() {
        val last = 10 * day
        assertTrue(CheckLimits.canStart(last - 5 * day, last, null) is Verdict.TooSoon)
    }

    @Test
    fun listSizeCap() {
        assertTrue(CheckLimits.listSizeOk(0))
        assertTrue(CheckLimits.listSizeOk(1000))
        assertFalse(CheckLimits.listSizeOk(1001))
    }

    @Test
    fun onlyWholeListsCountAsComplete() {
        assertTrue(CheckLimits.isComplete("done", "end_of_list"))
        assertTrue(CheckLimits.isComplete("done", "reached_count"))
        assertFalse(CheckLimits.isComplete("done", "max_names"))
        assertFalse(CheckLimits.isComplete("done", "stopped_loading"))
        assertFalse(CheckLimits.isComplete("limited", "instagram_limit"))
    }
}
