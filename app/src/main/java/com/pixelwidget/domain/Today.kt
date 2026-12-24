package com.pixelwidget.domain

import android.content.Context
import com.pixelwidget.core.Format
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.calendar.Holidays
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.settings.Arrangement
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.data.weather.Slot
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherDetailRepo
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * „Dziś”: najprostsze informacje pełnymi zdaniami — co ubrać, kiedy pada, co w planie, czy sklepy otwarte w niedzielę.
 * Każdą można wyłączyć i ustawić jej kolejność. Liczone w telefonie z danych, które aplikacja już ma.
 */
object Today {
    /** [text] pełne zdanie, [short] wersja na widget, [icon] Material, [go] dokąd prowadzi dotknięcie */
    class Line(val id: String, val icon: String, val text: String, val short: String = "", val sub: String = "", val urgent: Boolean = false, val go: String = "")

    /** Wszystkie informacje w domyślnej kolejności. */
    val ALL = listOf(
        Arrangement.Item("wx", "Pogoda w jednym zdaniu"), Arrangement.Item("rain", "Czy wziąć parasol"), Arrangement.Item("wear", "Co ubrać"),
        Arrangement.Item("event", "Najbliższe wydarzenie"), Arrangement.Item("dep", "Najbliższy odjazd z mojego przystanku"), Arrangement.Item("tasks", "Zadania do zrobienia"),
        Arrangement.Item("count", "Moje odliczania (urlop, urodziny…)"), Arrangement.Item("shops", "Czy sklepy są otwarte w niedzielę"), Arrangement.Item("holiday", "Święta i dni wolne"),
        Arrangement.Item("walk", "Najlepsza pora na wyjście"), Arrangement.Item("car", "Skrobanie szyb jutro rano"), Arrangement.Item("sun", "Do której jest jasno"),
        Arrangement.Item("alarm", "Budzik i ile zostało snu"), Arrangement.Item("air", "Jakość powietrza"), Arrangement.Item("battery", "Słaba bateria (telefon, słuchawki)"),
        Arrangement.Item("names", "Imieniny"), Arrangement.Item("weekend", "Ile do weekendu", false), Arrangement.Item("moon", "Pełnia i nów", false), Arrangement.Item("rates", "Kurs euro i dolara", false), Arrangement.Item("news", "Najnowszy nagłówek", false),
    )

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("pixelwidget_today", Context.MODE_PRIVATE)
    val layout = Arrangement("pixelwidget_today", ALL)

    /** Czy włączone są informacje z internetu (imieniny, kursy, nagłówek, odjazd). */
    fun usesNet(ctx: Context) = listOf("names", "rates", "news", "dep").any { layout.isOn(ctx, it) }

    class Count(val name: String, val y: Int, val m: Int, val d: Int, val yearly: Boolean)
    fun counts(ctx: Context): List<Count> = try { val a = JSONArray(p(ctx).getString("counts", "[]")); List(a.length()) { a.getJSONObject(it).let { o -> Count(o.optString("n"), o.optInt("y"), o.optInt("m"), o.optInt("d"), o.optBoolean("r")) } } } catch (_: Throwable) { emptyList() }
    fun setCounts(ctx: Context, l: List<Count>) = p(ctx).edit().putString("counts", JSONArray().apply { l.forEach { put(JSONObject().put("n", it.name).put("y", it.y).put("m", it.m).put("d", it.d).put("r", it.yearly)) } }.toString()).apply()

    // ---------- czysta logika (testowana) ----------

    fun days(n: Int) = if (n == 1) "1 dzień" else "$n dni"

    /** Dni od [now] do daty odliczania (coroczne: najbliższe wystąpienie); ujemne = minęło. */
    fun daysTo(c: Count, now: Long): Int {
        fun day(y: Int, m: Int, d: Int): Long = java.time.LocalDate.of(y, m, 1).let { it.withDayOfMonth(minOf(d, it.lengthOfMonth())) }.toEpochDay()
        val t = Calendar.getInstance().apply { timeInMillis = now }; val y = t.get(Calendar.YEAR); val today = day(y, t.get(Calendar.MONTH) + 1, t.get(Calendar.DAY_OF_MONTH))
        if (!c.yearly) return (day(c.y, c.m, c.d) - today).toInt()
        val n = (day(y, c.m, c.d) - today).toInt(); return if (n >= 0) n else (day(y + 1, c.m, c.d) - today).toInt()
    }

    /** Ubranie do temperatury odczuwalnej (najniższej w najbliższych godzinach na dworze). */
    fun wear(feels: Double, rain: Boolean, snow: Boolean, wind: Double, extra: Boolean = true): String {
        val base = when {
            feels <= -8 -> "Bardzo gruba kurtka, czapka, szalik i rękawiczki"
            feels <= 0 -> "Zimowa kurtka, czapka i rękawiczki"
            feels <= 6 -> "Ciepła kurtka i szalik"
            feels <= 11 -> "Kurtka albo płaszcz"
            feels <= 16 -> "Lekka kurtka lub bluza"
            feels <= 21 -> "Bluza na wszelki wypadek"
            feels <= 27 -> "Wystarczy koszulka"
            else -> "Lekkie ubranie, czapka z daszkiem i woda"
        }
        return if (!extra) base else base + when { snow -> ", nieprzemakalne buty"; rain && feels > 16 -> ", coś od deszczu"; rain -> ", najlepiej z kapturem"; wind >= 40 && feels <= 16 -> ", coś od wiatru"; else -> "" }
    }

    /** Niedziele handlowe: ostatnia stycznia, kwietnia, czerwca i sierpnia, przed Wielkanocą i trzy przed Wigilią. */
    fun tradingSunday(y: Int, m: Int, d: Int): Boolean {
        val c = java.time.LocalDate.of(y, m, d); if (c.dayOfWeek != java.time.DayOfWeek.SUNDAY) return false
        val hol = Holidays.forYear(y); fun free(x: java.time.LocalDate) = hol.any { it.doy == x.dayOfYear && it.free }
        if (free(c)) return false
        if (m in listOf(1, 4, 6, 8) && c.plusDays(7).monthValue != m) return true
        val easter = hol.first { it.name == "Wielkanoc" }.doy; if (c.dayOfYear == easter - 7) return true
        val eve = java.time.LocalDate.of(y, 12, 24); return c.isBefore(eve) && !c.isBefore(eve.minusDays(21))
    }

    /** Najlepsze 2 godziny na dworze między 8 a 20: sucho, jasno, najprzyjemniejsza temperatura. */
    fun bestWalk(h: List<Slot>, hourNow: Int): Pair<Int, Slot>? {
        val today = ArrayList<Slot>(); var prev = -1; for (s in h) { if (s.hour < prev) break; today += s; prev = s.hour }
        val c = today.filter { it.hour in maxOf(8, hourNow)..20 && it.isDay && it.pop < 40 && WeatherCodes.kind(it.code) !in setOf(WeatherCodes.Kind.RAIN, WeatherCodes.Kind.SNOW, WeatherCodes.Kind.STORM) }
        val b = c.minByOrNull { abs(it.tempC - 20) + it.pop.coerceAtLeast(0) / 20.0 } ?: return null
        return b.hour to b
    }

    private fun wxIcon(code: Int, day: Boolean) = when (WeatherCodes.kind(code)) { WeatherCodes.Kind.CLEAR -> if (day) "wb_sunny" else "nights_stay"; WeatherCodes.Kind.PARTLY -> if (day) "wb_cloudy" else "nights_stay"
        WeatherCodes.Kind.RAIN -> "umbrella"; WeatherCodes.Kind.SNOW -> "ac_unit"; WeatherCodes.Kind.STORM -> "thunderstorm"; else -> "cloud" }

    private val DOW = arrayOf("", "niedziela", "poniedziałek", "wtorek", "środa", "czwartek", "piątek", "sobota")

    /** Wszystkie włączone informacje w ustawionej kolejności (pilne na widgecie idą na górę). */
    fun lines(ctx: Context, snap: Snapshot, widget: Boolean = false): List<Line> {
        val out = ArrayList<Line>(); val cfg = Config.load(ctx)
        for (id in layout.visible(ctx)) try { build(ctx, id, snap, cfg)?.let { out += it } } catch (_: Throwable) {}
        return if (widget) out.sortedBy { !it.urgent } else out
    }

    private fun build(ctx: Context, id: String, s: Snapshot, cfg: Config): Line? {
        val now = s.nowMs; val cal = Calendar.getInstance().apply { timeInMillis = now }; val hour = cal.get(Calendar.HOUR_OF_DAY); val nowMin = hour * 60 + cal.get(Calendar.MINUTE)
        val w = s.weather; val pl = Format.PL
        fun t(v: Double) = Format.temp(v, cfg.fahrenheit)
        fun hm(ms: Long) = Format.clock(ms, cfg.use24h)
        val wetK = setOf(WeatherCodes.Kind.RAIN, WeatherCodes.Kind.SNOW, WeatherCodes.Kind.STORM)
        return when (id) {
            "wx" -> w?.let { Line(id, wxIcon(it.code, it.isDay), "Teraz ${t(it.tempC)}, ${WeatherDetailRepo.describeFull(it.code).lowercase(pl)}." + (if (it.tMaxC > -90) " Dziś od ${t(it.tMinC)} do ${t(it.tMaxC)}." else ""), "${t(it.tempC)}, ${WeatherCodes.describe(it.code).lowercase(pl)}" + (if (it.tMaxC > -90) " · dziś ${t(it.tMinC)}…${t(it.tMaxC)}" else ""),
                if (abs(it.feelsC - it.tempC) >= 2) "Odczuwalnie ${t(it.feelsC)}" else "", go = "weather") }
            "rain" -> w?.let { x ->
                val h = x.hourly.take(12); val wet = h.firstOrNull { WeatherCodes.kind(it.code) in wetK || it.pop >= 55 }
                val snow = wet != null && WeatherCodes.kind(wet.code) == WeatherCodes.Kind.SNOW; val k = WeatherCodes.kind(x.code)
                when {
                    k in wetK -> Line(id, if (k == WeatherCodes.Kind.SNOW) "ac_unit" else "umbrella", if (k == WeatherCodes.Kind.SNOW) "Pada śnieg." else "Pada — weź parasol.", if (k == WeatherCodes.Kind.SNOW) "Pada śnieg" else "Pada, weź parasol", h.firstOrNull { WeatherCodes.kind(it.code) !in wetK && it.pop < 35 }?.let { "Przestanie około ${it.hour}:00" } ?: "", true, "weather")
                    x.rainInMin in 1..120 -> Line(id, "umbrella", "Za ${Format.minutes(x.rainInMin)} zacznie padać. Weź parasol.", "Za ${Format.minutes(x.rainInMin)} deszcz", urgent = true, go = "weather")
                    wet != null -> Line(id, if (snow) "ac_unit" else "umbrella", if (snow) "Około ${wet.hour}:00 spadnie śnieg." else "Około ${wet.hour}:00 może padać. Weź parasol.", if (snow) "Śnieg ok. ${wet.hour}:00" else "Parasol! Deszcz ok. ${wet.hour}:00", if (wet.pop >= 0) "Szansa ${wet.pop}%" else "", true, "weather")
                    h.isEmpty() -> null
                    else -> Line(id, "umbrella", "Parasol niepotrzebny — najbliższe 12 godzin bez opadów.", "Bez opadów przez 12 h", go = "weather")
                }
            }
            "wear" -> w?.let { x -> val h = x.hourly.take(8); val diff = x.feelsC - x.tempC; val lo = (h.map { it.tempC } + x.tempC).min() + diff; val rain = h.any { WeatherCodes.kind(it.code) == WeatherCodes.Kind.RAIN || it.pop >= 55 }; val snow = h.any { WeatherCodes.kind(it.code) == WeatherCodes.Kind.SNOW }
                val a = wear(lo, rain, snow, x.windKmh); Line(id, "checkroom", "$a.", wear(lo, rain, snow, x.windKmh, false), "Najniższa odczuwalna w najbliższych godzinach: ${t(lo)}", go = "weather") }
            "walk" -> w?.let { x -> bestWalk(x.hourly, hour)?.let { (h, sl) -> if (hour >= 19) null else Line(id, "directions_walk", if (h <= hour) "Teraz jest najlepsza pora na wyjście (${t(sl.tempC)})." else "Najlepiej wyjść około $h:00: ${t(sl.tempC)}, bez opadów.", if (h <= hour) "Dobra pora na wyjście" else "Na spacer: ok. $h:00, ${t(sl.tempC)}", go = "weather") } }
            "car" -> w?.let { x -> if (hour < 16) null else { val i = x.hourly.indexOfFirst { it.hour in 5..8 }; val m = x.hourly.filter { it.hour in 4..8 }.minOfOrNull { it.tempC } ?: x.days.getOrNull(1)?.minC
                if (i < 0 && x.days.size < 2 || m == null || m > 1.0) null else Line(id, "ac_unit", "Rano ${t(m)} — możliwe skrobanie szyb, wyjdź 5 minut wcześniej.", "Rano ${t(m)}: skrobanie szyb", urgent = hour >= 19, go = "weather") } }
            "sun" -> w?.let { x -> if (x.sunsetMin <= 0) null else when {
                nowMin < x.sunriseMin -> Line(id, "wb_twilight", "Słońce wzejdzie o ${Format.clock(x.sunriseMin, cfg.use24h)}, za ${Format.minutes(x.sunriseMin - nowMin)}.", "Wschód o ${Format.clock(x.sunriseMin, cfg.use24h)}", go = "weather")
                nowMin < x.sunsetMin -> Line(id, "wb_twilight", "Jasno do ${Format.clock(x.sunsetMin, cfg.use24h)} — jeszcze ${Format.minutes(x.sunsetMin - nowMin)}.", "Jasno do ${Format.clock(x.sunsetMin, cfg.use24h)}", go = "weather")
                else -> null } }
            "air" -> w?.let { x -> if (x.aqi < 0) null else Line(id, "masks", when { x.aqi < 40 -> "Powietrze jest dobre. Możesz wietrzyć."; x.aqi < 60 -> "Powietrze jest umiarkowane."; x.aqi < 80 -> "Powietrze jest słabe — nie wietrz długo."; else -> "Powietrze jest złe — lepiej zostań w środku." }, when { x.aqi < 40 -> "Powietrze dobre"; x.aqi < 60 -> "Powietrze umiarkowane"; x.aqi < 80 -> "Powietrze słabe"; else -> "Powietrze złe" }, "Indeks AQI ${x.aqi}", x.aqi >= 60, "weather") }
            "event" -> {
                val e = s.events.filter { !it.allDay && it.end > now }.minByOrNull { it.begin }; val ad = s.events.firstOrNull { it.allDay && it.begin <= now && it.end > now }
                if (e == null || e.begin - now > 36 * 3600_000L) ad?.let { Line(id, "event", "Dziś: ${it.title}.", "Dziś: ${it.title}", go = "calendar") } ?: if (s.calendarAllowed) Line(id, "event_available", "Nie masz nic w kalendarzu na najbliższe godziny.", "Kalendarz wolny", go = "calendar") else null
                else { val m = ((e.begin - now) / 60_000L).toInt(); val c = Calendar.getInstance().apply { timeInMillis = e.begin }; val tom = c.get(Calendar.DAY_OF_YEAR) != cal.get(Calendar.DAY_OF_YEAR)
                    Line(id, "event", if (m <= 0) "Trwa: ${e.title} (do ${hm(e.end)})." else (if (tom) "Jutro o " else "O ") + "${hm(e.begin)} — ${e.title}" + (if (m < 240) ", za ${Format.minutes(m)}." else "."), if (m <= 0) "Trwa: ${e.title}" else (if (tom) "jutro " else "") + "${hm(e.begin)} ${e.title}", e.location, m in -5..60, "calendar") }
            }
            "tasks" -> { val l = TaskRepo.tasks(ctx).filter { !it.done && it.title.isNotBlank() }; if (l.isEmpty()) null else { val n = l.size
                Line(id, "checklist", (if (n == 1) "Jedno zadanie: " else if (n in 2..4) "$n zadania, pierwsze: " else "$n zadań, pierwsze: ") + l[0].title + ".", (if (n > 1) "$n × " else "") + l[0].title, go = "tasks") } }
            "dep" -> { val g = Ztm.groups(ctx).firstOrNull() ?: return null; val d = Ztm.departures(ctx, g, now, 3).firstOrNull { it.time >= now } ?: return null; val m = ((d.time - now) / 60_000L).toInt(); if (m > 90) return null
                Line(id, if (Ztm.isTram(d.trip)) "tram" else "directions_bus", "${if (Ztm.isTram(d.trip)) "Tramwaj" else "Autobus"} ${d.trip.line} do ${d.trip.head} ${if (m <= 0) "właśnie odjeżdża" else "za ${Format.minutes(m)}"} z ${g.name}.", "${d.trip.line} → ${d.trip.head}: ${if (m <= 0) "teraz" else Format.minutes(m)}", if (d.live) "Na żywo" else "Według rozkładu", go = "transit") }
            "count" -> { val l = counts(ctx).map { it to daysTo(it, now) }.filter { it.second in 0..400 }.sortedBy { it.second }; if (l.isEmpty()) null else { val (c, n) = l[0]
                Line(id, "hourglass_top", when (n) { 0 -> "Dziś: ${c.name}!"; 1 -> "Jutro: ${c.name}."; else -> "${c.name}: za ${days(n)}." }, when (n) { 0 -> "Dziś ${c.name}!"; 1 -> "Jutro ${c.name}"; else -> "${c.name}: ${days(n)}" }, l.drop(1).take(3).joinToString(" · ") { (x, k) -> "${x.name}: ${if (k == 0) "dziś" else if (k == 1) "jutro" else days(k)}" }, n <= 1, "count") } }
            "shops" -> { val dow = cal.get(Calendar.DAY_OF_WEEK); val add = (8 - dow) % 7   // 0 = dziś niedziela
                val hol = Holidays.upcoming(now, 1).firstOrNull { it.second.free }
                if (hol != null && !(hol.first == 0 && dow == Calendar.SUNDAY)) return Line(id, "storefront", "${if (hol.first == 0) "Dziś" else "Jutro"} ${hol.second.name} — duże sklepy zamknięte.", "${if (hol.first == 0) "Dziś" else "Jutro"} sklepy zamknięte", urgent = true)
                if (add > 2) return null
                val d = java.time.LocalDate.of(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)).plusDays(add.toLong()); val open = tradingSunday(d.year, d.monthValue, d.dayOfMonth)
                Line(id, "storefront", (when (add) { 0 -> "Dziś"; 1 -> "Jutro"; else -> "W niedzielę" }) + if (open) " sklepy są otwarte (niedziela handlowa)." else " duże sklepy są zamknięte.", (when (add) { 0 -> "Dziś"; 1 -> "Jutro"; else -> "Niedziela" }) + if (open) ": sklepy otwarte" else ": sklepy zamknięte", urgent = !open && add == 1) }
            "holiday" -> { val l = Holidays.upcoming(now, 21); val h = l.firstOrNull { it.first <= 3 } ?: l.firstOrNull { it.second.free } ?: return null; val n = h.first; val c = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, n) }
                Line(id, "celebration", when (n) { 0 -> "Dziś ${h.second.name}"; 1 -> "Jutro ${h.second.name}"; else -> "Za ${days(n)} ${h.second.name}" } + (if (h.second.free) " — dzień wolny." else "."), when (n) { 0 -> "Dziś ${h.second.name}"; 1 -> "Jutro ${h.second.name}"; else -> "${h.second.name}: za ${days(n)}" }, DOW[c.get(Calendar.DAY_OF_WEEK)].replaceFirstChar { it.uppercase() }) }
            "names" -> NewsRepository.names(ctx)?.let { Line(id, "cake", "Imieniny: $it.", "Imieniny: $it") }
            "alarm" -> if (s.alarmAt <= now || s.alarmAt - now > 24 * 3600_000L) null else { val m = ((s.alarmAt - now) / 60_000L).toInt()
                Line(id, "alarm", "Budzik o ${hm(s.alarmAt)}" + (if (hour >= 20 || hour < 5) " — jeśli zaśniesz teraz, prześpisz ${Format.minutes(m)}." else ", za ${Format.minutes(m)}."), "Budzik ${hm(s.alarmAt)}", if ((hour >= 21 || hour < 4) && m < 7 * 60) "Mniej niż 7 godzin snu" else "", (hour >= 21 || hour < 4) && m < 6 * 60) }
            "battery" -> { val low = s.bt.firstOrNull { it.level in 0..20 }; when { s.battery in 0..25 && !s.charging -> Line(id, "battery_alert", "Bateria telefonu ma ${s.battery}% — podłącz ładowarkę.", "Bateria ${s.battery}%", urgent = s.battery <= 15); low != null -> Line(id, "headphones", "${low.name}: bateria ${low.level}%.", "${low.name}: ${low.level}%"); else -> null } }
            "weekend" -> { val d = cal.get(Calendar.DAY_OF_WEEK); val n = if (d == Calendar.SATURDAY || d == Calendar.SUNDAY) 0 else 7 - d; Line(id, "weekend", if (n == 0) "Jest weekend. Odpocznij." else if (n == 1) "Jutro weekend." else "Do weekendu ${days(n)}.", if (n == 0) "Jest weekend" else "Do weekendu: ${days(n)}") }
            "moon" -> { val x = WeatherDetailRepo.moonPhase(now); val toFull = ((0.5 - x + 1) % 1.0 * 29.53).roundToInt() % 30; val toNew = ((1.0 - x) % 1.0 * 29.53).roundToInt() % 30; Line(id, "dark_mode", if (toFull == 0) "Dziś pełnia Księżyca." else if (toNew == 0) "Dziś nów Księżyca." else "Pełnia za ${days(toFull)}.", if (toFull == 0) "Dziś pełnia" else "Pełnia za ${days(toFull)}") }
            "rates" -> NewsRepository.rates(ctx).take(2).takeIf { it.isNotEmpty() }?.let { r -> Line(id, "payments", r.joinToString(", ") { it.text } + ".", r.joinToString(" · ") { it.text }) }
            "news" -> NewsRepository.widgetItems(ctx, false).firstOrNull()?.let { Line(id, "newspaper", it.text, it.text, it.source, go = "news") }
            else -> null
        }
    }
}
