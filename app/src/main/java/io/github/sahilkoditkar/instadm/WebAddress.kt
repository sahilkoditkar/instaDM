package io.github.sahilkoditkar.instadm

/**
 * A web address, split the way a browser splits it.
 *
 * java.net.URI refuses addresses that browsers open every day: a "|" or "{"
 * in the query, an underscore or an accent in the host name. A refused
 * address used to look like "not a link", so tapping it did nothing. This
 * follows the browser's own rules (WHATWG URL) closely enough to decide
 * where a link goes; the original text is what gets opened.
 */
data class WebAddress(val scheme: String, val userInfo: String?, val host: String, val path: String, val query: String?) {

    companion object {
        private val SCHEME = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
        private val IGNORED = Regex("[\\t\\n\\r]")

        /** The parts of an http(s) address, or null for anything else. */
        fun parse(url: String?): WebAddress? {
            val text = url?.trim()?.replace(IGNORED, "") ?: return null
            val scheme = SCHEME.find(text)?.groupValues?.get(1)?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            val rest = text.substring(scheme.length + 1)
            // Browsers read "\" as "/" before the query, so "https://a.com\@b.com" is a.com.
            val cut = rest.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) rest.length else it }
            val front = rest.substring(0, cut).replace('\\', '/').trimStart('/')
            val slash = front.indexOf('/').let { if (it < 0) front.length else it }
            val authority = front.substring(0, slash)
            val at = authority.lastIndexOf('@')
            val hostPort = authority.substring(at + 1)
            val host = (if (hostPort.startsWith("[")) hostPort.substringBefore(']') + "]" else hostPort.substringBefore(':')).lowercase()
            if (host.isEmpty() || host.any { it.isWhitespace() || it in "<>%^|" }) return null
            val query = if (cut < rest.length && rest[cut] == '?') rest.substring(cut + 1).substringBefore('#') else null
            return WebAddress(scheme, if (at >= 0) authority.substring(0, at) else null, host, resolveDots(front.substring(slash)), query)
        }

        /** "/direct/../explore/" is "/explore/": browsers resolve it before loading. */
        private fun resolveDots(path: String): String {
            if (path.isEmpty()) return "/"
            val out = ArrayList<String>()
            val parts = path.split('/').drop(1)
            parts.forEachIndexed { i, raw ->
                val last = i == parts.lastIndex
                when (raw.lowercase().replace("%2e", ".")) {
                    "." -> if (last) out += ""
                    ".." -> { if (out.isNotEmpty()) out.removeAt(out.lastIndex); if (last) out += "" }
                    else -> out += raw
                }
            }
            return "/" + out.joinToString("/")
        }
    }
}
