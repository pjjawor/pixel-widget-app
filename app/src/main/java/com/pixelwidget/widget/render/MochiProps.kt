package com.pixelwidget.widget.render

import com.pixelwidget.core.Colors

private const val WHITE = 0xFFFFFFFF.toInt()

/** Nakrycie głowy nad głową o lewym górnym rogu ([hx0], [hy0]). */
internal fun PixelPen.mochiHat(hat: String, hx0: Int, hy0: Int, t: Int, col: MochiArt.Colors) {
    val OUT = col.out
    when (hat) {
        "party" -> {
            for (k in 0 until 5) {
                val w = 5 - k
                rect(hx0 + 5 + (5 - w) / 2, hy0 - 2 - k, w, 1, if (k % 2 == 0) 0xFFFF5FA2.toInt() else 0xFFFFD75E.toInt())
            }
            rect(hx0 + 7, hy0 - 8, 1, 1, 0xFF7FE3D0.toInt())
        }
        "santa" -> {
            rect(hx0 + 2, hy0 - 1, 10, 2, WHITE)
            for (k in 0 until 4) rect(hx0 + 3 + k, hy0 - 2 - k, 8 - k * 2, 1, 0xFFE5323B.toInt())
            rect(hx0 + 10, hy0 - 5, 2, 2, WHITE)
        }
        "nightcap" -> {
            val c = 0xFF6F7CFF.toInt()
            for (k in 0 until 3) rect(hx0 + 3 + k, hy0 - 1 - k, 9 - k, 1, c)
            rect(hx0 + 12, hy0 - 2, 2, 1, c)
            rect(hx0 + 14, hy0 - 1, 2, 2, 0xFFFFF5B0.toInt())
        }
        "witch" -> {
            rect(hx0 - 1, hy0 - 1, 16, 1, 0xFF3B2A5A.toInt())
            for (k in 0 until 5) rect(hx0 + 4 + k / 2, hy0 - 2 - k, 6 - k, 1, 0xFF5A3F8F.toInt())
            rect(hx0 + 5, hy0 - 3, 4, 1, 0xFFFF9F1C.toInt())
        }
        "crown" -> {
            val y = hy0 - 3
            rect(hx0 + 4, y, 6, 2, 0xFFFFD75E.toInt())
            for (k in intArrayOf(0, 2, 5)) rect(hx0 + 4 + k, y - 1, 1, 1, 0xFFFFD75E.toInt())
            rect(hx0 + 6, y, 1, 1, 0xFFFF5FA2.toInt())
        }
        "viking" -> {
            rounded(hx0 + 1, hy0 - 4, 12, 5, OUT)
            rounded(hx0 + 2, hy0 - 3, 10, 4, 0xFF9AA0AD.toInt())
            rect(hx0 + 2, hy0, 10, 1, 0xFF6F7480.toInt())
            rect(hx0 + 6, hy0 - 3, 2, 3, 0xFFC9CCD6.toInt())
            val horn = 0xFFFFF5D6.toInt()
            rect(hx0 - 1, hy0 - 3, 3, 3, OUT); rect(hx0 - 2, hy0 - 6, 3, 4, OUT); rect(hx0, hy0 - 2, 2, 1, horn); rect(hx0, hy0 - 4, 1, 2, horn); rect(hx0 - 1, hy0 - 5, 1, 2, horn)
            rect(hx0 + 12, hy0 - 3, 3, 3, OUT); rect(hx0 + 13, hy0 - 6, 3, 4, OUT); rect(hx0 + 12, hy0 - 2, 2, 1, horn); rect(hx0 + 13, hy0 - 4, 1, 2, horn); rect(hx0 + 14, hy0 - 5, 1, 2, horn)
        }
        "cap" -> {
            rounded(hx0, hy0 - 3, 14, 5, OUT)
            rounded(hx0 + 1, hy0 - 2, 12, 3, 0xFFD8262F.toInt())
            rect(hx0 + 5, hy0, 4, 1, 0xFF16141C.toInt())
            rect(hx0 + 6, hy0 - 2, 2, 1, WHITE)
        }
        "bandana" -> {
            val r = 0xFFD8262F.toInt()
            rect(hx0, hy0 + 1, 14, 2, r)
            for (k in 1 until 13 step 3) rect(hx0 + k, hy0 + 1, 1, 1, WHITE)
            rect(hx0 + 14, hy0 + 2, 2, 1, r)
            rect(hx0 + 15, hy0 + 3, 1, 2 + t % 2, r)
        }
    }
}

/** Rekwizyt w łapkach albo obok (parasol, kubek, książka, miska…). */
internal fun PixelPen.mochiProp(prop: String, cx: Int, by: Int, hx0: Int, hy0: Int, byy: Int, t: Int, col: MochiArt.Colors) {
    val OUT = col.out
    when (prop) {
        "umbrella" -> {
            val c1 = col.acc
            val c2 = WHITE
            val top = hy0 - 7
            rect(cx + 6, top + 3, 1, byy - top - 1, OUT)                 // rączka
            rounded(cx - 6, top - 1, 26, 5, OUT)
            for (i in 0 until 24) rect(cx - 5 + i, top + (if (i in 3..20) 0 else 1), 1, if (i in 3..20) 3 else 2, if ((i / 4) % 2 == 0) c1 else c2)
        }
        "mug" -> {
            rounded(cx - 3, byy, 7, 6, OUT)
            rect(cx - 2, byy + 1, 5, 4, WHITE)
            rect(cx - 2, byy + 1, 5, 1, 0xFF8B5A3C.toInt())
            rect(cx + 4, byy + 2, 2, 2, OUT)
        }
        "book" -> {
            rounded(cx - 6, byy - 1, 13, 7, OUT)
            rect(cx - 5, byy, 5, 5, 0xFFFFF5D6.toInt())
            rect(cx + 1, byy, 5, 5, 0xFFFFF5D6.toInt())
            rect(cx, byy, 1, 5, col.acc)
            for (k in 0 until 3) { rect(cx - 4, byy + 1 + k * 2 - (if (k == 2) 1 else 0), 3, 1, 0xFF9A8F7A.toInt()); rect(cx + 2, byy + 1 + k * 2 - (if (k == 2) 1 else 0), 3, 1, 0xFF9A8F7A.toInt()) }
        }
        "bowl", "bowl_full" -> {
            val x = cx + 9
            rounded(x - 1, by - 5, 10, 6, OUT)
            rect(x, by - 4, 8, 4, col.acc)
            rect(x + 1, by - 1, 6, 1, MochiArt.dim(col.acc, 0.7f))
            if (prop == "bowl_full") for (k in 0 until 3) rect(x + 1 + k * 2, by - 6 + (k + t) % 2, 2, 2, 0xFFFFB36B.toInt())
        }
        "bell" -> {
            val x = cx + 9
            val y = byy - 6 + t % 2
            rounded(x - 1, y - 1, 7, 7, OUT)
            rect(x, y + 1, 5, 4, 0xFFFFD75E.toInt())
            rect(x + 1, y, 3, 1, 0xFFFFD75E.toInt())
            rect(x + 2, y + 5, 1, 1, OUT)
        }
        "fan" -> {
            val x = cx + 8
            val y = byy - 8
            rect(x, y + 4, 1, 5, OUT)
            val open = t % 2 == 0
            for (k in 0 until 5) rect(x - 2 + k, y + (if (open) k % 2 else 1), 1, 4 - (if (open) k % 2 else 0), if (k % 2 == 0) 0xFFFF8FB8.toInt() else WHITE)
        }
        "keys" -> {
            rounded(cx - 9, byy + 2, 19, 5, OUT)
            for (k in 0 until 8) rect(cx - 8 + k * 2, byy + 3, 1, 3, WHITE)
            for (k in intArrayOf(0, 1, 3, 4, 5)) rect(cx - 7 + k * 2, byy + 3, 1, 2, 0xFF1A1420.toInt())
        }
        "guitar" -> {
            val rows = listOf("..........hh", ".........nh.", "........n...", ".......n....", "......n.....", ".bbbbn......", "bbbwsbb.....", "bbbwsbb.....", ".bbbbb......")
            // obwódka tylko na boki — gitara jest cienka
            for ((j, row) in rows.withIndex()) for ((i, ch) in row.withIndex()) if (ch != '.') rect(cx - 7 + i - 1, byy - 3 + j, 3, 1, OUT)
            pattern(cx - 7, byy - 3, rows, mapOf('b' to col.acc, 'w' to 0xFF2A1D38.toInt(), 's' to WHITE, 'n' to 0xFF8B5A3C.toInt(), 'h' to 0xFFC9CCD6.toInt()))
        }
    }
}
