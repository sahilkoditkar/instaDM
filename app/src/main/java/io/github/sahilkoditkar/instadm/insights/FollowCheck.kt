package io.github.sahilkoditkar.instadm.insights

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * One check of your own followers and following lists, started when you tap
 * "Check now". It opens your profile to read the two counts, then opens your
 * followers list and you scroll it; the page script reads the names that
 * appear. When it has them all (the count is reached) or you tap Done, it
 * opens your following list and you do the same.
 *
 * The app never scrolls or calls Instagram's API: it only opens your own
 * pages (as a tap would) and reads what's on screen. Names are collected
 * here as they're read, so a page reload (say after a blocked tap bounced
 * you back to the list) loses nothing; reading just carries on.
 */
class FollowCheck(private val host: Host, private val username: String) {

    interface Host {
        /** Runs JS in the page and returns its (JSON-encoded) result. */
        fun evaluate(js: String, result: (String?) -> Unit)
        /** Opens a page on instagram.com by path, the way a tap would. */
        fun open(path: String)
        fun currentPath(): String?
        fun onProgress(step: Step, count: Int, target: Int)
        fun onFinished(outcome: Outcome)
    }

    enum class Step { OPENING_PROFILE, FOLLOWERS, FOLLOWING }

    sealed class Outcome {
        data class Done(val snapshot: Snapshot) : Outcome()
        /** Your profile didn't show exact counts (Instagram rounds big ones, like 12.5K). */
        object NoCounts : Outcome()
        /** Instagram showed a "try again later" message while you scrolled. */
        object Limited : Outcome()
        object Cancelled : Outcome()
        /** You left the list for too long, or the page didn't show what was expected. */
        data class Failed(val reason: String) : Outcome()
    }

    private val handler = Handler(Looper.getMainLooper())
    private var finished = false
    private val startedAt = System.currentTimeMillis()

    /** The list being read now: names so far, and since when it's been off screen. */
    private var reading: String? = null
    private val names = linkedSetOf<String>()
    private var awaySince = 0L

    fun start() {
        host.onProgress(Step.OPENING_PROFILE, 0, 0)
        host.open("/$username/")
        waitFor({ onPage("/$username") }, 15_000) { readCounts(attempt = 0) }
    }

    /** Done with this list: what's on screen is read one last time, then the next list (or the end). */
    fun finishList() {
        if (finished || reading == null) return
        host.evaluate("window.__instadm && window.__instadm.collect && window.__instadm.collect.finish()") {}
    }

    /** Stops the check: nothing is saved. */
    fun stop() {
        if (finished) return
        host.evaluate("window.__instadm && window.__instadm.collect && window.__instadm.collect.stop()") {}
        finish(Outcome.Cancelled)
    }

    private fun onPage(path: String) = host.currentPath()?.trimEnd('/')?.equals(path, ignoreCase = true) == true

    private fun readCounts(attempt: Int) {
        host.evaluate("window.__instadm ? window.__instadm.followCounts('$username') : null") { raw ->
            if (finished) return@evaluate
            val o = parseObject(raw)
            val followers = o?.optInt("followers", -1) ?: -1
            val following = o?.optInt("following", -1) ?: -1
            if ((followers < 0 || following < 0) && attempt < 10) {
                return@evaluate later(500) { readCounts(attempt + 1) }
            }
            // The counts tell us when a list is complete; without them (rounded
            // like 12.5K, or not shown) results couldn't be trusted.
            if (followers < 0 || following < 0) return@evaluate finish(Outcome.NoCounts)
            readList("followers", followers) { list, complete ->
                readList("following", following) { list2, complete2 ->
                    host.open("/$username/")
                    finish(Outcome.Done(Snapshot(startedAt, list, list2, complete, complete2)))
                }
            }
        }
    }

    private fun readList(kind: String, target: Int, done: (Set<String>, Boolean) -> Unit) {
        if (finished) return
        if (target == 0) return done(emptySet(), true) // nobody to read
        val step = if (kind == "followers") Step.FOLLOWERS else Step.FOLLOWING
        reading = kind
        names.clear()
        awaySince = 0L
        host.onProgress(step, 0, target)
        host.open("/$username/$kind/")
        waitFor({ onPage("/$username/$kind") }, 15_000) {
            startReader(kind, target) { poll(step, kind, target, done) }
        }
    }

    private fun startReader(kind: String, target: Int, then: () -> Unit) {
        host.evaluate("window.__instadm && window.__instadm.collect ? window.__instadm.collect.start('$kind', '$username', $target) : 'no_script'") { started ->
            if (finished) return@evaluate
            when (unquote(started)) {
                "started", "busy" -> then()
                else -> later(1_000) { startReader(kind, target, then) } // page still loading
            }
        }
    }

    private fun poll(step: Step, kind: String, target: Int, done: (Set<String>, Boolean) -> Unit) {
        later(700) {
            host.evaluate(
                "window.__instadm && window.__instadm.collect ? " +
                    "JSON.stringify({s: JSON.parse(window.__instadm.collect.status()), n: JSON.parse(window.__instadm.collect.take())}) : null",
            ) { raw ->
                if (finished) return@evaluate
                val o = parseObject(raw)
                val s = o?.optJSONObject("s")
                o?.optJSONArray("n")?.let { names.addAll(Snapshot.names(it)) }
                host.onProgress(step, names.size, target)
                val state = s?.optString("state")
                val reason = s?.optString("reason")
                when {
                    state == "reading" -> {
                        awaySince = 0L
                        // All read (counting names from before a reload too): finish this list.
                        if (names.size >= target) finishList()
                        poll(step, kind, target, done)
                    }
                    state == "limited" -> finish(Outcome.Limited)
                    state == "done" -> {
                        reading = null
                        val complete = names.size >= target ||
                            CheckLimits.isComplete(state, reason, names.size, target)
                        done(names.toSet(), complete)
                    }
                    // Off the list (the page reloaded, or a tap went elsewhere and was
                    // bounced back): start reading again once it's back; give up if
                    // it doesn't come back.
                    else -> {
                        if (awaySince == 0L) awaySince = System.currentTimeMillis()
                        when {
                            onPage("/$username/$kind") -> startReader(kind, target) { poll(step, kind, target, done) }
                            System.currentTimeMillis() - awaySince > AWAY_LIMIT_MS -> finish(Outcome.Failed("left_list"))
                            else -> poll(step, kind, target, done)
                        }
                    }
                }
            }
        }
    }

    private fun waitFor(condition: () -> Boolean, timeoutMs: Long, then: () -> Unit) {
        val deadline = System.currentTimeMillis() + timeoutMs
        fun check() {
            if (finished) return
            when {
                condition() -> later(1_500, then) // let the page draw
                System.currentTimeMillis() > deadline -> finish(Outcome.Failed("page_not_opened"))
                else -> later(300, ::check)
            }
        }
        check()
    }

    private fun later(ms: Long, block: () -> Unit) {
        handler.postDelayed({ if (!finished) block() }, ms)
    }

    private fun finish(outcome: Outcome) {
        if (finished) return
        finished = true
        reading = null
        handler.removeCallbacksAndMessages(null)
        host.onFinished(outcome)
    }

    private companion object {
        /** How long you can be off the list (e.g. a page loading) before the check gives up. */
        const val AWAY_LIMIT_MS = 20_000L

        /** evaluateJavascript returns a JSON string literal for string results. */
        fun unquote(raw: String?): String? = try {
            if (raw != null && raw.startsWith("\"")) JSONArray("[$raw]").getString(0) else raw
        } catch (_: Exception) {
            null
        }

        fun parseObject(raw: String?): JSONObject? = try {
            raw?.let { JSONObject(unquote(it) ?: return null) }
        } catch (_: Exception) {
            null
        }
    }
}
