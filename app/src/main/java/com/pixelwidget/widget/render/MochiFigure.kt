package com.pixelwidget.widget.render

import android.graphics.Color
import com.pixelwidget.core.Colors
import com.pixelwidget.domain.mochi.Pose
import kotlin.math.max

/** Jedna klatka Mochi: wymiary wyliczone z pozy i rysowanie warstwami od tyłu do przodu. */
internal class MochiFigure(private val pen: PixelPen, cx0: Int, private val by: Int, private val t: Int, private val p: Pose, private val col: MochiArt.Colors) {
    private val out = col.out
    private val body = col.body
    private val eye = col.eye
    private val shade = MochiArt.dim(body, 0.86f)

    private val cx = cx0 + p.shake * (if (t % 2 == 0) 1 else -1)
    private val headX = cx - 7 + p.tilt
    private val headY = by - 19 + p.dy + p.headDy
    private val bodyX = cx - 5
    private val bodyY = by - 8 + p.dy
    private val feet = listOf(intArrayOf(cx - 4, by - 2, 3, 2), intArrayOf(cx + 1, by - 2, 3, 2))
    private val arms: List<IntArray> = when (p.arms) {
        "up_l" -> listOf(intArrayOf(cx - 8, bodyY - 4, 2, 4), intArrayOf(cx + 5, bodyY + 1, 2, 3))
        "up_r" -> listOf(intArrayOf(cx - 7, bodyY + 1, 2, 3), intArrayOf(cx + 6, bodyY - 4, 2, 4))
        "both_up" -> listOf(intArrayOf(cx - 8, bodyY - 4, 2, 4), intArrayOf(cx + 6, bodyY - 4, 2, 4))
        "front" -> listOf(intArrayOf(cx - 5, bodyY + 2, 3, 2), intArrayOf(cx + 2, bodyY + 2, 3, 2))
        "ears" -> listOf(intArrayOf(headX - 1, headY + 3, 2, 3), intArrayOf(headX + 13, headY + 3, 2, 3))
        "pet" -> listOf(intArrayOf(cx - 7, bodyY + 1, 2, 3), intArrayOf(cx + 6, bodyY - 1 + t % 2, 4, 2))
        "wave" -> listOf(intArrayOf(cx - 7, bodyY + 1, 2, 3), intArrayOf(cx + 6, bodyY - 4 + t % 2, 2, 4))
        "stretch" -> listOf(intArrayOf(cx - 9, bodyY - 6, 2, 5), intArrayOf(cx + 7, bodyY - 6, 2, 5))
        "umbrella" -> listOf(intArrayOf(cx - 7, bodyY + 1, 2, 3), intArrayOf(cx + 5, bodyY - 3, 2, 4))
        "horns" -> {
            // rogi z dłoni: ręce w górze, pięść i dwa palce
            val up = t % 2
            listOf(
                intArrayOf(cx - 9, bodyY - 5 + up, 2, 5), intArrayOf(cx - 10, bodyY - 8 + up, 1, 2), intArrayOf(cx - 8, bodyY - 8 + up, 1, 2),
                intArrayOf(cx + 7, bodyY - 5 + up, 2, 5), intArrayOf(cx + 6, bodyY - 8 + up, 1, 2), intArrayOf(cx + 8, bodyY - 8 + up, 1, 2),
            )
        }
        else -> listOf(intArrayOf(cx - 7, bodyY + 1, 2, 3), intArrayOf(cx + 5, bodyY + 1, 2, 3))
    }
    private val tail = listOf(cx + 5 to by - 4 + p.dy, cx + 6 to by - 5 + p.dy, cx + 7 to by - 6 + p.dy + p.wag, cx + 7 to by - 7 + p.dy + p.wag)
    /** Uszy: kolumny pikseli; opuszczone są niższe i przesunięte o piksel w dół. */
    private val ears: List<Pair<Int, Int>> = listOf(1 to 0, 10 to 2).flatMap { (left, tip) ->
        val x = headX + left
        listOf(x to headY - 1, x + 1 to headY - 1, x + 2 to headY - 1, x + tip to headY - 2, x + 1 to headY - 2, x + tip to headY - 3)
    }.let { all -> if (p.earsDown) all.filter { it.second >= headY - 2 }.map { it.first to it.second + 1 } else all }

    private val hc = p.hair?.first ?: 0
    private val sw = p.hairSwing

    // oczy i usta
    private val ex1 = headX + 3
    private val ex2 = headX + 9
    private val ey = headY + 4
    private val mx = headX + 7
    private val my = headY + 7

    fun draw() {
        hairBehind()
        if (p.goth && !p.blanket) wings()
        outline()
        fill()
        eyes()
        mouth()
        facePaint()
        glassesAndHeadphones()
        clothes()
        hairInFront()
        p.hat?.let { pen.mochiHat(it, headX, headY, t, col) }
        if (p.blanket) blanket()
        p.prop?.let { pen.mochiProp(it, cx, by, headX, headY, bodyY, t, col) }
        if (!p.blanket) for (r in arms) pen.rounded(r[0], r[1], r[2], r[3], body)
    }

    /** Włosy za głową (metalowe fryzury). */
    private fun hairBehind() {
        when (p.hair?.second) {
            "big" -> {
                pen.rounded(headX - 4, headY - 5, 22, 15, out); pen.rounded(headX - 3, headY - 4, 20, 13, hc)
                for (k in 0 until 20 step 3) pen.rect(headX - 3 + k, headY - 4 + k % 2, 1, 1, MochiArt.dim(hc, 0.8f))
            }
            "long" -> { pen.rounded(headX - 2, headY - 1, 18, 14 + sw, out); pen.rounded(headX - 1, headY, 16, 12 + sw, hc) }
        }
    }

    /** Skrzydełka nietoperza (gotycka Mochi) machają co klatkę. */
    private fun wings() {
        val fl = t % 2
        val wc = 0xFF7A58B8.toInt()
        val wd = 0xFF4A3478.toInt()
        val pts = listOf(0 to 1, 1 to -fl, 2 to -1 - fl, 3 to -2 - fl, 4 to -1 - fl, 3 to 0, 4 to 1, 2 to 1, 3 to 2, 1 to 2, 2 to 3, 0 to 3, 1 to 1, 2 to -fl)
        for (sgn in intArrayOf(-1, 1)) {
            val ax = if (sgn < 0) bodyX - 1 else bodyX + 10
            val cells = pts.map { (dx, dyw) -> ax + sgn * dx to bodyY + dyw }
            for ((x, y) in cells) pen.rect(x - 1, y - 1, 3, 3, out)
            cells.forEachIndexed { i, (x, y) -> pen.rect(x, y, 1, 1, if (i in intArrayOf(5, 7, 9, 11)) wd else wc) }
        }
    }

    /** Ciemny obrys wszystkich części. */
    private fun outline() {
        if (!p.blanket) {
            pen.rounded(bodyX - 1, bodyY - 1, 12, 9, out)
            for (r in feet) pen.rounded(r[0] - 1, r[1] - 1, r[2] + 2, r[3] + 2, out)
            for (r in arms) pen.rounded(r[0] - 1, r[1] - 1, r[2] + 2, r[3] + 2, out)
            for ((x, y) in tail) pen.rect(x - 1, y - 1, 3, 3, out)
        }
        pen.rounded(headX - 1, headY - 1, 16, 13, out)
        for ((x, y) in ears) pen.rect(x - 1, y - 1, 3, 3, out)
        if (p.headphones) {
            pen.rect(headX + 1, headY - 3, 12, 3, out)
            pen.rounded(headX - 2, headY + 2, 4, 6, out)
            pen.rounded(headX + 12, headY + 2, 4, 6, out)
        }
    }

    /** Futerko. */
    private fun fill() {
        if (!p.blanket) {
            for ((x, y) in tail) pen.rect(x, y, 1, 1, shade)
            for (r in feet) pen.rounded(r[0], r[1], r[2], r[3], shade)
            pen.rounded(bodyX, bodyY, 10, 7, body)
            pen.rect(bodyX + 3, bodyY + 2, 4, 3, if (body == 0xFF3A3346.toInt()) 0xFF5A5068.toInt() else WHITE)
        }
        for ((x, y) in ears) pen.rect(x, y, 1, 1, body)
        if (!p.earsDown) { pen.rect(headX + 2, headY - 1, 1, 1, col.pink); pen.rect(headX + 11, headY - 1, 1, 1, col.pink) }
        pen.rounded(headX, headY, 14, 11, body)
        if (p.paint != null) pen.rounded(headX + 1, headY + 1, 12, 9, 0xFFF4F2F6.toInt())
    }

    /** Oczy według nastroju. */
    private fun eyes() {
        for (ex in intArrayOf(ex1, ex2)) {
            when (p.eyes) {
                "closed", "sleep" -> pen.rect(ex, ey + 1, 2, 1, eye)
                "happy" -> { pen.rect(ex, ey + 1, 1, 1, eye); pen.rect(ex + 1, ey, 1, 1, eye); pen.rect(ex + 2, ey + 1, 1, 1, eye) }
                "dizzy" -> {
                    val ph = t % 4
                    listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1).forEachIndexed { k, (a, b) -> if (k != ph) pen.rect(ex + a, ey + b, 1, 1, eye) }
                }
                "wide" -> { pen.rect(ex, ey - 1, 2, 3, eye); pen.rect(ex, ey - 1, 1, 1, WHITE) }
                "angry" -> { pen.rect(ex, ey + 1, 2, 1, eye); pen.rect(ex + if (ex == ex1) 1 else 0, ey, 1, 1, eye) }
                else -> {
                    val x = ex + max(0, p.look)
                    pen.rect(x, ey, 2, 2, eye)
                    pen.rect(x + if (p.look >= 0) 1 else 0, ey, 1, 1, WHITE)
                }
            }
        }
    }

    /** Policzki, usta i mały kieł. */
    private fun mouth() {
        pen.rect(headX + 1, headY + 7, 2, 1, col.pink)
        pen.rect(headX + 11, headY + 7, 2, 1, col.pink)
        val mx = headX + 7
        val my = headY + 7
        when (p.mouth) {
            "open" -> { pen.rect(mx - 1, my, 2, 2, eye); pen.rect(mx - 1, my + 1, 2, 1, col.pink) }
            "o" -> pen.rect(mx - 1, my, 2, 2, eye)
            "flat" -> pen.rect(mx - 1, my, 2, 1, eye)
            "chew" -> pen.rect(mx - 1, my, 2, 1 + t % 2, eye)
            else -> for ((dx, dyy) in listOf(-2 to 0, -1 to 1, 0 to 0, 1 to 1, 2 to 0)) pen.rect(mx + dx, my + dyy, 1, 1, eye)
        }
        if (p.goth && p.paint == null && p.mouth != "o") pen.rect(mx + 1, my + 1, 1, 1, WHITE)   // mały kieł
    }

    /** Makijaż do muzyki. */
    private fun facePaint() {
        when (p.paint) {
            "corpse" -> { pen.rect(ex1 - 1, ey - 1, 4, 1, eye); pen.rect(ex2 - 1, ey - 1, 4, 1, eye); pen.rect(ex1, ey + 2, 1, 2, eye); pen.rect(ex2 + 1, ey + 2, 1, 2, eye); pen.rect(mx, my + 2, 1, 1, eye) }
            "glam" -> { pen.rect(ex2 + 2, ey - 2, 1, 3, 0xFF5BC0FF.toInt()); pen.rect(ex2 + 1, ey - 1, 3, 1, 0xFF5BC0FF.toInt()); pen.rect(mx - 1, my, 3, 1, 0xFFE5323B.toInt()) }
            "pale" -> { pen.rect(ex1, ey - 1, 2, 1, 0xFF6A2F6E.toInt()); pen.rect(ex2, ey - 1, 2, 1, 0xFF6A2F6E.toInt()) }
        }
    }

    /** Okulary i słuchawki. */
    private fun glassesAndHeadphones() {
        if (p.glasses) {
            for (ex in intArrayOf(ex1, ex2)) {
                pen.rect(ex - 1, ey - 1, 4, 1, eye); pen.rect(ex - 1, ey + 2, 4, 1, eye); pen.rect(ex - 1, ey - 1, 1, 4, eye); pen.rect(ex + 2, ey - 1, 1, 4, eye)
            }
            pen.rect(ex1 + 3, ey, 3, 1, eye)
        }
        if (p.headphones) {
            pen.rect(headX + 2, headY - 2, 10, 1, col.acc)
            pen.rounded(headX - 1, headY + 3, 2, 4, col.acc)
            pen.rounded(headX + 13, headY + 3, 2, 4, col.acc)
        }
        if (p.shades) {
            pen.rect(headX + 2, headY + 4, 10, 2, eye)
            pen.rect(headX + 3, headY + 4, 1, 1, WHITE)
            pen.rect(headX + 9, headY + 4, 1, 1, WHITE)
        }
    }

    /** Szalik, obroża, kokardka. */
    private fun clothes() {
        if (p.scarf && !p.blanket) {
            val sc = 0xFFE5323B.toInt()
            pen.rect(bodyX - 1, bodyY - 1, 12, 2, sc)
            pen.rect(bodyX + 7, bodyY + 1, 2, 3 + t % 2, sc)
            pen.rect(bodyX + 1, bodyY, 1, 1, WHITE)
        }
        if (p.goth && !p.blanket && !p.scarf) {
            pen.rect(bodyX + 1, bodyY, 8, 1, 0xFF0D0A12.toInt())
            pen.rect(bodyX + 4, bodyY, 2, 1, 0xFFD01F2E.toInt())
            pen.rect(bodyX + 4, bodyY + 1, 1, 1, 0xFFFF6B78.toInt())
        }
        if (p.bow && p.hat == null && p.hair == null) {
            val bc = if (p.goth) 0xFF1A1420.toInt() else 0xFFFF5FA2.toInt()
            val bxx = headX + 10
            pen.rect(bxx - 1, headY - 1, 2, 2, bc)
            pen.rect(bxx + 2, headY - 1, 2, 2, bc)
            pen.rect(bxx + 1, headY - 1, 1, 2, if (p.goth) 0xFFD01F2E.toInt() else MochiArt.dim(bc, 0.7f))
        }
    }

    /** Grzywka i irokez. */
    private fun hairInFront() {
        when (p.hair?.second) {
            "long" -> {
                val d = if (Color.red(hc) + Color.green(hc) > 120) MochiArt.dim(hc, 0.7f) else MochiArt.dim(hc, 1.5f)
                pen.rect(headX + 1, headY, 12, 2, hc)
                pen.rect(headX, headY + 1, 2, 11 + sw, hc)
                pen.rect(headX + 12, headY + 1, 2, 11 + sw, hc)
                pen.rect(headX + 1, headY + 3, 1, 9 + sw, d)
                pen.rect(headX + 12, headY + 3, 1, 9 + sw, d)
            }
            "big" -> {
                pen.rect(headX + 1, headY - 1, 12, 2, hc); pen.rect(headX - 1, headY + 1, 2, 9, hc); pen.rect(headX + 13, headY + 1, 2, 9, hc)
                for (k in intArrayOf(2, 6, 10)) pen.rect(headX + k, headY, 2, 1, hc)
            }
            "mohawk" -> {
                pen.rounded(headX + 4, headY - 7, 6, 8, out)
                for (k in 0 until 4) pen.rect(headX + 5 + k, headY - 6 + k % 2, 1, 6 - k % 2, hc)
                pen.rect(headX + 6, headY - 6, 1, 6, MochiArt.dim(hc, 0.75f))
            }
        }
    }

    /** Kocyk zakrywa wszystko od szyi w dół. */
    private fun blanket() {
        val bc = col.blanket
        val sh = if (p.shake != 0) t % 2 else 0
        val top = headY + 8
        pen.rounded(headX - 2 + sh, top - 1, 18, by - top + 1, out)
        pen.rounded(headX - 1 + sh, top, 16, by - top - 1, bc)
        var k = headX + 1
        while (k < headX + 14) {
            pen.rect(k + sh, top + 2 + (k % 2) * 2, 1, 1, MochiArt.dim(bc, 0.75f))
            pen.rect(k + 1 + sh, top + 5 - k % 2, 1, 1, WHITE)
            k += 3
        }
        pen.rect(headX + 2 + sh, top, 3, 1, body)
        pen.rect(headX + 9 + sh, top, 3, 1, body)
    }

    private companion object { const val WHITE = 0xFFFFFFFF.toInt() }
}
