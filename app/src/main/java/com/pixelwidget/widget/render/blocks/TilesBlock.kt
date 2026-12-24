package com.pixelwidget.widget.render.blocks

import android.graphics.Paint
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.nav.Nav
import com.pixelwidget.widget.render.CellFn
import com.pixelwidget.widget.render.opens
import com.pixelwidget.widget.render.sends
import com.pixelwidget.widget.tiles.Tile
import com.pixelwidget.widget.tiles.Tiles
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// Kafelki skrótów.

/** Kafelki od [start] na liście; zwraca, ile ich pokazano. */
internal fun BlockScope.tiles(start: Int): Int {
    val shown = tilesBlock(start)
    val actions = HashMap<Tile, CellFn>()
    for ((cell, tile) in shown) tapCell(cell.first, cell.second, actions.getOrPut(tile) { tileAction(tile) })
    return shown.values.distinct().size
}

private fun BlockScope.tileAction(t: Tile): CellFn = when {
    t.action == "torch" -> sends("torch")
    t.action == "mochi:feed" -> sends("feed")
    t.action == "mochi:pet" -> sends(TapAction.PET)
    t.action.isEmpty() || t.action == "none" -> opens { Nav.widgetSettings(ctx, widgetId) }
    else -> opens { Tiles.intent(ctx, t.action) }
}

/** Kafelki: siatka w komórkach klocka. Zwraca komórki → kafelek. */
private fun BlockScope.tilesBlock(start: Int): Map<Pair<Int, Int>, Tile> {
    val x = card.left; val y = card.top; val w = card.width(); val h = card.height()
    // kolejne klocki kafelków pokazują kolejne kafelki z listy (nie w kółko te same)
    val list = Tiles.load(ctx, widgetId).let { if (start < it.size) it.drop(start) else it }
    // kafelek ok. 72 dp; liczba kolumn/wierszy musi dzielić komórki klocka
    fun pick(cells: Int, size: Float): Int {
        val want = max(1f, size / g.dp(72f))
        return (1..cells).filter { cells % it == 0 }.minByOrNull { abs(it - want) } ?: 1
    }
    val cols = pick(b.w, w)
    val rows = pick(b.h, h)
    val tw = w / cols
    val th = h / rows
    val out = HashMap<Pair<Int, Int>, Tile>()
    var i = 0
    // pojedyncza ikona narzędzia/aplikacji: wygląda jak zwykła ikona — kafelek, a pod nim podpis (jak w launcherze)
    val single = list.size == 1 || (rows * cols == 1)
    if (single && list.isNotEmpty() && list[0].showLabel && list[0].label.isNotBlank() && w >= g.dp(40f) && h >= g.dp(48f)) {
        val t = list[0]
        val ls = g.dp(11.5f).coerceAtMost(h * 0.16f)
        val s = min(w * 0.78f, h - g.cap(ls) * 2.6f - g.dp(4f))
        val bx = x + (w - s) / 2
        val by = y + (h - s - g.cap(ls) * 2.4f) / 2
        val fill = if (t.color != 0) t.color else g.withAlpha(cfg.textColor, if (g.lum(cfg.bgColor) < 0.5f) 26 else 40)
        g.card(bx, by, s, s, fill, if (g.pixel) cfg.accentColor else null, if (g.pixel) 0f else s * (0.22f + cfg.radius * 0.03f))
        val iconS = s * 0.62f
        val fg = if (t.color != 0) (if (g.lum(t.color) > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt()) else cfg.textColor
        val appIcon = if (t.icon == "app") Tiles.appIcon(ctx, t.action) else null
        g.icon(ctx, t.icon, bx + (s - iconS) / 2, by + (s - iconS) / 2, iconS, if (t.color != 0) fg else cfg.accentColor, appIcon)
        val txt = g.ellipsize(t.label, ls, w - g.dp(2f))
        val ty = by + s + g.cap(ls) * 0.9f
        // cień pod podpisem, żeby był czytelny na każdej tapecie (jak podpisy ikon w launcherze)
        g.text(txt, x + w / 2 + g.dp(0.8f), ty + g.dp(0.8f), ls, 0x99000000.toInt(), Paint.Align.CENTER)
        g.text(txt, x + w / 2, ty, ls, 0xFFFFFFFF.toInt(), Paint.Align.CENTER)
        for (rr in 0 until b.h) for (cc in 0 until b.w) out[(b.x + cc) to (b.y + rr)] = t
        return out
    }
    for (r in 0 until rows) for (c in 0 until cols) {
        val t = list.getOrNull(i++) ?: continue
        val tx = x + c * tw
        val ty = y + r * th
        val gap = g.dp(3f)
        val s = min(tw, th) - 2 * gap
        val bx = tx + (tw - s) / 2
        val by = ty + (th - s) / 2
        val fill = if (t.color != 0) t.color else g.withAlpha(cfg.textColor, if (g.lum(cfg.bgColor) < 0.5f) 26 else 40)
        val on = t.action == "torch" && snap.torchOn
        g.card(bx, by, s, s, if (on) 0xFFFFE27A.toInt() else fill, if (g.pixel) cfg.accentColor else null, if (g.pixel) 0f else s * (0.12f + cfg.radius * 0.05f))
        val label = t.showLabel && t.label.isNotBlank() && s > g.dp(52f)
        val ls = min(g.dp(10f), s * 0.14f)
        val iconS = if (label) s * 0.5f else s * 0.62f
        val fg = if (t.color != 0) (if (g.lum(t.color) > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt()) else if (on) 0xFF3B2A4A.toInt() else cfg.textColor
        val iy = by + (if (label) s * 0.14f else (s - iconS) / 2)
        val appIcon = if (t.icon == "app") Tiles.appIcon(ctx, t.action) else null
        g.icon(ctx, t.icon, bx + (s - iconS) / 2, iy, iconS, if (t.color != 0) fg else cfg.accentColor, appIcon)
        if (label) g.text(g.ellipsize(t.label, ls, s - g.dp(6f)), bx + s / 2, by + s - g.cap(ls) - s * 0.1f, ls, fg, Paint.Align.CENTER)
        // komórki siatki pod tym kafelkiem
        for (rr in 0 until b.h / rows) for (cc in 0 until b.w / cols) out[(b.x + c * (b.w / cols) + cc) to (b.y + r * (b.h / rows) + rr)] = t
    }
    return out
}
