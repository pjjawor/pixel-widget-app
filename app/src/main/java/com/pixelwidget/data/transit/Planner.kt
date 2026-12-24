package com.pixelwidget.data.transit

import android.content.Context

/** Wyszukiwarka połączeń: opcje użytkownika → zapytanie RAPTOR → wyniki z czasami (ms) i danymi na żywo. */
object Planner {
    /** Profil: 0 = najszybsze, 1 = optymalne, 2 = mało przesiadek. */
    class Opts(
        var trams: Boolean = true,
        var buses: Boolean = true,
        var maxTransfers: Int = 2,
        var profile: Int = 1,
        var maxWalkM: Int = 700,
        var arriveBy: Boolean = false,
        var timeMs: Long = 0L,       // 0 = teraz
        /** Tempo marszu (km/h). Średnie tempo w mieście z przejściami i światłami to ok. 4,3 km/h. */
        var paceKmh: Double = 4.3,
        /** Ile minut potrzebujesz na wyjście (ubranie się, schody, winda). */
        var exitMin: Int = 3,
        /** Pod połączeniem: „Wyjdź o …”. */
        var showLeave: Boolean = true,
        /** W wierszu połączenia: czas czekania na przesiadkę. */
        var showWait: Boolean = false,
    ) {
        fun timeOrNow() = if (timeMs <= 0L) System.currentTimeMillis() else timeMs
        val minTransferSec get() = intArrayOf(60, 120, 240)[profile]
        /** m/s — tempo użytkownika; profil „najszybsze” zakłada odrobinę żwawszy krok. */
        val walkSpeed get() = paceKmh / 3.6 * doubleArrayOf(1.05, 1.0, 0.95)[profile]
        val transferPenaltySec get() = intArrayOf(0, 240, 720)[profile]
        val profileName get() = arrayOf("Najszybsze", "Optymalne", "Mało przesiadek")[profile]
    }

    private const val PREFS = "pixelwidget_planner"

    fun loadOpts(ctx: Context): Opts {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Opts(p.getBoolean("trams", true), p.getBoolean("buses", true), p.getInt("maxTr", 2), p.getInt("profile", 1), p.getInt("walk", 700),
            paceKmh = p.getFloat("pace", 4.3f).toDouble(), exitMin = p.getInt("exit", 3), showLeave = p.getBoolean("leave", true), showWait = p.getBoolean("wait", false))
    }

    fun saveOpts(ctx: Context, o: Opts) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("trams", o.trams).putBoolean("buses", o.buses).putInt("maxTr", o.maxTransfers)
            .putInt("profile", o.profile).putInt("walk", o.maxWalkM)
            .putFloat("pace", o.paceKmh.toFloat()).putInt("exit", o.exitMin).putBoolean("leave", o.showLeave).putBoolean("wait", o.showWait).apply()
    }

    class Result(val journeys: List<Journey>, val net: TransitNet?, val date: Int, val fromName: String, val error: String?, val substituted: Boolean = false) {
        fun ms(sec: Int) = ServiceDay.msOf(date, sec)
    }

    /** Przystanki startu/celu z czasem dojścia (s). */
    private fun endpoints(net: TransitNet, pl: Places.Place, lat: Double, lon: Double, o: Opts): List<Pair<Int, Int>> {
        fun served(s: Int) = net.stopPatOff[s + 1] > net.stopPatOff[s]
        if (pl.kind == Places.STOP) {
            // wszystkie słupki o tej nazwie (bez dojścia), w promieniu 600 m od środka
            val same = (0 until net.stopCount).filter { net.stopName[it] == pl.name && served(it) && Geo.dist(lat, lon, net.lat[it], net.lon[it]) < 600 }
            if (same.isNotEmpty()) return same.map { it to 0 }
        }
        var r = o.maxWalkM.toDouble()
        var list = net.near(lat, lon, r).filter { served(it.first) }
        while (list.size < 2 && r < 2500) { r *= 1.6; list = net.near(lat, lon, r).filter { served(it.first) } }
        return list.take(40).map { it.first to walkSec(it.second, o.walkSpeed) }
    }

    /**
     * Czas dojścia z odległości w linii prostej: ulice nie biegną prosto (współczynnik krętości ok. 1,35 w mieście)
     * i dochodzi przejście przez jezdnię / czekanie na światłach (+40 s, gdy to więcej niż kilka kroków).
     */
    fun walkSec(straightM: Double, speed: Double): Int =
        if (straightM < 25) (straightM / speed).toInt() else (straightM * 1.35 / speed + 40).toInt()

    /** Wyszukiwanie (blokuje — poza wątkiem UI). [fromLat]/[fromLon] — rzeczywiste współrzędne startu (także „moja lokalizacja”). */
    fun search(ctx: Context, from: Places.Place, fromLat: Double, fromLon: Double, to: Places.Place, toLat: Double, toLon: Double, o: Opts, count: Int = 6): Result {
        val net = Timetable.network(ctx) ?: return Result(emptyList(), null, 0, "", if (Timetable.isDownloaded(ctx)) "nonet" else "nostatic")
        val (realDate, sec) = ServiceDay.at(o.timeOrNow())
        val date = ServiceDay.plannerDate(net, realDate)
        val src = endpoints(net, from, fromLat, fromLon, o)
        val dst = endpoints(net, to, toLat, toLon, o)
        if (src.isEmpty() || dst.isEmpty()) return Result(emptyList(), net, realDate, "", "far")
        val modes: Set<Int>? = when {
            o.trams && o.buses -> null
            o.trams -> setOf(0, 900)
            else -> net.routeType.toSet() - setOf(0, 900)
        }
        val d = Geo.dist(fromLat, fromLon, toLat, toLon)
        val direct = if (d <= 2200) walkSec(d, o.walkSpeed) else -1
        // „teraz” z domu: najpierw musisz wyjść — nie pokazuj kursów, na które i tak nie zdążysz
        val startSec = if (!o.arriveBy && o.timeMs <= 0L && from.kind != Places.STOP) sec + o.exitMin * 60 else sec
        val q = PlanQuery(date, startSec, src, dst, modes, o.maxTransfers, o.minTransferSec, 1.3 / o.walkSpeed, direct)
        val js = if (o.arriveBy) Raptor.planArriveBy(net, PlanQuery(date, 0, src, dst, modes, o.maxTransfers, o.minTransferSec, 1.3 / o.walkSpeed, direct), sec, count.coerceAtMost(5), o.transferPenaltySec)
            else Raptor.planMany(net, q, count, comfortPenaltySec = o.transferPenaltySec)
        // pieszo tylko gdy krótko (≤ 25 min) albo gdy nic innego nie ma; bez połączeń, które już uciekły
        val nowMs = System.currentTimeMillis() - 60_000L
        val filtered = js.filter { it.rides.isNotEmpty() || it.arr - it.dep <= 25 * 60 || js.all { j -> j.rides.isEmpty() } }
            .filter { !o.arriveBy || ServiceDay.msOf(realDate, it.dep) >= nowMs }
        return Result(filtered, net, realDate, "", null, date != realDate)
    }

    /** Ile przystanków i metrów dzieli pojazd kursu od pozycji wsiadania (null — brak pozycji albo już minął). */
    fun approach(net: TransitNet, trip: Int, board: Int): Pair<Int, Double>? {
        val v = LiveData.vehicleOf(net, trip) ?: return null
        val pat = LiveData.patOfTrip(net, trip)
        val off = net.patStopOff[pat]; val len = net.patLen(pat)
        var vi = -1
        for (i in 0 until len) if (net.patSeq[off + i] >= v.stopSeq) { vi = i; break }
        if (vi < 0) vi = (0 until len).firstOrNull { net.stopId[net.patStop(pat, it)] == v.stopId } ?: return null
        val n = board - vi
        if (n < 0) return null
        var m = 0.0; var la = v.lat; var lo = v.lon
        for (k in vi..board) { val s = net.patStop(pat, k); m += Geo.dist(la, lo, net.lat[s], net.lon[s]); la = net.lat[s]; lo = net.lon[s] }
        return n to m
    }

    /** Czy przesiadka jest zagrożona (opóźnienie na żywo): przyjazd + zapas > odjazd następnego. */
    fun transferRisk(net: TransitNet, r: Result, a: Leg.Ride, walkSec: Int, b: Leg.Ride, minSec: Int): Boolean {
        val arr = LiveData.prediction(net, a.trip, a.alight, r.ms(a.arr)).first
        val dep = LiveData.prediction(net, b.trip, b.board, r.ms(b.dep)).first
        return arr + (walkSec + minSec / 2) * 1000L > dep
    }

    /** Odjazd z sieci (dowolny przystanek, bez wcześniejszego wybierania). */
    class NetDep(val pat: Int, val trip: Int, val pos: Int, val stop: Int, val sched: Long, val time: Long, val delay: Int?, val live: Boolean, val canceled: Boolean)

    /** Najbliższe odjazdy z podanych słupków (najwyżej [perPattern] na kierunek linii). */
    fun departures(net: TransitNet, stops: Collection<Int>, now: Long, limit: Int = 6, perPattern: Int = 2, horizonMin: Int = 90): List<NetDep> {
        val (realDate, sec) = ServiceDay.at(now)
        val date = ServiceDay.plannerDate(net, realDate)
        val out = ArrayList<NetDep>()
        for (s in stops) for (j in net.stopPatOff[s] until net.stopPatOff[s + 1]) {
            val p = net.stopPats[j]; val pos = net.stopPatPos[j]
            if (pos >= net.patLen(p) - 1) continue      // z pętli końcowej nie ma odjazdu
            var got = 0
            for ((dOff, dd) in listOf(-86400 to Geo.ymdShift(date, -1), 0 to date)) {
                val need = sec - 600 - dOff
                val lo0 = net.patTripOff[p]; val hi0 = net.patTripOff[p + 1]
                var lo = lo0; var hi = hi0
                while (lo < hi) { val m = (lo + hi) ushr 1; if (net.depAt(m, pos) < need) lo = m + 1 else hi = m }
                var t = lo
                while (t < hi0 && got < perPattern + 2) {
                    val dep = net.depAt(t, pos) + dOff
                    if (dep > sec + horizonMin * 60) break
                    if (net.active(net.tripService[t], dd)) {
                        val v = LiveData.vehicleOf(net, t)
                        val passed = v != null && v.stopSeq >= 0 && v.stopSeq > net.patSeq[net.patStopOff[p] + pos]
                        val sched = ServiceDay.msOf(realDate, dep)
                        val (time, delay) = LiveData.prediction(net, t, pos, sched)
                        if (!passed && time >= now - 30_000L) {
                            out += NetDep(p, t, pos, s, sched, time, delay, delay != null, LiveData.isCanceled(net, t)); got++
                        }
                    }
                    t++
                }
            }
        }
        // najwyżej [perPattern] odjazdów na linię i kierunek
        val per = HashMap<String, Int>()
        return out.sortedBy { it.time }.filter { d ->
            val k = lineOf(net, d.pat) + "|" + net.patHead[d.pat]
            val n = per[k] ?: 0
            if (n >= perPattern) false else { per[k] = n + 1; true }
        }.take(limit)
    }

    /** Przystanki w pobliżu zgrupowane po nazwie: (nazwa, słupki, metry do najbliższego). */
    fun nearbyStops(net: TransitNet, lat: Double, lon: Double, maxM: Double = 700.0, count: Int = 4): List<Triple<String, List<Int>, Double>> {
        val near = net.near(lat, lon, maxM).filter { net.stopPatOff[it.first + 1] > net.stopPatOff[it.first] }
        val byName = LinkedHashMap<String, MutableList<Pair<Int, Double>>>()
        for (n in near) byName.getOrPut(net.stopName[n.first]) { ArrayList() }.add(n)
        return byName.entries.take(count).map { (name, l) -> Triple(name, l.map { it.first }, l.minOf { it.second }) }
    }

    /** Linia i kierunek odjeżdżające z przystanków (bez kursów kończących się na nich). */
    class LineDir(val line: String, val head: String, val color: Int, val tram: Boolean)

    fun linesAt(net: TransitNet, stops: Collection<Int>): List<LineDir> {
        val seen = LinkedHashMap<String, LineDir>()
        for (s in stops) for (j in net.stopPatOff[s] until net.stopPatOff[s + 1]) {
            val p = net.stopPats[j]; val pos = net.stopPatPos[j]
            if (pos >= net.patLen(p) - 1) continue
            val k = lineOf(net, p) + "|" + net.patHead[p]
            if (k !in seen) seen[k] = LineDir(lineOf(net, p), net.patHead[p], colorOf(net, p), isTram(net, p))
        }
        return seen.values.sortedWith(compareBy({ it.line.toIntOrNull() ?: 9999 }, { it.line }, { it.head }))
    }

    /**
     * Rozkład całego dnia dla linii i kierunku z przystanku: sekundy od północy (po 24:00 kursy nocne > 86400).
     * [date] w formacie rozkładu (yyyymmdd).
     */
    fun dayTimetable(net: TransitNet, stops: Collection<Int>, line: String, head: String, date: Int): List<Int> {
        val out = java.util.TreeSet<Int>()
        for (s in stops) for (j in net.stopPatOff[s] until net.stopPatOff[s + 1]) {
            val p = net.stopPats[j]; val pos = net.stopPatPos[j]
            if (pos >= net.patLen(p) - 1 || lineOf(net, p) != line || net.patHead[p] != head) continue
            for (t in net.patTripOff[p] until net.patTripOff[p + 1]) {
                if (net.active(net.tripService[t], date)) out += net.depAt(t, pos)
            }
        }
        return out.toList()
    }

    fun lineOf(net: TransitNet, pat: Int) = net.routeShort[net.patRoute[pat]]
    fun isTram(net: TransitNet, pat: Int) = net.routeType[net.patRoute[pat]].let { it == 0 || it == 900 }
    fun colorOf(net: TransitNet, pat: Int): Int {
        val c = net.routeColor[net.patRoute[pat]]
        val line = lineOf(net, pat)
        return when {
            c != 0 && c != 0xFFFFFFFF.toInt() -> c
            isTram(net, pat) -> 0xFFE0383E.toInt()
            line.startsWith("2") && line.length == 3 -> 0xFF2B2B4A.toInt()
            else -> 0xFF1F5FAF.toInt()
        }
    }
}
