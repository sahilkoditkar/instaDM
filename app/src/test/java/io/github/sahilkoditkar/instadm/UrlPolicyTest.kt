package io.github.sahilkoditkar.instadm

import io.github.sahilkoditkar.instadm.UrlPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class UrlPolicyTest {

    private fun assertDecision(expected: Decision, url: String?) =
        assertEquals("for $url", expected, UrlPolicy.decide(url))

    @Test
    fun dmPagesAreAllowed() {
        assertDecision(Decision.ALLOW, UrlPolicy.INBOX)
        assertDecision(Decision.ALLOW, "https://www.instagram.com/direct/inbox")
        assertDecision(Decision.ALLOW, "https://www.instagram.com/direct/t/1234567890/")
        assertDecision(Decision.ALLOW, "https://www.instagram.com/direct/requests/")
        assertDecision(Decision.ALLOW, "https://instagram.com/direct/inbox/?next=1")
    }

    @Test
    fun loginPagesAreAllowed() {
        assertDecision(Decision.ALLOW, "https://www.instagram.com/accounts/login/")
        assertDecision(Decision.ALLOW, "https://www.instagram.com/accounts/login/?next=%2Fdirect%2Finbox%2F")
        assertDecision(Decision.ALLOW, "https://www.instagram.com/accounts/onetap/?next=%2F")
        assertDecision(Decision.ALLOW, "https://www.instagram.com/accounts/login/two_factor?next=%2F")
        assertDecision(Decision.ALLOW, "https://www.instagram.com/challenge/abc/")
        assertDecision(Decision.ALLOW, "https://www.instagram.com/accounts/password/reset/")
    }

    @Test
    fun homePageGoesToInbox() {
        assertDecision(Decision.TO_INBOX, "https://www.instagram.com/")
        assertDecision(Decision.TO_INBOX, "https://www.instagram.com")
        assertDecision(Decision.TO_INBOX, "https://www.instagram.com/?hl=en")
    }

    @Test
    fun distractingPagesAreBlocked() {
        assertDecision(Decision.BLOCK, "https://www.instagram.com/reels/")
        assertDecision(Decision.BLOCK, "https://www.instagram.com/reels/C1abcDEF/")
        assertDecision(Decision.BLOCK, "https://www.instagram.com/reel/C1abcDEF/")
        assertDecision(Decision.BLOCK, "https://www.instagram.com/explore/")
        assertDecision(Decision.BLOCK, "https://www.instagram.com/explore/tags/cats/")
        assertDecision(Decision.BLOCK, "https://www.instagram.com/p/C1abcDEF/")
        assertDecision(Decision.BLOCK, "https://www.instagram.com/stories/someone/123/")
        assertDecision(Decision.BLOCK, "https://www.instagram.com/someone/")
        assertDecision(Decision.BLOCK, "https://www.instagram.com/accounts/activity/")
    }

    @Test
    fun lookalikePathsAreNotAllowed() {
        // "/direct" must be a whole path segment, not a prefix of another word.
        assertDecision(Decision.BLOCK, "https://www.instagram.com/directory/")
        assertDecision(Decision.BLOCK, "https://www.instagram.com/directors_cut/")
        assertDecision(Decision.ALLOW, "https://www.instagram.com/direct")
    }

    @Test
    fun otherSitesOpenInBrowser() {
        assertDecision(Decision.EXTERNAL, "https://l.instagram.com/?u=https%3A%2F%2Fexample.com")
        assertDecision(Decision.EXTERNAL, "https://example.com/")
        assertDecision(Decision.EXTERNAL, "https://www.facebook.com/")
        // A host that merely ends in instagram.com is not Instagram.
        assertDecision(Decision.EXTERNAL, "https://evilinstagram.com/direct/inbox/")
        assertDecision(Decision.EXTERNAL, "https://www.instagram.com.evil.example/direct/inbox/")
    }

    @Test
    fun nonWebLinksAreIgnored() {
        assertDecision(Decision.IGNORE, null)
        assertDecision(Decision.IGNORE, "")
        assertDecision(Decision.IGNORE, "intent://scan/#Intent;scheme=instagram;end")
        assertDecision(Decision.IGNORE, "javascript:alert(1)")
        assertDecision(Decision.IGNORE, "instagram://reels")
        assertDecision(Decision.IGNORE, "about:blank")
        assertDecision(Decision.IGNORE, "not a url at all")
    }

    private val chat = "https://www.instagram.com/direct/t/1234567890/"

    private fun assertFrom(expected: Decision, url: String, from: String?) =
        assertEquals("for $url from $from", expected, UrlPolicy.decide(url, from))

    @Test
    fun sharedItemsOpenFromAChat() {
        assertFrom(Decision.ALLOW, "https://www.instagram.com/p/C1abcDEF/", chat)
        assertFrom(Decision.ALLOW, "https://www.instagram.com/p/C1abcDEF/c/17900000000000000/", chat)
        assertFrom(Decision.ALLOW, "https://www.instagram.com/reel/C1abcDEF/", chat)
        assertFrom(Decision.ALLOW, "https://www.instagram.com/reels/C1abcDEF/", chat)
        assertFrom(Decision.ALLOW, "https://www.instagram.com/stories/someone/3500000000000000000/", chat)
        assertFrom(Decision.ALLOW, "https://www.instagram.com/stories/highlights/17800000000000000/", chat)
        assertFrom(Decision.ALLOW, "https://www.instagram.com/p/C1abcDEF/", UrlPolicy.INBOX)
    }

    @Test
    fun aSharedItemCanShowItsOwnComments() {
        val post = "https://www.instagram.com/p/C1abcDEF/"
        assertFrom(Decision.ALLOW, "https://www.instagram.com/p/C1abcDEF/comments/", post)
        assertFrom(Decision.ALLOW, "https://www.instagram.com/p/C1abcDEF/c/17900000000000000/", post)
    }

    @Test
    fun nothingElseOpensFromASharedItem() {
        val post = "https://www.instagram.com/p/C1abcDEF/"
        // "More posts" under it, the author's profile, the next story, the Reels tab.
        assertFrom(Decision.BLOCK, "https://www.instagram.com/p/OTHER123/", post)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/someone/", post)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/reel/OTHER123/", post)
        val story = "https://www.instagram.com/stories/someone/3500000000000000000/"
        assertFrom(Decision.BLOCK, "https://www.instagram.com/stories/someone/3500000000000000001/", story)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/stories/other/3500000000000000002/", story)
    }

    @Test
    fun feedsAndProfilesStayBlockedEvenFromAChat() {
        assertFrom(Decision.BLOCK, "https://www.instagram.com/reels/", chat)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/reels/audio/123/", chat)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/explore/", chat)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/someone/", chat)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/stories/someone/", chat)
        assertFrom(Decision.TO_INBOX, "https://www.instagram.com/", chat)
    }

    @Test
    fun sharedItemsAreBlockedWithoutAChat() {
        assertFrom(Decision.BLOCK, "https://www.instagram.com/p/C1abcDEF/", null)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/p/C1abcDEF/", "https://www.instagram.com/explore/")
        assertFrom(Decision.BLOCK, "https://www.instagram.com/p/C1abcDEF/", "https://example.com/direct/t/1/")
    }

    @Test
    fun isDirectRecognisesChats() {
        assertEquals(true, UrlPolicy.isDirect(chat))
        assertEquals(true, UrlPolicy.isDirect(UrlPolicy.INBOX))
        assertEquals(false, UrlPolicy.isDirect("https://www.instagram.com/p/C1abcDEF/"))
        assertEquals(false, UrlPolicy.isDirect(null))
    }

    private val me = "my.name_1"
    private val ig = "https://www.instagram.com"

    @Test
    fun ownProfileAndSavedOpenOnceUsernameIsSet() {
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/my.name_1/", null, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/My.Name_1/", null, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/my.name_1/saved/", null, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/my.name_1/saved/all-posts/", null, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/accounts/edit/", null, null))
        // Without a username, or someone else's: blocked.
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/my.name_1/", null, null))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/someone/", null, me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/someone/saved/", null, me))
        // Other parts of your own profile that lead elsewhere: blocked.
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/my.name_1/followers/", null, me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/my.name_1/tagged/", null, me))
    }

    @Test
    fun postsOpenOneAtATimeFromYourOwnPages() {
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/p/C1abcDEF/", "$ig/my.name_1/saved/all-posts/", me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/reel/C1abcDEF/", "$ig/my.name_1/", me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/p/OTHER123/", "$ig/p/C1abcDEF/", me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/p/C1abcDEF/", "$ig/someone/", me))
    }

    @Test
    fun tabsForTheBottomBar() {
        assertEquals(UrlPolicy.Tab.MESSAGES, UrlPolicy.tabFor(UrlPolicy.INBOX, me))
        assertEquals(UrlPolicy.Tab.MESSAGES, UrlPolicy.tabFor("$ig/direct/inbox", null))
        assertEquals(UrlPolicy.Tab.MESSAGES, UrlPolicy.tabFor("$ig/direct/inbox/general/", me))
        assertEquals(UrlPolicy.Tab.MESSAGES, UrlPolicy.tabFor("$ig/direct/requests/", me))
        assertEquals(UrlPolicy.Tab.PROFILE, UrlPolicy.tabFor("$ig/my.name_1/", me))
        assertEquals(UrlPolicy.Tab.SAVED, UrlPolicy.tabFor("$ig/my.name_1/saved/all-posts/", me))
        // Hidden inside a chat, on a post, on login, and on others' pages.
        assertEquals(null, UrlPolicy.tabFor(chat, me))
        assertEquals(null, UrlPolicy.tabFor("$ig/p/C1abcDEF/", me))
        assertEquals(null, UrlPolicy.tabFor("$ig/accounts/login/", me))
        assertEquals(null, UrlPolicy.tabFor("$ig/someone/", me))
        assertEquals(null, UrlPolicy.tabFor("$ig/my.name_1/", null))
    }

    @Test
    fun usernamesAreCleanedAndChecked() {
        assertEquals("my.name_1", UrlPolicy.normalizeUsername("  @My.Name_1 "))
        assertEquals(null, UrlPolicy.normalizeUsername(""))
        assertEquals(null, UrlPolicy.normalizeUsername("has space"))
        assertEquals(null, UrlPolicy.normalizeUsername("../direct"))
        assertEquals(null, UrlPolicy.normalizeUsername("a".repeat(31)))
        // A "username" that is really one of Instagram's own pages must not unlock it.
        assertEquals(null, UrlPolicy.normalizeUsername("explore"))
        assertEquals(null, UrlPolicy.normalizeUsername("Reels"))
        assertEquals(null, UrlPolicy.normalizeUsername("p"))
    }

    @Test
    fun instagramSettingsOpen() {
        for (path in listOf(
            "/accounts/edit/", "/accounts/privacy_and_security/", "/accounts/close_friends/",
            "/accounts/blocked_accounts/", "/accounts/who_can_see_your_content/", "/accounts/notifications/",
            "/accounts/password/change/", "/accounts/settings/?entrypoint=profile",
        )) assertDecision(Decision.ALLOW, "$ig$path")
        assertDecision(Decision.ALLOW, "https://accountscenter.instagram.com/password_and_security/")
        assertDecision(Decision.ALLOW, "https://accountscenter.instagram.com/")
    }

    @Test
    fun theActivityFeedStaysBlocked() {
        assertDecision(Decision.BLOCK, "$ig/accounts/activity/")
        assertDecision(Decision.BLOCK, "$ig/accounts/activity")
        assertDecision(Decision.BLOCK, "$ig/accounts/activity/?followRequests=1")
        assertDecision(Decision.BLOCK, "$ig/your_activity/interactions/likes/")
        // Lookalike hosts are still other websites.
        assertDecision(Decision.EXTERNAL, "https://accountscenter.instagram.com.evil.example/")
    }

    @Test
    fun logoutIsRecognised() {
        assertEquals(true, UrlPolicy.isLogout("$ig/accounts/logout/"))
        assertEquals(true, UrlPolicy.isLogout("$ig/accounts/logout/ajax/"))
        assertEquals(false, UrlPolicy.isLogout("$ig/accounts/logout_other/"))
        assertEquals(false, UrlPolicy.isLogout(UrlPolicy.INBOX))
    }

    @Test
    fun safeReturnPages() {
        assertEquals(true, UrlPolicy.isSafeReturn(chat, me))
        assertEquals(true, UrlPolicy.isSafeReturn("$ig/my.name_1/saved/", me))
        assertEquals(false, UrlPolicy.isSafeReturn("$ig/p/C1abcDEF/", me))
    }
}
