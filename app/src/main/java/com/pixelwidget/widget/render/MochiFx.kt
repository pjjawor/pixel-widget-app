package com.pixelwidget.widget.render

import com.pixelwidget.core.Colors

private val HEART = listOf(".x.x.", "xxxxx", ".xxx.", "..x..")
private val NOTE = listOf("..xx", "..xx", "..x.", "..x.", "xxx.", "xxx.")

/** Efekty wokół Mochi; [ph] = klatka 0..n-1, przesuwa elementy w górę/dół. */
internal fun PixelPen.mochiFx(fx: String, cx: Int, by: Int, ph: Int, n: Int, w: Int, col: MochiArt.Colors) {
    when (fx) {
        "hearts" -> for (k in 0 until 3) {
            val x = cx - 12 + k * 11
            val y = by - 24 - ((ph + k) % n) * 3
            pattern(x, y, HEART, mapOf('x' to if (k == 1) 0xFFFF5FA2.toInt() else 0xFFFF8FB8.toInt()), col.out)
        }
        "notes" -> for (k in 0 until 3) {
            val x = cx + (if (k % 2 == 0) -14 else 11) + k
            val y = by - 18 - ((ph + k * 2) % n) * 3
            pattern(x, y, NOTE, mapOf('x' to if (k == 1) col.acc else 0xFFFFFFFF.toInt()), col.out)
        }
        "zzz" -> for (k in 0 until 3) {
            val x = cx + 9 + k * 4 + (ph + k) % 2
            val y = by - 18 - k * 5 - ph % 2
            zz(x, y, 0xFFFFFFFF.toInt(), col.out, if (k == 2) 4 else 3)
        }
        "rain" -> {
            var i = 0
            while (i < w) {
                val y0 = ((i * 7 + ph * 5) % 30)
                rect(i, by - 32 + y0, 1, 2, 0xFF7AB8FF.toInt())
                i += 4
            }
        }
        "snow" -> {
            var i = 1
            while (i < w) {
                val y0 = ((i * 5 + ph * 3) % 30)
                rect(i, by - 32 + y0, 1, 1, 0xFFFFFFFF.toInt())
                i += 5
            }
        }
        "spark", "sparkle", "stars" -> for (k in 0 until 4) {
            if ((k + ph) % 2 != 0) continue
            val x = cx + listOf(-15, 13, -10, 16)[k]
            val y = by - listOf(20, 24, 30, 12)[k]
            val cc = if (fx == "stars") 0xFFFFF5B0.toInt() else 0xFFFFD75E.toInt()
            rect(x, y - 1, 1, 3, cc); rect(x - 1, y, 3, 1, cc)
        }
        "sweat" -> {
            val x = cx + 7
            val y = by - 20 + ph % n
            rect(x, y, 1, 1, 0xFF9FD8FF.toInt()); rect(x - 1, y + 1, 3, 2, 0xFF9FD8FF.toInt())
        }
        "steam" -> for (k in 0 until 2) {
            val x = cx - 1 + k * 2 + (ph + k) % 2
            rect(x, by - 13 - (ph % 2) - k * 2, 1, 2, 0xCCFFFFFF.toInt())
        }
        "excl" -> {
            val x = cx + 10
            val y = by - 26 - ph % 2
            rect(x - 1, y - 1, 4, 9, col.out)
            rect(x, y, 2, 5, 0xFFFFD75E.toInt()); rect(x, y + 6, 2, 1, 0xFFFFD75E.toInt())
        }
        "confetti" -> {
            val cols = intArrayOf(0xFFFF5FA2.toInt(), 0xFFFFD75E.toInt(), 0xFF7FE3D0.toInt(), 0xFF8C7BFF.toInt())
            for (k in 0 until 12) rect((k * 11 + ph * 3) % w, by - 34 + (k * 7 + ph * 4) % 30, 1, 1, cols[k % 4])
        }
    }
}

private fun PixelPen.zz(x: Int, y: Int, c: Int, out: Int, s: Int) {
    rect(x - 1, y - 1, s + 2, s + 2, out)
    rect(x, y, s, 1, c)
    for (k in 1 until s - 1) rect(x + s - 1 - k, y + k, 1, 1, c)
    rect(x, y + s - 1, s, 1, c)
}
