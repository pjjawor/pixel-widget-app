package com.pixelwidget.ui.notif

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.pixelwidget.core.Format
import com.pixelwidget.data.notif.NotifEngine
import com.pixelwidget.data.notif.NotifHistory
import com.pixelwidget.data.notif.NotifRule
import com.pixelwidget.data.notif.NotifStore
import com.pixelwidget.ui.kit.Ui
import java.text.SimpleDateFormat
import java.util.Date

/** Historia: szukanie, co zrobiła reguła i dlaczego, nowa reguła z powiadomienia. */
internal class HistoryPart(private val a: NotifActivity) {
    private val ui get() = a.ui
    private var query = ""
    private var pkg: String? = null
    private var limit = PAGE

    fun build(root: LinearLayout) {
        val h = NotifHistory.get(a)
        val total = h.count()
        if (total == 0) {
            root.addView(ui.hint(if (NotifStore.opts(a).history) "Jeszcze pusto. Tu pojawi się każde nowe powiadomienie, także skasowane." else "Zapisywanie historii jest wyłączone w opcjach."), ui.lp(14)); return
        }
        val f = ui.field("🔍 Szukaj w powiadomieniach", query); root.addView(f, ui.lp(12))
        val apps = h.apps()
        if (pkg != null && apps.none { it.first == pkg }) pkg = null
        root.addView(ui.chipRow(ui.chip("Wszystkie", pkg == null, check = false) { pkg = null; limit = PAGE; a.build() }, *apps.map { (p, n) -> ui.chip(n, pkg == p, check = false) { pkg = p; limit = PAGE; a.build() } }.toTypedArray()), ui.lp(4))
        val box = ui.vbox(); root.addView(box)
        fill(box)
        f.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { val q = s?.toString() ?: ""; query = q; limit = PAGE; a.later(200) { if (q == query) fill(box) } }
        })
    }

    private fun fill(box: LinearLayout) {
        box.removeAllViews()
        val rows = NotifHistory.get(a).search(query, pkg, limit + 1)
        if (rows.isEmpty()) { box.addView(ui.hint("Nic nie znaleziono."), ui.lp(10)); return }
        var day = 0L; var card: LinearLayout? = null
        for (r in rows.take(limit)) {
            if (card == null || !Format.sameDay(day, r.at)) { day = r.at; box.addView(ui.header(dayName(r.at))); card = ui.card(8).also { box.addView(it) } } else card.addView(ui.divider())
            card.addView(row(r))
        }
        if (rows.size > limit) box.addView(ui.button("Pokaż starsze") { limit += PAGE; fill(box) }, ui.lp(12))
    }

    private fun dayName(ms: Long): String { val now = System.currentTimeMillis(); return if (Format.sameDay(ms, now)) "Dziś" else if (Format.sameDay(ms, now - 86_400_000L)) "Wczoraj" else SimpleDateFormat("EEEE, d MMMM", Format.PL).format(Date(ms)) }

    private fun row(r: NotifHistory.Row): LinearLayout {
        val l = ui.hbox().apply { gravity = Gravity.TOP; setPadding(ui.dp(2), ui.dp(10), ui.dp(2), ui.dp(10)); background = ui.touchBg(0, 12); minimumHeight = ui.dp(56); setOnClickListener { detail(r) } }
        l.addView(ImageView(a).apply { try { setImageDrawable(a.packageManager.getApplicationIcon(r.pkg)) } catch (_: Throwable) { setImageResource(com.pixelwidget.R.drawable.ic_notification) } }, LinearLayout.LayoutParams(ui.dp(32), ui.dp(32)).apply { topMargin = ui.dp(2) })
        val c = ui.vbox().apply { setPadding(ui.dp(10), 0, 0, 0) }
        val top = ui.hbox()
        top.addView(ui.text(r.title.ifEmpty { r.app }, 15f, Ui.FG, true, lines = 1), ui.weight())
        top.addView(ui.text(Format.hm(r.at), 13f, Ui.DIM).apply { setPadding(ui.dp(8), 0, 0, 0) })
        c.addView(top)
        val who = if (r.sender.isNotEmpty() && r.sender != r.title && r.group) r.sender + ": " else ""
        if (r.text.isNotEmpty()) c.addView(ui.text(who + r.text, 14f, Ui.DIM, lines = 2))
        if (r.rule.isNotEmpty() || r.outcome.isNotEmpty()) c.addView(ui.text(listOf(r.rule, r.outcome).filter { it.isNotEmpty() }.joinToString(": "), 13f, Ui.ACCENT, lines = 2).apply { setPadding(0, ui.dp(2), 0, 0) })
        l.addView(c, ui.weight())
        return l
    }

    /** Reguła z powiadomienia: aplikacja i osoba wpisane, resztę wybiera użytkownik. */
    fun ruleFrom(r: NotifHistory.Row): NotifRule {
        val chat = r.sender.isNotEmpty() || r.chat.isNotEmpty()
        val who = NotifEngine.withoutCount(r.chat.ifEmpty { r.sender }.ifEmpty { "" }).replace(',', ' ').trim()
        return NotifRule(apps = listOf(r.pkg), person = if (chat) who else "")
    }

    private fun detail(r: NotifHistory.Row) {
        val b = ui.vbox(16)
        fun line(t: String, color: Int = Ui.FG, size: Float = 15f) = b.addView(ui.text(t, size, color).apply { setTextIsSelectable(true); setPadding(0, 0, 0, ui.dp(8)) })
        line(r.app + " · " + SimpleDateFormat("d.MM, HH:mm:ss", Format.PL).format(Date(r.at)), Ui.DIM, 13f)
        if (r.sender.isNotEmpty() && r.sender != r.title) line("Od: ${r.sender}")
        if (r.text.isNotEmpty()) line(r.text)
        line(if (r.rule.isEmpty()) "Bez reguły" + (if (r.outcome.isEmpty()) "" else ": ${r.outcome}") else "Reguła „${r.rule}”: ${r.outcome.ifEmpty { "bez zmian" }}", Ui.ACCENT, 14f)
        // dlaczego (nie) zadziałały obecne reguły
        val rules = NotifStore.rules(a)
        if (rules.isNotEmpty()) {
            line("Obecne reguły dla tego powiadomienia:", Ui.DIM, 13f)
            val (dow, min) = NotifEngine.clock(r.at); var taken = false
            for (x in rules) {
                val why = if (!x.on) "wyłączona" else NotifEngine.mismatch(x, r.event(), dow, min)
                val t = when { why != null -> "✗ ${x.title(a::label)}: $why"; taken -> "– ${x.title(a::label)}: pasuje, ale wyżej jest inna"; else -> { taken = true; "✓ ${x.title(a::label)}: pasuje" } }
                line(t, if (why == null && t.startsWith("✓")) Ui.GREEN else Ui.DIM, 13f)
            }
        }
        val d = AlertDialog.Builder(a).setTitle(r.title.ifEmpty { r.app }).setView(ScrollView(a).apply { addView(b) }).setPositiveButton("Utwórz regułę") { _, _ -> a.edit(ruleFrom(r), true) }.setNegativeButton("Zamknij", null).create()
        fun action(t: String, f: () -> Unit) = b.addView(ui.button(t) { d.dismiss(); f() }, ui.lp(8))
        action("Kopiuj treść") { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(r.app, listOf(r.title, r.text).filter { it.isNotEmpty() }.joinToString("\n"))); a.toast("Skopiowano") }
        a.packageManager.getLaunchIntentForPackage(r.pkg)?.let { i -> action("Otwórz: ${r.app}") { a.open(i) } }
        action("Usuń z historii") { NotifHistory.get(a).delete(r.id); a.build(true) }
        action("Nie zapisuj powiadomień: ${r.app}") {
            AlertDialog.Builder(a).setTitle("Pomijać ${r.app} w historii?").setMessage("Zapisane już powiadomienia tej aplikacji też znikną. Reguły dalej będą dla niej działać.")
                .setPositiveButton("Pomijaj") { _, _ -> val o = NotifStore.opts(a); NotifStore.saveOpts(a, o.copy(skip = o.skip + r.pkg)); NotifHistory.get(a).deleteApp(r.pkg); a.build() }.setNegativeButton("Anuluj", null).show()
        }
        d.show()
    }

    private companion object { const val PAGE = 60 }
}
