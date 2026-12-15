package io.github.sahilkoditkar.instadm

import io.github.sahilkoditkar.instadm.BackRules.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class BackRulesTest {

    /** A tiny model of the app's history: Back follows [BackRules] until the app closes. */
    private class Trail(start: String) {
        val pages = mutableListOf(start)
        val tabPages = mutableSetOf<Int>()
        var closed = false
        fun open(page: String) { pages += page }
        fun tab(page: String) {
            if (page == "inbox") pages += page else { pages += page; tabPages += pages.lastIndex }
        }
        val here get() = pages.last()
        fun back() {
            when (BackRules.decide(here == "inbox", pages.lastIndex in tabPages, pages.size > 1)) {
                Action.CLOSE_APP -> closed = true
                Action.TO_INBOX -> pages += "inbox"
                Action.GO_BACK -> { tabPages -= pages.lastIndex; pages.removeAt(pages.lastIndex) }
            }
        }
        fun backsToClose(): List<String> {
            val seen = mutableListOf<String>()
            while (!closed) { seen += here; back() }
            return seen
        }
    }

    @Test
    fun messagesClosesTheAppWhereverYouWereBefore() {
        val t = Trail("inbox")
        t.open("chat")
        t.tab("profile")
        t.open("settings")
        t.tab("inbox")
        assertEquals(listOf("inbox"), t.backsToClose())
    }

    @Test
    fun aChatGoesBackToMessagesThenCloses() {
        val t = Trail("inbox")
        t.open("chat")
        t.open("shared post")
        t.open("its comments")
        assertEquals(listOf("its comments", "shared post", "chat", "inbox"), t.backsToClose())
    }

    @Test
    fun settingsRetraceThenProfileGoesToMessages() {
        val t = Trail("inbox")
        t.open("chat")
        t.tab("profile")
        t.open("settings")
        t.open("privacy")
        assertEquals(listOf("privacy", "settings", "profile", "inbox"), t.backsToClose())
    }

    @Test
    fun nothingToRetraceGoesToMessages() {
        assertEquals(Action.TO_INBOX, BackRules.decide(onInbox = false, onTabPage = false, canGoBack = false))
        assertEquals(Action.CLOSE_APP, BackRules.decide(onInbox = true, onTabPage = false, canGoBack = true))
    }
}
