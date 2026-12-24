package com.pixelwidget.ui.weather

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.core.Format
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.WxUi
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.data.weather.WxHour
import com.pixelwidget.ui.weather.views.WxTheme
import com.pixelwidget.ui.weather.views.WxTheme.CARD
import com.pixelwidget.ui.weather.views.WxTheme.LINE
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.TXT
import com.pixelwidget.widget.render.Icons
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.roundToInt

/** Elementy, z których zbudowane są karty pogody: teksty, ikony, nagłówki, siatki. */
abstract class WeatherKit(protected val a: Activity) {
    protected abstract val cfg: Config
    protected val ACC: Int get() = WxTheme.accent(cfg)

    fun dp(v: Float) = v * a.resources.displayMetrics.density
    fun dpi(v: Int) = (v * a.resources.displayMetrics.density).roundToInt()
    fun t(v: Double) = Format.temp(v, cfg.fahrenheit)
    protected val pl get() = Format.PL
    fun hm(ms: Long) = Format.clock(ms, cfg.use24h)
    fun mm(v: Double) = String.format(Format.PL, "%.1f mm", v)
    protected fun kindOf(code: Int) = WeatherCodes.kind(code)

    fun tv(s: String, size: Float, color: Int = TXT, bold: Boolean = false, light: Boolean = false) = TextView(a).apply {
        text = s; textSize = if (size < 40f) size * WxUi.scale(a) else size; setTextColor(color)
        typeface = Typeface.create(if (light) "sans-serif-light" else if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }

    /** Ikona Material (z czcionki w assets) jako TextView. */
    fun glyph(name: String, size: Float, color: Int) = TextView(a).apply {
        text = Icons.glyph(a, name) ?: ""
        typeface = Icons.typeface(a)
        textSize = size; setTextColor(color); includeFontPadding = false
        gravity = Gravity.CENTER
    }

    fun rounded(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r) }

    fun card(pad: Int = 16): LinearLayout = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpi(pad), dpi(14), dpi(pad), dpi(14))
        background = rounded(CARD, 22f)
    }

    fun lp(top: Int = 12) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(top) }

    /** Nagłówek karty: ikona + tytuł (+ opcjonalny link po prawej). */
    fun header(icon: String, title: String, action: String? = null, onAction: (() -> Unit)? = null): View {
        val r = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dpi(10)) }
        r.addView(glyph(icon, 15f, MUTED), LinearLayout.LayoutParams(dpi(20), dpi(20)))
        r.addView(tv(title.uppercase(Format.PL), 12f, MUTED, bold = true).apply { letterSpacing = 0.07f; setPadding(dpi(6), 0, 0, 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (action != null) r.addView(tv(action, 13f, ACC, bold = true).apply { setOnClickListener { onAction?.invoke() } })
        return r
    }

    fun label(s: String) = tv(s.uppercase(Format.PL), 12f, MUTED, bold = true).apply { letterSpacing = 0.07f; setPadding(0, 0, 0, dpi(8)) }

    fun divider() = View(a).apply { setBackgroundColor(LINE) }

    fun ago(t: Long, now: Long): String {
        val m = ((now - t) / 60_000L).toInt()
        return when {
            m < 1 -> "przed chwilą"
            m < 60 -> "$m min temu"
            m < 24 * 60 -> "o " + SimpleDateFormat("HH:mm", Format.PL).format(Date(t))
            else -> SimpleDateFormat("d MMM, HH:mm", Format.PL).format(Date(t))
        }
    }

    /** Para ikona + podpis + wartość (w panelach szczegółów godziny i dnia). */
    fun kv(icon: String, label: String, value: String): View {
        val r = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dpi(6), dpi(6), dpi(6)) }
        r.addView(glyph(icon, 17f, ACC), LinearLayout.LayoutParams(dpi(24), dpi(24)))
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(8), 0, 0, 0) }
        col.addView(tv(label, 11.5f, MUTED))
        col.addView(tv(value, 14.5f, TXT, bold = true))
        r.addView(col)
        return r
    }

    fun kvGrid(items: List<View>): View {
        val g = GridLayout(a).apply { columnCount = 2 }
        for (v in items) g.addView(v, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply { width = 0 })
        return g
    }

    fun hourInfo(h: WxHour): String =
        SimpleDateFormat("EEEE HH:mm", Format.PL).format(Date(h.t)) + " — " + WeatherDetailRepo.describeFull(h.code) +
            "\n${t(h.temp)} (odczuwalna ${t(h.feels)}) · opady ${if (h.pop >= 0) "${h.pop}% · " else ""}" + mm(h.precip) +
            "\nwiatr ${h.wind.roundToInt()} km/h ${WeatherDetailRepo.windDir(h.dir)}, porywy ${h.gust.roundToInt()} · wilg. ${h.hum}% · UV ${h.uv.roundToInt()}"

    /** Duża wartość z mniejszą jednostką, np. „18 km/h”. */
    fun big(v: String, unit: String = ""): CharSequence {
        val s = android.text.SpannableString(v + if (unit.isNotEmpty()) " $unit" else "")
        if (unit.isNotEmpty()) {
            s.setSpan(android.text.style.RelativeSizeSpan(0.55f), v.length, s.length, 0)
            s.setSpan(android.text.style.ForegroundColorSpan(MUTED), v.length, s.length, 0)
        }
        return s
    }
}
