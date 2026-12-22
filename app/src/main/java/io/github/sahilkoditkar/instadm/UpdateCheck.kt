package io.github.sahilkoditkar.instadm

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The optional update notice: asks GitHub for the newest InstaDM release
 * (published by the Build APK workflow for each push to main) and says
 * whether it's newer than the app on the phone. Off unless you turn it on;
 * the only request the app makes to anywhere but Instagram, and it sends
 * nothing about you.
 */
object UpdateCheck {

    const val LATEST = "https://api.github.com/repos/sahilkoditkar/instaDM/releases/latest"

    data class Update(val versionCode: Long, val title: String, val apkUrl: String, val pageUrl: String)

    /** Downloads must come from this repository's own releases, not just any page on GitHub. */
    private const val RELEASES = "https://github.com/sahilkoditkar/instaDM/releases/"

    /** GitHub's answer is a few KB; anything huge isn't it. */
    private const val MAX_ANSWER = 1_000_000

    private val VERSION = Regex("""versionCode:\s*(\d+)""")

    /** The release in GitHub's [json], if it is newer than [installed]. */
    fun newer(json: String, installed: Long): Update? {
        val o = try { JSONObject(json) } catch (_: Exception) { return null }
        val code = VERSION.find(o.optString("body"))?.groupValues?.get(1)?.toLongOrNull() ?: return null
        if (code <= installed) return null
        val assets = o.optJSONArray("assets") ?: return null
        var apk: String? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            if (a.optString("name").endsWith(".apk")) { apk = a.optString("browser_download_url"); break }
        }
        if (apk.isNullOrEmpty() || !apk.startsWith(RELEASES, ignoreCase = true)) return null
        val page = o.optString("html_url").takeIf { it.startsWith(RELEASES, ignoreCase = true) } ?: apk
        return Update(code, o.optString("name").ifEmpty { o.optString("tag_name") }.take(80), apk, page)
    }

    /** Blocking: call off the main thread. Null when offline or GitHub says no. */
    fun fetch(): String? = try {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 10_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "InstaDM")
        try {
            if (c.responseCode == 200) c.inputStream.bufferedReader().use(::readCapped) else null
        } finally {
            c.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    internal fun readCapped(r: java.io.Reader): String? {
        val out = StringBuilder()
        val buf = CharArray(8_192)
        while (true) {
            val n = r.read(buf)
            if (n < 0) return out.toString()
            out.append(buf, 0, n)
            if (out.length > MAX_ANSWER) return null
        }
    }
}
