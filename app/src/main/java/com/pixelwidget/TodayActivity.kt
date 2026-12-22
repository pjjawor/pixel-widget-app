package com.pixelwidget

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.os.Bundle
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Ekran „Dziś”: najważniejsze informacje pełnymi zdaniami; w trybie układania włącza się je i zmienia kolejność. */
class TodayActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var root: LinearLayout
    private lateinit var sv: ScrollView
    private var edit = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); ui = Ui(this)
        try { window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG } catch (_: Throwable) {}
        sv = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(30)) }
        sv.addView(root); setContentView(sv); edit = intent.getBooleanExtra("edit", false)
    }

    override fun onResume() { super.onResume(); build() }
    override fun onPause() { super.onPause(); if (edit) try { Updater.updateAll(applicationContext) } catch (_: Throwable) {} }
    @Deprecated("") override fun onBackPressed() { if (edit && !intent.getBooleanExtra("edit", false)) { edit = false; build() } else @Suppress("DEPRECATION") super.onBackPressed() }

    private fun glyph(n: String, c: Int) = TextView(this).apply { text = Icons.glyph(this@TodayActivity, n) ?: ""; typeface = Icons.typeface(this@TodayActivity); textSize = 24f; setTextColor(c); gravity = Gravity.CENTER; includeFontPadding = false }

    private fun build() {
        root.removeAllViews()
        val now = System.currentTimeMillis(); val pl = Locale("pl", "PL")
        val h = ui.hbox(); val col = ui.vbox()
        col.addView(ui.title(if (edit) "Ułóż ekran „Dziś”" else SimpleDateFormat("EEEE", pl).format(Date(now)).replaceFirstChar { it.uppercase() }))
        if (!edit) col.addView(ui.text(SimpleDateFormat("d MMMM", pl).format(Date(now)), 16f, Ui.DIM))
        h.addView(col, ui.weight()); h.addView(ui.link(if (edit) "Gotowe" else "Ułóż") { edit = !edit; build(); sv.scrollTo(0, 0) }); root.addView(h)
        if (edit) { editor(); return }
        val lines = Today.lines(this, DataSource.snapshot(this))
        for (l in lines) {
            val go = Today.intent(this, l.go)
            val r = ui.hbox().apply { background = if (go != null || l.go == "count") ui.touchBg(Ui.CARD, 16) else ui.rounded(Ui.CARD, 16); setPadding(ui.dp(14), ui.dp(13), ui.dp(14), ui.dp(13)); minimumHeight = ui.dp(56) }
            r.addView(glyph(l.icon, if (l.urgent) Ui.ORANGE else Ui.ACCENT), LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)))
            val t = ui.vbox().apply { setPadding(ui.dp(14), 0, 0, 0) }
            t.addView(ui.text(l.text, 17f, Ui.FG).apply { setLineSpacing(0f, 1.08f) }); if (l.sub.isNotBlank()) t.addView(ui.text(l.sub, 14f, Ui.DIM).apply { setPadding(0, ui.dp(3), 0, 0) })
            r.addView(t, ui.weight())
            if (l.go == "count") r.setOnClickListener { countdowns() } else if (go != null) r.setOnClickListener { try { startActivity(go) } catch (_: Throwable) { Toaster.show(this, "Brak aplikacji do otwarcia") } }
            root.addView(r, ui.lp(8))
        }
        if (lines.isEmpty()) root.addView(ui.hint("Wszystko jest wyłączone. Dotknij „Ułóż”, żeby coś włączyć.", size = 15f), ui.lp(12))
        root.addView(ui.link("+ Dodaj odliczanie (urlop, urodziny…)") { countdowns() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(10))
    }

    private fun editor() {
        root.addView(ui.hint("Włącz to, co chcesz widzieć. Strzałki zmieniają kolejność. Tak samo ułoży się klocek „Dziś” na widgecie.", size = 14f))
        val c = ui.card(8); val ord = Today.order(this).toMutableList()
        for ((i, id) in ord.withIndex()) {
            if (i > 0) c.addView(ui.divider())
            val name = Today.ALL.first { it.first == id }.second; val r = ui.hbox().apply { minimumHeight = ui.dp(52) }
            r.addView(CheckBox(this).apply { isChecked = Today.on(this@TodayActivity, id); text = name; textSize = 16f; setTextColor(Ui.FG); minHeight = ui.dp(48); setOnCheckedChangeListener { _, v -> Today.setOn(this@TodayActivity, id, v) } }, ui.weight())
            fun mv(d: Int) { val j = i + d; if (j in ord.indices) { ord.add(j, ord.removeAt(i)); Today.setOrder(this, ord); val y = sv.scrollY; build(); sv.post { sv.scrollTo(0, y) } } }
            r.addView(ui.link("↑", if (i == 0) Ui.LINE else Ui.ACCENT) { mv(-1) }.apply { textSize = 18f; contentDescription = "Wyżej: $name" }); r.addView(ui.link("↓", if (i == ord.size - 1) Ui.LINE else Ui.ACCENT) { mv(1) }.apply { textSize = 18f; contentDescription = "Niżej: $name" })
            c.addView(r)
        }
        root.addView(c, ui.lp(10)); root.addView(ui.button("Moje odliczania") { countdowns() }, ui.lp(12))
    }

    private fun countdowns() {
        val l = Today.counts(this); val now = System.currentTimeMillis()
        val names = l.map { c -> val n = Today.daysTo(c, now); c.name + " — " + if (n < 0) "minęło" else if (n == 0) "dziś" else "za " + Today.days(n) }
        AlertDialog.Builder(this).setTitle("Odliczania").apply { if (l.isEmpty()) setMessage("Dodaj datę, na którą czekasz.") else setItems(names.toTypedArray()) { _, i ->
            AlertDialog.Builder(this@TodayActivity).setTitle(l[i].name).setItems(arrayOf("Zmień", "Usuń")) { _, w -> if (w == 0) editCount(l[i]) else { Today.setCounts(this@TodayActivity, l.filterIndexed { k, _ -> k != i }); build() } }.show() } }
            .setPositiveButton("+ Dodaj") { _, _ -> editCount(null) }.setNegativeButton("Zamknij", null).show()
    }

    private fun editCount(c: Today.Count?) {
        val cal = Calendar.getInstance(); var y = c?.y ?: cal.get(Calendar.YEAR); var m = c?.m ?: (cal.get(Calendar.MONTH) + 1); var d = c?.d ?: cal.get(Calendar.DAY_OF_MONTH)
        val box = ui.vbox(20)
        val et = EditText(this).apply { setText(c?.name ?: ""); hint = "np. Urlop"; setTextColor(Ui.FG); setHintTextColor(Ui.DIM); isSingleLine = true; background = ui.rounded(Ui.CARD, 12, Ui.LINE); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12)) }
        box.addView(et); val b = ui.button("") {}; fun lbl() { b.text = "Data: $d.${"%02d".format(m)}.$y" }; lbl()
        b.setOnClickListener { DatePickerDialog(this, { _, yy, mm, dd -> y = yy; m = mm + 1; d = dd; lbl() }, y, m - 1, d).show() }; box.addView(b, ui.lp(12))
        val cb = CheckBox(this).apply { text = "Co roku (urodziny, rocznica)"; isChecked = c?.yearly ?: false; setTextColor(Ui.FG); minHeight = ui.dp(48) }; box.addView(cb, ui.lp(6))
        AlertDialog.Builder(this).setTitle(if (c == null) "Nowe odliczanie" else "Odliczanie").setView(box).setPositiveButton("Zapisz") { _, _ ->
            val n = et.text.toString().trim(); if (n.isEmpty()) { Toaster.show(this, "Wpisz nazwę"); return@setPositiveButton }
            Today.setCounts(this, Today.counts(this).filterNot { c != null && it.name == c.name && it.y == c.y && it.m == c.m && it.d == c.d } + Today.Count(n, y, m, d, cb.isChecked)); Today.setOn(this, "count", true); build(); try { Updater.updateAll(applicationContext) } catch (_: Throwable) {}
        }.setNegativeButton("Anuluj", null).show()
    }
}
