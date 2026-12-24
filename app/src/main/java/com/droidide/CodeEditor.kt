package com.droidide

import android.content.Context
import android.graphics.*
import android.text.*
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.EditText

class CodeEditor(c: Context) : EditText(c) {
    var onCursor: (() -> Unit)? = null
    override fun onSelectionChanged(a: Int, b: Int) { super.onSelectionChanged(a, b); onCursor?.invoke() }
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
        setTextColor(Color.parseColor("#D4D4D4"))
        setBackgroundColor(Color.parseColor("#1E1E1E"))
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
        val colors = listOf("#6A9955", "#CE9178", "#B5CEA8", "#569CD6")
        for (m in regex.findAll(s)) {
            val g = (1..4).first { m.groups[it] != null }
            s.setSpan(ForegroundColorSpan(Color.parseColor(colors[g - 1])),
                m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private var panning = false
    private var downX = 0f
    private var downY = 0f
    private val fling = android.widget.OverScroller(c)
    private var speed: android.view.VelocityTracker? = null
    private var lastX = 0f
    private var lastY = 0f
    private var bar = 0 // 1 = vertical thumb held, 2 = horizontal thumb held
    private fun px(v: Int) = v * resources.displayMetrics.density

    private fun maxX(): Int {
        val l = layout ?: return 0
        var w = 0f
        for (i in 0 until l.lineCount) w = maxOf(w, l.getLineWidth(i))
        return maxOf(0, w.toInt() + totalPaddingLeft + totalPaddingRight - width)
    }
    private fun maxY() = maxOf(0, (layout?.height ?: 0) + totalPaddingTop + totalPaddingBottom - height)

    private fun moveTo(x: Float, y: Float) = scrollTo(x.toInt().coerceIn(0, maxX()), y.toInt().coerceIn(0, maxY()))

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        val action = e.actionMasked
        val end = action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            panning = false
            fling.forceFinished(true)
            downX = e.x
            downY = e.y
            speed?.recycle()
            speed = android.view.VelocityTracker.obtain()
            bar = when {
                e.x > width - px(24) && maxY() > 0 -> 1
                e.y > height - px(24) && maxX() > 0 -> 2
                else -> 0
            }
            if (bar != 0) parent.requestDisallowInterceptTouchEvent(true)
        }
        if (bar != 0) {
            if (bar == 1) moveTo(scrollX.toFloat(), e.y / height * maxY())
            else moveTo((e.x - gutter) / (width - gutter) * maxX(), scrollY.toFloat())
            if (end) bar = 0
            return true
        }
        speed?.addMovement(e)
        // Handle one-finger scrolling here: the built-in one limits X by the visible lines only.
        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        val dragged = action == android.view.MotionEvent.ACTION_MOVE &&
            (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop) &&
            e.eventTime - e.downTime < android.view.ViewConfiguration.getLongPressTimeout()
        if (e.pointerCount >= 2 || panning || dragged) {
            // Average of all fingers, skipping one that is just lifting.
            val lifted = if (action == android.view.MotionEvent.ACTION_POINTER_UP) e.actionIndex else -1
            var x = 0f
            var y = 0f
            var n = 0
            for (i in 0 until e.pointerCount) if (i != lifted) { x += e.getX(i); y += e.getY(i); n++ }
            x /= n
            y /= n
            if (!panning) {
                panning = true
                val cancel = android.view.MotionEvent.obtain(e)
                cancel.action = android.view.MotionEvent.ACTION_CANCEL
                super.onTouchEvent(cancel)
                cancel.recycle()
                parent.requestDisallowInterceptTouchEvent(true)
            } else if (action == android.view.MotionEvent.ACTION_MOVE) {
                moveTo(scrollX + lastX - x, scrollY + lastY - y)
            }
            lastX = x
            lastY = y
            if (end) {
                panning = false
                if (action == android.view.MotionEvent.ACTION_UP) speed?.let {
                    it.computeCurrentVelocity(1000)
                    fling.fling(scrollX, scrollY, -it.xVelocity.toInt(), -it.yVelocity.toInt(), 0, maxX(), 0, maxY())
                    postInvalidateOnAnimation()
                }
            }
            return true
        }
        return super.onTouchEvent(e)
    }

    override fun computeScroll() {
        super.computeScroll()
        // fling is still null while the parent class is being constructed
        @Suppress("UNNECESSARY_SAFE_CALL")
        if (fling?.computeScrollOffset() == true) {
            scrollTo(fling.currX, fling.currY)
            postInvalidateOnAnimation()
        }
    }

    private fun drawBars(canvas: Canvas) {
        gutterPaint.color = Color.parseColor("#997AA2F7")
        val mx = maxX()
        val my = maxY()
        if (my > 0) {
            val h = maxOf(px(40), height.toFloat() * height / (height + my))
            val y = scrollY + (height - h) * scrollY.coerceIn(0, my) / my
            val x = (scrollX + width).toFloat()
            canvas.drawRoundRect(x - px(8), y, x - px(2), y + h, px(3), px(3), gutterPaint)
        }
        if (mx > 0) {
            val track = (width - gutter).toFloat()
            val w = maxOf(px(40), track * track / (track + mx))
            val x = scrollX + gutter + (track - w) * scrollX.coerceIn(0, mx) / mx
            val y = (scrollY + height).toFloat()
            canvas.drawRoundRect(x, y - px(8), x + w, y - px(2), px(3), px(3), gutterPaint)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        gutterPaint.color = Color.parseColor("#1E1E1E")
        canvas.drawRect(scrollX.toFloat(), scrollY.toFloat(), (scrollX + gutter).toFloat(),
            (scrollY + height).toFloat(), gutterPaint)
        gutterPaint.color = Color.parseColor("#858585")
        gutterPaint.textSize = textSize * 0.8f
        gutterPaint.textAlign = Paint.Align.RIGHT
        for (i in 0 until lineCount)
            canvas.drawText("${i + 1}", (scrollX + gutter - 10).toFloat(), getLineBounds(i, null).toFloat(), gutterPaint)
        drawBars(canvas)
    }
}
