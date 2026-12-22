package io.github.sahilkoditkar.instadm

import io.github.sahilkoditkar.instadm.insights.*
import java.io.File
import java.time.LocalDate
import java.util.Random

/** Made-up people and numbers for the screenshots and render tests. */
object Sample {
    const val ME = "sam.sample"
    private const val DAY = 86_400_000L
    private val first = "maya theo iris jonas leila omar nina felix aria dev zoe ravi clara hugo anya luca meera sana eli noor kai tara ben isha finn rhea max lena yash cleo".split(" ")
    private val last = "frames walks eats draws codes runs reads plays bakes climbs".split(" ")
    val people = first.flatMapIndexed { i, f -> last.mapIndexed { j, l -> if ((i + j) % 3 == 0) "$f.$l" else "${f}_$l" } }
    private val chats = listOf("Maya", "Theo Park", "Weekend hikes", "Iris", "Omar", "Leila K", "Studio group", "Jonas", "Nina", "Dev", "Aria", "Hugo", "Clara", "Felix")

    fun write(dir: File, now: Long) {
        val r = Random(7)
        val st = InsightsStore(dir, ME)
        val today = Math.floorDiv(now, DAY)
        val shuffled = people.shuffled(r)
        val following = shuffled.take(212).toSet()
        val followers = (shuffled.take(168) + shuffled.drop(212).take(61)).toSet()
        val old = followers - shuffled.drop(212).take(6).toSet() + shuffled.drop(290).take(2) - shuffled.take(1).toSet()
        val old2 = old - shuffled.drop(20).take(4).toSet() + shuffled.drop(286).take(3)
        st.saveCheck(Snapshot(now - 41 * DAY, old2, following - shuffled.take(9).toSet(), true, true))
        st.saveCheck(Snapshot(now - 19 * DAY, old, following, true, true))
        st.saveCheck(Snapshot(now - 2 * DAY, followers, following, true, true))
        val threads = chats.mapIndexed { i, n ->
            val quiet = i >= 9
            val lastAt = if (quiet) now - (38 + i * 9L) * DAY else now - (i * 7L + 1) * 3_600_000
            val end = Math.floorDiv(lastAt, DAY)
            val days = (0 until (if (quiet) 9 - (i - 9) else 24 - i * 2)).map { end - it - (if (it > 3) it % 3 else 0) }.distinct().sorted()
            DmThread("t:$i", n, if (i in listOf(2, 6)) null else shuffled[i], lastAt, days)
        }
        File(dir, "insights/$ME-dms.json").writeText(DmHistory(threads.associateBy { it.key }).toJson())
        val d0 = LocalDate.ofEpochDay(today)
        val posts = (0 until 64).map { i ->
            val d = d0.minusDays((3 + i * 13 + r.nextInt(9)).toLong())
            val likes = if (i < 14) 48 + r.nextInt(140) else null
            Post("Cx%04dabc".format(i), d.toString(), i % 5 == 2, likes, likes?.let { 2 + r.nextInt(19) },
                if (i < 7) followers.shuffled(r).take(70).toSet() + shuffled.take(6 - i / 2) else emptySet())
        }
        File(dir, "insights/$ME-posts.json").writeText(PostLog(posts.associateBy { it.code }).toJson())
        var log = StoryLog()
        val core = shuffled.take(16)
        (0 until 11).forEach { i ->
            val v = core.take(if (i < 6) 16 else 11).filterIndexed { k, _ -> (k + i) % 6 != 0 } + followers.shuffled(r).take(48 + i * 3)
            log = log.merge("34000000000000%02d".format(i), d0.minusDays((33 - i * 3).toLong()).toString(), v.toSet().size + 4, v.toSet(), now - (33 - i * 3) * DAY)
        }
        File(dir, "insights/$ME-stories.json").writeText(log.toJson())
    }
}
