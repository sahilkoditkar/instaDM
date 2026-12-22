package io.github.sahilkoditkar.instadm

/**
 * Decides what may load in the app. Instagram is allowed only for DMs and
 * the pages needed to log in; everything else on Instagram (feed, Reels,
 * Explore, profiles, posts) is refused. Links to other sites open in the
 * phone's browser instead of inside the app.
 *
 * Exceptions:
 * - Your own profile and its tabs (Saved, Reels, Tagged, followers and
 *   following lists), once the app knows your username.
 * - One hop to someone else's profile: from a chat, or from your own
 *   followers or following list. Just their main page; from it, their posts
 *   and stories open one at a time, but not their Reels tab, their lists or
 *   any other profile (no chains).
 * - Instagram's settings (/accounts/..., except the Activity feed) and
 *   Accounts Center (password, security, personal details).
 * - Something shared with you in a chat (a post, a comment on it, a reel, a
 *   story), or a post on your own profile/Saved, opens when you tap it
 *   there. Only that one item: from it, every other post or profile is
 *   still refused.
 *
 * Pure Kotlin (see [WebAddress], no Android types) so it is unit-tested.
 */
object UrlPolicy {

    const val INBOX = "https://www.instagram.com/direct/inbox/"

    enum class Decision {
        /** Load it in the app. */
        ALLOW,

        /** Instagram's home page (where login lands): show the inbox instead. */
        TO_INBOX,

        /** Instagram page outside DMs: refuse and tell the user. */
        BLOCK,

        /** Another website: open it in the phone's browser. */
        EXTERNAL,

        /** Not a web link (intent:, javascript:, ...): ignore it. */
        IGNORE,
    }

    private val INSTAGRAM_HOSTS = setOf("instagram.com", "www.instagram.com", "m.instagram.com")

    /** Meta's account settings (password, security, personal details): no feeds there. */
    private const val ACCOUNTS_CENTER = "accountscenter.instagram.com"

    /**
     * DMs, logging in and out, and Instagram's settings. Everything under
     * /accounts/ is settings or login (edit profile, privacy, blocked,
     * close friends, notifications...), except the pages below.
     */
    private val ALLOWED_PATH_PREFIXES = listOf(
        "/direct/",
        "/accounts/",
        "/two_factor/",
        "/two_factor_authentication/",
        "/challenge/",
        "/auth_platform/",
    )

    /** Under /accounts/ but a feed of other people's posts: stays blocked. */
    private val BLOCKED_ACCOUNTS_PAGES = listOf("/accounts/activity")

    /** Instagram usernames: letters, digits, dots and underscores, up to 30. */
    private val USERNAME = Regex("^[A-Za-z0-9._]{1,30}$")

    /** Instagram's own top-level pages: never accepted as "your username". */
    private val RESERVED = setOf(
        "direct", "explore", "reels", "reel", "p", "tv", "stories", "accounts", "challenge",
        "two_factor", "auth_platform", "about", "legal", "developer", "web", "api", "emails",
        "session", "oauth", "privacy", "help", "graphql", "ajax", "static", "data",
        "notifications", "nametag", "directory", "lite", "create", "popular", "topics",
        "archive", "your_activity", "qr", "download", "ar", "audio", "locations", "threads",
    )

    /** Cleans what someone typed ("@Name ") into a username, or null if it isn't one. */
    fun normalizeUsername(input: String?): String? {
        val u = input?.trim()?.removePrefix("@")?.trim()?.lowercase() ?: return null
        return if (USERNAME.matches(u) && u !in RESERVED) u else null
    }

    fun profileUrl(username: String) = "https://www.instagram.com/$username/"

    /**
     * Parts of your own profile that open: the tabs on it and the lists of
     * who you follow. Anything they link to (another profile, a feed) is
     * still checked on its own and stays blocked; a single post or reel
     * opens one at a time (see [decide]).
     */
    private val OWN_SUBPAGES = setOf("saved", "reels", "tagged", "followers", "following")

    /**
     * The app's bottom-bar tabs. Insights is a native screen, not a page, so
     * [tabFor] never returns it.
     */
    enum class Tab { MESSAGES, INSIGHTS, PROFILE }

    /**
     * Which bottom-bar tab a page belongs to, or null where the bar should be
     * hidden (inside a chat, on a post, on login pages).
     */
    fun tabFor(url: String?, username: String?): Tab? {
        val path = instagramPath(url) ?: return null
        val seg = segments(path)
        // The chat list and its tabs (Primary, General, Requests); not a chat itself.
        if (seg.size >= 2 && seg[0] == "direct" && (seg[1] == "inbox" || seg[1] == "requests")) return Tab.MESSAGES
        return if (isOwnPath(path, username)) Tab.PROFILE else null
    }

    /** True on your profile's main page itself (not Saved or another tab on it). */
    fun isProfileHome(url: String?, username: String?): Boolean {
        val seg = segments(instagramPath(url) ?: return false)
        return username != null && seg.size == 1 && seg[0].equals(username, ignoreCase = true)
    }

    /** Your own profile, or Saved and the other parts of it in [OWN_SUBPAGES]. */
    private fun isOwnPath(path: String, username: String?): Boolean {
        if (username == null) return false
        val seg = segments(path)
        if (seg.isEmpty() || !seg[0].equals(username, ignoreCase = true)) return false
        return seg.size == 1 || seg[1] in OWN_SUBPAGES
    }

    /** Pages it's safe to return to after a refusal: chats, your profile and its tabs, the open profile. */
    fun isSafeReturn(url: String?, username: String?, hop: String? = null): Boolean {
        val path = instagramPath(url) ?: return false
        return isDirectPath(path) || isOwnPath(path, username) || (hop != null && profileUserOf(path) == hop)
    }

    /** The username of a profile's main page (/<user>/), or null for anything else. */
    fun profileUser(url: String?): String? = instagramPath(url)?.let(::profileUserOf)

    private fun profileUserOf(path: String): String? =
        segments(path).singleOrNull()?.let(::normalizeUsername)

    /** Your own followers or following list: one of the places a profile may open from. */
    private fun isOwnList(path: String, username: String?): Boolean {
        val seg = segments(path)
        return username != null && seg.size == 2 && seg[0].equals(username, ignoreCase = true) &&
            (seg[1] == "followers" || seg[1] == "following")
    }

    private fun segments(path: String) = path.split('/').filter { it.isNotEmpty() }

    /**
     * @param from the page the navigation starts from (the one on screen), if
     *   known. Only used to let a single item open from a chat or your own pages.
     * @param username your Instagram username, if set: allows your own
     *   profile and Saved.
     * @param hop the someone-else's profile you opened one hop to (from a
     *   chat or your lists), if any: it may be returned to, and its posts and
     *   stories open from it.
     */
    fun decide(url: String?, from: String? = null, username: String? = null, hop: String? = null): Decision {
        val address = WebAddress.parse(url) ?: return Decision.IGNORE
        if (address.host == ACCOUNTS_CENTER) return Decision.ALLOW
        if (address.host !in INSTAGRAM_HOSTS) return Decision.EXTERNAL

        val path = address.path
        if (path == "/") return Decision.TO_INBOX
        // A log-out link someone sent you: tapping it in a chat must not log
        // you out (or, with it, delete your Insights). Settings still can.
        if (isLogoutPath(path) && instagramPath(from)?.let(::isDirectPath) == true) return Decision.BLOCK
        val normalized = if (path.endsWith("/")) path else "$path/"
        val allowed = ALLOWED_PATH_PREFIXES.any { normalized.startsWith(it) } &&
            BLOCKED_ACCOUNTS_PAGES.none { normalized.startsWith("$it/") }
        if (allowed || isOwnPath(path, username)) return Decision.ALLOW

        // Someone's profile, one hop from a chat or your followers/following
        // list (or the profile already open, e.g. coming back to it).
        val person = profileUserOf(path)
        if (person != null) {
            if (person == hop) return Decision.ALLOW
            val fromPath = instagramPath(from) ?: return Decision.BLOCK
            val ok = isDirectPath(fromPath) || isOwnList(fromPath, username) || profileUserOf(fromPath) == person
            return if (ok) Decision.ALLOW else Decision.BLOCK
        }

        // A single item, opened from a chat, your own pages or the profile
        // you opened (or the same item again, e.g. its comments).
        val item = sharedItemKey(path) ?: return Decision.BLOCK
        val fromPath = instagramPath(from) ?: return Decision.BLOCK
        val fromOk = isDirectPath(fromPath) || isOwnPath(fromPath, username) || sharedItemKey(fromPath) == item ||
            (hop != null && profileUserOf(fromPath) == hop)
        return if (fromOk) Decision.ALLOW else Decision.BLOCK
    }

    /** The log-out page. You're only logged out once [isLogin] follows it. */
    fun isLogout(url: String?): Boolean = instagramPath(url)?.let(::isLogoutPath) == true

    private fun isLogoutPath(path: String) = path == "/accounts/logout" || path.startsWith("/accounts/logout/")

    /** The log-in page, shown when nobody is logged in. */
    fun isLogin(url: String?): Boolean =
        instagramPath(url)?.let { it == "/accounts/login" || it.startsWith("/accounts/login/") } == true

    /** The same Instagram page over https, if [url] is plain http; else null. */
    fun httpsVersion(url: String?): String? {
        val a = WebAddress.parse(url) ?: return null
        if (a.scheme != "http" || (a.host !in INSTAGRAM_HOSTS && a.host != ACCOUNTS_CENTER)) return null
        return "https://${a.host}${a.path}" + (a.query?.let { "?$it" } ?: "")
    }

    /** The same page, whatever comes after its path. */
    fun isSamePage(a: String?, b: String?): Boolean =
        instagramPath(a)?.trimEnd('/').let { it != null && it == instagramPath(b)?.trimEnd('/') }

    /** What kind of page was refused, for the message shown and the focus count. */
    enum class Detour { REELS, EXPLORE, FEED, STORIES, PROFILE, POST, LOGOUT, OTHER }

    fun detour(url: String?): Detour {
        val path = instagramPath(url) ?: return Detour.OTHER
        val seg = segments(path)
        return when {
            seg.isEmpty() -> Detour.FEED
            isLogoutPath(path) -> Detour.LOGOUT
            seg[0] == "explore" -> Detour.EXPLORE
            seg[0] == "reels" || seg[0] == "reel" || seg.getOrNull(1) in setOf("reel", "reels") -> Detour.REELS
            seg[0] == "stories" -> Detour.STORIES
            sharedItemKey(path) != null -> Detour.POST
            normalizeUsername(seg[0]) != null -> Detour.PROFILE
            else -> Detour.OTHER
        }
    }

    const val SETTINGS = "https://www.instagram.com/accounts/edit/"

    /** True for DM pages: where shared items may be opened from. */
    fun isDirect(url: String?): Boolean = instagramPath(url)?.let(::isDirectPath) == true

    private fun isDirectPath(path: String): Boolean = path == "/direct" || path.startsWith("/direct/")

    /** A page on Instagram's own site (where the page script runs). */
    fun isInstagram(url: String?): Boolean = instagramPath(url) != null

    /** The path of an Instagram https URL, or null for anything else. */
    private fun instagramPath(url: String?): String? {
        val a = WebAddress.parse(url) ?: return null
        return if (a.host in INSTAGRAM_HOSTS) a.path else null
    }

    private val STORY_USER = Regex("[A-Za-z0-9._]{1,30}")

    /** A single shared post, reel or story page (one that has its own address). */
    fun isSharedItem(url: String?): Boolean = instagramPath(url)?.let { sharedItemKey(it) } != null

    /** A story page (someone's stories or a highlight). */
    fun isStory(url: String?): Boolean = instagramPath(url)?.let { sharedItemKey(it)?.startsWith("stories/") } == true

    /** Item types whose second segment is the item's code: /p/<code>/, /reel/<code>/, ... */
    private val POST_TYPES = setOf("p", "reel", "tv")

    /**
     * Identifies a single shareable item, so "the same item" can be recognised.
     * A post or reel is the same item whichever address shows it:
     * /p/<code>/, /reel/<code>/, /reels/<code>/, /tv/<code>/ and the newer
     * /<owner>/p/<code>/ and /<owner>/reel/<code>/ (how Instagram links posts
     * on profile and Saved grids) all give "post/<code>".
     * All of one person's current stories are one item: /stories/<user>/ and
     * /stories/<user>/<id>/ -> "stories/<user>", so you can tap through
     * everything they posted, but not on into the next person's (the
     * endless "everyone's stories" loop). A highlight is its own item.
     * Null for anything that
     * isn't one specific item (feeds, the Reels tab, profiles, a profile's
     * Reels tab).
     */
    internal fun sharedItemKey(path: String): String? {
        var seg = path.split('/').filter { it.isNotEmpty() }
        // /<owner>/p/<code>/...: drop the owner. Only a real username, never
        // one of Instagram's own pages (so /explore/p/... is not an item).
        if (seg.size >= 3 && seg[1] in POST_TYPES && normalizeUsername(seg[0]) != null) seg = seg.drop(1)
        if (seg.size < 2) return null
        return when (seg[0]) {
            in POST_TYPES -> "post/${seg[1]}"
            "reels" -> if (seg[1] == "audio") null else "post/${seg[1]}"
            "stories" -> when {
                seg.size >= 3 && seg[1] == "highlights" -> "stories/highlights/${seg[2]}"
                seg[1] == "highlights" -> null
                STORY_USER.matches(seg[1]) && (seg.size == 2 || seg[2].all(Char::isDigit)) ->
                    "stories/${seg[1].lowercase()}"
                else -> null
            }
            else -> null
        }
    }
}
