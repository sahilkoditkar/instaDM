package io.github.sahilkoditkar.instadm.insights

import android.annotation.SuppressLint
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.sahilkoditkar.instadm.R
import io.github.sahilkoditkar.instadm.UrlPolicy.Detour
import io.github.sahilkoditkar.instadm.ui.BarChart
import io.github.sahilkoditkar.instadm.ui.Look
import io.github.sahilkoditkar.instadm.ui.Meter
import io.github.sahilkoditkar.instadm.ui.add
import io.github.sahilkoditkar.instadm.ui.fill
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * The Insights screen: a native page over the WebView while the Insights tab
 * is selected, in four parts (Overview, Followers, Posts, Stories). Only the
 * part on screen is built. Everything on it is stored only on the phone.
 *
 * Names don't open profiles: other people's profiles stay one hop from a
 * chat or your lists. Your own posts can be tapped to open.
 */
@SuppressLint("ViewConstructor")
class InsightsPanel(private val look: Look, private val actions: Actions) : LinearLayout(look.context) {

    interface Actions {
        fun check()
        fun openPost(code: String)
        fun openSettings()
        /** A list too long for this screen, with search. */
        fun openPeople(title: String, people: List<Pair<String, String?>>)
    }

    enum class Part(val title: Int) {
        OVERVIEW(R.string.part_overview), FOLLOWERS(R.string.part_followers), POSTS(R.string.part_posts), STORIES(R.string.part_stories),
    }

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
        /** Times turned back from the feed, Reels and so on: the last 7 days, oldest first. */
        val detours: List<Int> = List(7) { 0 },
        val topDetour: Detour? = null,
        val now: Long = System.currentTimeMillis(),
    )

    var part = Part.OVERVIEW
        private set
    private var state: State? = null
    private val chipScroll = HorizontalScrollView(context)
    private val chips = mutableMapOf<Part, TextView>()
    private val column = look.column().apply { setPadding(look.dp(20), look.dp(4), look.dp(20), look.dp(28)) }
    private val scroll = ScrollView(context).apply { isFillViewport = true; addView(column) }
    private val dateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
    private val shortFmt = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    private val res get() = context.resources

    init {
        orientation = VERTICAL
        setBackgroundColor(look.bg)
        isClickable = true
        addView(look.row().apply {
            setPadding(look.dp(20), look.dp(8), look.dp(8), 0)
            fill(look.heading(s(R.string.insights_title), 26f))
            addView(look.iconButton(R.drawable.ic_settings, s(R.string.settings_title)) { actions.openSettings() }, LayoutParams(look.dp(48), look.dp(48)))
        })
        val row = look.row().apply { setPadding(look.dp(16), look.dp(4), look.dp(16), look.dp(8)) }
        Part.entries.forEach { p ->
            val chip = look.text(s(p.title), 14f, strong = true).apply {
                gravity = Gravity.CENTER
                minHeight = look.dp(48)
                setPadding(look.dp(15), 0, look.dp(15), 0)
                setOnClickListener { show(p) }
            }
            chips[p] = chip
            row.addView(chip, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = look.dp(4) })
        }
        addView(chipScroll.apply { isHorizontalScrollBarEnabled = false; addView(row) })
        addView(scroll, LayoutParams(MATCH_PARENT, 0, 1f))
        paintChips()
    }

    fun show(p: Part) {
        part = p
        paintChips()
        scroll.scrollTo(0, 0)
        chips.getValue(p).let { chipScroll.smoothScrollTo(it.left - look.dp(40), 0) } // all of it, on narrow screens
        build()
    }

    /** New numbers: redraws the part on screen, staying where you'd scrolled to. */
    fun render(s: State) {
        if (state?.copy(now = s.now) == s && column.childCount > 0) return // nothing to redraw
        state = s
        build()
    }

    private fun paintChips() = chips.forEach { (p, chip) ->
        val on = p == part
        chip.setTextColor(if (on) look.accent else look.dim)
        // The coloured pill is smaller than the 48dp that can be touched.
        chip.background = android.graphics.drawable.InsetDrawable(
            look.touchable(if (on) look.accentSoft else android.graphics.Color.TRANSPARENT, 18), 0, look.dp(6), 0, look.dp(6),
        )
        chip.setPadding(look.dp(15), 0, look.dp(15), 0)
        chip.isSelected = on
    }

    private fun build() {
        val s = state ?: return
        column.removeAllViews()
        s.notice?.let {
            column.add(look.card(look.accentSoft).apply {
                add(look.text(it, 15f).apply { accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE })
            }, look.dp(8))
        }
        when (part) {
            Part.OVERVIEW -> overview(s)
            Part.FOLLOWERS -> followers(s)
            Part.POSTS -> posts(s)
            Part.STORIES -> stories(s)
        }
    }

    // ---- Overview: this week, your circle, drifting ---------------------------

    private fun overview(s: State) {
        focus(s)
        val w = s.weekly
        heading(s(R.string.insights_week_title))
        val follow = s.follow
        val tiles = listOf(
            tile(
                if (follow == null) "–" else signed(w.gained.size - w.lost.size),
                if (follow == null) s(R.string.tile_followers_none) else s(R.string.tile_followers, w.gained.size, w.lost.size),
            ) { show(Part.FOLLOWERS) },
            tile(s.circle.size.toString(), plural(R.plurals.tile_circle, s.circle.size), null),
            tile(w.drifting.toString(), plural(R.plurals.tile_drifting, w.drifting), null),
            tile(w.postsThisWeek.toString(), s(R.string.tile_posts, w.postsThisYear)) { show(Part.POSTS) },
        )
        tiles.chunked(2).forEach { pair ->
            column.add(look.row().apply {
                gravity = Gravity.FILL
                pair.forEachIndexed { i, t ->
                    addView(t, LayoutParams(0, MATCH_PARENT, 1f).apply { if (i == 0) marginEnd = look.dp(10) })
                }
            }, look.dp(10))
        }

        heading(s(R.string.insights_circle_title))
        if (s.circle.isEmpty()) {
            empty(s(R.string.insights_circle_empty))
        } else {
            note(s(R.string.insights_circle_note))
            val max = s.circle.maxOf { it.activeDays }.coerceAtLeast(1)
            s.circle.forEach { r ->
                person(r.thread.name, plural(R.plurals.days, r.activeDays), r.activeDays.toFloat() / max)
            }
        }
        heading(s(R.string.insights_drifting_title))
        if (s.drifting.isEmpty()) {
            empty(s(R.string.insights_drifting_empty))
        } else {
            note(s(R.string.insights_drifting_note))
            s.drifting.forEach { person(it.name, weeksAgo(it.lastAt, s.now)) }
        }
    }

    private fun focus(s: State) {
        val total = s.detours.sum()
        column.add(look.card(look.accentSoft).apply {
            if (total == 0) {
                add(look.heading(s(R.string.focus_none), 17f))
                add(look.text(s(R.string.focus_none_note), 14f, look.dim), look.dp(4))
                return@apply
            }
            add(look.heading(plural(R.plurals.focus_title, total), 17f))
            s.topDetour?.let { d -> add(look.text(s(R.string.focus_top, s(d.label())), 14f, look.dim), look.dp(4)) }
            val today = day(s.now)
            val bars = s.detours.mapIndexed { i, n ->
                today.minusDays(6L - i).dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()) to n
            }
            add(BarChart(look, bars, highlight = 6, spoken = s(R.string.focus_spoken, s.detours.joinToString(", "))), look.dp(8))
        }, look.dp(8))
    }

    private fun Detour.label() = when (this) {
        Detour.REELS -> R.string.detour_reels
        Detour.EXPLORE -> R.string.detour_explore
        Detour.FEED -> R.string.detour_feed
        Detour.STORIES -> R.string.detour_stories
        Detour.PROFILE -> R.string.detour_profiles
        else -> R.string.detour_other
    }

    private fun tile(value: String, label: String, onClick: (() -> Unit)?): View = look.card().apply {
        add(look.text(value, 26f, strong = true))
        add(look.text(label, 13.5f, look.dim), look.dp(2))
        if (onClick != null) {
            background = look.touchable(look.surface, 16)
            setOnClickListener { onClick() }
            look.asButton(this)
        }
    }

    // ---- Followers ------------------------------------------------------------

    private fun followers(s: State) {
        val i = s.follow
        if (i == null) {
            column.add(look.card().apply {
                add(look.heading(s(R.string.insights_followers_start), 17f))
                add(look.text(s(R.string.insights_intro), 15f), look.dp(6))
                add(look.button(s(R.string.insights_check_now)) { actions.check() }, look.dp(16))
            }, look.dp(8))
            note(s(R.string.insights_how_it_works))
            return
        }
        column.add(look.row().apply {
            listOf(
                i.followerCount to s(R.string.insights_followers), i.followingCount to s(R.string.insights_following),
                i.mutuals.size to s(R.string.insights_mutual),
            ).forEach { (n, label) ->
                fill(look.column().apply {
                    add(look.text("%,d".format(n), 26f, strong = true))
                    add(look.text(label, 13.5f, look.dim))
                })
            }
        }, look.dp(10))
        column.add(look.row().apply {
            fill(look.text(s(R.string.insights_checked, s.checkedAt?.let { ago(it, s.now) } ?: ""), 14f, look.dim))
            addView(look.button(s(R.string.insights_check_again)) { actions.check() }, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }, look.dp(14))
        if (!i.complete) note(s(R.string.insights_partial))

        heading(s(R.string.insights_changes))
        if (i.unfollowedYouSinceLast == null) note(s(R.string.insights_no_previous)) else {
            group(R.string.insights_unfollowed_since, i.unfollowedYouSinceLast)
            group(R.string.insights_new_since, i.newFollowersSinceLast.orEmpty())
        }
        heading(s(R.string.insights_compare))
        val since = s.timeline.oneWaySince
        // Longest one-way first, with the date where a second check has given one.
        group(
            R.string.insights_not_following_back,
            i.notFollowingYouBack.sortedBy { since[it] ?: Long.MAX_VALUE },
        ) { n -> since[n]?.takeIf { s.timeline.events.isNotEmpty() }?.let { s(R.string.insights_since, dayText(it)) } }
        group(R.string.insights_you_dont_follow_back, i.youDontFollowBack)
        group(R.string.insights_mutuals, i.mutuals)

        heading(s(R.string.insights_history_title))
        val events = s.timeline.events.reversed()
        if (events.isEmpty()) empty(s(R.string.insights_history_empty))
        events.take(6).forEach { e ->
            column.add(look.card().apply {
                add(look.row().apply {
                    fill(look.text(dayText(e.at), 15f, strong = true))
                    addView(look.text("+${e.gained.size}", 15f, look.good, strong = true))
                    addView(look.text("−${e.lost.size}", 15f, look.warn, strong = true).apply { setPadding(look.dp(12), 0, 0, 0) })
                })
                if (e.gained.isNotEmpty()) add(look.text(s(R.string.history_joined, some(e.gained)), 14f, look.dim), look.dp(4))
                if (e.lost.isNotEmpty()) add(look.text(s(R.string.history_left, some(e.lost)), 14f, look.dim), look.dp(4))
                isClickable = true
                background = look.touchable(look.surface, 16)
                setOnClickListener {
                    actions.openPeople(dayText(e.at), e.lost.map { "@$it" to s(R.string.history_left_short) } + e.gained.map { "@$it" to s(R.string.history_joined_short) })
                }
                look.asButton(this)
            }, look.dp(10))
        }
        note(s(R.string.insights_how_it_works))
    }

    private fun some(names: List<String>) = names.take(3).joinToString(", ") { "@$it" } +
        if (names.size > 3) " " + s(R.string.and_more, names.size - 3) else ""

    // ---- Posts ------------------------------------------------------------------

    private fun posts(s: State) {
        val log = s.posts
        if (log.posts.isEmpty()) return empty(s(R.string.insights_posts_empty))
        val dated = PostInsights.dated(log)
        val undated = log.posts.size - dated.size
        note(plural(R.plurals.insights_posts_summary, log.posts.size) + if (undated > 0) " " + s(R.string.insights_posts_undated, undated) else "")
        val years = PostInsights.perYear(log)
        if (years.isNotEmpty()) {
            val year = years.first().first
            val months = PostInsights.perMonth(log, year)
            heading(s(R.string.insights_posts_by_month, year))
            val bars = months.mapIndexed { m, n -> Month.of(m + 1).getDisplayName(TextStyle.NARROW_STANDALONE, Locale.getDefault()) to n }
            val spoken = months.withIndex().filter { it.value > 0 }
                .joinToString(", ") { (m, n) -> Month.of(m + 1).getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault()) + " $n" }
            column.add(look.card().apply { add(BarChart(look, bars, spoken = spoken)) }, look.dp(10))
            if (years.size > 1) {
                heading(s(R.string.insights_posts_per_year))
                val max = years.maxOf { it.second }
                years.forEach { (y, n) -> meter(y.toString(), n.toString(), n.toFloat() / max) }
            }
            PostInsights.longestGap(log)?.let { (a, b) ->
                note(s(R.string.insights_posts_gap, b.toEpochDay() - a.toEpochDay(), a.format(dateFmt), b.format(dateFmt)))
            }
        }
        heading(s(R.string.insights_top_posts))
        val top = PostInsights.topPosts(log, limit = 5)
        if (top.isEmpty()) empty(s(R.string.insights_top_posts_empty))
        top.forEach { p ->
            column.add(look.row().apply {
                minimumHeight = look.dp(56)
                background = look.touchable()
                fill(look.column().apply {
                    add(look.text(p.date?.let { LocalDate.parse(it).format(dateFmt) } ?: s(R.string.insights_no_date), 15f))
                    val more = listOfNotNull(
                        p.comments?.let { plural(R.plurals.insights_comments, it) },
                        if (p.reel) s(R.string.insights_reel) else null,
                    ).joinToString(" · ")
                    if (more.isNotEmpty()) add(look.text(more, 13.5f, look.dim))
                })
                addView(look.text(p.likes?.let { plural(R.plurals.insights_likes, it) }.orEmpty(), 15f, strong = true), LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                addView(look.icon(R.drawable.ic_chevron, look.dim), LayoutParams(look.dp(20), look.dp(20)).apply { marginStart = look.dp(8) })
                setOnClickListener { actions.openPost(p.code) }
                look.asButton(this)
            })
        }
        if (top.size in 1..2) note(s(R.string.insights_top_posts_more))
        PostInsights.bestDays(log)?.let { days ->
            heading(s(R.string.insights_best_days))
            val max = days.maxOf { it.second }.coerceAtLeast(1)
            days.forEach { (d, avg) ->
                meter(d.getDisplayName(TextStyle.FULL, Locale.getDefault()), plural(R.plurals.insights_likes, avg), avg.toFloat() / max)
            }
        }
        heading(s(R.string.insights_fans_title))
        val read = PostInsights.withLikers(log).size
        val fans = PostInsights.topFans(log)
        if (fans.isEmpty()) return empty(s(R.string.insights_fans_empty))
        note(plural(R.plurals.insights_fans_note, read))
        fans.take(5).forEach { person("@${it.name}", s(R.string.n_of_m, it.liked, read), it.liked.toFloat() / read) }
        if (fans.size > 5) more(s(R.string.insights_fans_title), fans.map { "@${it.name}" to s(R.string.n_of_m, it.liked, read) })
        s.followers?.let { PostInsights.silentFollowers(log, it) }?.let { group(R.string.insights_silent, it) }
    }

    // ---- Stories ------------------------------------------------------------------

    private fun stories(s: State) {
        val read = StoryInsights.withViewers(s.stories)
        if (read.isEmpty()) return empty(s(R.string.insights_stories_empty))
        StoryInsights.viewsTrend(s.stories)?.let { (last, before) ->
            column.add(look.text(plural(R.plurals.views, last), 26f, strong = true), look.dp(10))
            column.add(look.text(
                if (before == null) s(R.string.insights_stories_views) else s(R.string.insights_stories_views_vs, before), 14f, look.dim,
            ))
        }
        val counted = s.stories.stories.values.filter { it.count != null }.sortedBy { it.order }.takeLast(8)
        if (counted.size > 1) {
            heading(s(R.string.insights_stories_each))
            val bars = counted.map { (it.date?.let { d -> LocalDate.parse(d).format(shortFmt) } ?: "") to it.count!! }
            column.add(look.card().apply {
                add(BarChart(look, bars, spoken = bars.joinToString(", ") { "${it.first} ${it.second}" }))
            }, look.dp(10))
        }
        fun watchers(title: Int, list: List<StoryInsights.Watcher>?) {
            if (list != null) group(title, list.map { it.name }) { n -> list.first { it.name == n }.let { s(R.string.n_of_m, it.seen, it.of) } }
        }
        heading(s(R.string.insights_stories_who))
        watchers(R.string.insights_stories_regulars, StoryInsights.regulars(s.stories))
        watchers(R.string.insights_stories_silent, StoryInsights.silentWatchers(s.stories, s.dms, s.now))
        watchers(R.string.insights_stories_stopped, StoryInsights.stoppedWatching(s.stories))
        note(plural(R.plurals.insights_stories_summary, read.size) + if (read.size < 4) " " + s(R.string.insights_stories_more) else "")
    }

    // ---- Building blocks --------------------------------------------------------

    private fun s(id: Int, vararg args: Any) = if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
    private fun plural(id: Int, n: Int) = res.getQuantityString(id, n, n)
    private fun heading(t: String) = column.add(look.heading(t), look.dp(28))
    private fun note(t: String) = column.add(look.text(t, 13.5f, look.dim), look.dp(8))
    private fun empty(t: String) = column.add(look.card().apply { add(look.text(t, 15f, look.dim)) }, look.dp(10))
    private fun signed(n: Int) = if (n > 0) "+$n" else if (n < 0) "−${-n}" else "0"
    private fun ago(at: Long, now: Long): CharSequence = DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS)
    private fun day(at: Long) = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    private fun dayText(at: Long): String = day(at).format(dateFmt)

    private fun weeksAgo(at: Long, now: Long): String {
        val days = ((now - at) / DateUtils.DAY_IN_MILLIS).toInt()
        return if (days < 60) plural(R.plurals.weeks_quiet, days / 7) else plural(R.plurals.months_quiet, days / 30)
    }

    private fun person(name: String, note: String, share: Float? = null) = column.add(look.row().apply {
        minimumHeight = look.dp(52)
        addView(look.avatar(name))
        fill(look.column().apply {
            setPadding(look.dp(14), 0, 0, 0)
            add(look.row().apply {
                fill(look.text(name, 15.5f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(look.text(note, 14f, look.dim).apply { setPadding(look.dp(8), 0, 0, 0) })
            })
            share?.let { add(Meter(look, it), look.dp(5)) }
        })
    }, look.dp(4))

    private fun meter(label: String, value: String, share: Float) = column.add(look.column().apply {
        add(look.row().apply {
            fill(look.text(label, 15f))
            addView(look.text(value, 14f, look.dim))
        })
        add(Meter(look, share), look.dp(5))
    }, look.dp(12))

    /** "Don't follow you back   44 ›": opens the list with search. */
    private fun group(title: Int, names: List<String>, note: (String) -> String? = { null }) = column.add(look.row().apply {
        minimumHeight = look.dp(56)
        fill(look.text(s(title), 15.5f))
        addView(look.text("%,d".format(names.size), 16f, if (names.isEmpty()) look.dim else look.ink, strong = true))
        if (names.isNotEmpty()) {
            background = look.touchable()
            addView(look.icon(R.drawable.ic_chevron, look.dim), LayoutParams(look.dp(20), look.dp(20)).apply { marginStart = look.dp(8) })
            setOnClickListener { actions.openPeople(s(title), names.map { "@$it" to note(it) }) }
            look.asButton(this)
        }
    })

    private fun more(title: String, people: List<Pair<String, String?>>) = column.add(
        look.button(s(R.string.show_all, people.size), primary = false) { actions.openPeople(title, people) }, look.dp(10), width = WRAP_CONTENT,
    )
}
