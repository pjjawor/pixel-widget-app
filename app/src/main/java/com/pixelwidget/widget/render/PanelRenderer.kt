package com.pixelwidget.widget.render

import android.content.Context
import android.graphics.Paint
import com.pixelwidget.core.Format
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.domain.mochi.MochiBrain
import com.pixelwidget.widget.render.blocks.dayTemps
import com.pixelwidget.widget.render.blocks.mochiRoom
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object PanelRenderer {
    const val FRAMES = 4

    // ================= MOCHI (osobny widget) =================

    fun mochi(ctx: Context, cfg: Config, snap: Snapshot, wPx: Int, hPx: Int, density: Float): Drawn {
        val g = Px(ctx, cfg, wPx, hPx, density)
        g.background()
        mochiRoom(g, cfg, snap, g.dp(4f), g.dp(4f), g.W - g.dp(8f), g.H - g.dp(8f))
        if (cfg.showGear) g.gear()
        val bmp = g.finish()
        val scene = MochiBrain.decideFull(ctx, cfg, snap).first
        val frames = MochiFrames.render(ctx, cfg, snap, scene, wPx, hPx, density, true)
        return Drawn(bmp, null, frames, scene.intervalMs)
    }

    // ================= POGODA =================

    fun weather(ctx: Context, cfg: Config, snap: Snapshot, wPx: Int, hPx: Int, density: Float): Drawn {
        val g = Px(ctx, cfg, wPx, hPx, density)
        g.background()
        if (cfg.showGear) g.gear()
        val pad = g.dp(12f)
        val x = pad
        val y = pad
        val w = g.W - 2 * pad
        val h = g.H - 2 * pad
        val wx = snap.weather
        val s = g.dp(11.5f)
        g.text(g.ellipsize("⌖ ${cfg.city}", s, w * 0.6f), x, y, s, cfg.accentColor)
        if (wx == null) {
            g.text("Pobieranie pogody…", x, y + g.dp(24f), g.dp(14f), cfg.textColor)
            return Drawn(g.finish(), null, emptyList(), 0)
        }
        val compact = h < g.dp(100f)
        val topH = if (compact) h - g.cap(s) - g.dp(6f) else h * 0.48f
        val ty = y + g.cap(s) + g.dp(6f)
        val iconS = min(topH, w * 0.22f)
        g.weatherIcon(wx.code, wx.isDay, x, ty, iconS, fx = true)
        val tStr = Format.temp(wx.tempC, cfg.fahrenheit)
        val ts = g.fit(tStr, w * 0.26f, iconS * 0.72f / g.capRatio(true), g.dp(16f), true)
        val tw = g.text(tStr, x + iconS + g.dp(6f), ty + (iconS - g.cap(ts, true)) / 2, ts, cfg.textColor, big = true)
        // opis i szczegóły po prawej
        val dx = x + iconS + g.dp(14f) + tw
        val dw = x + w - dx
        var cy = ty + g.dp(2f)
        val lines = ArrayList<Pair<String, Int>>()
        lines += WeatherCodes.describe(wx.code) to cfg.accentColor
        if (cfg.showRain && wx.rainInMin == 0) lines += "☂ pada teraz" to 0xFF7AB8FF.toInt()
        else if (cfg.showRain && wx.rainInMin > 0) lines += "☂ deszcz za ${wx.rainInMin} min" to 0xFF7AB8FF.toInt()
        lines += "odczuwalna ${Format.temp(wx.feelsC, cfg.fahrenheit)} · ${Format.temp(wx.tMinC, cfg.fahrenheit)}/${Format.temp(wx.tMaxC, cfg.fahrenheit)}" to cfg.textColor
        lines += "wiatr ${wx.windKmh.roundToInt()} km/h · wilg. ${wx.humidity}%" to g.withAlpha(cfg.textColor, 190)
        if (cfg.showAir && wx.aqi >= 0) lines += "powietrze: ${WeatherRepo.airLabel(wx.aqi)}" to WeatherRepo.airColor(wx.aqi)
        if (wx.uvMax >= 3) lines += "UV max ${wx.uvMax.roundToInt()}" to 0xFFFFC043.toInt()
        for ((t, col) in lines) {
            if (cy + g.cap(s) > ty + topH + (if (compact) 0f else g.dp(4f))) break
            g.text(g.ellipsize(t, s, dw), dx, cy, s, col)
            cy += g.cap(s) + g.dp(6f)
        }
        if (compact) return Drawn(g.finish(), null, emptyList(), 0)
        // dół: godziny (lewa część) i dni (prawa część)
        val by = ty + topH + g.dp(8f)
        val bh = y + h - by
        g.rect(x, by - g.dp(4f), w, max(1f, g.dp(1f)), g.withAlpha(cfg.accent2Color, 120))
        val ls = g.dp(10.5f)
        // tyle kolumn, ile zmieści się bez stykania się napisów: połowa (z zapasem) na godziny, reszta na dni
        val fit = (w / (g.width("00:00", ls) + g.dp(5f))).toInt().coerceIn(2, 9)
        val hrs = wx.hourly.drop(1).take((fit + 1) / 2)
        val days = wx.days.drop(1).take(fit / 2)
        val n = hrs.size + days.size
        if (n == 0) return Drawn(g.finish(), null, emptyList(), 0)
        val cw = w / n
        val icon = min(cw * 0.6f, bh - g.cap(ls) * 2 - g.dp(12f))
        val dayNames = arrayOf("", "nd", "pn", "wt", "śr", "cz", "pt", "sb")
        for (i in 0 until n) {
            val cx = x + cw * i + cw / 2
            val label: String
            val code: Int
            val day: Boolean
            val tt: String
            val isDayCol = i >= hrs.size
            if (!isDayCol) {
                val sl = hrs[i]
                label = String.format(Locale.US, "%02d:00", sl.hour); code = sl.code; day = sl.isDay; tt = Format.temp(sl.tempC, cfg.fahrenheit)
            } else {
                val d = days[i - hrs.size]
                label = dayNames[d.dayOfWeek]; code = d.code; day = true; tt = g.dayTemps(d, cfg, ls, cw - g.dp(2f))
            }
            g.text(label, cx, by, ls, if (isDayCol) cfg.accentColor else g.withAlpha(cfg.textColor, 190), Paint.Align.CENTER)
            g.weatherIcon(code, day, cx - icon / 2, by + g.cap(ls) + g.dp(4f), icon)
            g.text(g.ellipsize(tt, ls, cw - g.dp(2f)), cx, by + g.cap(ls) + g.dp(8f) + icon, ls, cfg.textColor, Paint.Align.CENTER)
            if (i == hrs.size && i > 0) g.rect(x + cw * i - 0.5f, by, max(1f, g.dp(1f)), bh, g.withAlpha(cfg.accent2Color, 100))
        }
        return Drawn(g.finish(), null, emptyList(), 0)
    }
}
