package com.pixelwidget.widget.render.blocks

import android.content.Context
import android.graphics.Paint
import com.pixelwidget.core.Format
import com.pixelwidget.data.calendar.Calendars
import com.pixelwidget.data.calendar.Ev
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Nav
import com.pixelwidget.widget.render.opens
import com.pixelwidget.widget.render.sends
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Plan dnia i tydzień.

/** Komórka trafiona w wydarzenie otwiera to wydarzenie, reszta — kalendarz. */
internal fun BlockScope.agenda() {
    val rows = agendaBlock()
    tapAll(if (snap.calendarAllowed) opens { Calendars.todayIntent() } else opens { Nav.widgetSettings(ctx, widgetId).putExtra(Extra.ASK, "calendar") })
    for (r in rows()) rows.firstOrNull { abs(it.first - (r + 0.5f) * grid.ch) < grid.ch * 0.5f }?.let { (_, ev) -> tapRow(r, opens { Calendars.openEvent(ev) }) }
}

/** Plan: wydarzenia pogrupowane po dniach. Zwraca środki wierszy (logicznie) z wydarzeniami. */
private fun BlockScope.agendaBlock(): List<Pair<Float, Ev>> {
    val out = ArrayList<Pair<Float, Ev>>()
    val hs = g.font(12f, h * 0.3f / g.capRatio(false))
    g.icon(ctx, "mi:event", x, y - g.dp(1.5f), g.cap(hs) + g.dp(3f), cfg.accentColor)
    g.text("Plan", x + g.cap(hs) + g.dp(7f), y, hs, cfg.accentColor)
    var cy = y + g.cap(hs) + g.dp(8f)
    val s = g.font(11.5f, h * 0.22f / g.capRatio(false))
    val rowH = g.cap(s) + g.dp(8f)
    if (!snap.calendarAllowed) {
        g.text(g.ellipsize("Dotknij, by pokazać kalendarz", s, w), x, cy, s, cfg.textColor)
        return out
    }
    val evs = snap.events
    if (evs.isEmpty()) {
        g.text("Wolne! ♥ Brak wydarzeń", x, cy, s, g.withAlpha(cfg.textColor, 190))
        return out
    }
    val today = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
    val timeW = g.width(if (cfg.use24h) "00:00" else "00:00 pm", s) + g.dp(8f)
    var lastDay = -1
    for (ev in evs) {
        val ec = Calendar.getInstance().apply { timeInMillis = ev.begin }
        val dd = ec.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR) + 365 * (ec.get(Calendar.YEAR) - today.get(Calendar.YEAR))
        val dayKey = ec.get(Calendar.YEAR) * 1000 + ec.get(Calendar.DAY_OF_YEAR)
        if (dayKey != lastDay && dd > 0) {
            if (cy + g.cap(s) * 2 + g.dp(8f) > y + h) break
            val lbl = when (dd) { 1 -> "Jutro"; else -> SimpleDateFormat("EEEE, d MMM", g.locale).format(Date(ev.begin)) }
            g.text(lbl, x, cy, s * 0.9f, cfg.accentColor)
            cy += g.cap(s) + g.dp(6f)
        }
        lastDay = dayKey
        if (cy + g.cap(s) > y + h) break
        val col = if (ev.color != 0) (ev.color or 0xFF000000.toInt()) else cfg.accent2Color
        val barH = if (!ev.allDay && w - timeW - g.dp(8f) < max(g.dp(64f), w * 0.42f)) g.cap(s * 0.8f) + g.dp(4f) + g.cap(s) else g.cap(s)
        g.rect(x, cy - g.dp(1.5f), max(1f, g.dp(3f)), barH + g.dp(3f), col)
        val soon = !ev.allDay && ev.begin - snap.nowMs in 0..3_600_000L
        val now = !ev.allDay && ev.begin <= snap.nowMs && ev.end > snap.nowMs
        val tStr = when { ev.allDay -> "cały dzień"; now -> "teraz"; else -> Format.clock(ev.begin, cfg.use24h) }
        val tx = x + g.dp(8f)
        // szeroka czcionka: godzina nad tytułem, żeby tytuł miał całą szerokość
        val stacked = w - timeW - g.dp(8f) < max(g.dp(64f), w * 0.42f)
        val rowTop = cy
        if (ev.allDay) {
            g.text(g.ellipsize(ev.title, s, w - g.dp(8f)), tx, cy, s, cfg.textColor)
        } else if (stacked) {
            val ts2 = s * 0.8f
            if (cy + g.cap(ts2) + g.dp(4f) + g.cap(s) > y + h) break
            g.text(tStr, tx, cy, ts2, if (soon || now) soonCol else g.withAlpha(cfg.textColor, 190))
            cy += g.cap(ts2) + g.dp(4f)
            g.text(g.ellipsize(ev.title, s, w - g.dp(8f)), tx, cy, s, cfg.textColor)
        } else {
            g.text(tStr, tx, cy, s, if (soon || now) soonCol else g.withAlpha(cfg.textColor, 190))
            g.text(g.ellipsize(ev.title + if (ev.location.isNotBlank() && w > g.dp(200f)) " · ${ev.location}" else "", s, w - timeW - g.dp(8f)), tx + timeW, cy, s, cfg.textColor)
        }
        out.add((rowTop + cy + g.cap(s)) / 2 to ev)
        cy += rowH
    }
    return out
}

/** Kolumna = dzień; nagłówek: ‹ poprzedni tydzień, środek bieżący, › następny. */
internal fun BlockScope.week() {
    val start = weekBlock()
    val days = Array(7) { day -> opens { Calendars.openDay(start + day * 24L * 3600_000L + 9 * 3600_000L) } }
    val prev = sends("week", "-1"); val next = sends("week", "+1"); val now = sends("week", "0")
    val side = max(1, b.w / 4)
    for (r in rows()) for (c in b.x until b.x + b.w) tapCell(c, r, when {
        r >= b.y + Layouts.FINE -> days[(((c - b.x) + 0.5f) / b.w * 7f).toInt().coerceIn(0, 6)]
        c < b.x + side -> prev
        c >= b.x + b.w - side -> next
        else -> now
    })
}

/** Tydzień: 7 kolumn z wydarzeniami w kolorach kalendarzy, strzałki ‹ › zmieniają tydzień. */
private fun BlockScope.weekBlock(): Long {
    val off = if (widgetId > 0) ctx.getSharedPreferences(Config.widgetPrefs(widgetId), Context.MODE_PRIVATE).getInt("weekOffset", 0) else 0
    val cal = Calendar.getInstance(Format.PL).apply {
        timeInMillis = snap.nowMs
        firstDayOfWeek = Calendar.MONDAY
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        while (get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) add(Calendar.DAY_OF_YEAR, -1)
        add(Calendar.WEEK_OF_YEAR, off)
    }
    val start = cal.timeInMillis
    val endCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 7) }
    val end = endCal.timeInMillis
    val hs = g.font(12f, h * 0.12f / g.capRatio(false))
    val last = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }
    val range = if (cal.get(Calendar.MONTH) == last.get(Calendar.MONTH))
        "${cal.get(Calendar.DAY_OF_MONTH)}–${SimpleDateFormat("d MMM", g.locale).format(last.time)}"
    else "${SimpleDateFormat("d MMM", g.locale).format(cal.time)} – ${SimpleDateFormat("d MMM", g.locale).format(last.time)}"
    val title = "$range · tydz. ${cal.get(Calendar.WEEK_OF_YEAR)}" + if (off == 0) "" else if (off > 0) " (+$off)" else " ($off)"
    g.text("‹", x, y, hs * 1.2f, cfg.accentColor)
    g.text("›", x + w, y, hs * 1.2f, cfg.accentColor, Paint.Align.RIGHT)
    g.text(g.ellipsize(title, hs, w - g.dp(40f)), x + w / 2, y, hs, cfg.textColor, Paint.Align.CENTER)
    if (!snap.calendarAllowed) {
        g.text("Dotknij ustawień, by pokazać kalendarz", x, y + g.cap(hs) + g.dp(12f), hs * 0.9f, cfg.textColor)
        return start
    }
    val evs = Calendars.query(ctx, start, end, 80)
    val top = y + g.cap(hs) + g.dp(8f)
    val colW = w / 7f
    val ds = g.font(10.5f, colW * 0.32f / g.capRatio(false))
    val names = arrayOf("pn", "wt", "śr", "cz", "pt", "sb", "nd")
    val todayKey = Calendar.getInstance().let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
    val es = g.font(9.5f, colW * 0.24f / g.capRatio(false))
    val chipH = g.cap(es) * 2 + g.dp(6f)
    for (d in 0 until 7) {
        val dc = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, d) }
        val cx = x + colW * d
        val isToday = dc.get(Calendar.YEAR) * 1000 + dc.get(Calendar.DAY_OF_YEAR) == todayKey
        val headH = g.cap(ds) * 2 + g.dp(8f)
        if (isToday) g.card(cx + g.dp(1f), top - g.dp(2f), colW - g.dp(2f), headH, cfg.accentColor, null, g.dp(6f))
        val tc = if (isToday) (if (g.lum(cfg.accentColor) > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt()) else g.withAlpha(cfg.textColor, 190)
        g.text(names[d], cx + colW / 2, top + g.dp(1f), ds, tc, Paint.Align.CENTER)
        g.text(dc.get(Calendar.DAY_OF_MONTH).toString(), cx + colW / 2, top + g.cap(ds) + g.dp(4f), ds, if (isToday) tc else cfg.textColor, Paint.Align.CENTER, big = true)
        if (d > 0) g.rect(cx, top + headH, max(1f, g.dp(0.8f)), y + h - top - headH, g.withAlpha(cfg.textColor, 30))
        // wydarzenia dnia
        val dayStart = dc.timeInMillis
        val dayEnd = dayStart + 24L * 3600_000L
        val list = evs.filter { it.begin < dayEnd && it.end > dayStart }
        var ey = top + headH + g.dp(4f)
        var shown = 0
        for (ev in list) {
            if (ey + chipH > y + h) break
            val col = if (ev.color != 0) (ev.color or 0xFF000000.toInt()) else cfg.accent2Color
            g.card(cx + g.dp(1.5f), ey, colW - g.dp(3f), chipH, g.withAlpha(col, 210), null, g.dp(3f))
            val fg = if (g.lum(col) > 0.62f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt()
            val line1 = if (ev.allDay) "" else SimpleDateFormat("H:mm", g.locale).format(Date(ev.begin))
            g.text(g.ellipsize(if (line1.isEmpty()) ev.title else line1, es, colW - g.dp(5f)), cx + g.dp(3f), ey + g.dp(2.5f), es, fg)
            g.text(g.ellipsize(if (line1.isEmpty()) "" else ev.title, es, colW - g.dp(5f)), cx + g.dp(3f), ey + g.cap(es) + g.dp(4.5f), es, fg)
            ey += chipH + g.dp(3f)
            shown++
        }
        if (list.size > shown) g.text("+${list.size - shown}", cx + colW / 2, min(ey, y + h - g.cap(es)), es, cfg.accentColor, Paint.Align.CENTER)
    }
    return start
}
