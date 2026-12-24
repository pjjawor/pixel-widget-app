package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.widget.LinearLayout
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.news.NewsSources
import com.pixelwidget.data.news.NewsStore
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Nav
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.Updater

/** Wiadomości z kraju i z Poznania. */
class NewsPart(host: SettingsHost) : SettingsPart(host) {
    fun poznanSection(root: LinearLayout) {
        if (host.kind?.blocks == true) root.addView(header("Poznań"))
        val gs = MyStops.all(a)
        root.addView(note(if (gs.isEmpty()) "Odjazdy ZTM na żywo: nie wybrano jeszcze przystanków." else "Twoje przystanki: " + gs.joinToString(", ") { it.name } + ". " + Timetable.info(a) + "."))
        root.addView(button(if (gs.isEmpty()) "Wybierz przystanki ZTM" else "Odjazdy na żywo i przystanki") {
            a.startActivity(Screen.TRANSIT.intent(a))
        })
        root.addView(button("🧭 Wyszukiwarka połączeń") {
            a.startActivity(Screen.TRANSIT.intent(a).putExtra(Extra.TRANSIT_TAB, "plan"))
        })
        root.addView(switchRow("Widget Odjazdy: najbliższy przystanek na górze", MyStops.widgetNearby(a)) { MyStops.setWidgetNearby(a, it); apply() })
        root.addView(note("Według ostatniej dokładnej pozycji (z ekranu Komunikacja albo ikony 📍 w widgecie). Pozycja nie jest śledzona w tle — dotknij 📍, gdy zmienisz miejsce."))
        root.addView(note("Na panelu dodaj klocek „Odjazdy ZTM na żywo” (Układ → Dodaj klocek) albo wybierz gotowy układ „Poznań: odjazdy i wiadomości”."))
        root.addView(header("Wiadomości z Poznania i okolic"))
        for ((id, name, _) in NewsSources.LOCAL) {
            val st = NewsRepository.localStatus(a, id)
            root.addView(switchRow(name + (if (st.isNotEmpty()) "  ($st)" else ""), NewsRepository.localOn(a, id)) { NewsRepository.setLocalOn(a, id, it); apply() })
        }
        root.addView(button("Własny kanał RSS: " + NewsRepository.localCustom(a).ifEmpty { "brak" }) {
            input("Adres kanału RSS (np. Twojej gminy)", "https://…", NewsRepository.localCustom(a)) { NewsRepository.setLocalCustom(a, it.trim()); apply() }
        })
        val f = NewsRepository.localFilter(a)
        root.addView(button("Tylko o: " + (if (f.isEmpty()) "wszystko" else f.joinToString(", "))) {
            input("Pokazuj tylko wiadomości zawierające (po przecinku, np. Jeżyce, Grunwald, Swarzędz). Puste = wszystkie.", "Jeżyce, Wilda", f.joinToString(", ")) { NewsRepository.setLocalFilter(a, it); apply() }
        })
        root.addView(button("Pobierz wiadomości teraz") { checkConnections() })
    }

    /** Źródła wiadomości z kraju: można włączyć kilka naraz. */
    fun newsSources(root: LinearLayout) {
        root.addView(button("Źródła: " + NewsRepository.newsSummary(a)) {
            val src = NewsSources.COUNTRY; val on = BooleanArray(src.size) { NewsRepository.newsOn(a, src[it].first) }
            val names = src.map { it.second + NewsRepository.newsStatus(a, it.first).let { s -> if (s.startsWith("✗")) "  (nie odpowiada)" else "" } }.toTypedArray()
            AlertDialog.Builder(a).setTitle("Skąd brać nagłówki").setMultiChoiceItems(names, on) { _, i, v -> on[i] = v }
                .setPositiveButton("Zapisz") { _, _ ->
                    for (i in src.indices) NewsRepository.setNewsOn(a, src[i].first, on[i])
                    val app = a.applicationContext; Thread { try { NewsRepository.refreshNews(app, false) } catch (_: Throwable) {}; Updater.updateAll(app) }.start()
                    val c = src.indexOfFirst { it.first == "custom" }
                    if (on[c]) input("Adres kanału RSS", "https://…/rss.xml", NewsRepository.customRss(a)) { url -> NewsRepository.setCustomRss(a, url); apply() } else apply()
                }.setNegativeButton("Anuluj", null).show()
        })
    }

    /** Widget wiadomości: źródło, ile linii, źródło i czas pod nagłówkiem, ukrywane tematy. */
    fun newsSection(root: LinearLayout) {
        root.addView(header("Widget wiadomości"))
        root.addView(note("Dotyczy klocków „Wiadomości z internetu” i „Wiadomości z Poznania”. Nagłówki pobierają się same, także gdy „Mochi mówi” jest wyłączone."))
        newsSources(root)
        val ln = NewsRepository.wLines(a)
        root.addView(button("Długość nagłówka: " + arrayOf("1 linia", "2 linie", "3 linie")[ln - 1]) {
            AlertDialog.Builder(a).setTitle("Ile linii na nagłówek").setSingleChoiceItems(arrayOf("1 linia (więcej nagłówków)", "2 linie", "3 linie (pełniejsze)"), ln - 1) { d, i ->
                NewsRepository.setWLines(a, i + 1); d.dismiss(); apply()
            }.show()
        })
        root.addView(switchRow("Pod nagłówkiem: źródło i kiedy", NewsRepository.wMeta(a)) { NewsRepository.setWMeta(a, it); apply() })
        val mute = NewsRepository.wMute(a)
        root.addView(button("Ukryj tematy: " + (if (mute.isEmpty()) "żadne" else mute.joinToString(", "))) {
            input("Ukryj nagłówki zawierające (po przecinku, np. sport, plotki). Puste = pokazuj wszystko.", "sport, celebryci", mute.joinToString(", ")) { NewsRepository.setWMute(a, it); apply() }
        })
        val modes = listOf("reader" to "Czytnik (bez reklam)", "web" to "Strona w aplikacji", "browser" to "Przeglądarka")
        root.addView(button("Po dotknięciu: " + modes.first { it.first == NewsStore.openMode(a) }.second) {
            AlertDialog.Builder(a).setTitle("Jak otwierać wiadomości").setSingleChoiceItems(modes.map { it.second }.toTypedArray(), modes.indexOfFirst { it.first == NewsStore.openMode(a) }) { d, i -> NewsStore.setOpenMode(a, modes[i].first); d.dismiss(); apply() }.show()
        })
        root.addView(button("Otwórz Wiadomości") { a.startActivity(Nav.news(a)) })
        root.addView(button("Pobierz teraz") { checkConnections() })
    }

    /** Pobiera wszystko na żywo i pokazuje, co działa (✓) a co nie (✗ z powodem). */
    fun checkConnections() {
        val dlg = AlertDialog.Builder(a).setTitle("Sprawdzam połączenia…").setMessage("Chwila, łączę się z serwerami…").setPositiveButton("OK", null).show()
        Thread {
            val lines = ArrayList<String>()
            val cfg = Config.load(a)
            try {
                val w = WeatherRepo.fetch(a, cfg)
                lines += if (w != null) "✓ Pogoda widgetu: ${w.tempC.toInt()}°, ${WeatherCodes.describe(w.code)}" else "✗ Pogoda widgetu: brak odpowiedzi"
            } catch (t: Throwable) { lines += "✗ Pogoda widgetu: ${t.message}" }
            try {
                val err = WeatherDetailRepo.fetch(a)
                lines += if (err == null) "✓ Szczegóły pogody (Open-Meteo)" else "✗ Szczegóły pogody: $err"
            } catch (t: Throwable) { lines += "✗ Szczegóły pogody: ${t.message}" }
            try {
                for (r in NewsRepository.refresh(a, true)) lines += (if (r.ok) "✓ " else "✗ ") + r.name + ": " + r.info.take(90)
            } catch (t: Throwable) { lines += "✗ Wiadomości: ${t.message}" }
            if (MyStops.all(a).isNotEmpty() || Timetable.isDownloaded(a)) {
                val err = LiveData.fetch(a, true)
                lines += if (err == null) "✓ ZTM na żywo: ${LiveData.age() / 1000} s temu" else "✗ ZTM na żywo: $err"
            }
            if (lines.size <= 2) lines += "(kategorie internetowe są wyłączone)"
            a.runOnUiThread {
                try {
                    dlg.setTitle("Wynik")
                    dlg.setMessage(lines.joinToString("\n\n"))
                } catch (_: Throwable) {}
                apply()
            }
        }.start()
    }
}
