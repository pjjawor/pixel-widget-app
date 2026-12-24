package com.pixelwidget.ui.transit

import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import com.pixelwidget.core.Format
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.transit.Geo
import com.pixelwidget.data.transit.Journey
import com.pixelwidget.data.transit.Leg
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.data.transit.Places
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.data.transit.TransitNet
import com.pixelwidget.data.transit.WalkRoute
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.ui.kit.Ui
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Połączenie: karta na liście i szczegóły z krokami. */
class JourneyView(host: TransitActivity) : TransitPart(host) {
    private fun stopLabel(net: TransitNet, s: Int) = net.stopName[s]

    /** Krótki pasek przebiegu podróży: 🚶4 › [12] › [162] › 🚶2 */
    private fun legStrip(net: TransitNet, j: Journey): View {
        val row = ui.hbox().apply { setPadding(0, host.dp(6), 0, host.dp(2)) }
        var first = true
        fun sep() { if (!first) row.addView(ui.text("›", 14f, Ui.DIM).apply { setPadding(host.dp(5), 0, host.dp(5), 0) }); first = false }
        for (l in j.legs) when (l) {
            is Leg.Walk -> {
                val m = ((l.arr - l.dep) / 60.0).roundToInt()
                if (m < 1 && j.legs.size > 1) continue
                sep(); row.addView(ui.text("🚶$m", 14f, Ui.DIM))
            }
            is Leg.Ride -> { sep(); row.addView(ui.lineBadge(Planner.lineOf(net, l.pat), Planner.colorOf(net, l.pat), Planner.isTram(net, l.pat), 13f)) }
        }
        return row
    }

    /** Kiedy wyjść: odjazd pierwszego pojazdu (na żywo) − marsz po prawdziwej trasie − zapas na wyjście. */
    private class Leave(val at: Long, val walkSec: Int, val routeM: Double?, val straightM: Double, val board: Long, val stop: Int, val exact: Boolean)

    private fun leaveInfo(r: Planner.Result, j: Journey): Leave? {
        val net = r.net ?: return null
        val first = j.rides.firstOrNull() ?: return null
        val stop = net.patStop(first.pat, first.board)
        val live = LiveData.prediction(net, first.trip, first.board, r.ms(first.dep))
        val board = live.first
        if (from.kind == Places.STOP) return Leave(board, 0, null, 0.0, board, stop, true)
        val (fla, flo) = parts.placePicker.coords(from) ?: return null
        val straight = Geo.dist(fla, flo, net.lat[stop], net.lon[stop])
        val route = WalkRoute.cached(a, fla, flo, net.lat[stop], net.lon[stop])
        val walk = if (route != null) WalkRoute.sec(route, opts.walkSpeed) else Planner.walkSec(straight, opts.walkSpeed)
        return Leave(board - walk * 1000L - opts.exitMin * 60_000L, walk, route, straight, board, stop, route != null)
    }

    /** Prawdziwe trasy piesze do przystanków startowych (w tle; po pobraniu odświeża wyniki). */
    fun fetchWalks(r: Planner.Result) {
        val net = r.net ?: return
        if (from.kind == Places.STOP) return
        val (fla, flo) = parts.placePicker.coords(from) ?: return
        val stops = r.journeys.mapNotNull { j -> j.rides.firstOrNull()?.let { net.patStop(it.pat, it.board) } }.distinct()
        Thread {
            var any = false
            for (st in stops) {
                if (WalkRoute.cached(a, fla, flo, net.lat[st], net.lon[st]) != null) continue
                if (WalkRoute.meters(a, fla, flo, net.lat[st], net.lon[st]) != null) any = true
            }
            if (any) a.runOnUiThread { if (result === r && shown && (mode == "plan" || mode == "journey")) host.build() }
        }.start()
    }

    /** Za ile wyjść / odjazd — jedno zdanie na górze karty (odświeżane co sekundę). */
    private fun leaveText(at: Long, board: Long, atStop: Boolean, now: Long): Pair<String, Int> {
        if (board < now - 60_000L) return "Ten kurs już odjechał" to Ui.DIM
        val ref = if (atStop) board else at
        val s = ((ref - now) / 1000L).toInt()
        val verb = if (atStop) "Odjazd" else "Wyjdź"
        return when {
            !atStop && s < -90 -> "Wyjdź teraz — będzie ciasno" to Ui.ORANGE
            s <= 30 -> "$verb teraz" to Ui.GREEN
            s < 3600 -> "$verb za ${(s + 59) / 60} min" to Ui.ACCENT
            else -> "$verb o ${Format.hm(ref)}" to Ui.FG
        }
    }

    /**
     * Karta połączenia: (1) kiedy wyjść / odjazd — duże; po prawej czas podróży i przyjazd,
     * (2) przebieg: 🚶 › linia z godziną odjazdu pod spodem › … › 🏁 przyjazd, (3) skąd i ile przesiadek.
     * Dotknięcie — szczegóły krok po kroku.
     */
    fun journeyCard(r: Planner.Result, j: Journey, idx: Int, now: Long): View {
        val net = r.net!!
        val c = ui.card(14).apply {
            background = ui.touchBg(Ui.CARD, 16)
            setOnClickListener { journeyIdx = idx; expanded.clear(); host.go("journey") }
        }
        val rides = j.rides
        val first = rides.firstOrNull()
        val live = first?.let { LiveData.prediction(net, it.trip, it.board, r.ms(it.dep)) }
        val lastRide = rides.lastOrNull()
        val arrive = if (lastRide != null) {
            val la = LiveData.prediction(net, lastRide.trip, lastRide.alight, r.ms(lastRide.arr))
            if (la.second != null) la.first + (j.arr - lastRide.arr) * 1000L else r.ms(j.arr)
        } else r.ms(j.arr)
        // 1) kiedy wyjść
        val top = ui.hbox()
        val atStop = from.kind == Places.STOP || !opts.showLeave
        val lv = if (first != null) leaveInfo(r, j) else null
        if (first == null) top.addView(ui.text("Pieszo", 20f, Ui.ACCENT, true), ui.weight())
        else {
            val board = live!!.first
            val at = lv?.at ?: board
            val (t0, c0) = leaveText(at, board, atStop, now)
            val tv = ui.text(t0, 20f, c0, true, 1)
            host.waits += tv to { n -> leaveText(at, board, atStop, n).also { (_, col) -> tv.setTextColor(col) }.first }
            top.addView(tv, ui.weight())
        }
        val dur = ((arrive - r.ms(j.dep)) / 60_000.0).roundToInt()
        val rt = ui.vbox().apply { gravity = Gravity.END }
        rt.addView(ui.text("$dur min", 17f, Ui.FG, true).apply { gravity = Gravity.END })
        rt.addView(ui.text("na miejscu ${Format.hm(arrive)}", 12f, Ui.DIM).apply { gravity = Gravity.END })
        top.addView(rt)
        c.addView(top)
        // 2) przebieg z godzinami odjazdów
        val strip = ui.hbox().apply { setPadding(0, host.dp(10), 0, host.dp(4)); gravity = Gravity.TOP }
        fun item(head: View, under: String, col: Int = Ui.DIM) {
            val v = ui.vbox().apply { gravity = Gravity.CENTER_HORIZONTAL }
            v.addView(head)
            v.addView(ui.text(under, 12f, col, true).apply { gravity = Gravity.CENTER; setPadding(0, host.dp(3), 0, 0) })
            strip.addView(v)
        }
        fun arrow() = strip.addView(ui.text("›", 18f, Ui.DIM).apply { setPadding(host.dp(6), host.dp(2), host.dp(6), 0) })
        val firstWalk = j.legs.firstOrNull() as? Leg.Walk
        val walkMin = firstWalk?.let { ((it.arr - it.dep) / 60.0).roundToInt() } ?: 0
        if (first == null) {
            item(ui.text("🚶", 16f).apply { gravity = Gravity.CENTER; minHeight = host.dp(26) }, "${((j.arr - j.dep) / 60.0).roundToInt()} min")
            arrow()
        } else if (from.kind != Places.STOP && walkMin >= 1) {
            item(ui.text("🚶", 16f).apply { gravity = Gravity.CENTER; minHeight = host.dp(26) }, "${lv?.let { Math.ceil(it.walkSec / 60.0).toInt() } ?: walkMin} min")
            arrow()
        }
        for ((i, l) in rides.withIndex()) {
            if (i > 0) {
                arrow()
                if (opts.showWait) {
                    val wait = ((l.dep - rides[i - 1].arr) / 60.0).roundToInt()
                    if (wait > 0) { item(ui.text("⏱", 15f).apply { gravity = Gravity.CENTER; minHeight = host.dp(26) }, "$wait min"); arrow() }
                }
            }
            val lp = if (i == 0) live else LiveData.prediction(net, l.trip, l.board, r.ms(l.dep))
            val depT = if (lp?.second != null) lp.first else r.ms(l.dep)
            item(ui.lineBadge(Planner.lineOf(net, l.pat), Planner.colorOf(net, l.pat), Planner.isTram(net, l.pat), 15f).apply {
                setOnClickListener { openLegMap(net, r, l) }
                contentDescription = "Linia ${Planner.lineOf(net, l.pat)} — pokaż pojazd na mapie"
            }, Format.hm(depT), if (lp?.second != null) (if ((lp.second ?: 0) >= 90) Ui.ORANGE else Ui.GREEN) else Ui.DIM)
        }
        arrow()
        item(ui.text("🏁", 16f).apply { gravity = Gravity.CENTER; minHeight = host.dp(26) }, Format.hm(arrive), Ui.FG)
        c.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
        // 3) skąd, przesiadki, stan na żywo
        if (first != null) {
            val bs = net.patStop(first.pat, first.board)
            val code = net.stopCode[bs].takeIf { it.isNotEmpty() }?.let { " ($it)" } ?: ""
            val info = ArrayList<String>()
            info += "z ${net.stopName[bs]}$code"
            info += trLabel(j.transfers)
            live?.second?.let { info += parts.stopView.delayText(it, true).first.removePrefix("● ") }
            c.addView(ui.text(info.joinToString(" · "), 13f, Ui.DIM, lines = 2), ui.lp(4))
            if (LiveData.isCanceled(net, first.trip)) c.addView(ui.text("⚠ kurs odwołany", 13f, Ui.RED, true))
        }
        riskText(r, j)?.let { c.addView(ui.text(it, 13f, Ui.ORANGE, true), ui.lp(2)) }
        return c
    }

    private fun trLabel(n: Int) = when (n) { 0 -> "bez przesiadek"; 1 -> "1 przesiadka"; in 2..4 -> "$n przesiadki"; else -> "$n przesiadek" }

    /** Kroki po kolei: wyjście, marsz, odjazd, przesiadki, przyjazd, dojście do celu. */
    private fun steps(r: Planner.Result, j: Journey, lv: Leave): View {
        val net = r.net!!
        val box = ui.vbox()
        fun step(t: Long?, txt: String, col: Int = Ui.FG) {
            val row = ui.hbox().apply { setPadding(0, host.dp(3), 0, host.dp(3)) }
            row.addView(ui.text(t?.let { Format.hm(it) } ?: "", 13f, Ui.DIM, true).apply { minWidth = host.dp(46) })
            row.addView(ui.text(txt, 13f, col, lines = 3), ui.weight())
            box.addView(row)
        }
        if (from.kind != Places.STOP) {
            step(lv.at, "Zbierz się i wyjdź (${opts.exitMin} min)")
            step(lv.at + opts.exitMin * 60_000L, "Idź na przystanek ${net.stopName[lv.stop]} — ${Math.ceil(lv.walkSec / 60.0).toInt()} min")
        }
        val rides = j.rides
        for ((i, l) in rides.withIndex()) {
            val bs = net.patStop(l.pat, l.board); val al = net.patStop(l.pat, l.alight)
            val code = net.stopCode[bs].takeIf { it.isNotEmpty() }?.let { " (słupek $it)" } ?: ""
            step(r.ms(l.dep), "Odjazd ${Planner.lineOf(net, l.pat)} → ${net.patHead[l.pat]} z ${net.stopName[bs]}$code", Ui.ACCENT)
            step(r.ms(l.arr), "Wysiądź: ${net.stopName[al]} (${l.alight - l.board} przyst.)")
            val next = rides.getOrNull(i + 1)
            if (next != null) {
                val ns = net.patStop(next.pat, next.board)
                val walk = j.legs.filterIsInstance<Leg.Walk>().firstOrNull { it.dep >= l.arr && it.arr <= next.dep }
                val wMin = walk?.let { ((it.arr - it.dep) / 60.0).roundToInt() } ?: 0
                val wait = ((next.dep - l.arr) / 60.0).roundToInt() - wMin
                step(null, (if (ns != al && net.stopName[ns] != net.stopName[al]) "Przejdź na ${net.stopName[ns]} ($wMin min)" else if (ns != al) "Przejdź na słupek ${net.stopCode[ns]}" else "Zostań na przystanku") +
                    if (wait > 0) " · czekasz ok. $wait min" else "", Ui.DIM)
            }
        }
        val lastWalk = j.legs.lastOrNull() as? Leg.Walk
        if (lastWalk != null && lastWalk.arr - lastWalk.dep >= 30) step(r.ms(lastWalk.dep), "Dojdź do celu — ${((lastWalk.arr - lastWalk.dep) / 60.0).roundToInt()} min")
        step(r.ms(j.arr), "Na miejscu: ${to?.title ?: "cel"}", Ui.GREEN)
        return box
    }

    /** Pojazd danego odcinka na mapie na żywo, z etykietą (opóźnienie, za ile będzie na przystanku wsiadania). */
    fun openLegMap(net: TransitNet, r: Planner.Result, l: Leg.Ride) {
        val stop = net.patStop(l.pat, l.board)
        val tripId = net.tripId[l.trip]
        if (LiveData.vehicleOf(net, l.trip) == null) Toaster.show(a, "Pojazd jeszcze nie nadaje pozycji — pokażę go, gdy ruszy")
        a.startActivity(VehicleMapActivity.forLeg(a, tripId, net.stopId[stop], l.board, r.ms(l.dep), net.stopName[stop]))
    }

    private fun riskText(r: Planner.Result, j: Journey): String? {
        val net = r.net ?: return null
        val legs = j.legs
        for (i in legs.indices) {
            val a = legs[i] as? Leg.Ride ?: continue
            var walk = 0; var k = i + 1
            while (k < legs.size && legs[k] is Leg.Walk) { walk += legs[k].arr - legs[k].dep; k++ }
            val b = legs.getOrNull(k) as? Leg.Ride ?: continue
            if (Planner.transferRisk(net, r, a, walk, b, opts.minTransferSec)) return "⚠ Przesiadka na ${Planner.lineOf(net, b.pat)} zagrożona (opóźnienie)"
        }
        return null
    }

    fun buildJourney() {
        val r = result
        val j = r?.journeys?.getOrNull(journeyIdx)
        val net = r?.net
        root.addView(ui.link("‹ Wyniki") { host.go("plan") }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        if (r == null || j == null || net == null) { root.addView(ui.hint("Brak połączenia — wyszukaj ponownie.")); return }
        val dur = ((j.arr - j.dep) / 60.0).roundToInt()
        root.addView(ui.title("${Format.hm(r.ms(j.dep))} → ${Format.hm(r.ms(j.arr))}"))
        root.addView(ui.text("$dur min · ${from.title} → ${to?.title ?: ""}", 14f, Ui.DIM, lines = 2))
        riskText(r, j)?.let { root.addView(ui.text(it, 14f, Ui.ORANGE, true), ui.lp(6)) }
        // kiedy wyjść + kroki (to samo, co po przytrzymaniu notki w wynikach)
        leaveInfo(r, j)?.let { lv ->
            if (j.rides.isNotEmpty()) {
                val lc = ui.card(12)
                lc.addView(ui.text(if (from.kind == Places.STOP) "🚏 Bądź na przystanku przed ${Format.hm(lv.board)}" else "🚪 Wyjdź o ${Format.hm(lv.at)}", 17f, Ui.ACCENT, true))
                lc.addView(steps(r, j, lv), ui.lp(6))
                root.addView(lc, ui.lp(10))
            }
        }
        val c = ui.card()
        for ((li, l) in j.legs.withIndex()) {
            when (l) {
                is Leg.Walk -> {
                    val min = ((l.arr - l.dep) / 60.0).roundToInt().coerceAtLeast(1)
                    val (titleT, sub) = when {
                        l.fromStop < 0 && l.toStop < 0 -> "🚶 Idź pieszo do celu" to "$min min"
                        l.fromStop < 0 -> "🚶 Idź na przystanek ${net.stopName[l.toStop]}" to "$min min" + walkDist(net, l)
                        l.toStop < 0 -> "🏁 Dojdź do celu" to "$min min" + walkDist(net, l)
                        net.stopName[l.fromStop] == net.stopName[l.toStop] -> "🚶 Przejdź na słupek ${net.stopCode[l.toStop]}" to "$min min · ten sam przystanek"
                        else -> "🚶 Przejdź na przystanek ${net.stopName[l.toStop]}" to "$min min" + walkDist(net, l)
                    }
                    if (l.arr - l.dep < 30 && !(l.fromStop < 0 && l.toStop < 0)) continue
                    c.addView(parts.rideView.timeline(Format.hm(r.ms(l.dep)), null, ui.vbox().apply {
                        addView(ui.text(titleT, 15f, Ui.FG, lines = 2)); addView(ui.text(sub, 13f, Ui.DIM))
                    }))
                }
                is Leg.Ride -> c.addView(parts.rideView.rideBlock(net, r, l, li))
            }
        }
        // przyjazd: z opóźnieniem ostatniego pojazdu, gdy znane
        val lastRide = j.rides.lastOrNull()
        val arrive = if (lastRide != null) {
            val la = LiveData.prediction(net, lastRide.trip, lastRide.alight, r.ms(lastRide.arr))
            if (la.second != null) la.first + (j.arr - lastRide.arr) * 1000L else r.ms(j.arr)
        } else r.ms(j.arr)
        c.addView(parts.rideView.timeline(Format.hm(arrive), null, ui.text("🏁 Na miejscu: ${to?.title ?: "cel"}", 15f, Ui.ACCENT, true, 2)))
        root.addView(c, ui.lp(12))
        to?.let { t -> root.addView(ui.button("Otwórz w Google Maps", false) { parts.placePicker.openGoogleMaps(t) }, ui.lp(12)) }
        root.addView(ui.hint("Odświeża się co 15 s. ${if (LiveData.vehiclesAge() >= 0) "Pozycje pojazdów sprzed ${LiveData.vehiclesAge() / 1000} s. " else ""}Dane: ${Ztm.SOURCE}.", Ui.DIM, 12f))
    }

    private fun walkDist(net: TransitNet, l: Leg.Walk): String {
        val a = if (l.fromStop >= 0) net.lat[l.fromStop] to net.lon[l.fromStop] else parts.placePicker.coords(from)
        val b = if (l.toStop >= 0) net.lat[l.toStop] to net.lon[l.toStop] else to?.let { parts.placePicker.coords(it) }
        if (a == null || b == null) return ""
        return " · ok. " + Format.km(Geo.dist(a.first, a.second, b.first, b.second) * 1.25)
    }
}
