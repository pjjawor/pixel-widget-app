package com.pixelwidget

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Jedna komenda bez terminala: uruchamia i pokazuje wynik (z listy, kafelka widgetu albo skrótu). */
class SshRunActivity : SshBase() {
    companion object {
        const val EXTRA_RAW = "raw"
        fun intent(ctx: Context, profile: String, snippet: String) = Intent(ctx, SshRunActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("profile", profile).putExtra("snippet", snippet).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        private val ANSI = Regex("\u001b(\\[[0-9;?]*[ -/]*[@-~]|\\][^\u0007\u001b]*(\u0007|\u001b\\\\)|[()][A-Z0-9]|.)")
        fun plain(s: String) = ANSI.replace(s, "").replace("\r\n", "\n").replace("\r", "\n").trimEnd()
    }

    private lateinit var root: LinearLayout
    private var started = false

    override fun onCreate(b: Bundle?) { super.onCreate(b); val (sv, r) = page(); root = r; setContentView(sv); whenUnlocked { begin() } }

    private fun begin() {
        val p = SshManager.find(this, intent.getStringExtra("profile") ?: ""); val sid = intent.getStringExtra("snippet") ?: ""
        val raw = intent.getStringExtra(EXTRA_RAW)
        val sn = if (raw != null) SshStore.Snippet(id = "", name = raw.take(30), cmd = raw) else SshStore.snippets(this).firstOrNull { it.id == sid }
        root.removeAllViews()
        if (p == null || sn == null) { root.addView(topBar("Komenda SSH") { finish() }); root.addView(ui.hint("Tego serwera albo komendy już nie ma. Usuń kafelek i dodaj nowy.", size = 15f)); return }
        root.addView(topBar(sn.name) { finish() }); root.addView(ui.text("na ${p.title}", 14f, Ui.DIM).apply { setPadding(ui.dp(12), 0, 0, 0) })
        val out = ui.vbox(); root.addView(out, ui.lp(8))
        fun run(cmd: String) {
            started = true
            out.removeAllViews(); out.addView(ui.text(cmd, 14f, Ui.ACCENT).apply { typeface = android.graphics.Typeface.MONOSPACE; setPadding(ui.dp(4), 0, 0, ui.dp(10)) }); out.addView(ui.text("Uruchamiam…", 15f, Ui.DIM))
            if (sid.isNotEmpty()) SshStore.usedSnippet(this, sid)
            // komenda pełnoekranowa (top, vim) nie działa bez terminala — podpowiadamy
            bg({ SshManager.withSession(this, p) { Ssh.exec(it, cmd, 60_000) } }) { r ->
                out.removeViewAt(1)
                r.onSuccess { x -> show(out, x, cmd, p) { run(cmd) } }.onFailure { out.addView(ui.text(Ssh.explain(it, p), 16f, Ui.FG)); buttons(out, cmd, p, "") { run(cmd) } }
            }
        }
        prepare(sn, p.title) { run(it) }
        if (!started) out.addView(ui.hint("Czekam na potwierdzenie."))
    }

    internal fun show(out: LinearLayout, x: Ssh.ExecResult, cmd: String, p: SshStore.Profile, again: () -> Unit) {
        val t = plain(x.out); val e = plain(x.err)
        out.addView(ui.text(if (x.ok) "✓ Gotowe w ${sec(x.ms)}" else "✗ Kod ${x.code} po ${sec(x.ms)}", 15f, if (x.ok) Ui.GREEN else Ui.RED, true))
        if (t.isNotEmpty() || e.isNotEmpty()) {
            val c = ui.card(12)
            fun block(s: String, col: Int) = c.addView(android.widget.HorizontalScrollView(this).apply { addView(TextView(this@SshRunActivity).apply { text = s; textSize = 13f; setTextColor(col); typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true); setLineSpacing(0f, 1.1f) }) })
            if (t.isNotEmpty()) block(t, Ui.FG); if (e.isNotEmpty()) block(e, Ui.ORANGE)
            out.addView(c, ui.lp(10))
        } else out.addView(ui.hint("Komenda nic nie wypisała."))
        if (x.cut) out.addView(ui.hint("Wynik jest bardzo długi — pokazuję początek.", Ui.ORANGE))
        if ("terminal" in e.lowercase() || "tty" in e.lowercase() || "TERM" in e) out.addView(ui.hint("Ta komenda potrzebuje pełnego terminala.", Ui.ORANGE))
        buttons(out, cmd, p, (t + "\n" + e).trim(), again)
    }

    private fun sec(ms: Long) = String.format(java.util.Locale("pl"), "%.1f s", ms / 1000.0)

    private fun buttons(out: LinearLayout, cmd: String, p: SshStore.Profile, t: String, again: () -> Unit) {
        val r = ui.hbox(); r.addView(ui.button("Jeszcze raz", true) { again() }, ui.weight()); r.addView(ui.button("W terminalu") { startActivity(SshTermActivity.intent(this, p.id).putExtra(SshTermActivity.EXTRA_CMD, cmd)) }, ui.weight(1f, 8)); out.addView(r, ui.lp(16))
        if (t.isNotEmpty()) { val q = ui.hbox(); q.addView(ui.button("Kopiuj") { copy(t) }, ui.weight()); q.addView(ui.button("Udostępnij") { share(t) }, ui.weight(1f, 8)); out.addView(q, ui.lp(8)) }
    }
}
