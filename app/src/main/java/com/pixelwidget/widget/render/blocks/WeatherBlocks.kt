package com.pixelwidget.widget.render.blocks

import android.graphics.Paint
import com.pixelwidget.core.Format
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.data.weather.Day
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.domain.WeatherFacts
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.render.CellFn
import com.pixelwidget.widget.render.Px
import com.pixelwidget.widget.render.TextWrap
import com.pixelwidget.widget.render.opens
import com.pixelwidget.widget.render.runs
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

// Pogoda: teraz, godziny, dni, opady i ciekawostki.

/** Klocek „dni” otwiera od razu prognozę na kolejne dni. */
internal fun BlockScope.dailyTap(): CellFn = if (cfg.tapWeather == TapAction.WEATHER) opens { Screen.WEATHER.intent(ctx).putExtra(Extra.WEATHER_TAB, 1) } else runs(cfg.tapWeather)

internal fun BlockScope.weatherNow(rainElsewhere: Boolean = false) {
    val wx = snap.weather
    if (wx == null) { g.skeleton(x, y, w, h, 3, cfg.textColor); return }
    val compact = h < g.dp(56f)
    val iconS = min(if (compact) h else h * 0.58f, w * 0.38f)
    g.weatherIcon(wx.code, wx.isDay, x, y, iconS, fx = true)
    val tStr = Format.temp(wx.tempC, cfg.fahrenheit)
    val ts = min(g.fit(tStr, w - iconS - g.dp(6f), iconS * 0.8f / g.capRatio(true), g.dp(12f), true), g.dp(44f))
    g.text(tStr, x + iconS + g.dp(6f), y + (iconS - g.cap(ts, true)) / 2, ts, cfg.textColor, big = true)
    if (compact) return
    val s = g.font(11f, (h - iconS) * 0.3f / g.capRatio(false))
    var cy = y + iconS + g.dp(6f)
    // deszcz tylko raz: jeśli w widgecie jest klocek „Opady na 2 godziny”, tu zostaje sam opis pogody
    val rainHere = cfg.showRain && !rainElsewhere && wx.rainInMin >= 0
    val line1 = when {
        rainHere && wx.rainInMin == 0 -> "☂ pada teraz"
        rainHere && wx.rainInMin in 1..180 -> if (g.width("☂ deszcz za ${wx.rainInMin} min", s) <= w) "☂ deszcz za ${wx.rainInMin} min" else if (g.width("☂ za ${wx.rainInMin} min", s) <= w) "☂ za ${wx.rainInMin} min" else "☂ ${wx.rainInMin} min"
        else -> WeatherCodes.describe(wx.code)
    }
    g.text(g.ellipsize(line1, s, w), x, cy, s, if (rainHere && wx.rainInMin in 0..180) 0xFF7AB8FF.toInt() else cfg.accentColor)
    cy += g.cap(s) + g.dp(6f)
    if (cy + g.cap(s) <= y + h) {
        var tx = x
        tx += g.text("${Format.temp(wx.tMinC, cfg.fahrenheit)}/${Format.temp(wx.tMaxC, cfg.fahrenheit)}", tx, cy, s, g.withAlpha(cfg.textColor, 190)) + g.dp(6f)
        val aqiTxt = "AQI ${wx.aqi}"
        if (cfg.showAir && wx.aqi >= 0 && tx + g.dp(8f) + g.width(aqiTxt, s) <= x + w) {
            val col = WeatherRepo.airColor(wx.aqi)
            g.rect(tx, cy - g.dp(1f), g.dp(5f), g.cap(s) + g.dp(2f), col)
            g.text("AQI ${wx.aqi}", tx + g.dp(8f), cy, s, col)
        }
    }
}

internal fun BlockScope.hourly() {
    val wx = snap.weather ?: return
    val n = max(2, min(8, (w / g.dp(36f)).toInt()))
    val hrs = wx.hourly.drop(1).take(n)
    if (hrs.isEmpty()) return
    val cwid = w / hrs.size
    val ls = g.font(10.5f, h * 0.16f / g.capRatio(false))
    val icon = min(cwid * 0.66f, h - g.cap(ls) * 2 - g.dp(10f))
    for ((i, sl) in hrs.withIndex()) {
        val cx = x + cwid * i + cwid / 2
        g.text(String.format(Locale.US, "%02d", sl.hour), cx, y, ls, g.withAlpha(cfg.textColor, 190), Paint.Align.CENTER)
        g.weatherIcon(sl.code, sl.isDay, cx - icon / 2, y + g.cap(ls) + g.dp(4f), icon)
        val ty = y + g.cap(ls) + g.dp(7f) + icon
        g.text(Format.temp(sl.tempC, cfg.fahrenheit), cx, ty, ls, cfg.textColor, Paint.Align.CENTER)
        if (sl.pop >= 30 && ty + g.cap(ls) * 2 + g.dp(3f) <= y + h)
            g.text("${sl.pop}%", cx, ty + g.cap(ls) + g.dp(3f), ls * 0.85f, 0xFF7AB8FF.toInt(), Paint.Align.CENTER)
    }
}

internal fun BlockScope.days() {
    val wx = snap.weather ?: return
    val names = arrayOf("", "nd", "pn", "wt", "śr", "cz", "pt", "sb")
    val n = max(2, min(5, (w / g.dp(46f)).toInt()))
    val ds = wx.days.drop(1).take(n)
    if (ds.isEmpty()) return
    val cwid = w / ds.size
    val ls = g.font(10.5f, h * 0.16f / g.capRatio(false))
    val icon = min(cwid * 0.6f, h - g.cap(ls) * 2 - g.dp(10f))
    for ((i, d) in ds.withIndex()) {
        val cx = x + cwid * i + cwid / 2
        g.text(names[d.dayOfWeek], cx, y, ls, cfg.accentColor, Paint.Align.CENTER)
        g.weatherIcon(d.code, true, cx - icon / 2, y + g.cap(ls) + g.dp(4f), icon)
        g.text(g.dayTemps(d, cfg, ls, cwid - g.dp(2f)), cx, y + g.cap(ls) + g.dp(7f) + icon, ls, cfg.textColor, Paint.Align.CENTER)
    }
}

/** Opady co 15 minut na najbliższe 2 godziny: słupki + opis. */
internal fun BlockScope.rain() {
    val wx = snap.weather
    val s = g.font(11f, h * 0.22f / g.capRatio(false))
    val r = wx?.rain15 ?: emptyList()
    val title = when {
        wx == null -> "Opady: brak danych"
        wx.rainInMin == 0 -> {
            val stop = r.indexOfFirst { it < 0.1 }
            if (stop > 0) "Pada · przestanie za ~${stop * 15} min" else "Pada"
        }
        wx.rainInMin > 0 -> "Deszcz za ${wx.rainInMin} min"
        else -> "Bez opadów przez 2 h"
    }
    g.icon(ctx, "mi:water_drop", x, y - g.dp(1f), g.cap(s) + g.dp(3f), 0xFF7AB8FF.toInt())
    g.text(g.ellipsize(title, s, w - g.cap(s) - g.dp(6f)), x + g.cap(s) + g.dp(6f), y, s, cfg.textColor)
    val top = y + g.cap(s) + g.dp(6f)
    val bh = y + h - top - g.cap(s) - g.dp(4f)
    if (bh < g.dp(6f) || r.isEmpty()) return
    val n = min(9, r.size)
    val bw = w / n
    val maxV = max(1.0, r.take(n).maxOrNull() ?: 1.0)
    for (i in 0 until n) {
        val v = r[i]
        val fh = if (v < 0.05) max(1f, g.dp(1.5f)) else max(g.dp(3f), (bh * (v / maxV)).toFloat())
        g.rect(x + i * bw + bw * 0.15f, top + bh - fh, bw * 0.7f, fh, if (v < 0.05) g.withAlpha(cfg.textColor, 60) else 0xFF7AB8FF.toInt())
    }
    val ls = s * 0.85f
    for ((i, lbl) in listOf(0 to "teraz", 4 to "+1 h", 8 to "+2 h")) {
        if (i >= n) continue
        g.text(lbl, x + i * bw + bw / 2, top + bh + g.dp(3f), ls, g.withAlpha(cfg.textColor, 170), Paint.Align.CENTER)
    }
}

/**
 * Pogoda w skrócie: pilne na górze w kolorze akcentu, reszta zmienia się co minutę (kolejne ciekawostki),
 * żeby klocek nie był za każdym razem taki sam.
 */
internal fun BlockScope.weatherFacts() {
    val all = WeatherFacts.build(snap.weather, cfg.fahrenheit, snap.nowMs)
    val ts = g.font(10.5f, h * 0.16f / g.capRatio(false))
    val s = g.font(13f, h * 0.17f / g.capRatio(false))
    // nagłówek tylko wtedy, gdy pod nim zmieszczą się co najmniej dwie ciekawostki
    val withHead = h >= g.cap(ts) + g.dp(9f) + g.cap(s) * 3.2f
    var cy = y
    if (withHead) { g.text("Pogoda w skrócie", x, y, ts, cfg.accentColor); cy += g.cap(ts) + g.dp(9f) }
    else cy += max(0f, (h - g.cap(s) * 2.9f) / 2f).coerceAtMost(g.dp(4f))
    if (all.isEmpty()) { g.skeleton(x, cy, w, y + h - cy, 2, cfg.textColor); return }
    val urgent = all.filter { it.urgent }
    val rest = all.filterNot { it.urgent }
    val slots = max(1, ((y + h - cy + g.cap(s) * 0.85f) / (g.cap(s) * 1.85f)).toInt())
    val start = if (rest.isEmpty()) 0 else ((snap.nowMs / 60_000L) % rest.size).toInt()
    val shown = (urgent + List(rest.size) { rest[(start + it) % rest.size] }).take(slots)
    for (f in shown) {
        if (cy + g.cap(s) > y + h) break
        g.rect(x, cy + g.cap(s) * 0.25f, g.dp(3f), g.cap(s) * 0.6f, if (f.urgent) cfg.accentColor else g.withAlpha(cfg.textColor, 120))
        val col = if (f.urgent) cfg.accentColor else cfg.textColor
        // zawija się do wolnych wierszy zamiast ucinać; w wąskim klocku lepiej jedna cała informacja niż trzy ucięte
        val lines = TextWrap.wrap({ t -> g.width(t, s) }, f.text, w - g.dp(9f), max(1, ((y + h - cy) / (g.cap(s) * 1.7f)).toInt()).coerceAtMost(3))
        for (l in lines) { g.text(l, x + g.dp(9f), cy, s, col); cy += g.cap(s) * 1.7f }
        cy += g.cap(s) * 0.15f
    }
}

/** Zakres dnia „10°/2°”; gdy się nie mieści — samo maksimum zamiast uciętego napisu. */
internal fun Px.dayTemps(d: Day, cfg: Config, size: Float, maxW: Float): String {
    val max = Format.temp(d.maxC, cfg.fahrenheit)
    val both = "$max/${Format.temp(d.minC, cfg.fahrenheit)}"
    return if (width(both, size) <= maxW) both else max
}
