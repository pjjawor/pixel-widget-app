package com.pixelwidget.widget.render

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.pixelwidget.data.weather.WeatherCodes
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Ikony pogody rysowane proceduralnie. Przy wyłączonym antyaliasingu na małej siatce wychodzi pixel art. */
object WeatherIcons {
    /** Faza animacji 0..1 (klatki widgetu); < 0 = ikona nieruchoma. Ustawiana na czas jednego rysowania. */
    private var ph = -1f
    private const val SUN = 0xFFFFD84D.toInt()
    private const val SUN_RAY = 0xFFFFB938.toInt()
    private const val MOON = 0xFFFFF0B0.toInt()
    private const val CLOUD = 0xFFF2F4FF.toInt()
    private const val CLOUD_DARK = 0xFFBCC3DD.toInt()
    private const val DROP = 0xFF59BDF0.toInt()
    private const val SNOW = 0xFFFFFFFF.toInt()
    private const val BOLT = 0xFFFFD84D.toInt()

    private fun circle(c: Canvas, p: Paint, cx: Float, cy: Float, r: Float, color: Int, outline: Int?, o: Float) {
        if (outline != null) {
            p.style = Paint.Style.FILL
            p.color = outline
            c.drawCircle(cx, cy, r + o, p)
        }
        p.style = Paint.Style.FILL
        p.color = color
        c.drawCircle(cx, cy, r, p)
    }

    private fun cloudShape(c: Canvas, p: Paint, x: Float, y: Float, w: Float, fill: Int, outline: Int?, o: Float) {
        // x,y = lewy górny róg obwiedni chmury o szerokości w i wysokości ~0.62w
        val r1 = w * 0.20f
        val r2 = w * 0.27f
        val r3 = w * 0.19f
        val baseY = y + w * 0.62f
        val c1x = x + w * 0.24f
        val c2x = x + w * 0.48f
        val c3x = x + w * 0.76f
        val c1y = baseY - r1
        val c2y = baseY - r2 - w * 0.06f
        val c3y = baseY - r3
        val left = x + w * 0.10f
        val right = x + w * 0.93f
        if (outline != null) {
            p.style = Paint.Style.FILL
            p.color = outline
            c.drawCircle(c1x, c1y, r1 + o, p)
            c.drawCircle(c2x, c2y, r2 + o, p)
            c.drawCircle(c3x, c3y, r3 + o, p)
            c.drawRect(left - o, baseY - w * 0.2f, right + o, baseY + o, p)
        }
        p.style = Paint.Style.FILL
        p.color = fill
        c.drawCircle(c1x, c1y, r1, p)
        c.drawCircle(c2x, c2y, r2, p)
        c.drawCircle(c3x, c3y, r3, p)
        c.drawRect(left, baseY - w * 0.2f, right, baseY, p)
    }

    private fun sun(c: Canvas, p: Paint, cx: Float, cy: Float, r: Float, rays: Boolean, outline: Int?, o: Float) {
        if (rays) {
            p.color = SUN_RAY
            p.style = Paint.Style.STROKE
            p.strokeWidth = max(1f, r * 0.28f)
            val d = doubleArrayOf(0.0, 45.0, 90.0, 135.0, 180.0, 225.0, 270.0, 315.0)
            // animacja: promienie na zmianę dłuższe (proste i ukośne) — migotanie słońca
            val tw = if (ph >= 0f) Math.sin(ph * Math.PI * 2).toFloat() else 0f
            for ((k, a) in d.withIndex()) {
                val rad = Math.toRadians(a)
                val cs = Math.cos(rad).toFloat()
                val sn = Math.sin(rad).toFloat()
                val ext = if (k % 2 == 0) 0.22f * tw else -0.22f * tw
                c.drawLine(cx + cs * r * 1.35f, cy + sn * r * 1.35f, cx + cs * r * (1.85f + ext), cy + sn * r * (1.85f + ext), p)
            }
            p.style = Paint.Style.FILL
        }
        circle(c, p, cx, cy, r, SUN, outline, o)
    }

    private fun moon(c: Canvas, p: Paint, cx: Float, cy: Float, r: Float) {
        val a = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        val b = Path().apply { addCircle(cx + r * 0.55f, cy - r * 0.35f, r * 0.85f, Path.Direction.CW) }
        a.op(b, Path.Op.DIFFERENCE)
        p.style = Paint.Style.FILL
        p.color = MOON
        c.drawPath(a, p)
    }

    /** Rysuje ikonę w kwadracie s×s o lewym górnym rogu (x,y). */
    fun draw(
        c: Canvas, p: Paint, kind: WeatherCodes.Kind, day: Boolean,
        x: Float, y: Float, s: Float, outline: Int?, phase: Float = -1f,
    ) = synchronized(this) {
        ph = phase
        try { drawNow(c, p, kind, day, x, y, s, outline) } finally { ph = -1f }
    }

    private fun drawNow(
        c: Canvas, p: Paint, kind: WeatherCodes.Kind, day: Boolean,
        x: Float, y: Float, s: Float, outline: Int?,
    ) {
        val big = s >= 12f
        // przesunięcie spadających kropel/płatków: od 0 do ~0,14 ikony, potem od nowa
        fun fall(i: Int): Float = if (ph < 0f) 0f else (((ph + i * 0.37f) % 1f) * s * 0.16f).let { if (s >= 12f) it.roundToInt().toFloat() else it }
        val o = if (outline != null && big) max(1f, s * 0.06f) else 0f
        val ol = if (big) outline else null
        val cx = x + s / 2f
        val cy = y + s / 2f
        p.style = Paint.Style.FILL
        when (kind) {
            WeatherCodes.Kind.CLEAR -> {
                if (day) sun(c, p, cx, cy, s * (if (big) 0.26f else 0.34f), big, ol, o)
                else moon(c, p, cx, cy, s * 0.36f)
            }
            WeatherCodes.Kind.PARTLY -> {
                if (day) sun(c, p, x + s * 0.64f, y + s * 0.32f, s * 0.2f, false, ol, o)
                else moon(c, p, x + s * 0.62f, y + s * 0.34f, s * 0.26f)
                cloudShape(c, p, x + s * 0.02f, y + s * 0.30f, s * 0.92f, CLOUD, ol, o)
            }
            WeatherCodes.Kind.CLOUD -> {
                cloudShape(c, p, x + s * 0.02f, y + s * 0.2f, s * 0.96f, CLOUD, ol, o)
            }
            WeatherCodes.Kind.FOG -> {
                cloudShape(c, p, x + s * 0.04f, y + s * 0.08f, s * 0.9f, CLOUD_DARK, ol, o)
                p.color = CLOUD
                val lh = max(1f, s * 0.07f)
                c.drawRect(x + s * 0.12f, y + s * 0.70f, x + s * 0.88f, y + s * 0.70f + lh, p)
                c.drawRect(x + s * 0.22f, y + s * 0.84f, x + s * 0.96f, y + s * 0.84f + lh, p)
            }
            WeatherCodes.Kind.RAIN -> {
                cloudShape(c, p, x + s * 0.04f, y + s * 0.04f, s * 0.9f, CLOUD_DARK, ol, o)
                p.color = DROP
                p.style = Paint.Style.STROKE
                p.strokeWidth = max(1f, s * 0.08f)
                for (i in 0..2) {
                    val dx = x + s * (0.28f + 0.22f * i)
                    val f = fall(i)
                    c.drawLine(dx + s * 0.05f - f * 0.3f, y + s * 0.62f + f, dx - s * 0.03f - f * 0.3f, y + s * 0.84f + f, p)
                }
                p.style = Paint.Style.FILL
            }
            WeatherCodes.Kind.SNOW -> {
                cloudShape(c, p, x + s * 0.04f, y + s * 0.04f, s * 0.9f, CLOUD_DARK, ol, o)
                p.color = SNOW
                val d = max(1f, s * 0.1f)
                for (i in 0..2) {
                    val dx = x + s * (0.26f + 0.24f * i)
                    val dy = y + s * (if (i == 1) 0.80f else 0.70f) + fall(i)
                    c.drawRect(dx, dy, dx + d, dy + d, p)
                }
            }
            WeatherCodes.Kind.STORM -> {
                cloudShape(c, p, x + s * 0.04f, y + s * 0.02f, s * 0.9f, CLOUD_DARK, ol, o)
                p.color = BOLT
                val b = Path().apply {
                    moveTo(x + s * 0.55f, y + s * 0.56f)
                    lineTo(x + s * 0.36f, y + s * 0.80f)
                    lineTo(x + s * 0.50f, y + s * 0.80f)
                    lineTo(x + s * 0.42f, y + s * 1.00f)
                    lineTo(x + s * 0.68f, y + s * 0.70f)
                    lineTo(x + s * 0.53f, y + s * 0.70f)
                    close()
                }
                // błysk: w części klatek piorun znika, a w jednej jest jaśniejszy
                if (ph < 0f || ph < 0.5f || ph >= 0.84f) c.drawPath(b, p)
            }
        }
    }

    fun round(v: Float): Float = v.roundToInt().toFloat()
    fun minOf3(a: Float, b: Float, c: Float): Float = min(a, min(b, c))
}
