package com.pixelwidget.ui.weather.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import com.pixelwidget.data.weather.WxDay
import com.pixelwidget.data.weather.WxTrend
import com.pixelwidget.ui.weather.views.WxTheme.MUTED
import com.pixelwidget.ui.weather.views.WxTheme.RAIN
import com.pixelwidget.ui.weather.views.WxTheme.TXT
import com.pixelwidget.widget.render.WeatherArt
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Kalendarz na ~6 tygodni: prognoza dzienna i trend długoterminowy. */
class MonthView(ctx: Context, private val fc: List<WxDay>, private val trend: List<WxTrend>, private val now: Long) : WxView(ctx) {
    var onPick: ((WxDay?, WxTrend?) -> Unit)? = null
    private val p = Paint().apply { isAntiAlias = true }
    private val tp = Paint().apply { isAntiAlias = true; textAlign = Paint.Align.CENTER }
    private val start: Long
    private val weeks: Int
    init {
        val c = Calendar.getInstance().apply {
            timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            while (get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) add(Calendar.DAY_OF_YEAR, -1)
        }
        start = c.timeInMillis
        val last = max(fc.lastOrNull()?.t ?: now, trend.lastOrNull()?.t ?: now)
        weeks = ((last - start) / (7 * 86400000L) + 1).toInt().coerceIn(3, 7)
    }
    private fun cellH() = dp(70f)
    override fun onMeasure(wm: Int, hm: Int) {
        setMeasuredDimension(MeasureSpec.getSize(wm), (dp(22f) + cellH() * weeks).roundToInt())
    }
    private fun dayAt(t: Long): Pair<WxDay?, WxTrend?> {
        val d = fc.firstOrNull { abs(it.t - t) < 12 * 3600_000L }
        if (d != null) return d to null
        return null to trend.firstOrNull { abs(it.t - t) < 12 * 3600_000L }
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) {
            val col = (e.x / (width / 7f)).toInt().coerceIn(0, 6)
            val row = ((e.y - dp(22f)) / cellH()).toInt()
            if (row >= 0) {
                val cal = Calendar.getInstance().apply { timeInMillis = start; add(Calendar.DAY_OF_YEAR, row * 7 + col) }
                val (d, tr) = dayAt(cal.timeInMillis)
                onPick?.invoke(d, tr)
            }
        }
        return true
    }
    override fun onDraw(c: Canvas) {
        val cw = width / 7f
        tp.textSize = dp(11f); tp.color = MUTED
        for ((i, n) in listOf("pn", "wt", "śr", "cz", "pt", "sb", "nd").withIndex()) c.drawText(n, cw * i + cw / 2, dp(14f), tp)
        val today = Calendar.getInstance().apply { timeInMillis = now }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
        val cal = Calendar.getInstance().apply { timeInMillis = start }
        for (r in 0 until weeks) for (col in 0 until 7) {
            val x = cw * col
            val y = dp(22f) + cellH() * r
            val key = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
            val (d, tr) = dayAt(cal.timeInMillis)
            val rect = RectF(x + dp(2f), y + dp(2f), x + cw - dp(2f), y + cellH() - dp(2f))
            p.color = when { key == today -> (ACC and 0x00FFFFFF) or 0x55000000; d != null -> 0x14FFFFFF; tr != null -> 0x08FFFFFF; else -> 0 }
            if (p.color != 0) c.drawRoundRect(rect, dp(8f), dp(8f), p)
            tp.textSize = dp(11f)
            tp.color = if (cal.timeInMillis < now - 86400000L) 0x55FFFFFF else MUTED
            c.drawText(cal.get(Calendar.DAY_OF_MONTH).toString() + if (cal.get(Calendar.DAY_OF_MONTH) == 1) "." + (cal.get(Calendar.MONTH) + 1) else "", x + cw / 2, y + dp(14f), tp)
            if (d != null) {
                val s = dp(22f)
                WeatherArt.draw(c, d.code, true, x + (cw - s) / 2, y + dp(18f), s)
                tp.color = TXT; tp.textSize = dp(11.5f)
                c.drawText(t(d.max), x + cw / 2, y + dp(52f), tp)
                tp.color = MUTED; tp.textSize = dp(10.5f)
                c.drawText(t(d.min), x + cw / 2, y + dp(64f), tp)
                if (d.precip >= 1) { p.color = RAIN; c.drawCircle(x + cw - dp(9f), y + dp(10f), dp(3f), p) }
            } else if (tr != null) {
                tp.color = 0xCCF4EFFF.toInt(); tp.textSize = dp(11.5f)
                c.drawText("~" + t(tr.max), x + cw / 2, y + dp(40f), tp)
                tp.color = MUTED; tp.textSize = dp(10.5f)
                c.drawText("~" + t(tr.min), x + cw / 2, y + dp(54f), tp)
                if (tr.precip >= 1) { p.color = (RAIN and 0x00FFFFFF) or 0x99000000.toInt(); c.drawCircle(x + cw - dp(9f), y + dp(10f), dp(3f), p) }
            }
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
    }
}
