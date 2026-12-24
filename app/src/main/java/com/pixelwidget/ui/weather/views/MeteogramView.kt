package com.pixelwidget.ui.weather.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import com.pixelwidget.core.Format
import com.pixelwidget.data.weather.WxHour
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.RAIN
import com.pixelwidget.ui.weather.views.WxTheme.TXT
import com.pixelwidget.widget.render.WeatherArt
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Oś czasu: ikony, linia temperatury, słupki opadów z prawdopodobieństwem, wiatr. */
class MeteogramView(ctx: Context, private val hours: List<WxHour>, private val now: Long) : WxView(ctx) {
    private val hw = dp(46f)
    var onSelect: ((WxHour) -> Unit)? = null
    private var sel = -1
    private val p = Paint().apply { isAntiAlias = true }
    private val tp = Paint().apply { isAntiAlias = true; color = TXT; textAlign = Paint.Align.CENTER }
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var off = 0f
    private var pendingOff = -1f
    private var dragging = false

    fun fullWidth() = (hw * hours.size).roundToInt() + dpi(8)
    private fun clampOff(v: Float) = v.coerceIn(0f, max(0f, fullWidth() - width.toFloat()))
    fun scrollToX(x: Int) { if (width == 0) pendingOff = x.toFloat() else { off = clampOff(x.toFloat()); invalidate() } }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (pendingOff >= 0) { off = clampOff(pendingOff); pendingOff = -1f } }
    fun xOf(t: Long): Int {
        if (hours.isEmpty()) return 0
        val i = (t - hours.first().t) / 3600_000.0
        return (i * hw + hw / 2).roundToInt()
    }
    fun select(i: Int) { if (i in hours.indices) { sel = i; onSelect?.invoke(hours[i]); invalidate() } }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastX = e.x; dragging = false; return true }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.x - downX) > dp(8f) && abs(e.x - downX) > abs(e.y - downY)) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) { off = clampOff(off - (e.x - lastX)); lastX = e.x; invalidate() }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging && abs(e.x - downX) < dp(10f)) select(((e.x + off) / hw).toInt())
                dragging = false
                return true
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        if (hours.isEmpty()) return
        c.save()
        c.clipRect(0f, 0f, width.toFloat(), height.toFloat())
        c.translate(-off, 0f)
        drawContent(c)
        c.restore()
        // wskazówka przewijania
        if (off + width < fullWidth() - dp(4f)) { tp.color = MUTED; tp.textSize = dp(16f); c.drawText("›", width - dp(8f), height / 2f, tp) }
        if (off > dp(4f)) { tp.color = MUTED; tp.textSize = dp(16f); c.drawText("‹", dp(8f), height / 2f, tp) }
    }

    private fun drawContent(c: Canvas) {
        val H = height.toFloat()
        val yLabel = dp(14f)
        val yIcon = dp(22f)
        val icon = dp(26f)
        val tTop = dp(68f)
        val tBot = dp(150f)
        val pTop = dp(168f)
        val pBot = dp(230f)
        val yWind = dp(258f)
        val tmin = hours.minOf { it.temp }
        val tmax = hours.maxOf { it.temp }
        val span = max(4.0, tmax - tmin)
        fun ty(v: Double) = (tBot - (v - tmin) / span * (tBot - tTop)).toFloat()
        fun cx(i: Int) = i * hw + hw / 2
        // przeszłość przygaszona
        val nowX = xOf(now).toFloat()
        p.color = 0x22000000
        c.drawRect(0f, 0f, nowX, H, p)
        // wybrana godzina
        if (sel >= 0) { p.color = 0x22FFFFFF; c.drawRoundRect(RectF(sel * hw + dp(2f), 0f, (sel + 1) * hw - dp(2f), H), dp(10f), dp(10f), p) }
        // północ
        for ((i, h) in hours.withIndex()) {
            val cal = Calendar.getInstance().apply { timeInMillis = h.t }
            if (cal.get(Calendar.HOUR_OF_DAY) == 0 && i > 0) {
                p.color = 0x55FFFFFF; p.strokeWidth = dp(1f)
                c.drawLine(i * hw, 0f, i * hw, H, p)
                tp.textSize = dp(11f); tp.color = ACC; tp.textAlign = Paint.Align.LEFT
                c.drawText(SimpleDateFormat("EEEE d.MM", Format.PL).format(Date(h.t)), i * hw + dp(4f), yWind + dp(24f), tp)
                tp.textAlign = Paint.Align.CENTER
            }
        }
        // linia temperatury z wypełnieniem
        val path = Path()
        val fill = Path()
        for (i in hours.indices) {
            val x = cx(i); val y = ty(hours[i].temp)
            if (i == 0) { path.moveTo(x, y); fill.moveTo(x, tBot + dp(6f)); fill.lineTo(x, y) }
            else {
                val px = cx(i - 1); val py = ty(hours[i - 1].temp)
                path.cubicTo((px + x) / 2, py, (px + x) / 2, y, x, y)
                fill.cubicTo((px + x) / 2, py, (px + x) / 2, y, x, y)
            }
        }
        fill.lineTo(cx(hours.size - 1), tBot + dp(6f)); fill.close()
        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        p.shader = LinearGradient(0f, tTop, 0f, tBot + dp(6f), (ACC and 0x00FFFFFF) or 0x55000000, (ACC and 0x00FFFFFF), Shader.TileMode.CLAMP)
        c.drawPath(fill, p)
        p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.5f); p.color = ACC
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
        // etykiety, ikony, punkty
        val maxP = max(2.0, hours.maxOf { it.precip })
        for ((i, h) in hours.withIndex()) {
            val x = cx(i)
            tp.color = if (h.t < now - 3600_000L) MUTED else TXT
            tp.textSize = dp(11.5f)
            c.drawText(SimpleDateFormat("HH", Format.PL).format(Date(h.t)), x, yLabel, tp)
            WeatherArt.draw(c, h.code, h.isDay, x - icon / 2, yIcon, icon)
            p.color = ACC
            c.drawCircle(x, ty(h.temp), dp(2.5f), p)
            tp.color = TXT; tp.textSize = dp(12.5f)
            c.drawText(t(h.temp), x, ty(h.temp) - dp(8f), tp)
            // opady
            val bh = (h.precip / maxP * (pBot - pTop)).toFloat()
            if (h.precip >= 0.05) { p.color = RAIN; c.drawRoundRect(RectF(x - hw * 0.28f, pBot - max(dp(3f), bh), x + hw * 0.28f, pBot), dp(3f), dp(3f), p) }
            else { p.color = 0x33FFFFFF; c.drawRect(x - hw * 0.28f, pBot - dp(1.5f), x + hw * 0.28f, pBot, p) }
            tp.textSize = dp(10.5f)
            if (h.pop >= 10) { tp.color = RAIN; c.drawText("${h.pop}%", x, pBot + dp(13f), tp) }
            if (h.precip >= 0.1) { tp.color = MUTED; c.drawText(String.format(pl, "%.1f", h.precip), x, pBot - max(dp(3f), bh) - dp(3f), tp) }
            // wiatr
            tp.color = MUTED; tp.textSize = dp(11f)
            c.drawText("${h.wind.roundToInt()}", x - dp(6f), yWind, tp)
            drawArrow(c, x + dp(10f), yWind - dp(4f), dp(6f), h.dir)
        }
        // teraz
        p.color = ACC; p.strokeWidth = dp(1.5f)
        c.drawLine(nowX, dp(56f), nowX, pBot, p)
        tp.textSize = dp(10.5f); tp.color = ACC; tp.textAlign = Paint.Align.LEFT
        c.drawText("teraz", nowX + dp(3f), dp(64f), tp)
        tp.textAlign = Paint.Align.CENTER
        tp.color = MUTED; tp.textAlign = Paint.Align.LEFT; tp.textSize = dp(10f)
        c.drawText("km/h", dp(2f), yWind + dp(13f), tp)
        tp.textAlign = Paint.Align.CENTER
    }

    private fun drawArrow(c: Canvas, x: Float, y: Float, r: Float, dir: Int) {
        // strzałka w stronę, w którą wieje (kierunek meteorologiczny = skąd wieje)
        val a = Math.toRadians((dir + 180).toDouble())
        val dx = sin(a).toFloat() * r
        val dy = -cos(a).toFloat() * r
        p.color = MUTED; p.strokeWidth = dp(1.6f)
        c.drawLine(x - dx, y - dy, x + dx, y + dy, p)
        c.drawCircle(x + dx, y + dy, dp(1.8f), p)
    }
}
