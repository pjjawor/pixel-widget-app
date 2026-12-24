package com.pixelwidget.domain.mochi

import android.content.Context
import com.pixelwidget.core.Format
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.calendar.Holidays
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.TalkPrefs
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.data.transit.Departures
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.domain.WeatherFacts
import java.util.Calendar
import kotlin.math.roundToInt

/** O czym Mochi może teraz opowiedzieć: jedna funkcja = jedna kategoria z ustawień. */
internal class MochiTopics(private val ctx: Context, private val cfg: Config, private val snap: Snapshot) {
    private val now = snap.nowMs
    private val cal = Calendar.getInstance().apply { timeInMillis = now }
    private val hour = cal.get(Calendar.HOUR_OF_DAY)
    private val minOfDay = hour * 60 + cal.get(Calendar.MINUTE)

    /** Tematy pogrupowane kategoriami włączonymi w ustawieniach; Mochi bierze po kolei z każdej. */
    fun groups(): List<List<Talk>> = listOf<Pair<String, (MutableList<Talk>) -> Unit>>(
        "weather" to ::weather, "events" to ::events, "phone" to ::phone, "music" to ::music, "holidays" to ::holidays, "facts" to ::facts,
        "history" to ::history, "news" to ::news, "poznan" to ::poznan, "rates" to ::rates, "mochi" to ::mochi,
    ).filter { (cat, _) -> TalkPrefs.cat(ctx, cat) }.map { (_, fill) -> ArrayList<Talk>().also(fill) }.filter { it.isNotEmpty() }

    /** Pogoda: teraz, dziś, jutro, mróz, wiatr, słońce, powietrze. */
    private fun weather(out: MutableList<Talk>) {
        val w = snap.weather ?: return
                out += Talk("Teraz ${Format.temp(w.tempC, cfg.fahrenheit)}, odczuwalna ${Format.temp(w.feelsC, cfg.fahrenheit)}. ${WeatherCodes.describe(w.code)}.", "weather", "Pogoda", source = "Open-Meteo", open = "weather")
        if (hour < 18) out += Talk("Dziś od ${Format.temp(w.tMinC, cfg.fahrenheit)} do ${Format.temp(w.tMaxC, cfg.fahrenheit)}" + (if (w.days.isNotEmpty() && w.days[0].pop >= 40) ", szansa opadów ${w.days[0].pop}% ☂" else "") + ".", "weather", "Dzisiaj", source = "Open-Meteo", open = "weather")
        if (w.days.size > 1) {
            val d1 = w.days[1]
            val diff = (d1.maxC - w.tMaxC).roundToInt()
            val cmp = when { diff >= 3 -> " Cieplej o $diff°!"; diff <= -3 -> " Chłodniej o ${-diff}°."; else -> "" }
            out += Talk("Jutro ${WeatherCodes.describe(d1.code).lowercase(Format.PL)}, ${Format.temp(d1.maxC, cfg.fahrenheit)}/${Format.temp(d1.minC, cfg.fahrenheit)}.$cmp", "weather", "Jutro",
                pose = if (WeatherCodes.kind(d1.code) == WeatherCodes.Kind.RAIN) "umbrella" else null, source = "Open-Meteo", open = "weather")
        }
        if (w.tMinC <= 0.5 || (w.days.size > 1 && w.days[1].minC <= 0.5 && hour >= 16))
            out += Talk("W nocy przymrozek (${Format.temp(minOf(w.tMinC, w.days.getOrNull(1)?.minC ?: w.tMinC), cfg.fahrenheit)}) — skrobaczka do szyb gotowa? ❄", "weather", "Mróz", pose = "cold", source = "Open-Meteo", open = "weather")
        if (w.windKmh in 35.0..54.9) out += Talk("Wieje ${w.windKmh.roundToInt()} km/h — trzymaj czapkę!", "weather", "Wiatr", pose = "cold", source = "Open-Meteo", open = "weather")
        if (w.uvMax >= 6 && hour in 9..16) out += Talk("UV dziś ${w.uvMax.roundToInt()} — krem z filtrem! ☀", "weather", "Słońce", pose = "hot", source = "Open-Meteo", open = "weather")
        if (w.aqi >= 60) out += Talk("Powietrze: ${WeatherRepo.airLabel(w.aqi)} (AQI ${w.aqi}). Lepiej nie wietrz długo.", "weather", "Powietrze", source = "Open-Meteo", open = "weather")
        else if (w.aqi in 0..25) out += Talk("Powietrze dziś czyste (AQI ${w.aqi}) — dobry dzień na spacer!", "weather", "Powietrze", pose = "happy", source = "Open-Meteo", open = "weather")
        // ciekawostki z prognozy na cały tydzień (bez powtórek tego, co Mochi mówi wyżej)
        for (f in WeatherFacts.build(w, cfg.fahrenheit).filter { !it.urgent && (it.text.startsWith("Najcieplej") || it.text.startsWith("Dziś najciepl") || it.text.startsWith("Najbliższe") || it.text.startsWith("Deszczowe") || it.text.startsWith("Najzimniej")) })
            out += Talk(f.text + ".", "weather", "Ciekawostka", pose = if (f.text.contains("deszcz", true)) "umbrella" else "happy", source = "Open-Meteo", open = "weather")
        // pora dnia: przed wschodem (noc po północy) → dzisiejszy wschód; w dzień → zachód; po zachodzie → jutrzejszy wschód
        when {
            w.sunriseMin > 0 && minOfDay < w.sunriseMin ->
                out += Talk("Wschód słońca dziś o ${Format.clock(w.sunriseMin, cfg.use24h)}.", "weather", "Słońce", source = "Open-Meteo", open = "weather")
            w.sunsetMin > 0 && minOfDay < w.sunsetMin ->
                out += Talk("Zachód słońca o ${Format.clock(w.sunsetMin, cfg.use24h)}.", "weather", "Słońce", source = "Open-Meteo", open = "weather")
            w.sunriseMin > 0 ->
                out += Talk("Jutro wschód słońca ok. ${Format.clock(w.sunriseMin, cfg.use24h)}.", "weather", "Słońce", source = "Open-Meteo", open = "weather")
        }
    }

    /** Plan dnia i zadania. */
    private fun events(out: MutableList<Talk>) {
                val today = snap.events.filter { Format.sameDay(it.begin, now) && (it.allDay || it.begin > now) }
        val next = today.firstOrNull { !it.allDay }
        if (next != null) out += Talk("Dziś o ${Format.clock(next.begin, cfg.use24h)}: ${next.title}", "events", "Plan dnia", pose = "bell", open = "calendar")
        today.filter { it.allDay }.take(2).forEach { out += Talk("Dziś: ${it.title}", "events", "Plan dnia", open = "calendar") }
        val tomorrow = snap.events.firstOrNull { Format.sameDay(it.begin, now + 24 * 3600_000L) }
        if (tomorrow != null && hour >= 15) out += Talk("Jutro " + (if (tomorrow.allDay) "" else "o ${Format.clock(tomorrow.begin, cfg.use24h)} ") + ": ${tomorrow.title}", "events", "Jutro", open = "calendar")
        if (today.isEmpty() && hour in 7..20) out += Talk("Dziś w kalendarzu już nic — luz ♥", "events", "Plan dnia", pose = "happy", open = "calendar")
        val open = try { TaskRepo.tasks(ctx).filter { !it.done } } catch (_: Throwable) { emptyList() }
        if (open.isNotEmpty()) out += Talk("Do zrobienia: ${open.size}. Najpierw: ${open[0].title}", "events", "Zadania", pose = "read", open = "calendar")
    }

    /** Budzik, powiadomienia, kroki, czas przed ekranem, bateria. */
    private fun phone(out: MutableList<Talk>) {
                if (snap.alarmAt > now && hour >= 19) out += Talk("Budzik nastawiony na ${Format.clock(snap.alarmAt, cfg.use24h)}.", "phone", "Budzik", pose = "sleep")
        if (snap.notifCount >= 5) out += Talk("Masz ${snap.notifCount} powiadomień!", "phone", "Telefon", pose = "bell")
        if (snap.steps >= 0) out += Talk(if (snap.steps >= 10_000) "${snap.steps} kroków — brawo! ♥" else "Dziś ${snap.steps} kroków." + (if (hour >= 16 && snap.steps < 5000) " Może spacer?" else ""), "phone", "Kroki", pose = if (snap.steps >= 10_000) "party" else null)
        if (snap.screenMin >= 180) out += Talk("Już ${snap.screenMin / 60} h na ekranie — daj odpocząć oczom.", "phone", "Ekran", pose = "tired")
        if (snap.battery in 16..100) out += Talk("Bateria ${snap.battery}%" + (if (snap.charging) " i rośnie ⚡" else "."), "phone", "Bateria")
    }

    /** Święta i imieniny. */
    private fun holidays(out: MutableList<Talk>) {
                for ((d, h) in Holidays.upcoming(now, 14)) {
            when {
                d == 0 -> out += Talk("Dziś ${h.name}!" + (if (h.free) " Dzień wolny ♥" else ""), "holidays", "Święto", pose = "party")
                d == 1 -> out += Talk("Jutro ${h.name}!" + (if (h.free) " (wolne)" else ""), "holidays", "Jutro", pose = "party")
                h.free -> out += Talk("Za $d dni wolne: ${h.name}.", "holidays", "Kalendarz")
                d <= 3 -> out += Talk("Za $d dni ${h.name}.", "holidays", "Kalendarz")
            }
        }
        NewsRepository.names(ctx)?.let { out += Talk("Dziś imieniny: $it", "holidays", "Imieniny", pose = "party", source = "nameday.abalin.net") }
    }

    /** Najbliższy odjazd i wiadomości lokalne. */
    private fun poznan(out: MutableList<Talk>) {
                // najbliższy odjazd z pierwszego wybranego przystanku
        try {
            MyStops.all(ctx).firstOrNull()?.let { g ->
                Departures.next(ctx, g, now, 2).firstOrNull()?.let { d ->
                    val dl = Ztm.fmtDelay(d)
                    out += Talk("${if (Ztm.isTram(d.trip)) "Tramwaj" else "Autobus"} ${d.trip.line} → ${d.trip.head}: ${Ztm.fmtWait(d, now)}" +
                        (if (dl != null) " ($dl min)" else if (d.live) " (o czasie)" else "") + " z ${g.name}.",
                        "poznan", "Odjazdy ZTM", pose = "bell", source = Ztm.SOURCE, open = "transit")
                }
            }
        } catch (_: Throwable) {}
        NewsRepository.localNews(ctx).take(15).forEach {
            out += Talk(it.text, "poznan", "Poznań" + (if (it.title.isNotBlank()) ": ${it.title}" else ""), link = it.link, pose = "read", detail = it.detail, source = it.source)
        }
    }

    /** Mochi o sobie. */
    private fun mochi(out: MutableList<Talk>) {
        val st = MochiState.load(ctx)
                if (st.hunger > 60) out += Talk("Burczy mi w brzuszku… nakarmisz mnie? (dotknij miski)", "mochi", st.name, pose = "hungry")
        out += Talk("Poziom ${st.level}! Głaskania: ${st.pets}, posiłki: ${st.feeds} ♥", "mochi", st.name, pose = "happy")
        if (st.streak >= 2) out += Talk("Jesteśmy razem już ${st.streak} dni z rzędu ♥", "mochi", st.name, pose = "happy")
        out += Talk(listOf("Lubię, jak na mnie patrzysz ♥", "Pogłaszcz mnie! (dotknij)", "Co dziś robimy?", "Nuda… pobujaj telefonem! :D", "Jestem z Ciebie dumny ♥")[((now / 3600_000L) % 5).toInt()], "mochi", st.name, pose = "wave")
    }

    private fun music(out: MutableList<Talk>) {
        val m = snap.media?.takeIf { it.playing } ?: return
        val genre = Bands.genre(m.title, m.artist)
        val horns = if (genre != null && genre != "synth" && genre != "alt") " \\m/" else ""
        out += Talk("♪ ${m.title}" + (if (m.artist.isNotBlank()) " — ${m.artist}" else "") + horns, "music", "Teraz gra", pose = "music")
    }

    private fun facts(out: MutableList<Talk>) = NewsRepository.facts(ctx).forEach {
        out += Talk(if (it.text.startsWith(it.title)) it.text else "${it.title}: ${it.text}", "facts", "Ciekawostka: ${it.title}", link = it.link, pose = "read", detail = it.detail, source = it.source.ifEmpty { "Wikipedia" })
    }

    private fun history(out: MutableList<Talk>) = NewsRepository.history(ctx).forEach {
        out += Talk(it.text, "history", it.title, link = it.link, pose = "read", source = it.source.ifEmpty { "Wikipedia" })
    }

    private fun news(out: MutableList<Talk>) = NewsRepository.news(ctx).forEach {
        out += Talk(it.text, "news", it.title.ifBlank { "Wiadomości" }, link = it.link, pose = "read", detail = it.detail, source = it.source)
    }

    private fun rates(out: MutableList<Talk>) {
        val r = NewsRepository.rates(ctx).ifEmpty { return }
        out += Talk(r.joinToString(" · ") { it.text }, "rates", "Kursy NBP", link = r[0].link, pose = "read", detail = r.joinToString("\n") { it.detail.ifEmpty { it.text } }, source = r[0].source.ifEmpty { "NBP" })
    }
}
