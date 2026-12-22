package io.github.sahilkoditkar.instadm.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import io.github.sahilkoditkar.instadm.R

/**
 * The app's one set of colours, sizes and building blocks, so every native
 * screen looks and behaves the same. Colours come from res/values(-night),
 * read when this is created: make a new one after light/dark changes.
 */
class Look(val context: Context) {
    val bg = color(R.color.background)
    val surface = color(R.color.surface)
    val ink = color(R.color.bar_fg)
    val dim = color(R.color.bar_fg_dim)
    val line = color(R.color.bar_divider)
    val accent = color(R.color.accent)
    val accentSoft = color(R.color.accent_soft)
    val onAccent = color(R.color.on_accent)
    val good = color(R.color.good)
    val warn = color(R.color.warn)
    private val density = context.resources.displayMetrics.density
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private fun color(res: Int) = ContextCompat.getColor(context, res)
    fun dp(v: Int) = (v * density + 0.5f).toInt()

    fun text(s: CharSequence, sp: Float = 15f, color: Int = ink, strong: Boolean = false) = TextView(context).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (strong) typeface = medium
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    fun heading(s: CharSequence, sp: Float = 18f) = text(s, sp, ink, strong = true).also {
        ViewCompat.setAccessibilityHeading(it, true)
    }

    fun round(fill: Int, radiusDp: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        stroke?.let { setStroke(dp(1), it) }
    }

    /** A background that ripples when touched, over [fill]. */
    fun touchable(fill: Int = Color.TRANSPARENT, radiusDp: Int = 0): Drawable = RippleDrawable(
        ColorStateList.valueOf(ink and 0x00FFFFFF or 0x22000000),
        round(fill, radiusDp),
        round(Color.WHITE, radiusDp),
    )

    fun column(paddingDp: Int = 0) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(paddingDp)
        setPadding(p, p, p, p)
    }

    fun row() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun card(fill: Int = surface) = column(16).apply { background = round(fill, 16) }

    fun icon(res: Int, tint: Int = ink) = ImageView(context).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(tint)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun iconButton(res: Int, label: String, onClick: () -> Unit) = icon(res).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = label
        background = touchable(radiusDp = 24)
        scaleType = ImageView.ScaleType.CENTER
        setOnClickListener { onClick() }
        asButton(this)
    }

    /** Filled for the screen's main action, soft for the others. */
    fun button(label: CharSequence, primary: Boolean = true, onClick: () -> Unit) =
        text(label, 15f, if (primary) onAccent else accent, strong = true).apply {
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            background = touchable(if (primary) accent else accentSoft, 24)
            setOnClickListener { onClick() }
            asButton(this)
        }

    /** Says "button" in TalkBack for a view that isn't a Button. */
    fun asButton(v: View) = role(v, android.widget.Button::class.java.name)

    fun role(v: View, className: String) {
        v.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = className
            }
        }
    }

    /** Someone's initial on a colour of their own (the app never stores pictures). */
    fun avatar(name: String, sizeDp: Int = 36): View = View(context).apply {
        background = Initial(name)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    inner class Initial(name: String) : Drawable() {
        private val key = name.trimStart('@').lowercase()
        private val letter = key.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "•"
        private val night = Color.luminance(bg) < 0.5f
        private val hue = Math.floorMod(key.hashCode(), 12) * 30f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.HSVToColor(floatArrayOf(hue, if (night) 0.45f else 0.16f, if (night) 0.34f else 0.95f))
        }
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.HSVToColor(floatArrayOf(hue, if (night) 0.18f else 0.75f, if (night) 0.96f else 0.42f))
            textAlign = Paint.Align.CENTER
            typeface = medium
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), b.width() / 2f, fill)
            ink.textSize = b.height() * 0.44f
            canvas.drawText(letter, b.exactCenterX(), b.exactCenterY() - (ink.ascent() + ink.descent()) / 2, ink)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}

fun ViewGroup.add(v: View, top: Int = 0, width: Int = MATCH_PARENT, height: Int = WRAP_CONTENT) {
    addView(v, LinearLayout.LayoutParams(width, height).apply { topMargin = top })
}

fun LinearLayout.fill(v: View) {
    addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
}

/** Upright bars with a label under each and the number above; for months and weekdays. */
class BarChart(
    private val look: Look,
    private val bars: List<Pair<String, Int>>,
    private val highlight: Int = -1,
    spoken: String,
) : View(look.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
    }
    private val rect = RectF()

    init { contentDescription = spoken }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), look.dp(96) + (label.textSize * 2.6f).toInt())

    override fun onDraw(canvas: Canvas) {
        if (bars.isEmpty()) return
        val max = bars.maxOf { it.second }.coerceAtLeast(1)
        val slot = width.toFloat() / bars.size
        val wide = minOf(slot * 0.62f, look.dp(28).toFloat())
        val top = label.textSize * 1.3f
        val base = height - label.textSize * 1.5f
        val r = look.dp(4).toFloat()
        bars.forEachIndexed { i, (name, n) ->
            val slotAt = if (layoutDirection == LAYOUT_DIRECTION_RTL) bars.size - 1 - i else i
            val x = slot * (slotAt + 0.5f)
            val h = if (n == 0) look.dp(2).toFloat() else maxOf((base - top) * n / max, r)
            paint.color = if (n == 0) look.line else look.accent
            rect.set(x - wide / 2, base - h, x + wide / 2, base)
            canvas.drawRoundRect(rect, minOf(r, h / 2), minOf(r, h / 2), paint)
            label.color = look.dim
            label.isFakeBoldText = i == highlight
            canvas.drawText(name, x, height - label.textSize * 0.25f, label)
            if (n > 0) {
                label.color = look.ink
                canvas.drawText(n.toString(), x, base - h - label.textSize * 0.35f, label)
            }
        }
    }
}

/** A thin sideways bar, [share] of it filled. */
class Meter(private val look: Look, private val share: Float) : View(look.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), look.dp(6))

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        paint.color = look.line
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
        paint.color = look.accent
        val w = maxOf(width * share.coerceIn(0f, 1f), height.toFloat())
        val from = if (layoutDirection == LAYOUT_DIRECTION_RTL) width - w else 0f
        canvas.drawRoundRect(from, 0f, from + w, height.toFloat(), r, r, paint)
    }
}
