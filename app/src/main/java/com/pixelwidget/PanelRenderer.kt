package com.pixelwidget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pędzel do widgetów panelu, Mochi i pogody. Rysuje na siatce logicznej (w motywach pixel 1 piksel
 * logiczny = kilka pikseli ekranu, skalowane bez wygładzania), a napisy w pełnej rozdzielczości.
 */
class Px(ctx: Context, val cfg: Config, val wPx: Int, val hPx: Int, val density: Float) {
    val cfgCtx: Context = ctx
    val spec = Themes.byId(cfg.themeId)
    val pixel = spec.pixel
    val scale: Int = if (pixel) max(2, (spec.pixelDp * density).roundToInt()) else 1
    val W: Float = (wPx / scale).toFloat()
    val H: Float = (hPx / scale).toFloat()
    private val low = Bitmap.createBitmap(max(1, wPx / scale), max(1, hPx / scale), Bitmap.Config.ARGB_8888)
    val c = Canvas(low)
    val tf: Typeface = Fonts.typeface(ctx, cfg)
    val tfSmall: Typeface = Fonts.smallTypeface(ctx, cfg)
    val fp = Paint().apply { isAntiAlias = !pixel; style = Paint.Style.FILL; isFilterBitmap = !pixel }
    private val tp = Paint().apply { isAntiAlias = true; isSubpixelText = true; isLinearText = true }
    val locale = Locale("pl", "PL")
    val u: Float = if (pixel) 1f else max(1f, density)

    /** rozmiar w jednostkach logicznych odpowiadający [v] dp */
    /** powiększenie wszystkiego (ustawienie „Wielkość tekstu i elementów”) */
    val zoom: Float = cfg.uiScale / 100f

    fun dp(v: Float): Float = v * density / scale * zoom

    /** Rozmiar czcionki: [n] dp, może się zmniejszyć do [fit], ale nigdy poniżej czytelnego minimum. */
    fun font(n: Float, fit: Float): Float = max(dp(n * 0.9f), min(dp(n * 1.1f), fit))

    private class Op(val s: String, val x: Float, val base: Float, val size: Float, val color: Int, val align: Paint.Align, val big: Boolean, val strike: Boolean, val face: Typeface? = null, val clip: RectF? = null)
    private val ops = ArrayList<Op>()

    private class Img(val b: Bitmap, val x: Float, val y: Float, val w: Float, val h: Float, val smooth: Boolean, val clip: RectF? = null)
    private val imgs = ArrayList<Img>()

    // ---------- granice klocka: nic nie wychodzi poza kartę ----------
    private var clip: RectF? = null
    private var clipName = ""
    /** Do testów: napisy, które nie zmieściły się w swoim klocku (zostały przycięte). */
    val overflow = ArrayList<String>()

    fun beginBlock(name: String, x: Float, y: Float, w: Float, h: Float) {
        endBlock()
        clip = RectF(x, y, x + w, y + h)
        clipName = name
        c.save()
        c.clipRect(clip!!)
    }

    fun endBlock() {
        if (clip != null) { c.restore(); clip = null }
    }

    private fun checkFit(s: String, left: Float, top: Float, right: Float, bottom: Float) {
        val r = clip ?: return
        val tol = 0.6f
        if (left < r.left - tol || right > r.right + tol || top < r.top - tol || bottom > r.bottom + tol)
            overflow += "$clipName: „$s” (${(left - r.left).toInt()}, ${(r.right - right).toInt()}, ${(top - r.top).toInt()}, ${(r.bottom - bottom).toInt()})"
    }

    fun withAlpha(col: Int, a: Int): Int = Color.argb(a.coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))
    fun lum(col: Int): Float = (0.299f * Color.red(col) + 0.587f * Color.green(col) + 0.114f * Color.blue(col)) / 255f

    // ---------- tekst (zawsze rysowany na końcu w pełnej rozdzielczości) ----------

    private fun paint(size: Float, big: Boolean): Paint {
        tp.typeface = if (big) tf else tfSmall
        tp.textSize = size * scale
        return tp
    }

    fun width(s: String, size: Float, big: Boolean = false): Float = paint(size, big).measureText(s) / scale

    private val capCache = HashMap<Boolean, Float>()
    fun capRatio(big: Boolean): Float = capCache.getOrPut(big) {
        val pp = paint(100f / scale, big)
        val r = Rect()
        pp.getTextBounds("0123456789AĘ", 0, 12, r)
        val v = -r.top / 100f
        if (v > 0.2f) v else 0.72f
    }

    fun cap(size: Float, big: Boolean = false) = size * capRatio(big)

    fun fit(s: String, maxW: Float, maxSize: Float, minSize: Float, big: Boolean = false): Float {
        val w = width(s, 100f, big)
        val sz = if (w > 0f) min(maxSize, maxW * 100f / w) else maxSize
        return max(minSize, sz)
    }

    fun ellipsize(s: String, size: Float, maxW: Float, big: Boolean = false): String {
        if (width(s, size, big) <= maxW) return s
        var t = s
        while (t.length > 1 && width("$t…", size, big) > maxW) t = t.substring(0, t.length - 1)
        return if (t.length <= 1) "" else "$t…"
    }

    /** Tekst; [top] = górna krawędź wersalików. Zwraca szerokość. */
    fun text(s: String, x: Float, top: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT, big: Boolean = false, strike: Boolean = false): Float {
        if (s.isEmpty()) return 0f
        var str = s
        var w = width(str, size, big)
        val r = clip
        if (r != null) {
            // za szeroko: wielokropek zamiast ucięcia w pół litery
            val room = when (align) {
                Paint.Align.LEFT -> r.right - x
                Paint.Align.RIGHT -> x - r.left
                else -> 2 * minOf(x - r.left, r.right - x)
            }
            if (w > room + 0.6f) {
                checkFit(s, if (align == Paint.Align.LEFT) x else x - w, top, if (align == Paint.Align.RIGHT) x else x + w, top)
                str = ellipsize(s, size, room, big)
                if (str.isEmpty()) return 0f
                w = width(str, size, big)
            }
            // za nisko/za wysoko: wiersz, który by się nie zmieścił, pomijamy
            val capH = cap(size, big)
            if (top + capH * 0.6f > r.bottom || top + capH * 0.4f < r.top) {
                checkFit(s, x, top, x, top + capH + size * 0.2f)
                return 0f
            }
        }
        ops.add(Op(str, x, top + cap(size, big), size, color, align, big, strike, clip = r?.let { RectF(it) }))
        return w
    }

    /** Ikona-znak (Material Icons) wyśrodkowana w punkcie (cx, cy), rysowana w pełnej rozdzielczości. */
    fun glyph(face: Typeface, g: String, cx: Float, cy: Float, size: Float, color: Int) {
        tp.typeface = face
        tp.textSize = size * scale
        val fm = tp.fontMetrics
        val base = cy - (fm.ascent + fm.descent) / 2f / scale
        ops.add(Op(g, cx, base, size, color, Paint.Align.CENTER, false, false, face, clip = clip?.let { RectF(it) }))
    }

    /** Ikona kafelka/sekcji: w motywach pixel jako pixel art na siatce, w gładkich jako ostra ikona. */
    fun icon(ctx: Context, spec: String, x: Float, y: Float, s: Float, color: Int, appIcon: Bitmap? = null) {
        if (spec.startsWith("mi:") && !pixel) {
            val g = Icons.glyph(ctx, spec.removePrefix("mi:")) ?: return
            glyph(Icons.typeface(ctx), g, x + s / 2, y + s / 2, s, color)
            return
        }
        if (spec == "app" && !pixel && appIcon != null) { image(appIcon, x, y, s, s); return }
        val n = max(6, s.roundToInt())
        val b = Icons.render(ctx, spec, if (pixel) n else (n * scale), color, if (pixel) 0xFF1A1420.toInt() else null, pixel, appIcon, cfg) ?: return
        if (pixel) {
            c.drawBitmap(b, x.roundToInt().toFloat(), y.roundToInt().toFloat(), Paint().apply { isFilterBitmap = false })
        } else image(b, x, y, s, s)
    }

    /** Karta klocka w stylu wybranym w ustawieniach (szkło, pełna, obrys, brak) albo wg motywu. */
    fun blockCard(x: Float, y: Float, w: Float, h: Float, accent: Boolean = false) {
        val style = if (cfg.cardStyle == "auto") when {
            pixel -> "pixel"
            cfg.themeId == "basic" -> "none"
            cfg.themeId == "material_you" -> "solid"
            else -> "glass"
        } else if (pixel && cfg.cardStyle != "none") "pixel" else cfg.cardStyle
        val r = if (pixel) 0f else dp(4f + cfg.radius * 6f)
        val dark = lum(cfg.bgColor) < 0.5f
        when (style) {
            "pixel" -> card(x, y, w, h, withAlpha(cfg.textColor, if (dark) 16 else 28), withAlpha(if (accent) cfg.accentColor else cfg.accent2Color, 150))
            "glass" -> card(x, y, w, h, withAlpha(cfg.textColor, if (dark) 20 else 34), withAlpha(Color.WHITE, 36), r)
            "solid" -> card(x, y, w, h, withAlpha(blend(cfg.bgColor, cfg.accent2Color, 0.18f), 235), null, r)
            "outline" -> card(x, y, w, h, Color.TRANSPARENT, withAlpha(cfg.accentColor, 150), r)
        }
    }

    fun blend(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt(),
    )

    /** Rysuje bitmapę 1:1 w pikselach logicznych (np. klatka Mochi wtopiona w tło na starszych Androidach). */
    fun drawLogical(b: Bitmap, x: Float, y: Float, w: Float, h: Float) {
        c.drawBitmap(b, null, RectF(x, y, x + w, y + h), Paint().apply { isFilterBitmap = !pixel })
    }

    /** Położenie natywnego TextClock (w pikselach bitmapy) dla tekstu o górze wersalików [top]. */
    fun clockPos(x: Float, top: Float, size: Float, big: Boolean): IntArray {
        val pp = paint(size, big)
        return intArrayOf((x * scale).roundToInt(), (top * scale + pp.ascent() + cap(size, big) * scale).roundToInt())
    }

    // ---------- kształty ----------

    fun rect(x: Float, y: Float, w: Float, h: Float, color: Int) {
        if (w <= 0f || h <= 0f) return
        fp.style = Paint.Style.FILL
        fp.color = color
        if (pixel) c.drawRect(x.roundToInt().toFloat(), y.roundToInt().toFloat(), (x + w).roundToInt().toFloat(), (y + h).roundToInt().toFloat(), fp)
        else c.drawRect(x, y, x + w, y + h, fp)
    }

    /** Karta / ramka: pixel = schodkowe rogi i obwódka, gładki = zaokrąglony prostokąt. */
    fun card(x0: Float, y0: Float, w0: Float, h0: Float, fill: Int, border: Int?, radius: Float = dp(12f)) {
        if (pixel) {
            val x = x0.roundToInt().toFloat()
            val y = y0.roundToInt().toFloat()
            val w = (x0 + w0).roundToInt() - x
            val h = (y0 + h0).roundToInt() - y
            rect(x + 2, y + 1, w - 4, h - 2, fill)
            rect(x + 1, y + 2, w - 2, h - 4, fill)
            if (border != null) {
                rect(x + 2, y, w - 4, 1f, border); rect(x + 2, y + h - 1, w - 4, 1f, border)
                rect(x, y + 2, 1f, h - 4, border); rect(x + w - 1, y + 2, 1f, h - 4, border)
                rect(x + 1, y + 1, 1f, 1f, border); rect(x + w - 2, y + 1, 1f, 1f, border)
                rect(x + 1, y + h - 2, 1f, 1f, border); rect(x + w - 2, y + h - 2, 1f, 1f, border)
            }
        } else {
            fp.style = Paint.Style.FILL
            fp.color = fill
            c.drawRoundRect(RectF(x0, y0, x0 + w0, y0 + h0), radius, radius, fp)
            if (border != null) {
                fp.style = Paint.Style.STROKE
                fp.strokeWidth = max(1f, density * 0.8f)
                fp.color = border
                val i = fp.strokeWidth / 2f
                c.drawRoundRect(RectF(x0 + i, y0 + i, x0 + w0 - i, y0 + h0 - i), radius, radius, fp)
                fp.style = Paint.Style.FILL
            }
        }
    }

    /** Pasek postępu w stylu „paska życia”. */
    fun bar(x: Float, y: Float, w: Float, h: Float, frac: Float, color: Int) {
        val f = frac.coerceIn(0f, 1f)
        if (pixel) {
            rect(x, y, w, h, withAlpha(Color.BLACK, 110))
            rect(x, y, w, 1f, withAlpha(cfg.textColor, 70))
            rect(x + 1, y + 1, (w - 2) * f, h - 2, color)
            if (h >= 4) rect(x + 1, y + 1, (w - 2) * f, 1f, withAlpha(Color.WHITE, 90))
        } else {
            fp.color = withAlpha(cfg.textColor, 45)
            c.drawRoundRect(RectF(x, y, x + w, y + h), h / 2, h / 2, fp)
            fp.color = color
            if (f > 0f) c.drawRoundRect(RectF(x, y, x + max(h, w * f), y + h), h / 2, h / 2, fp)
        }
    }

    /** Obrazek (okładka, ikona); w motywach pixel bez wygładzania. */
    fun image(b: Bitmap, x: Float, y: Float, w: Float, h: Float) {
        if (pixel) {
            val n = max(4, min(w, h).roundToInt())
            val small = Bitmap.createScaledBitmap(b, n, n, true)
            val np = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
            c.drawBitmap(small, null, RectF(x, y, x + w, y + h), np)
        } else {
            imgs.add(Img(b, x, y, w, h, true, clip?.let { RectF(it) }))
        }
    }

    fun sprite(s: Sprite, x: Float, y: Float, pal: Map<Char, Int>, outline: Int? = null) {
        if (pixel) Sprites.draw(c, s, x.roundToInt(), y.roundToInt(), pal, fp, outline)
        else {
            // w gładkich motywach sprite powiększony do ~dp(1.6) na piksel
            val k = max(1f, dp(1.6f))
            for ((j, row) in s.rows.withIndex()) for ((i, ch) in row.withIndex()) {
                val col = pal[ch] ?: continue
                rect(x + i * k, y + j * k, k + 0.5f, k + 0.5f, col)
            }
        }
    }

    fun spriteW(s: Sprite) = if (pixel) s.w.toFloat() else s.w * max(1f, dp(1.6f))
    fun spriteH(s: Sprite) = if (pixel) s.h.toFloat() else s.h * max(1f, dp(1.6f))

    fun triangle(cx: Float, cy: Float, s: Float, dir: Int, color: Int) {
        // dir: 1 = w prawo, -1 = w lewo
        if (pixel) {
            val n = max(2, s.roundToInt())
            for (i in 0 until n) {
                val hh = (n - i) * 2 - 1
                val x = if (dir > 0) cx - n / 2f + i else cx + n / 2f - i - 1
                rect(x, cy - hh / 2f, 1f, hh.toFloat(), color)
            }
        } else {
            val path = android.graphics.Path()
            if (dir > 0) { path.moveTo(cx - s / 2, cy - s); path.lineTo(cx + s / 2, cy); path.lineTo(cx - s / 2, cy + s) }
            else { path.moveTo(cx + s / 2, cy - s); path.lineTo(cx - s / 2, cy); path.lineTo(cx + s / 2, cy + s) }
            path.close()
            fp.color = color
            c.drawPath(path, fp)
        }
    }

    /** Szkielet ładowania: kilka przygaszonych pasków zamiast napisu „Pobieram…”. */
    fun skeleton(x: Float, y: Float, w: Float, h: Float, rows: Int, color: Int) {
        val rh = max(dp(7f), min(dp(11f), h / (rows * 2.2f)))
        var cy = y
        for (i in 0 until rows) {
            if (cy + rh > y + h) break
            val frac = floatArrayOf(0.92f, 0.74f, 0.84f, 0.6f)[i % 4]
            card(x, cy, w * frac, rh, withAlpha(color, 38), null, rh / 2)
            cy += rh * 2.1f
        }
    }

    fun weatherIcon(code: Int, day: Boolean, x: Float, y: Float, s: Float, fx: Boolean = false) {
        val outline: Int? = 0xFF2A2140.toInt()
        // główna ikona: przy animacji rysuje ją nakładka z klatkami (nie tło)
        if (fx && WeatherFx.claim(code, day, x, y, if (pixel) s.roundToInt().toFloat() else s, pixel, scale, if (pixel) outline else null)) return
        if (!pixel) { WeatherArt.draw(c, code, day, x, y, s); return }
        WeatherIcons.draw(c, fp, WeatherCodes.kind(code), day, x, y, if (pixel) s.roundToInt().toFloat() else s, outline)
    }

    /** Tło całego widgetu. */
    fun background() {
        if (cfg.bgAlpha <= 0) return
        val bg = withAlpha(cfg.bgColor, cfg.bgAlpha * 255 / 100)
        if (pixel) card(0f, 0f, W, H, bg, cfg.accentColor)
        else card(0f, 0f, W, H, bg, withAlpha(Color.WHITE, 40), min(W, H) * 0.08f)
    }

    fun gear() {
        val col = withAlpha(cfg.textColor, 150)
        if (pixel) Sprites.draw(c, Sprites.GEAR, (W - 9f).toInt(), 1, mapOf('a' to col), fp)
        else {
            val r = dp(4f)
            val cx = W - dp(14f)
            val cy = dp(14f)
            fp.style = Paint.Style.STROKE
            fp.strokeWidth = max(1.5f, r * 0.5f)
            fp.color = col
            c.drawCircle(cx, cy, r, fp)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                c.drawLine(cx + Math.cos(a).toFloat() * r * 1.2f, cy + Math.sin(a).toFloat() * r * 1.2f, cx + Math.cos(a).toFloat() * r * 1.7f, cy + Math.sin(a).toFloat() * r * 1.7f, fp)
            }
            fp.style = Paint.Style.FILL
        }
    }

    /** Skaluje siatkę do pełnej rozdzielczości i dokłada napisy oraz gładkie obrazki. */
    fun finish(): Bitmap {
        val out = if (scale == 1) low else {
            val o = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
            Canvas(o).drawBitmap(low, null, RectF(0f, 0f, (low.width * scale).toFloat(), (low.height * scale).toFloat()),
                Paint().apply { isFilterBitmap = false; isAntiAlias = false })
            o
        }
        val oc = Canvas(out)
        val k = scale.toFloat()
        val ip = Paint().apply { isFilterBitmap = true; isAntiAlias = true }
        for (i in imgs) {
            val cl = i.clip
            if (cl != null) { oc.save(); oc.clipRect(cl.left * k, cl.top * k, cl.right * k, cl.bottom * k) }
            oc.drawBitmap(i.b, null, RectF(i.x * k, i.y * k, (i.x + i.w) * k, (i.y + i.h) * k), ip)
            if (cl != null) oc.restore()
        }
        for (o in ops) {
            val cl = o.clip
            if (cl != null) { oc.save(); oc.clipRect(cl.left * k, cl.top * k, cl.right * k, cl.bottom * k) }
            drawOp(oc, o, k)
            if (cl != null) oc.restore()
        }
        return out
    }

    private fun drawOp(oc: Canvas, o: Op, k: Float) {
        run {
            val p = paint(o.size, o.big)
            if (o.face != null) p.typeface = o.face
            p.textAlign = o.align
            p.style = Paint.Style.FILL
            if (cfg.textShadow) {
                p.color = Color.argb(160, 0, 0, 0)
                oc.drawText(o.s, o.x * k + max(1f, k * 0.6f), o.base * k + max(1f, k * 0.6f), p)
            }
            p.color = o.color
            oc.drawText(o.s, o.x * k, o.base * k, p)
            if (o.strike) {
                val w = p.measureText(o.s)
                val x0 = when (o.align) { Paint.Align.LEFT -> o.x * k; Paint.Align.CENTER -> o.x * k - w / 2; else -> o.x * k - w }
                val y = o.base * k - cap(o.size, o.big) * k * 0.45f
                val sp = Paint().apply { color = o.color; strokeWidth = max(1.5f, k * 0.5f) }
                oc.drawLine(x0, y, x0 + w, y, sp)
            }
        }
    }
}

/** Wynik rysowania widgetu: tło, natywny zegar i klatki Mochi. */
class Drawn(val bitmap: Bitmap, val clock: ClockPlacement?, val frames: List<Bitmap>, val intervalMs: Int)

object PanelRenderer {
    const val FRAMES = 4

    private fun temp(cfg: Config, v: Double): String {
        val t = if (cfg.fahrenheit) v * 9.0 / 5.0 + 32.0 else v
        return "${t.roundToInt()}°"
    }

    // ================= MOCHI (osobny widget) =================

    fun mochi(ctx: Context, cfg: Config, snap: Snapshot, wPx: Int, hPx: Int, density: Float): Drawn {
        val g = Px(ctx, cfg, wPx, hPx, density)
        g.background()
        BlockRenderer.room(g, cfg, snap, g.dp(4f), g.dp(4f), g.W - g.dp(8f), g.H - g.dp(8f))
        if (cfg.showGear) g.gear()
        val bmp = g.finish()
        val scene = MochiBrain.decideFull(ctx, cfg, snap).first
        val frames = MochiFrames.render(ctx, cfg, snap, scene, wPx, hPx, density, true)
        return Drawn(bmp, null, frames, scene.intervalMs)
    }

    // ================= POGODA =================

    fun weather(ctx: Context, cfg: Config, snap: Snapshot, wPx: Int, hPx: Int, density: Float): Drawn {
        val g = Px(ctx, cfg, wPx, hPx, density)
        g.background()
        if (cfg.showGear) g.gear()
        val pad = g.dp(12f)
        val x = pad
        val y = pad
        val w = g.W - 2 * pad
        val h = g.H - 2 * pad
        val wx = snap.weather
        val s = g.dp(11.5f)
        g.text(g.ellipsize("⌖ ${cfg.city}", s, w * 0.6f), x, y, s, cfg.accentColor)
        if (wx == null) {
            g.text("Pobieranie pogody…", x, y + g.dp(24f), g.dp(14f), cfg.textColor)
            return Drawn(g.finish(), null, emptyList(), 0)
        }
        val compact = h < g.dp(100f)
        val topH = if (compact) h - g.cap(s) - g.dp(6f) else h * 0.48f
        val ty = y + g.cap(s) + g.dp(6f)
        val iconS = min(topH, w * 0.22f)
        g.weatherIcon(wx.code, wx.isDay, x, ty, iconS, fx = true)
        val tStr = temp(cfg, wx.tempC)
        val ts = g.fit(tStr, w * 0.26f, iconS * 0.72f / g.capRatio(true), g.dp(16f), true)
        val tw = g.text(tStr, x + iconS + g.dp(6f), ty + (iconS - g.cap(ts, true)) / 2, ts, cfg.textColor, big = true)
        // opis i szczegóły po prawej
        val dx = x + iconS + g.dp(14f) + tw
        val dw = x + w - dx
        var cy = ty + g.dp(2f)
        val lines = ArrayList<Pair<String, Int>>()
        lines += WeatherCodes.describe(wx.code) to cfg.accentColor
        if (cfg.showRain && wx.rainInMin == 0) lines += "☂ pada teraz" to 0xFF7AB8FF.toInt()
        else if (cfg.showRain && wx.rainInMin > 0) lines += "☂ deszcz za ${wx.rainInMin} min" to 0xFF7AB8FF.toInt()
        lines += "odczuwalna ${temp(cfg, wx.feelsC)} · ${temp(cfg, wx.tMinC)}/${temp(cfg, wx.tMaxC)}" to cfg.textColor
        lines += "wiatr ${wx.windKmh.roundToInt()} km/h · wilg. ${wx.humidity}%" to g.withAlpha(cfg.textColor, 190)
        if (cfg.showAir && wx.aqi >= 0) lines += "powietrze: ${WeatherRepo.airLabel(wx.aqi)} (AQI ${wx.aqi})" to WeatherRepo.airColor(wx.aqi)
        if (wx.uvMax >= 3) lines += "UV max ${wx.uvMax.roundToInt()}" to 0xFFFFC043.toInt()
        for ((t, col) in lines) {
            if (cy + g.cap(s) > ty + topH + (if (compact) 0f else g.dp(4f))) break
            g.text(g.ellipsize(t, s, dw), dx, cy, s, col)
            cy += g.cap(s) + g.dp(6f)
        }
        if (compact) return Drawn(g.finish(), null, emptyList(), 0)
        // dół: godziny (lewa część) i dni (prawa część)
        val by = ty + topH + g.dp(8f)
        val bh = y + h - by
        g.rect(x, by - g.dp(4f), w, max(1f, g.dp(1f)), g.withAlpha(cfg.accent2Color, 120))
        val hrs = wx.hourly.drop(1).take(if (w > g.dp(260f)) 5 else 4)
        val days = wx.days.drop(1).take(if (w > g.dp(260f)) 4 else 3)
        val n = hrs.size + days.size
        if (n == 0) return Drawn(g.finish(), null, emptyList(), 0)
        val cw = w / n
        val ls = g.dp(10.5f)
        val icon = min(cw * 0.6f, bh - g.cap(ls) * 2 - g.dp(12f))
        val dayNames = arrayOf("", "nd", "pn", "wt", "śr", "cz", "pt", "sb")
        for (i in 0 until n) {
            val cx = x + cw * i + cw / 2
            val label: String
            val code: Int
            val day: Boolean
            val tt: String
            val isDayCol = i >= hrs.size
            if (!isDayCol) {
                val sl = hrs[i]
                label = String.format(Locale.US, "%02d:00", sl.hour); code = sl.code; day = sl.isDay; tt = temp(cfg, sl.tempC)
            } else {
                val d = days[i - hrs.size]
                label = dayNames[d.dayOfWeek]; code = d.code; day = true; tt = "${temp(cfg, d.maxC)}/${temp(cfg, d.minC)}"
            }
            g.text(label, cx, by, ls, if (isDayCol) cfg.accentColor else g.withAlpha(cfg.textColor, 190), Paint.Align.CENTER)
            g.weatherIcon(code, day, cx - icon / 2, by + g.cap(ls) + g.dp(4f), icon)
            g.text(g.ellipsize(tt, ls, cw - g.dp(2f)), cx, by + g.cap(ls) + g.dp(8f) + icon, ls, cfg.textColor, Paint.Align.CENTER)
            if (i == hrs.size && i > 0) g.rect(x + cw * i - 0.5f, by, max(1f, g.dp(1f)), bh, g.withAlpha(cfg.accent2Color, 100))
        }
        return Drawn(g.finish(), null, emptyList(), 0)
    }
}

/** Klatki animacji Mochi (przezroczyste, nakładane przez ViewFlipper na tło widgetu). */
object MochiFrames {

    fun render(ctx: Context, cfg: Config, snap: Snapshot, scene: MochiScene, wPx: Int, hPx: Int, density: Float, hud: Boolean): List<Bitmap> {
        if (wPx < 8 || hPx < 8) return emptyList()
        // Mochi ma ~30 pikseli logicznych wysokości z czapką; dymek nad nim
        val k = max(2, min(hPx / 50, wPx / 44))
        val lw = wPx / k
        val lh = hPx / k
        val st = MochiState.load(ctx)
        MochiArt.fur = st.fur
        val col = MochiArt.colors(cfg)
        val tf = Fonts.smallTypeface(ctx, cfg)
        val now = System.currentTimeMillis()
        // fizyka: gdy Mochi się rusza, jedna klatka zamiast animacji (świeża co ~0,25 s)
        val phys = MochiPhysics.enabled(ctx) && MochiPhysics.active(now)
        val walk = !phys && MochiWalk.walking && MochiWalk.enabled(ctx)
        val range = max(0f, lw / 2f - 14f)
        // fizyka przesuwa Mochi po podłodze; poza tym stoi tam, dokąd ostatnio doszła na spacerze
        val px = if (phys) MochiPhysics.x else if (MochiWalk.enabled(ctx)) MochiWalk.x else 0f
        val cx = ((lw * 0.46f) + px * range).roundToInt()
        val by = lh - 4
        val n = if (phys || walk) 1 else PanelRenderer.FRAMES
        val out = ArrayList<Bitmap>()
        for (t in 0 until n) {
            val low = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            val c = Canvas(low)
            val pose = MochiArt.frame(scene, if (walk) MochiWalk.step % 4 else t, PanelRenderer.FRAMES)
            if (walk) {
                // krok: podskok co drugą klatkę, patrzy, dokąd idzie, rekwizyt chowa
                pose.dy = MochiWalk.step % 2
                pose.look = MochiWalk.dir()
                pose.wag = if (MochiWalk.step % 2 == 0) -1 else 1
                pose.blanket = false
                if (pose.prop != "umbrella") pose.prop = null
                if (pose.eyes == "closed" || pose.eyes == "sleep") pose.eyes = "open"
            }
            var bubble = scene.bubble
            if (phys) MochiPhysics.apply(pose, now)?.let { bubble = it }
            val jump = if (phys) MochiPhysics.y.roundToInt() else 0
            if (scene.fx == "rain" || scene.fx == "snow" || scene.fx == "confetti") MochiArt.drawFx(c, scene.fx, cx, by, t, PanelRenderer.FRAMES, lw, col)
            // miska (dotknięcie = karmienie): pełna, gdy Mochi najedzony
            if (pose.prop?.startsWith("bowl") != true) drawBowl(c, lw - 12, by, st.hunger < 50, col)
            if (phys && MochiPhysics.upside) {
                // do góry nogami: Mochi trzyma się sufitu
                c.save()
                c.scale(1f, -1f, 0f, lh / 2f)
                MochiArt.draw(c, cx, by, t, pose, col)
                c.restore()
            } else {
                MochiArt.draw(c, cx, by - jump, t, pose, col)
            }
            if (!phys && scene.fx != null && scene.fx != "rain" && scene.fx != "snow" && scene.fx != "confetti") MochiArt.drawFx(c, scene.fx, cx, by, t, PanelRenderer.FRAMES, lw, col)
            if (phys && System.currentTimeMillis() < MochiPhysics.dizzyUntil) MochiArt.drawFx(c, "stars", cx, by - jump, (now / 250).toInt(), 4, lw, col)
            val bmp = Bitmap.createBitmap(lw * k, lh * k, Bitmap.Config.ARGB_8888)
            val oc = Canvas(bmp)
            oc.drawBitmap(low, null, RectF(0f, 0f, (lw * k).toFloat(), (lh * k).toFloat()), Paint().apply { isFilterBitmap = false })
            // dymek (pikselowa ramka, tekst w pełnej rozdzielczości)
            val bb = bubble
            if (bb != null) drawBubble(oc, bb, cx, if (phys && MochiPhysics.upside) lh - 2 else by - jump, lw, k, col, tf, density)
            if (hud) drawHud(oc, st, k, col, tf, density, cfg)
            out.add(bmp)
        }
        while (out.size < PanelRenderer.FRAMES) out.add(out[0])   // ta sama bitmapa: launcher dostaje ją raz
        return out
    }

    private fun drawBowl(c: Canvas, x: Int, by: Int, full: Boolean, col: MochiArt.Colors) {
        val p = Paint().apply { isAntiAlias = false }
        fun f(xx: Int, yy: Int, w: Int, h: Int, cc: Int) { p.color = cc; c.drawRect(xx.toFloat(), yy.toFloat(), (xx + w).toFloat(), (yy + h).toFloat(), p) }
        f(x - 1, by - 4, 10, 5, col.out)
        f(x, by - 3, 8, 3, col.acc)
        f(x + 1, by - 1, 6, 1, MochiArt.dim(col.acc, 0.7f))
        if (full) for (i in 0 until 3) f(x + 1 + i * 2, by - 5, 2, 2, 0xFFFFB36B.toInt())
    }

    fun wrap(tp: Paint, text: String, maxW: Float, maxLines: Int): List<String> = TextWrap.wrap(tp, text, maxW, maxLines)

    private fun drawBubble(oc: Canvas, text: String, cx: Int, by: Int, lw: Int, k: Int, col: MochiArt.Colors, tf: Typeface, density: Float) {
        val tp = Paint().apply { isAntiAlias = true; typeface = tf; textSize = max(k * 4f, 11.5f * density) }
        val maxW = ((lw - 6) * k).toFloat()
        // dłuższe wypowiedzi: do 3 wierszy, ile się zmieści nad Mochi
        val lineH = tp.textSize * 1.15f
        val room = ((by - 24) * k - 10 * k).toFloat()
        val maxLines = (room / lineH).toInt().coerceIn(1, 3)
        val lines = wrap(tp, text, maxW, maxLines)
        val s = lines.maxByOrNull { tp.measureText(it) } ?: ""
        val r = Rect()
        tp.getTextBounds("Hg", 0, 2, r)
        val tw = (tp.measureText(s) / k).toInt() + 2
        val th = ((lineH * (lines.size - 1) + tp.textSize * 0.95f) / k).toInt() + 2
        var x = (cx - tw / 2).coerceIn(1, max(1, lw - tw - 2))
        // pod paskiem poziomu (górne ~9 pikseli logicznych)
        var y = max(by - 30 - th, 10)
        if (y + th > by - 22) y = max(1, by - 22 - th)
        val p = Paint().apply { isAntiAlias = false }
        fun f(xx: Int, yy: Int, w: Int, h: Int, cc: Int) { p.color = cc; oc.drawRect((xx * k).toFloat(), (yy * k).toFloat(), ((xx + w) * k).toFloat(), ((yy + h) * k).toFloat(), p) }
        f(x - 1, y - 2, tw + 2, th + 4, col.out); f(x - 2, y - 1, tw + 4, th + 2, col.out)
        f(x, y - 1, tw, th + 2, 0xFFFFFFFF.toInt()); f(x - 1, y, tw + 2, th, 0xFFFFFFFF.toInt())
        // ogonek dymka
        val tx = cx.coerceIn(x + 1, x + tw - 2)
        f(tx, y + th + 1, 2, 1, col.out); f(tx, y + th + 2, 1, 1, col.out)
        f(tx, y + th, 1, 1, 0xFFFFFFFF.toInt())
        val cxText = (x + tw / 2f) * k
        val firstBase = (y + 1f) * k - r.top
        for ((li, line) in lines.withIndex()) {
            val base = firstBase + li * lineH
            // serduszka i nutki na różowo
            var xx = cxText - tp.measureText(line) / 2
            tp.textAlign = Paint.Align.LEFT
            if (line.any { it == '♥' || it == '♪' }) {
                for (ch in line) {
                    tp.color = if (ch == '♥' || ch == '♪') 0xFFFF5FA2.toInt() else col.eye
                    oc.drawText(ch.toString(), xx, base, tp)
                    xx += tp.measureText(ch.toString())
                }
            } else {
                tp.color = col.eye
                oc.drawText(line, xx, base, tp)
            }
        }
    }

    /** Poziom i głód w rogu pokoju. */
    private fun drawHud(oc: Canvas, st: MochiState.St, k: Int, col: MochiArt.Colors, tf: Typeface, density: Float, cfg: Config) {
        val w = oc.width
        val tp = Paint().apply { isAntiAlias = true; typeface = tf; textSize = 10f * density; color = cfg.textColor; textAlign = Paint.Align.RIGHT }
        val r = Rect()
        tp.getTextBounds("Lv", 0, 2, r)
        val x1 = w - 3 * k - (if (cfg.showGear) (14 * density).toInt() + k else 0)
        val y = 2 * k - r.top
        oc.drawText("Lv${st.level}", x1.toFloat(), y.toFloat(), tp)
        // pasek sytości (obok napisu)
        val p = Paint()
        val bw = max(10 * k, (28 * density).toInt())
        val bh = max(k, (4 * density).toInt())
        val bx = x1 - tp.measureText("Lv${st.level}").toInt() - bw - k
        val byy = y + r.top / 2 - bh / 2
        p.color = 0x66000000
        oc.drawRect(bx.toFloat(), byy.toFloat(), (bx + bw).toFloat(), (byy + bh).toFloat(), p)
        val full = (100f - st.hunger) / 100f
        p.color = if (full < 0.3f) 0xFFFF4D5E.toInt() else 0xFFFFB36B.toInt()
        oc.drawRect(bx.toFloat(), byy.toFloat(), bx + bw * full, (byy + bh).toFloat(), p)
    }
}

/** Zawijanie tekstu do wierszy (dymki Mochi, klocki z tekstem). */
object TextWrap {
    /** Wiersze mieszczące się w [maxW]; gdy tekst się nie zmieści, ostatni wiersz kończy się „…”. */
    fun wrap(tp: Paint, text: String, maxW: Float, maxLines: Int): List<String> = wrap({ tp.measureText(it) }, text, maxW, maxLines)

    fun wrap(measure: (String) -> Float, text: String, maxW: Float, maxLines: Int): List<String> {
        val tp = Measurer(measure)
        val tokens = ArrayList<String>()
        for (w in text.split(' ', '\n').filter { it.isNotEmpty() }) {
            var rest = w
            while (rest.length > 1 && tp.measureText(rest) > maxW) {
                var n = rest.length - 1
                while (n > 1 && tp.measureText(rest.substring(0, n)) > maxW) n--
                tokens += rest.substring(0, n)
                rest = rest.substring(n)
            }
            tokens += rest
        }
        val out = ArrayList<String>()
        var cur = ""
        var i = 0
        while (i < tokens.size && out.size < maxLines) {
            val cand = if (cur.isEmpty()) tokens[i] else cur + " " + tokens[i]
            if (cur.isEmpty() || tp.measureText(cand) <= maxW) { cur = cand; i++ }
            else { out += cur; cur = "" }
        }
        if (out.size < maxLines && cur.isNotEmpty()) { out += cur; cur = "" }
        if ((i < tokens.size || cur.isNotEmpty()) && out.isNotEmpty()) {
            var last = out.last()
            while (last.length > 1 && tp.measureText("$last…") > maxW) last = last.dropLast(1)
            out[out.size - 1] = last.trimEnd(' ', ',', '.', '—', '-', ':') + "…"
        }
        return out
    }
}

private class Measurer(val f: (String) -> Float) { fun measureText(s: String) = f(s) }
