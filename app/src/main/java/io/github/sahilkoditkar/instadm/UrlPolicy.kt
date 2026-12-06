package io.github.sahilkoditkar.instadm

import java.net.URI

/**
 * Decides what may load in the app. Instagram is allowed only for DMs and
 * the pages needed to log in; everything else on Instagram (feed, Reels,
 * Explore, profiles, posts) is refused. Links to other sites open in the
 * phone's browser instead of inside the app.
 *
 * One exception: something shared with you in a chat (a post, a comment on
 * it, a reel, a story) may open when you tap it IN a chat. Only that one
 * item: from there, every other post or profile is still refused.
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

    /** DMs, plus the pages Instagram needs for logging in and out. */
    private val ALLOWED_PATH_PREFIXES = listOf(
        "/direct/",
        "/accounts/login",
        "/accounts/onetap",
        "/accounts/logout",
        "/accounts/password/reset",
        "/accounts/two_factor",
        "/two_factor",
        "/challenge/",
        "/auth_platform/",
    )

    /**
     * @param from the page the navigation starts from (the one on screen), if
     *   known. Only used to let a shared item open from a DM chat.
     */
    fun decide(url: String?, from: String? = null): Decision {
        if (url.isNullOrBlank()) return Decision.IGNORE
        val uri = try {
            URI(url.trim())
        } catch (_: Exception) {
            return Decision.IGNORE
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return Decision.IGNORE
        val host = uri.host?.lowercase() ?: return Decision.IGNORE

        if (host !in INSTAGRAM_HOSTS) return Decision.EXTERNAL

        val path = uri.rawPath.orEmpty().ifEmpty { "/" }
        if (path == "/") return Decision.TO_INBOX
        val normalized = if (path.endsWith("/")) path else "$path/"
        val allowed = ALLOWED_PATH_PREFIXES.any { prefix ->
            if (prefix.endsWith("/")) normalized.startsWith(prefix) else path.startsWith(prefix)
        }
        if (allowed) return Decision.ALLOW

        // A shared item, opened from a chat (or the same item, e.g. its comments).
        val item = sharedItemKey(path) ?: return Decision.BLOCK
        val fromPath = instagramPath(from) ?: return Decision.BLOCK
        return if (isDirectPath(fromPath) || sharedItemKey(fromPath) == item) Decision.ALLOW else Decision.BLOCK
    }

    /** True for DM pages: where shared items may be opened from. */
    fun isDirect(url: String?): Boolean = instagramPath(url)?.let(::isDirectPath) == true

    private fun isDirectPath(path: String): Boolean = path == "/direct" || path.startsWith("/direct/")

    /** The path of an Instagram https URL, or null for anything else. */
    private fun instagramPath(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = try { URI(url.trim()) } catch (_: Exception) { return null }
        if (uri.scheme?.lowercase() != "https" && uri.scheme?.lowercase() != "http") return null
        if (uri.host?.lowercase() !in INSTAGRAM_HOSTS) return null
        return uri.rawPath.orEmpty().ifEmpty { "/" }
    }

    /**
     * Identifies a single shareable item, so "the same item" can be recognised:
     * /p/<id>/... -> "p/<id>", /reel/<id>/ -> "reel/<id>",
     * /stories/<user>/<id>/ -> "stories/<user>/<id>". Null for anything that
     * isn't one specific item (feeds, the Reels tab, profiles).
     */
    internal fun sharedItemKey(path: String): String? {
        val seg = path.split('/').filter { it.isNotEmpty() }
        if (seg.size < 2) return null
        return when (seg[0]) {
            "p", "reel", "tv" -> "${seg[0]}/${seg[1]}"
            "reels" -> if (seg[1] == "audio") null else "reel/${seg[1]}"
            "stories" -> when {
                seg.size >= 3 && seg[1] == "highlights" -> "stories/highlights/${seg[2]}"
                seg.size >= 3 && seg[2].all(Char::isDigit) -> "stories/${seg[1]}/${seg[2]}"
                else -> null
            }
            else -> null
        }
    }
}
