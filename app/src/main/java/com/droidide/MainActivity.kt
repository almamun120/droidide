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
    private val tabs = mutableListOf<String>()
    private lateinit var tabRow: LinearLayout
    private lateinit var status: TextView
    private val mods = mutableSetOf<String>()
    private val modViews = mutableMapOf<String, TextView>()
    private var overwrite = false
    private val running = mutableSetOf<String>()
    private val consoles = linkedMapOf<String, StringBuilder>()
    private var active = "শেল"
    private val sessions = mutableMapOf<String, Session>()
    private lateinit var consoleTabs: LinearLayout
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
        Lang("Shell", "sh", "bash", "", "bash {file}"),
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
        tree.addView(label("📍 ${workDir()}", "#BBBBBB").apply { textSize = 12f })
        for ((dir, path) in entries) {
            val parts = path.split('/')
            if ((1 until parts.size).any { parts.take(it).joinToString("/") !in expanded }) continue
            val icon = if (!dir) "📄" else if (path in expanded) "▾ 📂" else "▸ 📁"
            tree.addView(label("$icon ${parts.last()}", if (path == file) "#FFFFFF" else "#CCCCCC").apply {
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
                        else {
                            for (n in tabs.indices) if (tabs[n] == path || tabs[n].startsWith("$path/")) tabs[n] = new + tabs[n].removePrefix(path)
                            if (file == path || file.startsWith("$path/")) { file = new + file.removePrefix(path); header.text = file }
                            drawTabs()
                        }
                        refreshTree()
                    }
                }
                1 -> AlertDialog.Builder(this).setMessage("$path স্থায়ীভাবে মুছবেন?")
                    .setPositiveButton("মুছুন") { _, _ ->
                        termux("rm -rf -- \"\$1\"", path) { _, _, _ ->
                            tabs.removeAll { it == path || it.startsWith("$path/") }
                            if (file == path || file.startsWith("$path/")) closeFile() else drawTabs()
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
        drawTabs()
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
            if (scriptKey() in consoles) showConsole(scriptKey())
            if (path !in tabs) tabs.add(path)
            drawTabs()
            prefs.edit().putString("last", path).apply()
        }
    }

    // Saves only a fully loaded and changed file, so a failed read can't wipe it.
    private fun save() {
        val text = editor.text.toString()
        if (!loaded || text == saved) return
        val path = file
        termux("printf '%s' \"\$2\" > \"\$1\"", path, text) { _, e, c ->
            if (c != 0) toast(e) else if (file == path) { saved = text; drawTabs() }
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
                    save(); tabs.clear(); closeFile(); expanded.clear(); cwd = ""
                    prefs.edit().putString("workdir", here).apply()
                    refreshTree()
                    show("left")
                }
                .setNegativeButton("বাতিল", null).show()
        }
    }

    private fun dirty() = loaded && editor.text.toString() != saved

    private fun drawTabs() {
        tabRow.removeAllViews()
        for (t in tabs) {
            val active = t == file
            val mark = if (active && dirty()) " ●" else ""
            tabRow.addView(label(t.substringAfterLast('/') + mark, if (active) "#FFFFFF" else "#969696").apply {
                setBackgroundColor(Color.parseColor(if (active) "#1E1E1E" else "#2D2D2D"))
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { openFile(t) }
                setOnLongClickListener {
                    if (t == file) save()
                    tabs.remove(t)
                    if (t == file) { closeFile(); tabs.lastOrNull()?.let { openFile(it) } } else drawTabs()
                    true
                }
            })
        }
    }

    private fun updateStatus() {
        val text = editor.text.toString()
        val pos = editor.selectionEnd.coerceIn(0, text.length)
        val before = text.substring(0, pos)
        val line = before.count { it == '\n' } + 1
        val col = pos - before.lastIndexOf('\n')
        val selected = Math.abs(editor.selectionEnd - editor.selectionStart)
        status.text = "UTF-8   Ln $line:$col|${text.count { it == '\n' } + 1}   Sel $selected   " +
            "Ch $pos|${text.length}   ${if (overwrite) "OVR" else "INS"}"
    }

    // ---------- Keys ----------
    private fun toggle(m: String) {
        if (!mods.remove(m)) mods.add(m)
        modViews.forEach { (k, v) -> v.background = shape(if (k in mods) "#007ACC" else "#333333", 4) }
    }

    private fun shortcut(c: Char) {
        when (c.lowercaseChar()) {
            's' -> save()
            'f' -> openSearch()
            'z' -> editor.onTextContextMenuItem(android.R.id.undo)
            'y' -> editor.onTextContextMenuItem(android.R.id.redo)
            'a' -> editor.selectAll()
            'c' -> editor.onTextContextMenuItem(android.R.id.copy)
            'x' -> editor.onTextContextMenuItem(android.R.id.cut)
            'v' -> editor.onTextContextMenuItem(android.R.id.paste)
        }
    }

    private fun arrow(k: String) {
        val t = editor.text
        val l = editor.layout ?: return

        val shift = "⇧" in mods
        if ("Alt" in mods) {
            val line = l.getLineForOffset(editor.selectionEnd)
            val to = when (k) { "←" -> l.getLineStart(line); "→" -> l.getLineVisibleEnd(line); "↑" -> 0; else -> t.length }
            if (shift) editor.setSelection(editor.selectionStart, to) else editor.setSelection(to)
        } else when (k) {
            "←" -> if (shift) android.text.Selection.extendLeft(t, l) else android.text.Selection.moveLeft(t, l)
            "→" -> if (shift) android.text.Selection.extendRight(t, l) else android.text.Selection.moveRight(t, l)
            "↑" -> if (shift) android.text.Selection.extendUp(t, l) else android.text.Selection.moveUp(t, l)
            else -> if (shift) android.text.Selection.extendDown(t, l) else android.text.Selection.moveDown(t, l)
        }
    }

    // ---------- Menu ----------
    private fun openSearch() { if (search.visibility != View.VISIBLE) search.toggle() }

    private fun menu(anchor: View) {
        val names = listOf("Save as…", "Find…", "Replace…", "Highlight as…", "Font size", "Share", "Print",
            "Execute…", "Add to Home screen", "Insert color", "Reload", "⚙ সেটিংস")
        val m = PopupMenu(this, anchor)
        names.forEachIndexed { i, n -> m.menu.add(0, i, i, n) }
        m.setOnMenuItemClickListener {
            val i = it.itemId
            if (i == 11) show("top")
            else if (!loaded) toast("আগে একটি ফাইল খুলুন")
            else when (i) {
                0 -> saveAs()
                1, 2 -> openSearch()
                3 -> {
                    val types = arrayOf("sh", "py", "js", "c", "cpp", "java", "kt", "go", "rs", "php", "rb", "lua")
                    AlertDialog.Builder(this).setTitle("Highlight as").setItems(types) { _, n -> editor.ext = types[n] }.show()
                }
                4 -> fontSize()
                5 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, editor.text.toString()), "Share"))
                6 -> printFile()
                7 -> execute()
                8 -> addShortcut()
                9 -> insertColor()
                10 -> if (!dirty()) reload() else AlertDialog.Builder(this).setMessage("সেভ না করা পরিবর্তন মুছে যাবে।")
                    .setPositiveButton("Reload") { _, _ -> reload() }.setNegativeButton("বাতিল", null).show()
            }
            true
        }
        m.show()
    }

    private fun reload() { val p = file; loaded = false; openFile(p) }

    private fun saveAs() {
        ask("Save as", file) { new ->
        val text = editor.text.toString()
        termux("[ ! -e \"\$1\" ] || { echo 'এই নামে ফাইল আছে' >&2; exit 1; }; " +
            "mkdir -p -- \"\$(dirname -- \"\$1\")\" && printf '%s' \"\$2\" > \"\$1\"", new, text) { _, e, c ->
            if (c != 0) toast(e) else { loaded = false; openFile(new) }
        }
    }

    }

    private fun slider(max: Int, value: Int, changed: (Int) -> Unit) = SeekBar(this).apply {
        this.max = max
        progress = value
        setPadding(dp(24), dp(12), dp(24), dp(12))
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) = changed(p)
            override fun onStartTrackingTouch(b: SeekBar) {}
            override fun onStopTrackingTouch(b: SeekBar) {}
        })
    }

    private fun fontSize() {
        val now = (editor.textSize / resources.displayMetrics.scaledDensity).toInt()
        val bar = slider(20, now - 8) { editor.textSize = (it + 8).toFloat() }
        AlertDialog.Builder(this).setTitle("Font size").setView(bar).setPositiveButton("ঠিক আছে", null).show()
    }

    private fun insertColor() {
        val rgb = intArrayOf(0, 122, 204)
        val preview = label("").apply { gravity = Gravity.CENTER; textSize = 18f }
        fun hex() = "#%02X%02X%02X".format(rgb[0], rgb[1], rgb[2])
        fun paint() { preview.text = hex(); preview.setBackgroundColor(Color.parseColor(hex())) }
        val box = column(preview)
        for (i in 0..2) box.addView(slider(255, rgb[i]) { rgb[i] = it; paint() })
        paint()
        AlertDialog.Builder(this).setTitle("Insert color").setView(box).setPositiveButton("বসান") { _, _ ->
            editor.text.replace(editor.selectionStart.coerceAtLeast(0), editor.selectionEnd.coerceAtLeast(0).let {
                maxOf(it, editor.selectionStart) }, hex())
        }.show()
    }

    private var printer: android.webkit.WebView? = null
    private fun printFile() {
        val name = file.substringAfterLast('/')
        val web = android.webkit.WebView(this)
        web.webViewClient = object : android.webkit.WebViewClient() {
            override fun onPageFinished(v: android.webkit.WebView, url: String) {
                (getSystemService(PRINT_SERVICE) as android.print.PrintManager)
                    .print(name, v.createPrintDocumentAdapter(name), null)
            }
        }
        val body = android.text.TextUtils.htmlEncode(editor.text.toString())
        web.loadDataWithBaseURL(null, "<pre style='white-space:pre-wrap'>$body</pre>", "text/html", "UTF-8", null)
        printer = web
    }

    private fun execute() {
        val input = field("কমান্ড").apply { setText((lang()?.run ?: "bash {file}").replace("{file}", file)
            .replace("{name}", file.substringBeforeLast('.'))) }
        AlertDialog.Builder(this).setTitle("Execute").setView(input).setPositiveButton("চালান") { _, _ ->
            save()
            termux("eval \"\$1\"", input.text.toString(), terminal = true)
        }.show()
    }

    private fun addShortcut() {
        if (Build.VERSION.SDK_INT < 26) return toast("এই অ্যান্ড্রয়েডে সমর্থন নেই")
        val open = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("path", file).putExtra("dir", workDir())
        val info = android.content.pm.ShortcutInfo.Builder(this, "${workDir()}/$file")
            .setShortLabel(file.substringAfterLast('/')).setIntent(open)
            .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher)).build()
        getSystemService(android.content.pm.ShortcutManager::class.java).requestPinShortcut(info, null)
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
        val key = scriptKey()
        if (!terminal && key in running) return toast("এই ফাইলটি এখনো চলছে। আগে ■ চাপুন")
        val text = editor.text.toString()
        var session: Session? = null
        if (!terminal) {
            sessions.remove(key)?.close()
            session = Session { log(key, it) }
            sessions[key] = session
        }
        val script = "printf '%s' \"\$2\" > \"\$1\"; c=\$3; " +
            if (terminal) "eval \"\$c\"" else "exec 3<>/dev/tcp/127.0.0.1/${session!!.port} || exit 98; " +
                "echo ${session.token} >&3; export PYTHONUNBUFFERED=1; setsid -w bash -c 'echo \$\$ > \"${pidFile(key)}\"; eval \"\$1\"' run \"\$c\" <&3 >&3 2>&3"
        saved = text
        if (!terminal) {
            running.add(key)
            open("bottom")
            active = key
            log(key, "\n${if (build) "🔨 বিল্ড" else "▶ রান"}: $file\n")
        }
        termux(script, file, text, cmd, terminal = terminal) { out, e, c ->
            // Give the last piece of live output time to arrive first.
            editor.postDelayed({
            running.remove(key)
            val result = when (c) { 0 -> "✔ সফল"; 130, 137, 143 -> "■ থামানো হয়েছে"; else -> "✖ exit $c" }
            log(key, "$out$e\n$result\n")
            }, 300)
        }
    }

    private fun scriptKey() = "${workDir()}/$file"
    private fun pidFile(key: String) = "\$HOME/.droidide-${Integer.toHexString(key.hashCode())}.pid"

    private fun log(key: String, text: String) {
        val buffer = consoles.getOrPut(key) { StringBuilder() }.append(text)
        if (buffer.length > 100000) buffer.delete(0, buffer.length - 100000)
        if (key == active) showConsole(active)
        (output.parent as ScrollView).let { view -> view.post { view.scrollTo(view.scrollX, output.height) } }
    }

    private fun showConsole(key: String) {
        active = key
        output.text = consoles[key]?.toString() ?: ""
        consoleTabs.removeAllViews()
        for (k in consoles.keys) {
            val mark = if (k in running) "● " else ""
            consoleTabs.addView(chip(mark + k.substringAfterLast('/'), if (k == active) "#007ACC" else "#333333") { showConsole(k) })
        }
    }

    private fun stopRun() {
        val key = if (isOpen("bottom")) active else scriptKey()
        if (key !in running) return toast("এই কনসোলে কোনো প্রোগ্রাম চলছে না")
        termux("p=\$(cat \"${pidFile(key)}\") && kill -TERM -- -\$p && { sleep 1; kill -KILL -- -\$p 2>/dev/null; true; }") { _, e, c ->
            if (c != 0) toast(e)
            running.remove(key)
            showConsole(active)
        }
    }

    private fun params() {
        if (!loaded) return toast("আগে একটি ফাইল খুলুন")
        val rows = listOf(
            Triple("build", "বিল্ড কমান্ড", lang()?.build ?: ""), Triple("run", "রান কমান্ড", lang()?.run ?: ""),
            Triple("args", "প্রোগ্রাম আর্গুমেন্ট", ""))
        val inputs = rows.map { field(it.second).apply { setText(param(it.first, it.third)) } }
        val auto = CheckBox(this).apply { text = "রানের আগে বিল্ড করুন"; isChecked = param("auto", "yes") == "yes" }
        val box = column(label("{file} = ফাইল, {name} = এক্সটেনশন ছাড়া নাম", "#BBBBBB"))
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
    private fun shape(c: String, r: Int = 4) = GradientDrawable().apply { setColor(Color.parseColor(c)); cornerRadius = dp(r).toFloat() }

    private fun label(t: String, c: String = "#CCCCCC") = TextView(this).apply {
        text = t; textSize = 14f; setTextColor(Color.parseColor(c)); setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun chip(t: String, bg: String = "#333333", action: () -> Unit) = label(t).apply {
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
            (handles[k] as? TextView)?.let {
                it.translationX = sign(k) * shown
                val opened = isOpen(k) && shown > size(k) / 2
                it.text = if ((k == "left") != opened) "›" else "‹"
            }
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
        window.statusBarColor = Color.parseColor("#1E1E1E")
        window.navigationBarColor = Color.parseColor("#1E1E1E")

        editor = CodeEditor(this)
        header = label("", "#FFFFFF").apply { textSize = 15f; setSingleLine(); layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        search = SearchBar(this, editor)
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#3C3C3C"))
            addView(chip("☰") { show("left") })
            addView(header)
            addView(chip("↶") { editor.onTextContextMenuItem(android.R.id.undo) })
            addView(chip("↷") { editor.onTextContextMenuItem(android.R.id.redo) })
            addView(chip("💾") { save() })
            var more: View? = null
            more = chip("⋮") { menu(more!!) }
            addView(more)
        }
        tabRow = LinearLayout(this)
        val tabBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#252526"))
            addView(HorizontalScrollView(context).apply { addView(tabRow) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(chip("🔨", "#6B5A1E") { runTask(true) })
            addView(chip("▶", "#16825D") { runTask(false) })
            addView(chip("■", "#A1260D") { stopRun() })
        }
        status = label("", "#FFFFFF").apply {
            textSize = 11f; setSingleLine(); setBackgroundColor(Color.parseColor("#007ACC"))
            setPadding(dp(8), dp(3), dp(8), dp(3))
            setOnClickListener { overwrite = !overwrite; updateStatus() }
        }
        editor.onCursor = { updateStatus() }
        editor.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence, start: Int, before: Int, count: Int) {
                if (!loaded || count != before + 1) return
                val at = start + count - 1
                val typed = t[at]
                if ("Ctrl" in mods) editor.post { editor.text.delete(at, at + 1); toggle("Ctrl"); shortcut(typed) }
                else if (overwrite && before == 0 && typed != '\n' && at + 1 < t.length && t[at + 1] != '\n')
                    editor.post { editor.text.delete(at + 1, at + 2) }
            }
            override fun afterTextChanged(e: android.text.Editable) {
                if (loaded && tabRow.childCount > 0) {
                    val tab = tabRow.getChildAt(tabs.indexOf(file).coerceAtLeast(0)) as TextView
                    tab.text = file.substringAfterLast('/') + if (dirty()) " ●" else ""
                }
            }
        })
        val bottomGrip = chip("▲  ফলাফল ও শেল", "#37373D") {}
        // Order: arrows, then $ @ ; * #, then brackets, then the rest.
        val symbols = listOf("←", "↑", "↓", "→", "\$", "@", ";", "*", "#",
            "{", "}", "(", ")", "[", "]", "<", ">",
            "⇥", "=", "\"", "'", ":", ".", ",", "+", "-", "_", "/", "\\", "&", "|", "!", "?", "%")
        val keys = symbols.map { k ->
            chip(k) {
                if (!editor.isEnabled || editor.selectionStart < 0) return@chip
                editor.requestFocus()
                if (k in "←↑↓→") arrow(k)
                else if ("Ctrl" in mods && k.length == 1) { toggle("Ctrl"); shortcut(k[0]) }
                else {
                    val a = editor.selectionStart
                    val z = editor.selectionEnd
                    editor.text.replace(minOf(a, z), maxOf(a, z), if (k == "⇥") "    " else k)
                }
                editor.bringPointIntoView(editor.selectionEnd)
            }
        }
        val modRow = row(*listOf("⇧", "Ctrl", "Alt").map { m ->
            chip(m) { toggle(m) }.also { modViews[m] = it }
        }.toTypedArray())
        val main = column(bar, tabBar, search)
        main.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        main.addView(row(*keys.toTypedArray()))
        main.addView(modRow)
        main.addView(status, LinearLayout.LayoutParams(-1, -2))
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
            label("ল্যাঙ্গুয়েজ প্যাক", "#BBBBBB"))
        langs.forEach { l -> settings.addView(chip("⬇ ${l.name}") { termux("pkg install -y ${l.install}", terminal = true) }) }
        settings.addView(chip("+ নতুন প্যাক") { addPack() })
        val topGrip = label("━━━")
        val top = column(scroll(settings), topGrip)

        output = label("", "#B5CEA8").apply { typeface = Typeface.MONOSPACE; textSize = 13f; setTextIsSelectable(true) }
        stdin = field("চলমান প্রোগ্রামে ইনপুট")
        val cmd = field("$ কমান্ড")
        fun shell(c: String) {
            open("bottom")
            active = "শেল"
            log("শেল", "\n$ $c\n")
            termux("[ -n \"\$1\" ] && cd \"\$1\"; eval \"\$2\"; echo; echo \"__CWD__\$PWD\"", cwd, c) { out, e, _ ->
                Regex("__CWD__(.*)").find(out)?.let { cwd = it.groupValues[1] }
                log("শেল", out.substringBefore("__CWD__").trimEnd() + "\n" + e)
            }
        }
        val bottomTitle = label("━━━")
        consoleTabs = LinearLayout(this)
        val bottom = column(bottomTitle,
            HorizontalScrollView(this).apply { addView(consoleTabs) },
            row(chip("🔨 বিল্ড", "#6B5A1E") { runTask(true) }, chip("▶ রান", "#16825D") { runTask(false) },
                chip("■ থামান", "#A1260D") { stopRun() },
                chip("⌨ টার্মিনালে রান") { runTask(false, true) }, chip("⚙ প্যারামিটার") { params() }, chip("মুছুন") { consoles[active]?.setLength(0); if (active !in running) consoles.remove(active); showConsole(active) }),
            scroll(output, true),
            LinearLayout(this).apply {
                addView(stdin, LinearLayout.LayoutParams(0, -2, 1f))
                addView(chip("পাঠান") {
                    val live = sessions[active]
                    if (live == null || active !in running) toast("এই কনসোলে কোনো প্রোগ্রাম চলছে না")
                    else {
                        val line = stdin.text.toString()
                        live.send(line)
                        log(active, "$line\n")
                        stdin.setText("")
                    }
                })
                addView(chip("EOF") { sessions[active]?.endInput() })
            },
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
            label("ফাংশন ও ক্লাস", "#BBBBBB"), scroll(outline, true))

        val root = FrameLayout(this).apply { fitsSystemWindows = true; setBackgroundColor(Color.parseColor("#1E1E1E")) }
        root.addView(main)
        scrim = View(this).apply { setBackgroundColor(0x99000000.toInt()); visibility = View.GONE; setOnClickListener { hide() } }
        root.addView(scrim)

        val m = resources.displayMetrics
        val side = minOf(m.widthPixels * 52 / 100, dp(240))
        fun add(k: String, v: View, w: Int, h: Int, g: Int) {
            v.background = shape("#252526", 6)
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
                textSize = 14f; setPadding(0, 0, 0, 0); gravity = Gravity.CENTER; background = shape("#007ACC"); alpha = 0.85f; elevation = dp(16).toFloat()
            }
            root.addView(h, FrameLayout.LayoutParams(dp(14), dp(52), g or Gravity.CENTER_VERTICAL))
            if (Build.VERSION.SDK_INT >= 29) h.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
            }
            handles[k] = h
            drag(h, k)
        }
        listOf(leftTitle, rightTitle, topGrip, bottomTitle).forEach {
            it.gravity = Gravity.CENTER; it.background = shape("#37373D"); it.setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        drag(leftTitle, "left"); drag(rightTitle, "right")
        drag(header, "top"); drag(topGrip, "top")
        drag(bottomGrip, "bottom"); drag(bottomTitle, "bottom")
        setContentView(root)

        intent.getStringExtra("dir")?.let { prefs.edit().putString("workdir", it).apply() }
        intent.getStringExtra("path")?.let { prefs.edit().putString("last", it).apply() }
        closeFile()
        if (checkSelfPermission(PERM) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(PERM), 1)
        else prefs.getString("last", null)?.let { openFile(it) }
    }

    override fun onPause() { super.onPause(); save() }
    override fun onDestroy() { unregisterReceiver(receiver); sessions.values.forEach { it.close() }; super.onDestroy() }
}
