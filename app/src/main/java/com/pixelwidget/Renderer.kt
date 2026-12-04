package com.pixelwidget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Rysuje cały widget do jednej bitmapy.
 * Motywy pixel art rysują na małej siatce (1 piksel logiczny = ~2dp) i skalują ją bez wygładzania.
 */
/** Położenie natywnego zegara (TextClock) w pikselach widgetu: wylicza je ten sam układ, który rysuje resztę bitmapy. */
class ClockPlacement(
    val timeSizePx: Float, val timeLeft: Int, val timeTop: Int, val timeFormat: String, val timeColor: Int,
    val dateVisible: Boolean, val dateSizePx: Float, val dateLeft: Int, val dateTop: Int, val dateFormat: String, val dateColor: Int,
) {
    /** Przeliczenie z pikseli bitmapy na piksele widoku (gdy bitmapę zmniejszono, żeby zmieścić się w limicie pamięci). */
    fun scaled(f: Float): ClockPlacement = if (f == 1f) this else ClockPlacement(
        timeSizePx * f, Math.round(timeLeft * f), Math.round(timeTop * f), timeFormat, timeColor,
        dateVisible, dateSizePx * f, Math.round(dateLeft * f), Math.round(dateTop * f), dateFormat, dateColor,
    )
}

class Rendered(val bitmap: Bitmap, val clock: ClockPlacement?)

/** Do testów: jaki opis pogody faktycznie narysowano ostatnio (null = brak miejsca). */
object RenderDebug {
    @JvmStatic var lastDesc: String? = null
    /** prawa krawędź kolumny zegara i lewa krawędź pogody (px bitmapy) */
    @JvmStatic var clockColRight = 0f
    @JvmStatic var weatherLeft = 0f
    /** ile akcesoriów Bluetooth zmieściło się w wierszu pod baterią telefonu */
    @JvmStatic var accShown = 0
}

object Renderer {
    /** Wygodny skrót: bitmapa z zegarem narysowanym w środku (podgląd w ustawieniach, testy). */
    fun render(ctx: Context, cfg: Config, snap: Snapshot, wPx: Int, hPx: Int, density: Float): Bitmap =
        renderFull(ctx, cfg, snap, wPx, hPx, density, false).bitmap

    /**
     * @param nativeClock true = godzina i data NIE są rysowane w bitmapie; zwracamy ich położenie,
     * a widget pokazuje je natywnym TextClock (odświeża je launcher, nawet gdy proces aplikacji nie żyje).
     */
    /**
     * @param reserve miejsce (w pikselach od krawędzi: left, top, right, bottom) zostawione wolne na Mochi i dymek;
     * tło i ramka obejmują cały widget, zegar i pogoda układają się w pozostałej części.
     */
    /** Zegar i pogoda jedno pod drugim tylko wtedy, gdy jest na to wysokość (na płaskim widgecie zegar byłby malutki). */
    fun stackOk(cfg: Config, contentHdp: Float): Boolean = cfg.stack.isNotEmpty() && cfg.showWeather && contentHdp >= 150f

    fun renderFull(ctx: Context, cfg: Config, snap: Snapshot, wPx: Int, hPx: Int, density: Float, nativeClock: Boolean, reserve: RectF? = null): Rendered {
        val spec = Themes.byId(cfg.themeId)
        val scale = if (spec.pixel) max(2, (spec.pixelDp * density).roundToInt()) else 1
        val lw = max(40, wPx / scale)
        val lh = max(24, hPx / scale)
        val bmp = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
        val res = reserve?.let { RectF(it.left / scale, it.top / scale, it.right / scale, it.bottom / scale) }
        val contentHdp = (hPx - (reserve?.top ?: 0f) - (reserve?.bottom ?: 0f)) / density
        val scene = Scene(ctx, cfg, spec, snap, Canvas(bmp), lw.toFloat(), lh.toFloat(), contentHdp, nativeClock, scale, res)
        scene.draw()
        if (scale == 1) return Rendered(bmp, scene.placement)
        // skalowanie "najbliższy sąsiad": ostre piksele
        val out = Bitmap.createBitmap(lw * scale, lh * scale, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        val np = Paint().apply { isFilterBitmap = false; isAntiAlias = false; isDither = false }
        oc.drawBitmap(bmp, null, RectF(0f, 0f, (lw * scale).toFloat(), (lh * scale).toFloat()), np)
        scene.drawOverlay(oc, scale)
        return Rendered(out, scene.placement)
    }
}

private class Scene(
    ctx: Context,
    val cfg: Config,
    val spec: ThemeSpec,
    val snap: Snapshot,
    val c: Canvas,
    val W: Float,
    val H: Float,
    val heightDp: Float,
    val nativeClock: Boolean,
    val scale: Int,
    /** zarezerwowane marginesy (logiczne px) na Mochi; null = zwykły widget zegara */
    val reserve: RectF? = null,
) {
    private val pixel = spec.pixel
    var placement: ClockPlacement? = null
    private val tf: Typeface = Fonts.typeface(ctx, cfg)
    private val tfSmall: Typeface = Fonts.smallTypeface(ctx, cfg)
    private val gridBig = if (pixel && !(cfg.fontId != "custom" && Fonts.effectiveId(cfg) == "pressstart2p")) 0 else Fonts.grid(cfg)
    private val gridSmall = if (pixel && !(cfg.fontId != "custom" && Fonts.effectiveId(cfg) == "pressstart2p")) 0 else Fonts.gridSmall(cfg)
    private val locale = Locale("pl", "PL")

    private val p = Paint().apply {
        isAntiAlias = !pixel
        isFilterBitmap = false
        isDither = false
        typeface = tf
    }
    private val pSmall = Paint().apply {
        isAntiAlias = !pixel
        isFilterBitmap = false
        isDither = false
        typeface = tfSmall
    }
    private val fp = Paint().apply { isAntiAlias = !pixel; style = Paint.Style.FILL }

    /**
     * W motywach pixel napisy rysujemy po przeskalowaniu, w pełnej rozdzielczości: na siatce kilku wierszy
     * cyfry byłyby nieczytelne, a rozmiary nie musiałyby pasować do siatki czcionki.
     * Wyjątek: Press Start 2P ma siatkę 8 px i rysuje się ostro na siatce widgetu.
     */
    private val overlay: Boolean =
        pixel && !(cfg.fontId != "custom" && Fonts.effectiveId(cfg) == "pressstart2p")

    private class Op(val s: String, val x: Float, val base: Float, val size: Float, val color: Int, val align: Paint.Align, val shadow: Boolean, val big: Boolean)
    private val ops = ArrayList<Op>()

    fun drawOverlay(oc: Canvas, scale: Int) {
        if (ops.isEmpty()) return
        val ap = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }
        val k = scale.toFloat()
        for (o in ops) {
            ap.typeface = if (o.big) tf else tfSmall
            ap.textSize = o.size * k
            ap.textAlign = o.align
            if (o.shadow) {
                ap.color = Color.argb(170, 0, 0, 0)
                oc.drawText(o.s, o.x * k + k, o.base * k + k, ap)
            }
            ap.color = o.color
            oc.drawText(o.s, o.x * k, o.base * k, ap)
        }
    }

    /** jednostka rozmiaru: 1 w pixel art, ~1/60 wysokości w motywach gładkich */
    private val u = if (pixel) 1f else max(1f, H / 60f)

    private fun capRatioOf(pp: Paint): Float {
        pp.textSize = 100f
        val r = Rect()
        pp.getTextBounds("0123456789", 0, 10, r)
        val v = -r.top / 100f
        return if (v > 0.2f) v else 0.72f
    }

    init {
        if (overlay) {
            for (pp in arrayOf(p, pSmall)) { pp.isLinearText = true; pp.isSubpixelText = true }
        }
    }

    private val descBig: Float = run {
        p.textSize = 100f
        val r = Rect()
        p.getTextBounds("0123456789", 0, 10, r)
        max(0f, r.bottom / 100f)
    }

    private val capBig: Float = capRatioOf(p)
    private val capSmallRatio: Float = capRatioOf(pSmall)

    /** najmniejszy sensowny rozmiar małego tekstu (px logiczne) */
    /** w Zegarze z Mochi liczymy od części z zegarem (bez pasa Mochi) — inaczej drobne napisy byłyby za duże */
    private val minSmall = if (pixel) 8f else max(6f, (H - (reserve?.top ?: 0f) - (reserve?.bottom ?: 0f)) * 0.09f)

    private val bgOpaque = Color.rgb(Color.red(cfg.bgColor), Color.green(cfg.bgColor), Color.blue(cfg.bgColor))
    private val darkTheme = lum(cfg.bgColor) < 0.5f && cfg.bgAlpha > 25 || (cfg.bgAlpha <= 25 && lum(cfg.textColor) > 0.5f)
    private val outlineCol = if (darkTheme) cfg.accent2Color else cfg.textColor

    private fun lum(col: Int): Float =
        (0.299f * Color.red(col) + 0.587f * Color.green(col) + 0.114f * Color.blue(col)) / 255f

    private fun withAlpha(col: Int, a: Int): Int = Color.argb(a.coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))

    // ---------- tekst ----------

    private fun snapSize(s: Float, big: Boolean = false): Float {
        if (!pixel) return s
        val g = if (big) gridBig else gridSmall
        return if (g > 0 && s >= g) Math.floor((s / g).toDouble()).toFloat() * g else Math.floor(s.toDouble()).toFloat()
    }

    private fun paintOf(big: Boolean) = if (big) p else pSmall

    private fun fit(text: String, maxW: Float, maxSize: Float, minSize: Float, big: Boolean = false): Float {
        val pp = paintOf(big)
        pp.textSize = 100f
        val w100 = pp.measureText(text)
        var s = if (w100 > 0f) min(maxSize, maxW * 100f / w100) else maxSize
        s = snapSize(s, big)
        return max(minSize, s)
    }

    private fun width(text: String, size: Float, big: Boolean = false): Float {
        val pp = paintOf(big)
        pp.textSize = size
        return pp.measureText(text)
    }

    private fun cap(size: Float, big: Boolean = false) = size * (if (big) capBig else capSmallRatio)

    /** Rysuje tekst; y = górna krawędź cyfr/wersalików. Zwraca szerokość. */
    private fun text(str: String, x: Float, top: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT, big: Boolean = false): Float {
        val p = paintOf(big)
        p.textSize = size
        p.textAlign = align
        p.style = Paint.Style.FILL
        val bx = if (pixel) Math.round(x).toFloat() else x
        val by = if (pixel) Math.round(top + cap(size, big)).toFloat() else top + cap(size, big)
        if (overlay) {
            ops.add(Op(str, bx, by, size, color, align, cfg.textShadow, big))
            return p.measureText(str)
        }
        if (cfg.textShadow) {
            if (pixel) {
                p.clearShadowLayer()
                p.color = withAlpha(Color.BLACK, 170)
                c.drawText(str, bx + 1f, by + 1f, p)
            } else {
                p.setShadowLayer(max(2f, size * 0.09f), 0f, size * 0.03f, withAlpha(Color.BLACK, 150))
            }
        } else {
            p.clearShadowLayer()
        }
        p.color = color
        c.drawText(str, bx, by, p)
        p.clearShadowLayer()
        return p.measureText(str)
    }

    private fun ellipsize(str: String, size: Float, maxW: Float, big: Boolean = false): String {
        if (width(str, size, big) <= maxW) return str
        var s = str
        while (s.length > 1 && width("$s…", size, big) > maxW) s = s.substring(0, s.length - 1)
        return if (s.length <= 1) "" else "$s…"
    }

    private fun rect(x: Float, y: Float, w: Float, h: Float, color: Int) {
        fp.style = Paint.Style.FILL
        fp.color = color
        c.drawRect(x, y, x + w, y + h, fp)
    }

    // ---------- panel ----------

    private fun drawPanel() {
        if (cfg.bgAlpha <= 0) return
        val bg = withAlpha(cfg.bgColor, cfg.bgAlpha * 255 / 100)
        if (!pixel) {
            val r = min(W, H) * 0.16f
            fp.style = Paint.Style.FILL
            fp.color = bg
            c.drawRoundRect(RectF(0f, 0f, W, H), r, r, fp)
            fp.style = Paint.Style.STROKE
            fp.strokeWidth = max(1f, H / 90f)
            fp.color = withAlpha(Color.WHITE, 40)
            val h = fp.strokeWidth / 2f
            c.drawRoundRect(RectF(h, h, W - h, H - h), r, r, fp)
            fp.style = Paint.Style.FILL
            return
        }
        val x1 = W
        val y1 = H
        // wypełnienie (schodkowe rogi)
        rect(2f, 1f, x1 - 4f, y1 - 2f, bg)
        rect(1f, 2f, x1 - 2f, y1 - 4f, bg)
        // ramka
        val bc = cfg.accentColor
        rect(2f, 0f, x1 - 4f, 1f, bc)
        rect(2f, y1 - 1f, x1 - 4f, 1f, bc)
        rect(0f, 2f, 1f, y1 - 4f, bc)
        rect(x1 - 1f, 2f, 1f, y1 - 4f, bc)
        rect(1f, 1f, 1f, 1f, bc)
        rect(x1 - 2f, 1f, 1f, 1f, bc)
        rect(1f, y1 - 2f, 1f, 1f, bc)
        rect(x1 - 2f, y1 - 2f, 1f, 1f, bc)
        // wewnętrzna cienka linia dla bogatszych motywów
        if (spec.deco != Deco.NONE && cfg.showDeco && heightDp >= 80f) {
            val ic = withAlpha(cfg.accent2Color, 120)
            rect(3f, 2f, x1 - 6f, 1f, ic)
            rect(3f, y1 - 3f, x1 - 6f, 1f, ic)
            rect(2f, 3f, 1f, y1 - 6f, ic)
            rect(x1 - 3f, 3f, 1f, y1 - 6f, ic)
        }
    }

    private fun drawDeco() {
        val pal = mapOf(
            'a' to cfg.accentColor, 'b' to cfg.accent2Color, 't' to cfg.textColor,
            'k' to bgOpaque, 'y' to 0xFFFFD84D.toInt(), 'w' to 0xFFFFFFFF.toInt(),
            'r' to 0xFFFF3B5C.toInt(), 'u' to 0xFF59BDF0.toInt(),
        )
        val list: List<Sprite> = when (spec.deco) {
            Deco.HEARTS_BATS -> listOf(Sprites.HEART, Sprites.BAT, Sprites.STAR)
            Deco.CLOUDS_STARS -> listOf(Sprites.STAR, Sprites.CLOUD, Sprites.HEART)
            Deco.SKULLS_BATS -> listOf(Sprites.SKULL, Sprites.BAT, Sprites.CROSS)
            Deco.STARS -> listOf(Sprites.STAR, Sprites.STAR, Sprites.STAR)
            Deco.FLOWERS -> listOf(Sprites.FLOWER, Sprites.FLOWER, Sprites.FLOWER)
            Deco.PIXELS -> listOf(Sprites.PIXEL_X, Sprites.PIXEL_X, Sprites.PIXEL_X)
            Deco.NONE -> return
        }
        val tl = list[0]
        val bl = list[1]
        val br = list[2]
        val rs = reserve
        if (rs == null || rs.left <= 0f) Sprites.draw(c, tl, 1, 1, pal, fp)
        if (rs == null || rs.left <= 0f && rs.bottom <= 0f) Sprites.draw(c, bl, 1, (H - 1f - bl.h).toInt(), pal, fp)
        if (rs == null || rs.right <= 0f && rs.bottom <= 0f) Sprites.draw(c, br, (W - 1f - br.w).toInt(), (H - 1f - br.h).toInt(), pal, fp)
        if (!cfg.showGear && (rs == null || rs.right <= 0f)) {
            val tr = list[2]
            Sprites.draw(c, tr, (W - 1f - tr.w).toInt(), 1, pal, fp)
        }
    }

    private fun drawGear() {
        val col = withAlpha(cfg.textColor, 150)
        if (pixel) {
            Sprites.draw(c, Sprites.GEAR, (W - 8f).toInt(), 0, mapOf('a' to col), fp)
        } else {
            val r = H * 0.045f
            val cx = W - H * 0.09f - r
            val cy = H * 0.09f + r
            fp.style = Paint.Style.STROKE
            fp.strokeWidth = max(1.5f, r * 0.45f)
            fp.color = col
            c.drawCircle(cx, cy, r * 0.7f, fp)
            fp.strokeWidth = max(1.5f, r * 0.5f)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val cs = Math.cos(a).toFloat()
                val sn = Math.sin(a).toFloat()
                c.drawLine(cx + cs * r * 1.0f, cy + sn * r * 1.0f, cx + cs * r * 1.4f, cy + sn * r * 1.4f, fp)
            }
            fp.style = Paint.Style.FILL
        }
    }

    // ---------- dane do wyświetlenia ----------

    private fun fmtTime(ms: Long): String {
        val f = if (cfg.use24h) "HH:mm" else "h:mm a"
        return SimpleDateFormat(f, locale).format(Date(ms))
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val ca = Calendar.getInstance().apply { timeInMillis = a }
        val cb = Calendar.getInstance().apply { timeInMillis = b }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
    }

    private fun temp(v: Double): String {
        val t = if (cfg.fahrenheit) v * 9.0 / 5.0 + 32.0 else v
        return "${t.roundToInt()}°"
    }

    private fun minutesText(min: Int): String {
        val h = min / 60
        val m = min % 60
        return if (cfg.use24h) String.format(Locale.US, "%d:%02d", h, m)
        else String.format(Locale.US, "%d:%02d", if (h % 12 == 0) 12 else h % 12, m)
    }

    private fun moonPhase(ms: Long): Double {
        val ref = 947182440000.0 // 2000-01-06 18:14 UTC
        val days = (ms - ref) / 86400000.0
        var ph = (days / 29.530588853) % 1.0
        if (ph < 0) ph += 1.0
        return ph
    }

    private fun mood(): Mood {
        val cal = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        if (snap.battery in 0..15 && !snap.charging) return Mood.SAD
        if (hour >= 23 || hour < 6) return Mood.SLEEPY
        val w = snap.weather
        if (snap.charging) return Mood.HAPPY
        if (w != null && WeatherCodes.kind(w.code) == WeatherCodes.Kind.CLEAR && w.isDay) return Mood.HAPPY
        return Mood.NORMAL
    }

    // ---------- główne rysowanie ----------

    fun draw() {
        drawPanel()
        val compact = heightDp < 80f
        val deco = pixel && cfg.showDeco && spec.deco != Deco.NONE && !compact && cfg.bgAlpha > 0
        if (deco) drawDeco()
        if (cfg.showGear) drawGear()

        val padX = if (deco) 10f else if (pixel) 5f else max(6f, H * 0.09f)
        val padY = if (deco) 6f else if (pixel) 4f else max(4f, H * 0.08f)
        val rs = reserve
        val x0 = padX + (rs?.left ?: 0f)
        val x1 = W - padX - (rs?.right ?: 0f)
        val y0 = padY + (rs?.top ?: 0f)
        val y1 = H - padY - (rs?.bottom ?: 0f)
        val gap = if (pixel) 3f else H * 0.05f

        val weather = snap.weather
        val wantMascot = rs == null && cfg.showMascot && pixel && spec.mascot != Mascot.NONE && !compact
        val hasRight = cfg.showWeather || cfg.showSun && !compact || wantMascot
        // kolumna pogody: zwykle 42% szerokości, ale poszerzona tak, żeby opis („Pochmurno”) zmieścił się w całości
        val cw = x1 - x0
        var wFrac = 0.42f
        if (hasRight && cfg.showWeather && !compact) {
            val need = descNeed(weather, y1 - y0) + (if (cfg.clockRight) gap else 0f) + 1f
            wFrac = (need / cw).coerceIn(0.42f, 0.56f)
        }
        // „Rozmiar zegara”: większy zegar dostaje szerszą kolumnę kosztem pogody, mniejszy oddaje miejsce
        if (hasRight) wFrac = (wFrac - (cfg.clockScale / 100f - 1f) * 0.6f).coerceIn(0.26f, 0.62f)
        // zegar i pogoda jedno pod drugim
        if (hasRight && !compact && Renderer.stackOk(cfg, heightDp)) {
            val ah = y1 - y0
            val clockH = ah * (0.56f + (cfg.clockScale / 100f - 1f) * 0.5f).coerceIn(0.38f, 0.72f)
            val wxH = ah - clockH - gap
            if (cfg.stack == "above") {
                drawWeatherRow(x0, y0, cw, wxH, weather)
                drawLeft(x0, y0 + wxH + gap, cw, clockH, compact)
            } else {
                drawLeft(x0, y0, cw, clockH, compact)
                drawWeatherRow(x0, y0 + clockH + gap, cw, wxH, weather)
            }
            return
        }
        if (hasRight && cfg.clockRight) {
            // zegar po prawej, pogoda po lewej
            val splitX = x0 + cw * wFrac
            drawRight(x0, y0, splitX - x0 - gap, y1 - y0, compact, wantMascot, weather)
            drawLeft(splitX, y0, x1 - splitX, y1 - y0, compact)
            return
        }
        val splitX = if (hasRight) x0 + cw * (1f - wFrac) else x1
        val leftW = splitX - x0 - (if (hasRight) gap else 0f)
        val rightX = splitX
        val rightW = x1 - rightX

        drawLeft(x0, y0, leftW, y1 - y0, compact)
        if (hasRight) drawRight(rightX, y0, rightW, y1 - y0, compact, wantMascot, weather)
    }

    // ---------- lewa kolumna: zegar, data, informacje ----------

    private class Chip(val icon: Int, val text: String, val color: Int)

    private fun drawLeft(x: Float, y: Float, w: Float, h: Float, compact: Boolean) {
        val timeStr: String
        var suffix = ""
        run {
            val cal = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
            val hh = cal.get(Calendar.HOUR_OF_DAY)
            val mm = cal.get(Calendar.MINUTE)
            if (cfg.use24h) {
                timeStr = String.format(Locale.US, "%02d:%02d", hh, mm)
            } else {
                timeStr = String.format(Locale.US, "%d:%02d", if (hh % 12 == 0) 12 else hh % 12, mm)
                suffix = if (hh < 12) "AM" else "PM"
            }
        }
        if (nativeClock) suffix = ""
        val dateFormats = if (cfg.dateFull) listOf("EEEE, d MMMM", "EEE, d MMM", "d MMM") else listOf("EEE, d MMM", "d MMM")
        val dateTexts = dateFormats.map { SimpleDateFormat(it, locale).format(Date(snap.nowMs)) }
        /** teksty do mierzenia szerokości: przy natywnym zegarze bierzemy najszerszą datę w roku (data zmienia się bez nas) */
        val dateMeasure = if (!nativeClock) dateTexts else dateFormats.map { fmt ->
            val sdf = SimpleDateFormat(fmt, locale)
            var best = ""
            var bw = -1f
            val cal = Calendar.getInstance().apply { set(2026, 0, 1, 12, 0, 0) }
            for (i in 0 until 365 step 3) {
                val t = sdf.format(cal.time)
                val tw = width(t, 20f)
                if (tw > bw) { bw = tw; best = t }
                cal.add(Calendar.DAY_OF_YEAR, 3)
            }
            best
        }
        var dateStr = if (!cfg.showDate) "" else dateTexts[0]
        var dateFmtIdx = 0

        // chipy: bateria / budzik / wydarzenie
        val chips = ArrayList<Chip>()
        if (!compact) {
            if (cfg.showBattery && snap.battery >= 0) {
                val col = when {
                    snap.charging -> cfg.accent2Color
                    snap.battery <= 15 -> 0xFFFF4D5E.toInt()
                    snap.battery <= 30 -> 0xFFFFC043.toInt()
                    else -> cfg.accentColor
                }
                chips.add(Chip(0, "${snap.battery}%" + (if (snap.charging) "+" else ""), col))
            }
            if (cfg.showAlarm && snap.alarmAt > 0) {
                val t = if (sameDay(snap.alarmAt, snap.nowMs)) fmtTime(snap.alarmAt)
                else SimpleDateFormat("EEE", locale).format(Date(snap.alarmAt)) + " " + fmtTime(snap.alarmAt)
                chips.add(Chip(1, t, cfg.textColor))
            }
            if (cfg.showEvent && snap.eventTitle != null && snap.eventAt > 0) {
                val t = fmtTime(snap.eventAt) + " " + snap.eventTitle
                chips.add(Chip(2, t, cfg.textColor))
            }
        }

        val scaleF = cfg.clockScale / 100f
        // powyżej 100% godzina może zająć więcej wysokości (i dostaje szerszą kolumnę), poniżej — jest po prostu mniejsza
        val maxTimeH = min(h * 0.8f, (if (chips.isEmpty()) h * 0.62f else h * 0.50f) * max(1f, scaleF))
        // natywna godzina zmienia się sama: mierzymy najszerszą możliwą (cyfry bywają różnej szerokości, np. Jersey 10)
        val measureTime = if (nativeClock) {
            val wd = (0..9).maxByOrNull { width(it.toString(), 20f, true) } ?: 0
            "$wd$wd:$wd$wd"
        } else timeStr
        var tSize = fit(measureTime, w * (if (suffix.isNotEmpty()) 0.82f else 1f), maxTimeH / capBig, 6f, true)
        if (scaleF < 1f) tSize = max(6f, snapSize(tSize * scaleF, true))

        val dMax = if (pixel) 12f else H * 0.2f
        /** wybiera najdłuższy zapis daty, który mieści się w kolumnie; zwraca jego rozmiar */
        fun dSizeFor(t: Float): Float {
            if (!cfg.showDate) return minSmall
            val pref = max(minSmall, min(t * 0.38f, dMax))
            for ((i, cand) in dateMeasure.withIndex()) {
                val sz = fit(cand, w, pref, minSmall)
                if (width(cand, sz) <= w + 0.5f) { dateStr = dateTexts[i]; dateFmtIdx = i; return sz }
            }
            dateStr = dateTexts.last()
            dateFmtIdx = dateTexts.size - 1
            return minSmall
        }

        // ikona baterii jest szersza niż kwadrat (obrys + czubek): liczymy ją w całości, żeby chipy nie ginęły
        fun iconWOf(cs: Float) = if (pixel) 7f else cs * 1.1f + u
        /** szerokość wszystkich chipów przy danym rozmiarze (wydarzenie liczone najwyżej jako połowa szerokości) */
        fun chipsNeed(cs: Float): Float {
            var sum = 0f
            for (chip in chips) {
                val tw = width(chip.text, cs)
                sum += iconWOf(cs) + 2f * u + (if (chip.icon == 2) min(tw, w * 0.5f) else tw)
            }
            return sum + 5f * u * (chips.size - 1)
        }
        fun chipSizeFor(d: Float): Float {
            var cs = max(minSmall, d * 0.92f)
            var guard2 = 0
            while (chips.isNotEmpty() && chipsNeed(cs) > w && cs > minSmall && guard2 < 20) {
                cs = max(minSmall, snapSize(cs - 1f))
                guard2++
            }
            // nadal za szeroko: budzik bez dnia tygodnia („05:30” zamiast „śr. 05:…”)
            if (chips.isNotEmpty() && chipsNeed(cs) > w) {
                val i = chips.indexOfFirst { it.icon == 1 }
                if (i >= 0 && snap.alarmAt > 0) chips[i] = Chip(1, fmtTime(snap.alarmAt), chips[i].color)
            }
            return cs
        }

        var dSize = dSizeFor(tSize)
        var cSize = chipSizeFor(dSize)

        // akcesoria Bluetooth: osobny wiersz pod baterią telefonu (słuchawki, zegarek…)
        val acc = if (!compact && cfg.showBtBattery) snap.bt.take(4) else emptyList()
        var accRow = false

        fun totalH(t: Float, d: Float, cs: Float): Float {
            var s = cap(t, true) + descBig * t
            if (dateStr.isNotEmpty()) s += gapSmall() + t * 0.06f + cap(d) + d * 0.28f
            if (chips.isNotEmpty()) s += gapSmall() + max(cap(cs), if (pixel) 7f else cs) + 1f
            if (accRow) s += gapSmall() + max(cap(cs), if (pixel) 7f else cs) + 1f
            return s
        }

        val tStart = tSize
        fun fitAll() {
            tSize = tStart
            dSize = dSizeFor(tSize)
            cSize = chipSizeFor(dSize)
            var guard = 0
            while (totalH(tSize, dSize, cSize) > h && guard < 10 && tSize > 6f) {
                tSize = snapSize(tSize * 0.9f, true)
                dSize = dSizeFor(tSize)
                cSize = chipSizeFor(dSize)
                guard++
            }
        }
        fitAll()
        if (acc.isNotEmpty()) {
            // wiersz akcesoriów nie może zbytnio zmniejszyć godziny (najważniejsza na widgecie)
            val tNo = tSize
            accRow = true
            fitAll()
            if (tSize < tNo * 0.66f) { accRow = false; fitAll() }
        }

        val free = max(0f, h - totalH(tSize, dSize, cSize))
        var cy = y + when (cfg.clockAlign) { "top" -> 0f; "bottom" -> free; else -> free / 2f }
        val k = scale.toFloat()
        var timePl: IntArray? = null
        var datePl: IntArray? = null
        RenderDebug.clockColRight = (x + w) * k
        if (nativeClock) {
            p.textSize = tSize * k
            val asc = p.ascent()
            timePl = intArrayOf(Math.round(x * k), Math.round(cy * k + asc + capBig * tSize * k))
        } else {
            val tw = text(timeStr, x, cy, tSize, cfg.textColor, big = true)
            if (suffix.isNotEmpty()) {
                val ss = max(minSmall, snapSize(tSize * 0.3f))
                text(suffix, x + tw + 2f * u, cy, ss, cfg.accentColor)
            }
        }
        cy += cap(tSize, true) + descBig * tSize
        if (dateStr.isNotEmpty()) {
            // odstęp rośnie z wielkością godziny, żeby data nie dotykała cyfr
            cy += gapSmall() + tSize * 0.06f
            if (nativeClock) {
                pSmall.textSize = dSize * k
                val asc = pSmall.ascent()
                datePl = intArrayOf(Math.round(x * k), Math.round(cy * k + asc + capSmallRatio * dSize * k))
            } else {
                text(ellipsize(dateStr, dSize, w), x, cy, dSize, cfg.accentColor)
            }
            cy += cap(dSize) + dSize * 0.28f
        }
        if (nativeClock && timePl != null) {
            placement = ClockPlacement(
                timeSizePx = tSize * k, timeLeft = timePl[0], timeTop = timePl[1],
                timeFormat = if (cfg.use24h) "HH:mm" else "h:mm", timeColor = cfg.textColor,
                dateVisible = datePl != null, dateSizePx = dSize * k,
                dateLeft = datePl?.get(0) ?: 0, dateTop = datePl?.get(1) ?: 0,
                dateFormat = dateFormats[dateFmtIdx], dateColor = cfg.accentColor,
            )
        }
        if (chips.isNotEmpty()) {
            cy += gapSmall()
            var cx = x
            val rowH = max(cap(cSize), if (pixel) 7f else cSize)
            for (chip in chips) {
                val iconW = iconWOf(cSize)
                val avail = x + w - cx - iconW - 2f * u
                if (avail < cSize * 2f) break
                val label = ellipsize(chip.text, cSize, avail)
                if (label.isEmpty()) break
                val lw = width(label, cSize)
                drawChipIcon(chip.icon, cx, cy, rowH, chip.color, cSize)
                text(label, cx + iconW + 2f * u, cy + (rowH - cap(cSize)) / 2f, cSize, chip.color)
                cx += iconW + 2f * u + lw + 5f * u
            }
            RenderDebug.accShown = 0
            // brak miejsca na osobny wiersz: akcesoria na końcu wiersza z baterią (jeśli zmieszczą się bez nazw)
            if (!accRow && acc.isNotEmpty()) drawAccessories(acc, cx + 2f * u, cy, x + w - cx - 2f * u, cSize)
            cy += rowH + 1f
        } else RenderDebug.accShown = 0
        if (accRow) {
            cy += gapSmall()
            drawAccessories(acc, x, cy, w, cSize)
        }
    }

    /** Krótka nazwa akcesorium: całość, jeśli krótka; inaczej pierwsze słowo albo obcięcie. */
    private fun shortName(n: String, max: Int): String {
        val t = n.trim()
        if (t.length <= max) return t
        val first = t.split(' ', '-', '_').firstOrNull { it.isNotBlank() } ?: t
        return if (first.length <= max) first else first.take(max - 1) + "…"
    }

    private fun levelColor(lvl: Int): Int = when {
        lvl < 0 -> withAlpha(cfg.textColor, 140)
        lvl <= 15 -> 0xFFFF4D5E.toInt()
        lvl <= 30 -> 0xFFFFC043.toInt()
        else -> cfg.textColor
    }

    /** Wiersz akcesoriów: ikona rodzaju urządzenia, (nazwa, jeśli się mieści) i procent. */
    private fun drawAccessories(acc: List<BtBattery.Dev>, x: Float, y: Float, w: Float, cs: Float) {
        val iconW = if (pixel) 7f else cs * 1.05f
        val rowH = max(cap(cs), if (pixel) 7f else cs)
        val sp = if (pixel) 2f else cs * 0.3f
        val pcts = acc.map { if (it.level >= 0) "${it.level}%" else "—" }
        fun need(names: List<String>, n: Int): Float {
            var s = 0f
            for (i in 0 until n) s += iconW + 2f * u + (if (names[i].isEmpty()) 0f else width(names[i], cs) + sp) + width(pcts[i], cs)
            return s + 6f * u * (n - 1)
        }
        val none = acc.map { "" }
        if (need(none, 1) > w) { RenderDebug.accShown = 0; return }
        val variants = listOf(acc.map { shortName(it.name, 14) }, acc.map { shortName(it.name, 8) }, none)
        var names = variants.firstOrNull { need(it, acc.size) <= w } ?: none
        var n = acc.size
        while (n > 1 && need(names, n) > w) n--
        if (need(names, n) > w) names = none
        RenderDebug.accShown = n
        var ax = x
        val ty = y + (rowH - cap(cs)) / 2f
        val dim = withAlpha(cfg.textColor, 175)
        for (i in 0 until n) {
            val d = acc[i]
            drawDevIcon(d.kind, ax, y, rowH, cs, withAlpha(cfg.textColor, 225))
            ax += iconW + 2f * u
            if (names[i].isNotEmpty()) ax += text(names[i], ax, ty, cs, dim) + sp
            ax += text(pcts[i], ax, ty, cs, levelColor(d.level)) + 6f * u
        }
    }

    /** Ikona akcesorium: pixel art w motywach pixel, gładkie ikony liniowe w pozostałych. */
    private fun drawDevIcon(kind: String, x: Float, y: Float, rowH: Float, size: Float, color: Int) {
        if (pixel) {
            val pal = mapOf('a' to cfg.accentColor, 't' to color, 'k' to bgOpaque)
            val s = when (kind) {
                "headphones" -> Sprites.HEADPHONES; "watch" -> Sprites.WATCH; "mouse" -> Sprites.MOUSE
                "computer" -> Sprites.LAPTOP; else -> Sprites.BLUETOOTH
            }
            Sprites.draw(c, s, x.toInt(), (y + (rowH - 7f) / 2f).toInt(), pal, fp)
            return
        }
        val s = size
        val cx = x + s * 0.52f
        val cy = y + rowH / 2f
        fp.color = color
        fp.strokeWidth = max(1.2f, s * 0.1f)
        fp.strokeCap = Paint.Cap.ROUND
        fp.style = Paint.Style.STROKE
        when (kind) {
            "headphones" -> {
                val r = s * 0.4f
                c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 180f, 180f, false, fp)
                fp.style = Paint.Style.FILL
                c.drawRoundRect(RectF(cx - r - s * 0.06f, cy - s * 0.02f, cx - r + s * 0.2f, cy + r * 0.95f), s * 0.07f, s * 0.07f, fp)
                c.drawRoundRect(RectF(cx + r - s * 0.2f, cy - s * 0.02f, cx + r + s * 0.06f, cy + r * 0.95f), s * 0.07f, s * 0.07f, fp)
            }
            "watch" -> {
                val bw = s * 0.5f; val bh = s * 0.5f
                fp.style = Paint.Style.FILL
                c.drawRect(cx - bw * 0.32f, cy - s * 0.48f, cx + bw * 0.32f, cy - bh / 2f, fp)
                c.drawRect(cx - bw * 0.32f, cy + bh / 2f, cx + bw * 0.32f, cy + s * 0.48f, fp)
                fp.style = Paint.Style.STROKE
                c.drawRoundRect(RectF(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f), s * 0.12f, s * 0.12f, fp)
                fp.strokeWidth = max(1f, s * 0.07f)
                c.drawLine(cx, cy, cx, cy - bh * 0.24f, fp)
                c.drawLine(cx, cy, cx + bw * 0.18f, cy, fp)
            }
            "mouse" -> {
                c.drawRoundRect(RectF(cx - s * 0.24f, cy - s * 0.4f, cx + s * 0.24f, cy + s * 0.4f), s * 0.24f, s * 0.24f, fp)
                c.drawLine(cx, cy - s * 0.4f, cx, cy - s * 0.12f, fp)
            }
            "computer" -> {
                c.drawRoundRect(RectF(cx - s * 0.36f, cy - s * 0.34f, cx + s * 0.36f, cy + s * 0.14f), s * 0.05f, s * 0.05f, fp)
                c.drawLine(cx - s * 0.5f, cy + s * 0.32f, cx + s * 0.5f, cy + s * 0.32f, fp)
            }
            else -> { // runa Bluetooth
                val h2 = s * 0.42f; val q = s * 0.22f
                val path = Path().apply {
                    moveTo(cx - q, cy - h2 * 0.5f); lineTo(cx + q, cy + h2 * 0.5f); lineTo(cx, cy + h2)
                    lineTo(cx, cy - h2); lineTo(cx + q, cy - h2 * 0.5f); lineTo(cx - q, cy + h2 * 0.5f)
                }
                fp.strokeJoin = Paint.Join.ROUND
                c.drawPath(path, fp)
            }
        }
        fp.style = Paint.Style.FILL
        fp.strokeCap = Paint.Cap.BUTT
    }

    private fun gapSmall(): Float = if (pixel) 2f else H * 0.04f

    private fun drawChipIcon(kind: Int, x: Float, y: Float, rowH: Float, color: Int, size: Float) {
        val pal = mapOf('a' to cfg.accentColor, 't' to cfg.textColor, 'k' to bgOpaque)
        when (kind) {
            0 -> { // bateria
                val bw = if (pixel) 7f else size * 1.1f
                val bh = if (pixel) 5f else size * 0.62f
                val by = y + (rowH - bh) / 2f
                val ic = cfg.textColor
                // obrys
                rect(x, by, bw, bh, ic)
                rect(x + u, by + u, bw - 2 * u, bh - 2 * u, bgOpaque.takeIf { cfg.bgAlpha > 40 } ?: withAlpha(Color.BLACK, 140))
                // wypełnienie
                val lvl = if (snap.battery < 0) 0 else snap.battery
                val inner = (bw - 2 * u) * lvl / 100f
                rect(x + u, by + u, max(if (lvl > 0) u else 0f, inner), bh - 2 * u, color)
                // czubek
                rect(x + bw, by + bh * 0.3f, u, max(u, bh * 0.4f), ic)
            }
            1 -> { // budzik
                if (pixel) Sprites.draw(c, Sprites.ALARM, x.toInt(), (y + (rowH - 7f) / 2f).toInt(), pal, fp)
                else {
                    val r = size * 0.42f
                    val cx = x + size * 0.5f
                    val cy = y + rowH / 2f
                    fp.style = Paint.Style.STROKE
                    fp.strokeWidth = max(1.2f, size * 0.1f)
                    fp.color = color
                    c.drawCircle(cx, cy, r, fp)
                    c.drawLine(cx, cy, cx, cy - r * 0.6f, fp)
                    c.drawLine(cx, cy, cx + r * 0.45f, cy, fp)
                    fp.style = Paint.Style.FILL
                }
            }
            else -> { // kalendarz
                if (pixel) Sprites.draw(c, Sprites.CALENDAR, x.toInt(), (y + (rowH - 7f) / 2f).toInt(), pal, fp)
                else {
                    val top = y + (rowH - size * 0.85f) / 2f
                    fp.style = Paint.Style.STROKE
                    fp.strokeWidth = max(1.2f, size * 0.1f)
                    fp.color = color
                    c.drawRoundRect(RectF(x + 1f, top, x + size, top + size * 0.85f), size * 0.12f, size * 0.12f, fp)
                    c.drawLine(x + 1f, top + size * 0.28f, x + size, top + size * 0.28f, fp)
                    fp.style = Paint.Style.FILL
                }
            }
        }
    }

    // ---------- prawa kolumna: pogoda, prognoza, słońce/księżyc, maskotka ----------

    private fun drawRight(x: Float, y: Float, w: Float, h: Float, compact: Boolean, wantMascot: Boolean, weather: Weather?) {
        RenderDebug.weatherLeft = x * scale
        val outline: Int? = if (pixel) 0xFF2A2140.toInt() else null
        var cy = y
        var descBottom = y

        // wiersz 1: ikona + temperatura
        if (cfg.showWeather) {
            val iconS = if (pixel) min(w * 0.40f, h * (if (compact) 0.8f else 0.36f)).coerceAtLeast(10f) else min(w * 0.40f, h * (if (compact) 0.75f else 0.34f))
            val iS = if (pixel) Math.floor(iconS.toDouble()).toFloat() else iconS
            val kind = if (weather != null) WeatherCodes.kind(weather.code) else WeatherCodes.Kind.CLOUD
            val day = weather?.isDay ?: true
            if (weather != null && WeatherFx.claim(weather.code, day, x, cy, iS, pixel, scale, outline)) Unit
            else if (pixel) WeatherIcons.draw(c, fp, kind, day, x, cy, iS, outline)
            else WeatherArt.draw(c, weather?.code ?: 3, day, x, cy, iS)
            val tStr = if (weather != null) temp(weather.tempC) else "--°"
            val tx = x + iS + 3f * u
            val tSize = fit(tStr, x + w - tx, iS / capBig * 0.86f, 6f, true)
            text(tStr, tx, cy + (iS - cap(tSize, true)) / 2f, tSize, cfg.textColor, big = true)
            cy += max(iS, cap(tSize, true) + descBig * tSize + (iS - cap(tSize, true)) / 2f) + gapSmall()
            descBottom = cy

            if (!compact) {
                val rain = if (weather != null && cfg.showRain) weather.rainInMin else -1
                // opis mieści się w całości: najpierw mniejsza czcionka, potem krótsze warianty, na końcu wielokropek
                // czcionki na siatce (np. Press Start 2P) nie mogą być mniejsze niż ich siatka: wtedy krótszy opis
                val minDesc = minDescSize()
                val variants = descVariants(weather)
                val maxD = if (pixel) 10f else H * 0.13f
                var shown = variants.last()
                var dSize = minDesc
                for (v in variants) {
                    val sz = fit(v, w, maxD, minDesc)
                    // ten sam warunek co przy rysowaniu: wariant, który się mieści, nigdy nie dostanie wielokropka
                    if (width(v, sz) <= w) { shown = v; dSize = sz; break }
                }
                RenderDebug.lastDesc = null
                if (cy + cap(dSize) + dSize * 0.25f <= y + h) {
                    val drawn = ellipsize(shown, dSize, w + 1f)
                    RenderDebug.lastDesc = drawn
                    text(drawn, x, cy, dSize, if (rain >= 0) 0xFF7AB8FF.toInt() else cfg.accentColor)
                    cy += cap(dSize) + dSize * 0.25f + gapSmall()
                    descBottom = cy
                }
            }
        }
        if (compact) return

        // dolny blok liczony od dołu
        var bottom = y + h
        val sunH = if (pixel) max(7f, cap(minSmall)) else H * 0.13f
        val fcH = if (pixel) 19f else H * 0.36f

        val showFc = cfg.showWeather && cfg.showForecast && weather != null && weather.slots.isNotEmpty() && (bottom - fcH >= descBottom - 0.5f)
        val mSize = 11f
        // czy da się zmieścić maskotkę obok prognozy
        val mascotBeside = wantMascot && showFc && (w - mSize - 3f) >= 45f

        var fcWidth = w
        if (mascotBeside) fcWidth = w - mSize - 3f

        if (showFc) {
            val top = bottom - fcH
            drawForecast(weather!!, x, top, fcWidth, fcH)
            bottom = top - gapSmall()
        }
        val showSunRow = cfg.showSun && (bottom - sunH >= descBottom - 0.5f)
        var sunRowW = 0f
        var sunTop = 0f
        if (showSunRow) {
            sunTop = bottom - sunH
            val sunMaxW = if (wantMascot && !showFc) w - 11f - 3f else w
            sunRowW = drawSunRow(weather, x, sunTop, sunMaxW, sunH)
        }

        if (wantMascot) {
            val art = Sprites.mascotArt(spec.mascot)
            if (art != null) {
                val mw = art.body.w
                val mh = art.body.h
                val anchorBottom = y + h
                var place = false
                var mx = 0f
                var my = 0f
                if (mascotBeside) {
                    mx = x + w - mw
                    my = anchorBottom - mh
                    place = true
                } else if (!showFc) {
                    val bandTop = anchorBottom - mh
                    val rowW = if (showSunRow && sunTop + sunH > bandTop) sunRowW else 0f
                    if (w - rowW >= mw + 3f && bandTop >= descBottom - 0.5f) {
                        mx = x + w - mw
                        my = anchorBottom - mh
                        place = true
                    } else if (!showSunRow && bandTop >= descBottom - 0.5f) {
                        mx = x + w - mw
                        my = anchorBottom - mh
                        place = true
                    }
                }
                if (place) drawMascot(art, mx.toInt(), my.toInt(), spec.mascot)
            }
        }
    }

    /** Pogoda w poziomym pasie (zegar nad albo pod nią): teraz z lewej, prognoza godzinowa z prawej. */
    private fun drawWeatherRow(x: Float, y: Float, w: Float, h: Float, weather: Weather?) {
        val fcOk = cfg.showForecast && weather != null && weather.slots.isNotEmpty()
        val gap = if (pixel) 3f else H * 0.05f
        val leftW = if (fcOk) w * 0.46f else w
        val sf = cfg.showForecast
        val ss = cfg.showSun
        cfg.showForecast = false
        if (fcOk) cfg.showSun = false
        try {
            drawRight(x, y, leftW, h, false, false, weather)
        } finally {
            cfg.showForecast = sf
            cfg.showSun = ss
        }
        if (fcOk) {
            val fh = min(h, if (pixel) 19f else H * 0.36f)
            drawForecast(weather!!, x + leftW + gap, y + (h - fh) / 2f, w - leftW - gap, fh)
        }
    }

    private fun minDescSize(): Float = if (pixel && Fonts.gridSmall(cfg) > 0) minSmall else if (pixel) max(5.5f, minSmall * 0.7f) else minSmall * 0.8f

    /** Warianty opisu pogody od najdłuższego do najkrótszego. */
    private fun descVariants(weather: Weather?): List<String> {
        val rain = if (weather != null && cfg.showRain) weather.rainInMin else -1
        return when {
            weather == null -> listOf("Pobieranie…")
            rain == 0 -> listOf("Pada teraz", "Pada")
            rain in 1..180 -> listOf("Deszcz za $rain min", "Deszcz: $rain min", "☂ $rain min")
            else -> listOf(WeatherCodes.describe(weather.code), WeatherCodes.short(weather.code), WeatherCodes.tiny(weather.code)).distinct()
        }
    }

    /** Szerokość potrzebna na najkrótszy wariant opisu w wygodnym rozmiarze (żeby niczego nie ucinać). */
    private fun descNeed(weather: Weather?, h: Float): Float {
        // kolumna poszerza się pod krótką nazwę („Pochmurno”); najkrótsza („Chmury”) to ostateczność
        val vs = descVariants(weather)
        val v = vs.getOrElse(1) { vs[0] }
        val size = if (pixel) max(minDescSize(), min(10f, h * 0.2f)) else max(minDescSize(), min(H * 0.13f, minSmall * 1.1f))
        return width(v, snapSize(size))
    }

    private fun drawMascot(art: MascotArt, x: Int, y: Int, kind: Mascot) {
        val body = when (kind) {
            Mascot.CAT -> 0xFFFFF3E6.toInt()
            Mascot.BAT -> cfg.accent2Color
            else -> 0xFFFFFFFF.toInt()
        }
        val pal = mapOf('w' to body, 'b' to body)
        Sprites.draw(c, art.body, x, y, pal, fp, outlineCol)
        val dark = 0xFF2B1B3A.toInt()
        val m = mood()
        Sprites.drawFace(c, art, x, y, m, dark, cfg.accentColor, 0xFF59BDF0.toInt(), fp)
        if (m == Mood.SLEEPY) {
            Sprites.draw(c, Sprites.ZZZ, x + art.body.w - 2, y - 3, mapOf('t' to cfg.textColor), fp)
        }
    }

    private fun drawForecast(wx: Weather, x: Float, y: Float, w: Float, h: Float) {
        val slots = wx.slots
        val n = slots.size
        val sw = w / n
        val ls = if (pixel) 6f else H * 0.1f
        val iconS = if (pixel) 7f else h * 0.38f
        for (i in 0 until n) {
            val s = slots[i]
            val cx = x + sw * i + sw / 2f
            val label = "${s.hour}h"
            val lw = width(label, ls)
            text(label, cx - lw / 2f, y, ls, cfg.accentColor)
            val iy = y + cap(ls) + (if (pixel) 1f else h * 0.04f)
            val ix = cx - iconS / 2f
            if (pixel) WeatherIcons.draw(c, fp, WeatherCodes.kind(s.code), s.isDay, ix, iy, iconS, null)
            else WeatherArt.draw(c, s.code, s.isDay, ix, iy, iconS)
            val ts = temp(s.tempC)
            val tw = width(ts, ls)
            text(ts, cx - tw / 2f, iy + iconS + (if (pixel) 1f else h * 0.04f), ls, cfg.textColor)
        }
    }

    /** Księżyc + wschód/zachód słońca (gdy brak miejsca: tylko najbliższe z nich). Zwraca zajętą szerokość. */
    private fun drawSunRow(weather: Weather?, x: Float, y: Float, w: Float, h: Float): Float {
        var cx = x
        val r = if (pixel) 3f else h * 0.45f
        drawMoon(cx + r, y + h / 2f, r, moonPhase(snap.nowMs))
        cx += r * 2f + 3f * u
        if (weather == null || weather.sunriseMin < 0 || weather.sunsetMin < 0) return cx - x

        val ts = if (pixel) minSmall else h * 0.8f
        val ty = y + (h - cap(ts)) / 2f
        val tri = if (pixel) 3f else h * 0.28f
        val a = minutesText(weather.sunriseMin)
        val b = minutesText(weather.sunsetMin)
        val one = tri * 2f + 2f * u
        val fullNeed = one + width(a, ts) + 4f * u + one + width(b, ts)

        if (cx + fullNeed - x <= w) {
            drawTriangle(cx + tri / 2f, y + h / 2f, tri, true, 0xFFFFB938.toInt())
            cx += tri + 2f * u
            cx += text(a, cx, ty, ts, cfg.textColor) + 4f * u
            drawTriangle(cx + tri / 2f, y + h / 2f, tri, false, cfg.accent2Color)
            cx += tri + 2f * u
            cx += text(b, cx, ty, ts, cfg.textColor)
        } else {
            // tylko najbliższe zdarzenie: wschód (przed nim lub po zachodzie) albo zachód
            val cal = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
            val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            val sunrise = nowMin < weather.sunriseMin || nowMin >= weather.sunsetMin
            val str = if (sunrise) a else b
            if (cx + one + width(str, ts) - x <= w) {
                drawTriangle(cx + tri / 2f, y + h / 2f, tri, sunrise, if (sunrise) 0xFFFFB938.toInt() else cfg.accent2Color)
                cx += tri + 2f * u
                cx += text(str, cx, ty, ts, cfg.textColor)
            }
        }
        return cx - x
    }

    private fun drawTriangle(cx: Float, cy: Float, s: Float, up: Boolean, color: Int) {
        val path = Path()
        if (up) {
            path.moveTo(cx, cy - s * 0.8f)
            path.lineTo(cx + s * 0.8f, cy + s * 0.6f)
            path.lineTo(cx - s * 0.8f, cy + s * 0.6f)
        } else {
            path.moveTo(cx, cy + s * 0.8f)
            path.lineTo(cx + s * 0.8f, cy - s * 0.6f)
            path.lineTo(cx - s * 0.8f, cy - s * 0.6f)
        }
        path.close()
        fp.style = Paint.Style.FILL
        fp.color = color
        c.drawPath(path, fp)
    }

    private fun drawMoon(cx: Float, cy: Float, r: Float, phase: Double) {
        val lit = 0xFFFFF0B0.toInt()
        val dark = withAlpha(cfg.textColor, 70)
        val k = cos(2.0 * Math.PI * phase)
        val ri = Math.ceil(r.toDouble()).toInt()
        val step = 1f
        var dy = -ri.toFloat()
        while (dy <= ri) {
            var dx = -ri.toFloat()
            while (dx <= ri) {
                val uu = dx / r
                val vv = dy / r
                if (uu * uu + vv * vv <= 1.0f) {
                    val hw = sqrt((1.0f - vv * vv).toDouble())
                    val isLit = if (phase < 0.5) uu > k * hw else uu < -k * hw
                    rect(Math.round(cx + dx).toFloat(), Math.round(cy + dy).toFloat(), step, step, if (isLit) lit else dark)
                }
                dx += step
            }
            dy += step
        }
    }
}
