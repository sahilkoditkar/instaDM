package io.github.sahilkoditkar.instadm.insights

import org.json.JSONObject
import java.io.File

/**
 * Insights files for one account, in the app's private storage (deleted
 * with the rest of Insights when you log out). Small JSON files, written
 * only when something changed.
 */
class InsightsStore(dir: File, private val user: String) {
    private val base = File(dir, "insights").apply { mkdirs() }
    private fun file(which: String) = File(base, "$user-$which.json")

    val currentFile get() = file("current")
    val previousFile get() = file("previous")

    var dms: DmHistory = DmHistory.fromJson(read(file("dms")))
        private set
    var posts: PostLog = PostLog.fromJson(read(file("posts")))
        private set
    var timeline: Timeline = Timeline.fromJson(read(file("timeline")))
        private set
    var stories: StoryLog = StoryLog.fromJson(read(file("stories")))
        private set

    fun current(): Snapshot? = Snapshot.fromJson(read(currentFile))
    fun previous(): Snapshot? = Snapshot.fromJson(read(previousFile))

    /** A finished follower check: becomes "current", and the timeline moves on. */
    fun saveCheck(snapshot: Snapshot) {
        val before = current()
        currentFile.takeIf { it.exists() }?.renameTo(previousFile)
        write(currentFile, snapshot.toJson())
        timeline = timeline.update(before, snapshot)
        write(file("timeline"), timeline.toJson())
    }

    /**
     * What the page script read since the last harvest (see
     * instadm-page.js, harvest()). Returns true if anything was saved.
     */
    fun harvest(json: String?): Boolean {
        val o = try { JSONObject(json ?: return false) } catch (_: Exception) { return false }
        var changed = false
        val inbox = o.optJSONArray("inbox")
        if (inbox != null && inbox.length() > 0) {
            val rows = (0 until inbox.length()).mapNotNull { inbox.optJSONObject(it)?.let(InboxRow::fromJson) }
            val next = dms.record(rows)
            if (next != dms) { dms = next; write(file("dms"), dms.toJson()); changed = true }
        }
        var p = posts
        o.optJSONArray("grid")?.let { grid ->
            p = p.mergeGrid((0 until grid.length()).mapNotNull { i ->
                val g = grid.optJSONObject(i) ?: return@mapNotNull null
                val code = g.optString("code").takeIf { PostLog.CODE.matches(it) } ?: return@mapNotNull null
                Triple(code, g.optString("date").takeIf { !g.isNull("date") && PostLog.DATE.matches(it) }, g.optBoolean("reel"))
            })
        }
        o.optJSONObject("post")?.let { post ->
            val code = post.optString("code").takeIf { PostLog.CODE.matches(it) }
            if (code != null) {
                p = p.mergePost(
                    code, post.optBoolean("mine"),
                    likes = if (post.isNull("likes")) null else post.optInt("likes"),
                    comments = if (post.isNull("comments")) null else post.optInt("comments"),
                    date = post.optString("date").takeIf { !post.isNull("date") && PostLog.DATE.matches(it) },
                )
            }
        }
        o.optJSONObject("likers")?.let { l ->
            val code = l.optString("code").takeIf { PostLog.CODE.matches(it) }
            if (code != null) p = p.mergeLikers(code, Snapshot.names(l.optJSONArray("names")))
        }
        if (p != posts) { posts = p; write(file("posts"), posts.toJson()); changed = true }
        o.optJSONObject("story")?.let { st ->
            val next = stories.merge(
                st.optString("id"),
                date = st.optString("date").takeIf { !st.isNull("date") && PostLog.DATE.matches(it) },
                count = if (st.isNull("count")) null else st.optInt("count").takeIf { it >= 0 },
                viewers = Snapshot.names(st.optJSONArray("viewers")),
                now = System.currentTimeMillis(),
            )
            if (next != stories) { stories = next; write(file("stories"), stories.toJson()); changed = true }
        }
        return changed
    }

    private fun read(f: File): String? = try { if (f.exists()) f.readText() else null } catch (_: Exception) { null }
    private fun write(f: File, text: String) {
        try {
            val tmp = File(f.path + ".tmp")
            tmp.writeText(text)
            tmp.renameTo(f)
        } catch (_: Exception) { /* best effort; nothing else depends on it */ }
    }
}
