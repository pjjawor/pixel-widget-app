package com.pixelwidget.domain

import android.content.Context
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.calendar.Holidays
import com.pixelwidget.data.settings.Arrangement
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.weather.Slot
import com.pixelwidget.data.weather.WeatherCodes
import java.util.Calendar
import kotlin.math.abs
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

    /** Wszystkie włączone informacje w ustawionej kolejności (pilne na widgecie idą na górę). */
    fun lines(ctx: Context, snap: Snapshot, widget: Boolean = false): List<Line> {
        val builder = TodayLines(ctx, snap, Config.load(ctx))
        val out = layout.visible(ctx).mapNotNull { id -> try { builder.line(id) } catch (_: Throwable) { null } }
        return if (widget) out.sortedBy { !it.urgent } else out
    }
}
