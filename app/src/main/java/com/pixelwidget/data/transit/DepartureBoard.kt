package com.pixelwidget.data.transit

import android.content.Context
import com.pixelwidget.core.Format
import com.pixelwidget.core.GeoFix
import kotlin.math.ceil

/** Tablica odjazdów: gotowe dane do narysowania (policzone poza ekranem). */
class DepartureBoard(
    val key: String,
    val at: Long,
    /** Moje przystanki bez wczytanej sieci (stary indeks rozkładu). */
    val groups: List<Pair<Ztm.Group, List<Ztm.Departure>>>,
    val subs: Map<Ztm.Departure, String>,
    /** Moje przystanki jako wiersze linii (gdy sieć jest wczytana). */
    val mine: List<Pair<Ztm.Group, List<LineRow>>>?,
    val near: List<NearGroup>?,
    val nearRows: List<LineRow>?,
    val hasIndex: Boolean,
) {
    class NearGroup(val name: String, val ids: List<Int>, val m: Double, val deps: List<Planner.NetDep>, val subs: List<String>)

    /**
     * Wiersz „linia + kierunek” (jak ekran główny Transit): najbliższe odjazdy jednej linii w jedną stronę
     * z jednego przystanku. [first] — pierwszy odjazd, na który zdążysz dojść (−1: na żaden).
     */
    class LineRow(
        val line: String, val head: String, val color: Int, val tram: Boolean,
        val stop: String, val stopIds: List<Int>, val walkMin: Int, val deps: List<Planner.NetDep>, val first: Int,
    ) {
        val main: Planner.NetDep get() = deps[if (first >= 0) first else 0]
    }

    companion object {
        /** Liczy odjazdy w pobliżu [f] i z moich przystanków (kilkadziesiąt ms — wołać w tle). */
        fun load(ctx: Context, f: GeoFix.Fix?, walkSpeed: Double, key: String): DepartureBoard {
            val now = System.currentTimeMillis()
            val net = Timetable.networkInMemory()
            val subs = HashMap<Ztm.Departure, String>()
            // moje przystanki: przy wczytanej sieci — wiersze linii; inaczej stary indeks rozkładu
            val mine = net?.let { n ->
                MyStops.all(ctx).map { g ->
                    val ids = g.stopIds.map { n.stopIndex(it) }.filter { it >= 0 }
                    val deps = Planner.departures(n, ids, now, limit = 80, perPattern = 4, horizonMin = 150)
                        .filter { g.lines.isEmpty() || Planner.lineOf(n, it.pat) in g.lines }
                    g to lineRows(n, deps, g.name, ids, 0, now).sortedBy { rowOrder(it) }
                }
            }
            val groups = if (mine != null) emptyList() else MyStops.all(ctx).map { g ->
                val deps = Departures.next(ctx, g, now, 8)
                for (d in deps) {
                    val sub = ArrayList<String>()
                    Departures.approach(ctx, d)?.let { (n, m) -> sub += if (n == 0) "na przystanku" else "$n przyst. · ${Format.km(m)}" }
                    if (d.canceled) sub += "kurs odwołany"
                    sub += Format.hm(d.sched) + " wg rozkładu"
                    subs[d] = sub.joinToString(" · ")
                }
                g to deps
            }
            var near: List<NearGroup>? = null
            var nearRows: List<LineRow>? = null
            if (net != null && f != null) {
                val stops = Planner.nearbyStops(net, f.lat, f.lon, 800.0, 6)
                near = stops.map { (name, ids, m) ->
                    val deps = Planner.departures(net, ids, now, 4, 1)
                    NearGroup(name, ids, m, deps, deps.map { d -> netSub(net, d) })
                }
                // każda linia i kierunek raz — z przystanku, z którego najwcześniej zdążysz odjechać
                val best = LinkedHashMap<String, LineRow>()
                for ((name, ids, m) in stops) {
                    val walk = ceil(Planner.walkSec(m, walkSpeed) / 60.0).toInt().coerceAtLeast(1)
                    val deps = Planner.departures(net, ids, now, limit = 60, perPattern = 4, horizonMin = 90)
                    for (r in lineRows(net, deps, name, ids, walk, now)) {
                        val k = r.line + "|" + r.head
                        val old = best[k]
                        if (old == null || rowOrder(r) < rowOrder(old)) best[k] = r
                    }
                }
                nearRows = best.values.sortedBy { rowOrder(it) }
            }
            return DepartureBoard(key, now, groups, subs, mine, near, nearRows, Timetable.index(ctx) != null)
        }

        /** Odjazdy pogrupowane w wiersze „linia → kierunek”; [walkMin] — dojście (0 = jestem na przystanku). */
        private fun lineRows(net: TransitNet, deps: List<Planner.NetDep>, stop: String, stopIds: List<Int>, walkMin: Int, now: Long): List<LineRow> =
            deps.groupBy { Planner.lineOf(net, it.pat) + "|" + net.patHead[it.pat] }.values.map { l ->
                val ds = l.sortedBy { it.time }
                val reach = now + walkMin * 60_000L - 20_000L
                val first = ds.indexOfFirst { it.time >= reach && !it.canceled }
                val p = ds[0].pat
                LineRow(Planner.lineOf(net, p), net.patHead[p], Planner.colorOf(net, p), Planner.isTram(net, p), stop, stopIds, walkMin, ds.take(maxOf(3, first + 3)), first)
            }

        private fun rowOrder(r: LineRow): Long = if (r.first >= 0) r.deps[r.first].time else Long.MAX_VALUE / 2 + r.deps[0].time

        fun netSub(net: TransitNet, d: Planner.NetDep): String {
            val sub = ArrayList<String>()
            if (d.canceled) sub += "kurs odwołany"
            Planner.approach(net, d.trip, d.pos)?.let { (n, m) -> sub += if (n == 0) "pojazd na przystanku" else "pojazd $n przyst. stąd · ${Format.km(m)}" }
            net.stopCode[d.stop].takeIf { it.isNotEmpty() }?.let { sub += "słupek $it" }
            return sub.joinToString(" · ")
        }
    }
}
