package io.github.sahilkoditkar.instadm.insights

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import io.github.sahilkoditkar.instadm.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * The Insights screen: a plain native page that sits over the WebView while
 * the Insights tab is selected. Everything on it is stored only on the phone.
 *
 * Names are plain selectable text (copy works), not links: other people's
 * profiles stay blocked in this app. Your own posts can be tapped to open.
 */
class InsightsPanel(
    context: Context,
    private val onCheck: () -> Unit,
    private val onOpenPost: (String) -> Unit,
) : ScrollView(context) {

    /** Everything the screen shows; built by the activity from [InsightsStore]. */
    data class State(
        val follow: FollowInsights?,
        val checkedAt: Long?,
        val notice: String?,
        val weekly: Weekly,
        val circle: List<DmInsights.Ranked>,
        val drifting: List<DmThread>,
        val timeline: Timeline,
        val posts: PostLog,
        val stories: StoryLog,
        val dms: DmHistory,
        val followers: Set<String>?,
        val chatsTracked: Int,
        val diagnostics: String,
        val now: Long = System.currentTimeMillis(),
    )

    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(24))
    }
    private val fg = ContextCompat.getColor(context, R.color.bar_fg)
    private val dim = ContextCompat.getColor(context, R.color.bar_fg_dim)
    private val line = ContextCompat.getColor(context, R.color.bar_divider)
    private val dateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

    init {
        setBackgroundColor(ContextCompat.getColor(context, R.color.background))
        isFillViewport = true
        addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun render(s: State) {
        column.removeAllViews()
        title(R.string.insights_title)
        weekly(s)
        dms(s)
        followers(s)
        posts(s)
        stories(s)
        heading(context.getString(R.string.insights_what_was_read))
        small(s.diagnostics).apply {
            setOnClickListener {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("InstaDM", s.diagnostics))
                Toast.makeText(context, R.string.insights_copied, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---- This week --------------------------------------------------------

    private fun weekly(s: State) {
        val w = s.weekly
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setStroke(dp(1), line) }
        }
        column.addView(card, params(top = 14))
        fun add(text: String, bold: Boolean = false) = card.addView(
            TextView(context).apply {
                this.text = text
                setTextColor(fg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (bold) 16f else 14f)
                if (bold) typeface = Typeface.DEFAULT_BOLD
                setPadding(0, if (bold) 0 else dp(4), 0, 0)
            },
        )
        add(context.getString(R.string.insights_week_title), bold = true)
        val lines = mutableListOf<String>()
        if (w.gained.isNotEmpty() || w.lost.isNotEmpty()) {
            lines += context.getString(R.string.insights_week_followers, w.gained.size, w.lost.size) +
                (if (w.lost.isNotEmpty()) " (" + w.lost.take(3).joinToString(", ") { "@$it" } + (if (w.lost.size > 3) "…" else "") + ")" else "")
        }
        if (w.talkedMost.isNotEmpty()) lines += context.getString(R.string.insights_week_talked, w.talkedMost.joinToString(", "))
        if (w.drifting > 0) lines += context.getString(R.string.insights_week_drifting, w.drifting)
        if (w.postsThisYear > 0) lines += context.getString(R.string.insights_week_posts, w.postsThisWeek, w.postsThisYear)
        if (lines.isEmpty()) lines += context.getString(R.string.insights_week_empty)
        lines.forEach { add("• $it") }
    }

    // ---- DMs ----------------------------------------------------------------

    private fun dms(s: State) {
        heading(context.getString(R.string.insights_circle_title))
        if (s.circle.isEmpty()) {
            small(context.getString(R.string.insights_circle_empty))
        } else {
            list(s.circle.map { context.resources.getQuantityString(R.plurals.insights_circle_row, it.activeDays, it.thread.name, it.activeDays) })
            if (s.chatsTracked > 0) small(context.getString(R.string.insights_circle_note))
        }
        heading(context.getString(R.string.insights_drifting_title))
        if (s.drifting.isEmpty()) {
            small(context.getString(R.string.insights_drifting_empty))
        } else {
            list(s.drifting.map {
                context.getString(R.string.insights_drifting_row, it.name, ago(it.lastAt, s.now))
            })
        }
    }

    // ---- Followers --------------------------------------------------------

    private fun followers(s: State) {
        heading(context.getString(R.string.insights_followers_title))
        val i = s.follow
        if (i == null) {
            body(context.getString(R.string.insights_intro))
        } else {
            val whenText = s.checkedAt?.let { ago(it, s.now) } ?: ""
            body(context.getString(R.string.insights_summary, i.followerCount, i.followingCount, i.mutuals.size, whenText))
            if (!i.complete) body(context.getString(R.string.insights_partial))
            if (i.previousCheckAt == null) small(context.getString(R.string.insights_no_previous))
        }
        s.notice?.let { body(it) }
        column.addView(
            Button(context).apply {
                setText(R.string.insights_check_now)
                isAllCaps = false
                setOnClickListener { onCheck() }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8); bottomMargin = dp(8) },
        )
        small(context.getString(R.string.insights_how_it_works))
        if (i != null) {
            section(R.string.insights_not_following_back, i.notFollowingYouBack)
            section(R.string.insights_you_dont_follow_back, i.youDontFollowBack)
            i.unfollowedYouSinceLast?.let { section(R.string.insights_unfollowed_since, it) }
            i.newFollowersSinceLast?.let { section(R.string.insights_new_since, it) }
            section(R.string.insights_mutuals, i.mutuals)
        }
        // Audience over time.
        val events = s.timeline.events.reversed()
        sub(context.getString(R.string.insights_history_title))
        if (events.isEmpty()) {
            small(context.getString(R.string.insights_history_empty))
        } else {
            list(events.map { e ->
                val parts = mutableListOf<String>()
                if (e.gained.isNotEmpty()) parts += e.gained.joinToString(" ") { "+@$it" }
                if (e.lost.isNotEmpty()) parts += e.lost.joinToString(" ") { "−@$it" }
                day(e.at) + ":  " + parts.joinToString("   ")
            })
        }
        val oneWay = s.timeline.oneWaySince.entries.sortedWith(compareBy({ it.value }, { it.key }))
        if (oneWay.isNotEmpty() && s.timeline.events.isNotEmpty()) {
            sub(context.getString(R.string.insights_oneway_title, oneWay.size))
            list(oneWay.map { context.getString(R.string.insights_oneway_row, it.key, day(it.value)) })
        }
    }

    // ---- Posts --------------------------------------------------------------

    private fun posts(s: State) {
        heading(context.getString(R.string.insights_posts_title))
        val log = s.posts
        if (log.posts.isEmpty()) {
            small(context.getString(R.string.insights_posts_empty))
            return
        }
        val dated = PostInsights.dated(log)
        val undated = log.posts.size - dated.size
        body(context.getString(R.string.insights_posts_summary, log.posts.size) +
            if (undated > 0) " " + context.getString(R.string.insights_posts_undated, undated) else "")
        val years = PostInsights.perYear(log)
        if (years.isNotEmpty()) {
            val max = years.maxOf { it.second }
            sub(context.getString(R.string.insights_posts_per_year))
            list(years.map { (y, n) -> "$y  " + "▇".repeat(maxOf(1, n * 12 / max)) + "  $n" })
            val year = years.first().first
            val months = PostInsights.perMonth(log, year)
            sub(context.getString(R.string.insights_posts_by_month, year))
            list((0 until 12).filter { months[it] > 0 }.map { m ->
                java.time.Month.of(m + 1).getDisplayName(TextStyle.SHORT, Locale.getDefault()) + "  " + "▇".repeat(months[m]) + "  ${months[m]}"
            })
            PostInsights.longestGap(log)?.let { (a, b) ->
                small(context.getString(R.string.insights_posts_gap, b.toEpochDay() - a.toEpochDay(), a.format(dateFmt), b.format(dateFmt)))
            }
        }
        val top = PostInsights.topPosts(log)
        sub(context.getString(R.string.insights_top_posts))
        if (top.isEmpty()) {
            small(context.getString(R.string.insights_top_posts_empty))
        } else {
            top.forEach { p ->
                val text = listOfNotNull(
                    p.date?.let { LocalDate.parse(it).format(dateFmt) },
                    p.likes?.let { context.resources.getQuantityString(R.plurals.insights_likes, it, it) },
                    p.comments?.let { context.resources.getQuantityString(R.plurals.insights_comments, it, it) },
                    if (p.reel) context.getString(R.string.insights_reel) else null,
                ).joinToString(" · ")
                column.addView(
                    TextView(context).apply {
                        this.text = "$text  ›"
                        setTextColor(fg)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setPadding(0, dp(6), 0, dp(6))
                        setOnClickListener { onOpenPost(p.code) }
                    },
                    params(top = 0),
                )
            }
            if (top.size < 3) small(context.getString(R.string.insights_top_posts_more))
        }
        PostInsights.bestDays(log)?.let { days ->
            sub(context.getString(R.string.insights_best_days))
            list(days.map { (d, avg) ->
                d.getDisplayName(TextStyle.FULL, Locale.getDefault()) + "  " +
                    context.resources.getQuantityString(R.plurals.insights_avg_likes, avg, avg)
            })
        }
        val fans = PostInsights.topFans(log)
        val readLikes = PostInsights.withLikers(log).size
        sub(context.getString(R.string.insights_fans_title))
        if (fans.isEmpty()) {
            small(context.getString(R.string.insights_fans_empty))
        } else {
            list(fans.map { context.getString(R.string.insights_fan_row, it.name, it.liked, readLikes) })
        }
        val silent = s.followers?.let { PostInsights.silentFollowers(log, it) }
        if (silent != null) {
            section(R.string.insights_silent, silent)
            small(context.getString(R.string.insights_silent_note, readLikes))
        }
    }

    // ---- Building blocks --------------------------------------------------

    // ---- Story viewers ------------------------------------------------------

    private fun stories(s: State) {
        heading(context.getString(R.string.insights_stories_title))
        val read = StoryInsights.withViewers(s.stories)
        if (read.isEmpty()) {
            small(context.getString(R.string.insights_stories_empty))
            return
        }
        body(context.resources.getQuantityString(R.plurals.insights_stories_summary, read.size, read.size))
        StoryInsights.viewsTrend(s.stories)?.let { (last, before) ->
            body(
                if (before == null) context.getString(R.string.insights_stories_views, last)
                else context.getString(R.string.insights_stories_views_vs, last, before),
            )
        }
        fun watchers(titleRes: Int, list: List<StoryInsights.Watcher>?) {
            if (list == null) return
            sub(context.getString(titleRes, list.size))
            if (list.isEmpty()) small(context.getString(R.string.insights_stories_none))
            else list(list.map { context.getString(R.string.insights_stories_row, it.name, it.seen, it.of) })
        }
        watchers(R.string.insights_stories_regulars, StoryInsights.regulars(s.stories))
        watchers(R.string.insights_stories_silent, StoryInsights.silentWatchers(s.stories, s.dms, s.now))
        watchers(R.string.insights_stories_stopped, StoryInsights.stoppedWatching(s.stories))
        if (read.size < 4) small(context.getString(R.string.insights_stories_more))
    }

    private fun ago(at: Long, now: Long): CharSequence =
        DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS)

    private fun day(at: Long): String =
        java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().format(dateFmt)

    private fun section(titleRes: Int, names: List<String>) {
        sub(context.getString(titleRes, names.size))
        if (names.isEmpty()) small(context.getString(R.string.insights_none)) else list(names.map { "@$it" })
    }

    /** A list of lines, the first [PREVIEW] shown, the rest behind "Show all". */
    private fun list(items: List<String>) {
        val text = TextView(context).apply {
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        val more = TextView(context).apply {
            setTextColor(dim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(6), 0, dp(6))
        }
        fun show(all: Boolean) {
            text.text = (if (all) items else items.take(PREVIEW)).joinToString("\n")
            more.visibility = if (all || items.size <= PREVIEW) View.GONE else View.VISIBLE
            more.text = context.getString(R.string.insights_show_all, items.size)
        }
        more.setOnClickListener { show(all = true) }
        show(all = false)
        column.addView(text, params(top = 6))
        column.addView(more, params(top = 0))
    }

    private fun title(res: Int) = column.addView(
        TextView(context).apply {
            setText(res)
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
        },
        params(top = 0),
    )

    /** A part of the screen: DMs, followers, posts. */
    private fun heading(text: String) = column.addView(
        TextView(context).apply {
            this.text = text
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
        },
        params(top = 28),
    )

    /** A list within a part. */
    private fun sub(text: String) = column.addView(
        TextView(context).apply {
            this.text = text
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        },
        params(top = 18),
    )

    private fun body(text: String) = column.addView(
        TextView(context).apply {
            this.text = text
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        },
        params(top = 10),
    )

    private fun small(text: String): TextView {
        val v = TextView(context).apply {
            this.text = text
            setTextColor(dim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.START
        }
        column.addView(v, params(top = 8))
        return v
    }

    private fun params(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val PREVIEW = 30
    }
}
