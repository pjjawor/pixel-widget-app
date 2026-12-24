package com.pixelwidget.widget.render

import android.graphics.Canvas
import android.graphics.Paint
import com.pixelwidget.data.settings.Mascot

/** Mały sprite zapisany tekstem: '.' = pusty piksel, litery = kolory z palety. */
class Sprite(val rows: List<String>) {
    val w: Int = rows.maxOf { it.length }
    val h: Int = rows.size
}

enum class Mood { NORMAL, HAPPY, SLEEPY, SAD }

class MascotArt(
    val body: Sprite,
    val eyeL: Int,
    val eyeR: Int,
    val eyeY: Int,
    val mouthX: Int,
    val mouthY: Int,
)

object Sprites {
    val HEART = Sprite(listOf(
        ".aa.aa.",
        "awaaaaa",
        "aaaaaaa",
        ".aaaaa.",
        "..aaa..",
        "...a...",
    ))
    val STAR = Sprite(listOf(
        "...y...",
        "...y...",
        "..yyy..",
        "yyyyyyy",
        "..yyy..",
        "...y...",
        "...y...",
    ))
    val BAT = Sprite(listOf(
        "bb.b.b.bb",
        "bbbbbbbbb",
        "bbbrbrbbb",
        ".bbbbbbb.",
        "..b...b..",
    ))
    val SKULL = Sprite(listOf(
        ".ttttt.",
        "ttttttt",
        "tkktkkt",
        "tttkttt",
        ".ttttt.",
        ".t.t.t.",
    ))
    val CROSS = Sprite(listOf(
        "..a..",
        "..a..",
        "aaaaa",
        "..a..",
        "..a..",
        "..a..",
        "..a..",
    ))
    val CLOUD = Sprite(listOf(
        "...www...",
        ".wwwwwww.",
        "wwwwwwwww",
        "wwwwwwwww",
        ".wwwwwww.",
    ))
    val FLOWER = Sprite(listOf(
        ".a.a.",
        "aaaaa",
        "aayaa",
        "aaaaa",
        ".a.a.",
    ))
    val PIXEL_X = Sprite(listOf(
        "a.a",
        ".a.",
        "a.a",
    ))
    val ALARM = Sprite(listOf(
        "a.....a",
        ".ttttt.",
        "tttkttt",
        "tttkkkt",
        "ttttttt",
        ".ttttt.",
        "..a.a..",
    ))
    val CALENDAR = Sprite(listOf(
        "aaaaaaa",
        "aaaaaaa",
        "ttttttt",
        "tktktkt",
        "ttttttt",
        "tktktkt",
        "ttttttt",
    ))
    // akcesoria Bluetooth (wiersz baterii pod zegarem)
    val HEADPHONES = Sprite(listOf(
        ".ttttt.",
        "t.....t",
        "t.....t",
        "aa...aa",
        "aa...aa",
        "aa...aa",
        ".......",
    ))
    val WATCH = Sprite(listOf(
        "..ttt..",
        ".ttttt.",
        ".tkakt.",
        ".tkaat.",
        ".tkkkt.",
        ".ttttt.",
        "..ttt..",
    ))
    val MOUSE = Sprite(listOf(
        "...a...",
        "..ttt..",
        ".tt.tt.",
        ".tt.tt.",
        ".ttttt.",
        ".ttttt.",
        "..ttt..",
    ))
    val LAPTOP = Sprite(listOf(
        ".......",
        ".ttttt.",
        ".tkkkt.",
        ".tkkkt.",
        ".ttttt.",
        "aaaaaaa",
        ".......",
    ))
    val BLUETOOTH = Sprite(listOf(
        "..ta...",
        "..t.a..",
        "a.t..a.",
        ".ata...",
        "a.t..a.",
        "..t.a..",
        "..ta...",
    ))
    val GEAR = Sprite(listOf(
        "...a...",
        ".a.a.a.",
        "..aaa..",
        "aaa.aaa",
        "..aaa..",
        ".a.a.a.",
        "...a...",
    ))
    val ZZZ = Sprite(listOf(
        "ttt",
        ".t.",
        "ttt",
    ))

    val GHOST = MascotArt(
        Sprite(listOf(
            "...wwwww...",
            "..wwwwwww..",
            ".wwwwwwwww.",
            ".wwwwwwwww.",
            ".wwwwwwwww.",
            ".wwwwwwwww.",
            ".wwwwwwwww.",
            ".wwwwwwwww.",
            ".wwwwwwwww.",
            ".ww.www.ww.",
            ".w...w...w.",
        )), 3, 7, 4, 5, 7
    )
    val CAT = MascotArt(
        Sprite(listOf(
            "ww.......ww",
            "wwww...wwww",
            "wwwwwwwwwww",
            "wwwwwwwwwww",
            "wwwwwwwwwww",
            "wwwwwwwwwww",
            "wwwwwwwwwww",
            ".wwwwwwwww.",
            "..wwwwwww..",
            "..ww...ww..",
        )), 3, 7, 3, 5, 6
    )
    val BAT_MASCOT = MascotArt(
        Sprite(listOf(
            "..b.....b..",
            "..bb...bb..",
            "bbbbbbbbbbb",
            "bbbbbbbbbbb",
            ".bbbbbbbbb.",
            "..bbbbbbb..",
            "...b...b...",
        )), 3, 7, 2, 5, 4
    )

    fun mascotArt(m: Mascot): MascotArt? = when (m) {
        Mascot.GHOST -> GHOST
        Mascot.CAT -> CAT
        Mascot.BAT -> BAT_MASCOT
        Mascot.NONE -> null
    }

    private fun cell(c: Canvas, p: Paint, x: Int, y: Int, color: Int) {
        p.style = Paint.Style.FILL
        p.color = color
        c.drawRect(x.toFloat(), y.toFloat(), x + 1f, y + 1f, p)
    }

    /** Rysuje sprite w lewym górnym rogu (x,y), 1 komórka = 1 piksel logiczny. */
    fun draw(c: Canvas, s: Sprite, x: Int, y: Int, pal: Map<Char, Int>, p: Paint, outline: Int? = null) {
        p.isAntiAlias = false
        if (outline != null) {
            val offs = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
            for (o in offs) {
                for (ry in s.rows.indices) {
                    val row = s.rows[ry]
                    for (rx in row.indices) {
                        if (row[rx] != '.') cell(c, p, x + rx + o[0], y + ry + o[1], outline)
                    }
                }
            }
        }
        for (ry in s.rows.indices) {
            val row = s.rows[ry]
            for (rx in row.indices) {
                val ch = row[rx]
                if (ch == '.') continue
                val col = pal[ch] ?: continue
                cell(c, p, x + rx, y + ry, col)
            }
        }
    }

    /** Twarz maskotki rysowana na bazie ciała. */
    fun drawFace(c: Canvas, a: MascotArt, x: Int, y: Int, mood: Mood, dark: Int, blush: Int, tear: Int, p: Paint) {
        p.isAntiAlias = false
        fun px(dx: Int, dy: Int, col: Int) = cell(c, p, x + dx, y + dy, col)
        val l = a.eyeL
        val r = a.eyeR
        val ey = a.eyeY
        val mx = a.mouthX
        val my = a.mouthY
        when (mood) {
            Mood.NORMAL -> {
                px(l, ey, dark); px(l, ey + 1, dark)
                px(r, ey, dark); px(r, ey + 1, dark)
                px(mx, my, dark)
                px(l - 1, ey + 2, blush); px(r + 1, ey + 2, blush)
            }
            Mood.HAPPY -> {
                px(l, ey, dark); px(l - 1, ey + 1, dark); px(l + 1, ey + 1, dark)
                px(r, ey, dark); px(r - 1, ey + 1, dark); px(r + 1, ey + 1, dark)
                px(mx - 1, my, dark); px(mx, my + 1, dark); px(mx + 1, my, dark)
                px(l - 1, ey + 2, blush); px(r + 1, ey + 2, blush)
            }
            Mood.SLEEPY -> {
                for (d in -1..1) { px(l + d, ey + 1, dark); px(r + d, ey + 1, dark) }
                px(mx, my, dark)
                px(l - 1, ey + 2, blush); px(r + 1, ey + 2, blush)
            }
            Mood.SAD -> {
                px(l, ey, dark); px(l, ey + 1, dark)
                px(r, ey, dark); px(r, ey + 1, dark)
                px(l, ey + 2, tear)
                px(mx - 1, my + 1, dark); px(mx, my, dark); px(mx + 1, my + 1, dark)
            }
        }
    }
}
