package com.pixelwidget.ui.weather

import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.pixelwidget.core.Format
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.data.weather.WxDetail
import com.pixelwidget.data.weather.WxHour
import com.pixelwidget.ui.weather.views.HourCell
import com.pixelwidget.ui.weather.views.MeteogramView
import com.pixelwidget.ui.weather.views.NowcastView
import com.pixelwidget.ui.weather.views.WxTheme.CARD2
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.TXT
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.max
import kotlin.math.roundToInt

/** Opady na 2 godziny, najbliższe godziny, wykres 48 h. */
class HourCards(host: WeatherActivity) : WeatherPart(host) {
    private fun hourPanel(h: WxHour): View {
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(12), dpi(10), dpi(12), dpi(8)); background = rounded(CARD2, 16f) }
        box.addView(tv(SimpleDateFormat("EEEE, HH:mm", Format.PL).format(Date(h.t)).replaceFirstChar { it.uppercase() } + " · " + WeatherDetailRepo.describeFull(h.code), 14f, TXT, bold = true))
        box.addView(kvGrid(listOf(
            kv("thermostat", "Temperatura", t(h.temp)),
            kv("accessibility", "Odczuwalna", t(h.feels)),
            kv("umbrella", "Opady", (if (h.pop >= 0) "${h.pop}% · " else "") + mm(h.precip)),
            kv("water_drop", "Wilgotność", "${h.hum}%"),
            kv("air", "Wiatr", "${h.wind.roundToInt()} km/h ${WeatherDetailRepo.windDir(h.dir)}"),
            kv("storm", "Porywy", "${h.gust.roundToInt()} km/h"),
            kv("cloud", "Zachmurzenie", "${h.cloud}%"),
            kv("wb_sunny", "Indeks UV", "${h.uv.roundToInt()} · ${WeatherDetailRepo.uvLabel(h.uv)}"),
        )), lp(4))
        return box
    }

    fun rainCard(d: WxDetail, now: Long) {
        // 1. opady w najbliższych 2 godzinach — tylko gdy faktycznie coś spadnie
        val next = d.rain15.filter { it.first >= now - 15 * 60_000L }.take(9)
        if (next.any { it.second >= 0.05 }) {
            val c = card()
            c.addView(header("umbrella", "Opady w ciągu 2 godzin"))
            c.addView(NowcastView(a, next), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(92)))
            root.addView(c, lp())
        }

    }

    fun hoursCard(d: WxDetail, now: Long) {
        // najbliższe godziny: karty godzin, panel wybranej godziny
        val hc = card(12)
        hc.addView(header("schedule", "Najbliższe godziny").apply { setPadding(dpi(4), 0, 0, dpi(6)) })
        val strip = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        val start = d.hours.indexOfLast { it.t <= now }.coerceAtLeast(0)
        val hrs = d.hours.drop(start).take(25)
        val events = ArrayList<Pair<Long, Boolean>>()   // wschód/zachód słońca w zakresie
        for (day in d.days.take(3)) if (day.sunrise > 0) { events += day.sunrise to true; events += day.sunset to false }
        val panelHolder = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val cells = ArrayList<HourCell>()
        fun select(cell: HourCell, h: WxHour) {
            val close = cell.picked   // drugie dotknięcie zwija szczegóły
            cells.forEach { it.picked = it === cell && !close; it.invalidate() }
            panelHolder.removeAllViews()
            panelHolder.addView(if (close) tv("Dotknij godziny, aby zobaczyć szczegóły.", 13f, MUTED).apply { setPadding(dpi(6), dpi(4), 0, dpi(2)) } else hourPanel(h))
        }
        for ((i, h) in hrs.withIndex()) {
            val cell = HourCell(a, h, i == 0, null, null)
            cell.setOnClickListener { select(cell, h) }
            cells += cell
            strip.addView(cell, LinearLayout.LayoutParams(dpi(60), dpi(126)))
            val end = hrs.getOrNull(i + 1)?.t ?: break
            for (e in events) if (e.first > max(h.t, now) && e.first < end)
                strip.addView(HourCell(a, h, false, e.first, e.second), LinearLayout.LayoutParams(dpi(60), dpi(126)))
        }
        hc.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
        hc.addView(panelHolder, lp(6))
        panelHolder.addView(tv("Dotknij godziny, aby zobaczyć szczegóły.", 13f, MUTED).apply { setPadding(dpi(6), dpi(4), 0, dpi(2)) })
        root.addView(hc, lp())

    }

    fun chartCard(d: WxDetail, now: Long) {
        // wykres 48 h
        val dayStart = d.days.firstOrNull()?.t ?: d.hours.first().t
        val hours = d.hours.filter { it.t >= dayStart && it.t < dayStart + 48 * 3600_000L }
        if (hours.size > 2) {
            val mc = card(12)
            mc.addView(header("show_chart", "Wykres 48 godzin").apply { setPadding(dpi(4), 0, 0, dpi(10)) })
            val mv = MeteogramView(a, hours, now)
            mc.addView(mv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(290)))
            val info = tv("", 13.5f, MUTED)
            mv.onSelect = { h -> info.text = hourInfo(h) }
            mc.addView(info.apply { setPadding(dpi(4), dpi(8), dpi(4), 0) })
            root.addView(mc, lp())
            mv.scrollToX(mv.xOf(now) - dpi(40))
            mv.select(hours.indexOfLast { it.t <= now }.coerceAtLeast(0))
        }
    }
}
