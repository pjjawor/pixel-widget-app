package com.pixelwidget.widget.render.blocks

import android.graphics.Paint
import com.pixelwidget.core.Format
import com.pixelwidget.data.calendar.Calendars
import com.pixelwidget.domain.WeatherFacts
import com.pixelwidget.widget.render.ClockPlacement
import com.pixelwidget.widget.render.TextWrap
import com.pixelwidget.widget.render.opens
import com.pixelwidget.widget.render.runs
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.max
import kotlin.math.min

// Zegar i kartka z kalendarza.

private fun greeting(hour: Int): String = when (hour) {
    in 5..9 -> "Dzień dobry!"
    in 10..17 -> "Miłego dnia!"
    in 18..21 -> "Dobry wieczór!"
    else -> "Dobranoc…"
}

/** Zegar: sam przelicza swoje położenie, bo na pulpicie godzinę może rysować system ([nativeClock]). */
internal fun BlockScope.clock(nativeClock: Boolean): ClockPlacement? {
    tapAll(runs(cfg.tapClock))
    return clockBlock(nativeClock)
}

private fun BlockScope.clockBlock(nativeClock: Boolean): ClockPlacement? {
    val cal = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
    val dateFmt = if (cfg.dateFull) "EEEE, d MMMM" else "EEE, d MMM"
    val scaleF = cfg.clockScale / 100f
    val tSize = min(g.fit("00:00", w, h * 0.55f * scaleF / g.capRatio(true), g.dp(14f), true), g.dp(90f) * scaleF)
    val dSize = min(g.fit("środa, 30 września", w, g.dp(16f), g.dp(9f)), max(g.dp(9f), tSize * 0.36f))
    val sSize = min(g.dp(12f), dSize)
    var cy = y
    var placement: ClockPlacement? = null
    val showDate = cfg.showDate && cy + g.cap(tSize, true) + g.dp(8f) + g.cap(dSize) <= y + h + 1
    if (nativeClock) {
        val tp = g.clockPos(x, cy, tSize, true)
        cy += g.cap(tSize, true) + g.dp(9f)
        val dp = g.clockPos(x, cy, dSize, false)
        placement = ClockPlacement(tSize * g.scale, tp[0], tp[1], if (cfg.use24h) "HH:mm" else "h:mm", cfg.textColor,
            showDate, dSize * g.scale, dp[0], dp[1], dateFmt, cfg.accentColor)
    } else {
        g.text(SimpleDateFormat(if (cfg.use24h) "HH:mm" else "h:mm", g.locale).format(Date(snap.nowMs)), x, cy, tSize, cfg.textColor, big = true)
        cy += g.cap(tSize, true) + g.dp(9f)
        if (showDate) g.text(g.ellipsize(SimpleDateFormat(dateFmt, g.locale).format(Date(snap.nowMs)), dSize, w), x, cy, dSize, cfg.accentColor)
    }
    if (showDate) cy += g.cap(dSize) + g.dp(8f)
    // zamiast stałego „Miłego dnia!”: zmieniająca się co minutę ciekawostka z prognozy (pilne częściej)
    if (cy + g.cap(sSize) <= y + h) {
        // tylko te, które mieszczą się w całości (w jednym albo dwóch wierszach) — nic nie jest ucinane
        val rows = if (cy + g.cap(sSize) * 2.6f + (if (cfg.showAlarm && snap.alarmAt > 0) g.cap(sSize) + g.dp(7f) else 0f) <= y + h) 2 else 1
        fun lines(t: String) = TextWrap.wrap({ q -> g.width(q, sSize) }, t, w, 4)
        val fits = WeatherFacts.build(snap.weather, cfg.fahrenheit, snap.nowMs).filter { f -> lines(f.text).let { l -> l.size <= rows && l.none { q -> q.endsWith("…") } } }
        val fact = WeatherFacts.current(fits, snap.nowMs)
        val out = lines(fact?.text ?: greeting(cal.get(Calendar.HOUR_OF_DAY)))
        if (out.size <= rows && out.none { it.endsWith("…") }) {
            for (q in out) { g.text(q, x, cy, sSize, if (fact?.urgent == true) cfg.accentColor else g.withAlpha(cfg.textColor, 215)); cy += g.cap(sSize) * 1.6f }
            cy += g.dp(7f) - g.cap(sSize) * 0.6f
        }
    }
    if (cfg.showAlarm && snap.alarmAt > 0 && cy + g.cap(sSize) <= y + h) {
        g.icon(ctx, "mi:alarm", x, cy - g.dp(1.5f), g.cap(sSize) + g.dp(3f), cfg.accentColor)
        val same = Calendar.getInstance().apply { timeInMillis = snap.alarmAt }.get(Calendar.DAY_OF_YEAR) == cal.get(Calendar.DAY_OF_YEAR)
        val t = (if (same) "" else SimpleDateFormat("EEE ", g.locale).format(Date(snap.alarmAt))) + Format.clock(snap.alarmAt, cfg.use24h)
        g.text(t, x + g.cap(sSize) + g.dp(7f), cy, sSize, cfg.textColor)
    }
    return placement
}

internal fun BlockScope.date() {
    if (card.height() < g.dp(62f)) dateLine() else dateBlock(card.left, card.top, card.width(), card.height())
    tapAll(opens { Calendars.todayIntent() })
}

/** Niski klocek: „czw. 24 gru” w jednej linii zamiast całej kartki. */
private fun BlockScope.dateLine() {
    val text = listOf("EEE d MMM", "d MMM", "d").map { SimpleDateFormat(it, g.locale).format(Date(snap.nowMs)) }
    val size = min(h / g.capRatio(false), g.dp(18f))
    val shown = text.firstOrNull { g.width(it, size) <= w } ?: text.last()
    g.text(shown, x + w / 2, y + (h - g.cap(size)) / 2, size, cfg.accentColor, Paint.Align.CENTER)
}

/** Kartka z kalendarza: pasek z dniem tygodnia, duża liczba, miesiąc. */
private fun BlockScope.dateBlock(x: Float, y: Float, w: Float, h: Float) {
    val d = Date(snap.nowMs)
    val band = h * 0.26f
    g.card(x, y, w, h, g.withAlpha(cfg.textColor, if (g.lum(cfg.bgColor) < 0.5f) 22 else 40), if (g.pixel) cfg.accentColor else null, if (g.pixel) 0f else g.dp(4f + cfg.radius * 6f))
    g.rect(x + (if (g.pixel) 2f else 0f), y + (if (g.pixel) 2f else 0f), w - (if (g.pixel) 4f else 0f), band, cfg.accentColor)
    val ws = g.font(12f, band * 0.5f / g.capRatio(false))
    g.text(SimpleDateFormat("EEEE", g.locale).format(d).let { g.ellipsize(it, ws, w - g.dp(6f)) }, x + w / 2, y + (band - g.cap(ws)) / 2, ws, g.lum(cfg.accentColor).let { if (it > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt() }, Paint.Align.CENTER)
    val num = SimpleDateFormat("d", g.locale).format(d)
    val ns = g.fit(num, w * 0.7f, (h - band) * 0.5f / g.capRatio(true), g.dp(14f), true)
    g.text(num, x + w / 2, y + band + (h - band) * 0.18f, ns, cfg.textColor, Paint.Align.CENTER, big = true)
    val month = SimpleDateFormat("LLLL", g.locale).format(d)
    val ms = min(g.font(11f, (h - band) * 0.16f / g.capRatio(false)), g.fit(month, w - g.dp(8f), g.dp(14f), g.dp(7f)))
    g.text(month, x + w / 2, y + h - ms * 0.72f - g.dp(7f), ms, cfg.accentColor, Paint.Align.CENTER)
}
