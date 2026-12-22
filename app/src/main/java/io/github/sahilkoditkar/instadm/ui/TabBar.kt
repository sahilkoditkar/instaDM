package io.github.sahilkoditkar.instadm.ui

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.sahilkoditkar.instadm.R
import io.github.sahilkoditkar.instadm.UrlPolicy.Tab

/** The native bar under the page: Messages (with an unread count), Insights, Profile. */
@SuppressLint("ViewConstructor")
class TabBar(private val look: Look, onTab: (Tab) -> Unit, onMenu: () -> Unit) : LinearLayout(look.context) {
    private class Item(val box: View, val icon: ImageView, val label: TextView)
    private val items = mutableMapOf<Tab, Item>()
    private val badge = look.text("", 11f, look.onAccent, strong = true).apply {
        gravity = Gravity.CENTER
        minWidth = look.dp(18)
        setPadding(look.dp(5), 0, look.dp(5), look.dp(1))
        background = look.round(look.accent, 9)
        visibility = View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var selected: Tab? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(look.bg)
        addView(View(context).apply { setBackgroundColor(look.line) }, LayoutParams(MATCH_PARENT, 1))
        val row = look.row()
        listOf(
            Triple(Tab.MESSAGES, R.drawable.ic_tab_messages, R.string.tab_messages),
            Triple(Tab.INSIGHTS, R.drawable.ic_tab_insights, R.string.tab_insights),
            Triple(Tab.PROFILE, R.drawable.ic_tab_profile, R.string.tab_profile),
        ).forEach { (tab, icon, name) ->
            val image = look.icon(icon)
            val label = look.text(context.getString(name), 12f).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val top = FrameLayout(context).apply {
                addView(image, FrameLayout.LayoutParams(look.dp(24), look.dp(24), Gravity.CENTER_HORIZONTAL))
                if (tab == Tab.MESSAGES) {
                    addView(badge, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL).apply {
                        marginStart = look.dp(22)
                    })
                }
            }
            val box = look.column().apply {
                gravity = Gravity.CENTER
                minimumHeight = look.dp(58) // grows with large text
                setPadding(0, look.dp(7), 0, look.dp(6))
                background = look.touchable()
                contentDescription = context.getString(name)
                addView(top, LayoutParams(look.dp(64), WRAP_CONTENT))
                addView(label, LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = look.dp(2) })
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onTab(tab)
                }
                if (tab == Tab.PROFILE) setOnLongClickListener { onMenu(); true }
                accessibilityDelegate = object : AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = "android.widget.TabWidget"
                        info.isSelected = tab == selected
                        if (tab == Tab.PROFILE) info.addAction(
                            AccessibilityNodeInfo.AccessibilityAction(
                                AccessibilityNodeInfo.ACTION_LONG_CLICK, context.getString(R.string.settings_title),
                            ),
                        )
                    }
                }
            }
            row.addView(box, LayoutParams(0, MATCH_PARENT, 1f))
            items[tab] = Item(box, image, label)
        }
        addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun select(tab: Tab?) {
        selected = tab
        items.forEach { (t, item) ->
            val on = t == tab
            val color = if (on) look.accent else look.dim
            item.box.isSelected = on
            item.icon.imageTintList = ColorStateList.valueOf(color)
            item.label.setTextColor(color)
            item.label.typeface = Typeface.create(if (on) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        }
    }

    fun unread(n: Int) {
        badge.visibility = if (n > 0) View.VISIBLE else View.GONE
        badge.text = if (n > 99) "99+" else n.toString()
        items.getValue(Tab.MESSAGES).box.contentDescription = context.getString(R.string.tab_messages) +
            if (n > 0) ", " + resources.getQuantityString(R.plurals.unread_chats, n, n) else ""
    }
}
