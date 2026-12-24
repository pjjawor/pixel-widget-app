package com.pixelwidget.ui.weather

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.pixelwidget.core.Format
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.data.weather.WxDay
import com.pixelwidget.data.weather.WxDetail
import com.pixelwidget.ui.weather.views.HourCell
import com.pixelwidget.ui.weather.views.MonthView
import com.pixelwidget.ui.weather.views.RangeRowView
import com.pixelwidget.ui.weather.views.WxTheme.CARD2
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.TXT
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Prognoza na dni i tygodnie. */
class DayCards(host: WeatherActivity) : WeatherPart(host) {
    private fun dayPanel(d: WxDetail, i: Int, day: WxDay, now: Long): View {
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(12), dpi(10), dpi(12), dpi(10)); background = rounded(CARD2, 16f) }
        val sum = WeatherDetailRepo.summary(d, i, now, cfg.fahrenheit)
        box.addView(tv(sum.ifBlank { WeatherDetailRepo.describeFull(day.code) }, 14f, TXT).apply { setLineSpacing(0f, 1.15f) })
        // godziny tego dnia co 3 h (jeśli prognoza godzinowa sięga tak daleko)
        val hrs = d.hours.filter { it.t >= day.t && it.t < day.t + 86400_000L && SimpleDateFormat("H", Format.PL).format(Date(it.t)).toInt() % 3 == 0 }
        if (hrs.size >= 4) {
            val strip = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            for (h in hrs) strip.addView(HourCell(a, h, false, null, null), LinearLayout.LayoutParams(dpi(56), dpi(122)))
            box.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(strip) }, lp(8))
        }
        val items = arrayListOf(
            kv("thermostat", "Temperatura", "↑ ${t(day.max)}  ↓ ${t(day.min)}"),
            kv("accessibility", "Odczuwalna", "${t(day.feelsMin)} … ${t(day.feelsMax)}"),
            kv("umbrella", "Opady", mm(day.precip) + if (day.pop >= 0) " · ${day.pop}%" else ""),
            kv("schedule", "Czas opadów", if (day.precipHours > 0) "ok. ${day.precipHours.roundToInt()} h" else "brak"),
            kv("air", "Wiatr maks.", "${day.windMax.roundToInt()} km/h ${WeatherDetailRepo.windDir(day.dir)}"),
            kv("storm", "Porywy maks.", "${day.gustMax.roundToInt()} km/h"),
            kv("wb_sunny", "UV max", "${day.uvMax.roundToInt()} · ${WeatherDetailRepo.uvLabel(day.uvMax)}"),
            kv("light_mode", "Godziny słońca", String.format(pl, "%.1f h", day.sunshine / 3600.0)),
        )
        if (day.sunrise > 0) {
            items += kv("wb_twilight", "Wschód", hm(day.sunrise))
            items += kv("nights_stay", "Zachód", hm(day.sunset))
        }
        box.addView(kvGrid(items), lp(6))
        return box
    }

    fun daysCard(d: WxDetail, now: Long) {
        // prognoza dni: 10 widocznych, reszta po rozwinięciu; dotknięcie dnia rozwija szczegóły w miejscu
        val days = d.days
        if (days.isNotEmpty()) {
            val k = card()
            k.addView(header("calendar_month", "Prognoza ${days.size} dni"))
            val lo = days.minOf { it.min }
            val hi = days.maxOf { it.max }
            val cur = d.current?.temp
            val more = ArrayList<View>()
            for ((i, day) in days.withIndex()) {
                val rows = ArrayList<View>()
                if (i > 0) rows += divider()
                val row = RangeRowView(a, day, lo, hi, if (i == 0) cur else null, WeatherDetailRepo.dayLabel(day.t, now))
                val holder = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
                row.setOnClickListener {
                    if (holder.childCount == 0) holder.addView(dayPanel(d, i, day, now), lp(2).apply { bottomMargin = dpi(8) })
                    holder.visibility = if (holder.visibility == View.GONE) View.VISIBLE else View.GONE
                }
                rows += row; rows += holder
                for (v in rows) {
                    val lpv = when (v) {
                        is RangeRowView -> LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(54))
                        holder -> lp(0)
                        else -> LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
                    }
                    k.addView(v, lpv)
                    if (i >= 10) { v.visibility = View.GONE; if (v !== holder) more += v }
                }
            }
            if (more.isNotEmpty()) {
                val btn = tv("Pokaż kolejne ${days.size - 10} dni", 14f, ACC, bold = true).apply {
                    gravity = Gravity.CENTER; setPadding(0, dpi(12), 0, dpi(4))
                }
                btn.setOnClickListener {
                    val show = more[0].visibility == View.GONE
                    more.forEach { it.visibility = if (show) View.VISIBLE else View.GONE }
                    btn.text = if (show) "Zwiń" else "Pokaż kolejne ${days.size - 10} dni"
                }
                k.addView(btn)
            }
            k.addView(tv("Dotknij dnia, aby zobaczyć szczegóły.", 12f, MUTED).apply { setPadding(0, dpi(6), 0, 0) })
            root.addView(k, lp())
            daysView = k
        }

    }

    fun month(d: WxDetail, now: Long) {
        val k = card(10)
        k.addView(header("calendar_month", "Najbliższe tygodnie").apply { setPadding(dpi(6), 0, 0, dpi(10)) })
        val fc = d.days
        val trend = d.trend.filter { tr -> fc.none { abs(it.t - tr.t) < 12 * 3600_000L } && tr.t > (fc.lastOrNull()?.t ?: 0L) }
        val all = fc.map { it.max to it.min } + trend.map { it.max to it.min }
        if (all.isNotEmpty()) {
            val avg = all.map { (it.first + it.second) / 2 }.average()
            val wetDays = fc.count { it.precip >= 1.0 } + trend.count { it.precip >= 1.0 }
            val warm = (fc.map { it.t to it.max } + trend.map { it.t to it.max }).maxByOrNull { it.second }
            val stats = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dpi(6)) }
            fun st(v: String, cap: String) {
                val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dpi(8), 0, dpi(8)); background = rounded(CARD2, 14f) }
                col.addView(tv(v, 18f, TXT, bold = true).apply { gravity = Gravity.CENTER })
                col.addView(tv(cap, 11.5f, MUTED).apply { gravity = Gravity.CENTER })
                stats.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dpi(3), 0, dpi(3), 0) })
            }
            st(t(avg), "średnio")
            st("$wetDays", "dni z opadami")
            warm?.let { st(t(it.second), "najcieplej " + SimpleDateFormat("d.MM", Format.PL).format(Date(it.first))) }
            k.addView(stats)
        }
        val pick = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        k.addView(MonthView(a, fc, trend, now).also { mv ->
            mv.onPick = { day, tr ->
                pick.removeAllViews()
                if (day != null) {
                    val i = fc.indexOf(day)
                    pick.addView(tv(SimpleDateFormat("EEEE, d MMMM", Format.PL).format(Date(day.t)).replaceFirstChar { it.uppercase() }, 15f, TXT, bold = true).apply { setPadding(dpi(6), 0, 0, dpi(6)) })
                    pick.addView(dayPanel(d, max(0, i), day, now))
                } else if (tr != null) {
                    val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(12), dpi(10), dpi(12), dpi(10)); background = rounded(CARD2, 16f) }
                    box.addView(tv(SimpleDateFormat("EEEE, d MMMM", Format.PL).format(Date(tr.t)).replaceFirstChar { it.uppercase() } + " · trend", 14f, TXT, bold = true))
                    box.addView(kvGrid(listOf(
                        kv("thermostat", "Temperatura", "ok. ↑ ${t(tr.max)}  ↓ ${t(tr.min)}"),
                        kv("umbrella", "Opady", "ok. " + mm(tr.precip)),
                    )), lp(4))
                    box.addView(tv("Prognoza długoterminowa (średnia ECMWF) — pokazuje tendencję, nie dokładną pogodę.", 12f, MUTED).apply { setPadding(0, dpi(6), 0, 0) })
                    pick.addView(box)
                }
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(8) })
        k.addView(pick, lp(8))
        k.addView(tv("Dotknij dnia. Pełne kafelki: prognoza dzienna (do 16 dni). „~”: trend długoterminowy (mniejsza pewność). Niebieska kropka: opady ≥ 1 mm.", 12f, MUTED).apply { setPadding(dpi(6), dpi(8), dpi(6), 0) })
        root.addView(k, lp())
        monthView = k
    }
}
