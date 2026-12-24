package com.pixelwidget.widget.render

import android.graphics.Canvas
import android.graphics.Paint

/** Rysuje pojedyncze „piksele” na siatce logicznej; każdy rysunek ma własny pisak (widgety i ekrany rysują równolegle). */
internal class PixelPen(val canvas: Canvas) {
    private val paint = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }

    fun rect(x: Int, y: Int, w: Int, h: Int, color: Int) {
        if (w <= 0 || h <= 0) return
        paint.color = color
        canvas.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), paint)
    }

    /** Prostokąt ze ściętymi rogami. */
    fun rounded(x: Int, y: Int, w: Int, h: Int, color: Int) {
        if (w <= 2 || h <= 2) { rect(x, y, w, h, color); return }
        rect(x + 1, y, w - 2, h, color)
        rect(x, y + 1, w, h - 2, color)
    }

    /** Wzór z liter: każdy znak z [colors] to jeden piksel; [outline] — obwódka dookoła. */
    fun pattern(x: Int, y: Int, rows: List<String>, colors: Map<Char, Int>, outline: Int? = null) {
        fun each(draw: (Int, Int, Int) -> Unit) = rows.forEachIndexed { j, row -> row.forEachIndexed { i, ch -> colors[ch]?.let { draw(x + i, y + j, it) } } }
        if (outline != null) each { px, py, _ -> rect(px - 1, py - 1, 3, 3, outline) }
        each { px, py, c -> rect(px, py, 1, 1, c) }
    }
}
