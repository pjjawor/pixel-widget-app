package com.pixelwidget

import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

/**
 * Połączenia z PRAWDZIWYMI serwerami (uruchamiane w CI z LIVE_API=1): pogoda widgetu, szczegóły pogody,
 * Wikipedia, RSS, NBP, imieniny. Wynik trafia do app/build/previews/live_api.txt.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class LiveApiTest {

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

            for (r in NetFacts.refresh(app, true)) if (r.ok) ok(r.name, r.info) else bad(r.name, r.info)

            // każde źródło wiadomości z listy
            for ((id, name, url) in NetFacts.NEWS_SOURCES) {
                if (url.isBlank()) continue
                try {
                    val items = NetFacts.parseRss(NetFacts.get(url, "application/rss+xml, application/xml, text/xml, */*"))
                    if (items.isNotEmpty()) ok("RSS $id ($name)", "${items.size}: ${items[0].text.take(70)}") else bad("RSS $id ($name)", "pusty kanał")
                } catch (t: Throwable) {
                    bad("RSS $id ($name)", t.message ?: t.javaClass.simpleName)
                }
            }

            // ---------- ZTM Poznań: rozkład + dane na żywo ----------
            val t0 = System.currentTimeMillis()
            val se = Ztm.downloadStatic(app)
            if (se != null) bad("ZTM rozkład", se) else ok("ZTM rozkład", "pobrany i przeczytany w ${(System.currentTimeMillis() - t0) / 1000} s, przystanków: ${Ztm.stops(app).size}")
            val found = listOf("Rondo Kaponiera", "Kaponiera", "Most Teatralny", "Poznań Główny").firstNotNullOfOrNull { q -> Ztm.search(app, q).firstOrNull() }
            if (found == null) bad("ZTM wyszukiwanie", "nie znaleziono przystanku") else {
                val (name, plats) = found
                ok("ZTM wyszukiwanie", "$name: " + plats.joinToString(" | ") { "${it.code} kier. ${it.dirs} (${it.lines})" })
                val g = Ztm.Group(name, plats.map { it.id })
                Ztm.saveGroups(app, listOf(g))
                val t1 = System.currentTimeMillis()
                val re = Ztm.rebuild(app)
                if (re != null) bad("ZTM indeks", re) else ok("ZTM indeks", "kursów przez przystanek: ${Ztm.index(app)?.trips?.size} (${(System.currentTimeMillis() - t1) / 1000} s)")
                val rte = Ztm.fetchRt(app, true)
                val (rtTrips, vehicles, matched) = Ztm.rtStats(app)
                if (rte != null) bad("ZTM na żywo", rte) else ok("ZTM na żywo", "kursów: $rtTrips, pojazdów: $vehicles, pasuje do rozkładu: $matched")
                val ids = Ztm.sampleIds(app)
                log.append("     id z rozkładu: ${ids.first}, id na żywo: ${ids.second}\n")
                val now = System.currentTimeMillis()
                val deps = Ztm.departures(app, g, now, 12)
                if (deps.isEmpty()) bad("ZTM odjazdy", "brak odjazdów") else ok("ZTM odjazdy", "${deps.size}, na żywo: ${deps.count { it.live }}, z pozycją pojazdu: ${deps.count { it.vehicle != null }}")
                // diagnostyka rozkładu: jak zapisane są kursy w pobliżu „teraz” (szczególnie nocne, po północy)
                run {
                    val idx = Ztm.index(app)!!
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
                    val ap = Ztm.approach(app, d)
                    log.append("     ${d.trip.line} → ${d.trip.head}: ${Ztm.fmtWait(d, now)}" + (Ztm.fmtDelay(d)?.let { " ($it min)" } ?: "") +
                        (if (d.live) " [na żywo]" else " [rozkład]") + (ap?.let { " · ${it.first} przyst., ${it.second.toInt()} m" } ?: "") + "\n")
                    log.append("        " + Ztm.debugTrip(app, d) + "\n")
                }
            }

            // ---------- wiadomości z Poznania ----------
            for ((id, _, _) in NetFacts.LOCAL_SOURCES) NetFacts.setLocalOn(app, id, true)
            for (r in NetFacts.fetchLocal(app)) if (r.ok) ok(r.name, r.info) else log.append("WARN ${r.name}: ${r.info}\n")
            val loc = NetFacts.localNews(app)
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
            val period = MochiTalk.every(app) * 60_000L
            for (i in 0 until 14) {
                val s = Snapshot(snap.nowMs + i * period + 3 * 60_000L, 64, false, 0L, null, 0L, snap.weather)
                val t = MochiTalk.current(app, cfg, s)
                log.append("[${t?.cat}] ${t?.title}: ${t?.text}\n")
            }
            log.append("\nHistoria: ${NetFacts.history(app).size}, ciekawostki: ${NetFacts.facts(app).size}, wiadomości: ${NetFacts.news(app).size}, kursy: ${NetFacts.rates(app).joinToString { it.text }}, imieniny: ${NetFacts.names(app)}\n")
            NetFacts.history(app).take(5).forEach { log.append("  • ${it.title}: ${it.text}\n") }
            NetFacts.facts(app).take(3).forEach { log.append("  • ${it.title}: ${it.text}\n") }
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
