package com.pixelwidget.ui.transit

import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import com.pixelwidget.core.Format
import com.pixelwidget.data.transit.DepartureBoard
import com.pixelwidget.data.transit.Geo
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.data.transit.ServiceDay
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.TransitNet
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.ui.kit.Ui

/** Jeden przystanek: odjazdy i rozkład dnia. */
class StopView(host: TransitActivity) : TransitPart(host) {
    fun openStop(name: String, ids: List<Int>) {
        stopName = name; stopIds = ids; idleOpen = false
        if (mode != "stop" && mode != "table") stopBack = mode
        host.go("stop")
    }

    /** Linie z przystanku pogrupowane według kierunku, z najbliższymi odjazdami; dotyk = rozkład całego dnia. */
    fun buildStop() {
        root.addView(ui.link("‹ Wróć") { mode = stopBack; host.build() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(ui.title(stopName))
        val net = Timetable.networkInMemory() ?: run { root.addView(parts.departuresView.noNetHint()); return }
        val codes = stopIds.mapNotNull { net.stopCode[it].takeIf { c -> c.isNotEmpty() } }
        root.addView(ui.hint((if (codes.isNotEmpty()) "Słupki: ${codes.joinToString(", ")} · " else "") + "dotknij linii, aby zobaczyć cały rozkład"), ui.lp(2))
        val now = System.currentTimeMillis()
        val deps = Planner.departures(net, stopIds, now, limit = 400, perPattern = 3, horizonMin = 180)
        val byKey = deps.groupBy { Planner.lineOf(net, it.pat) + "|" + net.patHead[it.pat] }
        val all = Planner.linesAt(net, stopIds)
            .sortedBy { byKey[it.line + "|" + it.head]?.firstOrNull()?.time ?: Long.MAX_VALUE }
        // linie bez odjazdów w ciągu 3 h zwinięte na dole (w nocy to większość — nie zaśmiecają listy)
        val active = all.filter { byKey[it.line + "|" + it.head]?.isNotEmpty() == true }
        val idle = all - active.toSet()
        val lines = if (idleOpen) active + idle else active
        val c = ui.card(8)
        if (all.isEmpty()) c.addView(ui.hint("Z tego przystanku nic nie odjeżdża (pętla końcowa?)."))
        else if (active.isEmpty()) c.addView(ui.hint("W ciągu 3 godzin nic stąd nie odjeżdża. Rozkład każdej linii zobaczysz poniżej."))
        for ((i, ld) in lines.withIndex()) {
            if (i > 0) c.addView(ui.divider())
            val row = ui.hbox().apply {
                minimumHeight = host.dp(56); setPadding(host.dp(4), host.dp(6), host.dp(4), host.dp(6)); background = ui.touchBg(Color.TRANSPARENT, 10)
                setOnClickListener { tableLine = ld; tableDay = 0; host.go("table") }
            }
            row.addView(ui.lineBadge(ld.line, ld.color, ld.tram))
            val mid = ui.vbox().apply { setPadding(host.dp(12), 0, host.dp(8), 0) }
            mid.addView(ui.text("→ ${ld.head}", 16f, Ui.FG, true, 1))
            val next = byKey[ld.line + "|" + ld.head].orEmpty().take(3)
            mid.addView(ui.text(if (next.isEmpty()) "brak odjazdów w ciągu 3 godzin" else next.joinToString("   ") { Format.hm(it.time) + if (it.live) "•" else "" }, 13f, Ui.DIM, lines = 1))
            row.addView(mid, ui.weight())
            next.firstOrNull()?.let { d ->
                row.addView(ui.text(host.waitText(d.time, now), 17f, if (d.live) Ui.GREEN else Ui.FG, true).apply { host.countdown(this, d.time) })
            }
            c.addView(row)
        }
        if (idle.isNotEmpty()) c.addView(ui.link((if (idleOpen) "▴ Ukryj" else "▾ Pozostałe linie") + " (${idle.size}) — teraz nie kursują", Ui.DIM) { idleOpen = !idleOpen; host.build() }
            .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(6))
        root.addView(c, ui.lp(12))
        root.addView(ui.hint("• = czas na żywo z opóźnieniem", Ui.DIM, 12f), ui.lp(6))
    }

    /** Klasyczna tablica: godziny × minuty dla jednej linii i kierunku, z zaznaczonym najbliższym kursem. */
    fun buildTable() {
        val ld = tableLine ?: run { mode = "stop"; buildStop(); return }
        root.addView(ui.link("‹ $stopName") { mode = "stop"; host.build() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        val head = ui.hbox()
        head.addView(ui.lineBadge(ld.line, ld.color, ld.tram, 20f))
        head.addView(ui.text("→ ${ld.head}", 20f, Ui.FG, true, 2).apply { setPadding(host.dp(12), 0, 0, 0) }, ui.weight())
        root.addView(head, ui.lp(6))
        root.addView(ui.hint("z przystanku $stopName"))
        val days = listOf("Dziś", "Jutro", "Pojutrze")
        root.addView(ui.segmented(days, tableDay) { tableDay = it; host.build() }, ui.lp(10))
        val net = Timetable.networkInMemory() ?: run { root.addView(parts.departuresView.noNetHint()); return }
        val (realDate, nowSec) = ServiceDay.at(System.currentTimeMillis())
        val date = ServiceDay.plannerDate(net, Geo.ymdShift(realDate, tableDay))
        val secs = Planner.dayTimetable(net, stopIds, ld.line, ld.head, date)
        if (secs.isEmpty()) { root.addView(ui.hint("Tego dnia ta linia nie kursuje w tym kierunku."), ui.lp(12)); return }
        val nextSec = if (tableDay == 0) secs.firstOrNull { it >= nowSec } else null
        val c = ui.card(10)
        val byHour = secs.groupBy { (it / 3600) }
        var nextRow: View? = null
        for ((h, list) in byHour.toSortedMap()) {
            val row = ui.hbox().apply { setPadding(0, host.dp(5), 0, host.dp(5)); gravity = Gravity.TOP }
            val past = tableDay == 0 && (h + 1) * 3600 <= nowSec
            row.addView(ui.text("%02d".format(h % 24), 18f, if (past) Ui.DIM else Ui.ACCENT, true).apply { minWidth = host.dp(40) })
            val mins = android.text.SpannableStringBuilder()
            for ((i, sec) in list.withIndex()) {
                if (i > 0) mins.append("   ")
                val st = mins.length
                mins.append("%02d".format((sec % 3600) / 60))
                when {
                    sec == nextSec -> {
                        mins.setSpan(android.text.style.ForegroundColorSpan(Ui.GREEN), st, mins.length, 0)
                        mins.setSpan(android.text.style.StyleSpan(Typeface.BOLD), st, mins.length, 0)
                        mins.setSpan(android.text.style.UnderlineSpan(), st, mins.length, 0)
                    }
                    tableDay == 0 && sec < nowSec -> mins.setSpan(android.text.style.ForegroundColorSpan(Ui.DIM), st, mins.length, 0)
                }
            }
            row.addView(ui.text(mins, 17f, Ui.FG), ui.weight())
            if (nextSec != null && nextSec / 3600 == h) nextRow = row
            c.addView(row)
        }
        root.addView(c, ui.lp(12))
        if (nextSec != null) {
            val nextMs = ServiceDay.msOf(realDate, nextSec)
            root.addView(ui.hint("Najbliższy: ${Format.hm(nextMs)} (zielony). Godziny po 23 to kursy nocne.", Ui.DIM, 12f), ui.lp(6))
            nextRow?.let { r -> host.scroll.post { host.scroll.smoothScrollTo(0, maxOf(0, r.top + c.top - host.dp(120))) } }
        }
    }

    /** „za ile”: poniżej minuty co do sekundy, potem w minutach, a po godzinie — godzina odjazdu. */
    /** Mapa na żywo z liniami i słupkami jednego z moich przystanków. */
    private fun openMap(g: Ztm.Group) {
        val lines = g.lines.ifEmpty {
            val st = Timetable.stops(a)
            g.stopIds.flatMap { id -> st[id]?.lines?.split(',', ' ')?.map { it.trim() } ?: emptyList() }.filter { it.isNotEmpty() }.distinct()
        }
        a.startActivity(VehicleMapActivity.intent(a, lines = lines, stops = g.stopIds))
    }

    fun delayText(delay: Int?, live: Boolean): Pair<String, Int> {
        if (!live || delay == null) return "rozkład" to Ui.DIM
        val m = Math.round(delay / 60f)
        return when {
            Math.abs(delay) < 45 -> "● o czasie" to Ui.GREEN
            m > 0 -> "● +$m min" to Ui.ORANGE
            else -> "● $m min" to Ui.GREEN
        }
    }

    private fun netDepRow(net: TransitNet, d: Planner.NetDep, now: Long, pre: String? = null): View {
        val row = ui.hbox().apply {
            setPadding(0, host.dp(7), 0, host.dp(7)); minimumHeight = host.dp(48); background = ui.touchBg(Color.TRANSPARENT, 10)
            setOnClickListener { rideTrip = d.trip; ridePos = d.pos; rideBase = d.sched - net.depAt(d.trip, d.pos) * 1000L; rideBack = mode; host.go("ride") }
        }
        row.addView(ui.lineBadge(Planner.lineOf(net, d.pat), Planner.colorOf(net, d.pat), Planner.isTram(net, d.pat)))
        val mid = ui.vbox().apply { setPadding(host.dp(10), 0, host.dp(6), 0) }
        mid.addView(ui.text("→ " + net.patHead[d.pat], 15f, if (d.canceled) Ui.DIM else Ui.FG, lines = 1))
        val sub = pre ?: DepartureBoard.netSub(net, d)
        if (sub.isNotEmpty()) mid.addView(ui.text(sub, 12f, Ui.DIM, lines = 1))
        row.addView(mid, ui.weight())
        val right = ui.vbox().apply { gravity = Gravity.END }
        right.addView(ui.text(host.waitText(d.time, now), 17f, if (d.live) Ui.GREEN else Ui.FG, true).apply { gravity = Gravity.END; host.countdown(this, d.time) })
        val (dt, dc) = delayText(d.delay, d.live)
        right.addView(ui.text(dt, 12f, dc).apply { gravity = Gravity.END })
        row.addView(right)
        return row
    }

    fun depRow(d: Ztm.Departure, now: Long, pre: String): View {
        val row = ui.hbox().apply {
            setPadding(0, host.dp(8), 0, host.dp(8)); minimumHeight = host.dp(48); background = ui.touchBg(Color.TRANSPARENT, 10)
            setOnClickListener { trackTrip = d.trip.id; trackStop = d.stopId; host.go("track") }
        }
        row.addView(ui.lineBadge(d.trip.line, Ztm.lineColor(d.trip), Ztm.isTram(d.trip)))
        val mid = ui.vbox().apply { setPadding(host.dp(10), 0, host.dp(6), 0) }
        mid.addView(ui.text(d.trip.head, 16f, if (d.canceled) Ui.DIM else Ui.FG, lines = 1))
        mid.addView(ui.text(pre.ifEmpty { Format.hm(d.sched) + " wg rozkładu" }, 12f, Ui.DIM, lines = 1))
        row.addView(mid, ui.weight())
        val right = ui.vbox().apply { gravity = Gravity.END }
        right.addView(ui.text(host.waitText(d.time, now), 18f, if (d.live) Ui.GREEN else Ui.FG, true).apply { gravity = Gravity.END; host.countdown(this, d.time) })
        val (dt, dc) = delayText(d.delay, d.live)
        right.addView(ui.text(dt, 12f, dc).apply { gravity = Gravity.END })
        row.addView(right)
        return row
    }
}
