package io.github.sahilkoditkar.instadm.insights

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckLimitsTest {

    @Test
    fun wholeListsAreComplete() {
        assertTrue(CheckLimits.isComplete("done", "reached_count", 500, 500))
        assertTrue(CheckLimits.isComplete("done", "you_finished", 500, 500))
        // A few hidden (deactivated) accounts: still the whole list.
        assertTrue(CheckLimits.isComplete("done", "you_finished", 480, 500))
        // Nobody on the list.
        assertTrue(CheckLimits.isComplete("done", "you_finished", 0, 0))
    }

    @Test
    fun partialListsAreNot() {
        // Done tapped halfway down.
        assertFalse(CheckLimits.isComplete("done", "you_finished", 12, 1300))
        assertFalse(CheckLimits.isComplete("done", "you_finished", 470, 500))
        assertFalse(CheckLimits.isComplete("stopped", "you_stopped", 500, 500))
        assertFalse(CheckLimits.isComplete("stopped", "left_page", 500, 500))
        assertFalse(CheckLimits.isComplete("limited", "instagram_limit", 500, 500))
    }
}
