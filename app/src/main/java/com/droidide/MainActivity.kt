package com.droidide

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Lang(val name: String, val file: String, val install: String, val run: String, val sample: String)

private const val PERM = "com.termux.permission.RUN_COMMAND"
private const val BIN = "/data/data/com.termux/files/usr/bin"

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("ide", MODE_PRIVATE) }
    private val langs = mutableListOf(
        Lang("Python", "main.py", "pkg install -y python", "python main.py", "print('Hello')"),
        Lang("JavaScript", "main.js", "pkg install -y nodejs", "node main.js", "console.log('Hello')"),
        Lang("C", "main.c", "pkg install -y clang", "clang main.c -o app && ./app",
            "#include <stdio.h>\nint main(){ puts(\"Hello\"); }"),
        Lang("C++", "main.cpp", "pkg install -y clang", "clang++ main.cpp -o app && ./app",
            "#include <iostream>\nint main(){ std::cout << \"Hello\\n\"; }"),
        Lang("Java", "Main.java", "pkg install -y openjdk-17", "java Main.java",
            "public class Main {\n  public static void main(String[] a){ System.out.println(\"Hello\"); }\n}"),
        Lang("Kotlin", "main.kt", "pkg install -y kotlin openjdk-17",
            "kotlinc main.kt -include-runtime -d app.jar && java -jar app.jar", "fun main() = println(\"Hello\")"),
        Lang("Go", "main.go", "pkg install -y golang", "go run main.go",
            "package main\nimport \"fmt\"\nfunc main(){ fmt.Println(\"Hello\") }"),
        Lang("Rust", "main.rs", "pkg install -y rust", "rustc main.rs -o app && ./app",
            "fn main(){ println!(\"Hello\"); }"),
        Lang("PHP", "main.php", "pkg install -y php", "php main.php", "<?php echo \"Hello\\n\";"),
        Lang("Ruby", "main.rb", "pkg install -y ruby", "ruby main.rb", "puts 'Hello'")
    )
    private lateinit var editor: CodeEditor
    private lateinit var header: TextView
    private lateinit var output: TextView
    private lateinit var tree: LinearLayout
    private lateinit var leftPanel: View
    private lateinit var rightPanel: View
    private lateinit var topPanel: View
    private lateinit var bottomPanel: View
    private lateinit var stdin: EditText
    private val dir by lazy { File(filesDir, "projects").apply { mkdirs() } }
    private var name = "main.py"
    private var cwd = ""
    private val followers = mutableMapOf<View, View>()
    private val defaultDir = "~/droidide/workspace"
    private fun workDir() = prefs.getString("workdir", defaultDir)!!
    private lateinit var outline: LinearLayout
    private val sides = mutableMapOf<View, Int>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val r = i.getBundleExtra("result") ?: return
            if (i.getBooleanExtra("browse", false)) {
                showFolder((r.getString("stdout") ?: "").lines())
                return
            }
            var text = listOf("stdout", "stderr", "errmsg").mapNotNull { r.getString(it) }
                .filter { it.isNotEmpty() }.joinToString("\n")
            Regex("__CWD__(.*)").find(text)?.let { cwd = it.groupValues[1]; text = text.replace(it.value, "") }
            output.append("${text.trimEnd()}\n[exit ${r.getInt("exitCode", -1)}]\n")
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(t: String, fg: String = "#82AAFF") = TextView(this).apply {
        text = t; textSize = 15f; setTextColor(Color.parseColor(fg)); setPadding(dp(8), dp(8), dp(8), dp(8))
    }

    private fun chip(t: String, bg: String = "#292E42", action: () -> Unit) = label(t, "#FFFFFF").apply {
        gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(Color.parseColor(bg)); cornerRadius = dp(10).toFloat() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        setOnClickListener { action() }
    }

    private fun grip(v: TextView) = v.apply {
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = GradientDrawable().apply { setColor(Color.parseColor("#3D59A1")); cornerRadius = dp(12).toFloat() }
    }

    private fun row(vararg views: View) = HorizontalScrollView(this).apply {
        addView(LinearLayout(context).apply { views.forEach { addView(it) } })
    }

    private fun column(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        views.forEach { addView(it) }
    }

    private fun field(h: String) = EditText(this).apply {
        hint = h; textSize = 14f; setSingleLine()
        setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#5F7E97"))
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val custom = JSONArray(prefs.getString("custom", "[]"))
        for (i in 0 until custom.length()) custom.getJSONObject(i).let {
            langs += Lang(it.getString("name"), it.getString("file"),
                it.getString("install"), it.getString("run"), "")
        }
        window.statusBarColor = Color.parseColor("#151824")
        window.navigationBarColor = Color.parseColor("#151824")
        val filter = IntentFilter("com.droidide.RESULT")
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, filter)

        editor = CodeEditor(this)
        header = label("").apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        val bar = LinearLayout(this).apply {
            addView(chip("📁") { show(leftPanel) })
            addView(header)
            addView(chip("▶", "#2E7D32") { runFile(false) })
            addView(chip("⚙") { show(topPanel) })
            addView(chip("🧰") { show(rightPanel) })
        }
        val keys = listOf("⇥", "{", "}", "(", ")", "[", "]", ";", ":", "\"", "'", "=", "<", ">", "/")
            .map { k -> chip(k) { insert(if (k == "⇥") "    " else k) } }
        val main = column(bar)
        val settingsGrip = grip(label("▼ সেটিংস (নিচে টানুন)"))
        main.addView(settingsGrip, LinearLayout.LayoutParams(-1, -2))
        main.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        main.addView(row(*keys.toTypedArray()))
        val bottomGrip = chip("▲ ফলাফল ও শেল (ওপরে টানুন)") {}
        main.addView(bottomGrip, LinearLayout.LayoutParams(-1, -2))

        // Left: files and folders
        tree = column()
        val leftTitle = label("⇔ প্রোজেক্ট")
        leftPanel = column(leftTitle,
            row(chip("+ ফাইল") { create(false) }, chip("+ ফোল্ডার") { create(true) }, chip("📍") { browse(workDir()) }),
            ScrollView(this).apply { addView(tree) })

        // Top: settings, editor tools and language packs
        val find = field("খুঁজুন")
        val repl = field("বদলে লিখুন")
        val settings = column(label("সেটিংস"), chip("📍 ওয়ার্কিং ডিরেক্টরি") { browse(workDir()) }, find, repl,
            row(chip("খুঁজুন") { findNext(find.text.toString()) },
                chip("সব বদলান") {
                    val q = find.text.toString()
                    if (q.isNotEmpty()) editor.setText(editor.text.toString().replace(q, repl.text.toString()))
                }),
            row(chip("↶") { editor.onTextContextMenuItem(android.R.id.undo) },
                chip("↷") { editor.onTextContextMenuItem(android.R.id.redo) },
                chip("A−") { zoom(-1) }, chip("A+") { zoom(1) },
                chip("💾 সেভ") { save(); toast("সেভ হয়েছে") }))

        settings.addView(label("ল্যাঙ্গুয়েজ প্যাক"))
        langs.forEach { l -> settings.addView(chip("⬇ ${l.name}") { send(l.install, terminal = true) }) }
        settings.addView(chip("+ নতুন প্যাক") { addPack() })
        val topGrip = label("═══  ওপরে টেনে বন্ধ করুন  ═══").apply { gravity = Gravity.CENTER }
        topPanel = column(
            ScrollView(this).apply { addView(settings); layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) },
            topGrip)

        // Right: code outline and Git
        outline = column()
        val rightTitle = label("⇔ আউটলাইন ও Git")
        fun git(t: String, c: String) = chip(t) {
            if (bottomPanel.visibility != View.VISIBLE) show(bottomPanel)
            output.append("$ $c\n")
            send(c, shell = true)
        }
        rightPanel = column(rightTitle,
            row(git("Git ইন্সটল", "pkg install -y git"), git("init", "git init"), git("status", "git status")),
            row(git("commit", "git add -A && git -c user.name=DroidIDE -c user.email=ide@localhost commit -m update"),
                git("log", "git log --oneline -15")),
            label("ফাংশন ও ক্লাস"),
            ScrollView(this).apply { addView(outline) })

        // Bottom: output and shell
        output = label("", "#ADDB67").apply { typeface = Typeface.MONOSPACE; textSize = 13f; setTextIsSelectable(true) }
        stdin = field("প্রোগ্রামের ইনপুট (stdin)")
        val cmd = field("$ কমান্ড লিখুন")
        val bottomTitle = label("═══  নিচে টেনে বন্ধ করুন  ═══").apply { gravity = Gravity.CENTER }
        bottomPanel = column(
            bottomTitle,
            row(chip("▶ রান", "#2E7D32") { runFile(false) }, chip("⌨ টার্মিনালে রান") { runFile(true) },
                chip("মুছুন") { output.text = "" }, chip("✕") { hide() }),
            stdin,
            ScrollView(this).apply { addView(output); layoutParams = LinearLayout.LayoutParams(-1, 0, 1f) },
            LinearLayout(this).apply {
                addView(cmd, LinearLayout.LayoutParams(0, -2, 1f))
                addView(chip("চালান") {
                    val c = cmd.text.toString()
                    if (c.isNotBlank()) { output.append("$ $c\n"); send(c, shell = true); cmd.setText("") }
                })
            })

        val root = FrameLayout(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(Color.parseColor("#151824"))
        }
        root.addView(main)
        // Grab handles on the left and right edges
        val handles = listOf(Gravity.START, Gravity.END).map { g ->
            grip(label(if (g == Gravity.START) "›" else "‹")).apply {
                textSize = 24f
                alpha = 0.85f
                root.addView(this, FrameLayout.LayoutParams(dp(30), dp(140), g or Gravity.CENTER_VERTICAL))
                // Keep Android's back gesture from taking over the drag.
                if (Build.VERSION.SDK_INT >= 29) addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    v.systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, v.width, v.height))
                }
            }
        }
        val h = resources.displayMetrics.heightPixels
        val w = (resources.displayMetrics.widthPixels * 0.75).toInt()
        fun panel(v: View, width: Int, height: Int, g: Int) {
            v.setBackgroundColor(Color.parseColor("#1A1E2E"))
            v.elevation = dp(12).toFloat()
            v.isClickable = true
            v.visibility = View.GONE
            root.addView(v, FrameLayout.LayoutParams(width, height, g))
        }
        panel(leftPanel, w, -1, Gravity.START)
        panel(rightPanel, w, -1, Gravity.END)
        panel(topPanel, -1, h * 7 / 10, Gravity.TOP)
        panel(bottomPanel, -1, h / 2, Gravity.BOTTOM)
        listOf(leftTitle, rightTitle, topGrip, bottomTitle).forEach { grip(it); it.setPadding(dp(8), dp(14), dp(8), dp(14)) }
        sides[leftPanel] = Gravity.START
        sides[rightPanel] = Gravity.END
        sides[topPanel] = Gravity.TOP
        sides[bottomPanel] = Gravity.BOTTOM
        listOf(handles[0], leftTitle).forEach { drag(it, leftPanel) }
        listOf(handles[1], rightTitle).forEach { drag(it, rightPanel) }
        listOf(header, settingsGrip, topGrip).forEach { drag(it, topPanel) }
        listOf(bottomGrip, bottomTitle).forEach { drag(it, bottomPanel) }
        followers[leftPanel] = handles[0]
        followers[rightPanel] = handles[1]
        handles.forEach { it.elevation = dp(16).toFloat(); it.bringToFront() }
        setContentView(root)

        open(prefs.getString("last", "main.py")!!)
        if (checkSelfPermission(PERM) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(PERM), 1)
    }

    override fun onPause() { super.onPause(); save() }
    override fun onDestroy() { unregisterReceiver(receiver); super.onDestroy() }

    private fun horizontal(p: View) = sides[p] == Gravity.START || sides[p] == Gravity.END
    private fun sign(p: View) = if (sides[p] == Gravity.START || sides[p] == Gravity.TOP) 1f else -1f
    private fun size(p: View) = (if (horizontal(p)) p.layoutParams.width else p.layoutParams.height).toFloat()

    // f is how far the panel is open, from 0 to 1.
    private fun place(p: View, f: Float) {
        val offset = -sign(p) * (1 - f) * size(p)
        if (horizontal(p)) p.translationX = offset else p.translationY = offset
        follow()
    }

    private fun follow() {
        val covered = topPanel.visibility == View.VISIBLE || bottomPanel.visibility == View.VISIBLE
        followers.forEach { (p, h) ->
            h.visibility = if (covered) View.GONE else View.VISIBLE
            h.translationX = if (p.visibility == View.VISIBLE) sign(p) * (size(p) - Math.abs(p.translationX)) else 0f
        }
    }

    private fun prepare(p: View, f: Float) {
        sides.keys.filter { it !== p }.forEach { it.visibility = View.GONE }
        p.animate().cancel()
        if (p === leftPanel) refreshTree()
        if (p === rightPanel) refreshOutline()
        place(p, f)
        p.visibility = View.VISIBLE
        follow()
    }

    private fun settle(p: View, open: Boolean) {
        val end = if (open) 0f else -sign(p) * size(p)
        val a = p.animate().setDuration(180)
        if (horizontal(p)) a.translationX(end) else a.translationY(end)
        a.setUpdateListener { follow() }
        a.withEndAction { if (!open) p.visibility = View.GONE; follow() }
    }

    private fun show(p: View) {
        if (p.visibility == View.VISIBLE) return settle(p, false)
        prepare(p, 0f)
        settle(p, true)
    }

    private fun drag(grip: View, p: View) {
        var down = 0f
        var start = 0f
        var f = 0f
        var moved = false
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        grip.setOnTouchListener { _, e ->
            val pos = if (horizontal(p)) e.rawX else e.rawY
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    down = pos; moved = false
                    start = if (p.visibility == View.VISIBLE) 1f else 0f
                    f = start
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!moved && Math.abs(pos - down) > slop) { moved = true; prepare(p, start) }
                    if (moved) {
                        f = (start + sign(p) * (pos - down) / size(p)).coerceIn(0f, 1f)
                        place(p, f)
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (moved) settle(p, if (start == 0f) f > 0.25f else f > 0.75f)
                    else if (e.actionMasked == android.view.MotionEvent.ACTION_UP) show(p)
                }
            }
            true
        }
    }

    private fun refreshOutline() {
        outline.removeAllViews()
        val pattern = Regex("^\\s*(?:(?:public|private|static|async|pub)\\s+)*(def|class|function|fun|func|fn|struct)\\b.*")
        var offset = 0
        editor.text.toString().split("\n").forEachIndexed { n, line ->
            val at = offset
            if (pattern.matches(line)) outline.addView(label("${n + 1}: ${line.trim().take(40)}", "#D6DEEB").apply {
                setOnClickListener { settle(rightPanel, false); editor.requestFocus(); editor.setSelection(at) }
            })
            offset += line.length + 1
        }
        if (outline.childCount == 0) outline.addView(label("কিছু পাওয়া যায়নি", "#5F7E97"))
    }

    private fun hide() {
        listOf(leftPanel, rightPanel, topPanel, bottomPanel).forEach { it.animate().cancel(); it.visibility = View.GONE }
        follow()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (listOf(leftPanel, rightPanel, topPanel, bottomPanel).any { it.visibility == View.VISIBLE }) hide()
        else super.onBackPressed()
    }

    private fun refreshTree() {
        tree.removeAllViews()
        dir.walkTopDown().drop(1).sortedBy { it.relativeTo(dir).path }.forEach { f ->
            val path = f.relativeTo(dir).path
            val indent = "    ".repeat(path.count { it == '/' })
            val icon = if (f.isDirectory) "📂" else "📄"
            tree.addView(label("$indent$icon ${f.name}", "#D6DEEB").apply {
                setOnClickListener { if (f.isFile) { save(); open(path); hide() } }
                setOnLongClickListener { confirmDelete(f); true }
            })
        }
    }

    private fun confirmDelete(f: File) {
        AlertDialog.Builder(this).setMessage("${f.name} মুছবেন?")
            .setPositiveButton("মুছুন") { _, _ ->
                save()
                f.deleteRecursively()
                if (!File(dir, name).exists())
                    open(dir.walkTopDown().firstOrNull { it.isFile }?.relativeTo(dir)?.path ?: "main.py")
                refreshTree()
            }.setNegativeButton("বাতিল", null).show()
    }

    private fun create(folder: Boolean) {
        val input = field(if (folder) "যেমন: src" else "যেমন: src/app.js").apply { setTextColor(Color.BLACK) }
        AlertDialog.Builder(this).setTitle(if (folder) "নতুন ফোল্ডার" else "নতুন ফাইল").setView(input)
            .setPositiveButton("তৈরি করুন") { _, _ ->
                val p = input.text.toString().trim()
                if (!p.matches(Regex("([A-Za-z0-9_-]+/)*[A-Za-z0-9_.-]+")) || p.endsWith(".")) {
                    toast("ইংরেজি অক্ষরে সঠিক নাম দিন")
                } else if (folder) {
                    File(dir, p).mkdirs()
                    refreshTree()
                } else {
                    save()
                    File(dir, p).parentFile?.mkdirs()
                    open(p)
                    hide()
                }
            }.show()
    }

    // Termux's folders are private to Termux, so Termux lists them for us.
    private fun browse(path: String, newFolder: String = "") {
        if (checkSelfPermission(PERM) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(PERM), 1)
            return
        }
        val script = "p=\$1; p=\"\${p/#\\~/\$HOME}\"; [ -n \"\$2\" ] && mkdir -p \"\$p/\$2\" && p=\"\$p/\$2\"; " +
            "cd \"\$p\" 2>/dev/null || cd \"\$HOME\"; pwd; ls -1Ap | head -300"
        launch(listOf("-c", script, "ide", path, newFolder), terminal = false, browsing = true)
    }

    private fun showFolder(lines: List<String>) {
        val path = lines.firstOrNull()?.takeIf { it.startsWith("/") } ?: return toast("ফোল্ডার পড়া যায়নি। Termux সেটআপ দেখুন")
        val entries = lines.drop(1).filter { it.isNotEmpty() }.sortedBy { !it.endsWith("/") }
        val items = listOf("⬆ ওপরের ফোল্ডার", "🏠 Termux হোম", "📱 ফোন স্টোরেজ") +
            entries.map { if (it.endsWith("/")) "📂 $it" else "📄 $it" }
        AlertDialog.Builder(this).setTitle(path)
            .setItems(items.toTypedArray()) { _, i ->
                val next = when (i) {
                    0 -> path.substringBeforeLast('/').ifEmpty { "/" }
                    1 -> "~"
                    2 -> "/sdcard"
                    else -> entries[i - 3].let { if (it.endsWith("/")) "${path.trimEnd('/')}/${it.dropLast(1)}" else path }
                }
                browse(next)
            }
            .setPositiveButton("এটি বাছুন") { _, _ ->
                prefs.edit().putString("workdir", path).apply()
                cwd = ""
                toast("ওয়ার্কিং ডিরেক্টরি: $path")
            }
            .setNeutralButton("+ ফোল্ডার") { _, _ ->
                val input = field("নতুন ফোল্ডারের নাম").apply { setTextColor(Color.BLACK) }
                AlertDialog.Builder(this).setView(input)
                    .setPositiveButton("তৈরি করুন") { _, _ -> browse(path, input.text.toString().trim()) }.show()
            }
            .setNegativeButton("বাতিল", null).show()
    }

    private fun insert(t: String) {
        val a = minOf(editor.selectionStart, editor.selectionEnd).coerceAtLeast(0)
        val z = maxOf(editor.selectionStart, editor.selectionEnd).coerceAtLeast(0)
        editor.text.replace(a, z, t)
    }

    private fun findNext(q: String) {
        if (q.isEmpty()) return
        val s = editor.text.toString()
        var i = s.indexOf(q, maxOf(editor.selectionEnd, 0))
        if (i < 0) i = s.indexOf(q)
        if (i < 0) toast("পাওয়া যায়নি") else { editor.requestFocus(); editor.setSelection(i, i + q.length) }
    }

    private fun zoom(step: Int) {
        val sp = editor.textSize / resources.displayMetrics.scaledDensity
        editor.textSize = (sp + step).coerceIn(10f, 28f)
    }

    private fun lang() = langs.lastOrNull { it.file.substringAfterLast('.') == name.substringAfterLast('.') }
    private fun save() = File(dir, name).writeText(editor.text.toString())
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun open(file: String) {
        name = file
        val f = File(dir, file)
        editor.ext = file.substringAfterLast('.')
        editor.setText(if (f.exists()) f.readText() else lang()?.sample ?: "")
        header.text = "⚡ $file"
        prefs.edit().putString("last", file).apply()
        save()
    }

    private fun runFile(terminal: Boolean) {
        val l = lang() ?: return toast("এই ধরনের ফাইলের কোনো প্যাক নেই")
        if (!terminal) {
            if (bottomPanel.visibility != View.VISIBLE) show(bottomPanel)
            output.append("▶ $name\n")
        }
        send(l.run.replace(l.file, name), terminal = terminal)
    }

    private fun send(command: String, terminal: Boolean = false, shell: Boolean = false) {
        if (checkSelfPermission(PERM) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(PERM), 1)
            return
        }
        save()
        // Copy every project file into Termux, then run the command there.
        var script = "d=\$4; d=\"\${d/#\\~/\$HOME}\"; mkdir -p \"\$d\" && cd \"\$d\" || exit 1; " +
            "w=\$1; c=\$2; in=\$3; shift 4; " +
            "while [ \$# -gt 1 ]; do mkdir -p \"\$(dirname \"\$1\")\"; printf '%s' \"\$2\" > \"\$1\"; shift 2; done; "
        script += when {
            shell -> "[ -n \"\$w\" ] && cd \"\$w\"; eval \"\$c\"; echo; echo \"__CWD__\$PWD\""
            terminal -> "eval \"\$c\"; echo; read -p 'Press Enter to close...'"
            else -> "printf '%s' \"\$in\" | timeout 60 bash -c \"\$c\""
        }
        val args = mutableListOf("-c", script, "ide", cwd, command, stdin.text.toString(), workDir())
        dir.walkTopDown().filter { it.isFile }.forEach { args += it.relativeTo(dir).path; args += it.readText() }
        if (args.sumOf { it.length } > 100000) return toast("প্রোজেক্টটি পাঠানোর জন্য বেশি বড়")
        launch(args, terminal)
    }

    private fun launch(args: List<String>, terminal: Boolean, browsing: Boolean = false) {
        val intent = Intent("com.termux.RUN_COMMAND")
            .setClassName("com.termux", "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", "$BIN/bash")
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args.toTypedArray())
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", !terminal)
            .putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        if (!terminal) {
            val flags = PendingIntent.FLAG_ONE_SHOT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            intent.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", PendingIntent.getBroadcast(
                this, System.currentTimeMillis().toInt(),
                Intent("com.droidide.RESULT").setPackage(packageName).putExtra("browse", browsing), flags))
        }
        try {
            checkNotNull(startService(intent)) { "Termux পাওয়া যায়নি" }
        } catch (e: Exception) {
            toast("ত্রুটি: ${e.message}")
        }
    }

    private fun addPack() {
        val fields = listOf("নাম (Lua)", "ফাইল (main.lua)", "ইন্সটল (pkg install -y lua54)", "রান (lua5.4 main.lua)")
            .map { field(it).apply { setTextColor(Color.BLACK) } }
        AlertDialog.Builder(this).setTitle("নতুন ল্যাঙ্গুয়েজ প্যাক").setView(column(*fields.toTypedArray()))
            .setPositiveButton("যোগ করুন") { _, _ ->
                val (n, f, i, r) = fields.map { it.text.toString().trim() }
                if (listOf(n, f, i, r).any { it.isEmpty() } || langs.any { it.name == n }) {
                    toast("সব ঘর পূরণ করুন, নাম আলাদা দিন")
                } else {
                    val all = JSONArray(prefs.getString("custom", "[]"))
                    all.put(JSONObject().put("name", n).put("file", f).put("install", i).put("run", r))
                    prefs.edit().putString("custom", all.toString()).apply()
                    save()
                    recreate()
                }
            }.setNegativeButton("বাতিল", null).show()
    }
}
