package com.pixelwidget.data.transit

import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/**
 * Komunikacja miejska ZTM Poznań — wspólne pojęcia (przystanek, kurs, odjazd) i ich zapis.
 * Rozkład (GTFS, pobierany na telefon): [TimetableDownload] → [GtfsImport] → [Timetable]; na żywo (GTFS-RT): [LiveData];
 * odjazdy: [Departures]. Dane: Zarząd Transportu Miejskiego w Poznaniu (otwarte dane).
 */
object Ztm {
    const val SOURCE = "ZTM Poznań (otwarte dane GTFS i GTFS-RT)"

    /** Przystanek (słupek) z rozkładu; [lines] i [dirs] — linie i kierunki, które się na nim zatrzymują. */
    class Stop(val id: String, val code: String, val name: String, val lat: Double, val lon: Double, val lines: String, val dirs: String)

    /** Wybrany przez użytkownika przystanek: nazwa, słupki (kierunki) i opcjonalnie tylko niektóre linie. */
    class Group(val name: String, val stopIds: List<String>, val lines: List<String> = emptyList()) {
        fun toJson(): JSONObject = JSONObject().put("name", name).put("stops", JSONArray(stopIds)).put("lines", JSONArray(lines))
        companion object {
            fun fromJson(o: JSONObject) = Group(o.optString("name"),
                o.optJSONArray("stops")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList(),
                o.optJSONArray("lines")?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList())
        }
    }

    /** Kurs przejeżdżający przez wybrane przystanki (pełna trasa: do śledzenia pojazdu). */
    class Trip(val id: String, val line: String, val type: Int, val color: Int, val head: String, val service: String, val stops: Array<String>, val times: IntArray, val seqs: IntArray)

    class Index(val built: Long, val feedEnd: Int, val stops: Map<String, Stop>, val trips: List<Trip>, val services: Map<String, Set<Int>>, val selected: Set<String>)

    /** Odjazd z przystanku. [live] = czas z danych na żywo; [delay] w sekundach (+ spóźniony). */
    class Departure(val trip: Trip, val stopId: String, val stopIdx: Int, val sched: Long, val time: Long, val delay: Int?, val live: Boolean, val vehicle: GtfsRt.Vehicle?, val canceled: Boolean)

    /** Kolejność linii: tramwaje (liczby < 100) przed autobusami, potem nocne. */
    val lineOrder = Comparator<String> { a, b ->
        val na = a.toIntOrNull(); val nb = b.toIntOrNull()
        when {
            na != null && nb != null -> na.compareTo(nb)
            na != null -> -1
            nb != null -> 1
            else -> a.compareTo(b)
        }
    }

    fun isTram(t: Trip) = t.type == 0 || t.type == 900

    /** Kolor linii: z rozkładu, a gdy go brak — tramwaj czerwony, autobus granatowy, nocny ciemny. */
    fun lineColor(t: Trip): Int = when {
        t.color != 0 && t.color != 0xFFFFFFFF.toInt() -> t.color
        isTram(t) -> 0xFFE0383E.toInt()
        t.line.startsWith("2") && t.line.length == 3 -> 0xFF2B2B4A.toInt()
        else -> 0xFF1F5FAF.toInt()
    }

    fun fmtWait(d: Departure, now: Long): String {
        val m = ((d.time - now) / 60_000L).toInt()
        return when {
            m <= 0 -> "teraz"
            m < 60 -> "$m min"
            else -> android.text.format.DateFormat.format("HH:mm", d.time).toString()
        }
    }

    fun fmtDelay(d: Departure): String? {
        val s = d.delay ?: return null
        val m = Math.round(s / 60f)
        return when {
            abs(s) < 45 -> null
            m > 0 -> "+$m"
            else -> "$m"
        }
    }
}
