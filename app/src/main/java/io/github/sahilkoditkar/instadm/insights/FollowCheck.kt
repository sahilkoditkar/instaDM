package io.github.sahilkoditkar.instadm.insights

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * One check of your own followers and following lists, run only when you tap
 * "Check now". It drives the app's WebView the way you would by hand: opens
 * your profile, reads the two counts, opens your followers list and lets the
 * page script scroll it slowly, then the same for following.
 *
 * It never calls Instagram's API itself; the page script only reads names
 * already on screen. It stops on Stop, if you leave the list or the app, or
 * at once if Instagram shows a limit message. See [CheckLimits] for the caps.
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
        /** A list is over [CheckLimits.MAX_LIST], or a count wasn't shown (-1): nothing was read. */
        data class TooBig(val followers: Int, val following: Int) : Outcome()
        /** Instagram showed a limit message: stopped at once. */
        object Limited : Outcome()
        object Cancelled : Outcome()
        /** You left the list, or the page didn't show what was expected. */
        data class Failed(val reason: String) : Outcome()
    }

    private val handler = Handler(Looper.getMainLooper())
    private var finished = false
    private val startedAt = System.currentTimeMillis()

    fun start() {
        host.onProgress(Step.OPENING_PROFILE, 0, 0)
        host.open("/$username/")
        waitFor({ host.currentPath()?.trimEnd('/')?.equals("/$username", ignoreCase = true) == true }, 15_000) {
            readCounts(attempt = 0)
        }
    }

    /** Stops the check: the page stops scrolling and nothing is saved. */
    fun stop() {
        if (finished) return
        host.evaluate("window.__instadm && window.__instadm.collect && window.__instadm.collect.stop()") {}
        finish(Outcome.Cancelled)
    }

    private fun readCounts(attempt: Int) {
        host.evaluate("window.__instadm ? window.__instadm.followCounts('$username') : null") { raw ->
            if (finished) return@evaluate
            val o = parseObject(raw)
            val followers = o?.optInt("followers", -1) ?: -1
            val following = o?.optInt("following", -1) ?: -1
            if ((followers < 0 || following < 0) && attempt < 10) {
                return@evaluate later(500) { readCounts(attempt + 1) }
            }
            // -1: Instagram didn't show an exact number (it rounds big ones,
            // like 12.5K), or the page didn't show it. Only go on when both
            // are known and within the cap.
            if (followers < 0 || following < 0 ||
                !CheckLimits.listSizeOk(followers) || !CheckLimits.listSizeOk(following)
            ) {
                return@evaluate finish(Outcome.TooBig(followers, following))
            }
            readList("followers", followers) { names, complete ->
                // A pause, as anyone would take, before the second list.
                later(3_000) {
                    host.open("/$username/")
                    later(2_000) {
                        readList("following", following) { names2, complete2 ->
                            host.open("/$username/")
                            finish(
                                Outcome.Done(
                                    Snapshot(startedAt, names, names2, complete, complete2),
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun readList(kind: String, target: Int, done: (Set<String>, Boolean) -> Unit) {
        if (finished) return
        if (target == 0) return done(emptySet(), true) // nobody to read; the empty list has no rows
        val step = if (kind == "followers") Step.FOLLOWERS else Step.FOLLOWING
        host.onProgress(step, 0, target)
        host.open("/$username/$kind/")
        waitFor({ host.currentPath()?.trimEnd('/')?.equals("/$username/$kind", ignoreCase = true) == true }, 15_000) {
            host.evaluate("window.__instadm.collect.start('$kind', '$username', $target)") { started ->
                if (finished) return@evaluate
                if (started?.trim('"') != "started") return@evaluate finish(Outcome.Failed("start:$started"))
                poll(step, target, done)
            }
        }
    }

    private fun poll(step: Step, target: Int, done: (Set<String>, Boolean) -> Unit) {
        later(1_000) {
            host.evaluate("window.__instadm.collect.status()") { raw ->
                if (finished) return@evaluate
                val s = parseObject(unquote(raw)) ?: return@evaluate finish(Outcome.Failed("status"))
                val state = s.optString("state")
                val reason = s.optString("reason")
                host.onProgress(step, s.optInt("count"), target)
                when (state) {
                    "running", "waiting" -> poll(step, target, done)
                    "limited" -> finish(Outcome.Limited)
                    "stopped" -> finish(if (reason == "you_stopped") Outcome.Cancelled else Outcome.Failed(reason))
                    "error" -> finish(Outcome.Failed(reason))
                    "done" -> host.evaluate("window.__instadm.collect.take()") { list ->
                        if (finished) return@evaluate
                        val names = try { Snapshot.names(JSONArray(unquote(list))) } catch (_: Exception) { emptySet() }
                        done(names, CheckLimits.isComplete(state, reason, names.size, target))
                    }
                    else -> finish(Outcome.Failed(state))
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
        handler.removeCallbacksAndMessages(null)
        host.onFinished(outcome)
    }

    private companion object {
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
