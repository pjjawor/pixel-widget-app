package com.pixelwidget.widget.render.blocks

import android.content.Intent
import android.graphics.Paint
import com.pixelwidget.core.Colors
import com.pixelwidget.core.GeoFix
import com.pixelwidget.data.transit.Departures
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.render.TextWrap
import com.pixelwidget.widget.render.opens
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Odjazdy komunikacji miejskiej.

/** Zawsze świeży ekran (CLEAR_TASK), żeby nie wracał poprzedni stan wyszukiwarki. */
private fun BlockScope.transit(): Intent = Screen.TRANSIT.intent(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

/** Wiersz otwiera swój kurs, 📍 — przystanki w pobliżu, reszta — wyszukiwarkę połączeń. */
internal fun BlockScope.departures() {
    val drawn = departuresBlock()
    val plan = opens { transit().putExtra(Extra.TRANSIT_TAB, "plan") }
    tapAll(plan)
    // wiersz bierze każdą kratkę, którą pokrywa w większości
    for (r in rows()) {
        val top = r * grid.ch; val bottom = top + grid.ch
        fun covered(row: DepRow) = minOf(bottom, row.mid + row.h / 2) - maxOf(top, row.mid - row.h / 2)
        val row = drawn.rows.maxByOrNull { covered(it) }?.takeIf { covered(it) >= grid.ch * 0.4f } ?: continue
        val dep = row.dep; val net = row.net
        tapRow(r, when {
            dep != null -> opens { transit().putExtra(Extra.TRIP, dep.trip.id).putExtra(Extra.STOP, dep.stopId) }
            net != null -> opens { transit().putExtra(Extra.RIDE_TRIP, net.trip).putExtra(Extra.RIDE_POS, net.pos).putExtra(Extra.RIDE_SCHED, net.sched) }
            else -> continue
        })
    }
    // przyciski w prawym górnym rogu: 🧭 wyszukiwarka, 📍 w pobliżu
    val row = (drawn.pinY / grid.ch).toInt().coerceIn(b.y, b.y + b.h - 1)
    fun column(px: Float) = (px / grid.cw).toInt().coerceIn(b.x, b.x + b.w - 1)
    val pin = column(drawn.pinX); val from = column(drawn.planX)
    val nearby = opens { transit().putExtra(Extra.NEARBY, true) }
    for (c in pin until b.x + b.w) tapCell(c, row, nearby)
    for (c in from until maxOf(from + 1, pin)) tapCell(c, row, plan)
}

/** Wynik rysowania odjazdów: wiersze (środek, odjazd z moich przystanków albo null = „w pobliżu”) i miejsca przycisków. */
/** Wiersz w widgecie: środek (y) i to, co otwiera znacznik › (odjazd z moich przystanków albo kurs z „w pobliżu”). */
private class DepRow(val mid: Float, val h: Float, val dep: Ztm.Departure?, val net: Planner.NetDep?)

private class DepRows(val rows: List<DepRow>, val pinX: Float, val pinY: Float, val planX: Float)

/** Wiersz odjazdu: znaczek linii, kierunek, czas (zielony = na żywo) i opóźnienie. */
private fun BlockScope.depLine(x: Float, w: Float, mid: Float, s: Float, rowH: Float, line: String, color: Int, tram: Boolean, head: String, wait: String, delay: String?, live: Boolean, canceled: Boolean, chevron: Boolean = true) {
    // znacznik › po prawej: „dotknij wiersza, żeby zobaczyć ten kurs” (nagłówek i tło otwierają wyszukiwarkę)
    val chW = if (chevron) g.dp(14f) else 0f
    if (chevron) {
        val cs = s * 0.95f
        g.card(x + w - chW + g.dp(2f), mid - g.cap(cs) / 2 - g.dp(4f), chW - g.dp(2f), g.cap(cs) + g.dp(8f), g.withAlpha(cfg.textColor, 34), null, if (g.pixel) 0f else g.dp(5f))
        g.text("›", x + w - chW / 2 + g.dp(1f), mid - g.cap(cs) / 2, cs, cfg.accentColor, Paint.Align.CENTER)
    }
    @Suppress("NAME_SHADOWING") val w = w - chW - (if (chevron) g.dp(4f) else 0f)
    val bs = s * 0.92f
    val bw = max(g.width("000", bs, true), g.width(line, bs, true)) + g.dp(10f)
    val bh = min(rowH - g.dp(5f), g.cap(bs) + g.dp(10f))
    g.card(x, mid - bh / 2, bw, bh, color, null, if (g.pixel) 0f else g.dp(if (tram) 4f else 9f))
    g.text(g.ellipsize(line, bs, bw - g.dp(4f), true), x + bw / 2, mid - g.cap(bs, true) / 2, bs, Colors.onColor(color), Paint.Align.CENTER, big = true)
    val ww = g.width(wait, s, true)
    val timeCol = if (canceled) g.withAlpha(cfg.textColor, 120) else if (live) okCol else cfg.textColor
    g.text(wait, x + w, mid - g.cap(s, true) / 2, s, timeCol, Paint.Align.RIGHT, big = true)
    var rightUsed = ww
    if (delay != null) {
        val ds = s * 0.72f
        val dw = g.width(delay, ds)
        g.text(delay, x + w - ww - g.dp(5f), mid - g.cap(ds) / 2, ds, if (delay.startsWith("+")) warnCol else okCol, Paint.Align.RIGHT)
        rightUsed += dw + g.dp(5f)
    }
    val hx = x + bw + g.dp(7f)
    val hw = w - bw - g.dp(7f) - rightUsed - g.dp(7f)
    if (hw > g.dp(20f)) g.text(g.ellipsize(head, s, hw), hx, mid - g.cap(s) / 2, s, if (canceled) g.withAlpha(cfg.textColor, 120) else cfg.textColor, strike = canceled)
}

/**
 * Odjazdy ZTM: najbliższy przystanek (z ostatniej dokładnej pozycji, gdy włączone) i moje przystanki.
 * W nagłówku przycisk 📍 (przystanki w pobliżu z GPS) i 🧭 (wyszukiwarka połączeń).
 */
private fun BlockScope.departuresBlock(): DepRows {
    val out = ArrayList<DepRow>()
    val groups = MyStops.all(ctx)
    val ts = g.font(10.5f, h * 0.12f / g.capRatio(false))
    val now = System.currentTimeMillis()
    // najbliższy przystanek: sieć wczytana w pamięci + pozycja nie starsza niż 45 min
    val net = if (MyStops.widgetNearby(ctx)) (Timetable.networkInMemory() ?: if (Timetable.hasNetwork(ctx)) Timetable.network(ctx) else null) else null
    val fix = if (net != null) (try { GeoFix.quick(ctx, 20 * 60_000L, 150f) } catch (_: Throwable) { null } ?: GeoFix.saved(ctx, 45 * 60_000L)) else null
    // najbliższy przystanek — chyba że to jeden z moich (wtedy i tak jest niżej)
    val near = if (net != null && fix != null) Planner.nearbyStops(net, fix.lat, fix.lon, 700.0, 1).firstOrNull()?.takeIf { n -> groups.none { it.name == n.first } } else null
    // przyciski w nagłówku: 🧭 wyszukiwarka i 📍 w pobliżu (ikony, ok. 1,5 wysokości tekstu)
    val iconS = g.cap(ts) + g.dp(5f)
    val pinW = iconS * 2 + g.dp(14f)
    val pinX = x + w - pinW
    g.icon(ctx, "mi:directions", x + w - iconS * 2 - g.dp(10f), y - g.dp(2.5f), iconS, cfg.accentColor)
    g.icon(ctx, "mi:my_location", x + w - iconS, y - g.dp(2.5f), iconS, cfg.accentColor)
    if (groups.isEmpty() && near == null) {
        g.text("Odjazdy ZTM", x, y, ts, cfg.accentColor)
        val s = g.font(12f, h * 0.15f / g.capRatio(false))
        val msg = when {
            !Timetable.isDownloaded(ctx) -> "Dotknij, by pobrać rozkład — pokażę odjazdy na żywo i połączenia."
            else -> "Dotknij 📍, by zobaczyć przystanki w pobliżu, albo dodaj swoje przystanki."
        }
        val lines = TextWrap.wrap({ t -> g.width(t, s) }, msg, w, 3)
        var cy = y + g.cap(ts) + g.dp(10f)
        for (l in lines) { g.text(l, x, cy, s, cfg.textColor); cy += g.cap(s) * 1.8f }
        return DepRows(out, x + w - iconS - g.dp(4f), y, pinX)
    }
    val live = LiveData.age() in 0..150_000L
    val s = g.font(13f, h * 0.1f / g.capRatio(false))
    val rowH = max(g.cap(s) * 2.3f, g.dp(24f))
    var cy = y
    val sections = (if (near != null) 1 else 0) + groups.size
    var first = true
    fun headerLine(name: String) {
        val liveTxt = if (live) "● na żywo" else "rozkład"
        val reserve = if (first) pinW + g.dp(6f) else 0f
        val lw = g.width(liveTxt, ts)
        g.text(g.ellipsize(name, ts, w - lw - reserve - g.dp(8f)), x, cy, ts, cfg.accentColor)
        g.text(liveTxt, x + w - reserve, cy, ts, if (live) okCol else g.withAlpha(cfg.textColor, 150), Paint.Align.RIGHT)
        cy += g.cap(ts) + g.dp(7f)
        first = false
    }
    fun perFor(isLast: Boolean): Int {
        val room = ((y + h - cy) / rowH).toInt()
        return if (sections > 1) maxOf(1, minOf(room, if (isLast) room else maxOf(2, room / sections))) else room
    }
    if (near != null && net != null) {
        val (name, ids, m) = near
        val walk = Math.ceil(Planner.walkSec(m, Planner.loadOpts(ctx).walkSpeed) / 60.0).toInt().coerceAtLeast(1)
        val full = "$name · $walk min pieszo"
        headerLine(if (g.width(full, ts) + g.width("● na żywo", ts) + pinW + g.dp(14f) <= w) full else name)
        val per = perFor(groups.isEmpty())
        val deps = Planner.departures(net, ids, now, per, 1)
        if (deps.isEmpty()) { g.text(g.ellipsize("Brak odjazdów do 90 min", s, w), x, cy + (rowH - g.cap(s)) / 2, s, g.withAlpha(cfg.textColor, 160)); cy += rowH }
        for (d in deps) {
            if (cy + rowH > y + h + g.dp(1f)) break
            val mid = cy + rowH / 2
            val m2 = ((d.time - now) / 60_000L).toInt()
            val wait = when { m2 <= 0 -> "teraz"; m2 < 60 -> "$m2 min"; else -> android.text.format.DateFormat.format("HH:mm", d.time).toString() }
            val dl = d.delay?.let { v -> val mm = Math.round(v / 60f); when { abs(v) < 45 -> null; mm > 0 -> "+$mm"; else -> "$mm" } }
            depLine(x, w, mid, s, rowH, Planner.lineOf(net, d.pat), Planner.colorOf(net, d.pat), Planner.isTram(net, d.pat), net.patHead[d.pat], wait, dl, d.live, d.canceled)
            out += DepRow(mid, rowH, null, d)
            cy += rowH
        }
        cy += g.dp(4f)
    }
    for (grp in groups) {
        if (cy + g.cap(ts) + rowH > y + h + g.dp(2f)) break
        headerLine(grp.name)
        val per = perFor(grp === groups.last())
        val deps = Departures.next(ctx, grp, now, per)
        if (deps.isEmpty()) {
            if (Timetable.index(ctx) == null) g.skeleton(x, cy, w, rowH * 3, 3, cfg.textColor)
            else g.text(g.ellipsize("Brak odjazdów do 2 h", s, w), x, cy + (rowH - g.cap(s)) / 2, s, g.withAlpha(cfg.textColor, 190))
            cy += rowH
        }
        for (d in deps) {
            if (cy + rowH > y + h + g.dp(1f)) break
            val mid = cy + rowH / 2
            depLine(x, w, mid, s, rowH, d.trip.line, Ztm.lineColor(d.trip), Ztm.isTram(d.trip), d.trip.head, Ztm.fmtWait(d, now), Ztm.fmtDelay(d), d.live, d.canceled)
            out += DepRow(mid, rowH, d, null)
            cy += rowH
        }
        cy += g.dp(4f)
    }
    return DepRows(out, x + w - iconS - g.dp(4f), y, pinX)
}
