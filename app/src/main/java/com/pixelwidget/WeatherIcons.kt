package com.pixelwidget

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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

/**
 * Nowoczesne, kolorowe ikony pogody (gładkie motywy i ekran pogody): gradienty, delikatny cień i obrys,
 * osobne warianty dla kodów WMO — mżawka, deszcz słaby/umiarkowany/ulewa, przelotne opady, marznące opady,
 * śnieg, deszcz ze śniegiem, grad, burza, mgła; noc z księżycem.
 */
object WeatherArt {
    /** Faza animacji 0..1 (klatki widgetu); < 0 = ikona nieruchoma. */
    private var ph = -1f
    private const val SUN_A = 0xFFFFF3A0.toInt()
    private const val SUN_B = 0xFFFFC93C.toInt()
    private const val SUN_C = 0xFFFF9F1C.toInt()
    private const val RAY = 0xFFFFB830.toInt()
    private const val RAIN = 0xFF3FA2FF.toInt()
    private const val DRIZZLE = 0xFF7CC4FF.toInt()
    private const val ICE = 0xFF9FE3FF.toInt()
    private const val FLAKE_EDGE = 0xFF7FA6D6.toInt()
    private const val BOLT = 0xFFFFD23F.toInt()
    private const val BOLT_EDGE = 0xFFE39B00.toInt()
    private const val FOG = 0xFFC9D2E1.toInt()

    private class Tone(val top: Int, val bottom: Int, val edge: Int)
    private val LIGHT = Tone(0xFFFFFFFF.toInt(), 0xFFDCE4F2.toInt(), 0xFF9FAAC0.toInt())
    private val GREY = Tone(0xFFDDE3EE.toInt(), 0xFFA7B2C6.toInt(), 0xFF7D889D.toInt())
    private val DARK = Tone(0xFFA3ABBD.toInt(), 0xFF666E83.toInt(), 0xFF4E556A.toInt())

    private fun cloudPath(x: Float, y: Float, w: Float): Path {
        val a = Path().apply { addCircle(x + w * 0.29f, y + w * 0.40f, w * 0.19f, Path.Direction.CW) }
        val b = Path().apply { addCircle(x + w * 0.53f, y + w * 0.30f, w * 0.25f, Path.Direction.CW) }
        val c = Path().apply { addCircle(x + w * 0.76f, y + w * 0.43f, w * 0.17f, Path.Direction.CW) }
        val r = Path().apply { addRoundRect(android.graphics.RectF(x + w * 0.06f, y + w * 0.36f, x + w * 0.94f, y + w * 0.60f), w * 0.12f, w * 0.12f, Path.Direction.CW) }
        a.op(b, Path.Op.UNION); a.op(c, Path.Op.UNION); a.op(r, Path.Op.UNION)
        return a
    }

    private fun cloud(cv: Canvas, x: Float, y: Float, w: Float, t: Tone) {
        val path = cloudPath(x, y, w)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // cień
        val sh = Path(path).apply { offset(0f, w * 0.035f) }
        p.color = 0x33000000
        cv.drawPath(sh, p)
        p.color = 0xFFFFFFFF.toInt()   // pełna krycie — inaczej gradient przejmie przezroczystość cienia
        p.shader = android.graphics.LinearGradient(0f, y + w * 0.05f, 0f, y + w * 0.6f, t.top, t.bottom, android.graphics.Shader.TileMode.CLAMP)
        cv.drawPath(path, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        p.strokeWidth = max(1f, w * 0.022f)
        p.color = (t.edge and 0x00FFFFFF) or 0x99000000.toInt()
        cv.drawPath(path, p)
    }

    private fun sun(cv: Canvas, cx: Float, cy: Float, r: Float, rays: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (rays) {
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = max(1.2f, r * 0.2f)
            p.color = RAY
            // animacja: promienie powoli się obracają i „oddychają”
            val rot = if (ph >= 0f) ph * 45.0 else 0.0
            val pulse = if (ph >= 0f) 0.12f * Math.sin(ph * Math.PI * 2).toFloat() else 0f
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0 + 22.5 + rot)
                val cs = Math.cos(a).toFloat(); val sn = Math.sin(a).toFloat()
                cv.drawLine(cx + cs * r * 1.32f, cy + sn * r * 1.32f, cx + cs * r * (1.72f + pulse), cy + sn * r * (1.72f + pulse), p)
            }
            p.style = Paint.Style.FILL
        }
        p.color = 0x22FFC93C
        cv.drawCircle(cx, cy, r * 1.18f, p)
        p.color = 0xFFFFFFFF.toInt()
        p.shader = android.graphics.RadialGradient(cx - r * 0.35f, cy - r * 0.35f, r * 1.4f, intArrayOf(SUN_A, SUN_B, SUN_C), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
        cv.drawCircle(cx, cy, r, p)
    }

    private fun moon(cv: Canvas, cx: Float, cy: Float, r: Float, stars: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0x22FFF2B0
        cv.drawCircle(cx, cy, r * 1.2f, p)
        val a = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        val b = Path().apply { addCircle(cx + r * 0.52f, cy - r * 0.38f, r * 0.82f, Path.Direction.CW) }
        a.op(b, Path.Op.DIFFERENCE)
        p.color = 0xFFFFFFFF.toInt()
        p.shader = android.graphics.LinearGradient(cx - r, cy - r, cx + r, cy + r, 0xFFFFF8D6.toInt(), 0xFFF0C95A.toInt(), android.graphics.Shader.TileMode.CLAMP)
        cv.drawPath(a, p)
        p.shader = null
        if (stars) {
            p.color = 0xFFFFF5C8.toInt()
            val tw = if (ph >= 0f) Math.sin(ph * Math.PI * 2).toFloat() else 0f
            star(cv, p, cx + r * 1.05f, cy - r * 0.55f, r * 0.16f * (1f + 0.35f * tw))
            star(cv, p, cx + r * 0.65f, cy + r * 0.55f, r * 0.11f * (1f - 0.35f * tw))
        }
    }

    private fun star(cv: Canvas, p: Paint, x: Float, y: Float, r: Float) {
        val s = Path()
        s.moveTo(x, y - r); s.quadTo(x, y, x + r, y); s.quadTo(x, y, x, y + r); s.quadTo(x, y, x - r, y); s.quadTo(x, y, x, y - r)
        cv.drawPath(s, p)
    }

    private fun drops(cv: Canvas, x0: Float, y0: Float, w: Float, n: Int, len: Float, width: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = width; this.color = color }
        for (i in 0 until n) {
            val f = fall(i, len * 0.9f)
            val fx = x0 + w * (i + 0.5f) / n - f * 0.2f
            val fy = y0 + (if (i % 2 == 1) len * 0.35f else 0f) + f
            if (ph >= 0f) p.alpha = (255 * (1f - 0.55f * f / (len * 0.9f))).toInt()
            cv.drawLine(fx + len * 0.28f, fy, fx - len * 0.12f, fy + len, p)
        }
    }

    private fun dots(cv: Canvas, x0: Float, y0: Float, w: Float, n: Int, r: Float, color: Int, edge: Int? = null) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until n) {
            val fx = x0 + w * (i + 0.5f) / n
            val fy = y0 + (if (i % 2 == 1) r * 2.6f else 0f) + fall(i, r * 4f)
            if (edge != null) { p.color = edge; cv.drawCircle(fx, fy, r * 1.25f, p) }
            p.color = color
            cv.drawCircle(fx, fy, r, p)
        }
    }

    private fun flakes(cv: Canvas, x0: Float, y0: Float, w: Float, n: Int, r: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        for (i in 0 until n) {
            val f = fall(i, r * 2.2f)
            val fx = x0 + w * (i + 0.5f) / n + (if (ph >= 0f) Math.sin((ph + i * 0.3f) * Math.PI * 2).toFloat() * r * 0.4f else 0f)
            val fy = y0 + r + (if (i % 2 == 1) r * 1.4f else 0f) + f
            for (pass in 0..1) {
                p.strokeWidth = if (pass == 0) r * 0.5f else r * 0.26f
                p.color = if (pass == 0) FLAKE_EDGE else 0xFFFFFFFF.toInt()
                for (k in 0 until 3) {
                    val a = Math.toRadians(k * 60.0 + 90)
                    val dx = Math.cos(a).toFloat() * r; val dy = Math.sin(a).toFloat() * r
                    cv.drawLine(fx - dx, fy - dy, fx + dx, fy + dy, p)
                }
            }
        }
    }

    private fun bolt(cv: Canvas, x: Float, y: Float, s: Float) {
        // błysk: piorun znika na chwilę, potem wraca
        if (ph in 0.5f..0.83f) return
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val b = Path()
        b.moveTo(x + s * 0.55f, y); b.lineTo(x + s * 0.12f, y + s * 0.58f); b.lineTo(x + s * 0.42f, y + s * 0.58f)
        b.lineTo(x + s * 0.28f, y + s); b.lineTo(x + s * 0.86f, y + s * 0.36f); b.lineTo(x + s * 0.54f, y + s * 0.36f); b.close()
        p.color = BOLT; cv.drawPath(b, p)
        p.style = Paint.Style.STROKE; p.strokeJoin = Paint.Join.ROUND; p.strokeWidth = max(1f, s * 0.06f); p.color = BOLT_EDGE
        cv.drawPath(b, p)
    }

    private fun fogLines(cv: Canvas, x: Float, y: Float, s: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = s * 0.065f; color = FOG }
        cv.drawLine(x + s * 0.16f, y + s * 0.68f, x + s * 0.84f, y + s * 0.68f, p)
        cv.drawLine(x + s * 0.26f, y + s * 0.80f, x + s * 0.92f, y + s * 0.80f, p)
        cv.drawLine(x + s * 0.10f, y + s * 0.92f, x + s * 0.70f, y + s * 0.92f, p)
    }

    /** Przesunięcie spadającego elementu [i] (0..[range]) dla bieżącej fazy. */
    private fun fall(i: Int, range: Float): Float = if (ph < 0f) 0f else ((ph + i * 0.37f) % 1f) * range

    /** Ikona dla kodu WMO; [phase] 0..1 = klatka animacji (deszcz spada, promienie się obracają, piorun błyska). */
    fun draw(cv: Canvas, code: Int, day: Boolean, x: Float, y: Float, s: Float, phase: Float) = synchronized(this) {
        ph = phase
        try { drawImpl(cv, code, day, x, y, s) } finally { ph = -1f }
    }

    /** Ikona dla kodu WMO w kwadracie s×s (lewy górny róg x,y). */
    fun draw(cv: Canvas, code: Int, day: Boolean, x: Float, y: Float, s: Float) = synchronized(this) {
        ph = -1f
        drawImpl(cv, code, day, x, y, s)
    }

    private fun drawImpl(cv: Canvas, code: Int, day: Boolean, x: Float, y: Float, s: Float) {
        fun peek() { if (day) sun(cv, x + s * 0.68f, y + s * 0.28f, s * 0.17f, true) else moon(cv, x + s * 0.68f, y + s * 0.28f, s * 0.17f, false) }
        val cx = x + s * 0.06f; val cy = y + s * 0.06f; val cw = s * 0.88f   // chmura nad opadami
        when (code) {
            0 -> if (day) sun(cv, x + s / 2, y + s / 2, s * 0.24f, true) else moon(cv, x + s * 0.46f, y + s * 0.52f, s * 0.3f, true)
            1 -> {
                if (day) sun(cv, x + s * 0.42f, y + s * 0.40f, s * 0.21f, true) else moon(cv, x + s * 0.42f, y + s * 0.42f, s * 0.24f, false)
                cloud(cv, x + s * 0.40f, y + s * 0.50f, s * 0.56f, LIGHT)
            }
            2 -> {
                if (day) sun(cv, x + s * 0.36f, y + s * 0.34f, s * 0.18f, true) else moon(cv, x + s * 0.36f, y + s * 0.36f, s * 0.2f, false)
                cloud(cv, x + s * 0.12f, y + s * 0.30f, s * 0.84f, LIGHT)
            }
            3 -> {
                cloud(cv, x + s * 0.30f, y + s * 0.10f, s * 0.66f, GREY)
                cloud(cv, x + s * 0.04f, y + s * 0.30f, s * 0.86f, LIGHT)
            }
            45, 48 -> {
                cloud(cv, x + s * 0.10f, y + s * 0.04f, s * 0.80f, GREY)
                fogLines(cv, x, y, s)
            }
            51, 53, 55 -> {
                cloud(cv, cx, cy, cw, GREY)
                dots(cv, x + s * 0.2f, y + s * 0.70f, s * 0.6f, if (code == 51) 3 else if (code == 53) 4 else 5, s * 0.035f, DRIZZLE)
            }
            56, 57 -> {
                cloud(cv, cx, cy, cw, GREY)
                drops(cv, x + s * 0.2f, y + s * 0.64f, s * 0.36f, 2, s * 0.18f, s * 0.055f, ICE)
                flakes(cv, x + s * 0.56f, y + s * 0.66f, s * 0.22f, 1, s * 0.07f)
            }
            61, 63, 65 -> {
                cloud(cv, cx, cy, cw, if (code == 65) DARK else GREY)
                drops(cv, x + s * 0.18f, y + s * 0.64f, s * 0.64f, if (code == 61) 2 else if (code == 63) 3 else 4, s * 0.2f, s * (if (code == 65) 0.065f else 0.055f), RAIN)
            }
            66, 67 -> {
                cloud(cv, cx, cy, cw, GREY)
                drops(cv, x + s * 0.18f, y + s * 0.64f, s * 0.4f, 2, s * 0.2f, s * 0.055f, ICE)
                dots(cv, x + s * 0.6f, y + s * 0.74f, s * 0.22f, 1, s * 0.05f, 0xFFE6F4FF.toInt(), FLAKE_EDGE)
            }
            71, 73, 75 -> {
                cloud(cv, cx, cy, cw, GREY)
                flakes(cv, x + s * 0.18f, y + s * 0.64f, s * 0.64f, if (code == 71) 2 else if (code == 73) 3 else 4, s * 0.075f)
            }
            77 -> {
                cloud(cv, cx, cy, cw, GREY)
                dots(cv, x + s * 0.2f, y + s * 0.70f, s * 0.6f, 4, s * 0.035f, 0xFFFFFFFF.toInt(), FLAKE_EDGE)
            }
            80, 81, 82 -> {
                peek()
                cloud(cv, x + s * 0.04f, y + s * 0.10f, s * 0.84f, if (code == 82) DARK else LIGHT)
                drops(cv, x + s * 0.16f, y + s * 0.66f, s * 0.6f, if (code == 80) 2 else 3, s * 0.2f, s * 0.055f, RAIN)
            }
            85, 86 -> {
                peek()
                cloud(cv, x + s * 0.04f, y + s * 0.10f, s * 0.84f, LIGHT)
                flakes(cv, x + s * 0.16f, y + s * 0.66f, s * 0.6f, if (code == 85) 2 else 3, s * 0.075f)
            }
            95 -> {
                cloud(cv, cx, y + s * 0.02f, cw, DARK)
                bolt(cv, x + s * 0.36f, y + s * 0.50f, s * 0.36f)
                drops(cv, x + s * 0.12f, y + s * 0.66f, s * 0.2f, 1, s * 0.18f, s * 0.05f, RAIN)
                drops(cv, x + s * 0.70f, y + s * 0.66f, s * 0.2f, 1, s * 0.18f, s * 0.05f, RAIN)
            }
            96, 99 -> {
                cloud(cv, cx, y + s * 0.02f, cw, DARK)
                bolt(cv, x + s * 0.36f, y + s * 0.50f, s * 0.36f)
                dots(cv, x + s * 0.12f, y + s * 0.74f, s * 0.22f, 1, s * 0.045f, 0xFFE6F4FF.toInt(), FLAKE_EDGE)
                dots(cv, x + s * 0.68f, y + s * 0.72f, s * 0.22f, 1, s * 0.045f, 0xFFE6F4FF.toInt(), FLAKE_EDGE)
            }
            else -> cloud(cv, x + s * 0.04f, y + s * 0.2f, s * 0.92f, LIGHT)
        }
    }
}
