package io.github.sahilkoditkar.instadm.insights

import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executor

/**
 * Insights files for one account, in the app's private storage (deleted
 * with the rest of Insights when you log out). Small JSON files, written
 * only when something changed, by [io] so the screen never waits for them.
 * What's in memory is always the newest.
 */
class InsightsStore(dir: File, val user: String, private val io: Executor = Executor { it.run() }) {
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
    private var current: Snapshot? = Snapshot.fromJson(read(currentFile))
    private var previous: Snapshot? = Snapshot.fromJson(read(previousFile))

    /** The last check, and the last one before it that read all your followers. */
    fun current(): Snapshot? = current
    fun previous(): Snapshot? = previous

    /**
     * A finished follower check: becomes "current", and the timeline moves on.
     * It's compared with the last *complete* check, so a check you ended early
     * can't make the app miss who left around it.
     */
    fun saveCheck(snapshot: Snapshot) {
        val before = listOfNotNull(current, previous).firstOrNull { it.followersComplete } ?: current
        previous = before
        current = snapshot
        timeline = timeline.update(before, snapshot)
        before?.let { write(previousFile, it::toJson) }
        write(currentFile, snapshot::toJson)
        write(file("timeline"), timeline::toJson)
    }

    /**
     * What the page script read since the last harvest (see
     * instadm-page.js, harvest()). Returns true if anything was saved.
     */
    fun harvest(o: JSONObject): Boolean {
        var changed = false
        val inbox = o.optJSONArray("inbox")
        if (inbox != null && inbox.length() > 0) {
            val rows = (0 until inbox.length()).mapNotNull { inbox.optJSONObject(it)?.let(InboxRow::fromJson) }
            val next = dms.record(rows)
            if (next != dms) { dms = next; write(file("dms"), next::toJson); changed = true }
        }
        var p = posts
        o.optJSONArray("grid")?.let { grid ->
            p = p.mergeGrid((0 until grid.length()).mapNotNull { i ->
                val g = grid.optJSONObject(i) ?: return@mapNotNull null
                val code = g.optString("code").takeIf { PostLog.CODE.matches(it) } ?: return@mapNotNull null
                Triple(code, g.optString("date").takeIf { !g.isNull("date") && PostLog.isDate(it) }, g.optBoolean("reel"))
            })
        }
        o.optJSONObject("post")?.let { post ->
            val code = post.optString("code").takeIf { PostLog.CODE.matches(it) }
            if (code != null) {
                p = p.mergePost(
                    code, post.optBoolean("mine"),
                    likes = if (post.isNull("likes")) null else post.optInt("likes"),
                    comments = if (post.isNull("comments")) null else post.optInt("comments"),
                    date = post.optString("date").takeIf { !post.isNull("date") && PostLog.isDate(it) },
                )
            }
        }
        o.optJSONObject("likers")?.let { l ->
            val code = l.optString("code").takeIf { PostLog.CODE.matches(it) }
            if (code != null) p = p.mergeLikers(code, Snapshot.names(l.optJSONArray("names")))
        }
        if (p != posts) { posts = p; write(file("posts"), p::toJson); changed = true }
        o.optJSONObject("story")?.let { st ->
            val next = stories.merge(
                st.optString("id"),
                date = st.optString("date").takeIf { !st.isNull("date") && PostLog.isDate(it) },
                count = if (st.isNull("count")) null else st.optInt("count").takeIf { it >= 0 },
                viewers = Snapshot.names(st.optJSONArray("viewers")),
                now = System.currentTimeMillis(),
            )
            if (next != stories) { stories = next; write(file("stories"), next::toJson); changed = true }
        }
        return changed
    }

    // ---- Moving to another phone ---------------------------------------------
    // Android's own backup is off for this app (it would copy your Instagram
    // login too), so Insights can be saved to a file you choose and read back.

    fun export(): String = JSONObject().put("app", "InstaDM").put("v", 1).put("user", user)
        .put("dms", dms.toJson()).put("posts", posts.toJson()).put("timeline", timeline.toJson())
        .put("stories", stories.toJson())
        .put("current", current?.toJson() ?: JSONObject.NULL).put("previous", previous?.toJson() ?: JSONObject.NULL)
        .toString()

    enum class Import { DONE, OTHER_ACCOUNT, NOT_A_BACKUP }

    /** Replaces this account's Insights with a saved file's. Each part is parsed, never copied as is. */
    fun import(text: String): Import {
        val o = try { JSONObject(text) } catch (_: Exception) { return Import.NOT_A_BACKUP }
        if (o.optString("app") != "InstaDM" || o.optInt("v") != 1) return Import.NOT_A_BACKUP
        if (o.optString("user") != user) return Import.OTHER_ACCOUNT
        fun part(name: String) = if (o.isNull(name)) null else o.optString(name)
        dms = DmHistory.fromJson(part("dms")).also { write(file("dms"), it::toJson) }
        posts = PostLog.fromJson(part("posts")).also { write(file("posts"), it::toJson) }
        timeline = Timeline.fromJson(part("timeline")).also { write(file("timeline"), it::toJson) }
        stories = StoryLog.fromJson(part("stories")).also { write(file("stories"), it::toJson) }
        previous = Snapshot.fromJson(part("previous"))
        current = Snapshot.fromJson(part("current"))
        listOf(previousFile to previous, currentFile to current).forEach { (f, s) ->
            if (s != null) write(f, s::toJson) else io.execute { f.delete() }
        }
        return Import.DONE
    }

    private fun read(f: File): String? = try { if (f.exists()) f.readText() else null } catch (_: Exception) { null }

    /** [text] is a value that never changes (the data classes are immutable), so [io] can build it later. */
    private fun write(f: File, text: () -> String) = io.execute {
        try {
            val tmp = File(f.path + ".tmp")
            tmp.writeText(text())
            tmp.renameTo(f)
        } catch (_: Exception) { /* best effort; nothing else depends on it */ }
    }
}
