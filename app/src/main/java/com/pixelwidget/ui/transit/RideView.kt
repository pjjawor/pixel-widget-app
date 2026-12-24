package com.pixelwidget.ui.transit

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.pixelwidget.core.Format
import com.pixelwidget.data.transit.Departures
import com.pixelwidget.data.transit.Geo
import com.pixelwidget.data.transit.Leg
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.data.transit.ServiceDay
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.TransitNet
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.ui.kit.Ui
import kotlin.math.roundToInt

/** Przejazd jednym kursem z pojazdem na żywo. */
class RideView(host: TransitActivity) : TransitPart(host) {
    /** Otwiera przejazd (lista przystanków z pojazdem na żywo) dla odjazdu z sieci. */
    fun openRide(net: TransitNet, d: Planner.NetDep) {
        rideTrip = d.trip; ridePos = d.pos; rideBase = d.sched - net.depAt(d.trip, d.pos) * 1000L; rideBack = mode; host.go("ride")
    }

    fun timeline(time: String, bar: Int?, content: View): View {
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, host.dp(8), 0, host.dp(8)) }
        row.addView(ui.text(time, 15f, Ui.FG, true).apply { minWidth = host.dp(52) })
        row.addView(View(a).apply { setBackgroundColor(bar ?: Ui.LINE) }, LinearLayout.LayoutParams(host.dp(if (bar != null) 4 else 2), ViewGroup.LayoutParams.MATCH_PARENT).apply { rightMargin = host.dp(10); leftMargin = host.dp(if (bar != null) 0 else 1) })
        row.addView(content, ui.weight())
        return row
    }

    fun rideBlock(net: TransitNet, r: Planner.Result, l: Leg.Ride, li: Int): View {
        val color = Planner.colorOf(net, l.pat)
        val boardStop = net.patStop(l.pat, l.board); val alightStop = net.patStop(l.pat, l.alight)
        val live = LiveData.prediction(net, l.trip, l.board, r.ms(l.dep))
        val liveArr = LiveData.prediction(net, l.trip, l.alight, r.ms(l.arr))
        val box = ui.vbox()
        val head = ui.hbox()
        head.addView(ui.lineBadge(Planner.lineOf(net, l.pat), color, Planner.isTram(net, l.pat)))
        head.addView(ui.text("  → ${net.patHead[l.pat]}", 16f, Ui.FG, true, 2), ui.weight())
        box.addView(head)
        val n = l.alight - l.board
        val min = ((l.arr - l.dep) / 60.0).roundToInt()
        val code = net.stopCode[boardStop].takeIf { it.isNotEmpty() }?.let { " (słupek $it)" } ?: ""
        box.addView(ui.text("Wsiądź: ${net.stopName[boardStop]}$code", 14f, Ui.FG, lines = 2), ui.lp(4))
        val (dt, dc) = parts.stopView.delayText(live.second, live.second != null)
        val liveLine = ArrayList<String>()
        if (live.second != null) liveLine += "$dt · odjazd ${Format.hm(live.first)}"
        Planner.approach(net, l.trip, l.board)?.let { (k, m) -> liveLine += if (k == 0) "pojazd na przystanku" else "pojazd $k przyst. wcześniej (${Format.km(m)})" }
        if (LiveData.isCanceled(net, l.trip)) box.addView(ui.text("⚠ kurs odwołany", 14f, Ui.RED, true))
        if (liveLine.isNotEmpty()) box.addView(ui.text(liveLine.joinToString(" · "), 13f, dc))
        else box.addView(ui.text("wg rozkładu", 13f, Ui.DIM))
        box.addView(ui.link(if (li in expanded) "▾ $n przyst. · $min min" else "▸ $n przyst. · $min min", Ui.DIM) {
            if (!expanded.remove(li)) expanded += li; host.build()
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(0, 0, host.dp(10), 0) })
        if (li in expanded) {
            val delay = (live.second ?: 0) * 1000L
            for (k in l.board + 1 until l.alight) {
                val s = net.patStop(l.pat, k)
                val t = r.ms(net.depAt(l.trip, k) + l.dayOff) + delay
                box.addView(ui.text("${Format.hm(t)}  ${net.stopName[s]}", 13f, Ui.DIM, lines = 1).apply { setPadding(host.dp(6), host.dp(2), 0, host.dp(2)) })
            }
        }
        val arrT = if (liveArr.second != null) liveArr.first else r.ms(l.arr)
        box.addView(ui.text("Wysiądź: ${net.stopName[alightStop]} · ${Format.hm(arrT)}", 14f, Ui.FG, true, 2))
        box.addView(ui.link(if (LiveData.vehicleOf(net, l.trip) != null) "🗺 Pojazd na mapie na żywo ›" else "🗺 Mapa (pojazd pojawi się, gdy ruszy) ›", Ui.ACCENT) {
            parts.journeyView.openLegMap(net, r, l)
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(0, 0, host.dp(10), 0) })
        return timeline(Format.hm(if (live.second != null) live.first else r.ms(l.dep)), color, box)
    }

    fun buildRide() {
        val net = Timetable.networkInMemory()
        root.addView(ui.link("‹ Wróć") { mode = rideBack; host.build() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        if (net == null || rideTrip < 0) { root.addView(ui.hint("Brak danych kursu.")); return }
        val pat = LiveData.patOfTrip(net, rideTrip)
        val len = net.patLen(pat)
        val now = System.currentTimeMillis()
        val ms = { k: Int -> rideBase + net.depAt(rideTrip, k) * 1000L }
        val live = LiveData.prediction(net, rideTrip, ridePos, ms(ridePos))
        val head = ui.hbox().apply { setPadding(0, host.dp(8), 0, host.dp(6)) }
        head.addView(ui.lineBadge(Planner.lineOf(net, pat), Planner.colorOf(net, pat), Planner.isTram(net, pat)))
        head.addView(ui.text("  → ${net.patHead[pat]}", 20f, Ui.FG, true, 2), ui.weight())
        root.addView(head)
        val myStop = net.patStop(pat, ridePos)
        val (dt, dc) = parts.stopView.delayText(live.second, live.second != null)
        root.addView(ui.text("${net.stopName[myStop]}: ${host.waitText(live.first, now)}  ($dt)", 17f, if (live.second != null) Ui.GREEN else Ui.FG))
        val v = LiveData.vehicleOf(net, rideTrip)
        val appr = Planner.approach(net, rideTrip, ridePos)
        root.addView(ui.hint(when {
            v == null -> "Pojazd jeszcze nie nadaje pozycji (zwykle zaczyna tuż przed startem kursu)."
            appr == null -> "Pojazd ${v.label.ifEmpty { v.id }} minął już ten przystanek."
            appr.first == 0 -> "Pojazd ${v.label.ifEmpty { v.id }} jest na przystanku albo tuż przed nim."
            else -> "Pojazd ${v.label.ifEmpty { v.id }}: ${appr.first} przyst. przed Tobą, ok. ${Format.km(appr.second)}" + (if (v.speed > 0.5f) " · ${(v.speed * 3.6f).roundToInt()} km/h" else "")
        }, Ui.FG, 15f))
        if (v != null) root.addView(ui.button("Pokaż pojazd na mapie", true) {
            a.startActivity(VehicleMapActivity.intent(a, trip = v.tripId))
        }, ui.lp(10))
        var vIdx = -1
        if (v != null) for (i in 0 until len) if (net.patSeq[net.patStopOff[pat] + i] >= v.stopSeq) { vIdx = i; break }
        val fromI = maxOf(0, minOf(if (vIdx >= 0) vIdx - 2 else ridePos - 3, ridePos - 1))
        val c = ui.card()
        val delay = (live.second ?: 0) * 1000L
        for (k in fromI until len) {
            val isV = k == vIdx; val isMe = k == ridePos
            val row = ui.hbox().apply { setPadding(0, host.dp(6), 0, host.dp(6)) }
            row.addView(ui.text(when { isV && v?.status == 1 -> "🚋"; isV -> "▼"; vIdx >= 0 && k < vIdx -> "·"; else -> "○" }, 16f, if (isV) Ui.ACCENT else Ui.DIM).apply { gravity = Gravity.CENTER; minWidth = host.dp(28) })
            row.addView(ui.text(net.stopName[net.patStop(pat, k)] + if (isMe) "  ← tutaj" else "", if (isMe) 16f else 15f, if (isMe) Ui.ACCENT else if (vIdx >= 0 && k < vIdx) Ui.DIM else Ui.FG, isMe, 1), ui.weight())
            row.addView(ui.text(Format.hm(ms(k) + if (vIdx < 0 || k >= vIdx) delay else 0L), 14f, Ui.DIM))
            c.addView(row)
        }
        root.addView(c, ui.lp(12))
        root.addView(ui.hint("Odświeża się co 15 s. Dane: ${Ztm.SOURCE}.", Ui.DIM, 12f))
    }

    /**
     * Kurs z identyfikatorów GTFS (widget, moje przystanki) → (indeks kursu w sieci, pozycja przystanku,
     * „północ” doby kursu w ms). Wybiera dobę tak, żeby odjazd był najbliżej teraz.
     */
    fun rideFromIds(net: TransitNet, tripId: String, stopId: String?): Triple<Int, Int, Long>? {
        val t = net.tripId.indexOf(tripId).takeIf { it >= 0 } ?: return null
        val pat = LiveData.patOfTrip(net, t)
        val si = stopId?.let { net.stopIndex(it) } ?: -1
        val pos = (0 until net.patLen(pat)).firstOrNull { net.patStop(pat, it) == si } ?: return null
        val now = System.currentTimeMillis()
        val (today, _) = ServiceDay.at(now)
        val base = listOf(-1, 0, 1).map { ServiceDay.msOf(Geo.ymdShift(today, it), 0) }
            .minByOrNull { Math.abs(it + net.depAt(t, pos) * 1000L - now) } ?: return null
        return Triple(t, pos, base)
    }

    fun buildTrack() {
        val tripId = trackTrip ?: run { mode = "plan"; host.buildHome(); return }
        val now = System.currentTimeMillis()
        val g = MyStops.all(a).firstOrNull { trackStop in it.stopIds }
        val dep = g?.let { Departures.next(a, it, now, 40, 180) }?.firstOrNull { it.trip.id == tripId }
            ?: Timetable.index(a)?.trips?.firstOrNull { it.id == tripId }?.let { t ->
                val i = t.stops.indexOf(trackStop ?: "").coerceAtLeast(0)
                Ztm.Departure(t, t.stops[i], i, 0L, 0L, null, false, LiveData.vehicle(t.id), false)
            }
        root.addView(ui.link("‹ Wróć") { mode = "plan"; trackTrip = null; host.build() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        if (dep == null) { root.addView(ui.hint("Ten kurs już odjechał albo nie ma go w rozkładzie.")); return }
        val t = dep.trip
        val head = ui.hbox().apply { setPadding(0, host.dp(8), 0, host.dp(6)) }
        head.addView(ui.lineBadge(t.line, Ztm.lineColor(t), Ztm.isTram(t)))
        head.addView(ui.text("  → ${t.head}", 20f, Ui.FG, true, 2), ui.weight())
        root.addView(head)
        val st = Timetable.stops(a)
        val myName = st[dep.stopId]?.name ?: ""
        val v = dep.vehicle ?: LiveData.vehicle(t.id)
        if (dep.time > 0) {
            val dl = Ztm.fmtDelay(dep)
            root.addView(ui.text("Na przystanku $myName: ${Ztm.fmtWait(dep, now)}" + (if (dl != null) "  ($dl min)" else if (dep.live) "  (o czasie)" else "  (wg rozkładu)"), 17f, if (dep.live) Ui.GREEN else Ui.FG))
        }
        val appr = Departures.approach(a, dep)
        root.addView(ui.hint(when {
            v == null -> "Pojazd jeszcze nie nadaje pozycji (zwykle zaczyna przed startem kursu)."
            appr == null -> "Pojazd ${v.label.ifEmpty { v.id }} minął już Twój przystanek."
            appr.first == 0 -> "Pojazd ${v.label.ifEmpty { v.id }} jest na Twoim przystanku albo tuż przed nim."
            else -> "Pojazd ${v.label.ifEmpty { v.id }}: ${appr.first} przyst. przed Tobą, ok. ${Format.km(appr.second)}" + (if (v.speed > 0.5f) " · ${(v.speed * 3.6f).roundToInt()} km/h" else "")
        }, Ui.FG, 15f))
        if (v != null) root.addView(ui.button("Pokaż pojazd na mapie", true) {
            a.startActivity(VehicleMapActivity.intent(a, trip = v.tripId, stops = listOf(dep.stopId)))
        }, ui.lp(10))
        val vIdx = if (v != null) t.seqs.indexOfFirst { it >= v.stopSeq }.let { if (it < 0) t.stops.indexOf(v.stopId) else it } else -1
        val fromI = maxOf(0, minOf(if (vIdx >= 0) vIdx - 2 else dep.stopIdx - 4, dep.stopIdx - 1))
        val toI = minOf(t.stops.size - 1, dep.stopIdx + 2)
        val c = ui.card()
        val delayS = dep.delay ?: 0
        val dayStart = if (dep.sched > 0) dep.sched - t.times[dep.stopIdx] * 1000L else 0L
        for (k in fromI..toI) {
            val row = ui.hbox().apply { setPadding(0, host.dp(6), 0, host.dp(6)) }
            val isV = k == vIdx; val isMe = k == dep.stopIdx
            row.addView(ui.text(when { isV && v?.status == 1 -> "🚋"; isV -> "▼"; k < vIdx -> "·"; else -> "○" }, 16f, if (isV) Ui.ACCENT else Ui.DIM).apply { gravity = Gravity.CENTER; minWidth = host.dp(28) })
            row.addView(ui.text((st[t.stops[k]]?.name ?: t.stops[k]) + if (isMe) "  ← Twój przystanek" else "", if (isMe) 16f else 15f, if (isMe) Ui.ACCENT else if (k < vIdx) Ui.DIM else Ui.FG, isMe, 1), ui.weight())
            if (dayStart > 0) row.addView(ui.text(Format.hm(dayStart + t.times[k] * 1000L + (if (k >= vIdx) delayS * 1000L else 0L)), 14f, Ui.DIM))
            c.addView(row)
        }
        root.addView(c, ui.lp(12))
        root.addView(ui.hint("Odświeża się co 15 s. ${if (LiveData.vehiclesAge() >= 0) "Pozycja sprzed ${LiveData.vehiclesAge() / 1000} s. " else ""}Dane: ${Ztm.SOURCE}.", Ui.DIM, 12f))
    }
}
