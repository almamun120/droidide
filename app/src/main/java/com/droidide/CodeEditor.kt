package com.droidide

import android.content.Context
import android.graphics.*
import android.text.*
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.EditText

class CodeEditor(c: Context) : EditText(c) {
    var ext = "py"
        set(v) { field = v; highlight() }
    private val gutterPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gutter = (44 * resources.displayMetrics.density).toInt()
    private val words = ("abstract and as async await bool break case catch char class const continue def defer " +
        "do double echo elif else end enum export extends false False final float fn for from fun func function " +
        "if impl import in include int interface let local long match mod module mut new nil None not null or " +
        "package private pub public require return self static std string struct switch then this throw true " +
        "True try type use using val var void when while with yield").replace(' ', '|')

    init {
        typeface = Typeface.MONOSPACE
        textSize = 14f
        gravity = Gravity.TOP
        setTextColor(Color.parseColor("#D6DEEB"))
        setBackgroundColor(Color.parseColor("#0F111A"))
        setPadding(gutter + 16, 16, 16, 16)
        setHorizontallyScrolling(true)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        addTextChangedListener(object : TextWatcher {
            var newLine = -1
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
                newLine = if (before == 0 && count == 1 && s[start] == '\n') start else -1
            }
            override fun afterTextChanged(s: Editable) {
                val at = newLine
                newLine = -1
                if (at >= 0) {
                    val prev = s.substring(0, at).substringAfterLast('\n')
                    var indent = prev.takeWhile { it == ' ' || it == '\t' }
                    if (prev.trimEnd().endsWith("{") || prev.trimEnd().endsWith(":")) indent += "    "
                    s.insert(at + 1, indent)
                }
                highlight()
            }
        })
    }

    private fun highlight() {
        val s = text ?: return
        s.getSpans(0, s.length, ForegroundColorSpan::class.java).forEach { s.removeSpan(it) }
        if (s.length > 20000) return
        val comment = when (ext) { "py", "rb", "sh" -> "#.*"; "lua" -> "--.*"; else -> "//.*|/\\*[\\s\\S]*?\\*/" }
        val regex = Regex("($comment)|(\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*')|\\b(\\d+(?:\\.\\d+)?)\\b|\\b($words)\\b")
        val colors = listOf("#637777", "#ADDB67", "#F78C6C", "#C792EA")
        for (m in regex.findAll(s)) {
            val g = (1..4).first { m.groups[it] != null }
            s.setSpan(ForegroundColorSpan(Color.parseColor(colors[g - 1])),
                m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        gutterPaint.color = Color.parseColor("#151824")
        canvas.drawRect(scrollX.toFloat(), scrollY.toFloat(), (scrollX + gutter).toFloat(),
            (scrollY + height).toFloat(), gutterPaint)
        gutterPaint.color = Color.parseColor("#5F7E97")
        gutterPaint.textSize = textSize * 0.8f
        gutterPaint.textAlign = Paint.Align.RIGHT
        for (i in 0 until lineCount)
            canvas.drawText("${i + 1}", (scrollX + gutter - 10).toFloat(), getLineBounds(i, null).toFloat(), gutterPaint)
    }
}
