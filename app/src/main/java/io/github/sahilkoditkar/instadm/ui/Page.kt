package io.github.sahilkoditkar.instadm.ui

import android.annotation.SuppressLint
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import io.github.sahilkoditkar.instadm.R

/** A full screen of its own over the app, with a Back arrow and a title. */
@SuppressLint("ViewConstructor")
open class Page(protected val look: Look, title: CharSequence, onBack: () -> Unit) : LinearLayout(look.context) {
    protected val header = look.row().apply {
        setPadding(look.dp(8), look.dp(6), look.dp(12), look.dp(6))
        addView(look.iconButton(R.drawable.ic_back, context.getString(R.string.back), onBack), LayoutParams(look.dp(48), look.dp(48)))
        fill(look.heading(title, 20f).apply { setPadding(look.dp(6), 0, 0, 0) })
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(look.bg)
        isClickable = true
        addView(header, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
}

/** A [Page] of rows: switches, choices and actions. */
@SuppressLint("ViewConstructor")
class RowsPage(look: Look, title: CharSequence, onBack: () -> Unit) : Page(look, title, onBack) {
    val rows = look.column().apply { setPadding(look.dp(20), 0, look.dp(20), look.dp(32)) }

    init {
        addView(ScrollView(context).apply { addView(rows) }, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    fun section(name: Int) = rows.add(
        look.text(context.getString(name), 14f, look.accent, strong = true).also {
            androidx.core.view.ViewCompat.setAccessibilityHeading(it, true)
        },
        look.dp(22),
    )

    private fun body(title: CharSequence, note: CharSequence?) = look.column().apply {
        add(look.text(title, 16f))
        note?.let { add(look.text(it, 13.5f, look.dim), look.dp(2)) }
    }

    fun action(title: CharSequence, note: CharSequence? = null, color: Int? = null, onClick: () -> Unit) {
        rows.add(look.row().apply {
            minimumHeight = look.dp(56)
            setPadding(0, look.dp(10), 0, look.dp(10))
            background = look.touchable()
            fill(body(title, note).also { b -> color?.let { (b.getChildAt(0) as TextView).setTextColor(it) } })
            if (color == null) addView(look.icon(R.drawable.ic_chevron, look.dim), LayoutParams(look.dp(20), look.dp(20)))
            setOnClickListener { onClick() }
            look.asButton(this)
        })
    }

    /** [onChange] answers whether the switch may really move. */
    fun switch(title: CharSequence, note: CharSequence, on: Boolean, onChange: (Boolean) -> Boolean) {
        rows.add(SwitchCompat(context).apply {
            text = android.text.SpannableStringBuilder(title).append("\n").append(note).apply {
                val from = title.length + 1
                setSpan(android.text.style.ForegroundColorSpan(look.dim), from, length, 0)
                setSpan(android.text.style.RelativeSizeSpan(0.85f), from, length, 0)
            }
            setTextColor(look.ink)
            textSize = 16f
            setLineSpacing(0f, 1.08f)
            minimumHeight = look.dp(56)
            switchPadding = look.dp(16)
            setPadding(0, look.dp(10), 0, look.dp(10))
            background = look.touchable()
            isChecked = on
            var quiet = false
            setOnCheckedChangeListener { _, checked ->
                if (!quiet && !onChange(checked)) { quiet = true; isChecked = !checked; quiet = false }
            }
        })
    }

    /** A line with a coloured dot: green works, orange may be broken, grey not used yet. */
    fun status(dot: Int, title: CharSequence, note: CharSequence) {
        rows.add(look.row().apply {
            setPadding(0, look.dp(9), 0, look.dp(9))
            addView(View(context).apply { background = look.round(dot, 5) }, LayoutParams(look.dp(10), look.dp(10)))
            fill(body(title, note).apply { setPadding(look.dp(14), 0, 0, 0) })
        })
    }

    fun note(text: CharSequence) = rows.add(look.text(text, 13.5f, look.dim), look.dp(10))
}

/**
 * One list of people with a search box. Rows are recycled, so thousands of
 * names open as fast as ten. Names are plain text on purpose: a tap doesn't
 * open anyone's profile, a long press copies the name.
 */
@SuppressLint("ViewConstructor")
class PeoplePage(
    look: Look,
    title: CharSequence,
    private val people: List<Pair<String, String?>>,
    onBack: () -> Unit,
    onCopy: (String) -> Unit,
) : Page(look, title, onBack) {
    private var shown = people
    private val empty = look.text(context.getString(R.string.search_none), 15f, look.dim).apply {
        setPadding(look.dp(20), look.dp(24), look.dp(20), 0)
        visibility = GONE
    }

    private class Row(val box: View, val picture: LinearLayout, val name: TextView, val note: TextView)

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(i: Int) = shown[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View {
            val row = old?.tag as? Row ?: run {
                val picture = look.row()
                val name = look.text("", 16f)
                val note = look.text("", 13.5f, look.dim)
                val box = look.row().apply {
                    minimumHeight = look.dp(56)
                    setPadding(look.dp(20), look.dp(6), look.dp(20), look.dp(6))
                    addView(picture, LayoutParams(look.dp(36), look.dp(36)))
                    fill(look.column().apply {
                        setPadding(look.dp(14), 0, 0, 0)
                        add(name)
                        add(note)
                    })
                }
                Row(box, picture, name, note).also { box.tag = it }
            }
            val (name, note) = shown[i]
            row.picture.background = look.Initial(name)
            row.name.text = name
            row.note.text = note.orEmpty()
            row.note.visibility = if (note == null) GONE else VISIBLE
            return row.box
        }
    }

    private val list = ListView(context).apply {
        divider = null
        isFastScrollEnabled = people.size > 60
        isVerticalScrollBarEnabled = true
        clipToPadding = false
        adapter = this@PeoplePage.adapter
        setOnItemLongClickListener { _, _, i, _ -> onCopy(shown[i].first); true }
    }

    init {
        header.addView(look.button(context.getString(R.string.copy_all), primary = false) {
            onCopy(shown.joinToString("\n") { it.first })
        })
        if (people.size > 8) {
            add(EditText(context).apply {
                id = R.id.people_search
                hint = context.getString(R.string.search_hint)
                setTextColor(look.ink)
                setHintTextColor(look.dim)
                textSize = 16f
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                background = look.round(look.surface, 24)
                minHeight = look.dp(48)
                setPadding(look.dp(18), 0, look.dp(18), 0)
                gravity = Gravity.CENTER_VERTICAL
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable) = filter(s.toString())
                })
            }, look.dp(4))
            (getChildAt(childCount - 1).layoutParams as LayoutParams).apply { marginStart = look.dp(16); marginEnd = look.dp(16); bottomMargin = look.dp(8) }
        }
        addView(empty)
        addView(list, LayoutParams(MATCH_PARENT, 0, 1f))
    }

    private fun filter(q: String) {
        val wanted = q.trim().removePrefix("@")
        shown = if (wanted.isEmpty()) people else people.filter { it.first.contains(wanted, ignoreCase = true) }
        empty.visibility = if (shown.isEmpty()) VISIBLE else GONE
        adapter.notifyDataSetChanged()
        list.setSelection(0)
    }
}
