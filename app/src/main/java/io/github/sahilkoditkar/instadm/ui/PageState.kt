package io.github.sahilkoditkar.instadm.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import io.github.sahilkoditkar.instadm.R

/**
 * What covers the page while there's nothing to show: the outline of a chat
 * list while Instagram loads, or, if it can't be reached, what happened and
 * a way to try again (instead of the browser's own error page).
 */
@SuppressLint("ViewConstructor")
class PageState(private val look: Look, onRetry: () -> Unit) : FrameLayout(look.context) {
    enum class Show { NOTHING, LOADING, OFFLINE, TROUBLE }

    private val skeleton = Skeleton()
    private val title = look.heading("", 20f).apply { textAlignment = TEXT_ALIGNMENT_CENTER }
    private val body = look.text("", 15f, look.dim).apply { textAlignment = TEXT_ALIGNMENT_CENTER }
    private val problem = look.column(32).apply {
        gravity = Gravity.CENTER
        addView(FrameLayout(context).apply {
            background = look.round(look.accentSoft, 36)
            addView(look.icon(R.drawable.ic_offline, look.accent), LayoutParams(look.dp(32), look.dp(32), Gravity.CENTER))
        }, android.widget.LinearLayout.LayoutParams(look.dp(72), look.dp(72)))
        add(title, look.dp(20))
        add(body, look.dp(8))
        add(look.button(context.getString(R.string.try_again)) { onRetry() }, look.dp(24), width = WRAP_CONTENT)
    }

    var showing = Show.NOTHING
        private set

    init {
        setBackgroundColor(look.bg)
        isClickable = true // touches don't reach the page under it
        addView(skeleton, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(problem, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        show(Show.NOTHING)
    }

    fun show(what: Show) {
        val was = showing
        showing = what
        animate().cancel()
        if (what == Show.NOTHING) {
            skeleton.pulse(false)
            if (was != Show.NOTHING && isAttachedToWindow) {
                animate().alpha(0f).setDuration(160).withEndAction { visibility = GONE }.start()
            } else visibility = GONE
            return
        }
        alpha = 1f
        visibility = VISIBLE
        val loading = what == Show.LOADING
        skeleton.visibility = if (loading) VISIBLE else GONE
        skeleton.pulse(loading)
        problem.visibility = if (loading) GONE else VISIBLE
        if (!loading) {
            title.setText(if (what == Show.OFFLINE) R.string.offline_title else R.string.trouble_title)
            body.setText(if (what == Show.OFFLINE) R.string.offline_body else R.string.trouble_body)
            problem.announceForAccessibility(title.text)
        }
    }

    /** Grey shapes where the chats will be. */
    private inner class Skeleton : View(look.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.line }
        private val r = RectF()
        private var pulse: ValueAnimator? = null

        init { contentDescription = context.getString(R.string.loading) }

        fun pulse(on: Boolean) {
            pulse?.cancel()
            pulse = null
            alpha = 1f
            // Off with the phone's "Remove animations" setting.
            if (on && ValueAnimator.areAnimatorsEnabled()) {
                pulse = ValueAnimator.ofFloat(1f, 0.45f).apply {
                    duration = 800
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    addUpdateListener { alpha = it.animatedValue as Float }
                    start()
                }
            }
        }

        override fun onDetachedFromWindow() { pulse?.cancel(); super.onDetachedFromWindow() }

        private fun bar(c: Canvas, x: Int, y: Int, w: Float, h: Int) {
            r.set(look.dp(x).toFloat(), look.dp(y).toFloat(), look.dp(x) + w, look.dp(y + h).toFloat())
            c.drawRoundRect(r, look.dp(h) / 2f, look.dp(h) / 2f, paint)
        }

        override fun onDraw(canvas: Canvas) {
            bar(canvas, 20, 20, width * 0.34f, 18)
            var y = 66
            var i = 0
            while (look.dp(y) < height) {
                canvas.drawCircle(look.dp(48).toFloat(), look.dp(y + 28).toFloat(), look.dp(28).toFloat(), paint)
                bar(canvas, 90, y + 12, width * (0.28f + (i * 7 % 4) * 0.05f), 12)
                bar(canvas, 90, y + 33, width * (0.44f + (i * 5 % 3) * 0.08f), 10)
                y += 74
                i++
            }
        }
    }
}

/** A short message above the bar that goes by itself; replaces system toasts for page blocks. */
@SuppressLint("ViewConstructor")
class Notice(private val look: Look) : FrameLayout(look.context) {
    private val label = look.text("", 14f, look.bg, strong = true).apply {
        gravity = Gravity.CENTER
        setPadding(look.dp(18), look.dp(11), look.dp(18), look.dp(11))
        background = look.round(look.ink, 22)
        elevation = look.dp(4).toFloat()
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val hide = Runnable { label.animate().alpha(0f).setDuration(160).withEndAction { visibility = GONE }.start() }

    init {
        visibility = GONE
        setPadding(look.dp(20), 0, look.dp(20), look.dp(16))
        addView(label, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM))
    }

    fun show(text: CharSequence) {
        removeCallbacks(hide)
        label.animate().cancel()
        visibility = VISIBLE
        label.text = text
        label.alpha = 0f
        label.animate().alpha(1f).setDuration(160).start()
        postDelayed(hide, 2_600L + text.length * 25L)
    }
}
