package io.github.sahilkoditkar.instadm

import java.net.URI

/**
 * Decides what may load in the app. Instagram is allowed only for DMs and
 * the pages needed to log in; everything else on Instagram (feed, Reels,
 * Explore, profiles, posts) is refused. Links to other sites open in the
 * phone's browser instead of inside the app.
 *
 * Exceptions:
 * - Your own profile and its tabs (Saved, Reels, Tagged, followers and
 *   following lists), once the app knows your username. Everyone else's
 *   profile stays blocked.
 * - Instagram's settings (/accounts/..., except the Activity feed) and
 *   Accounts Center (password, security, personal details).
 * - Something shared with you in a chat (a post, a comment on it, a reel, a
 *   story), or a post on your own profile/Saved, opens when you tap it
 *   there. Only that one item: from it, every other post or profile is
 *   still refused.
 *
 * Pure Kotlin (java.net.URI, no Android types) so it is unit-tested.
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
        "/two_factor",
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

    /** Pages it's safe to return to after a refusal: chats, your profile and its tabs. */
    fun isSafeReturn(url: String?, username: String?): Boolean {
        val path = instagramPath(url) ?: return false
        return isDirectPath(path) || isOwnPath(path, username)
    }

    private fun segments(path: String) = path.split('/').filter { it.isNotEmpty() }

    /**
     * @param from the page the navigation starts from (the one on screen), if
     *   known. Only used to let a single item open from a chat or your own pages.
     * @param username your Instagram username, if set: allows your own
     *   profile and Saved.
     */
    fun decide(url: String?, from: String? = null, username: String? = null): Decision {
        if (url.isNullOrBlank()) return Decision.IGNORE
        val uri = try {
            URI(url.trim())
        } catch (_: Exception) {
            return Decision.IGNORE
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return Decision.IGNORE
        val host = uri.host?.lowercase() ?: return Decision.IGNORE

        if (host == ACCOUNTS_CENTER) return Decision.ALLOW
        if (host !in INSTAGRAM_HOSTS) return Decision.EXTERNAL

        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        if (path == "/") return Decision.TO_INBOX
        val normalized = if (path.endsWith("/")) path else "$path/"
        val allowed = ALLOWED_PATH_PREFIXES.any { prefix ->
            if (prefix.endsWith("/")) normalized.startsWith(prefix) else path.startsWith(prefix)
        } && BLOCKED_ACCOUNTS_PAGES.none { normalized.startsWith("$it/") }
        if (allowed || isOwnPath(path, username)) return Decision.ALLOW

        // A single item, opened from a chat or your own pages (or the same
        // item again, e.g. its comments).
        val item = sharedItemKey(path) ?: return Decision.BLOCK
        val fromPath = instagramPath(from) ?: return Decision.BLOCK
        val fromOk = isDirectPath(fromPath) || isOwnPath(fromPath, username) || sharedItemKey(fromPath) == item
        return if (fromOk) Decision.ALLOW else Decision.BLOCK
    }

    /** The log-out page: the app forgets your username there. */
    fun isLogout(url: String?): Boolean =
        instagramPath(url)?.let { it == "/accounts/logout" || it.startsWith("/accounts/logout/") } == true

    const val SETTINGS = "https://www.instagram.com/accounts/edit/"

    /** True for DM pages: where shared items may be opened from. */
    fun isDirect(url: String?): Boolean = instagramPath(url)?.let(::isDirectPath) == true

    private fun isDirectPath(path: String): Boolean = path == "/direct" || path.startsWith("/direct/")

    /** A page on Instagram's own site (where the page script runs). */
    fun isInstagram(url: String?): Boolean = instagramPath(url) != null

    /** The path of an Instagram https URL, or null for anything else. */
    private fun instagramPath(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = try { URI(url.trim()) } catch (_: Exception) { return null }
        if (uri.scheme?.lowercase() != "https" && uri.scheme?.lowercase() != "http") return null
        if (uri.host?.lowercase() !in INSTAGRAM_HOSTS) return null
        return uri.rawPath.orEmpty().ifEmpty { "/" }
    }

    private val STORY_USER = Regex("[A-Za-z0-9._]{1,30}")

    /** A story page (someone's stories or a highlight). */
    /** A single shared post, reel or story page (one that has its own address). */
    fun isSharedItem(url: String?): Boolean = instagramPath(url)?.let { sharedItemKey(it) } != null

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
