package com.pixelwidget

import com.pixelwidget.core.GeoFix
import com.pixelwidget.core.Http
import com.pixelwidget.data.DataSource
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.news.ArticleLoader
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.news.NewsSources
import com.pixelwidget.data.news.Rss
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.TalkPrefs
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.data.transit.Departures
import com.pixelwidget.data.transit.GtfsImport
import com.pixelwidget.data.transit.Journey
import com.pixelwidget.data.transit.Leg
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Places
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.data.transit.ServiceDay
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.TimetableDownload
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.data.weather.OtherPlaces
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.domain.Today
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.nav.Extra
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.ui.settings.SettingsActivity
import com.pixelwidget.ui.today.TodayActivity
import com.pixelwidget.ui.transit.TransitActivity
import com.pixelwidget.ui.weather.WeatherActivity
import com.pixelwidget.widget.render.BlockRenderer
import java.io.File
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Połączenia z PRAWDZIWYMI serwerami (uruchamiane w CI z LIVE_API=1): pogoda widgetu, szczegóły pogody,
 * Wikipedia, RSS, NBP, imieniny. Wynik trafia do app/build/previews/live_api.txt.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class LiveApiTest {

    /** Zrzut widoku (szerokość 360 dp) do build/previews/<name>.png. */
    private fun shot(v: android.view.View, name: String) {
        val w = 1080
        v.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, w, v.measuredHeight)
        val bmp = android.graphics.Bitmap.createBitmap(w, minOf(maxOf(v.measuredHeight, 10), 9000), android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(Ui.BG)
        v.draw(c)
        java.io.File("build/previews").mkdirs()
        java.io.FileOutputStream("build/previews/$name.png").use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun realServers() {
        Assume.assumeTrue(System.getProperty("liveApi") == "1")
        val app = RuntimeEnvironment.getApplication()
        val log = StringBuilder()
        val failures = ArrayList<String>()
        fun ok(name: String, info: String) { log.append("OK   $name: $info\n") }
        fun bad(name: String, info: String) { log.append("FAIL $name: $info\n"); failures += name }
        try {
            val cfg = Config.load(app)
            cfg.city = "Poznań"; cfg.lat = 52.4064; cfg.lon = 16.9252; cfg.autoLocation = false
            cfg.saveGlobal(app)

            val w = WeatherRepo.fetch(app, cfg)
            if (w != null) ok("Pogoda widgetu", "${w.tempC}°C, ${WeatherCodes.describe(w.code)}, godzin ${w.hourly.size}, dni ${w.days.size}, AQI ${w.aqi}")
            else bad("Pogoda widgetu", "null")
            if (w != null && w.aqi < 0) bad("Powietrze w widgecie", "brak AQI; odpowiedź: " +
                (app.getSharedPreferences(Config.PREFS, android.content.Context.MODE_PRIVATE).let { it.getString("air_json", null)?.take(300) ?: ("brak, błąd: " + it.getString("air_err", "?")) }))

            val err = WeatherDetailRepo.fetch(app)
            val d = WeatherDetailRepo.load(app)
            if (err == null && d != null) ok("Szczegóły pogody", "godzin ${d.hours.size}, dni ${d.days.size}, trend ${d.trend.size}, powietrze ${d.air.size}")
            else bad("Szczegóły pogody", "błąd=$err, dane=${d != null}")

            // inne miejsca jednym zapytaniem i ekrany z prawdziwą prognozą
            try {
                OtherPlaces.save(app, listOf(OtherPlaces.Place("Gniezno", 52.5349, 17.5826), OtherPlaces.Place("Zakopane", 49.299, 19.949))); OtherPlaces.refresh(app)
                OtherPlaces.all(app).let { l -> if (l.all { it.at > 0 }) ok("Inne miejsca", l.joinToString { "${it.name} ${it.temp}°" }) else bad("Inne miejsca", "brak danych") }
            } catch (t: Throwable) { bad("Inne miejsca", "$t") }
            for (r in NewsRepository.refresh(app, true)) if (r.ok) ok(r.name, r.info) else bad(r.name, r.info)

            try {
                fun find(v: android.view.View): android.view.View? { if (v is android.widget.ScrollView) return v.getChildAt(0); if (v is android.view.ViewGroup) for (k in 0 until v.childCount) { val r = find(v.getChildAt(k)); if (r != null) return r }; return null }
                fun content(a: android.app.Activity): android.view.View = find(a.findViewById(android.R.id.content))!!
                shot(content(org.robolectric.Robolectric.buildActivity(WeatherActivity::class.java, android.content.Intent(app, WeatherActivity::class.java)).setup().get()), "live_weather")
                shot(content(org.robolectric.Robolectric.buildActivity(TodayActivity::class.java, android.content.Intent(app, TodayActivity::class.java)).setup().get()), "live_today")
                val tl = Today.lines(app, DataSource.snapshot(app)); ok("Dziś", tl.joinToString(" | ") { it.text })
            } catch (t: Throwable) { bad("Ekrany pogody i Dziś", "$t") }

            // każde źródło wiadomości z listy
            for ((id, name, url) in NewsSources.COUNTRY) {
                if (url.isBlank()) continue
                try {
                    val items = Rss.parse(Http.text(url, "application/rss+xml, application/xml, text/xml, */*"))
                    if (items.isNotEmpty()) ok("RSS $id ($name)", "${items.size}: ${items[0].text.take(70)}") else bad("RSS $id ($name)", "pusty kanał")
                    // kliknięcie: czy trzy pierwsze wiadomości naprawdę da się przeczytać w aplikacji
                    if (!id.startsWith("google")) for (it2 in items.take(3)) {
                        val art = try { ArticleLoader.fetchArticle(it2.link) } catch (t: Throwable) { log.append("     ${it2.link}: $t\n"); null }
                        val n = art?.plain()?.length ?: 0
                        log.append("     ${if (n > 400) "czytnik OK" else "BRAK TREŚCI"} $n zn., opis ${it2.detail.length} zn.: ${it2.link}\n        ${art?.plain()?.take(120)?.replace('\n', ' ') ?: ""}\n")
                    }
                } catch (t: Throwable) {
                    bad("RSS $id ($name)", t.message ?: t.javaClass.simpleName)
                }
            }

            // ---------- ZTM Poznań: rozkład + dane na żywo ----------
            val t0 = System.currentTimeMillis()
            val se = TimetableDownload.download(app)
            for (u in TimetableDownload.LIST_URLS) try { val h = String(Http.bytes(u)); log.append("     lista paczek $u: ${Regex("20\\d{6}_20\\d{6}\\.zip").findAll(h).map { it.value }.distinct().take(5).toList()}, na dziś: ${TimetableDownload.feedsFor(h, ServiceDay.ymd(t0)).take(3)}, linki: ${Regex("href=\"([^\"]*(?:gtfs|GTFS)[^\"]*)\"").findAll(h).map { it.groupValues[1] }.distinct().take(5).toList()}\n") } catch (t: Throwable) { log.append("     lista paczek $u: $t\n") }
            if (se != null) bad("ZTM rozkład", se) else ok("ZTM rozkład", "pobrany i przeczytany w ${(System.currentTimeMillis() - t0) / 1000} s, przystanków: ${Timetable.stops(app).size}")
            val found = listOf("Rondo Kaponiera", "Kaponiera", "Most Teatralny", "Poznań Główny").firstNotNullOfOrNull { q -> Timetable.search(app, q).firstOrNull() }
            if (found == null) bad("ZTM wyszukiwanie", "nie znaleziono przystanku") else {
                val (name, plats) = found
                ok("ZTM wyszukiwanie", "$name: " + plats.joinToString(" | ") { "${it.code} kier. ${it.dirs} (${it.lines})" })
                val g = Ztm.Group(name, plats.map { it.id })
                MyStops.save(app, listOf(g))
                val t1 = System.currentTimeMillis()
                val re = GtfsImport.run(app)
                if (re != null) bad("ZTM indeks", re) else ok("ZTM indeks", "kursów przez przystanek: ${Timetable.index(app)?.trips?.size} (${(System.currentTimeMillis() - t1) / 1000} s)")
                val rte = LiveData.fetch(app, true)
                val (rtTrips, vehicles, matched) = LiveData.stats(app)
                if (rte != null) bad("ZTM na żywo", rte) else ok("ZTM na żywo", "kursów: $rtTrips, pojazdów: $vehicles, pasuje do rozkładu: $matched")
                val ids = LiveData.sampleIds(app)
                log.append("     id z rozkładu: ${ids.first}, id na żywo: ${ids.second}\n")
                val now = System.currentTimeMillis()
                val deps = Departures.next(app, g, now, 12)
                if (deps.isEmpty()) bad("ZTM odjazdy", "brak odjazdów") else ok("ZTM odjazdy", "${deps.size}, na żywo: ${deps.count { it.live }}, z pozycją pojazdu: ${deps.count { it.vehicle != null }}")
                // diagnostyka rozkładu: jak zapisane są kursy w pobliżu „teraz” (szczególnie nocne, po północy)
                run {
                    val idx = Timetable.index(app)!!
                    val tz = java.util.TimeZone.getTimeZone("Europe/Warsaw")
                    val stopSet = g.stopIds.toHashSet()
                    val nowLocal = java.util.Calendar.getInstance(tz).apply { timeInMillis = now }
                    val secNow = nowLocal.get(java.util.Calendar.HOUR_OF_DAY) * 3600 + nowLocal.get(java.util.Calendar.MINUTE) * 60
                    log.append("     [diag] teraz lokalnie: ${nowLocal.get(java.util.Calendar.HOUR_OF_DAY)}:${nowLocal.get(java.util.Calendar.MINUTE)}\n")
                    for (back in 0..1) {
                        val c = java.util.Calendar.getInstance(tz).apply { timeInMillis = now; add(java.util.Calendar.DAY_OF_MONTH, -back) }
                        val date = c.get(java.util.Calendar.YEAR) * 10000 + (c.get(java.util.Calendar.MONTH) + 1) * 100 + c.get(java.util.Calendar.DAY_OF_MONTH)
                        val active = idx.trips.filter { idx.services[it.service]?.contains(date) == true }
                        val times = active.flatMap { t -> t.stops.indices.filter { t.stops[it] in stopSet }.map { t.times[it] to t } }
                        val target = secNow + back * 86400
                        val near = times.sortedBy { kotlin.math.abs(it.first - target) }.take(6)
                        log.append("     [diag] dzień $date (back=$back): kursów aktywnych ${active.size}, odjazdów z przystanku ${times.size}, " +
                            "max godz. ${times.maxOfOrNull { it.first }?.div(3600)}, po 24:00: ${times.count { it.first >= 86400 }}, 0–4: ${times.count { it.first < 4 * 3600 }}\n")
                        for ((sec, t) in near) log.append("        ${t.line} ${t.head} ${sec / 3600}:${"%02d".format(sec / 60 % 60)} serwis=${t.service}\n")
                    }
                    val svcSample = idx.services.entries.take(8).joinToString { e -> e.key + ":" + e.value.sorted().take(3) + "…" + e.value.maxOrNull() }
                    log.append("     [diag] serwisy: $svcSample\n")
                }
                for (d in deps) {
                    val ap = Departures.approach(app, d)
                    log.append("     ${d.trip.line} → ${d.trip.head}: ${Ztm.fmtWait(d, now)}" + (Ztm.fmtDelay(d)?.let { " ($it min)" } ?: "") +
                        (if (d.live) " [na żywo]" else " [rozkład]") + (ap?.let { " · ${it.first} przyst., ${it.second.toInt()} m" } ?: "") + "\n")
                    log.append("        " + Departures.debugTrip(app, d) + "\n")
                }
            }

            // ---------- wyszukiwarka połączeń na prawdziwej sieci ZTM ----------
            try {
                val tl = System.currentTimeMillis()
                val net = Timetable.network(app)
                if (net == null) bad("ZTM sieć", "brak net.bin; błąd: " + app.getSharedPreferences("pixelwidget_ztm", android.content.Context.MODE_PRIVATE).getString("netErr", "?"))
                else {
                    ok("ZTM sieć", "przystanków ${net.stopCount}, wzorców ${net.patCount}, kursów ${net.tripId.size}, postojów ${net.dep.size}, przejść ${net.fpTo.size}, " +
                        "plik ${java.io.File(app.filesDir, "ztm/net.bin").length() / 1024} kB, wczytanie ${System.currentTimeMillis() - tl} ms")
                    fun hm(ms: Long) = java.text.SimpleDateFormat("HH:mm").apply { timeZone = java.util.TimeZone.getTimeZone("Europe/Warsaw") }.format(java.util.Date(ms))
                    fun describe(r: Planner.Result, j: Journey): String {
                        val sb = StringBuilder("${hm(r.ms(j.dep))}→${hm(r.ms(j.arr))} (${(j.arr - j.dep) / 60} min, przes. ${j.transfers}): ")
                        for (l in j.legs) when (l) {
                            is Leg.Walk -> if (l.arr - l.dep >= 30 || j.rides.isEmpty()) sb.append("🚶${(l.arr - l.dep + 30) / 60} ")
                            is Leg.Ride -> sb.append("[${Planner.lineOf(net, l.pat)}] ${net.stopName[net.patStop(l.pat, l.board)]} ${hm(r.ms(l.dep))}→${net.stopName[net.patStop(l.pat, l.alight)]} ${hm(r.ms(l.arr))}  ")
                        }
                        return sb.toString().trim()
                    }
                    val pairs = listOf("Rondo Kaponiera" to "Os. Sobieskiego", "Poznań Główny" to "Franowo", "Rondo Rataje" to "Ławica", "Garbary PKM" to "Junikowo")
                    var firstOk = false
                    var totalMs = 0L; var queries = 0
                    for ((a, b) in pairs) {
                        val pa = Places.stops(app, a).firstOrNull(); val pb = Places.stops(app, b).firstOrNull()
                        if (pa == null || pb == null) { log.append("WARN planer: nie znaleziono „$a” albo „$b”\n"); continue }
                        log.append("     ${pa.name} → ${pb.name}\n")
                        for ((label, o) in listOf("optymalne" to Planner.Opts(), "tylko tramwaje" to Planner.Opts(buses = false), "tylko autobusy" to Planner.Opts(trams = false),
                                "bez przesiadek" to Planner.Opts(maxTransfers = 0), "mało przesiadek" to Planner.Opts(profile = 2),
                                "przyjazd do +60 min" to Planner.Opts(arriveBy = true, timeMs = System.currentTimeMillis() + 3600_000L))) {
                            val t0 = System.currentTimeMillis()
                            val r = Planner.search(app, pa, pa.lat, pa.lon, pb, pb.lat, pb.lon, o)
                            val dt = System.currentTimeMillis() - t0
                            totalMs += dt; queries++
                            log.append("       $label (${dt} ms): " + (r.error ?: "${r.journeys.size} wyn.") + "\n")
                            for (j in r.journeys.take(3)) log.append("         " + describe(r, j) + "\n")
                            if (label == "optymalne" && r.journeys.isNotEmpty()) firstOk = true
                            // sprawdzenia filtrów
                            if (label == "tylko tramwaje") for (j in r.journeys) for (l in j.rides) if (!Planner.isTram(net, l.pat)) bad("planer filtr tramwajów", Planner.lineOf(net, l.pat))
                            if (label == "tylko autobusy") for (j in r.journeys) for (l in j.rides) if (Planner.isTram(net, l.pat)) bad("planer filtr autobusów", Planner.lineOf(net, l.pat))
                            if (label == "bez przesiadek") for (j in r.journeys) if (j.transfers > 0) bad("planer bez przesiadek", describe(r, j))
                            if (label.startsWith("przyjazd")) for (j in r.journeys) if (r.ms(j.arr) > o.timeMs + 60_000L) bad("planer przyjazd do", describe(r, j))
                        }
                    }
                    if (firstOk) ok("Planer połączeń", "$queries zapytań, średnio ${if (queries > 0) totalMs / queries else 0} ms") else bad("Planer połączeń", "brak wyników dla tras testowych")
                    // przystanki w pobliżu i odjazdy z sieci (Rondo Kaponiera)
                    val near = Planner.nearbyStops(net, 52.4085, 16.9135, 700.0, 4)
                    val nowMs = System.currentTimeMillis()
                    val nd = near.firstOrNull()?.let { Planner.departures(net, it.second, nowMs, 6, 1) } ?: emptyList()
                    if (near.isEmpty() || nd.isEmpty()) bad("W pobliżu", "przystanków ${near.size}, odjazdów ${nd.size}")
                    else ok("W pobliżu", near.joinToString { "${it.first} ${it.third.toInt()} m" } + " · odjazdy: " + nd.joinToString { "${Planner.lineOf(net, it.pat)}→${net.patHead[it.pat]} ${(it.time - nowMs) / 60000} min" + if (it.live) "●" else "" })
                    // adresy (Photon / OpenStreetMap)
                    val ad = Places.addresses("Stary Browar", 52.4064, 16.9252)
                    if (ad.isEmpty()) log.append("WARN Adresy (Photon): brak wyników\n") else {
                        ok("Adresy (Photon)", ad.take(3).joinToString(" | ") { "${it.name}, ${it.sub} (${"%.4f".format(it.lat)},${"%.4f".format(it.lon)})" })
                        val pb = Places.stops(app, "Os. Sobieskiego").first()
                        val r = Planner.search(app, ad[0], ad[0].lat, ad[0].lon, pb, pb.lat, pb.lon, Planner.Opts())
                        log.append("       adres → przystanek: " + (r.error ?: r.journeys.take(2).joinToString(" || ") { describe(r, it) }) + "\n")
                    }
                    // podglądy ekranów: wyniki, szczegóły połączenia, w pobliżu (zapisana pozycja: Rondo Kaponiera)
                    app.getSharedPreferences("pixelwidget_geo", android.content.Context.MODE_PRIVATE).edit()
                        .putString("lat", "52.4085").putString("lon", "16.9135").putFloat("acc", 12f).putLong("t", System.currentTimeMillis()).commit()
                    GeoFix.saved(app, 60_000L)
                    org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    try {
                        val pa = Places.stops(app, "Rondo Kaponiera").first(); val pb = Places.stops(app, "Os. Sobieskiego").first()
                        val act = org.robolectric.Robolectric.buildActivity(TransitActivity::class.java,
                            android.content.Intent(app, TransitActivity::class.java).putExtra(Extra.TRANSIT_TAB, "plan")).setup().get()
                        val st = act.st
                        fun show(mode: String, name: String) { st.mode = mode; act.build(); shot(act.root, name) }
                        st.from = pa; st.to = pb
                        st.result = Planner.search(app, pa, pa.lat, pa.lon, pb, pb.lat, pb.lon, Planner.Opts()); st.searching = false
                        show("plan", "transit_plan")
                        st.journeyIdx = 0; show("journey", "transit_journey")
                        st.fix = GeoFix.last; show("dep", "transit_nearby")
                        // rozkład przystanku i tablica godzin
                        near.firstOrNull()?.let { (nm, ids, _) ->
                            st.stopName = nm; st.stopIds = ids; show("stop", "transit_stop")
                            val (dd, _) = ServiceDay.at(System.currentTimeMillis())
                            val date = ServiceDay.plannerDate(net, dd)
                            // linia z największą liczbą kursów (krótkie warianty, np. zjazdy do zajezdni, mają ich kilka)
                            val ld = Planner.linesAt(net, ids).maxBy { Planner.dayTimetable(net, ids, it.line, it.head, date).size }
                            val tt = Planner.dayTimetable(net, ids, ld.line, ld.head, date)
                            if (tt.size < 10) bad("Rozkład przystanku", "${ld.line}→${ld.head}: tylko ${tt.size} kursów") else ok("Rozkład przystanku", "$nm, ${ld.line}→${ld.head}: ${tt.size} kursów, pierwszy ${tt.first() / 3600}:${"%02d".format(tt.first() % 3600 / 60)}")
                            st.tableLine = ld; st.tableDay = 0; show("table", "transit_table")
                        }
                        st.pickTarget = "to"; show("pick", "transit_pick")
                        ok("Podglądy Komunikacji", "transit_plan/journey/nearby/stop/table/pick.png")
                    } catch (t: Throwable) { bad("podgląd Komunikacji", t.toString() + " @ " + t.stackTrace.take(3).joinToString()) }
                }
            } catch (t: Throwable) { bad("planer", t.toString() + " @ " + t.stackTrace.take(4).joinToString()) }
            // ekran ustawień (przegląd)
            try {
                val sa = org.robolectric.Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
                val sv = sa.findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as android.view.ViewGroup
                shot(sv.getChildAt(0), "settings_hub")
            } catch (t: Throwable) { bad("podgląd ustawień", t.toString()) }

            // ---------- wiadomości z Poznania ----------
            for ((id, _, _) in NewsSources.LOCAL) NewsRepository.setLocalOn(app, id, true)
            for (r in NewsRepository.fetchLocal(app)) if (r.ok) ok(r.name, r.info) else log.append("WARN ${r.name}: ${r.info}\n")
            val loc = NewsRepository.localNews(app)
            if (loc.isEmpty()) bad("Wiadomości z Poznania", "żadne źródło nie działa") else ok("Wiadomości z Poznania", "${loc.size} po scaleniu; najnowsze: ${loc[0].text.take(70)} (${loc[0].source})")

            // podgląd panelu „Poznań” z prawdziwymi danymi
            try {
                val dd = app.resources.displayMetrics.density
                val p = Layouts.PRESETS.first { it.id == "poznan" }
                for (tid in listOf("goth_sweet", "modern", "material_you")) {
                    val c = Config().also { it.applyTheme(Themes.byId(tid)) }
                    val snapP = Snapshot(System.currentTimeMillis(), 64, false, 0L, null, 0L, WeatherRepo.cached(app))
                    val o = BlockRenderer.render(app, c, snapP, p.blocks, 0, (360 * dd).toInt(), (560 * dd).toInt(), dd, false, true)
                    java.io.File("build/previews").mkdirs()
                    java.io.FileOutputStream(java.io.File("build/previews/live_poznan_$tid.png")).use { o.bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                }
            } catch (t: Throwable) { bad("podgląd Poznań", t.toString()) }

            // co Mochi mówi z prawdziwymi danymi: kilka kolejnych tematów
            val snap = Snapshot(System.currentTimeMillis(), 64, false, 0L, null, 0L, WeatherRepo.cached(app))
            log.append("\n--- Mochi mówi (kolejne tematy) ---\n")
            val period = TalkPrefs.every(app) * 60_000L
            for (i in 0 until 14) {
                val s = Snapshot(snap.nowMs + i * period + 3 * 60_000L, 64, false, 0L, null, 0L, snap.weather)
                val t = MochiTalk.current(app, cfg, s)
                log.append("[${t?.cat}] ${t?.title}: ${t?.text}\n")
            }
            log.append("\nHistoria: ${NewsRepository.history(app).size}, ciekawostki: ${NewsRepository.facts(app).size}, wiadomości: ${NewsRepository.news(app).size}, kursy: ${NewsRepository.rates(app).joinToString { it.text }}, imieniny: ${NewsRepository.names(app)}\n")
            NewsRepository.history(app).take(5).forEach { log.append("  • ${it.title}: ${it.text}\n") }
            NewsRepository.facts(app).take(3).forEach { log.append("  • ${it.title}: ${it.text}\n") }
        } catch (t: Throwable) {
            bad("wyjątek", t.toString())
        } finally {
            File("build/previews").mkdirs()
            File("build/previews/live_api.txt").writeText(log.toString())
            println(log)
        }
        // ważne źródła muszą działać (pojedynczy kanał RSS innej strony może być chwilowo niedostępny)
        val critical = failures.filter { !it.startsWith("RSS ") }
        assert(critical.isEmpty()) { "Nie działa: $critical" }
    }
}
