package io.github.sahilkoditkar.instadm

import io.github.sahilkoditkar.instadm.LinkSafety.Warning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkSafetyTest {
    private fun warnings(url: String) = LinkSafety.inspect(url)!!.warnings

    @Test fun ordinaryLinksOpenWithoutQuestions() {
        listOf(
            "https://example.com/a?b=c", "https://www.youtube.com/watch?v=abc", "https://my_shop.example.org/",
            "https://help.instagram.com/123", "https://about.instagram.com/", "https://www.facebook.com/events/1", "https://ig.me/m/x",
            "https://1password.com/", "https://192.org.example/",
        ).forEach { assertEquals(it, emptySet<Warning>(), warnings(it)) }
    }

    @Test fun spotsLinksMadeToFoolYou() {
        assertEquals(setOf(Warning.HIDDEN_HOST), warnings("https://instagram.com@evil.example/login"))
        assertEquals(setOf(Warning.HIDDEN_HOST), warnings("https://instagram.com:x@evil.example/"))
        assertEquals(setOf(Warning.LOOKALIKE_LETTERS), warnings("https://xn--80ak6aa92e.com/"))
        assertEquals(setOf(Warning.LOOKALIKE_LETTERS), warnings("https://аррlе.com/"))
        assertEquals(setOf(Warning.PRETENDS_INSTAGRAM), warnings("https://instagram-verify.example.com/"))
        assertEquals(setOf(Warning.PRETENDS_INSTAGRAM), warnings("https://www.instagram.com.login.example/"))
        assertEquals(setOf(Warning.IP_ADDRESS), warnings("http://192.168.1.4/x"))
        assertEquals(setOf(Warning.IP_ADDRESS), warnings("http://3232235777/"))
        assertEquals(setOf(Warning.IP_ADDRESS), warnings("http://[::1]/"))
        assertEquals(setOf(Warning.SHORTENED), warnings("https://bit.ly/abc"))
    }

    @Test fun undoesInstagramsRedirectAndRemovesTracking() {
        val l = LinkSafety.inspect("https://l.instagram.com/?u=https%3A%2F%2Fexample.com%2Fp%3Fid%3D7%26fbclid%3Dabc%26utm_source%3Dig%23top&e=AT0x")!!
        assertEquals("https://example.com/p?id=7#top", l.url)
        assertEquals("example.com", l.host)
        // What's inside the redirect is what gets checked.
        assertEquals(setOf(Warning.HIDDEN_HOST), warnings("https://l.instagram.com/?u=https%3A%2F%2Finstagram.com%40evil.example%2F"))
        // A redirect to something that isn't a web page is left as it was.
        val odd = "https://l.instagram.com/?u=javascript%3Aalert(1)"
        assertEquals(odd, LinkSafety.unwrap(odd))
    }

    @Test fun leavesOtherParametersByteForByte() {
        listOf("https://e.com/?q=a|b&x={y}", "https://e.com/?a=%2F+%20", "https://e.com/#?utm_source=1", "https://e.com/?").forEach {
            assertEquals(it, LinkSafety.withoutTrackers(it))
        }
        assertEquals("https://e.com/", LinkSafety.withoutTrackers("https://e.com/?igsh=1"))
        assertNull(LinkSafety.inspect("intent://x"))
    }
}
