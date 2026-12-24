package com.pixelwidget.ui.ssh

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.ssh.SshAsk
import com.pixelwidget.data.ssh.SshAskUi
import com.pixelwidget.data.ssh.SshManager
import com.pixelwidget.data.ssh.SshStore
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.tiles.Tools

/** Wspólne dla ekranów SSH: pytania w trakcie łączenia, blokada ekranem telefonu, okna edycji. */
abstract class SshBase : Activity(), SshAskUi {
    protected val ui by lazy { Ui(this) }
    private var asking = false

    companion object { const val REQ_LOCK = 901; private const val UNLOCK_MS = 5 * 60_000L; @Volatile private var unlockedAt = 0L }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try { window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG } catch (_: Throwable) {}
        if (SshStore.opts(this).secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onResume() {
        super.onResume(); SshManager.ui = this
        val km = getSystemService(KEYGUARD_SERVICE) as KeyguardManager; val locked = locked()
        if (!locked) afterUnlock?.let { afterUnlock = null; it() }
        window.decorView.findViewById<View>(android.R.id.content)?.visibility = if (locked) View.INVISIBLE else View.VISIBLE
        if (locked && !asking) {
            asking = true
            @Suppress("DEPRECATION") val i = km.createConfirmDeviceCredentialIntent("Klient SSH", "Potwierdź, że to Ty")
            if (i != null) startActivityForResult(i, REQ_LOCK) else asking = false
        }
    }

    override fun onPause() {
        super.onPause(); if (SshManager.ui === this) SshManager.ui = null
        // przedłużamy tylko trwające odblokowanie — samo pokazanie pytania o odcisk nie może się liczyć jako odblokowanie
        if (unlockedAt > 0 && !locked()) unlockedAt = System.currentTimeMillis()
    }

    private var afterUnlock: (() -> Unit)? = null
    private fun locked(): Boolean = SshStore.opts(this).lock && (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure && System.currentTimeMillis() - unlockedAt > UNLOCK_MS
    /** Łączenie i komendy dopiero po odblokowaniu (jeśli blokada jest włączona). */
    protected fun whenUnlocked(f: () -> Unit) { if (locked()) afterUnlock = f else f() }

    @Deprecated("Prosty wynik blokady ekranu")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        if (req == REQ_LOCK) { asking = false; if (res == RESULT_OK) unlockedAt = System.currentTimeMillis() else finish(); return }
        @Suppress("DEPRECATION") super.onActivityResult(req, res, data)
    }

    // ---------- pytania ----------

    override fun askTrust(host: String, type: String, fingerprint: String, old: String?, done: (Boolean) -> Unit) {
        val msg = if (old == null) "Łączysz się z tym serwerem pierwszy raz.\n\nSerwer: $host\nKlucz: $type\nOdcisk:\n$fingerprint\n\nJeśli możesz, porównaj odcisk z tym na serwerze."
        else "UWAGA: klucz serwera $host jest inny niż ostatnio.\n\nTak bywa po ponownej instalacji systemu, ale może też oznaczać, że ktoś podszywa się pod serwer.\n\nByło:\n$old\n\nJest:\n$fingerprint\n\nJeśli nic nie zmieniałeś na serwerze, wybierz „Przerwij”."
        val d = AlertDialog.Builder(this).setTitle(if (old == null) "Nowy serwer" else "⚠ Klucz serwera się zmienił").setMessage(msg)
            .setPositiveButton(if (old == null) "Ufam, połącz" else "Zaufaj nowemu") { _, _ -> done(true) }
            .setNegativeButton("Przerwij") { _, _ -> done(false) }.setOnCancelListener { done(false) }.create()
        d.setCanceledOnTouchOutside(false); d.show()
        d.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }

    override fun askSecret(title: String, prompt: String, echo: Boolean, canSave: Boolean, done: (SshAsk.Answer?) -> Unit) {
        val box = ui.vbox(20)
        box.addView(ui.text(prompt, 15f, Ui.FG))
        val (row, et) = field(null, "", secret = !echo); box.addView(row, ui.lp(10))
        val cb = CheckBox(this).apply { text = "Zapamiętaj (zaszyfrowane w telefonie)"; isChecked = true; setTextColor(Ui.FG); minHeight = ui.dp(48) }
        if (canSave) box.addView(cb, ui.lp(4))
        val d = AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("OK") { _, _ -> done(SshAsk.Answer(et.text.toString(), canSave && cb.isChecked)) }
            .setNegativeButton("Anuluj") { _, _ -> done(null) }.setOnCancelListener { done(null) }.create()
        d.setCanceledOnTouchOutside(false)
        d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show(); et.requestFocus()
    }

    // ---------- pola ----------

    /** Pole tekstowe z podpisem; hasła mają przycisk „pokaż”. */
    protected fun field(label: String?, value: String, hint: String = "", secret: Boolean = false, number: Boolean = false, lines: Int = 1, mono: Boolean = false): Pair<View, EditText> {
        val col = ui.vbox()
        if (label != null) col.addView(ui.text(label, 13f, Ui.DIM).apply { setPadding(ui.dp(4), 0, 0, ui.dp(4)) })
        val et = EditText(this).apply {
            setText(value); this.hint = hint; setTextColor(Ui.FG); setHintTextColor(0xFF85789B.toInt()); textSize = 16f
            background = ui.rounded(Ui.CARD, 12, Ui.LINE); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12)); minHeight = ui.dp(48)
            inputType = when {
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                number -> InputType.TYPE_CLASS_NUMBER
                lines > 1 -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            if (lines > 1) { minLines = lines; gravity = Gravity.TOP } else isSingleLine = true
            if (mono) typeface = android.graphics.Typeface.MONOSPACE
            if (label != null) contentDescription = label
        }
        if (secret) {
            val r = ui.hbox(); r.addView(et, ui.weight())
            r.addView(ui.link("pokaż") {}.also { b -> b.setOnClickListener {
                val show = b.text == "pokaż"; val p = et.selectionStart
                et.inputType = InputType.TYPE_CLASS_TEXT or if (show) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
                et.setSelection(p.coerceIn(0, et.length())); b.text = if (show) "ukryj" else "pokaż"
            } })
            col.addView(r)
        } else col.addView(et, ui.lp())
        return col to et
    }

    protected fun switch(t: String, sub: String?, v: Boolean, f: (Boolean) -> Unit): View {
        val r = ui.hbox().apply { minimumHeight = ui.dp(56) }
        val c = ui.vbox().apply { setPadding(ui.dp(4), ui.dp(8), ui.dp(8), ui.dp(8)) }
        c.addView(ui.text(t, 16f)); if (sub != null) c.addView(ui.text(sub, 13f, Ui.DIM))
        val s = android.widget.Switch(this).apply { isChecked = v; contentDescription = t; setOnCheckedChangeListener { _, b -> f(b) } }
        r.addView(c, ui.weight()); r.addView(s); r.setOnClickListener { s.toggle() }
        return r
    }

    /** Pasek górny: wstecz, ikona, tytuł. */
    protected fun topBar(title: String, onBack: () -> Unit): LinearLayout {
        val h = ui.hbox()
        h.addView(ui.link("‹", Ui.FG) { onBack() }.apply { textSize = 26f; contentDescription = "Wstecz" })
        h.addView(ui.text(title, 21f, Ui.FG, true, 1), ui.weight())
        return h
    }

    protected fun toolIcon(): ImageView = ImageView(this).apply { setImageBitmap(Tools.icon(this@SshBase, "ssh", Tools.theme(this@SshBase), ui.dp(44), false)) }

    protected fun page(): Pair<ScrollView, LinearLayout> {
        val sv = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(28)) }
        sv.addView(root); return sv to root
    }

    protected fun copy(t: String, secret: Boolean = false) {
        val c = ClipData.newPlainText("SSH", t)
        if (secret && Build.VERSION.SDK_INT >= 24) c.description.extras = PersistableBundle().apply { putBoolean(if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true) }
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(c)
        Toaster.show(this, "Skopiowano")
    }
    protected fun clip(): String = try { (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: "" } catch (_: Throwable) { "" }

    protected fun share(t: String) = try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), "Udostępnij")) } catch (_: Throwable) {}
    protected fun openUrl(u: String) { try { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u))) } catch (_: Throwable) { Toaster.show(this, "Brak aplikacji do otwarcia linku") } }

    /** Uzupełnia pola {…} komendy i pyta o potwierdzenie, gdy tak ustawiono; potem [go] z gotowym tekstem. */
    protected fun prepare(sn: SshStore.Snippet, server: String, go: (String) -> Unit) {
        fun confirm(cmd: String) {
            if (!sn.confirm) { go(cmd); return }
            AlertDialog.Builder(this).setTitle("Uruchomić „${sn.name}”?").setMessage("Serwer: $server\n\n$cmd").setPositiveButton("Uruchom") { _, _ -> go(cmd) }.setNegativeButton("Anuluj", null).show()
        }
        val fs = sn.fields()
        if (fs.isEmpty()) { confirm(sn.cmd); return }
        val box = ui.vbox(20); val ets = ArrayList<Pair<String, EditText>>()
        for (f in fs) { val (v, e) = field(f, ""); box.addView(v, ui.lp(8)); ets += f to e }
        AlertDialog.Builder(this).setTitle(sn.name).setView(box).setPositiveButton("Dalej") { _, _ -> confirm(sn.fill(ets.filter { it.second.text.isNotEmpty() }.associate { it.first to it.second.text.toString() })) }
            .setNegativeButton("Anuluj", null).show()
        ets.firstOrNull()?.second?.requestFocus()
    }

    /** Edycja zapisanej komendy. */
    protected fun editSnippet(sn0: SshStore.Snippet?, profile: String, done: () -> Unit) {
        val sn = sn0 ?: SshStore.Snippet(profile = "")
        val sv = ScrollView(this); val box = ui.vbox(20); sv.addView(box)
        val (nv, name) = field("Nazwa", sn.name, "np. Restart Nginx"); val (cv, cmd) = field("Polecenie", sn.cmd, "np. sudo systemctl restart {usługa}", lines = 2, mono = true)
        box.addView(nv); box.addView(cv, ui.lp(12)); box.addView(ui.hint("{słowo} w nawiasach = zapytam o wartość przed uruchomieniem."))
        var pid = sn.profile; var conf = sn.confirm; var enter = sn.enter
        val ps = SshStore.profiles(this)
        val where = ui.button("") {}
        fun lbl() { where.text = "Serwer: " + (ps.firstOrNull { it.id == pid }?.title ?: "wszystkie") }
        lbl(); where.setOnClickListener {
            val ids = listOf("") + ps.map { it.id }
            AlertDialog.Builder(this).setTitle("Dla którego serwera?").setItems((listOf("Wszystkie") + ps.map { it.title }).toTypedArray()) { _, i -> pid = ids[i]; lbl() }.show()
        }
        box.addView(where, ui.lp(10))
        box.addView(switch("Uruchom od razu", "Wyłączone: tylko wpisze polecenie w terminal", enter) { enter = it }, ui.lp(4))
        box.addView(switch("Pytaj przed uruchomieniem", "Dla restartów i usuwania", conf) { conf = it })
        val b = AlertDialog.Builder(this).setTitle(if (sn0 == null) "Nowa komenda" else "Komenda").setView(sv).setPositiveButton("Zapisz", null).setNegativeButton("Anuluj", null)
        if (sn0 != null) b.setNeutralButton("Usuń") { _, _ -> SshStore.deleteSnippet(this, sn.id); done() }
        val d = b.create(); d.show()
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val c = cmd.text.toString().trim(); if (c.isEmpty()) { cmd.error = "Wpisz polecenie"; return@setOnClickListener }
            SshStore.saveSnippet(this, sn.copy(name = name.text.toString().trim().ifEmpty { c.take(24) }, cmd = c, profile = pid, confirm = conf, enter = enter)); d.dismiss(); done()
        }
    }

    /** Praca w tle z wynikiem w wątku UI. */
    protected fun <T> bg(work: () -> T, done: (Result<T>) -> Unit) { Thread { val r = runCatching(work); runOnUiThread { if (!isFinishing && !isDestroyed) done(r) } }.start() }
}
