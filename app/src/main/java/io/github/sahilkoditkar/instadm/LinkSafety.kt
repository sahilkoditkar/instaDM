package io.github.sahilkoditkar.instadm

import java.net.URLDecoder

/**
 * Looks at a link someone sent you before your browser opens it:
 * - undoes Instagram's redirect (l.instagram.com/?u=...), so the browser goes
 *   straight there and Instagram isn't told;
 * - removes tracking codes (fbclid, igsh, utm_...);
 * - spots addresses made to fool you, which the app then asks about first.
 *
 * Works only from the address itself: nothing is looked up online.
 */
object LinkSafety {

    enum class Warning {
        /** "https://instagram.com@evil.com": the real site is after the @. */
        HIDDEN_HOST,

        /** Letters from other alphabets that can look like ordinary ones. */
        LOOKALIKE_LETTERS,

        /** Uses Instagram's or Facebook's name but isn't theirs. */
        PRETENDS_INSTAGRAM,

        /** A bare number address instead of a name. */
        IP_ADDRESS,

        /** A short link: where it ends up isn't visible. */
        SHORTENED,
    }

    data class Link(val url: String, val host: String, val warnings: Set<Warning>)

    private val WRAPPERS = setOf("l.instagram.com", "l.facebook.com", "lm.facebook.com")
    private val TRACKERS = setOf("fbclid", "igshid", "igsh", "gclid", "mc_eid", "mc_cid")
    private val OFFICIAL = setOf(
        "instagram.com", "facebook.com", "meta.com", "threads.net", "threads.com", "fb.com", "fb.me", "ig.me",
        "instagr.am", "messenger.com", "whatsapp.com", "cdninstagram.com", "fbsbx.com",
    )
    private val SHORTENERS = setOf(
        "bit.ly", "tinyurl.com", "t.ly", "is.gd", "cutt.ly", "rebrand.ly", "shorturl.at", "rb.gy", "ow.ly", "goo.gl",
    )
    private val IPV4 = Regex("""\d{1,10}(\.\d{1,3}){0,3}""")
    private val FAKE_NAME = Regex("""instagr|lnstagram|1nstagram|instaqram|facebo+k|faceb00k""")

    fun inspect(url: String): Link? {
        val direct = unwrap(url)
        val a = WebAddress.parse(direct) ?: return null
        val warnings = buildSet {
            if (a.userInfo != null) add(Warning.HIDDEN_HOST)
            if (a.host.split('.').any { it.startsWith("xn--") } || a.host.any { it.code > 127 }) add(Warning.LOOKALIKE_LETTERS)
            if (IPV4.matches(a.host) || a.host.startsWith("[")) add(Warning.IP_ADDRESS)
            if (!isUnder(a.host, OFFICIAL) && FAKE_NAME.containsMatchIn(a.host)) add(Warning.PRETENDS_INSTAGRAM)
            if (a.host.removePrefix("www.") in SHORTENERS) add(Warning.SHORTENED)
        }
        return Link(withoutTrackers(direct), a.host, warnings)
    }

    private fun isUnder(host: String, domains: Set<String>) = domains.any { host == it || host.endsWith(".$it") }

    /** Where Instagram's redirect link leads, or [url] itself. */
    internal fun unwrap(url: String): String {
        val a = WebAddress.parse(url) ?: return url
        if (a.host !in WRAPPERS) return url
        val target = a.query?.split('&')?.firstOrNull { it.startsWith("u=") }?.substring(2) ?: return url
        val decoded = try { URLDecoder.decode(target, "UTF-8") } catch (_: Exception) { return url }
        return if (WebAddress.parse(decoded) != null) decoded else url
    }

    internal fun withoutTrackers(url: String): String {
        val q = url.indexOf('?')
        val hash = url.indexOf('#').let { if (it < 0) url.length else it }
        if (q < 0 || q > hash) return url
        val params = url.substring(q + 1, hash).split('&')
        val kept = params.filterNot { p ->
            val name = p.substringBefore('=').lowercase()
            name in TRACKERS || name.startsWith("utm_")
        }
        if (kept.size == params.size) return url // leave everything else byte for byte
        return url.substring(0, q) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + url.substring(hash)
    }
}
