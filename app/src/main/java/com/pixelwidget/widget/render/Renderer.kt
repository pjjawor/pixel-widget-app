package com.pixelwidget.widget.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.widget.render.blocks.clock
import com.pixelwidget.widget.render.clock.ClockScene
import kotlin.math.max
import kotlin.math.roundToInt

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
        val scene = ClockScene(ctx, cfg, spec, snap, Canvas(bmp), lw.toFloat(), lh.toFloat(), contentHdp, nativeClock, scale, res)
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
