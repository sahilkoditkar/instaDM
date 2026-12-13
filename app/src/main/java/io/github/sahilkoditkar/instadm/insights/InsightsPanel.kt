package io.github.sahilkoditkar.instadm.insights

import android.content.Context
import android.graphics.Typeface
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.github.sahilkoditkar.instadm.R

/**
 * The Insights screen: a plain native page that sits over the WebView while
 * the Insights tab is selected. It shows the last check's results, which are
 * stored only on the phone, and the Check now button.
 *
 * Names are plain selectable text (copy works), not links: other people's
 * profiles stay blocked in this app.
 */
class InsightsPanel(context: Context, private val onCheck: () -> Unit) : ScrollView(context) {

    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(24))
    }
    private val fg = ContextCompat.getColor(context, R.color.bar_fg)
    private val dim = ContextCompat.getColor(context, R.color.bar_fg_dim)

    init {
        setBackgroundColor(ContextCompat.getColor(context, R.color.background))
        isFillViewport = true
        addView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /**
     * Redraws the screen. [insights] is null before the first check. [notice]
     * is a line about why Check now can't run yet (cooldown, pause after a
     * limit) or how the last check ended; null to show the button.
     */
    fun render(insights: FollowInsights?, checkedAt: Long?, notice: String?, canCheck: Boolean) {
        column.removeAllViews()
        title(R.string.insights_title)
        if (insights == null) {
            body(context.getString(R.string.insights_intro))
        } else {
            summary(insights, checkedAt)
        }
        notice?.let { body(it) }
        if (canCheck) {
            column.addView(
                Button(context).apply {
                    setText(R.string.insights_check_now)
                    isAllCaps = false
                    setOnClickListener { onCheck() }
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(8); bottomMargin = dp(8) },
            )
        }
        small(context.getString(R.string.insights_how_it_works))
        if (insights != null) {
            section(R.string.insights_not_following_back, insights.notFollowingYouBack)
            section(R.string.insights_you_dont_follow_back, insights.youDontFollowBack)
            insights.unfollowedYouSinceLast?.let { section(R.string.insights_unfollowed_since, it) }
            insights.newFollowersSinceLast?.let { section(R.string.insights_new_since, it) }
            section(R.string.insights_mutuals, insights.mutuals)
        }
    }

    private fun summary(i: FollowInsights, checkedAt: Long?) {
        val whenText = checkedAt?.let {
            DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
        } ?: ""
        body(context.getString(R.string.insights_summary, i.followerCount, i.followingCount, i.mutuals.size, whenText))
        if (!i.complete) body(context.getString(R.string.insights_partial))
        if (i.previousCheckAt == null) small(context.getString(R.string.insights_no_previous))
    }

    private fun section(titleRes: Int, names: List<String>) {
        val header = TextView(context).apply {
            text = context.getString(titleRes, names.size)
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
        }
        column.addView(header, params(top = 20))
        if (names.isEmpty()) {
            small(context.getString(R.string.insights_none))
            return
        }
        val list = TextView(context).apply {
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
            val shown = if (all) names else names.take(PREVIEW)
            list.text = shown.joinToString("\n") { "@$it" }
            more.visibility = if (all || names.size <= PREVIEW) View.GONE else View.VISIBLE
            more.text = context.getString(R.string.insights_show_all, names.size)
        }
        more.setOnClickListener { show(all = true) }
        show(all = false)
        column.addView(list, params(top = 6))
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

    private fun body(text: String) = column.addView(
        TextView(context).apply {
            this.text = text
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        },
        params(top = 10),
    )

    private fun small(text: String) = column.addView(
        TextView(context).apply {
            this.text = text
            setTextColor(dim)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.START
        },
        params(top = 8),
    )

    private fun params(top: Int) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val PREVIEW = 30
    }
}
