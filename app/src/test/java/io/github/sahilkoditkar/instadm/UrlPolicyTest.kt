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
        // "More posts" under it, the author's profile, the next person's story, the Reels tab.
        assertFrom(Decision.BLOCK, "https://www.instagram.com/p/OTHER123/", post)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/someone/", post)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/reel/OTHER123/", post)
        val story = "https://www.instagram.com/stories/someone/3500000000000000000/"
        assertFrom(Decision.BLOCK, "https://www.instagram.com/stories/other/3500000000000000002/", story)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/stories/other/", story)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/someone/", story)
    }

    @Test
    fun allOfOnePersonsStoriesOpenButNotTheNextPersons() {
        val chat = "https://www.instagram.com/direct/t/1234567890/"
        val list = "https://www.instagram.com/my.name_1/following/"
        val a1 = "https://www.instagram.com/stories/Some.One/3500000000000000000/"
        val a2 = "https://www.instagram.com/stories/some.one/3500000000000000001/"
        // From a chat, or your own followers/following list (also after searching it).
        assertEquals(Decision.ALLOW, UrlPolicy.decide("https://www.instagram.com/stories/some.one/", chat, null))
        assertEquals(Decision.ALLOW, UrlPolicy.decide(a1, chat, null))
        assertEquals(Decision.ALLOW, UrlPolicy.decide(a1, list, "my.name_1"))
        // Their next story: same person.
        assertEquals(Decision.ALLOW, UrlPolicy.decide(a2, a1, null))
        // Then Instagram moves on to someone else: that's the loop.
        assertEquals(Decision.BLOCK, UrlPolicy.decide("https://www.instagram.com/stories/next.person/3500000000000000002/", a2, null))
        // Not from anywhere else, and never the stories tray or a stranger's from a post.
        assertEquals(Decision.BLOCK, UrlPolicy.decide(a1, null, null))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("https://www.instagram.com/stories/", chat, null))
        assertEquals(Decision.BLOCK, UrlPolicy.decide(a1, "https://www.instagram.com/p/C1abcDEF/", null))
        // Highlights stay one at a time.
        val h = "https://www.instagram.com/stories/highlights/17800000000000000/"
        assertEquals(Decision.ALLOW, UrlPolicy.decide(h, chat, null))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("https://www.instagram.com/stories/highlights/17800000000000001/", h, null))
        assertEquals(true, UrlPolicy.isStory(a1))
        assertEquals(false, UrlPolicy.isStory(chat))
    }

    @Test
    fun feedsStayBlockedEvenFromAChat() {
        assertFrom(Decision.BLOCK, "https://www.instagram.com/reels/", chat)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/reels/audio/123/", chat)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/explore/", chat)
        // A profile's main page opens one hop from a chat (see oneHopProfilesFromChatsAndYourListsOnly);
        // its Reels tab doesn't.
        assertFrom(Decision.ALLOW, "https://www.instagram.com/someone/", chat)
        assertFrom(Decision.BLOCK, "https://www.instagram.com/someone/reels/", chat)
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
        // The other tabs on your own profile open too; others' stay blocked.
        for (sub in listOf("reels", "tagged", "followers", "following")) {
            assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/my.name_1/$sub/", null, me))
            assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/someone/$sub/", null, me))
        }
        // Anything else under your name is not part of your profile.
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/my.name_1/feed/", null, me))
    }

    private val saved = "$ig/my.name_1/saved/all-posts/"

    @Test
    fun savedReelsOpenWhicheverAddressInstagramUses() {
        // Saved and profile grids link items with the owner's name in front.
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/someone/reel/C1abcDEF/", saved, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/someone/p/C1abcDEF/", saved, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/reels/C1abcDEF/", saved, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/my.name_1/reel/C1abcDEF/", "$ig/my.name_1/reels/", me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/my.name_1/p/C1abcDEF/", "$ig/my.name_1/", me))
        // Instagram switching the same reel to another address, or its comments.
        val reel = "$ig/someone/reel/C1abcDEF/"
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/reel/C1abcDEF/", reel, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/reels/C1abcDEF/", reel, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/p/C1abcDEF/comments/", reel, me))
        // The same addresses from a chat.
        assertFrom(Decision.ALLOW, "$ig/someone/reel/C1abcDEF/", chat)
    }

    @Test
    fun swipingFromASavedReelToAnotherIsBlocked() {
        val reel = "$ig/someone/reel/C1abcDEF/"
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/reels/NEXT1234/", reel, me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/other/reel/NEXT1234/", reel, me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/reels/NEXT1234/", "$ig/reels/C1abcDEF/", me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/someone/", reel, me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/reels/", reel, me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/explore/", reel, me))
    }

    @Test
    fun ownerStyleAddressesStayBlockedOutsideYourPages() {
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/someone/reel/C1abcDEF/", null, me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/someone/reel/C1abcDEF/", "$ig/explore/", me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/someone/reel/C1abcDEF/", "$ig/someone/", me))
        // Instagram's own pages are never taken for an owner's name.
        assertEquals(null, UrlPolicy.sharedItemKey("/explore/p/C1abcDEF/"))
        assertEquals(null, UrlPolicy.sharedItemKey("/someone/reels/"))
        assertEquals(null, UrlPolicy.sharedItemKey("/someone/reel/"))
        assertEquals(UrlPolicy.sharedItemKey("/reel/X1/"), UrlPolicy.sharedItemKey("/someone/p/X1/"))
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
        // Saved and the other tabs on your profile belong to Profile.
        assertEquals(UrlPolicy.Tab.PROFILE, UrlPolicy.tabFor("$ig/my.name_1/saved/all-posts/", me))
        assertEquals(UrlPolicy.Tab.PROFILE, UrlPolicy.tabFor("$ig/my.name_1/reels/", me))
        assertEquals(true, UrlPolicy.isProfileHome("$ig/my.name_1/", me))
        assertEquals(false, UrlPolicy.isProfileHome("$ig/my.name_1/saved/", me))
        assertEquals(false, UrlPolicy.isProfileHome("$ig/my.name_1/", null))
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

    @Test
    fun sharedItemPagesAreRecognised() {
        val ig = "https://www.instagram.com"
        assertEquals(true, UrlPolicy.isSharedItem("$ig/reel/C1abcDEF/"))
        assertEquals(true, UrlPolicy.isSharedItem("$ig/someone/p/C1abcDEF/"))
        assertEquals(true, UrlPolicy.isSharedItem("$ig/stories/someone/123/"))
        assertEquals(false, UrlPolicy.isSharedItem("$ig/direct/t/123/"))
        assertEquals(false, UrlPolicy.isSharedItem(UrlPolicy.INBOX))
        assertEquals(false, UrlPolicy.isSharedItem(null))
    }

    @Test
    fun oneHopProfilesFromChatsAndYourListsOnly() {
        val ig = "https://www.instagram.com"
        val me = "my.name_1"
        val chat = "$ig/direct/t/123/"
        val alex = "$ig/alex/"
        // From a chat, or your own followers / following list.
        assertEquals(Decision.ALLOW, UrlPolicy.decide(alex, chat, me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide(alex, "$ig/$me/followers/", me))
        assertEquals(Decision.ALLOW, UrlPolicy.decide(alex, "$ig/$me/following/", me))
        // Not from anywhere else: your profile, a post, another profile, nowhere.
        assertEquals(Decision.BLOCK, UrlPolicy.decide(alex, "$ig/$me/", me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide(alex, "$ig/p/C1abcDEF/", me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide(alex, "$ig/sam/", me, hop = "sam"))
        assertEquals(Decision.BLOCK, UrlPolicy.decide(alex, null, me))
        // Someone else's lists stay blocked.
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/alex/followers/", chat, me))
        // Instagram's own pages are never "a profile".
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/explore/", chat, me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/reels/", chat, me))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/popular/", chat, me))
    }

    @Test
    fun onTheOpenedProfilePostsAndStoriesOpenOneAtATime() {
        val ig = "https://www.instagram.com"
        val me = "my.name_1"
        val alex = "$ig/alex/"
        val post = "$ig/alex/p/C1abcDEF/"
        // Its posts, its story ring, a highlight.
        assertEquals(Decision.ALLOW, UrlPolicy.decide(post, alex, me, hop = "alex"))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/stories/alex/", alex, me, hop = "alex"))
        assertEquals(Decision.ALLOW, UrlPolicy.decide("$ig/stories/highlights/17900/", alex, me, hop = "alex"))
        // Back to the profile from its post.
        assertEquals(Decision.ALLOW, UrlPolicy.decide(alex, post, me, hop = "alex"))
        // From the post, nothing else: no next post, no other profile.
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/p/Z9zzzZZZ/", post, me, hop = "alex"))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/sam/", post, me, hop = "alex"))
        // From the profile: not its Reels tab, its lists, or other profiles.
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/alex/reels/", alex, me, hop = "alex"))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/alex/following/", alex, me, hop = "alex"))
        assertEquals(Decision.BLOCK, UrlPolicy.decide("$ig/sam/", alex, me, hop = "alex"))
        // Without the open profile, its posts don't open from a profile page.
        assertEquals(Decision.BLOCK, UrlPolicy.decide(post, alex, me))
        // The open profile is a safe place to come back to.
        assertEquals(true, UrlPolicy.isSafeReturn(alex, me, hop = "alex"))
        assertEquals(false, UrlPolicy.isSafeReturn(alex, me))
        assertEquals("alex", UrlPolicy.profileUser(alex))
        assertEquals(null, UrlPolicy.profileUser("$ig/alex/reels/"))
    }
}
