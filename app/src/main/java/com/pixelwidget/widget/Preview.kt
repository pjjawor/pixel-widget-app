package com.pixelwidget.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import com.pixelwidget.data.DataSource
import com.pixelwidget.data.settings.Block
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.widget.render.BlockRenderer
import com.pixelwidget.widget.render.ClockMochi
import com.pixelwidget.widget.render.PanelRenderer
import com.pixelwidget.widget.render.Renderer

/** Podgląd widgetu w aplikacji (ustawienia, edytor układu): tło + klatka Mochi tam, gdzie położy ją launcher. */
class PreviewOut(val bitmap: Bitmap, val frames: List<Bitmap>, val mochiRect: RectF?, val intervalMs: Int) {
    fun compose(frame: Int): Bitmap {
        if (frames.isEmpty()) return bitmap
        val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val f = frames[frame % frames.size]
        val r = mochiRect ?: RectF(0f, 0f, out.width.toFloat(), out.height.toFloat())
        Canvas(out).drawBitmap(f, null, r, Paint().apply { isFilterBitmap = false })
        return out
    }
}

object Preview {
    /** Rozmiar podglądu w dp: rzeczywisty rozmiar widgetu albo domyślny dla rodzaju. */
    fun sizeDp(ctx: Context, kind: WidgetKind, id: Int, maxW: Int): Pair<Int, Int> {
        var (w, h) = if (id > 0) WidgetSizes.sizeFor(ctx, android.appwidget.AppWidgetManager.getInstance(ctx), id, kind) else kind.defW to kind.defH
        if (w > maxW) { h = h * maxW / w; w = maxW }
        return w to h
    }

    fun render(ctx: Context, cfg: Config, kind: WidgetKind?, id: Int, wPx: Int, hPx: Int, density: Float, blocks: List<Block>? = null): PreviewOut {
        val snap = DataSource.snapshot(ctx)
        return when (kind) {
            WidgetKind.MOCHI -> PanelRenderer.mochi(ctx, cfg, snap, wPx, hPx, density).let { PreviewOut(it.bitmap, it.frames, null, it.intervalMs) }
            WidgetKind.WEATHER -> PreviewOut(PanelRenderer.weather(ctx, cfg, snap, wPx, hPx, density).bitmap, emptyList(), null, 0)
            WidgetKind.CLOCK_MOCHI -> ClockMochi.render(ctx, cfg, snap, wPx, hPx, density, false, true).let { PreviewOut(it.bitmap, it.frames, it.mochiRect, it.intervalMs) }
            null, WidgetKind.CLOCK -> PreviewOut(Renderer.render(ctx, cfg, snap, wPx, hPx, density), emptyList(), null, 0)
            else -> {
                val o = BlockRenderer.render(ctx, cfg, snap, blocks ?: Layouts.load(ctx, id, kind), id, wPx, hPx, density, false, false)
                PreviewOut(o.bitmap, o.frames, o.mochiRect, o.intervalMs)
            }
        }
    }
}
