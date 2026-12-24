package com.pixelwidget.data.transit

import com.pixelwidget.data.calendar.Holidays
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

/** Doba rozkładowa: zaczyna się o 12:00 − 12 h (GTFS), więc zgadza się także w dniu zmiany czasu. */
object ServiceDay {
    val TZ: TimeZone = TimeZone.getTimeZone("Europe/Warsaw")

    /** Dzień rozkładowy (rrrrmmdd) i sekundy od jego północy dla chwili [ms]. */
    fun at(ms: Long): Pair<Int, Int> {
        val (date, start) = dayStart(ms, 0)
        return date to ((ms - start) / 1000).toInt()
    }

    /** Chwila (ms) dla dnia rozkładowego [date] i sekund od jego „północy” (GTFS: 12:00 − 12 h). */
    fun msOf(date: Int, sec: Int): Long {
        val c = Calendar.getInstance(TZ).apply { clear(); set(date / 10000, date / 100 % 100 - 1, date % 100, 12, 0) }
        return c.timeInMillis - 12 * 3600_000L + sec * 1000L
    }

    /** Gdy paczka rozkładu nie obejmuje [date] — ten sam dzień tygodnia z paczki. */
    fun plannerDate(net: TransitNet, date: Int): Int {
        val all = net.allDates
        if (all.isEmpty() || java.util.Arrays.binarySearch(all, date) >= 0) return date
        return sameWeekday(date, all.toHashSet())
    }

    /** Data jako liczba rrrrmmdd (tak zapisuje ją GTFS). */
    fun ymd(c: Calendar): Int = c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
    fun ymd(ms: Long): Int = ymd(Calendar.getInstance(TZ).apply { timeInMillis = ms })

    /** Data i początek doby rozkładowej [back] dni przed chwilą [ms]. */
    fun dayStart(ms: Long, back: Int): Pair<Int, Long> {
        // „dzień rozkładowy” zaczyna się o 12:00 − 12 h (GTFS); to ten sam dzień kalendarzowy także po przestawieniu zegara
        val c = Calendar.getInstance(TZ).apply { timeInMillis = ms; add(Calendar.DAY_OF_MONTH, -back); set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        return ymd(c) to (c.timeInMillis - 12 * 3600_000L)
    }

    /**
     * Dzień z paczki najbardziej podobny do [date], gdy paczka go nie obejmuje: ten sam dzień tygodnia, a jeśli go nie ma
     * (krótkie paczki świąteczne ZTM mają czasem 2 dni) — dzień tego samego rodzaju: roboczy, sobota albo niedziela/święto.
     */
    internal fun sameWeekday(date: Int, days: Set<Int>): Int {
        fun ld(d: Int) = java.time.LocalDate.of(d / 10000, d / 100 % 100, d % 100)
        fun kind(x: java.time.LocalDate): Int = when {
            Holidays.forYear(x.year).any { it.free && it.doy == x.dayOfYear } || x.dayOfWeek.value == 7 -> 7
            x.dayOfWeek.value == 6 -> 6
            else -> 1
        }
        val c = ld(date); val k = kind(c)
        return days.map { it to ld(it) }.filter { kind(it.second) == k }
            .minWithOrNull(compareBy({ if (it.second.dayOfWeek == c.dayOfWeek) 0 else 1 }, { Math.abs(it.second.toEpochDay() - c.toEpochDay()) }))?.first ?: date
    }
}
