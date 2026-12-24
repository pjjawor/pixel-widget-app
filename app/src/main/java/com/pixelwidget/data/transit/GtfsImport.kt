package com.pixelwidget.data.transit

import android.content.Context
import com.pixelwidget.core.Http
import com.pixelwidget.widget.render.runs
import java.io.File
import java.util.Calendar

/**
 * Przetwarza pobraną paczkę GTFS na pliki, z których korzysta aplikacja ([Timetable]): spis przystanków, kursy wybranych
 * przystanków i sieć dla wyszukiwarki. Tabele czytane są po kolei, jeden raz (stop_times.txt ma ponad milion wierszy).
 */
internal class GtfsImport private constructor(private val ctx: Context, private val gtfs: GtfsFile, private val progress: (String) -> Unit) {
    private class Route(val short: String, val type: Int, val color: Int, val index: Int)
    private class Course(val route: Route, val service: String, val head: String)
    private class RawStop(val code: String, val name: String, val lat: Double, val lon: Double)

    private val network = NetBuilder()
    private val routes = HashMap<String, Route>()
    private val courses = HashMap<String, Course>(80_000)
    private val services = HashMap<String, MutableSet<Int>>()
    private val stops = LinkedHashMap<String, RawStop>()
    private var feedEnd = 0

    /** Wybrane przez użytkownika słupki i kursy, które przez nie przejeżdżają. */
    private val selected = MyStops.all(ctx).flatMap { it.stopIds }.toHashSet()
    private val kept = ArrayList<Ztm.Trip>()
    private val stopLines = HashMap<String, MutableSet<String>>()
    private val stopHeads = HashMap<String, MutableMap<String, Int>>()

    private fun run() {
        progress("Czytam linie i kursy…")
        readRoutes()
        readCourses()
        readCalendar()
        readStops()
        progress("Czytam rozkład przystanków (to chwilę trwa)…")
        readStopTimes()
        progress("Przygotowuję wyszukiwarkę połączeń…")
        try { Timetable.saveNetwork(ctx, network.build()) }
        catch (t: Throwable) { ZtmPrefs.of(ctx).edit().putString("netErr", Http.explain(t)).apply() }
        progress("Zapisuję…")
        Timetable.saveStops(ctx, stops.map { (id, s) ->
            Ztm.Stop(id, s.code, s.name, s.lat, s.lon, stopLines[id]?.sortedWith(Ztm.lineOrder)?.joinToString(", ") ?: "",
                stopHeads[id]?.entries?.sortedByDescending { it.value }?.take(3)?.joinToString(" / ") { it.key } ?: "")
        })
        val used = kept.map { it.service }.toHashSet()
        Timetable.saveIndex(ctx, feedEnd, selected, used.associateWith { services[it] ?: emptySet() }, kept)
        ZtmPrefs.of(ctx).edit().putLong("staticAt", System.currentTimeMillis()).putInt("feedEnd", feedEnd).remove("staticErr").apply()
    }

    private fun readRoutes() = gtfs.rows("routes.txt") { r ->
        val color = r["route_color"].takeIf { it.length == 6 }?.let { 0xFF000000.toInt() or (it.toIntOrNull(16) ?: 0) } ?: 0
        val short = r["route_short_name"].ifEmpty { r["route_id"] }
        val type = r.int("route_type") ?: 3
        routes[r["route_id"]] = Route(short, type, color, network.route(short, type, color))
    }

    private fun readCourses() = gtfs.rows("trips.txt") { r ->
        routes[r["route_id"]]?.let { courses[r["trip_id"]] = Course(it, r["service_id"], r["trip_headsign"]) }
    }

    /** Dni kursowania: zakres dat z dniami tygodnia + wyjątki (dodane i odwołane dni). */
    private fun readCalendar() {
        val names = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
        gtfs.rows("calendar.txt") { r ->
            val start = r.int("start_date") ?: return@rows
            val end = r.int("end_date") ?: return@rows
            feedEnd = maxOf(feedEnd, end)
            val runs = names.map { r[it] == "1" }
            val day = Calendar.getInstance(ServiceDay.TZ).apply { clear(); set(start / 10000, start / 100 % 100 - 1, start % 100, 12, 0) }
            val days = services.getOrPut(r["service_id"]) { HashSet() }
            repeat(400) {
                val d = ServiceDay.ymd(day)
                if (d > end) return@rows
                if (runs[day.get(Calendar.DAY_OF_WEEK) - 1]) days.add(d)
                day.add(Calendar.DAY_OF_MONTH, 1)
            }
        }
        gtfs.rows("calendar_dates.txt") { r ->
            val d = r.int("date") ?: return@rows
            feedEnd = maxOf(feedEnd, d)
            if (r["exception_type"] == "1") services.getOrPut(r["service_id"]) { HashSet() }.add(d) else services[r["service_id"]]?.remove(d)
        }
        for ((id, days) in services) if (days.isNotEmpty()) network.service(id, days.toIntArray())
    }

    private fun readStops() = gtfs.rows("stops.txt") { r ->
        val s = RawStop(r["stop_code"], r["stop_name"], r.double("stop_lat"), r.double("stop_lon"))
        stops[r["stop_id"]] = s
        network.stop(r["stop_id"], s.name, s.code, s.lat, s.lon)
    }

    /** Godziny na przystankach; w paczce ZTM wiersze jednego kursu leżą obok siebie, więc kurs kończy się, gdy zmienia się trip_id. */
    private fun readStopTimes() {
        val seen = HashSet<String>(100_000)
        val times = CourseTimes()
        var id = ""
        var course: Course? = null
        var inNetwork = false
        gtfs.rows("stop_times.txt") { r ->
            val stop = r["stop_id"]
            if (r["trip_id"] != id) {
                times.finish(id, course)
                id = r["trip_id"]
                course = courses[id]
                inNetwork = course != null && seen.add(id) && startInNetwork(id, course!!)
            }
            val seq = r.int("stop_sequence")
            if (inNetwork) {
                val departure = r.seconds("departure_time"); val arrival = r.seconds("arrival_time")
                val dep = if (departure >= 0) departure else arrival
                val index = network.stopIdx(stop)
                if (index >= 0 && dep >= 0) network.addStopTime(index, if (arrival >= 0) arrival else dep, dep, seq ?: 0)
            }
            course?.let { c ->
                stopLines.getOrPut(stop) { HashSet() }.add(c.route.short)
                if (c.head.isNotEmpty()) stopHeads.getOrPut(stop) { HashMap() }.merge(c.head, 1, Int::plus)
            }
            if (selected.isNotEmpty()) times.add(stop, r.seconds(if (r["departure_time"].isEmpty()) "arrival_time" else "departure_time"), seq)
        }
        times.finish(id, course)
    }

    private fun startInNetwork(id: String, c: Course): Boolean {
        val service = network.serviceIndex(c.service)
        if (service >= 0) network.beginTrip(id, c.route.index, service, c.head)
        return service >= 0
    }

    /** Zbiera przystanki jednego kursu i zachowuje go, jeśli przejeżdża przez wybrany przystanek. */
    private inner class CourseTimes {
        private val ids = ArrayList<String>()
        private val times = ArrayList<Int>()
        private val seqs = ArrayList<Int>()

        fun add(stop: String, time: Int, seq: Int?) { ids += stop; times += time; seqs += seq ?: seqs.size }

        fun finish(id: String, c: Course?) {
            if (c != null && ids.any { it in selected }) {
                val order = seqs.indices.sortedBy { seqs[it] }
                kept += Ztm.Trip(id, c.route.short, c.route.type, c.route.color, c.head, c.service,
                    Array(order.size) { ids[order[it]] }, IntArray(order.size) { times[order[it]] }, IntArray(order.size) { seqs[order[it]] })
            }
            ids.clear(); times.clear(); seqs.clear()
        }
    }

    companion object {
        /** Buduje wszystko od nowa z pobranej paczki; zwraca opis błędu albo null. */
        fun run(ctx: Context, progress: (String) -> Unit = {}): String? {
            val file: File = Timetable.zipFile(ctx)
            if (!file.exists()) return "brak pobranego rozkładu"
            return try {
                GtfsFile(file).use { GtfsImport(ctx, it, progress).run() }
                null
            } catch (t: Throwable) {
                Http.explain(t).also { ZtmPrefs.of(ctx).edit().putString("staticErr", it).apply() }
            }
        }
    }
}
