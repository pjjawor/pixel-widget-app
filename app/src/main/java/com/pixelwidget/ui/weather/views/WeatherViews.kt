package com.pixelwidget.ui.weather.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import com.pixelwidget.core.Format
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.weather.WxDay
import com.pixelwidget.data.weather.WxHour
import com.pixelwidget.ui.weather.views.WxTheme.BG
import com.pixelwidget.ui.weather.views.WxTheme.CARD2
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.RAIN
import com.pixelwidget.ui.weather.views.WxTheme.TXT
import com.pixelwidget.widget.render.Icons
import com.pixelwidget.widget.render.WeatherArt
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Podstawa własnych rysowanych widoków pogody. */
abstract class WxView(ctx: Context) : View(ctx) {
    protected val cfg by lazy { Config.load(context) }
    protected val ACC by lazy { WxTheme.accent(cfg) }
    protected fun dp(v: Float) = v * resources.displayMetrics.density
    protected val pl get() = Format.PL
    protected fun dpi(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    protected fun t(v: Double) = Format.temp(v, cfg.fahrenheit)
    protected fun hm(ms: Long) = Format.clock(ms, cfg.use24h)
}

class ArtView(ctx: Context, private val code: Int, private val day: Boolean) : WxView(ctx) {
    override fun onDraw(c: Canvas) {
        val s = min(width, height).toFloat()
        WeatherArt.draw(c, code, day, (width - s) / 2, (height - s) / 2, s)
    }
}

/** Karta godziny: godzina, ikona, temperatura, szansa opadów; albo wschód/zachód słońca. */
class HourCell(ctx: Context, private val h: WxHour, private val now: Boolean, private val sunT: Long?, private val rise: Boolean?) : WxView(ctx) {
    var picked = false
    private val p = Paint().apply { isAntiAlias = true }
    private val tp = Paint().apply { isAntiAlias = true; textAlign = Paint.Align.CENTER }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val cx = w / 2
        if (picked) {
            p.style = Paint.Style.FILL; p.color = CARD2
            c.drawRoundRect(RectF(dp(3f), 0f, w - dp(3f), height.toFloat()), dp(18f), dp(18f), p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f); p.color = (ACC and 0x00FFFFFF) or 0x99000000.toInt()
            c.drawRoundRect(RectF(dp(3.75f), dp(0.75f), w - dp(3.75f), height - dp(0.75f)), dp(17f), dp(17f), p)
            p.style = Paint.Style.FILL
        }
        tp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        tp.textSize = dp(13f); tp.color = if (now) TXT else MUTED
        val label = when {
            sunT != null -> hm(sunT)
            now -> "Teraz"
            else -> SimpleDateFormat(if (cfg.use24h) "HH" else "h a", Format.PL).format(Date(h.t))
        }
        c.drawText(label, cx, dp(20f), tp)
        val s = dp(36f)
        if (sunT != null) {
            tp.typeface = Icons.typeface(context); tp.textSize = dp(30f); tp.color = 0xFFFFC23D.toInt()
            c.drawText(Icons.glyph(context, if (rise == true) "wb_twilight" else "nights_stay") ?: "", cx, dp(32f) + s * 0.8f, tp)
            tp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            tp.textSize = dp(13f); tp.color = TXT
            c.drawText(if (rise == true) "wschód" else "zachód", cx, dp(96f), tp)
            return
        }
        WeatherArt.draw(c, h.code, h.isDay, cx - s / 2, dp(30f), s)
        tp.textSize = dp(18f); tp.color = TXT
        c.drawText(t(h.temp), cx, dp(94f), tp)
        if (h.pop >= 20 || (h.pop < 0 && h.precip >= 0.1)) {
            tp.textSize = dp(12.5f); tp.color = RAIN
            c.drawText(if (h.pop >= 0) "${h.pop}%" else String.format(pl, "%.1f", h.precip), cx, dp(116f), tp)
        }
    }
}

class NowcastView(ctx: Context, private val v: List<Pair<Long, Double>>) : WxView(ctx) {
    private val p = Paint().apply { isAntiAlias = true }
    private val tp = Paint().apply { isAntiAlias = true; color = MUTED; textAlign = Paint.Align.CENTER; textSize = dp(11f) }
    override fun onDraw(c: Canvas) {
        if (v.isEmpty()) return
        val n = v.size
        val bw = width.toFloat() / n
        val top = dp(4f)
        val bot = height - dp(18f)
        val mx = max(1.0, v.maxOf { it.second })
        for ((i, e) in v.withIndex()) {
            val h = (e.second / mx * (bot - top)).toFloat()
            p.color = if (e.second >= 0.05) RAIN else 0x33FFFFFF
            c.drawRoundRect(RectF(i * bw + bw * 0.15f, bot - max(dp(2f), h), (i + 1) * bw - bw * 0.15f, bot), dp(3f), dp(3f), p)
            if (i % 4 == 0) c.drawText(if (i == 0) "teraz" else hm(e.first), i * bw + bw / 2, height - dp(3f), tp)
        }
    }
}

class CompassView(ctx: Context, private val dir: Int) : WxView(ctx) {
    private val p = Paint().apply { isAntiAlias = true }
    private val tp = Paint().apply { isAntiAlias = true; color = MUTED; textAlign = Paint.Align.CENTER; textSize = dp(9f) }
    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f - dp(4f)
        val cx = width / 2f
        val cy = height / 2f
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.2f); p.color = 0x55FFFFFF
        c.drawCircle(cx, cy, r, p)
        c.drawText("N", cx, cy - r + dp(9f), tp)
        val a = Math.toRadians((dir + 180).toDouble())
        p.style = Paint.Style.FILL; p.color = ACC
        val tip = Path()
        val dx = sin(a).toFloat(); val dy = -cos(a).toFloat()
        tip.moveTo(cx + dx * r * 0.8f, cy + dy * r * 0.8f)
        tip.lineTo(cx - dy * r * 0.25f - dx * r * 0.5f, cy + dx * r * 0.25f - dy * r * 0.5f)
        tip.lineTo(cx + dy * r * 0.25f - dx * r * 0.5f, cy - dx * r * 0.25f - dy * r * 0.5f)
        tip.close()
        c.drawPath(tip, p)
    }
}

class ScaleView(ctx: Context, private val frac: Double, private val colors: IntArray) : WxView(ctx) {
    private val p = Paint().apply { isAntiAlias = true }
    override fun onDraw(c: Canvas) {
        val y = height / 2f
        val h = dp(6f)
        p.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, colors, null, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(0f, y - h / 2, width.toFloat(), y + h / 2), h, h, p)
        p.shader = null
        val x = (frac.coerceIn(0.0, 1.0) * (width - dp(8f)) + dp(4f)).toFloat()
        p.color = Color.WHITE
        c.drawCircle(x, y, dp(6f), p)
        p.color = BG
        c.drawCircle(x, y, dp(3f), p)
    }
}

class SunArcView(ctx: Context, private val rise: Long, private val set: Long, private val now: Long) : WxView(ctx) {
    private val p = Paint().apply { isAntiAlias = true }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = RectF(dp(6f), dp(6f), w - dp(6f), h * 2 - dp(6f))
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f); p.color = 0x55FFFFFF
        c.drawArc(r, 180f, 180f, false, p)
        p.color = 0x33FFFFFF
        c.drawLine(0f, h - dp(2f), w, h - dp(2f), p)
        val f = ((now - rise).toDouble() / max(1L, set - rise)).coerceIn(0.0, 1.0)
        val ang = Math.PI * (1 - f)
        val x = (r.centerX() + cos(ang) * r.width() / 2).toFloat()
        val y = (r.centerY() - sin(ang) * r.height() / 2).toFloat()
        p.style = Paint.Style.FILL
        p.color = if (now in rise..set) Color.parseColor("#FFD84D") else 0x66FFFFFF
        c.drawCircle(x, y, dp(6f), p)
    }
}

class MoonView(ctx: Context, private val phase: Double) : WxView(ctx) {
    private val p = Paint().apply { isAntiAlias = true }
    override fun onDraw(c: Canvas) {
        val r = min(width, height) / 2f - dp(4f)
        val cx = width / 2f
        val cy = height / 2f
        p.color = 0xFF2E2840.toInt()
        c.drawCircle(cx, cy, r, p)
        // oświetlona część: elipsa terminatora
        p.color = 0xFFF2E9C9.toInt()
        val k = cos(2 * Math.PI * phase).toFloat()   // 1 nów … -1 pełnia
        val waxing = phase < 0.5
        val path = Path()
        path.addArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, if (waxing) 180f else -180f)
        val ex = r * abs(k)
        val ov = RectF(cx - ex, cy - r, cx + ex, cy + r)
        path.arcTo(ov, 90f, if ((waxing && k > 0) || (!waxing && k < 0)) -180f else 180f)
        path.close()
        c.drawPath(path, p)
    }
}

/** Wiersz tygodnia: dzień, ikona, szansa opadów, min, pasek zakresu (wspólna skala), max. */
class RangeRowView(ctx: Context, private val d: WxDay, private val lo: Double, private val hi: Double, private val cur: Double?, private val name: String) : WxView(ctx) {
    private val p = Paint().apply { isAntiAlias = true }
    private val tp = Paint().apply { isAntiAlias = true; textSize = dp(15f) }
    private fun tempColor(v: Double): Int = when {
        v < -5 -> 0xFF7AA7FF.toInt(); v < 3 -> 0xFF8FD3FF.toInt(); v < 10 -> 0xFF7FE3D0.toInt()
        v < 18 -> 0xFFB6E36A.toInt(); v < 25 -> 0xFFFFD84D.toInt(); v < 30 -> 0xFFFF9F43.toInt(); else -> 0xFFFF4D5E.toInt()
    }
    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val cy = h / 2
        tp.color = TXT; tp.textAlign = Paint.Align.LEFT
        tp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        tp.textSize = dp(14f)
        c.drawText(name, 0f, cy + dp(5f), tp)
        val ix = width * 0.27f
        val icon = dp(32f)
        WeatherArt.draw(c, d.code, true, ix, cy - icon / 2, icon)
        tp.typeface = Typeface.DEFAULT
        if (d.pop >= 30) { tp.color = RAIN; tp.textSize = dp(11.5f); c.drawText("${d.pop}%", ix + icon + dp(3f), cy + dp(4f), tp) }
        tp.textSize = dp(15f)
        val bx0 = width * 0.58f
        val bx1 = width - dp(40f)
        tp.color = MUTED; tp.textAlign = Paint.Align.RIGHT
        c.drawText(t(d.min), bx0 - dp(6f), cy + dp(5f), tp)
        tp.color = TXT; tp.textAlign = Paint.Align.RIGHT
        c.drawText(t(d.max), width.toFloat(), cy + dp(5f), tp)
        val bh = dp(5f)
        p.color = 0x22FFFFFF
        c.drawRoundRect(RectF(bx0, cy - bh / 2, bx1, cy + bh / 2), bh, bh, p)
        val span = max(1.0, hi - lo)
        val a = (bx0 + (d.min - lo) / span * (bx1 - bx0)).toFloat()
        val b = (bx0 + (d.max - lo) / span * (bx1 - bx0)).toFloat()
        p.color = Color.WHITE
        p.shader = LinearGradient(a, 0f, max(a + 1, b), 0f, tempColor(d.min), tempColor(d.max), Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(a, cy - bh / 2, max(a + bh, b), cy + bh / 2), bh, bh, p)
        p.shader = null
        if (cur != null) {
            val x = (bx0 + (cur - lo) / span * (bx1 - bx0)).toFloat()
            p.color = Color.WHITE; c.drawCircle(x, cy, dp(4.5f), p)
            p.color = BG; c.drawCircle(x, cy, dp(2f), p)
        }
    }
}
