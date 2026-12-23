package com.droidide

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.view.*
import android.view.animation.DecelerateInterpolator
import android.widget.*
import org.json.*

private const val PERM = "com.termux.permission.RUN_COMMAND"
private const val BASH = "/data/data/com.termux/files/usr/bin/bash"
data class Lang(val name: String, val ext: String, val install: String, val build: String, val run: String)

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("ide", MODE_PRIVATE) }
    private val calls = mutableMapOf<Int, (String, String, Int) -> Unit>()
    private var nextId = (System.currentTimeMillis() % 100000).toInt()
    private var file = ""
    private var saved = ""
    private var loaded = false
    private var cwd = ""
    private var entries = listOf<Pair<Boolean, String>>()
    private val expanded = mutableSetOf<String>()

    private lateinit var editor: CodeEditor
    private lateinit var search: SearchBar
    private lateinit var header: TextView
    private lateinit var output: TextView
    private lateinit var tree: LinearLayout
    private lateinit var outline: LinearLayout
    private lateinit var scrim: View
    private lateinit var stdin: EditText
    private val panels = mutableMapOf<String, View>()
    private val handles = mutableMapOf<String, View>()

    private val langs = mutableListOf(
        Lang("Python", "py", "python", "", "python {file}"),
        Lang("JavaScript", "js", "nodejs", "", "node {file}"),
        Lang("C", "c", "clang", "clang -Wall {file} -o {name}", "./{name}"),
        Lang("C++", "cpp", "clang", "clang++ -Wall {file} -o {name}", "./{name}"),
        Lang("Java", "java", "openjdk-17", "javac {file}", "java {file}"),
        Lang("Kotlin", "kt", "kotlin openjdk-17", "kotlinc {file} -include-runtime -d {name}.jar", "java -jar {name}.jar"),
        Lang("Go", "go", "golang", "go build -o {name} {file}", "./{name}"),
        Lang("Rust", "rs", "rust", "rustc {file} -o {name}", "./{name}"),
        Lang("PHP", "php", "php", "", "php {file}"),
        Lang("Ruby", "rb", "ruby", "", "ruby {file}")
    )

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val r = i.getBundleExtra("result") ?: return
            val err = listOf("stderr", "errmsg").mapNotNull { r.getString(it) }.filter { it.isNotEmpty() }.joinToString("\n")
            calls.remove(i.getIntExtra("id", 0))?.invoke(r.getString("stdout") ?: "", err, r.getInt("exitCode", -1))
        }
    }

    // ---------- Termux ----------
    private fun workDir() = prefs.getString("workdir", "~/droidide/workspace")!!

    private fun termux(script: String, vararg args: String, terminal: Boolean = false,
                       done: (String, String, Int) -> Unit = { _, e, c -> if (c != 0) toast(e) }) {
        if (checkSelfPermission(PERM) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(PERM), 1)
            return
        }
        val full = "w=\$1; w=\"\${w/#\\~/\$HOME}\"; mkdir -p \"\$w\" && cd \"\$w\" || exit 9; shift; " + script +
            if (terminal) "; echo; read -p 'Press Enter to close...'" else ""
        val intent = Intent("com.termux.RUN_COMMAND")
            .setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", BASH)
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", full, "ide", workDir(), *args))
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", !terminal)
            .putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        if (!terminal) {
            val id = ++nextId
            calls[id] = done
            val flags = PendingIntent.FLAG_ONE_SHOT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            intent.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", PendingIntent.getBroadcast(this, id,
                Intent("com.droidide.RESULT").setPackage(packageName).putExtra("id", id), flags))
        }
        try {
            checkNotNull(startService(intent)) { "Termux পাওয়া যায়নি" }
        } catch (e: Exception) { toast("ত্রুটি: ${e.message}") }
    }

    // ---------- Files ----------
    private fun refreshTree() {
        termux("find . -mindepth 1 -maxdepth 6 \\( -name .git -o -name node_modules \\) " +
        "-prune -o -printf '%y %P\\n' | head -800") { out, err, _ ->
        if (out.isEmpty() && err.isNotEmpty()) toast(err)
        entries = out.lines().filter { it.length > 2 }.map { (it[0] == 'd') to it.substring(2) }.sortedBy { (dir, path) ->
            val parts = path.split('/')
            parts.mapIndexed { i, p -> (if (i < parts.lastIndex || dir) "0" else "1") + p }.joinToString("\u0001")
        }
        drawTree()
    }
    }

    private fun drawTree() {
        tree.removeAllViews()
        tree.addView(label("📍 ${workDir()}", "#7A88B8").apply { textSize = 12f })
        for ((dir, path) in entries) {
            val parts = path.split('/')
            if ((1 until parts.size).any { parts.take(it).joinToString("/") !in expanded }) continue
            val icon = if (!dir) "📄" else if (path in expanded) "▾ 📂" else "▸ 📁"
            tree.addView(label("$icon ${parts.last()}", if (path == file) "#7DCFFF" else "#D5DBF5").apply {
                setPadding(dp(12 + 16 * (parts.size - 1)), dp(9), dp(8), dp(9))
                setOnClickListener {
                    if (!dir) { openFile(path); hide() }
                    else { if (!expanded.remove(path)) expanded.add(path); drawTree() }
                }
                setOnLongClickListener { fileMenu(dir, path); true }
            })
        }
    }

    private fun fileMenu(dir: Boolean, path: String) {
        val items = mutableListOf("✏ রিনেম / সরান", "🗑 মুছুন")
        if (dir) items.addAll(listOf("📄 ভেতরে নতুন ফাইল", "📁 ভেতরে নতুন ফোল্ডার"))
        AlertDialog.Builder(this).setTitle(path).setItems(items.toTypedArray()) { _, i ->
            when (i) {
                0 -> ask("নতুন নাম", path) { new ->
                    save()
                    termux("[ ! -e \"\$2\" ] && mv -- \"\$1\" \"\$2\" || { echo 'রিনেম হয়নি' >&2; exit 1; }", path, new) { _, e, c ->
                        if (c != 0) toast(e)
                        else if (file == path || file.startsWith("$path/")) { file = new + file.removePrefix(path); header.text = file }
                        refreshTree()
                    }
                }
                1 -> AlertDialog.Builder(this).setMessage("$path স্থায়ীভাবে মুছবেন?")
                    .setPositiveButton("মুছুন") { _, _ ->
                        termux("rm -rf -- \"\$1\"", path) { _, _, _ ->
                            if (file == path || file.startsWith("$path/")) closeFile()
                            refreshTree()
                        }
                    }.setNegativeButton("বাতিল", null).show()
                else -> create(i == 3, "$path/")
            }
        }.show()
    }

    private fun create(folder: Boolean, prefix: String = "") {
        ask(if (folder) "নতুন ফোল্ডার" else "নতুন ফাইল", prefix) { p ->
        val cmd = if (folder) "mkdir -p -- \"\$1\"" else "mkdir -p -- \"\$(dirname -- \"\$1\")\" && touch -- \"\$1\""
        termux(cmd, p) { _, e, c ->
            if (c != 0) toast(e) else if (!folder) { openFile(p); hide() }
            refreshTree()
        }
    }
    }

    private fun closeFile() {
        file = ""; loaded = false; saved = ""
        editor.setText(""); editor.isEnabled = false
        header.text = "ফাইল বাছুন"
    }

    private fun openFile(path: String) {
        if (path == file && loaded) return
        save()
        closeFile()
        file = path
        header.text = "⏳ $path"
        termux("[ \$(stat -c%s -- \"\$1\") -le 80000 ] || { echo 'ফাইলটি বেশি বড়' >&2; exit 3; }; cat -- \"\$1\"", path) { out, e, c ->
            if (file != path) return@termux
            if (c != 0) { toast(e); closeFile(); return@termux }
            editor.ext = path.substringAfterLast('.')
            editor.setText(out)
            editor.isEnabled = true
            saved = out; loaded = true
            header.text = path
            prefs.edit().putString("last", path).apply()
        }
    }

    // Saves only a fully loaded and changed file, so a failed read can't wipe it.
    private fun save() {
        val text = editor.text.toString()
        if (!loaded || text == saved) return
        val path = file
        termux("printf '%s' \"\$2\" > \"\$1\"", path, text) { _, e, c ->
            if (c != 0) toast(e) else if (file == path) saved = text
        }
    }

    private fun browse(path: String) {
        termux("p=\$1; p=\"\${p/#\\~/\$HOME}\"; cd \"\$p\" 2>/dev/null || cd \"\$HOME\"; pwd; ls -1Ap | grep /\$", path) { out, _, _ ->
            val lines = out.lines().filter { it.isNotEmpty() }
            val here = lines.firstOrNull() ?: return@termux toast("ফোল্ডার পড়া যায়নি")
            val items = listOf("⬆ ওপরে", "🏠 Termux হোম", "📱 ফোন স্টোরেজ") + lines.drop(1).map { "📁 $it" }
            AlertDialog.Builder(this).setTitle(here)
                .setItems(items.toTypedArray()) { _, i ->
                    browse(when (i) {
                        0 -> here.substringBeforeLast('/').ifEmpty { "/" }
                        1 -> "~"
                        2 -> "/sdcard"
                        else -> "${here.trimEnd('/')}/${lines[i - 2].trimEnd('/')}"
                    })
                }
                .setPositiveButton("এটি বাছুন") { _, _ ->
                    save(); closeFile(); expanded.clear(); cwd = ""
                    prefs.edit().putString("workdir", here).apply()
                    refreshTree()
                    show("left")
                }
                .setNegativeButton("বাতিল", null).show()
        }
    }

    // ---------- Build and run ----------
    private fun lang() = langs.lastOrNull { it.ext == file.substringAfterLast('.') }
    private fun key(k: String) = "$k:${workDir()}:${file.substringAfterLast('.')}"
    private fun param(k: String, def: String) = prefs.getString(key(k), def)!!

    private fun runTask(build: Boolean, terminal: Boolean = false) {
        if (!loaded) return toast("আগে একটি ফাইল খুলুন")
        fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
        val base = file.substringBeforeLast('.')
        fun fill(s: String) = s.replace("{file}", q(file)).replace("./{name}", q("./$base")).replace("{name}", q(base))
        val b = fill(param("build", lang()?.build ?: ""))
        var r = fill(param("run", lang()?.run ?: ""))
        if (r.isNotBlank()) r += " " + param("args", "")
        val first = !build && param("auto", "yes") == "yes" && b.isNotBlank()
        val cmd = if (build) b else if (first) "$b && $r" else r
        if (cmd.isBlank()) return toast(if (build) "এই ফাইলে বিল্ড কমান্ড নেই" else "রান কমান্ড সেট করুন")
        val text = editor.text.toString()
        val script = "printf '%s' \"\$2\" > \"\$1\"; c=\$3; " +
            if (terminal) "eval \"\$c\"" else "printf '%s' \"\$4\" | timeout \"\$5\" bash -c \"\$c\""
        saved = text
        if (!terminal) {
            open("bottom")
            output.append("\n${if (build) "🔨 বিল্ড" else "▶ রান"}: $file\n")
        }
        termux(script, file, text, cmd, stdin.text.toString(), param("time", "60"), terminal = terminal) { out, e, c ->
            output.append("$out$e\n${if (c == 0) "✔ সফল" else "✖ exit $c"}\n")
        }
    }

    private fun params() {
        if (!loaded) return toast("আগে একটি ফাইল খুলুন")
        val rows = listOf(
            Triple("build", "বিল্ড কমান্ড", lang()?.build ?: ""), Triple("run", "রান কমান্ড", lang()?.run ?: ""),
            Triple("args", "প্রোগ্রাম আর্গুমেন্ট", ""), Triple("time", "টাইমআউট (সেকেন্ড)", "60"))
        val inputs = rows.map { field(it.second).apply { setText(param(it.first, it.third)) } }
        val auto = CheckBox(this).apply { text = "রানের আগে বিল্ড করুন"; isChecked = param("auto", "yes") == "yes" }
        val box = column(label("{file} = ফাইল, {name} = এক্সটেনশন ছাড়া নাম", "#7A88B8"))
        rows.forEachIndexed { i, row -> box.addView(label(row.second)); box.addView(inputs[i]) }
        box.addView(auto)
        AlertDialog.Builder(this).setTitle("Build / Run প্যারামিটার").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("সেভ") { _, _ ->
                val e = prefs.edit()
                rows.forEachIndexed { i, row -> e.putString(key(row.first), inputs[i].text.toString()) }
                e.putString(key("auto"), if (auto.isChecked) "yes" else "no").apply()
            }
            .setNeutralButton("ডিফল্ট") { _, _ ->
                val e = prefs.edit()
                (rows.map { it.first } + "auto").forEach { e.remove(key(it)) }
                e.apply()
            }.show()
    }

    private fun addPack() {
        val f = listOf("নাম (Lua)", "এক্সটেনশন (lua)", "প্যাকেজ (lua54)", "বিল্ড কমান্ড (ঐচ্ছিক)", "রান (lua5.4 {file})").map { field(it) }
        AlertDialog.Builder(this).setTitle("নতুন প্যাক").setView(column(*f.toTypedArray()))
            .setPositiveButton("যোগ করুন") { _, _ ->
                val v = f.map { it.text.toString().trim() }
                if (listOf(v[0], v[1], v[2], v[4]).any { it.isEmpty() }) return@setPositiveButton toast("সব ঘর পূরণ করুন")
                val all = JSONArray(prefs.getString("packs", "[]")).put(JSONArray(v))
                prefs.edit().putString("packs", all.toString()).apply()
                save(); recreate()
            }.show()
    }

    // ---------- UI helpers ----------
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t.ifBlank { "কাজটি হয়নি" }, Toast.LENGTH_LONG).show()
    private fun shape(c: String, r: Int = 12) = GradientDrawable().apply { setColor(Color.parseColor(c)); cornerRadius = dp(r).toFloat() }

    private fun label(t: String, c: String = "#D5DBF5") = TextView(this).apply {
        text = t; textSize = 14f; setTextColor(Color.parseColor(c)); setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun chip(t: String, bg: String = "#24283B", action: () -> Unit) = label(t).apply {
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(9), dp(12), dp(9))
        background = shape(bg)
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        setOnClickListener { action() }
    }

    private fun row(vararg v: View) = HorizontalScrollView(this).apply {
        addView(LinearLayout(context).apply { v.forEach { addView(it) } })
    }

    private fun column(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        v.forEach { addView(it) }
    }

    private fun scroll(v: View, wide: Boolean = false): View {
        val vertical = ScrollView(this).apply { addView(v); isScrollbarFadingEnabled = false }
        val outer = if (!wide) vertical else HorizontalScrollView(this).apply {
            addView(vertical); isFillViewport = true; isScrollbarFadingEnabled = false
        }
        outer.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        return outer
    }

    private fun field(h: String) = EditText(this).apply { hint = h; textSize = 14f; setSingleLine() }

    private fun ask(title: String, initial: String, ok: (String) -> Unit) {
        val input = field(title).apply { setText(initial); setSelection(initial.length) }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton("ঠিক আছে") { _, _ ->
                val v = input.text.toString().trim().trimEnd('/')
                if (v.isEmpty() || v.startsWith("/") || v.split('/').contains("..")) toast("সঠিক নাম দিন") else ok(v)
            }.setNegativeButton("বাতিল", null).show()
    }

    // ---------- Sliding panels ----------
    private fun horizontal(k: String) = k == "left" || k == "right"
    private fun sign(k: String) = if (k == "left" || k == "top") 1f else -1f
    private fun size(k: String) = panels[k]!!.layoutParams.let { if (horizontal(k)) it.width else it.height }.toFloat()
    private fun isOpen(k: String) = panels[k]!!.visibility == View.VISIBLE

    private fun follow() {
        var shade = 0f
        panels.forEach { (k, p) ->
            val moved = if (horizontal(k)) p.translationX else p.translationY
            val shown = if (isOpen(k)) size(k) - Math.abs(moved) else 0f
            if (isOpen(k)) shade = shown / size(k)
            handles[k]?.translationX = sign(k) * shown
        }
        val covered = isOpen("top") || isOpen("bottom")
        handles.values.forEach { it.visibility = if (covered) View.GONE else View.VISIBLE }
        scrim.alpha = shade
        scrim.visibility = if (shade > 0f) View.VISIBLE else View.GONE
    }

    private fun place(k: String, f: Float) {
        val off = -sign(k) * (1 - f) * size(k)
        if (horizontal(k)) panels[k]!!.translationX = off else panels[k]!!.translationY = off
        follow()
    }

    private fun prepare(k: String, f: Float) {
        panels.forEach { (other, p) -> p.animate().cancel(); if (other != k) p.visibility = View.GONE }
        currentFocus?.clearFocus()
        if (k == "left") refreshTree()
        if (k == "right") refreshOutline()
        panels[k]!!.visibility = View.VISIBLE
        place(k, f)
    }

    private fun settle(k: String, open: Boolean) {
        val p = panels[k]!!
        val end = if (open) 0f else -sign(k) * size(k)
        val a = p.animate().setDuration(300).setInterpolator(DecelerateInterpolator(2f))
        if (horizontal(k)) a.translationX(end) else a.translationY(end)
        a.setUpdateListener { follow() }.withEndAction { if (!open) p.visibility = View.GONE; follow() }
    }

    private fun open(k: String) { if (!isOpen(k)) { prepare(k, 0f); settle(k, true) } }
    private fun show(k: String) { if (isOpen(k)) settle(k, false) else open(k) }
    private fun hide() = panels.keys.filter { isOpen(it) }.forEach { settle(it, false) }

    private fun drag(grip: View, k: String) {
        var down = 0f
        var start = 0f
        var f = 0f
        var moved = false
        grip.setOnTouchListener { _, e ->
            val pos = if (horizontal(k)) e.rawX else e.rawY
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { down = pos; moved = false; start = if (isOpen(k)) 1f else 0f; f = start }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && Math.abs(pos - down) > ViewConfiguration.get(this).scaledTouchSlop) { moved = true; prepare(k, start) }
                    if (moved) { f = (start + sign(k) * (pos - down) / size(k)).coerceIn(0f, 1f); place(k, f) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (moved) settle(k, if (start == 0f) f > 0.25f else f > 0.75f)
                    else if (e.actionMasked == MotionEvent.ACTION_UP) show(k)
            }
            true
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { when {
            panels.keys.any { isOpen(it) } -> hide()
            search.visibility == View.VISIBLE -> search.close()
            else -> super.onBackPressed()
        }
     }

    private fun refreshOutline() {
        outline.removeAllViews()
        val pattern = Regex("^\\s*(?:(?:public|private|static|async|pub)\\s+)*(def|class|function|fun|func|fn|struct)\\b.*")
        var offset = 0
        editor.text.toString().split("\n").forEachIndexed { n, line ->
            val at = offset
            if (pattern.matches(line)) outline.addView(label("${n + 1}: ${line.trim().take(40)}").apply {
                setOnClickListener { hide(); editor.requestFocus(); editor.setSelection(at) }
            })
            offset += line.length + 1
        }
    }

    // ---------- Screen ----------
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val packs = JSONArray(prefs.getString("packs", "[]"))
        for (i in 0 until packs.length()) packs.getJSONArray(i).let {
            langs.add(Lang(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4)))
        }
        val filter = IntentFilter("com.droidide.RESULT")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, filter)
        window.statusBarColor = Color.parseColor("#16161E")
        window.navigationBarColor = Color.parseColor("#16161E")

        editor = CodeEditor(this)
        header = label("", "#7DCFFF").apply { textSize = 15f; setSingleLine(); layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        search = SearchBar(this, editor)
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            addView(chip("☰") { show("left") })
            addView(header)
            addView(chip("🔨", "#7A5C1E") { runTask(true) })
            addView(chip("▶", "#2E6B45") { runTask(false) })
            addView(chip("🔍") { search.toggle() })
            addView(chip("⚙") { show("top") })
        }
        val bottomGrip = chip("▲  ফলাফল ও শেল", "#2F3B66") {}
        // Order: arrows, then $ @ ; * #, then brackets, then the rest.
        val symbols = listOf("←", "↑", "↓", "→", "\$", "@", ";", "*", "#",
            "{", "}", "(", ")", "[", "]", "<", ">",
            "⇥", "=", "\"", "'", ":", ".", ",", "+", "-", "_", "/", "\\", "&", "|", "!", "?", "%")
        val keys = symbols.map { k ->
            chip(k) {
                val layout = editor.layout
                if (!editor.isEnabled || layout == null || editor.selectionStart < 0) return@chip
                editor.requestFocus()
                when (k) {
                    "←" -> android.text.Selection.moveLeft(editor.text, layout)
                    "→" -> android.text.Selection.moveRight(editor.text, layout)
                    "↑" -> android.text.Selection.moveUp(editor.text, layout)
                    "↓" -> android.text.Selection.moveDown(editor.text, layout)
                    else -> {
                        val a = editor.selectionStart
                        val z = editor.selectionEnd
                        editor.text.replace(minOf(a, z), maxOf(a, z), if (k == "⇥") "    " else k)
                    }
                }
                editor.bringPointIntoView(editor.selectionEnd)
            }
        }
        val main = column(bar, search)
        main.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        main.addView(row(*keys.toTypedArray()))
        main.addView(bottomGrip, LinearLayout.LayoutParams(-1, -2))

        tree = column()
        val leftTitle = label("এক্সপ্লোরার")
        val left = column(leftTitle,
            row(chip("+📄") { create(false) }, chip("+📁") { create(true) }, chip("📍") { browse(workDir()) }, chip("⟳") { refreshTree() }),
            scroll(tree, true))

        val settings = column(label("সেটিংস"),
            row(chip("Build/Run প্যারামিটার") { params() }, chip("📍 ফোল্ডার") { browse(workDir()) }),
            row(chip("↶") { editor.onTextContextMenuItem(android.R.id.undo) },
                chip("↷") { editor.onTextContextMenuItem(android.R.id.redo) },
                chip("A−") { editor.textSize = editor.textSize / resources.displayMetrics.scaledDensity - 1 },
                chip("A+") { editor.textSize = editor.textSize / resources.displayMetrics.scaledDensity + 1 },
                chip("💾") { save() }),
            label("ল্যাঙ্গুয়েজ প্যাক", "#7A88B8"))
        langs.forEach { l -> settings.addView(chip("⬇ ${l.name}") { termux("pkg install -y ${l.install}", terminal = true) }) }
        settings.addView(chip("+ নতুন প্যাক") { addPack() })
        val topGrip = label("━━━")
        val top = column(scroll(settings), topGrip)

        output = label("", "#9ECE6A").apply { typeface = Typeface.MONOSPACE; textSize = 13f; setTextIsSelectable(true) }
        stdin = field("প্রোগ্রামের ইনপুট (stdin)")
        val cmd = field("$ কমান্ড")
        fun shell(c: String) {
            open("bottom")
            output.append("\n$ $c\n")
            termux("[ -n \"\$1\" ] && cd \"\$1\"; eval \"\$2\"; echo; echo \"__CWD__\$PWD\"", cwd, c) { out, e, _ ->
                Regex("__CWD__(.*)").find(out)?.let { cwd = it.groupValues[1] }
                output.append(out.substringBefore("__CWD__").trimEnd() + "\n" + e)
            }
        }
        val bottomTitle = label("━━━")
        val bottom = column(bottomTitle,
            row(chip("🔨 বিল্ড", "#7A5C1E") { runTask(true) }, chip("▶ রান", "#2E6B45") { runTask(false) },
                chip("⌨ টার্মিনালে রান") { runTask(false, true) }, chip("⚙ প্যারামিটার") { params() }, chip("মুছুন") { output.text = "" }),
            stdin, scroll(output, true),
            LinearLayout(this).apply {
                addView(cmd, LinearLayout.LayoutParams(0, -2, 1f))
                addView(chip("চালান") { val c = cmd.text.toString(); if (c.isNotBlank()) { shell(c); cmd.setText("") } })
            })

        outline = column()
        val rightTitle = label("আউটলাইন ও Git")
        val right = column(rightTitle,
            row(chip("Git ইন্সটল") { shell("pkg install -y git") }, chip("init") { shell("git init") }, chip("status") { shell("git status") }),
            row(chip("commit") { shell("git add -A && git -c user.name=DroidIDE -c user.email=ide@localhost commit -m update") },
                chip("log") { shell("git log --oneline -15") }),
            label("ফাংশন ও ক্লাস", "#7A88B8"), scroll(outline, true))

        val root = FrameLayout(this).apply { fitsSystemWindows = true; setBackgroundColor(Color.parseColor("#16161E")) }
        root.addView(main)
        scrim = View(this).apply { setBackgroundColor(0x99000000.toInt()); visibility = View.GONE; setOnClickListener { hide() } }
        root.addView(scrim)

        val m = resources.displayMetrics
        val side = minOf(m.widthPixels * 62 / 100, dp(300))
        fun add(k: String, v: View, w: Int, h: Int, g: Int) {
            v.background = shape("#1F2030", 18)
            v.setPadding(dp(8), dp(8), dp(8), dp(8))
            v.elevation = dp(12).toFloat()
            v.isClickable = true
            v.visibility = View.GONE
            panels[k] = v
            root.addView(v, FrameLayout.LayoutParams(w, h, g))
        }
        add("left", left, side, -1, Gravity.START)
        add("right", right, side, -1, Gravity.END)
        add("top", top, -1, m.heightPixels * 7 / 10, Gravity.TOP)
        add("bottom", bottom, -1, m.heightPixels / 2, Gravity.BOTTOM)

        for ((k, g) in listOf("left" to Gravity.START, "right" to Gravity.END)) {
            val h = label(if (k == "left") "›" else "‹").apply {
                textSize = 22f; gravity = Gravity.CENTER; background = shape("#3D59A1"); alpha = 0.85f; elevation = dp(16).toFloat()
            }
            root.addView(h, FrameLayout.LayoutParams(dp(24), dp(96), g or Gravity.CENTER_VERTICAL))
            if (Build.VERSION.SDK_INT >= 29) h.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
            }
            handles[k] = h
            drag(h, k)
        }
        listOf(leftTitle, rightTitle, topGrip, bottomTitle).forEach {
            it.gravity = Gravity.CENTER; it.background = shape("#2F3B66"); it.setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        drag(leftTitle, "left"); drag(rightTitle, "right")
        drag(header, "top"); drag(topGrip, "top")
        drag(bottomGrip, "bottom"); drag(bottomTitle, "bottom")
        setContentView(root)

        closeFile()
        if (checkSelfPermission(PERM) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(PERM), 1)
        else prefs.getString("last", null)?.let { openFile(it) }
    }

    override fun onPause() { super.onPause(); save() }
    override fun onDestroy() { unregisterReceiver(receiver); super.onDestroy() }
}
