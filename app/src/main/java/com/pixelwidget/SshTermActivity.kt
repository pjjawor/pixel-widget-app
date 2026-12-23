package com.pixelwidget

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** Terminal: karty sesji, ekran, pasek klawiszy (Esc, Tab, Ctrl, strzałki…), zapisane komendy, pole wpisywania. */
class SshTermActivity : SshBase() {
    companion object {
        const val EXTRA_PROFILE = "profile"
        const val EXTRA_CMD = "cmd"
        fun intent(ctx: Context, profile: String) = Intent(ctx, SshTermActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra(EXTRA_PROFILE, profile).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        /** profil jednorazowy (szybkie połączenie bez zapisywania) */
        @Volatile var temp: SshStore.Profile? = null
    }

    private lateinit var tv: TermView
    private lateinit var root: LinearLayout
    private lateinit var tabs: LinearLayout
    private lateinit var bottom: LinearLayout
    private lateinit var status: LinearLayout
    private lateinit var selBar: LinearLayout
    private lateinit var down: TextView
    private var cur: SshSession? = null
    private var opts = SshStore.Opts()
    // klawisze przylepne: 0 wył., 1 na jeden znak, 2 na stałe
    private var ctrl = 0; private var alt = 0
    private var ctrlBtn: TextView? = null; private var altBtn: TextView? = null
    private var input: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        opts = SshStore.opts(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG) }
        tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(ui.link("‹", Ui.FG) { finish() }.apply { textSize = 26f; contentDescription = "Wróć (sesja działa dalej)" })
        head.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tabs) }, ui.weight())
        head.addView(ui.link("⚡", Ui.ACCENT) { snippets() }.apply { textSize = 18f; contentDescription = "Zapisane komendy" })
        head.addView(ui.link("⋮", Ui.FG) { menu() }.apply { textSize = 22f; contentDescription = "Menu" })
        root.addView(head)
        status = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(14), 0, ui.dp(6), 0); setBackgroundColor(Ui.CARD2); visibility = View.GONE }
        root.addView(status)
        tv = TermView(this)
        val frame = android.widget.FrameLayout(this)
        frame.addView(tv, android.widget.FrameLayout.LayoutParams(-1, -1))
        down = ui.link("↓ na dół", Ui.ON_ACCENT) { tv.toBottom(); down.visibility = View.GONE }.apply { background = ui.touchBg(Ui.ACCENT, 20); visibility = View.GONE; minHeight = ui.dp(40) }
        frame.addView(down, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, ui.dp(12), ui.dp(12)) })
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        selBar = selectionBar(); root.addView(selBar)
        bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(bottom)
        setContentView(root)
        tv.onText = { typed(it) }
        tv.onKey = { k, s, a, c -> key(k, s, a, c) }
        tv.onRaw = { cur?.send(it) }
        tv.onSize = { c, r -> cur?.resize(c, r) }
        tv.onFont = { opts.fontSp = it; SshStore.saveOpts(this, opts) }
        tv.onSelection = { selBar.visibility = if (it) View.VISIBLE else View.GONE }
        tv.onLink = { u -> AlertDialog.Builder(this).setTitle("Link").setMessage(u).setPositiveButton("Otwórz") { _, _ -> openUrl(u) }.setNeutralButton("Kopiuj") { _, _ -> copy(u) }.setNegativeButton("Anuluj", null).show() }
        applyOpts()
        whenUnlocked { open(intent) }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); whenUnlocked { open(i) } }

    private fun open(i: Intent) {
        val pid = i.getStringExtra(EXTRA_PROFILE); val fresh = i.getBooleanExtra("new", false); i.removeExtra("new")
        val pr = if (pid == null) null else SshManager.find(this, pid)
        val s = when {
            pr != null && !fresh -> SshManager.forProfile(pr.id).firstOrNull() ?: SshManager.open(this, pr)
            pr != null -> SshManager.open(this, pr)
            else -> SshManager.sessions.lastOrNull()
        }
        if (s == null) { startActivity(Intent(this, SshActivity::class.java)); finish(); return }
        i.getStringExtra(EXTRA_CMD)?.let { c -> i.removeExtra(EXTRA_CMD); s.typeWhenReady(c) }
        select(s)
    }

    private fun select(s: SshSession) {
        cur?.onChange = null; cur?.onBell = null
        cur = s
        tv.term = s.term
        hook(); renderTabs(); renderStatus()
    }

    private fun hook() {
        val s = cur ?: return
        s.onChange = { tv.refresh(); renderStatus(); down.visibility = if (tv.scrolledBack) View.VISIBLE else View.GONE }
        s.onBell = { if (opts.bell) tv.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
    }

    override fun onResume() { super.onResume(); hook(); tv.refresh(); renderTabs(); renderStatus() }
    override fun onPause() { super.onPause(); cur?.onChange = null; cur?.onBell = null }

    // ---------- pasek kart i stan ----------

    private var lastState: Any? = null

    private fun renderTabs() {
        tabs.removeAllViews()
        for (s in SshManager.sessions) {
            val on = s === cur
            val dot = when (s.state) { SshSession.State.READY -> Ui.GREEN; SshSession.State.CONNECTING -> Ui.ORANGE; else -> Ui.RED }
            val t = android.text.SpannableString("● " + s.profile.title.take(18)).apply { setSpan(android.text.style.ForegroundColorSpan(dot), 0, 1, 0) }
            tabs.addView(TextView(this).apply {
                text = t; textSize = 14f; setTextColor(if (on) Ui.FG else Ui.DIM); gravity = Gravity.CENTER; minHeight = ui.dp(40); setPadding(ui.dp(12), 0, ui.dp(12), 0); maxLines = 1
                background = ui.touchBg(if (on) Ui.CARD2 else Color.TRANSPARENT, 12)
                setOnClickListener { if (!on) select(s) }
                setOnLongClickListener { closeAsk(s); true }
            }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = ui.dp(4) })
        }
        tabs.addView(ui.link("+") { pickServer() }.apply { textSize = 20f; contentDescription = "Nowa sesja" })
    }

    private fun renderStatus() {
        val s = cur ?: return
        val k = listOf(s, s.state, s.error, SshManager.sessions.map { it.state })
        if (k == lastState) return
        lastState = k; renderTabs()
        val keep = opts.keepScreen && s.state == SshSession.State.READY
        if (keep) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.removeAllViews()
        if (s.state != SshSession.State.CLOSED) { status.visibility = View.GONE; return }
        status.visibility = View.VISIBLE
        status.addView(ui.text(s.error ?: "Sesja zakończona", 14f, Ui.FG, lines = 3), ui.weight())
        status.addView(ui.link("Połącz ponownie") { s.start() })
        status.addView(ui.link("Zamknij", Ui.DIM) { closeSession(s) })
    }

    private fun closeAsk(s: SshSession) {
        if (s.state == SshSession.State.CLOSED) { closeSession(s); return }
        AlertDialog.Builder(this).setTitle("Zakończyć sesję „${s.profile.title}”?").setMessage(if (s.profile.tmux) "Programy w tmux będą działać dalej na serwerze." else "Uruchomione w niej programy zostaną przerwane.")
            .setPositiveButton("Zakończ") { _, _ -> closeSession(s) }.setNegativeButton("Anuluj", null).show()
    }

    private fun closeSession(s: SshSession) {
        SshManager.close(s)
        if (s === cur) { val n = SshManager.sessions.lastOrNull(); if (n == null) { finish(); return }; select(n) } else renderTabs()
    }

    private fun pickServer() {
        val ps = SshStore.profiles(this).sortedByDescending { it.lastUsed }
        AlertDialog.Builder(this).setTitle("Nowa sesja").setItems((ps.map { it.title } + "Lista serwerów…").toTypedArray()) { _, i ->
            if (i < ps.size) select(SshManager.open(this, ps[i])) else startActivity(Intent(this, SshActivity::class.java))
        }.show()
    }

    // ---------- wpisywanie ----------

    private fun mods(): Pair<Boolean, Boolean> {
        val r = (ctrl > 0) to (alt > 0)
        if (ctrl == 1) ctrl = 0; if (alt == 1) alt = 0
        if (r.first || r.second) paintMods()
        return r
    }

    private fun typed(s: String) {
        val (c, a) = mods()
        if (!c && !a) { cur?.send(s); return }
        // Ctrl/Alt dotyczy pierwszego znaku
        cur?.send(TermKeys.text(s.take(1), a, c) + s.drop(1))
    }

    private fun key(k: String, shift: Boolean = false, a0: Boolean = false, c0: Boolean = false) {
        val s = cur ?: return; val (c, a) = mods()
        TermKeys.seq(k, s.term.appCursor, shift, a0 || a, c0 || c)?.let { s.send(it) }
    }

    private fun paintMods() {
        for ((b, v) in listOf(ctrlBtn to ctrl, altBtn to alt)) b?.apply { background = ui.touchBg(if (v > 0) Ui.ACCENT else Ui.CARD, 10, if (v == 2) Ui.FG else 0); setTextColor(if (v > 0) Ui.ON_ACCENT else Ui.FG) }
    }

    private fun buildBottom() {
        bottom.removeAllViews(); ctrlBtn = null; altBtn = null; input = null
        if (opts.inputBar) {
            val r = ui.hbox().apply { setPadding(ui.dp(8), ui.dp(4), ui.dp(4), ui.dp(2)) }
            val et = EditText(this).apply {
                hint = "Polecenie"; setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 15f; typeface = android.graphics.Typeface.MONOSPACE; isSingleLine = true
                background = ui.rounded(Ui.CARD, 12, Ui.LINE); setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10)); imeOptions = EditorInfo.IME_ACTION_SEND
                setOnEditorActionListener { _, _, _ -> sendLine(this); true }
            }
            input = et
            r.addView(et, ui.weight())
            r.addView(ui.link("↑", Ui.DIM) { history(et) }.apply { textSize = 18f; contentDescription = "Ostatnie polecenia" })
            r.addView(ui.link("Wyślij") { sendLine(et) })
            bottom.addView(r)
        }
        if (!opts.keysRow) return
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(ui.dp(6), ui.dp(4), ui.dp(6), ui.dp(6)) }
        for (k in opts.extraKeys.split(Regex("\\s+")).filter { it.isNotEmpty() }) row.addView(keyBtn(k), LinearLayout.LayoutParams(-2, ui.dp(42)).apply { rightMargin = ui.dp(5) })
        bottom.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        paintMods()
    }

    private fun keyBtn(k: String): TextView {
        val names = mapOf("UP" to "↑", "DOWN" to "↓", "LEFT" to "←", "RIGHT" to "→", "ESC" to "Esc", "TAB" to "Tab", "CTRL" to "Ctrl", "ALT" to "Alt", "ENTER" to "↵", "BKSP" to "⌫", "PGUP" to "PgUp", "PGDN" to "PgDn", "HOME" to "Home", "END" to "End", "DEL" to "Del", "INS" to "Ins")
        val desc = mapOf("UP" to "Strzałka w górę", "DOWN" to "Strzałka w dół", "LEFT" to "Strzałka w lewo", "RIGHT" to "Strzałka w prawo")
        val b = TextView(this).apply {
            text = names[k] ?: k; textSize = 15f; gravity = Gravity.CENTER; minWidth = ui.dp(44); setPadding(ui.dp(10), 0, ui.dp(10), 0); setTextColor(Ui.FG); background = ui.touchBg(Ui.CARD, 10); contentDescription = desc[k] ?: text
        }
        when (k) {
            "CTRL" -> { ctrlBtn = b; b.setOnClickListener { ctrl = if (ctrl == 0) 1 else 0; paintMods() }; b.setOnLongClickListener { ctrl = 2; paintMods(); true } }
            "ALT" -> { altBtn = b; b.setOnClickListener { alt = if (alt == 0) 1 else 0; paintMods() }; b.setOnLongClickListener { alt = 2; paintMods(); true } }
            else -> {
                val special = TermKeys.seq(k, false) != null
                val fire = { tv.toBottom(); b.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (special) key(k) else if (k.startsWith("^") && k.length == 2) cur?.send(TermKeys.text(k.drop(1), false, true)) else typed(k) }
                b.setOnClickListener { fire() }
                // przytrzymane strzałki i Backspace powtarzają się
                if (k in setOf("UP", "DOWN", "LEFT", "RIGHT", "BKSP", "DEL", "PGUP", "PGDN")) {
                    val rep = object : Runnable { override fun run() { fire(); b.postDelayed(this, 60) } }
                    b.setOnLongClickListener { b.post(rep); true }
                    @Suppress("ClickableViewAccessibility") b.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) b.removeCallbacks(rep); false }
                }
            }
        }
        return b
    }

    private fun sendLine(et: EditText) {
        val s = cur ?: return; val t = et.text.toString()
        if (!s.askingPassword()) SshStore.addHistory(this, s.profile.id, t)
        s.send(t + "\r"); et.setText(""); tv.toBottom()
    }

    private fun history(et: EditText) {
        val h = SshStore.history(this, cur?.profile?.id ?: return)
        if (h.isEmpty()) { Toaster.show(this, "Brak zapisanych poleceń"); return }
        AlertDialog.Builder(this).setTitle("Ostatnie polecenia").setItems(h.toTypedArray()) { _, i -> et.setText(h[i]); et.setSelection(et.length()) }
            .setNeutralButton("Wyczyść") { _, _ -> SshStore.p(this).edit().remove("hist_${cur?.profile?.id}").apply() }.show()
    }

    private fun selectionBar(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Ui.CARD2); visibility = View.GONE; gravity = Gravity.CENTER_VERTICAL
        addView(ui.link("Kopiuj") { copy(tv.selectedText()); tv.clearSelection() })
        addView(ui.link("Wklej") { tv.clearSelection(); pasteAsk() })
        addView(ui.link("Udostępnij") { share(tv.selectedText()); tv.clearSelection() })
        addView(ui.link("Wszystko") { tv.selectAll() })
        addView(View(this@SshTermActivity), LinearLayout.LayoutParams(0, 1, 1f))
        addView(ui.link("✕", Ui.DIM) { tv.clearSelection() }.apply { contentDescription = "Anuluj zaznaczenie" })
    }

    /** Wklejenie wielu linii bez trybu bracketed paste uruchamia je od razu — wtedy pytamy. */
    private fun pasteAsk() {
        val s = cur ?: return; val t = clip(); if (t.isEmpty()) { Toaster.show(this, "Schowek jest pusty"); return }
        val lines = t.trimEnd().lines().size
        if (lines > 1 && !s.term.bracketedPaste) AlertDialog.Builder(this).setTitle("Wkleić $lines linii?").setMessage(t.take(600)).setPositiveButton("Wklej") { _, _ -> s.paste(t) }.setNegativeButton("Anuluj", null).show()
        else s.paste(t)
    }

    // ---------- komendy ----------

    private fun snippets() {
        val s = cur ?: return; val l = SshStore.snippetsFor(this, s.profile.id)
        val sv = android.widget.ScrollView(this); val box = ui.vbox(12); sv.addView(box)
        val d = AlertDialog.Builder(this).setTitle("Komendy").setView(sv).setPositiveButton("+ Nowa") { _, _ -> editSnippet(null, s.profile.id) { snippets() } }.setNegativeButton("Zamknij", null).create()
        for (sn in l) box.addView(ui.row("", sn.name, sn.cmd, null, {
            d.dismiss(); prepare(sn, s.profile.title) { cmd -> SshStore.usedSnippet(this, sn.id); if (sn.enter) s.send(cmd.replace("\n", "\r") + "\r") else s.paste(cmd); tv.toBottom() }
        }, { d.dismiss(); editSnippet(sn, s.profile.id) { snippets() } }))
        if (l.isEmpty()) box.addView(ui.hint("Brak zapisanych komend."))
        else box.addView(ui.hint("Przytrzymaj, żeby edytować."))
        d.show()
    }

    // ---------- menu ----------

    private fun menu() {
        val s = cur ?: return; val saved = SshStore.profile(this, s.profile.id) != null
        val items = ArrayList<Pair<String, () -> Unit>>()
        items += "Wklej" to { pasteAsk() }
        items += "Pliki na serwerze" to { startActivity(SshFilesActivity.intent(this, s.profile.id)) }
        items += (if (opts.inputBar) "Ukryj pole wpisywania" else "Pokaż pole wpisywania (podpowiedzi, dyktowanie)") to { opts.inputBar = !opts.inputBar; SshStore.saveOpts(this, opts); buildBottom() }
        items += "Kolory: ${tv.scheme.name}" to { pickScheme() }
        items += "Rozmiar tekstu: ${fmt(opts.fontSp)}" to { fontDialog() }
        if (s.tunnelInfo.isNotEmpty()) items += "Otwórz przekierowany port w przeglądarce" to { val t = SshStore.tunnels(s.profile.tunnels); if (t.size == 1) openUrl("http://127.0.0.1:${t[0].local}") else AlertDialog.Builder(this).setItems(t.map { "$it" }.toTypedArray()) { _, i -> openUrl("http://127.0.0.1:${t[i].local}") }.show() }
        items += "Kopiuj cały tekst" to { copy(s.term.allText()) }
        items += "Udostępnij cały tekst" to { share(s.term.allText()) }
        items += "Wyczyść historię ekranu" to { s.term.wipe(); tv.refresh() }
        if (!saved) items += "Zapisz ten serwer" to { SshStore.saveProfile(this, s.profile.copy(name = s.profile.title)); Toaster.show(this, "Zapisano na liście serwerów") }
        if (s.state != SshSession.State.CLOSED) items += "Zakończ sesję" to { closeAsk(s) }
        AlertDialog.Builder(this).setTitle(s.profile.title).setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun fmt(f: Float) = if (f % 1f == 0f) "${f.toInt()}" else "$f"

    private fun pickScheme() {
        val a = TermScheme.ALL
        AlertDialog.Builder(this).setTitle("Kolory terminala").setSingleChoiceItems(a.map { it.name }.toTypedArray(), a.indexOf(tv.scheme)) { d, i -> opts.scheme = a[i].id; SshStore.saveOpts(this, opts); tv.scheme = a[i]; d.dismiss() }.show()
    }

    private fun fontDialog() {
        val box = ui.hbox().apply { gravity = Gravity.CENTER; setPadding(ui.dp(20), ui.dp(12), ui.dp(20), 0) }
        val v = ui.text(fmt(opts.fontSp), 22f, Ui.FG, true).apply { gravity = Gravity.CENTER; minWidth = ui.dp(80) }
        fun ch(d: Float) { tv.fontSp += d; opts.fontSp = tv.fontSp; SshStore.saveOpts(this, opts); v.text = fmt(opts.fontSp) }
        box.addView(ui.button("A−") { ch(-1f) }); box.addView(v); box.addView(ui.button("A+") { ch(1f) })
        AlertDialog.Builder(this).setTitle("Rozmiar tekstu").setMessage("Możesz też powiększać ekran dwoma palcami.").setView(box).setPositiveButton("Gotowe", null).show()
    }

    private fun applyOpts() { tv.scheme = TermScheme.byId(opts.scheme); tv.fontSp = opts.fontSp; tv.blink = opts.ligCursorBlink; buildBottom() }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (opts.volumeFont && (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN)) { tv.fontSp += if (code == KeyEvent.KEYCODE_VOLUME_UP) 1f else -1f; opts.fontSp = tv.fontSp; SshStore.saveOpts(this, opts); return true }
        return super.onKeyDown(code, e)
    }
}
