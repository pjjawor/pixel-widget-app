package com.pixelwidget.widget.render.clock

import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.pixelwidget.data.settings.Deco
import com.pixelwidget.widget.render.Sprite
import com.pixelwidget.widget.render.Sprites
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

// Tło i ramka widgetu zegara, ozdoby motywu, koło zębate.

internal fun ClockScene.drawPanel() {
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

internal fun ClockScene.drawDeco() {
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

internal fun ClockScene.drawGear() {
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
