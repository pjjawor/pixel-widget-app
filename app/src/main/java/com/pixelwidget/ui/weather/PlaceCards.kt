package com.pixelwidget.ui.weather

import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.WxUi
import com.pixelwidget.data.weather.Locator
import com.pixelwidget.data.weather.OtherPlaces
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.ui.weather.views.ArtView
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.TXT
import com.pixelwidget.widget.Updater
import kotlin.math.max
import kotlin.math.min

/** Miejsce prognozy i pogoda w innych miejscach. */
class PlaceCards(host: WeatherActivity) : WeatherPart(host) {
    /** Wybór miejsca: moja lokalizacja (automatycznie, także w trasie) albo wpisana miejscowość. */
    fun locationDialog() {
        val auto = cfg.autoLocation && Locator.allowed(a)
        val opts = ArrayList<Pair<String, () -> Unit>>()
        fun opt(l: String, f: () -> Unit) { opts.add(Pair(l, f)) }
        opt(if (auto) "📍 Sprawdź teraz, gdzie jestem" else "📍 Używaj mojej lokalizacji (automatycznie)") { useMyLocation() }
        if (auto && !Locator.backgroundAllowed(a)) opt("🚗 Aktualizuj też w tle (w trasie)") { askBackground() }
        opt("🔍 Wpisz miejscowość…") { cityDialog() }
        android.app.AlertDialog.Builder(a)
            .setTitle(if (cfg.autoLocation) "Lokalizacja: automatyczna" else "Lokalizacja ustawiona ręcznie")
            .setItems(opts.map { it.first }.toTypedArray()) { _, w -> opts[w].second() }
            .show()
    }

    fun useMyLocation() {
        if (!Locator.allowed(a)) {
            a.requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION), WeatherActivity.REQ_LOC)
            return
        }
        val c = Config.load(a)
        c.autoLocation = true
        c.saveGlobal(a)
        cfg = c
        host.refresh(location = true)
    }

    fun askBackground() {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        android.app.AlertDialog.Builder(a)
            .setTitle("Pogoda tam, gdzie jesteś")
            .setMessage("Żeby widgety same zmieniały miejsce w trasie, Android musi pozwolić na lokalizację w tle. Na następnym ekranie wybierz „Zezwalaj zawsze”. Aplikacja tylko słucha pozycji, o które i tak prosi telefon — bez dodatkowego zużycia baterii.")
            .setPositiveButton("Dalej") { _, _ -> a.requestPermissions(arrayOf(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION), WeatherActivity.REQ_BG) }
            .setNegativeButton("Nie teraz", null).show()
    }

    private fun cityDialog() = pickCity("Miejscowość") { p ->
        val c = Config.load(a)
        c.city = p.name; c.lat = p.lat; c.lon = p.lon; c.autoLocation = false
        c.saveGlobal(a)
        cfg = c
        val app = a.applicationContext
        Thread { try { WeatherRepo.fetch(app, Config.load(app)) } catch (_: Throwable) {}; Updater.updateAll(app) }.start()
        host.refresh(location = false)
    }

    /** Pogoda w innych miejscach (rodzina, działka, wyjazd) — jeden wiersz na miejsce. */
    fun placesCard() {
        val ps = OtherPlaces.all(a); if (ps.isEmpty()) return
        val c = card(16); c.addView(header("travel_explore", "Inne miejsca", "Zmień") { placesDialog() })
        for ((i, p) in ps.withIndex()) {
            if (i > 0) c.addView(divider(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
            val r = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dpi(54) }
            r.addView(tv(p.name, 16f, TXT, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (p.at > 0) {
                r.addView(ArtView(a, p.code, p.isDay), LinearLayout.LayoutParams(dpi(34), dpi(34)))
                r.addView(tv(t(p.temp), 20f, TXT, bold = true).apply { gravity = Gravity.END; minWidth = dpi(52) })
                r.addView(tv("${t(p.min)}…${t(p.max)}" + if (p.pop >= 30) "\n☂ ${p.pop}%" else "", 13f, MUTED).apply { gravity = Gravity.END; minWidth = dpi(76) })
            } else r.addView(tv("pobieram…", 14f, MUTED))
            c.addView(r)
        }
        root.addView(c, lp())
        if (ps.any { System.currentTimeMillis() - it.at > 20 * 60_000L } && !placesBusy) { placesBusy = true; val app = a.applicationContext; Thread { val ok = try { OtherPlaces.refresh(app); true } catch (_: Throwable) { false }; a.runOnUiThread { if (!a.isFinishing) { if (ok) host.build(); placesBusy = !ok } } }.start() }
    }

    private var placesBusy = false

    fun placesDialog() {
        val ps = OtherPlaces.all(a)
        android.app.AlertDialog.Builder(a).setTitle("Inne miejsca").apply { if (ps.isEmpty()) setMessage("Dodaj miasta, których pogodę chcesz widzieć obok swojej.") else setItems(ps.map { "${it.name}  ✕" }.toTypedArray()) { _, i -> OtherPlaces.save(a, ps.filterIndexed { k, _ -> k != i }); host.build() } }
            .setPositiveButton("+ Dodaj") { _, _ -> pickCity("Dodaj miejsce") { p -> OtherPlaces.save(a, (OtherPlaces.all(a).filterNot { it.name == p.name } + OtherPlaces.Place(p.name, p.lat, p.lon)).take(8)); WxUi.cards.setOn(a, "places", true); placesBusy = false; host.build() } }.setNegativeButton("Zamknij", null).show()
    }

    /** Wyszukiwanie miejscowości i wybór z listy. */
    private fun pickCity(title: String, done: (WeatherRepo.Place) -> Unit) {
        val input = android.widget.EditText(a).apply { hint = "np. Gniezno"; setSingleLine() }
        val box = LinearLayout(a).apply { setPadding(dpi(20), dpi(8), dpi(20), 0); addView(input, LinearLayout.LayoutParams(-1, -2)) }
        android.app.AlertDialog.Builder(a).setTitle(title).setView(box).setPositiveButton("Szukaj") { _, _ ->
            val q = input.text.toString().trim(); if (q.length < 2) return@setPositiveButton
            Thread {
                val res = try { WeatherRepo.search(q) } catch (_: Throwable) { null }
                a.runOnUiThread {
                    if (a.isFinishing) return@runOnUiThread
                    if (res == null) host.status("Brak połączenia — nie mogę wyszukać") else if (res.isEmpty()) host.status("Nie znaleziono: $q")
                    else android.app.AlertDialog.Builder(a).setTitle("Wybierz miejscowość").setItems(res.map { it.label }.toTypedArray()) { _, i -> done(res[i]) }.show()
                }
            }.start()
        }.setNegativeButton("Anuluj", null).show()
    }
}
