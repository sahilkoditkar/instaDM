package io.github.sahilkoditkar.instadm

import io.github.sahilkoditkar.instadm.UrlPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebAddressTest {
    private fun host(u: String) = WebAddress.parse(u)?.host
    private fun path(u: String) = WebAddress.parse(u)?.path

    @Test fun acceptsWhatBrowsersAccept() {
        listOf(
            "https://example.com/a?x=1|2", "https://example.com/?q={a}", "https://my_shop.example.com/", "https://en.wikipedia.org/wiki/A^B",
            "https://münchen.example/", "HTTPS://Example.COM:8443/x",
        ).forEach { assertEquals(it, Decision.EXTERNAL, UrlPolicy.decide(it, UrlPolicy.INBOX)) }
        assertEquals(Decision.ALLOW, UrlPolicy.decide("https://www.instagram.com/direct/t/1/?x=a|b"))
    }

    @Test fun findsTheRealHostLikeABrowser() {
        assertEquals("evil.com", host("https://www.instagram.com@evil.com/direct/"))
        assertEquals("www.instagram.com", host("https://www.instagram.com\\@evil.com/"))
        assertEquals("evil.com", host("https:\\\\evil.com\\direct/"))
        assertEquals("evil.com", host("https://evil.com?x=https://www.instagram.com/direct/"))
        assertEquals("evil.com", host("https://evil.com#@www.instagram.com/direct/"))
        assertEquals("[::1]", host("http://[::1]:80/"))
        assertEquals("example.com", host("ht\ntps://exam\tple.com/"))
        listOf("javascript:alert(1)", "intent://x#Intent;end", "file:///etc/hosts", "https://", "//x.com", "", null, "https://a b.com/")
            .forEach { assertNull(it, WebAddress.parse(it)) }
    }

    @Test fun dotsCantSneakPastTheRules() {
        assertEquals("/explore/", path("https://www.instagram.com/direct/../explore/"))
        assertEquals("/explore/", path("https://www.instagram.com/direct/%2e%2E/explore/"))
        assertEquals("/", path("https://www.instagram.com/direct/.."))
        assertEquals("/a/", path("https://x.com/a/."))
        assertEquals("/", path("https://x.com"))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("https://www.instagram.com/direct/../explore/", UrlPolicy.INBOX))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("https://www.instagram.com/direct/%2e%2e/reels/", UrlPolicy.INBOX))
        assertEquals(Decision.TO_INBOX, UrlPolicy.decide("https://www.instagram.com/direct/../"))
    }

    @Test fun aUsernameCantPassAsALoginPage() {
        assertEquals(Decision.BLOCK, UrlPolicy.decide("https://www.instagram.com/two_factor_fan/", null))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("https://www.instagram.com/two_factor/", null))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("https://www.instagram.com/two_factor", null))
    }

    @Test fun aLogoutLinkInAChatIsRefusedButSettingsCanLogOut() {
        val out = "https://www.instagram.com/accounts/logout/"
        assertEquals(Decision.BLOCK, UrlPolicy.decide(out, "https://www.instagram.com/direct/t/1/"))
        assertEquals(Decision.ALLOW, UrlPolicy.decide(out, UrlPolicy.SETTINGS))
        assertEquals(UrlPolicy.Detour.LOGOUT, UrlPolicy.detour(out))
    }

    @Test fun instagramIsOnlyOpenedOverHttps() {
        assertEquals("https://www.instagram.com/direct/inbox/?a=b", UrlPolicy.httpsVersion("http://www.instagram.com/direct/inbox/?a=b"))
        assertNull(UrlPolicy.httpsVersion("https://www.instagram.com/direct/inbox/"))
        assertNull(UrlPolicy.httpsVersion("http://example.com/"))
    }

    @Test fun namesWhatWasRefused() {
        fun d(p: String) = UrlPolicy.detour("https://www.instagram.com$p")
        assertEquals(UrlPolicy.Detour.REELS, d("/reels/"))
        assertEquals(UrlPolicy.Detour.REELS, d("/alex/reels/"))
        assertEquals(UrlPolicy.Detour.EXPLORE, d("/explore/tags/x/"))
        assertEquals(UrlPolicy.Detour.FEED, d("/"))
        assertEquals(UrlPolicy.Detour.STORIES, d("/stories/alex/"))
        assertEquals(UrlPolicy.Detour.PROFILE, d("/alex/"))
        assertEquals(UrlPolicy.Detour.POST, d("/p/abc/"))
    }
}
