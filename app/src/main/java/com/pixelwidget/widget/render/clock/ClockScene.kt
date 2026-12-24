package com.pixelwidget.widget.render.clock

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.pixelwidget.core.Format
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Deco
import com.pixelwidget.data.settings.Mascot
import com.pixelwidget.data.settings.ThemeSpec
import com.pixelwidget.widget.render.ClockPlacement
import com.pixelwidget.widget.render.Fonts
import com.pixelwidget.widget.render.Renderer
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

/**
 * Widget zegara w trakcie rysowania: dane, wymiary i podstawowe narzędzia (tekst, prostokąt).
 * Kolumna zegara to [ClockColumn], kolumna pogody — [drawRight]; tło i ozdoby — [drawPanel].
 */
internal class ClockScene(
    val ctx: Context,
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
    val pixel = spec.pixel
    var placement: ClockPlacement? = null
    val tf: Typeface = Fonts.typeface(ctx, cfg)
    val tfSmall: Typeface = Fonts.smallTypeface(ctx, cfg)
    val gridBig = if (pixel && !(cfg.fontId != "custom" && Fonts.effectiveId(cfg) == "pressstart2p")) 0 else Fonts.grid(cfg)
    val gridSmall = if (pixel && !(cfg.fontId != "custom" && Fonts.effectiveId(cfg) == "pressstart2p")) 0 else Fonts.gridSmall(cfg)
    val locale = Format.PL

    val p = Paint().apply {
        isAntiAlias = !pixel
        isFilterBitmap = false
        isDither = false
        typeface = tf
    }
    val pSmall = Paint().apply {
        isAntiAlias = !pixel
        isFilterBitmap = false
        isDither = false
        typeface = tfSmall
    }
    val fp = Paint().apply { isAntiAlias = !pixel; style = Paint.Style.FILL }

    /**
     * W motywach pixel napisy rysujemy po przeskalowaniu, w pełnej rozdzielczości: na siatce kilku wierszy
     * cyfry byłyby nieczytelne, a rozmiary nie musiałyby pasować do siatki czcionki.
     * Wyjątek: Press Start 2P ma siatkę 8 px i rysuje się ostro na siatce widgetu.
     */
    val overlay: Boolean =
        pixel && !(cfg.fontId != "custom" && Fonts.effectiveId(cfg) == "pressstart2p")

    class Op(val s: String, val x: Float, val base: Float, val size: Float, val color: Int, val align: Paint.Align, val shadow: Boolean, val big: Boolean)
    val ops = ArrayList<Op>()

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
    val u = if (pixel) 1f else max(1f, H / 60f)

    fun capRatioOf(pp: Paint): Float {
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

    val descBig: Float = run {
        p.textSize = 100f
        val r = Rect()
        p.getTextBounds("0123456789", 0, 10, r)
        max(0f, r.bottom / 100f)
    }

    val capBig: Float = capRatioOf(p)
    val capSmallRatio: Float = capRatioOf(pSmall)

    /** najmniejszy sensowny rozmiar małego tekstu (px logiczne) */
    /** w Zegarze z Mochi liczymy od części z zegarem (bez pasa Mochi) — inaczej drobne napisy byłyby za duże */
    val minSmall = if (pixel) 8f else max(6f, (H - (reserve?.top ?: 0f) - (reserve?.bottom ?: 0f)) * 0.09f)

    val bgOpaque = Color.rgb(Color.red(cfg.bgColor), Color.green(cfg.bgColor), Color.blue(cfg.bgColor))
    val darkTheme = lum(cfg.bgColor) < 0.5f && cfg.bgAlpha > 25 || (cfg.bgAlpha <= 25 && lum(cfg.textColor) > 0.5f)
    val outlineCol = if (darkTheme) cfg.accent2Color else cfg.textColor

    fun lum(col: Int): Float =
        (0.299f * Color.red(col) + 0.587f * Color.green(col) + 0.114f * Color.blue(col)) / 255f

    fun withAlpha(col: Int, a: Int): Int = Color.argb(a.coerceIn(0, 255), Color.red(col), Color.green(col), Color.blue(col))

    // ---------- tekst ----------

    fun snapSize(s: Float, big: Boolean = false): Float {
        if (!pixel) return s
        val g = if (big) gridBig else gridSmall
        return if (g > 0 && s >= g) Math.floor((s / g).toDouble()).toFloat() * g else Math.floor(s.toDouble()).toFloat()
    }

    fun paintOf(big: Boolean) = if (big) p else pSmall

    fun fit(text: String, maxW: Float, maxSize: Float, minSize: Float, big: Boolean = false): Float {
        val pp = paintOf(big)
        pp.textSize = 100f
        val w100 = pp.measureText(text)
        var s = if (w100 > 0f) min(maxSize, maxW * 100f / w100) else maxSize
        s = snapSize(s, big)
        return max(minSize, s)
    }

    fun width(text: String, size: Float, big: Boolean = false): Float {
        val pp = paintOf(big)
        pp.textSize = size
        return pp.measureText(text)
    }

    fun cap(size: Float, big: Boolean = false) = size * (if (big) capBig else capSmallRatio)

    /** Rysuje tekst; y = górna krawędź cyfr/wersalików. Zwraca szerokość. */
    fun text(str: String, x: Float, top: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT, big: Boolean = false): Float {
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

    fun ellipsize(str: String, size: Float, maxW: Float, big: Boolean = false): String {
        if (width(str, size, big) <= maxW) return str
        var s = str
        while (s.length > 1 && width("$s…", size, big) > maxW) s = s.substring(0, s.length - 1)
        return if (s.length <= 1) "" else "$s…"
    }

    fun rect(x: Float, y: Float, w: Float, h: Float, color: Int) {
        fp.style = Paint.Style.FILL
        fp.color = color
        c.drawRect(x, y, x + w, y + h, fp)
    }

    // ---------- panel ----------

    // ---------- dane do wyświetlenia ----------

    fun sameDay(a: Long, b: Long): Boolean {
        val ca = Calendar.getInstance().apply { timeInMillis = a }
        val cb = Calendar.getInstance().apply { timeInMillis = b }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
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
                ClockColumn(this, x0, y0 + wxH + gap, cw, clockH, compact).draw()
            } else {
                ClockColumn(this, x0, y0, cw, clockH, compact).draw()
                drawWeatherRow(x0, y0 + clockH + gap, cw, wxH, weather)
            }
            return
        }
        if (hasRight && cfg.clockRight) {
            // zegar po prawej, pogoda po lewej
            val splitX = x0 + cw * wFrac
            drawRight(x0, y0, splitX - x0 - gap, y1 - y0, compact, wantMascot, weather)
            ClockColumn(this, splitX, y0, x1 - splitX, y1 - y0, compact).draw()
            return
        }
        val splitX = if (hasRight) x0 + cw * (1f - wFrac) else x1
        val leftW = splitX - x0 - (if (hasRight) gap else 0f)
        val rightX = splitX
        val rightW = x1 - rightX

        ClockColumn(this, x0, y0, leftW, y1 - y0, compact).draw()
        if (hasRight) drawRight(rightX, y0, rightW, y1 - y0, compact, wantMascot, weather)
    }

    fun gapSmall(): Float = if (pixel) 2f else H * 0.04f

    // ---------- prawa kolumna: pogoda, prognoza, słońce/księżyc, maskotka ----------

}
