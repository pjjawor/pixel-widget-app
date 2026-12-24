package com.pixelwidget.ui.weather

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.pixelwidget.core.Format
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.data.weather.WxDetail
import com.pixelwidget.domain.Today
import com.pixelwidget.domain.WeatherFacts
import com.pixelwidget.ui.weather.views.ArtView
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.RAIN
import com.pixelwidget.ui.weather.views.WxTheme.TXT
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Ostrzeżenie pogodowe: ikona, tekst, kolor. */
class WxAlert(val icon: String, val text: String, val color: Int)

/** Najważniejsze: karta główna, ostrzeżenia, porady. */
class SummaryCards(host: WeatherActivity) : WeatherPart(host) {
    /** „W skrócie”: proste zdania z prognozy, wszystkie widoczne naraz (bez czekania, aż się przewiną). */
    fun adviceCard() {
        val w = WeatherRepo.cached(a) ?: return
        val facts = ArrayList<WeatherFacts.Fact>()
        val h = w.hourly.take(8); val lo = (h.map { it.tempC } + w.tempC).min() + (w.feelsC - w.tempC)
        facts += WeatherFacts.Fact("", Today.wear(lo, h.any { WeatherCodes.kind(it.code) == WeatherCodes.Kind.RAIN || it.pop >= 55 }, h.any { WeatherCodes.kind(it.code) == WeatherCodes.Kind.SNOW }, w.windKmh))
        Today.bestWalk(w.hourly, Calendar.getInstance().get(Calendar.HOUR_OF_DAY))?.let { (hr, sl) -> facts += WeatherFacts.Fact("", "Najlepsza pora na wyjście: ok. $hr:00, ${t(sl.tempC)}") }
        val all = WeatherFacts.build(w, cfg.fahrenheit)
        val list = all.filter { it.urgent } + facts + all.filterNot { it.urgent }
        val c = card(16); c.addView(header("lightbulb", "W skrócie"))
        val rows = list.mapIndexed { i, f ->
            LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, dpi(5), 0, dpi(5)); visibility = if (i < 4) View.VISIBLE else View.GONE
                addView(View(a).apply { background = rounded(if (f.urgent) ACC else MUTED, 3f) }, LinearLayout.LayoutParams(dpi(6), dpi(6)).apply { topMargin = dpi(9); rightMargin = dpi(12) })
                addView(tv(f.text, 16f, if (f.urgent) ACC else TXT, bold = f.urgent).apply { setLineSpacing(0f, 1.1f) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }.also { c.addView(it) }
        }
        if (rows.size > 4) c.addView(tv("Pokaż więcej (${rows.size - 4})", 14f, ACC, bold = true).apply { minHeight = dpi(44); gravity = Gravity.CENTER_VERTICAL; setOnClickListener { rows.forEach { it.visibility = View.VISIBLE }; visibility = View.GONE } })
        root.addView(c, lp())
    }

    fun currentOf(d: WxDetail, now: Long) = d.current ?: d.hours.lastOrNull { it.t <= now } ?: d.hours.first()

    /** Gradient tła karty głównej zależny od pogody i pory dnia. */
    private fun heroColors(code: Int, day: Boolean): IntArray = when (WeatherCodes.kind(code)) {
        WeatherCodes.Kind.CLEAR -> if (day) intArrayOf(0xFF2F7DE1.toInt(), 0xFF5CB8F0.toInt()) else intArrayOf(0xFF151C3E.toInt(), 0xFF2D3A73.toInt())
        WeatherCodes.Kind.PARTLY -> if (day) intArrayOf(0xFF3A74C4.toInt(), 0xFF7AA7D6.toInt()) else intArrayOf(0xFF1A2142.toInt(), 0xFF3A4570.toInt())
        WeatherCodes.Kind.CLOUD -> if (day) intArrayOf(0xFF4C5C7A.toInt(), 0xFF76849E.toInt()) else intArrayOf(0xFF252C3D.toInt(), 0xFF434C62.toInt())
        WeatherCodes.Kind.FOG -> intArrayOf(0xFF4F586C.toInt(), 0xFF7D8598.toInt())
        WeatherCodes.Kind.RAIN -> intArrayOf(0xFF27466B.toInt(), 0xFF3F6690.toInt())
        WeatherCodes.Kind.SNOW -> intArrayOf(0xFF587599.toInt(), 0xFF8EA6C4.toInt())
        WeatherCodes.Kind.STORM -> intArrayOf(0xFF2E2752.toInt(), 0xFF4D4377.toInt())
        else -> intArrayOf(0xFF2F4A6E.toInt(), 0xFF5A7598.toInt())
    }

    fun hero(d: WxDetail, now: Long) {
        val c = currentOf(d, now)
        val today = d.days.firstOrNull()
        val frame = android.widget.FrameLayout(a).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, heroColors(c.code, c.isDay)).apply { cornerRadius = dp(28f) }
            clipToOutline = true
        }
        frame.addView(SkyView(a, c.code, c.isDay).apply { cornerRadius = dp(28f) }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(20), dpi(18), dpi(16), dpi(16))
        }
        frame.addView(box, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(t(c.temp), 76f, Color.WHITE, light = true).apply { includeFontPadding = false; setShadowLayer(dp(6f), 0f, dp(1f), 0x33000000) })
        col.addView(tv(WeatherDetailRepo.describeFull(c.code), 20f, Color.WHITE, bold = true).apply { setPadding(0, dpi(2), 0, 0) })
        col.addView(tv("Odczuwalna\u00A0${t(c.feels)}", 15f, 0xE6FFFFFF.toInt()).apply { setPadding(0, dpi(4), 0, 0) })
        if (today != null) col.addView(tv("Maks.\u00A0${t(today.max)}  ·  Min.\u00A0${t(today.min)}", 15f, 0xE6FFFFFF.toInt()).apply { setPadding(0, dpi(2), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(ArtView(a, c.code, c.isDay), LinearLayout.LayoutParams(dpi(118), dpi(118)))
        box.addView(row)
        // szybkie wskaźniki
        val quick = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dpi(4), dpi(10), dpi(4), dpi(10))
            background = rounded(0x26000000, 18f)
        }
        val next12 = d.hours.filter { it.t >= now - 3600_000L && it.t < now + 12 * 3600_000L }
        val popMax = next12.maxOfOrNull { it.pop } ?: -1
        val mm = next12.sumOf { it.precip }
        fun q(icon: String, value: String, cap: String, valueColor: Int = Color.WHITE) {
            val v = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            v.addView(glyph(icon, 20f, 0xE6FFFFFF.toInt()), LinearLayout.LayoutParams(dpi(24), dpi(24)))
            v.addView(tv(value, 16f, valueColor, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dpi(4), 0, 0) })
            v.addView(tv(cap, 11.5f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.CENTER })
            quick.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        q("umbrella", if (popMax >= 0) "$popMax%" else String.format(pl, "%.1f mm", mm), if (popMax >= 0 && mm >= 0.1) String.format(pl, "%.1f mm", mm) else "szansa opadów")
        q("air", "${c.wind.roundToInt()} km/h", "wiatr ${WeatherDetailRepo.windDir(c.dir)}")
        q("water_drop", "${c.hum}%", "wilgotność")
        val air = d.airNow(now)
        if (air != null && air.aqi >= 0) q("masks", "${air.aqi}", "powietrze " + WeatherRepo.airLabel(air.aqi).lowercase(Format.PL), WeatherRepo.airColor(air.aqi))
        else q("wb_sunny", "${c.uv.roundToInt()}", "UV · " + WeatherDetailRepo.uvLabel(c.uv))
        box.addView(quick, lp(14))
        root.addView(frame)
    }

    private fun buildAlerts(d: WxDetail, now: Long): List<WxAlert> {
        val out = ArrayList<WxAlert>()
        val next = d.rain15.filter { it.first >= now - 15 * 60_000L }.take(9)
        val first = next.indexOfFirst { it.second >= 0.05 }
        if (first >= 0) {
            val stop = next.drop(first).indexOfFirst { it.second < 0.05 }.let { if (it < 0) -1 else it + first }
            out += WxAlert("umbrella", when {
                first == 0 && stop > 0 -> "Pada — przestanie ok. ${hm(next[stop].first)}"
                first == 0 -> "Pada przez najbliższe 2 godziny"
                else -> "Deszcz od ok. ${hm(next[first].first)}"
            }, RAIN)
        } else {
            val wet = d.hours.firstOrNull { it.t > now && it.t < now + 12 * 3600_000L && (it.pop >= 50 || it.precip >= 0.3) && WeatherCodes.kind(it.code) != WeatherCodes.Kind.STORM }
            if (wet != null) out += WxAlert(if (WeatherCodes.kind(wet.code) == WeatherCodes.Kind.SNOW) "ac_unit" else "umbrella",
                (if (WeatherCodes.kind(wet.code) == WeatherCodes.Kind.SNOW) "Śnieg" else "Opady") + " od ok. ${hm(wet.t)}" + (if (wet.pop >= 0) " (${wet.pop}%)" else ""), RAIN)
        }
        val day = d.hours.filter { it.t > now - 3600_000L && it.t < now + 24 * 3600_000L }
        day.firstOrNull { it.code >= 95 }?.let { out += WxAlert("thunderstorm", "Możliwa burza ok. ${hm(it.t)}", 0xFFB58CFF.toInt()) }
        day.maxByOrNull { it.gust }?.let { if (it.gust >= 55) out += WxAlert("air", "Silny wiatr — porywy do ${it.gust.roundToInt()} km/h ok. ${hm(it.t)}", 0xFFFFB347.toInt()) }
        day.minByOrNull { it.temp }?.let { if (it.temp <= 0.5 && (currentOf(d, now).temp > 0.5 || it.temp <= -5)) out += WxAlert("ac_unit", (if (it.temp <= -5) "Silny mróz" else "Przymrozek") + " do ${t(it.temp)} ok. ${hm(it.t)}", 0xFF8FD3FF.toInt()) }
        day.maxByOrNull { it.temp }?.let { if (it.temp >= 30) out += WxAlert("thermostat", "Upał do ${t(it.temp)} ok. ${hm(it.t)}", 0xFFFF6B6B.toInt()) }
        day.filter { it.isDay }.maxByOrNull { it.uv }?.let { if (it.uv >= 6) out += WxAlert("wb_sunny", "Wysokie UV (${it.uv.roundToInt()}) ok. ${hm(it.t)} — krem z filtrem", 0xFFFFC23D.toInt()) }
        day.firstOrNull { it.vis in 1.0..999.0 && it.t >= now - 3600_000L }?.let { out += WxAlert("visibility", "Mgła, widoczność ${it.vis.roundToInt()} m ok. ${hm(it.t)}", 0xFFC9D2E1.toInt()) }
        d.airNow(now)?.let { if (it.aqi >= 60) out += WxAlert("masks", "Jakość powietrza: ${WeatherRepo.airLabel(it.aqi).lowercase(Format.PL)} (${it.aqi})", 0xFFFF9F6B.toInt()) }
        return out
    }

    fun alerts(d: WxDetail, now: Long) {
        val list = buildAlerts(d, now)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        for (al in list) {
            val r = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dpi(12), dpi(10), dpi(14), dpi(10))
                background = rounded((al.color and 0x00FFFFFF) or 0x24000000, 16f)
            }
            r.addView(glyph(al.icon, 18f, al.color), LinearLayout.LayoutParams(dpi(22), dpi(22)))
            r.addView(tv(al.text, 14.5f, TXT, bold = true).apply { setPadding(dpi(10), 0, 0, 0) })
            box.addView(r, lp(8))
        }
        if (list.isNotEmpty()) root.addView(box, lp(4))
    }

    fun sources() {
        val k = card()
        k.addView(header("info", "Źródło danych"))
        k.addView(tv(
            "Prognoza: Open-Meteo.com — modele służb meteorologicznych (DWD ICON, ECMWF IFS, NOAA GFS, Météo-France i inne), " +
                "dla każdego miejsca wybierany najlepszy model. Opady co 15 minut z modeli wysokiej rozdzielczości.\n" +
                "Powietrze i pyłki: Copernicus CAMS. Trend miesięczny: ECMWF (średnia ensemblu).\n" +
                "Licencja CC BY 4.0 · ${detail?.city ?: cfg.city} (${String.format(Locale.US, "%.3f, %.3f", cfg.lat, cfg.lon)})",
            12.5f, MUTED,
        ).apply { setLineSpacing(0f, 1.1f) })
        val links = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dpi(10), 0, 0) }
        fun link(s: String, url: String) = links.addView(tv(s, 13f, ACC, bold = true).apply {
            setPadding(0, 0, dpi(18), 0)
            setOnClickListener { try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Throwable) {} }
        })
        link("open-meteo.com", "https://open-meteo.com")
        link("Copernicus", "https://atmosphere.copernicus.eu")
        link("ECMWF", "https://www.ecmwf.int")
        k.addView(links)
        root.addView(k, lp(20))
    }
}
