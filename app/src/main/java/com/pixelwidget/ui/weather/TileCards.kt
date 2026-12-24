package com.pixelwidget.ui.weather

import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.core.Format
import com.pixelwidget.data.settings.WxUi
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.data.weather.WxDetail
import com.pixelwidget.ui.weather.views.CompassView
import com.pixelwidget.ui.weather.views.MoonView
import com.pixelwidget.ui.weather.views.ScaleView
import com.pixelwidget.ui.weather.views.SunArcView
import com.pixelwidget.ui.weather.views.WxTheme.CARD
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.TXT
import kotlin.math.roundToInt

/** Kafelki „Warunki teraz”. */
class TileCards(host: WeatherActivity) : WeatherPart(host) {
    fun tiles(d: WxDetail, now: Long) {
        root.addView(tv("WARUNKI TERAZ", 12f, MUTED, bold = true).apply { letterSpacing = 0.07f; setPadding(dpi(6), dpi(20), 0, 0) })
        val c = parts.summaryCards.currentOf(d, now)
        val today = d.days.firstOrNull()
        val dayStart = today?.t ?: d.hours.first().t
        val grid = GridLayout(a).apply { columnCount = 2 }
        fun tile(icon: String, title: String, value: CharSequence, sub: String, extra: View? = null, extraH: Int = 46, textual: Boolean = false) {
            if (!WxUi.tileOn(a, WxUi.tileId(title))) return
            val k = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpi(14), dpi(12), dpi(14), dpi(14))
                background = rounded(CARD, 22f)
                minimumHeight = dpi(156)
            }
            k.addView(header(icon, title).apply { setPadding(0, 0, 0, dpi(6)) })
            k.addView(TextView(a).apply {
                text = value; textSize = if (textual) 19f else 28f; setTextColor(TXT); includeFontPadding = false
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            })
            if (sub.isNotEmpty()) k.addView(tv(sub, 13f, MUTED).apply { setPadding(0, dpi(5), 0, 0); setLineSpacing(0f, 1.1f) })
            // wykres zawsze przy dolnej krawędzi — kafelki w rzędzie są wtedy równe
            k.addView(View(a), LinearLayout.LayoutParams(0, 0, 1f))
            if (extra != null) k.addView(extra, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(extraH)).apply { topMargin = dpi(8) })
            grid.addView(k, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; setMargins(dpi(5), dpi(5), dpi(5), dpi(5))
            })
        }
        tile("air", "Wiatr", big("${c.wind.roundToInt()}", "km/h"),
            "porywy ${c.gust.roundToInt()} km/h\n${WeatherDetailRepo.windDirPl(c.dir)} · ${WeatherDetailRepo.beaufortLabel(c.wind)}",
            CompassView(a, c.dir), 54)
        tile("water_drop", "Wilgotność", big("${c.hum}", "%"), "punkt rosy ${t(c.dew)}",
            ScaleView(a, c.hum / 100.0, intArrayOf(0xFFFFC66B.toInt(), 0xFF7FE3D0.toInt(), 0xFF4FA9FF.toInt())), 18)
        val uvMaxH = d.hours.filter { it.t >= dayStart && it.t < dayStart + 86400000L }.maxByOrNull { it.uv }
        tile("wb_sunny", "Indeks UV", big("${c.uv.roundToInt()}"),
            WeatherDetailRepo.uvLabel(c.uv) + if (uvMaxH != null && uvMaxH.uv >= 1) " · max ${uvMaxH.uv.roundToInt()} o ${hm(uvMaxH.t)}" else "",
            ScaleView(a, c.uv / 11.0, intArrayOf(0xFF50E3A4.toInt(), 0xFFFFD84D.toInt(), 0xFFFF9F43.toInt(), 0xFFFF4D5E.toInt(), 0xFFB35CFF.toInt())), 18)
        if (today != null) {
            tile("umbrella", "Opady dziś", big(String.format(pl, "%.1f", today.precip), "mm"),
                listOfNotNull(if (today.pop >= 0) "szansa ${today.pop}%" else null, if (today.precipHours > 0) "ok. ${today.precipHours.roundToInt()} h" else null)
                    .joinToString(" · ").ifEmpty { "bez opadów" })
        }
        val later = d.hours.firstOrNull { it.t >= now + 3 * 3600_000L }
        val trend = if (later == null) "" else when {
            later.pressure - c.pressure > 1 -> "rośnie ↗ w ciągu 3 h"
            c.pressure - later.pressure > 1 -> "spada ↘ w ciągu 3 h"
            else -> "stabilne"
        }
        tile("speed", "Ciśnienie", big("${c.pressure.roundToInt()}", "hPa"), trend)
        if (today != null && today.sunrise > 0) {
            val len = today.daylight / 3600.0
            val tomorrow = d.days.getOrNull(1)
            val (title, at, other) = when {
                now < today.sunrise -> Triple("Wschód", today.sunrise, "zachód ${hm(today.sunset)}")
                now < today.sunset -> Triple("Zachód", today.sunset, "wschód był o ${hm(today.sunrise)}")
                tomorrow != null && tomorrow.sunrise > 0 -> Triple("Wschód", tomorrow.sunrise, "jutro · zachód ${hm(tomorrow.sunset)}")
                else -> Triple("Zachód", today.sunset, "wschód ${hm(today.sunrise)}")
            }
            tile("wb_twilight", title, big(hm(at)),
                other + String.format(pl, "\ndzień %d h %02d min", len.toInt(), ((len % 1) * 60).roundToInt()),
                SunArcView(a, today.sunrise, today.sunset, now), 46)
        }
        tile("visibility", "Widoczność", if (c.vis >= 1000) big("${(c.vis / 1000).roundToInt()}", "km") else big("${c.vis.roundToInt()}", "m"),
            when { c.vis >= 20000 -> "doskonała"; c.vis >= 10000 -> "dobra"; c.vis >= 4000 -> "umiarkowana"; c.vis >= 1000 -> "słaba"; else -> "mgła" } +
                " · zachmurzenie ${c.cloud}%")
        val air = d.airNow(now)
        if (air != null && air.aqi >= 0) {
            tile("masks", "Powietrze", big("${air.aqi}", "AQI"),
                WeatherRepo.airLabel(air.aqi).lowercase(Format.PL) + "\nPM2,5 ${air.pm25.roundToInt()} · PM10 ${air.pm10.roundToInt()} µg/m³",
                ScaleView(a, air.aqi / 100.0, intArrayOf(0xFF50E3A4.toInt(), 0xFF9BE15D.toInt(), 0xFFFFD84D.toInt(), 0xFFFF9F43.toInt(), 0xFFFF4D5E.toInt(), 0xFFB35CFF.toInt())), 18)
            val pol = air.pollen.entries.sortedByDescending { it.value }
            val active = pol.filter { WeatherDetailRepo.pollenLevel(it.key, it.value) > 0 }
            val lv = arrayOf("brak", "niskie", "średnie", "wysokie")
            val topLv = active.maxOfOrNull { WeatherDetailRepo.pollenLevel(it.key, it.value) } ?: 0
            tile("grass", "Pyłki", if (active.isEmpty()) "Brak" else lv[topLv].replaceFirstChar { it.uppercase() },
                if (active.isEmpty()) (if (pol.isEmpty()) "brak danych" else "nic nie pyli") else
                    active.take(3).joinToString("\n") { (WeatherDetailRepo.POLLEN_PL[it.key] ?: it.key) + ": " + lv[WeatherDetailRepo.pollenLevel(it.key, it.value)] },
                textual = true)
        }
        val ph = WeatherDetailRepo.moonPhase(now)
        tile("dark_mode", "Księżyc", WeatherDetailRepo.moonName(ph), "oświetlenie ${WeatherDetailRepo.moonLight(ph)}%", MoonView(a, ph), 46, textual = true)
        root.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dpi(4); leftMargin = -dpi(5); rightMargin = -dpi(5)
        })
    }
}
