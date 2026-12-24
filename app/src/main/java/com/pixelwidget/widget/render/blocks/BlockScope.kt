package com.pixelwidget.widget.render.blocks

import android.content.Context
import android.graphics.RectF
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.settings.Block
import com.pixelwidget.data.settings.Config
import com.pixelwidget.widget.render.CellFn
import com.pixelwidget.widget.render.Px
import com.pixelwidget.widget.render.TouchGrid

/**
 * Wszystko, czego klocek potrzebuje, żeby się narysować i ustawić dotyk. Każdy klocek to funkcja rozszerzająca
 * tego obiektu (np. [weatherNow]); [card] to cały prostokąt klocka, a [x], [y], [w], [h] — jego wnętrze bez marginesu.
 */
internal class BlockScope(
    val ctx: Context, val g: Px, val cfg: Config, val snap: Snapshot, val widgetId: Int,
    val b: Block, val grid: TouchGrid, val card: RectF, pad: Float,
) {
    val x = card.left + pad
    val y = card.top + pad
    val w = card.width() - 2 * pad
    val h = card.height() - 2 * pad

    // ---------- dotyk ----------
    fun rows() = b.y until b.y + b.h
    fun tapCell(col: Int, row: Int, f: CellFn) = grid.set(col, row, f)
    fun tapRow(row: Int, f: CellFn) { for (c in b.x until b.x + b.w) grid.set(c, row, f) }
    fun tapAll(f: CellFn) = rows().forEach { tapRow(it, f) }

    /** Wiersze siatki, w których jest dokładnie jedna pozycja listy — tylko tam dotknięcie jest jednoznaczne. */
    fun <T> rowsWithOneItem(centers: List<Pair<Float, T>>): List<Pair<Int, T>> = rows().mapNotNull { r ->
        centers.filter { it.first >= r * grid.ch && it.first < (r + 1) * grid.ch }.singleOrNull()?.let { r to it.second }
    }

    // ---------- kolory stanów czytelne na jasnym i ciemnym tle ----------
    private val light = g.lum(cfg.bgColor) > 0.6f && cfg.bgAlpha > 40
    val soonCol = if (light) 0xFFB06A00.toInt() else 0xFFFFD84D.toInt()
    val okCol = if (light) 0xFF13815A.toInt() else 0xFF50E3A4.toInt()
    val warnCol = if (light) 0xFFB35A00.toInt() else 0xFFFFB45A.toInt()
    val badCol = if (light) 0xFFC0263A.toInt() else 0xFFFF6B7A.toInt()
}
