package com.pixelwidget.ui.transit

import android.app.AlertDialog
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.transit.GtfsImport
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.TimetableDownload
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.Updater

/** Dodawanie i zmiana moich przystanków, pobieranie rozkładu. */
class StopEditor(host: TransitActivity) : TransitPart(host) {
    fun buildAdd() {
        root.addView(ui.link("‹ Wróć") { host.go("plan") }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(ui.title("Dodaj przystanek"))
        root.addView(ui.hint("Moje przystanki pokazują odjazdy na ekranie i w widgecie Odjazdy."))
        if (!Timetable.isDownloaded(a)) {
            root.addView(ui.hint("Żeby wyszukiwać przystanki, aplikacja musi raz pobrać rozkład ZTM (ok. 11 MB). Potem odświeża go sama co kilka dni."))
            root.addView(ui.button("Pobierz rozkład ZTM", true) { downloadStatic { host.build() } }, ui.lp(8))
            return
        }
        val results = ui.vbox()
        val et = EditText(a).apply {
            hint = "Nazwa przystanku, np. Rondo Kaponiera"
            setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 17f; isSingleLine = true
            background = ui.rounded(Ui.CARD, 14, Ui.LINE)
            setPadding(host.dp(14), host.dp(13), host.dp(14), host.dp(13))
        }
        fun show(list: List<Pair<String, List<Ztm.Stop>>>) {
            results.removeAllViews()
            for ((name, platforms) in list) {
                val lines = platforms.flatMap { it.lines.split(", ") }.filter { it.isNotBlank() }.distinct().sortedWith(Ztm.lineOrder)
                results.addView(ui.row("🚏", name, "linie: ${lines.joinToString(", ")}", null, { pickPlatforms(name, platforms) }))
            }
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { show(Timetable.search(a, s?.toString() ?: "")) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        root.addView(et, ui.lp(10))
        root.addView(ui.button("📍 Najbliższe przystanki (GPS)", false) {
            val f = fix
            if (f != null && System.currentTimeMillis() - f.time < 5 * 60_000L) show(Timetable.nearby(a, f.lat, f.lon))
            else host.locate(true) { fix?.let { show(Timetable.nearby(a, it.lat, it.lon)) } ?: Toaster.show(a, locError ?: "Brak pozycji") }
        }, ui.lp(8))
        root.addView(results, ui.lp(6))
    }

    fun pickPlatforms(name: String, platforms: List<Ztm.Stop>) {
        if (platforms.isEmpty()) return
        val labels = platforms.map { s -> "${s.code}: kier. ${s.dirs.ifEmpty { "?" }}\nlinie ${s.lines}" }.toTypedArray()
        val checked = BooleanArray(platforms.size) { true }
        AlertDialog.Builder(a).setTitle("$name — które kierunki?")
            .setMultiChoiceItems(labels, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Dalej") { _, _ ->
                val chosen = platforms.filterIndexed { i, _ -> checked[i] }
                if (chosen.isEmpty()) return@setPositiveButton
                val lines = chosen.flatMap { it.lines.split(", ") }.filter { it.isNotBlank() }.distinct().sortedWith(Ztm.lineOrder)
                val lc = BooleanArray(lines.size) { true }
                AlertDialog.Builder(a).setTitle("Które linie pokazywać?")
                    .setMultiChoiceItems(lines.toTypedArray(), lc) { _, i, on -> lc[i] = on }
                    .setPositiveButton("Zapisz") { _, _ ->
                        val sel = lines.filterIndexed { i, _ -> lc[i] }
                        val g = Ztm.Group(name, chosen.map { it.id }, if (sel.size == lines.size) emptyList() else sel)
                        MyStops.save(a, MyStops.all(a).filterNot { it.name == name } + g)
                        rebuildIndex { mode = "plan"; host.build() }
                    }.setNegativeButton("Anuluj", null).show()
            }.setNegativeButton("Anuluj", null).show()
    }

    fun editGroup(i: Int) {
        val gs = MyStops.all(a).toMutableList()
        val g = gs.getOrNull(i) ?: return
        AlertDialog.Builder(a).setTitle(g.name).setItems(arrayOf("Przesuń wyżej", "Zmień kierunki i linie", "Usuń")) { _, w ->
            when (w) {
                0 -> if (i > 0) { gs.removeAt(i); gs.add(i - 1, g); MyStops.save(a, gs); host.build() }
                1 -> pickPlatforms(g.name, Timetable.stops(a).values.filter { it.name == g.name }.sortedBy { it.code })
                2 -> { gs.removeAt(i); MyStops.save(a, gs); rebuildIndex { host.build() } }
            }
        }.show()
    }

    private fun progressDialog(): AlertDialog = AlertDialog.Builder(a).setTitle("Rozkład ZTM").setMessage("Chwila…").setCancelable(false).show()

    fun downloadStatic(done: () -> Unit) {
        val dlg = progressDialog()
        Thread {
            val err = TimetableDownload.download(a) { m -> a.runOnUiThread { try { dlg.setMessage(m) } catch (_: Throwable) {} } }
            a.runOnUiThread {
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (err != null) AlertDialog.Builder(a).setTitle("Nie udało się").setMessage(err).setPositiveButton("OK", null).show()
                Updater.updateAll(a)
                host.loadNet()
                done()
            }
        }.start()
    }

    fun rebuildIndex(done: () -> Unit) {
        val dlg = progressDialog()
        Thread {
            val err = GtfsImport.run(a) { m -> a.runOnUiThread { try { dlg.setMessage(m) } catch (_: Throwable) {} } }
            LiveData.fetch(a, true)
            a.runOnUiThread {
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (err != null) AlertDialog.Builder(a).setTitle("Nie udało się").setMessage(err).setPositiveButton("OK", null).show()
                Updater.updateAll(a)
                host.loadNet()
                done()
            }
        }.start()
    }
}
