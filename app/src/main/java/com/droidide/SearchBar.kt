package com.droidide

import android.content.Context
import android.graphics.Color
import android.text.style.BackgroundColorSpan
import android.widget.*
import java.util.regex.Matcher
import java.util.regex.Pattern

class SearchBar(c: Context, private val editor: CodeEditor) : LinearLayout(c) {
    private val find = input("খুঁজুন")
    private val replace = input("বদলে লিখুন")
    private val regex = check(".* Regex")
    private val case = check("Aa")
    private val words = check("Words")
    private val count = TextView(c).apply { setTextColor(Color.parseColor("#7DCFFF")); setPadding(16, 0, 0, 0) }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.parseColor("#252526"))
        visibility = GONE
        addView(line(find, button("↑") { step(false) }, button("↓") { step(true) }, button("✕") { close() }))
        addView(line(replace, button("বদলান") { replaceOne() }, button("সব") { replaceAll() }))
        addView(LinearLayout(c).apply { addView(regex); addView(case); addView(words); addView(count) })
    }

    private fun input(h: String) = EditText(context).apply {
        hint = h; textSize = 14f; setSingleLine()
        setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#BBBBBB"))
    }
    private fun check(t: String) = CheckBox(context).apply { text = t; setTextColor(Color.WHITE) }
    private fun button(t: String, action: () -> Unit) = TextView(context).apply {
        text = t; textSize = 16f; setTextColor(Color.WHITE); setPadding(28, 24, 28, 24)
        setOnClickListener { action() }
    }
    private fun line(field: EditText, vararg buttons: TextView) = LinearLayout(context).apply {
        addView(field, LayoutParams(0, -2, 1f))
        buttons.forEach { addView(it) }
    }

    fun toggle() { if (visibility == VISIBLE) close() else { visibility = VISIBLE; find.requestFocus() } }

    fun close() {
        clearMarks()
        visibility = GONE
        editor.requestFocus()
    }

    private fun clearMarks() {
        val s = editor.text
        s.getSpans(0, s.length, BackgroundColorSpan::class.java).forEach { s.removeSpan(it) }
    }

    private fun pattern(): Pattern? {
        val q = find.text.toString()
        if (q.isEmpty() || !editor.isEnabled) return null
        var flags = Pattern.MULTILINE
        if (!regex.isChecked) flags = flags or Pattern.LITERAL
        if (!case.isChecked) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        var source = q
        if (words.isChecked) {
            flags = flags and Pattern.LITERAL.inv()
            source = "\\b(?:" + (if (regex.isChecked) q else Pattern.quote(q)) + ")\\b"
        }
        return try { Pattern.compile(source, flags) } catch (e: Exception) { count.text = "ভুল regex"; null }
    }

    private fun matches(p: Pattern): List<IntRange> {
        val m = p.matcher(editor.text.toString())
        val found = mutableListOf<IntRange>()
        while (m.find()) found.add(m.start() until m.end())
        return found
    }

    private fun step(forward: Boolean) {
        clearMarks()
        val all = matches(pattern() ?: return)
        if (all.isEmpty()) { count.text = "পাওয়া যায়নি"; return }
        val a = editor.selectionStart
        val z = editor.selectionEnd
        var i = if (forward) all.indexOfFirst { it.first >= z && !(it.first == a && it.last + 1 == z) }
            else all.indexOfLast { it.first < a }
        if (i < 0) i = if (forward) 0 else all.lastIndex
        all.take(500).forEachIndexed { n, r ->
            if (n != i) mark(r, "#554A5A8A")
        }
        mark(all[i], "#AAE0AF68")
        editor.setSelection(all[i].first, all[i].last + 1)
        editor.bringPointIntoView(all[i].first)
        count.text = "${i + 1}/${all.size}"
    }

    private fun mark(r: IntRange, color: String) =
        editor.text.setSpan(BackgroundColorSpan(Color.parseColor(color)), r.first, r.last + 1, 33)

    // In regex mode $1, $2 refer to groups; otherwise the text is used as typed.
    private fun replacement() = replace.text.toString().let { if (regex.isChecked) it else Matcher.quoteReplacement(it) }

    private fun replaceOne() {
        val p = pattern() ?: return
        val m = p.matcher(editor.text.toString())
        val a = editor.selectionStart
        if (a >= 0 && m.find(a) && m.start() == a && m.end() == editor.selectionEnd) {
            try {
                val out = StringBuffer()
                m.appendReplacement(out, replacement())
                val new = out.substring(m.start())
                editor.text.replace(m.start(), m.end(), new)
                editor.setSelection(m.start() + new.length)
            } catch (e: Exception) { count.text = "রিপ্লেস লেখায় ভুল"; return }
        }
        step(true)
    }

    private fun replaceAll() {
        val p = pattern() ?: return
        clearMarks()
        val n = matches(p).size
        try {
            val new = p.matcher(editor.text.toString()).replaceAll(replacement())
            if (n > 0) editor.text.replace(0, editor.text.length, new)
            count.text = "$n টি বদলানো হয়েছে"
        } catch (e: Exception) { count.text = "রিপ্লেস লেখায় ভুল" }
    }
}
