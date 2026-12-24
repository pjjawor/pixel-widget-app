package com.pixelwidget.ui.transit

import android.app.AlertDialog
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TimePicker
import com.pixelwidget.core.Format
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.ui.kit.Ui
import java.util.Calendar

/** Opcje trasy: czas, środki transportu, przesiadki, tempo, dojście. */
class TripOptions(host: TransitActivity) : TransitPart(host) {
    /** Skrót ustawień wyszukiwania na przycisku (domyślne → „Opcje”). */
    fun optsSummary(): String {
        val p = ArrayList<String>()
        if (!opts.trams) p += "autobusy" else if (!opts.buses) p += "tramwaje"
        if (opts.maxTransfers != 2) p += when (opts.maxTransfers) { 0 -> "bez przesiadek"; 1 -> "1 przesiadka"; else -> "dowolne przesiadki" }
        if (opts.maxWalkM != 700) p += "dojście ${opts.maxWalkM} m"
        if (opts.profile != 1) p += if (opts.profile == 0) "najszybsze" else "mało przesiadek"
        return p.joinToString(" · ").ifEmpty { "Opcje" }
    }

    /** Wszystkie ustawienia wyszukiwania w jednym oknie (zamiast rzędów przycisków na ekranie). */
    fun optionsDialog() {
        val box = ui.vbox(16)
        var changed = false
        fun render() {
            box.removeAllViews()
            fun label(t: String) = box.addView(ui.text(t, 14f, Ui.ACCENT, true), ui.lp(if (box.childCount == 0) 0 else 14))
            label("Jak szukać")
            box.addView(ui.segmented(listOf("Najszybciej", "Optymalnie", "Mało przesiadek"), opts.profile) { opts.profile = it; Planner.saveOpts(a, opts); changed = true; render() }, ui.lp(6))
            box.addView(ui.hint(when (opts.profile) {
                0 -> "Najkrótszy czas, nawet z ciasną przesiadką (zapas 1 min)."
                1 -> "Krótko i z bezpiecznym zapasem na przesiadkę (2 min)."
                else -> "Najmniej przesiadek, z wygodnym zapasem (4 min)."
            }, Ui.DIM, 12f))
            label("Czym")
            box.addView(ui.chipRow(
                ui.chip("🚋 Tramwaje", opts.trams) { if (opts.trams && !opts.buses) Toaster.show(a, "Zostaw co najmniej jeden środek transportu") else { opts.trams = !opts.trams; Planner.saveOpts(a, opts); changed = true; render() } },
                ui.chip("🚌 Autobusy", opts.buses) { if (opts.buses && !opts.trams) Toaster.show(a, "Zostaw co najmniej jeden środek transportu") else { opts.buses = !opts.buses; Planner.saveOpts(a, opts); changed = true; render() } },
            ), ui.lp(4))
            label("Ograniczenia")
            val done = { changed = true; render() }
            box.addView(ui.row("🔁", "Przesiadki", transfersLabel().removePrefix("🔁 "), "›", { pickTransfers(done) }))
            box.addView(ui.row("🚶", "Dojście do przystanku", "najwyżej ${if (opts.maxWalkM >= 1000) "%.1f km".format(opts.maxWalkM / 1000.0).replace(".0", "").replace('.', ',') else "${opts.maxWalkM} m"}", "›", { pickWalk(done) }))
            label("Kiedy wyjść")
            box.addView(ui.row("🚶", "Twoje tempo marszu", "${"%.1f".format(opts.paceKmh).replace('.', ',')} km/h", "›", { pickPace(done) }))
            box.addView(ui.row("🚪", "Czas na wyjście z domu", if (opts.exitMin == 0) "nic — wychodzę od razu" else "${opts.exitMin} min", "›", { pickExit(done) }))
            box.addView(ui.chipRow(
                ui.chip("Pokazuj „Wyjdź za …”", opts.showLeave) { opts.showLeave = !opts.showLeave; Planner.saveOpts(a, opts); changed = true; render() },
                ui.chip("Czekanie na przesiadkę", opts.showWait) { opts.showWait = !opts.showWait; Planner.saveOpts(a, opts); changed = true; render() },
            ), ui.lp(6))
        }
        render()
        AlertDialog.Builder(a).setTitle("Opcje wyszukiwania").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Gotowe", null)
            .setOnDismissListener { if (changed) { result = null; host.build(); host.maybeSearch() } }
            .show()
    }

    fun timeLabel(): String {
        if (opts.timeMs <= 0L) return "🕒 Teraz"
        val c = Calendar.getInstance().apply { timeInMillis = opts.timeMs }
        val today = Calendar.getInstance()
        val dd = (c.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR) + 365) % 365
        val day = when (dd) { 0 -> ""; 1 -> "jutro "; 2 -> "pojutrze "; else -> android.text.format.DateFormat.format("d.MM ", opts.timeMs).toString() }
        return (if (opts.arriveBy) "🏁 Przyjazd " else "🕒 Odjazd ") + day + Format.hm(opts.timeMs)
    }

    private fun transfersLabel() = when (opts.maxTransfers) { 0 -> "🔁 Bez przesiadek"; 1 -> "🔁 Maks. 1 przesiadka"; 2 -> "🔁 Maks. 2 przesiadki"; else -> "🔁 Dowolnie przesiadek" }

    private fun pickTransfers(done: () -> Unit) {
        val vals = intArrayOf(0, 1, 2, 4)
        AlertDialog.Builder(a).setTitle("Przesiadki")
            .setSingleChoiceItems(arrayOf("Bez przesiadek (tylko bezpośrednie)", "Najwyżej 1", "Najwyżej 2", "Dowolnie (do 4)"), vals.indexOf(opts.maxTransfers).coerceAtLeast(0)) { d, i ->
                opts.maxTransfers = vals[i]; d.dismiss(); Planner.saveOpts(a, opts); done()
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun pickPace(done: () -> Unit) {
        val vals = doubleArrayOf(3.6, 4.0, 4.3, 4.8, 5.4)
        AlertDialog.Builder(a).setTitle("Twoje tempo marszu")
            .setSingleChoiceItems(arrayOf("Spokojne — 3,6 km/h (z dzieckiem, z bagażem)", "Wolniejsze — 4,0 km/h", "Zwykłe — 4,3 km/h (domyślne)", "Żwawe — 4,8 km/h", "Szybkie — 5,4 km/h"),
                vals.indexOfFirst { Math.abs(it - opts.paceKmh) < 0.05 }.let { if (it < 0) 2 else it }) { d, i ->
                opts.paceKmh = vals[i]; d.dismiss(); Planner.saveOpts(a, opts); done()
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun pickExit(done: () -> Unit) {
        val vals = intArrayOf(0, 1, 2, 3, 5, 7, 10, 15)
        AlertDialog.Builder(a).setTitle("Ile potrzebujesz na wyjście?")
            .setSingleChoiceItems(vals.map { if (it == 0) "Nic — wychodzę od razu" else "$it min" }.toTypedArray(), vals.indexOf(opts.exitMin).coerceAtLeast(0)) { d, i ->
                opts.exitMin = vals[i]; d.dismiss(); Planner.saveOpts(a, opts); done()
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun pickWalk(done: () -> Unit) {
        val vals = intArrayOf(400, 700, 1000, 1500)
        AlertDialog.Builder(a).setTitle("Dojście do przystanku (najwyżej)")
            .setSingleChoiceItems(arrayOf("400 m (ok. 5 min)", "700 m (ok. 9 min)", "1 km (ok. 13 min)", "1,5 km (ok. 20 min)"), vals.indexOf(opts.maxWalkM).coerceAtLeast(1)) { d, i ->
                opts.maxWalkM = vals[i]; d.dismiss(); Planner.saveOpts(a, opts); done()
            }.setNegativeButton("Anuluj", null).show()
    }

    fun pickTime() {
        val box = ui.vbox(16)
        var arrive = opts.arriveBy
        var day = 0
        val base = Calendar.getInstance().apply { if (opts.timeMs > 0) timeInMillis = opts.timeMs }
        if (opts.timeMs > 0) {
            val today = Calendar.getInstance()
            day = ((base.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR) + 365) % 365).coerceIn(0, 2)
        }
        val segA = LinearLayout(a); val segD = LinearLayout(a)
        fun renderA() { segA.removeAllViews(); segA.addView(ui.segmented(listOf("Odjazd o", "Przyjazd do"), if (arrive) 1 else 0) { arrive = it == 1; renderA() }, LinearLayout.LayoutParams(-1, -2)) }
        fun renderD() { segD.removeAllViews(); segD.addView(ui.segmented(listOf("Dziś", "Jutro", "Pojutrze"), day) { day = it; renderD() }, LinearLayout.LayoutParams(-1, -2)) }
        renderA(); renderD()
        box.addView(segA, ui.lp())
        val tp = TimePicker(a).apply {
            setIs24HourView(true)
            hour = base.get(Calendar.HOUR_OF_DAY); minute = base.get(Calendar.MINUTE)
        }
        box.addView(tp, LinearLayout.LayoutParams(-1, -2).apply { topMargin = host.dp(8) })
        box.addView(segD, ui.lp(8))
        val sv = ScrollView(a).apply { addView(box) }
        AlertDialog.Builder(a).setTitle("Kiedy?").setView(sv)
            .setPositiveButton("Szukaj") { _, _ ->
                val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, day); set(Calendar.HOUR_OF_DAY, tp.hour); set(Calendar.MINUTE, tp.minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
                opts.timeMs = c.timeInMillis; opts.arriveBy = arrive
                host.optsChanged(save = false)
            }
            .setNeutralButton("Teraz") { _, _ -> opts.timeMs = 0L; opts.arriveBy = false; host.optsChanged(save = false) }
            .setNegativeButton("Anuluj", null).show()
    }
}
