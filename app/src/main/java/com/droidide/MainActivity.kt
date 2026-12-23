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

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val r = i.getBundleExtra("result") ?: return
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
            addView(chip("📦") { show(rightPanel) })
        }
        val keys = listOf("⇥", "{", "}", "(", ")", "[", "]", ";", ":", "\"", "'", "=", "<", ">", "/")
            .map { k -> chip(k) { insert(if (k == "⇥") "    " else k) } }
        val main = column(bar)
        main.addView(editor, LinearLayout.LayoutParams(-1, 0, 1f))
        main.addView(row(*keys.toTypedArray()))
        main.addView(chip("▲ ফলাফল ও শেল") { show(bottomPanel) }, LinearLayout.LayoutParams(-1, -2))

        // Left: files and folders
        tree = column()
        leftPanel = column(label("প্রোজেক্ট"),
            row(chip("+ ফাইল") { create(false) }, chip("+ ফোল্ডার") { create(true) }),
            ScrollView(this).apply { addView(tree) })

        // Top: editor tools
        val find = field("খুঁজুন")
        val repl = field("বদলে লিখুন")
        topPanel = column(label("টুলস"), find, repl,
            row(chip("খুঁজুন") { findNext(find.text.toString()) },
                chip("সব বদলান") {
                    val q = find.text.toString()
                    if (q.isNotEmpty()) editor.setText(editor.text.toString().replace(q, repl.text.toString()))
                }),
            row(chip("↶") { editor.onTextContextMenuItem(android.R.id.undo) },
                chip("↷") { editor.onTextContextMenuItem(android.R.id.redo) },
                chip("A−") { zoom(-1) }, chip("A+") { zoom(1) },
                chip("💾 সেভ") { save(); toast("সেভ হয়েছে") }))

        // Right: language packs
        val packList = column()
        langs.forEach { l -> packList.addView(chip("⬇ ${l.name}") { send(l.install, terminal = true) }) }
        rightPanel = column(label("ল্যাঙ্গুয়েজ প্যাক"), chip("+ নতুন প্যাক") { addPack() },
            ScrollView(this).apply { addView(packList) })

        // Bottom: output and shell
        output = label("", "#ADDB67").apply { typeface = Typeface.MONOSPACE; textSize = 13f; setTextIsSelectable(true) }
        stdin = field("প্রোগ্রামের ইনপুট (stdin)")
        val cmd = field("$ কমান্ড লিখুন")
        bottomPanel = column(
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
        // Thin handles on the leftPanel and rightPanel edges
        for ((g, p) in listOf(Gravity.START to leftPanel, Gravity.END to rightPanel))
            root.addView(label("┃").apply { alpha = 0.6f; setPadding(0, dp(24), 0, dp(24)); setOnClickListener { show(p) } },
                FrameLayout.LayoutParams(dp(14), -2, g or Gravity.CENTER_VERTICAL))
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
        panel(topPanel, -1, -2, Gravity.TOP)
        panel(bottomPanel, -1, h / 2, Gravity.BOTTOM)
        setContentView(root)

        open(prefs.getString("last", "main.py")!!)
        if (checkSelfPermission(PERM) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(PERM), 1)
    }

    override fun onPause() { super.onPause(); save() }
    override fun onDestroy() { unregisterReceiver(receiver); super.onDestroy() }

    private fun show(p: View) {
        val wasOpen = p.visibility == View.VISIBLE
        hide()
        if (wasOpen) return
        if (p === leftPanel) refreshTree()
        p.visibility = View.VISIBLE
        p.alpha = 0f
        p.translationX = if (p === leftPanel) -dp(200).toFloat() else if (p === rightPanel) dp(200).toFloat() else 0f
        p.translationY = if (p === topPanel) -dp(200).toFloat() else if (p === bottomPanel) dp(200).toFloat() else 0f
        p.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(180).start()
    }

    private fun hide() = listOf(leftPanel, rightPanel, topPanel, bottomPanel).forEach { it.visibility = View.GONE }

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
        var script = "d=\$HOME/droidide/workspace; mkdir -p \"\$d\"; cd \"\$d\"; " +
            "w=\$1; c=\$2; in=\$3; shift 3; " +
            "while [ \$# -gt 1 ]; do mkdir -p \"\$(dirname \"\$1\")\"; printf '%s' \"\$2\" > \"\$1\"; shift 2; done; "
        script += when {
            shell -> "[ -n \"\$w\" ] && cd \"\$w\"; eval \"\$c\"; echo; echo \"__CWD__\$PWD\""
            terminal -> "eval \"\$c\"; echo; read -p 'Press Enter to close...'"
            else -> "printf '%s' \"\$in\" | timeout 60 bash -c \"\$c\""
        }
        val args = mutableListOf("-c", script, "ide", cwd, command, stdin.text.toString())
        dir.walkTopDown().filter { it.isFile }.forEach { args += it.relativeTo(dir).path; args += it.readText() }
        if (args.sumOf { it.length } > 100000) return toast("প্রোজেক্টটি পাঠানোর জন্য বেশি বড়")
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
                Intent("com.droidide.RESULT").setPackage(packageName), flags))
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
