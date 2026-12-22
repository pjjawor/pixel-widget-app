package com.pixelwidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Komunikacja miejska ZTM Poznań: rozkład (GTFS, pobierany na telefon) + dane na żywo (GTFS-RT:
 * opóźnienia i pozycje pojazdów). Dane: Zarząd Transportu Miejskiego w Poznaniu (otwarte dane).
 */
object Ztm {
    const val GTFS_URL = "https://www.ztm.poznan.pl/pl/dla-deweloperow/getGTFSFile"
    /** strony, na których ZTM publikuje listę paczek z datami (adres bywa zmieniany) */
    val GTFS_LIST_URLS = listOf("https://www.ztm.poznan.pl/otwarte-dane/gtfsfiles/", "https://www.ztm.poznan.pl/pl/dla-deweloperow/index", "https://www.ztm.poznan.pl/pl/dla-deweloperow", "https://www.ztm.poznan.pl/otwarte-dane/")
    const val RT_TRIPS_URL = "https://www.ztm.poznan.pl/pl/dla-deweloperow/getGtfsRtFile?file=trip_updates.pb"
    const val RT_VEHICLES_URL = "https://www.ztm.poznan.pl/pl/dla-deweloperow/getGtfsRtFile?file=vehicle_positions.pb"
    const val SOURCE = "ZTM Poznań (otwarte dane GTFS i GTFS-RT)"
    private const val PREFS = "pixelwidget_ztm"
    private val TZ: TimeZone = TimeZone.getTimeZone("Europe/Warsaw")

    // ---------- model ----------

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

    // ---------- ustawienia ----------

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun dir(ctx: Context) = File(ctx.filesDir, "ztm").apply { mkdirs() }
    private fun zipFile(ctx: Context) = File(dir(ctx), "gtfs.zip")
    /** Paczka, która zacznie obowiązywać w przyszłości (ZTM publikuje je z wyprzedzeniem). */
    private fun nextZipFile(ctx: Context) = File(dir(ctx), "gtfs_next.zip")
    private fun stopsFile(ctx: Context) = File(dir(ctx), "stops.bin")
    private fun indexFile(ctx: Context) = File(dir(ctx), "index.bin")
    /** Cała sieć (wszystkie kursy) dla wyszukiwarki połączeń. */
    private fun netFile(ctx: Context) = File(dir(ctx), "net.bin")

    fun groups(ctx: Context): List<Group> = try {
        val a = JSONArray(p(ctx).getString("groups", "[]"))
        List(a.length()) { Group.fromJson(a.getJSONObject(it)) }
    } catch (_: Throwable) { emptyList() }

    fun saveGroups(ctx: Context, g: List<Group>) {
        p(ctx).edit().putString("groups", JSONArray().apply { g.forEach { put(it.toJson()) } }.toString()).apply()
    }

    fun hasStatic(ctx: Context) = stopsFile(ctx).exists()
    fun staticInfo(ctx: Context): String {
        val at = p(ctx).getLong("staticAt", 0L)
        return if (at == 0L) "rozkład nie pobrany" else "rozkład z " + android.text.format.DateFormat.format("d.MM HH:mm", at) +
            (p(ctx).getString("staticErr", null)?.let { " (ostatni błąd: $it)" } ?: "")
    }

    // ---------- HTTP ----------

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", NetFacts.UA)
        return c
    }

    fun getBytes(url: String): ByteArray {
        val c = open(url)
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    // ---------- rozkład (GTFS) ----------

    /** Pobiera paczkę GTFS (ok. 11 MB) i buduje spis przystanków oraz indeks wybranych przystanków. */
    /** Zakres dat w paczce (z calendar.txt i calendar_dates.txt). */
    private fun coverage(f: File): Pair<Int, Int> {
        var lo = Int.MAX_VALUE; var hi = 0
        ZipFile(f).use { z ->
            readCsv(z, "calendar.txt") { h, r ->
                col(h, r, "start_date").toIntOrNull()?.let { lo = minOf(lo, it) }
                col(h, r, "end_date").toIntOrNull()?.let { hi = maxOf(hi, it) }
            }
            readCsv(z, "calendar_dates.txt") { h, r ->
                if (col(h, r, "exception_type") == "1") col(h, r, "date").toIntOrNull()?.let { lo = minOf(lo, it); hi = maxOf(hi, it) }
            }
        }
        return (if (lo == Int.MAX_VALUE) 0 else lo) to hi
    }

    /** Czy obecny rozkład nie obejmuje dzisiejszego dnia (wtedy odjazdy byłyby puste — trzeba pobrać właściwy). */
    fun feedMissingToday(ctx: Context): Boolean {
        if (!zipFile(ctx).exists()) return groups(ctx).isNotEmpty()
        var from = p(ctx).getInt("feedFrom", 0)
        if (from == 0) {
            // paczka pobrana przez starszą wersję: policz raz jej zakres dat
            from = try { coverage(zipFile(ctx)).first } catch (_: Throwable) { -1 }
            p(ctx).edit().putInt("feedFrom", from).apply()
        }
        val to = p(ctx).getInt("feedEnd", 0)
        val today = ymd(System.currentTimeMillis())
        return (from > 0 && today < from) || (to > 0 && today > to)
    }

    fun downloadStatic(ctx: Context, progress: (String) -> Unit = {}): String? {
        return try {
            val today = ymd(System.currentTimeMillis())
            val cur = zipFile(ctx)
            // odłożona paczka właśnie zaczęła obowiązywać — przełącz bez pobierania
            val nz = nextZipFile(ctx)
            val nf = p(ctx).getInt("nextFrom", 0)
            if (nz.exists() && nf in 1..today) {
                progress("Przełączam na nowy rozkład ZTM…")
                cur.delete(); nz.renameTo(cur)
                p(ctx).edit().putInt("feedFrom", nf).putInt("nextFrom", 0).apply()
                val e = rebuild(ctx, progress)
                if (e == null) return null
            }
            progress("Pobieram rozkład ZTM…")
            val tmp = File(dir(ctx), "gtfs.tmp")
            val c = open(GTFS_URL)
            try {
                val code = c.responseCode
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                c.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it, 64 * 1024) } }
            } finally {
                c.disconnect()
            }
            ZipFile(tmp).close()   // sprawdzenie, czy to poprawny zip
            val (from, _) = coverage(tmp)
            // nowa paczka jeszcze nie obowiązuje, a obecna obejmuje dziś — zostaw obecną,
            // a nową odłóż i przełącz się na nią w dniu jej startu (bez ponownego pobierania)
            if (from > today && cur.exists() && !feedMissingToday(ctx)) {
                nz.delete(); tmp.renameTo(nz)
                p(ctx).edit().putInt("nextFrom", from).putLong("staticAt", System.currentTimeMillis()).remove("staticErr").apply()
                return null
            }
            // najnowsza paczka zaczyna się dopiero za kilka dni, a na dziś nic nie mamy: weź z archiwum ZTM paczkę na dziś
            if (from > today) {
                progress("Szukam rozkładu na dziś…")
                val old = try { downloadFor(ctx, today) } catch (_: Throwable) { null }
                if (old != null) {
                    nz.delete(); tmp.renameTo(nz)
                    old.renameTo(cur) || run { cur.delete(); old.renameTo(cur) }
                    p(ctx).edit().putInt("feedFrom", coverage(cur).first).putInt("nextFrom", from).putLong("staticAt", System.currentTimeMillis()).remove("staticErr").apply()
                    return rebuild(ctx, progress)
                }
            }
            tmp.renameTo(cur) || run { cur.delete(); tmp.renameTo(cur) }
            p(ctx).edit().putInt("feedFrom", from).putInt("nextFrom", 0).apply()
            val err = rebuild(ctx, progress)
            if (err == null && from > today) {
                val m = "rozkład ZTM obowiązuje dopiero od ${fmtYmd(from)} — dziś pokazuję rozkład z podobnego dnia"
                p(ctx).edit().putString("staticErr", m).apply()
            }
            err
        } catch (t: Throwable) {
            val m = t.message ?: t.javaClass.simpleName
            p(ctx).edit().putString("staticErr", m).apply()
            m
        }
    }

    /** Nazwy paczek z listy plików ZTM („20261215_20261222.zip”), które obejmują [day]; od najnowszej. */
    internal fun feedsFor(html: String, day: Int): List<String> = Regex("(20\\d{6})_(20\\d{6})\\.zip").findAll(html)
        .filter { val (a, b) = it.destructured; day in a.toInt()..b.toInt() }.map { it.value }.distinct().sortedDescending().toList()

    /** Paczka z archiwum ZTM obejmująca [day] albo null. */
    private fun downloadFor(ctx: Context, day: Int): File? {
        val names = GTFS_LIST_URLS.firstNotNullOfOrNull { u -> try { feedsFor(String(getBytes(u), Charsets.UTF_8), day).ifEmpty { null } } catch (_: Throwable) { null } } ?: return null
        for (name in names.take(2)) {
            val f = File(dir(ctx), "gtfs_day.tmp")
            val c = open("$GTFS_URL/?file=$name")
            try {
                if (c.responseCode !in 200..299) continue
                c.inputStream.use { i -> f.outputStream().use { i.copyTo(it, 64 * 1024) } }
            } finally { c.disconnect() }
            val (a, b) = try { coverage(f) } catch (_: Throwable) { continue }
            if (day in a..b) return f
        }
        return null
    }

    /** Czy pora odświeżyć rozkład (paczka ZTM obejmuje ok. 2 tygodnie i jest wydawana co kilka dni). */
    fun staticDue(ctx: Context): Boolean {
        if (groups(ctx).isEmpty() && !p(ctx).getBoolean("planner", false)) return false
        val at = p(ctx).getLong("staticAt", 0L)
        val end = p(ctx).getInt("feedEnd", 0)
        val today = ymd(System.currentTimeMillis())
        val next = p(ctx).getInt("nextFrom", 0)
        return at == 0L || System.currentTimeMillis() - at > 4 * 86400_000L || (end in 1..today + 1) ||
            (next in 1..today) || feedMissingToday(ctx)
    }

    private fun fmtYmd(d: Int) = "%d.%02d".format(d % 100, d / 100 % 100)

    private fun csv(line: String): List<String> {
        if (line.indexOf('"') < 0) return line.split(',')
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var q = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                q && ch == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out += sb.toString(); sb.setLength(0) }
                else -> sb.append(ch)
            }
            i++
        }
        out += sb.toString()
        return out
    }

    private inline fun readCsv(z: ZipFile, name: String, f: (Map<String, Int>, List<String>) -> Unit) {
        val e = z.getEntry(name) ?: return
        BufferedReader(InputStreamReader(z.getInputStream(e), Charsets.UTF_8), 1 shl 16).use { br ->
            val header = csv(br.readLine()?.removePrefix("﻿") ?: return).mapIndexed { i, s -> s.trim() to i }.toMap()
            while (true) {
                val l = br.readLine() ?: break
                if (l.isEmpty()) continue
                f(header, csv(l))
            }
        }
    }

    private fun secs(s: String): Int {
        val a = s.trim().split(':')
        if (a.size < 2) return -1
        return (a[0].toIntOrNull() ?: return -1) * 3600 + (a[1].toIntOrNull() ?: 0) * 60 + (a.getOrNull(2)?.toIntOrNull() ?: 0)
    }

    private fun col(h: Map<String, Int>, r: List<String>, k: String): String = h[k]?.let { r.getOrNull(it) } ?: ""

    /** Buduje spis przystanków (z liniami i kierunkami) i indeks kursów dla wybranych przystanków. */
    fun rebuild(ctx: Context, progress: (String) -> Unit = {}): String? {
        val zf = zipFile(ctx)
        if (!zf.exists()) return "brak pobranego rozkładu"
        return try {
            ZipFile(zf).use { z ->
                progress("Czytam linie i kursy…")
                // linie
                val nb = NetBuilder()
                class Route(val short: String, val type: Int, val color: Int, val idx: Int)
                val routes = HashMap<String, Route>()
                readCsv(z, "routes.txt") { h, r ->
                    val col = col(h, r, "route_color").let { c -> if (c.length == 6) (0xFF000000.toInt() or (c.toIntOrNull(16) ?: 0)) else 0 }
                    val short = col(h, r, "route_short_name").ifEmpty { col(h, r, "route_id") }
                    val type = col(h, r, "route_type").toIntOrNull() ?: 3
                    routes[col(h, r, "route_id")] = Route(short, type, col, nb.route(short, type, col))
                }
                // kursy
                class T(val route: Route, val service: String, val head: String)
                val trips = HashMap<String, T>(80_000)
                readCsv(z, "trips.txt") { h, r ->
                    val route = routes[col(h, r, "route_id")] ?: return@readCsv
                    trips[col(h, r, "trip_id")] = T(route, col(h, r, "service_id"), col(h, r, "trip_headsign"))
                }
                // kalendarz
                val services = HashMap<String, MutableSet<Int>>()
                var feedEnd = 0
                readCsv(z, "calendar.txt") { h, r ->
                    val sid = col(h, r, "service_id")
                    val start = col(h, r, "start_date").toIntOrNull() ?: return@readCsv
                    val end = col(h, r, "end_date").toIntOrNull() ?: return@readCsv
                    feedEnd = maxOf(feedEnd, end)
                    val days = arrayOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday").map { col(h, r, it) == "1" }
                    val cal = Calendar.getInstance(TZ).apply { clear(); set(start / 10000, start / 100 % 100 - 1, start % 100, 12, 0) }
                    var guard = 0
                    while (guard++ < 400) {
                        val d = cal.get(Calendar.YEAR) * 10000 + (cal.get(Calendar.MONTH) + 1) * 100 + cal.get(Calendar.DAY_OF_MONTH)
                        if (d > end) break
                        if (days[cal.get(Calendar.DAY_OF_WEEK) - 1]) services.getOrPut(sid) { HashSet() }.add(d)
                        cal.add(Calendar.DAY_OF_MONTH, 1)
                    }
                }
                readCsv(z, "calendar_dates.txt") { h, r ->
                    val sid = col(h, r, "service_id")
                    val d = col(h, r, "date").toIntOrNull() ?: return@readCsv
                    feedEnd = maxOf(feedEnd, d)
                    if (col(h, r, "exception_type") == "1") services.getOrPut(sid) { HashSet() }.add(d) else services[sid]?.remove(d)
                }
                // przystanki
                class S(val code: String, val name: String, val lat: Double, val lon: Double)
                val stops = LinkedHashMap<String, S>()
                readCsv(z, "stops.txt") { h, r ->
                    stops[col(h, r, "stop_id")] = S(col(h, r, "stop_code"), col(h, r, "stop_name"), col(h, r, "stop_lat").toDoubleOrNull() ?: 0.0, col(h, r, "stop_lon").toDoubleOrNull() ?: 0.0)
                }
                for ((id, st) in stops) nb.stop(id, st.name, st.code, st.lat, st.lon)
                for ((sid, ds) in services) nb.service(sid, ds.toIntArray())
                val netDone = HashSet<String>(100_000)
                var netTrip = false
                progress("Czytam rozkład przystanków (to chwilę trwa)…")
                val selected = groups(ctx).flatMap { it.stopIds }.toHashSet()
                val stopLines = HashMap<String, MutableSet<String>>()
                val stopDirs = HashMap<String, MutableMap<String, Int>>()
                val keep = ArrayList<Trip>()
                var curTrip = ""
                val bufStops = ArrayList<String>(); val bufTimes = ArrayList<Int>(); val bufSeq = ArrayList<Int>()
                var hit = false
                fun flush() {
                    if (curTrip.isNotEmpty() && hit) {
                        val t = trips[curTrip]
                        if (t != null) {
                            // posortowane po kolejności przystanków
                            val order = bufSeq.indices.sortedBy { bufSeq[it] }
                            keep += Trip(curTrip, t.route.short, t.route.type, t.route.color, t.head, t.service,
                                Array(order.size) { bufStops[order[it]] }, IntArray(order.size) { bufTimes[order[it]] }, IntArray(order.size) { bufSeq[order[it]] })
                        }
                    }
                    bufStops.clear(); bufTimes.clear(); bufSeq.clear(); hit = false
                }
                readCsv(z, "stop_times.txt") { h, r ->
                    val tid = col(h, r, "trip_id")
                    val sid = col(h, r, "stop_id")
                    val t = trips[tid]
                    if (tid != curTrip) {
                        flush(); curTrip = tid
                        // sieć dla wyszukiwarki: kurs zaczyna się, gdy zmienia się trip_id (GTFS ZTM jest pogrupowany po kursach)
                        netTrip = false
                        if (t != null && netDone.add(tid)) {
                            val svc = nb.serviceIndex(t.service)
                            if (svc >= 0) { nb.beginTrip(tid, t.route.idx, svc, t.head); netTrip = true }
                        }
                    }
                    if (netTrip) {
                        val si = nb.stopIdx(sid)
                        if (si >= 0) {
                            val dep = secs(col(h, r, "departure_time")); val arr = secs(col(h, r, "arrival_time"))
                            val d = if (dep >= 0) dep else arr; val a = if (arr >= 0) arr else d
                            if (d >= 0) nb.addStopTime(si, a, d, col(h, r, "stop_sequence").toIntOrNull() ?: 0)
                        }
                    }
                    if (t != null) {
                        stopLines.getOrPut(sid) { HashSet() }.add(t.route.short)
                        if (t.head.isNotEmpty()) stopDirs.getOrPut(sid) { HashMap() }.merge(t.head, 1, Int::plus)
                    }
                    if (selected.isNotEmpty()) {
                        bufStops += sid
                        bufTimes += secs(col(h, r, "departure_time").ifEmpty { col(h, r, "arrival_time") })
                        bufSeq += col(h, r, "stop_sequence").toIntOrNull() ?: bufSeq.size
                        if (sid in selected) hit = true
                    }
                }
                flush()
                progress("Przygotowuję wyszukiwarkę połączeń…")
                try {
                    val net = nb.build()
                    val tmp = File(dir(ctx), "net.tmp")
                    tmp.outputStream().use { NetBuilder.write(net, it) }
                    netFile(ctx).delete(); tmp.renameTo(netFile(ctx))
                    cachedNet = null
                } catch (t: Throwable) {
                    p(ctx).edit().putString("netErr", t.message ?: t.javaClass.simpleName).apply()
                }
                progress("Zapisuję…")
                // spis przystanków
                DataOutputStream(stopsFile(ctx).outputStream().buffered()).use { o ->
                    o.writeInt(stops.size)
                    for ((id, s) in stops) {
                        o.writeUTF(id); o.writeUTF(s.code); o.writeUTF(s.name); o.writeDouble(s.lat); o.writeDouble(s.lon)
                        o.writeUTF(stopLines[id]?.sortedWith(lineOrder)?.joinToString(", ") ?: "")
                        o.writeUTF(stopDirs[id]?.entries?.sortedByDescending { it.value }?.take(3)?.joinToString(" / ") { it.key } ?: "")
                    }
                }
                // indeks wybranych
                DataOutputStream(indexFile(ctx).outputStream().buffered()).use { o ->
                    o.writeInt(feedEnd)
                    o.writeInt(selected.size); selected.forEach { o.writeUTF(it) }
                    val usedSvc = keep.map { it.service }.toHashSet()
                    o.writeInt(usedSvc.size)
                    for (sv in usedSvc) { val ds = services[sv] ?: emptySet<Int>(); o.writeUTF(sv); o.writeInt(ds.size); ds.forEach { o.writeInt(it) } }
                    o.writeInt(keep.size)
                    for (t in keep) {
                        o.writeUTF(t.id); o.writeUTF(t.line); o.writeInt(t.type); o.writeInt(t.color); o.writeUTF(t.head); o.writeUTF(t.service)
                        o.writeInt(t.stops.size)
                        for (i in t.stops.indices) { o.writeUTF(t.stops[i]); o.writeInt(t.times[i]); o.writeInt(t.seqs[i]) }
                    }
                }
                p(ctx).edit().putLong("staticAt", System.currentTimeMillis()).putInt("feedEnd", feedEnd).remove("staticErr").apply()
                cachedStops = null
                cachedIndex = null
                null
            }
        } catch (t: Throwable) {
            val m = t.message ?: t.javaClass.simpleName
            p(ctx).edit().putString("staticErr", m).apply()
            m
        }
    }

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

    @Volatile private var cachedStops: Map<String, Stop>? = null
    @Volatile private var cachedNet: TransitNet? = null

    fun hasNet(ctx: Context) = netFile(ctx).exists()
    /** Sieć, jeśli już wczytana (bez czytania pliku — bezpieczne w wątku UI). */
    fun netCached(): TransitNet? = cachedNet
    /** Tylko testy: sieć zbudowana w pamięci. */
    fun setNetForTest(net: TransitNet?) { cachedNet = net }

    /** Sieć do wyszukiwania połączeń (wczytywana raz, ok. 5 MB). Wywoływać poza wątkiem UI. */
    fun net(ctx: Context): TransitNet? {
        cachedNet?.let { return it }
        val f = netFile(ctx)
        if (!f.exists()) return null
        return try { NetBuilder.read(f.readBytes()).also { cachedNet = it } } catch (_: Throwable) { null }
    }

    /** Widget Odjazdy: najpierw najbliższy przystanek (z ostatniej dokładnej pozycji). */
    fun widgetNearby(ctx: Context) = p(ctx).getBoolean("wNearby", true)
    fun setWidgetNearby(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("wNearby", on).apply(); if (on) markPlanner(ctx) }

    /** Wyszukiwarka używana — rozkład ma się odświeżać także bez wybranych przystanków. */
    fun markPlanner(ctx: Context) { if (!p(ctx).getBoolean("planner", false)) p(ctx).edit().putBoolean("planner", true).apply() }

    /** Dzień rozkładowy (rrrrmmdd) i sekundy od jego północy dla chwili [ms]. */
    fun dayAndSec(ms: Long): Pair<Int, Int> {
        val c = Calendar.getInstance(TZ).apply { timeInMillis = ms }
        val d = c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
        val (_, start) = dayStart(ms, 0)
        return d to ((ms - start) / 1000).toInt()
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

    /** Przewidywany czas (ms) i opóźnienie (s) na pozycji [pos] kursu sieci — z danych na żywo, gdy są. */
    fun livePrediction(net: TransitNet, trip: Int, pos: Int, schedMs: Long): Pair<Long, Int?> {
        val u = rt?.trips?.get(net.tripId[trip]) ?: return schedMs to null
        val pat = patOfTrip(net, trip)
        val len = net.patLen(pat)
        val stops = Array(len) { net.stopId[net.patStop(pat, it)] }
        val times = IntArray(len) { net.depAt(trip, it) }
        val seqs = IntArray(len) { net.patSeq[net.patStopOff[pat] + it] }
        val t = Trip(net.tripId[trip], net.routeShort[net.patRoute[pat]], net.routeType[net.patRoute[pat]], 0, net.patHead[pat], "", stops, times, seqs)
        val start = schedMs - times[pos] * 1000L
        return predict(t, pos, start, u)
    }

    fun liveVehicle(net: TransitNet, trip: Int): GtfsRt.Vehicle? = veh?.vehicles?.get(net.tripId[trip])
    fun liveCanceled(net: TransitNet, trip: Int): Boolean = rt?.trips?.get(net.tripId[trip])?.canceled == true

    /** Wzorzec, do którego należy kurs (kursy są ułożone wzorcami po kolei). */
    fun patOfTrip(net: TransitNet, trip: Int): Int {
        var lo = 0; var hi = net.patCount - 1
        while (lo < hi) { val m = (lo + hi + 1) ushr 1; if (net.patTripOff[m] <= trip) lo = m else hi = m - 1 }
        return lo
    }

    /** Dane na żywo bez wymogu wybranych przystanków (dla wyszukiwarki). */
    fun refreshLive(ctx: Context, maxAge: Long = 30_000L): String? {
        if (rtAt != 0L && System.currentTimeMillis() - rtAt < maxAge && vehAt != 0L) return null
        return fetchRt(ctx.applicationContext, true)
    }
    @Volatile private var cachedIndex: Index? = null

    fun stops(ctx: Context): Map<String, Stop> {
        cachedStops?.let { return it }
        val f = stopsFile(ctx)
        if (!f.exists()) return emptyMap()
        return try {
            DataInputStream(f.inputStream().buffered()).use { i ->
                val n = i.readInt()
                val m = LinkedHashMap<String, Stop>(n * 2)
                repeat(n) {
                    val s = Stop(i.readUTF(), i.readUTF(), i.readUTF(), i.readDouble(), i.readDouble(), i.readUTF(), i.readUTF())
                    m[s.id] = s
                }
                m
            }.also { cachedStops = it }
        } catch (_: Throwable) { emptyMap() }
    }

    fun index(ctx: Context): Index? {
        cachedIndex?.let { return it }
        val f = indexFile(ctx)
        if (!f.exists()) return null
        return try {
            DataInputStream(f.inputStream().buffered()).use { i ->
                val feedEnd = i.readInt()
                val sel = HashSet<String>(); repeat(i.readInt()) { sel += i.readUTF() }
                val svc = HashMap<String, Set<Int>>()
                repeat(i.readInt()) { val id = i.readUTF(); val n = i.readInt(); svc[id] = HashSet<Int>().apply { repeat(n) { add(i.readInt()) } } }
                val trips = ArrayList<Trip>()
                repeat(i.readInt()) {
                    val id = i.readUTF(); val line = i.readUTF(); val type = i.readInt(); val color = i.readInt(); val head = i.readUTF(); val sv = i.readUTF()
                    val n = i.readInt()
                    val st = arrayOfNulls<String>(n); val tm = IntArray(n); val sq = IntArray(n)
                    for (k in 0 until n) { st[k] = i.readUTF(); tm[k] = i.readInt(); sq[k] = i.readInt() }
                    @Suppress("UNCHECKED_CAST")
                    trips += Trip(id, line, type, color, head, sv, st as Array<String>, tm, sq)
                }
                Index(p(ctx).getLong("staticAt", 0L), feedEnd, stops(ctx), trips, svc, sel)
            }.also { cachedIndex = it }
        } catch (_: Throwable) { null }
    }

    /** Wyszukiwanie przystanków po nazwie: nazwa → słupki. */
    fun search(ctx: Context, q: String): List<Pair<String, List<Stop>>> {
        val n = norm(q)
        if (n.length < 2) return emptyList()
        return stops(ctx).values.filter { norm(it.name).contains(n) && it.lines.isNotEmpty() }
            .groupBy { it.name }.entries
            .sortedWith(compareBy({ !norm(it.key).startsWith(n) }, { it.key }))
            .take(40).map { it.key to it.value.sortedBy { s -> s.code } }
    }

    /** Najbliższe przystanki (nazwa → słupki) względem punktu. */
    fun nearby(ctx: Context, lat: Double, lon: Double): List<Pair<String, List<Stop>>> =
        stops(ctx).values.filter { it.lines.isNotEmpty() }.sortedBy { dist(lat, lon, it.lat, it.lon) }.take(40)
            .groupBy { it.name }.entries.take(10).map { it.key to it.value }

    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace('ł', 'l')

    fun dist(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return r * 2 * atan2(sqrt(a), sqrt(1 - a))
    }

    // ---------- dane na żywo ----------

    @Volatile private var rt: GtfsRt.Feed? = null
    @Volatile private var rtAt = 0L
    @Volatile private var veh: GtfsRt.Feed? = null
    @Volatile private var vehAt = 0L
    @Volatile private var fetching = false

    fun rtAge(): Long = if (rtAt == 0L) -1L else System.currentTimeMillis() - rtAt

    /** Chwila ostatniego pobrania danych na żywo (zmienia się przy każdym odświeżeniu). */
    fun rtStamp(): Long = rtAt

    /** Pobiera opóźnienia (i opcjonalnie pozycje pojazdów). Wywoływać poza wątkiem UI. */
    fun fetchRt(ctx: Context, vehicles: Boolean = false): String? {
        return try {
            // opóźnienia i pozycje pojazdów pobieramy równocześnie (dwa osobne pliki ZTM)
            var vErr: Throwable? = null
            var vFeed: GtfsRt.Feed? = null
            val vt = if (vehicles) Thread { try { vFeed = GtfsRt.parse(getBytes(RT_VEHICLES_URL)) } catch (t: Throwable) { vErr = t } }.apply { start() } else null
            val f = GtfsRt.parse(getBytes(RT_TRIPS_URL))
            vt?.join(35_000L)
            vFeed?.let { veh = it; vehAt = System.currentTimeMillis() }
            rt = f; rtAt = System.currentTimeMillis()
            if (vehicles && vFeed == null) vErr?.let { throw it }
            p(ctx).edit().putLong("rtAt", rtAt).remove("rtErr").apply()
            null
        } catch (t: Throwable) {
            val m = t.message ?: t.javaClass.simpleName
            p(ctx).edit().putString("rtErr", m).apply()
            m
        }
    }

    fun rtError(ctx: Context): String? = p(ctx).getString("rtErr", null)

    /** Odświeża dane na żywo w tle, jeśli są starsze niż [maxAge] (dla widgetów co minutę, przy włączonym ekranie). */
    fun refreshAsync(ctx: Context, maxAge: Long = 50_000L, vehicles: Boolean = true, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        if (fetching || (groups(app).isEmpty() && !(widgetNearby(app) && hasNet(app)))) return
        if (rtAt != 0L && System.currentTimeMillis() - rtAt < maxAge) return
        fetching = true
        Thread {
            try { fetchRt(app, vehicles) } finally { fetching = false }
            done()
        }.start()
    }

    fun vehicle(tripId: String): GtfsRt.Vehicle? = veh?.vehicles?.get(tripId)

    /** Opóźnienie kursu w sekundach z danych na żywo (null = brak danych). */
    fun tripDelay(tripId: String): Int? = rt?.trips?.get(tripId)?.let { u -> u.delay ?: u.stops.firstOrNull()?.let { it.arrDelay ?: it.depDelay } }

    /** Wszystkie pojazdy z ostatniego pobrania. */
    fun vehicles(): Collection<GtfsRt.Vehicle> = veh?.vehicles?.values ?: emptyList()
    fun vehAge(): Long = if (vehAt == 0L) -1L else System.currentTimeMillis() - vehAt

    /** Same pozycje pojazdów (mapa). Poza wątkiem UI. */
    fun fetchVehicles(): String? = try {
        veh = GtfsRt.parse(getBytes(RT_VEHICLES_URL)); vehAt = System.currentTimeMillis(); null
    } catch (t: Throwable) { t.message ?: t.javaClass.simpleName }

    /** Do diagnostyki: (kursów w danych na żywo, pojazdów, kursów z indeksu, które mają dane na żywo). */
    fun rtStats(ctx: Context): Triple<Int, Int, Int> {
        val f = rt
        val idx = index(ctx)
        return Triple(f?.trips?.size ?: 0, veh?.vehicles?.size ?: 0, idx?.trips?.count { f?.trips?.containsKey(it.id) == true } ?: 0)
    }

    /** Do diagnostyki: co wiemy o kursie (rozkład wokół przystanku, aktualizacje na żywo, pojazd). */
    fun debugTrip(ctx: Context, d: Departure): String {
        val t = d.trip
        val sb = StringBuilder()
        val from = maxOf(0, d.stopIdx - 2); val to = minOf(t.stops.size - 1, d.stopIdx + 1)
        sb.append("rozkład[").append((from..to).joinToString(" ") { "${t.seqs[it]}:${t.stops[it]}@${t.times[it] / 3600}:${"%02d".format(t.times[it] / 60 % 60)}" }).append("] ")
        sb.append("sched=").append(android.text.format.DateFormat.format("HH:mm", d.sched)).append(" ")
        val u = rt?.trips?.get(t.id)
        if (u != null) sb.append("rt[delay=${u.delay} ").append(u.stops.joinToString(" ") { "${it.seq}:${it.stopId} aD=${it.arrDelay} aT=${it.arrTime?.let { x -> android.text.format.DateFormat.format("HH:mm:ss", x * 1000) }} dD=${it.depDelay} dT=${it.depTime?.let { x -> android.text.format.DateFormat.format("HH:mm:ss", x * 1000) }}" }).append("] ")
        val v = veh?.vehicles?.get(t.id)
        if (v != null) sb.append("veh[seq=${v.stopSeq} stop=${v.stopId} st=${v.status} ts=${android.text.format.DateFormat.format("HH:mm:ss", v.ts * 1000)}]")
        return sb.toString()
    }

    /** Do diagnostyki: przykładowe identyfikatory kursów (rozkład vs dane na żywo). */
    fun sampleIds(ctx: Context): Pair<List<String>, List<String>> = (index(ctx)?.trips?.take(3)?.map { it.id } ?: emptyList()) to (rt?.trips?.keys?.take(3)?.toList() ?: emptyList())
    fun vehiclesAge(): Long = if (vehAt == 0L) -1L else System.currentTimeMillis() - vehAt

    // ---------- odjazdy ----------

    fun ymd(ms: Long): Int {
        val c = Calendar.getInstance(TZ).apply { timeInMillis = ms }
        return c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
    }

    private fun dayStart(ms: Long, back: Int): Pair<Int, Long> {
        // „dzień rozkładowy” zaczyna się o 12:00 − 12 h (GTFS); to ten sam dzień kalendarzowy także po przestawieniu zegara
        val c = Calendar.getInstance(TZ).apply { timeInMillis = ms; add(Calendar.DAY_OF_MONTH, -back); set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val d = c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
        return d to (c.timeInMillis - 12 * 3600_000L)
    }

    /** Przewidywany czas na przystanku [idx] kursu na podstawie danych na żywo. */
    private fun predict(t: Trip, idx: Int, start: Long, u: GtfsRt.TripUpd?): Pair<Long, Int?> {
        val sched = start + t.times[idx] * 1000L
        if (u == null) return sched to null
        val r = predictRaw(t, idx, start, sched, u)
        val d = r.second ?: return r
        // pojazd, który jeszcze nie ruszył z pętli, nie odjedzie przed czasem (ZTM podaje wtedy „przyspieszenie” postoju);
        // w trasie dopuszczamy najwyżej 3 min przed rozkładem
        val first = u.stops.firstOrNull()
        val notStarted = first != null && first.seq <= t.seqs[0]
        val clamped = if (notStarted && d < 0) 0 else maxOf(d, -180)
        return sched + clamped * 1000L to clamped
    }

    private fun predictRaw(t: Trip, idx: Int, start: Long, sched: Long, u: GtfsRt.TripUpd): Pair<Long, Int?> {
        val seq = t.seqs[idx]
        val stop = t.stops[idx]
        val exact = u.stops.firstOrNull { it.seq == seq || (it.seq < 0 && it.stopId == stop) }
        if (exact != null) {
            exact.depTime?.let { return it * 1000 to ((it * 1000 - sched) / 1000).toInt() }
            exact.arrTime?.let { return it * 1000 to ((it * 1000 - sched) / 1000).toInt() }
            (exact.depDelay ?: exact.arrDelay)?.let { return sched + it * 1000L to it }
        }
        // opóźnienie z ostatniego znanego przystanku przed naszym (przenosi się dalej)
        fun delayOf(s: GtfsRt.StopUpd): Int? {
            (s.depDelay ?: s.arrDelay)?.let { return it }
            val abs = s.depTime ?: s.arrTime ?: return null
            val bi = t.seqs.indexOf(s.seq)
            return if (bi >= 0) ((abs * 1000 - (start + t.times[bi] * 1000L)) / 1000).toInt() else null
        }
        val before = u.stops.lastOrNull { it.seq in 0 until seq }
        val d = before?.let { delayOf(it) } ?: u.delay ?: u.stops.firstOrNull()?.let { delayOf(it) }
        return if (d != null) sched + d * 1000L to d else sched to null
    }

    /** Najbliższe odjazdy z grupy przystanków (z uwzględnieniem opóźnień na żywo). */
    fun departures(ctx: Context, g: Group, now: Long, limit: Int = 8, horizonMin: Int = 120): List<Departure> {
        val idx = index(ctx) ?: return emptyList()
        val stopSet = g.stopIds.toHashSet()
        val feed = rt
        val vf = veh
        val out = ArrayList<Departure>()
        val allDays = idx.services.values.flatten().toHashSet()
        for (back in 0..1) {
            val (realDate, start) = dayStart(now, back)
            val date = if (realDate in allDays || allDays.isEmpty()) realDate else sameWeekday(realDate, allDays)
            for (t in idx.trips) {
                if (g.lines.isNotEmpty() && t.line !in g.lines) continue
                val days = idx.services[t.service] ?: continue
                if (date !in days) continue
                for (i in 0 until t.stops.size - 1) {   // z ostatniego przystanku nie ma odjazdu
                    if (t.stops[i] !in stopSet) continue
                    val sched = start + t.times[i] * 1000L
                    if (sched < now - 30 * 60_000L || sched > now + horizonMin * 60_000L) continue
                    val u = feed?.trips?.get(t.id)
                    val v = vf?.vehicles?.get(t.id)
                    // pojazd już minął ten przystanek (jedzie do dalszego) — tego odjazdu nie pokazujemy
                    if (v != null && v.stopSeq >= 0 && v.stopSeq > t.seqs[i]) continue
                    if (v == null && u != null && u.stops.isNotEmpty() && u.stops.first().seq > t.seqs[i]) continue
                    val (time, delay) = predict(t, i, start, u)
                    if (time < now - 45_000L) continue
                    out += Departure(t, t.stops[i], i, sched, time, delay, u != null && delay != null, v, u?.canceled == true)
                }
            }
        }
        return out.sortedBy { it.time }.distinctBy { it.trip.id + it.stopIdx }.take(limit)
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

    /** Ile przystanków i metrów dzieli pojazd od przystanku odjazdu. */
    fun approach(ctx: Context, d: Departure): Pair<Int, Double>? {
        val v = d.vehicle ?: return null
        val st = stops(ctx)
        val vi = d.trip.seqs.indexOfFirst { it >= v.stopSeq }.let { if (it < 0) d.trip.stops.indexOf(v.stopId) else it }
        if (vi < 0) return null
        val n = d.stopIdx - vi
        if (n < 0) return null
        var m = 0.0
        var lat = v.lat; var lon = v.lon
        for (k in vi..d.stopIdx) {
            val s = st[d.trip.stops[k]] ?: continue
            m += dist(lat, lon, s.lat, s.lon)
            lat = s.lat; lon = s.lon
        }
        return n to m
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
