package com.pixelwidget.domain

import android.content.Context
import com.pixelwidget.core.Format
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.calendar.Holidays
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.data.transit.Departures
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.data.weather.Slot
import com.pixelwidget.data.weather.Weather
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.domain.Today.Line
import java.time.LocalDate
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.roundToInt

/** Układa zdania ekranu „Dziś” z danych, które aplikacja już ma. Jedna funkcja = jedna informacja; null = nie ma co pokazać. */
internal class TodayLines(private val ctx: Context, private val s: Snapshot, private val cfg: Config) {
    private val now = s.nowMs
    private val cal = Calendar.getInstance().apply { timeInMillis = now }
    private val hour = cal.get(Calendar.HOUR_OF_DAY)
    private val minute = hour * 60 + cal.get(Calendar.MINUTE)
    private val today = LocalDate.of(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))

    private fun t(v: Double) = Format.temp(v, cfg.fahrenheit)
    private fun hm(ms: Long) = Format.clock(ms, cfg.use24h)
    private fun hm(minuteOfDay: Int) = Format.clock(minuteOfDay, cfg.use24h)
    private fun minutesTo(ms: Long) = ((ms - now) / 60_000L).toInt()

    fun line(id: String): Line? = when (id) {
        "wx" -> s.weather?.let { weather(id, it) }
        "rain" -> s.weather?.let { rain(id, it) }
        "wear" -> s.weather?.let { clothes(id, it) }
        "walk" -> s.weather?.let { walk(id, it) }
        "car" -> s.weather?.let { frost(id, it) }
        "sun" -> s.weather?.let { sun(id, it) }
        "air" -> s.weather?.let { air(id, it) }
        "event" -> event(id)
        "tasks" -> tasks(id)
        "dep" -> departure(id)
        "count" -> countdown(id)
        "shops" -> shops(id)
        "holiday" -> holiday(id)
        "names" -> NewsRepository.names(ctx)?.let { Line(id, "cake", "Imieniny: $it.", "Imieniny: $it") }
        "alarm" -> alarm(id)
        "battery" -> battery(id)
        "weekend" -> weekend(id)
        "moon" -> moon(id)
        "rates" -> NewsRepository.rates(ctx).take(2).ifEmpty { null }?.let { r -> Line(id, "payments", r.joinToString(", ") { it.text } + ".", r.joinToString(" · ") { it.text }) }
        "news" -> NewsRepository.widgetItems(ctx, false).firstOrNull()?.let { Line(id, "newspaper", it.text, it.text, it.source, go = "news") }
        else -> null
    }

    // ---------- pogoda ----------

    private val wetKinds = setOf(WeatherCodes.Kind.RAIN, WeatherCodes.Kind.SNOW, WeatherCodes.Kind.STORM)

    /** Prognoza bywa sprzeczna (ikona deszczu przy szansie 0%) — wtedy wierzymy szansie. */
    private fun wet(h: Slot) = h.pop >= 55 || WeatherCodes.kind(h.code) in wetKinds && h.pop !in 0..19

    private fun icon(code: Int, day: Boolean) = when (WeatherCodes.kind(code)) {
        WeatherCodes.Kind.CLEAR -> if (day) "wb_sunny" else "nights_stay"
        WeatherCodes.Kind.PARTLY -> if (day) "wb_cloudy" else "nights_stay"
        WeatherCodes.Kind.RAIN -> "umbrella"
        WeatherCodes.Kind.SNOW -> "ac_unit"
        WeatherCodes.Kind.STORM -> "thunderstorm"
        else -> "cloud"
    }

    private fun weather(id: String, w: Weather): Line {
        val range = w.tMaxC > -90
        return Line(
            id, icon(w.code, w.isDay),
            "Teraz ${t(w.tempC)}, ${WeatherDetailRepo.describeFull(w.code).lowercase(Format.PL)}." + if (range) " Dziś od ${t(w.tMinC)} do ${t(w.tMaxC)}." else "",
            "${t(w.tempC)}, ${WeatherCodes.describe(w.code).lowercase(Format.PL)}" + if (range) " · dziś ${t(w.tMinC)}…${t(w.tMaxC)}" else "",
            if (abs(w.feelsC - w.tempC) >= 2) "Odczuwalnie ${t(w.feelsC)}" else "", go = "weather",
        )
    }

    private fun rain(id: String, w: Weather): Line? {
        val hours = w.hourly.take(12)
        val next = hours.firstOrNull { wet(it) }
        val nowKind = WeatherCodes.kind(w.code)
        if (nowKind in wetKinds) {
            val stop = hours.firstOrNull { !wet(it) && it.pop < 35 }?.let { "Przestanie około ${it.hour}:00" } ?: ""
            return if (nowKind == WeatherCodes.Kind.SNOW) Line(id, "ac_unit", "Pada śnieg.", "Pada śnieg", stop, true, "weather")
            else Line(id, "umbrella", "Pada — weź parasol.", "Pada, weź parasol", stop, true, "weather")
        }
        if (w.rainInMin in 1..120) {
            val wait = Format.minutes(w.rainInMin)
            return Line(id, "umbrella", "Za $wait zacznie padać. Weź parasol.", "Za $wait deszcz", urgent = true, go = "weather")
        }
        if (next != null) {
            val at = "${next.hour}:00"; val chance = if (next.pop >= 0) "Szansa ${next.pop}%" else ""
            return if (WeatherCodes.kind(next.code) == WeatherCodes.Kind.SNOW) Line(id, "ac_unit", "Około $at spadnie śnieg.", "Śnieg ok. $at", chance, true, "weather")
            else Line(id, "umbrella", "Około $at może padać. Weź parasol.", "Parasol! Deszcz ok. $at", chance, true, "weather")
        }
        return if (hours.isEmpty()) null else Line(id, "umbrella", "Parasol niepotrzebny — najbliższe 12 godzin bez opadów.", "Bez opadów przez 12 h", go = "weather")
    }

    private fun clothes(id: String, w: Weather): Line {
        val hours = w.hourly.take(8)
        val coldest = (hours.map { it.tempC } + w.tempC).min() + (w.feelsC - w.tempC)
        val snow = hours.any { WeatherCodes.kind(it.code) == WeatherCodes.Kind.SNOW }
        val rain = hours.any { wet(it) && WeatherCodes.kind(it.code) != WeatherCodes.Kind.SNOW }
        fun wear(extra: Boolean) = Today.wear(coldest, rain, snow, w.windKmh, extra)
        return Line(id, "checkroom", wear(true) + ".", wear(false), "Najniższa odczuwalna w najbliższych godzinach: ${t(coldest)}", go = "weather")
    }

    private fun walk(id: String, w: Weather): Line? {
        val (h, slot) = Today.bestWalk(w.hourly, hour) ?: return null
        return when {
            hour >= 19 -> null
            h <= hour -> Line(id, "directions_walk", "Teraz jest najlepsza pora na wyjście (${t(slot.tempC)}).", "Dobra pora na wyjście", go = "weather")
            else -> Line(id, "directions_walk", "Najlepiej wyjść około $h:00: ${t(slot.tempC)}, bez opadów.", "Na spacer: ok. $h:00, ${t(slot.tempC)}", go = "weather")
        }
    }

    private fun frost(id: String, w: Weather): Line? {
        if (hour < 16) return null
        val morning = w.hourly.filter { it.hour in 4..8 }.minOfOrNull { it.tempC } ?: w.days.getOrNull(1)?.minC ?: return null
        if (morning > 1.0) return null
        return Line(id, "ac_unit", "Rano ${t(morning)} — możliwe skrobanie szyb, wyjdź 5 minut wcześniej.", "Rano ${t(morning)}: skrobanie szyb", urgent = hour >= 19, go = "weather")
    }

    private fun sun(id: String, w: Weather): Line? = when {
        w.sunsetMin <= 0 -> null
        minute < w.sunriseMin -> Line(id, "wb_twilight", "Słońce wzejdzie o ${hm(w.sunriseMin)}, za ${Format.minutes(w.sunriseMin - minute)}.", "Wschód o ${hm(w.sunriseMin)}", go = "weather")
        minute < w.sunsetMin -> Line(id, "wb_twilight", "Jasno do ${hm(w.sunsetMin)} — jeszcze ${Format.minutes(w.sunsetMin - minute)}.", "Jasno do ${hm(w.sunsetMin)}", go = "weather")
        else -> null
    }

    private fun air(id: String, w: Weather): Line? {
        val (state, advice) = when (w.aqi) {
            in Int.MIN_VALUE..-1 -> return null
            in 0..39 -> "dobre" to ". Możesz wietrzyć."
            in 40..59 -> "umiarkowane" to "."
            in 60..79 -> "słabe" to " — nie wietrz długo."
            else -> "złe" to " — lepiej zostań w środku."
        }
        return Line(id, "masks", "Powietrze jest $state$advice", "Powietrze $state", "Indeks AQI ${w.aqi}", w.aqi >= 60, "weather")
    }

    // ---------- plan i sprawy ----------

    private fun event(id: String): Line? {
        val next = s.events.filter { !it.allDay && it.end > now }.minByOrNull { it.begin }?.takeIf { it.begin - now <= 36 * 3600_000L }
        if (next == null) {
            val allDay = s.events.firstOrNull { it.allDay && it.begin <= now && it.end > now }
            return when {
                allDay != null -> Line(id, "event", "Dziś: ${allDay.title}.", "Dziś: ${allDay.title}", go = "calendar")
                s.calendarAllowed -> Line(id, "event_available", "Nie masz nic w kalendarzu na najbliższe godziny.", "Kalendarz wolny", go = "calendar")
                else -> null
            }
        }
        val wait = minutesTo(next.begin)
        if (wait <= 0) return Line(id, "event", "Trwa: ${next.title} (do ${hm(next.end)}).", "Trwa: ${next.title}", next.location, wait >= -5, "calendar")
        val tomorrow = Calendar.getInstance().apply { timeInMillis = next.begin }.get(Calendar.DAY_OF_YEAR) != cal.get(Calendar.DAY_OF_YEAR)
        return Line(
            id, "event", (if (tomorrow) "Jutro o " else "O ") + "${hm(next.begin)} — ${next.title}" + if (wait < 240) ", za ${Format.minutes(wait)}." else ".",
            (if (tomorrow) "jutro " else "") + "${hm(next.begin)} ${next.title}", next.location, wait <= 60, "calendar",
        )
    }

    private fun tasks(id: String): Line? {
        val open = TaskRepo.tasks(ctx).filter { !it.done && it.title.isNotBlank() }
        val first = open.firstOrNull()?.title ?: return null
        val intro = when (open.size) { 1 -> "Jedno zadanie"; in 2..4 -> "${open.size} zadania, pierwsze"; else -> "${open.size} zadań, pierwsze" }
        return Line(id, "checklist", "$intro: $first.", (if (open.size > 1) "${open.size} × " else "") + first, go = "tasks")
    }

    private fun departure(id: String): Line? {
        val stop = MyStops.all(ctx).firstOrNull() ?: return null
        val d = Departures.next(ctx, stop, now, 3).firstOrNull { it.time >= now } ?: return null
        val wait = minutesTo(d.time)
        if (wait > 90) return null
        val tram = Ztm.isTram(d.trip)
        return Line(
            id, if (tram) "tram" else "directions_bus",
            "${if (tram) "Tramwaj" else "Autobus"} ${d.trip.line} do ${d.trip.head} ${if (wait <= 0) "właśnie odjeżdża" else "za ${Format.minutes(wait)}"} z ${stop.name}.",
            "${d.trip.line} → ${d.trip.head}: ${if (wait <= 0) "teraz" else Format.minutes(wait)}", if (d.live) "Na żywo" else "Według rozkładu", go = "transit",
        )
    }

    private fun countdown(id: String): Line? {
        val upcoming = Today.counts(ctx).map { it.name to Today.daysTo(it, now) }.filter { it.second in 0..400 }.sortedBy { it.second }
        val (name, days) = upcoming.firstOrNull() ?: return null
        fun short(n: Int) = when (n) { 0 -> "dziś"; 1 -> "jutro"; else -> Today.days(n) }
        return Line(
            id, "hourglass_top",
            when (days) { 0 -> "Dziś: $name!"; 1 -> "Jutro: $name."; else -> "$name: za ${Today.days(days)}." },
            when (days) { 0 -> "Dziś $name!"; 1 -> "Jutro $name"; else -> "$name: ${Today.days(days)}" },
            upcoming.drop(1).take(3).joinToString(" · ") { (n, d) -> "$n: ${short(d)}" }, days <= 1, "count",
        )
    }

    private fun alarm(id: String): Line? {
        if (s.alarmAt <= now || s.alarmAt - now > 24 * 3600_000L) return null
        val left = minutesTo(s.alarmAt)
        val night = hour >= 21 || hour < 4
        val tail = if (hour >= 20 || hour < 5) " — jeśli zaśniesz teraz, prześpisz ${Format.minutes(left)}." else ", za ${Format.minutes(left)}."
        return Line(id, "alarm", "Budzik o ${hm(s.alarmAt)}$tail", "Budzik ${hm(s.alarmAt)}", if (night && left < 7 * 60) "Mniej niż 7 godzin snu" else "", night && left < 6 * 60)
    }

    private fun battery(id: String): Line? {
        if (s.battery in 0..25 && !s.charging) return Line(id, "battery_alert", "Bateria telefonu ma ${s.battery}% — podłącz ładowarkę.", "Bateria ${s.battery}%", urgent = s.battery <= 15)
        return s.bt.firstOrNull { it.level in 0..20 }?.let { Line(id, "headphones", "${it.name}: bateria ${it.level}%.", "${it.name}: ${it.level}%") }
    }

    // ---------- kalendarz ----------

    private fun whenName(days: Int) = when (days) { 0 -> "Dziś"; 1 -> "Jutro"; else -> "Za ${Today.days(days)}" }

    /** Święto dziś lub jutro albo niedziela w ciągu dwóch dni. */
    private fun shops(id: String): Line? {
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val holiday = Holidays.upcoming(now, 1).firstOrNull { it.second.free }
        if (holiday != null && !(holiday.first == 0 && dow == Calendar.SUNDAY)) {
            val day = whenName(holiday.first)
            return Line(id, "storefront", "$day ${holiday.second.name} — duże sklepy zamknięte.", "$day sklepy zamknięte", urgent = true)
        }
        val toSunday = (8 - dow) % 7
        if (toSunday > 2) return null
        val sunday = today.plusDays(toSunday.toLong())
        val open = Today.tradingSunday(sunday.year, sunday.monthValue, sunday.dayOfMonth)
        val (long, short) = when (toSunday) { 0 -> "Dziś" to "Dziś"; 1 -> "Jutro" to "Jutro"; else -> "W niedzielę" to "Niedziela" }
        return Line(
            id, "storefront", long + if (open) " sklepy są otwarte (niedziela handlowa)." else " duże sklepy są zamknięte.",
            short + if (open) ": sklepy otwarte" else ": sklepy zamknięte", urgent = !open && toSunday == 1,
        )
    }

    /** Najbliższe święto w ciągu 3 dni, a jeśli go nie ma — najbliższy dzień wolny w ciągu 3 tygodni. */
    private fun holiday(id: String): Line? {
        val list = Holidays.upcoming(now, 21)
        val (days, h) = list.firstOrNull { it.first <= 3 } ?: list.firstOrNull { it.second.free } ?: return null
        val weekday = java.text.SimpleDateFormat("EEEE", Format.PL).format(java.util.Date(now + days * 86_400_000L)).replaceFirstChar { it.uppercase() }
        return Line(id, "celebration", "${whenName(days)} ${h.name}" + if (h.free) " — dzień wolny." else ".", if (days <= 1) "${whenName(days)} ${h.name}" else "${h.name}: za ${Today.days(days)}", weekday)
    }

    private fun weekend(id: String): Line {
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val left = if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) 0 else Calendar.SATURDAY - dow
        return Line(
            id, "weekend", when (left) { 0 -> "Jest weekend. Odpocznij."; 1 -> "Jutro weekend."; else -> "Do weekendu ${Today.days(left)}." },
            if (left == 0) "Jest weekend" else "Do weekendu: ${Today.days(left)}",
        )
    }

    private fun moon(id: String): Line {
        val phase = WeatherDetailRepo.moonPhase(now)
        fun daysTo(target: Double) = ((target - phase + 1) % 1.0 * 29.53).roundToInt() % 30
        val full = daysTo(0.5)
        return Line(id, "dark_mode", when { full == 0 -> "Dziś pełnia Księżyca."; daysTo(1.0) == 0 -> "Dziś nów Księżyca."; else -> "Pełnia za ${Today.days(full)}." }, if (full == 0) "Dziś pełnia" else "Pełnia za ${Today.days(full)}")
    }
}
