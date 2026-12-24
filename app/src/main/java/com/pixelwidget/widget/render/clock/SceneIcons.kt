package com.pixelwidget.widget.render.clock

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.pixelwidget.widget.render.Sprites
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

// Drobne ikony rysowane kreskami: bateria, budzik, wydarzenie, urządzenia Bluetooth, słońce i księżyc.

/** Ikona akcesorium: pixel art w motywach pixel, gładkie ikony liniowe w pozostałych. */
internal fun ClockScene.drawDevIcon(kind: String, x: Float, y: Float, rowH: Float, size: Float, color: Int) {
    if (pixel) {
        val pal = mapOf('a' to cfg.accentColor, 't' to color, 'k' to bgOpaque)
        val s = when (kind) {
            "headphones" -> Sprites.HEADPHONES; "watch" -> Sprites.WATCH; "mouse" -> Sprites.MOUSE
            "computer" -> Sprites.LAPTOP; else -> Sprites.BLUETOOTH
        }
        Sprites.draw(c, s, x.toInt(), (y + (rowH - 7f) / 2f).toInt(), pal, fp)
        return
    }
    val s = size
    val cx = x + s * 0.52f
    val cy = y + rowH / 2f
    fp.color = color
    fp.strokeWidth = max(1.2f, s * 0.1f)
    fp.strokeCap = Paint.Cap.ROUND
    fp.style = Paint.Style.STROKE
    when (kind) {
        "headphones" -> {
            val r = s * 0.4f
            c.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), 180f, 180f, false, fp)
            fp.style = Paint.Style.FILL
            c.drawRoundRect(RectF(cx - r - s * 0.06f, cy - s * 0.02f, cx - r + s * 0.2f, cy + r * 0.95f), s * 0.07f, s * 0.07f, fp)
            c.drawRoundRect(RectF(cx + r - s * 0.2f, cy - s * 0.02f, cx + r + s * 0.06f, cy + r * 0.95f), s * 0.07f, s * 0.07f, fp)
        }
        "watch" -> {
            val bw = s * 0.5f; val bh = s * 0.5f
            fp.style = Paint.Style.FILL
            c.drawRect(cx - bw * 0.32f, cy - s * 0.48f, cx + bw * 0.32f, cy - bh / 2f, fp)
            c.drawRect(cx - bw * 0.32f, cy + bh / 2f, cx + bw * 0.32f, cy + s * 0.48f, fp)
            fp.style = Paint.Style.STROKE
            c.drawRoundRect(RectF(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f), s * 0.12f, s * 0.12f, fp)
            fp.strokeWidth = max(1f, s * 0.07f)
            c.drawLine(cx, cy, cx, cy - bh * 0.24f, fp)
            c.drawLine(cx, cy, cx + bw * 0.18f, cy, fp)
        }
        "mouse" -> {
            c.drawRoundRect(RectF(cx - s * 0.24f, cy - s * 0.4f, cx + s * 0.24f, cy + s * 0.4f), s * 0.24f, s * 0.24f, fp)
            c.drawLine(cx, cy - s * 0.4f, cx, cy - s * 0.12f, fp)
        }
        "computer" -> {
            c.drawRoundRect(RectF(cx - s * 0.36f, cy - s * 0.34f, cx + s * 0.36f, cy + s * 0.14f), s * 0.05f, s * 0.05f, fp)
            c.drawLine(cx - s * 0.5f, cy + s * 0.32f, cx + s * 0.5f, cy + s * 0.32f, fp)
        }
        else -> { // runa Bluetooth
            val h2 = s * 0.42f; val q = s * 0.22f
            val path = Path().apply {
                moveTo(cx - q, cy - h2 * 0.5f); lineTo(cx + q, cy + h2 * 0.5f); lineTo(cx, cy + h2)
                lineTo(cx, cy - h2); lineTo(cx + q, cy - h2 * 0.5f); lineTo(cx - q, cy + h2 * 0.5f)
            }
            fp.strokeJoin = Paint.Join.ROUND
            c.drawPath(path, fp)
        }
    }
    fp.style = Paint.Style.FILL
    fp.strokeCap = Paint.Cap.BUTT
}

internal fun ClockScene.drawChipIcon(kind: Int, x: Float, y: Float, rowH: Float, color: Int, size: Float) {
    val pal = mapOf('a' to cfg.accentColor, 't' to cfg.textColor, 'k' to bgOpaque)
    when (kind) {
        0 -> { // bateria
            val bw = if (pixel) 7f else size * 1.1f
            val bh = if (pixel) 5f else size * 0.62f
            val by = y + (rowH - bh) / 2f
            val ic = cfg.textColor
            // obrys
            rect(x, by, bw, bh, ic)
            rect(x + u, by + u, bw - 2 * u, bh - 2 * u, bgOpaque.takeIf { cfg.bgAlpha > 40 } ?: withAlpha(Color.BLACK, 140))
            // wypełnienie
            val lvl = if (snap.battery < 0) 0 else snap.battery
            val inner = (bw - 2 * u) * lvl / 100f
            rect(x + u, by + u, max(if (lvl > 0) u else 0f, inner), bh - 2 * u, color)
            // czubek
            rect(x + bw, by + bh * 0.3f, u, max(u, bh * 0.4f), ic)
        }
        1 -> { // budzik
            if (pixel) Sprites.draw(c, Sprites.ALARM, x.toInt(), (y + (rowH - 7f) / 2f).toInt(), pal, fp)
            else {
                val r = size * 0.42f
                val cx = x + size * 0.5f
                val cy = y + rowH / 2f
                fp.style = Paint.Style.STROKE
                fp.strokeWidth = max(1.2f, size * 0.1f)
                fp.color = color
                c.drawCircle(cx, cy, r, fp)
                c.drawLine(cx, cy, cx, cy - r * 0.6f, fp)
                c.drawLine(cx, cy, cx + r * 0.45f, cy, fp)
                fp.style = Paint.Style.FILL
            }
        }
        else -> { // kalendarz
            if (pixel) Sprites.draw(c, Sprites.CALENDAR, x.toInt(), (y + (rowH - 7f) / 2f).toInt(), pal, fp)
            else {
                val top = y + (rowH - size * 0.85f) / 2f
                fp.style = Paint.Style.STROKE
                fp.strokeWidth = max(1.2f, size * 0.1f)
                fp.color = color
                c.drawRoundRect(RectF(x + 1f, top, x + size, top + size * 0.85f), size * 0.12f, size * 0.12f, fp)
                c.drawLine(x + 1f, top + size * 0.28f, x + size, top + size * 0.28f, fp)
                fp.style = Paint.Style.FILL
            }
        }
    }
}

internal fun ClockScene.drawTriangle(cx: Float, cy: Float, s: Float, up: Boolean, color: Int) {
    val path = Path()
    if (up) {
        path.moveTo(cx, cy - s * 0.8f)
        path.lineTo(cx + s * 0.8f, cy + s * 0.6f)
        path.lineTo(cx - s * 0.8f, cy + s * 0.6f)
    } else {
        path.moveTo(cx, cy + s * 0.8f)
        path.lineTo(cx + s * 0.8f, cy - s * 0.6f)
        path.lineTo(cx - s * 0.8f, cy - s * 0.6f)
    }
    path.close()
    fp.style = Paint.Style.FILL
    fp.color = color
    c.drawPath(path, fp)
}

internal fun ClockScene.drawMoon(cx: Float, cy: Float, r: Float, phase: Double) {
    val lit = 0xFFFFF0B0.toInt()
    val dark = withAlpha(cfg.textColor, 70)
    val k = cos(2.0 * Math.PI * phase)
    val ri = Math.ceil(r.toDouble()).toInt()
    val step = 1f
    var dy = -ri.toFloat()
    while (dy <= ri) {
        var dx = -ri.toFloat()
        while (dx <= ri) {
            val uu = dx / r
            val vv = dy / r
            if (uu * uu + vv * vv <= 1.0f) {
                val hw = sqrt((1.0f - vv * vv).toDouble())
                val isLit = if (phase < 0.5) uu > k * hw else uu < -k * hw
                rect(Math.round(cx + dx).toFloat(), Math.round(cy + dy).toFloat(), step, step, if (isLit) lit else dark)
            }
            dx += step
        }
        dy += step
    }
}
