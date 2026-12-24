package com.pixelwidget.widget.render.clock

import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.widget.render.RenderDebug
import kotlin.math.max

// Urządzenia Bluetooth pod baterią telefonu (słuchawki, zegarek…).

/** Krótka nazwa akcesorium: całość, jeśli krótka; inaczej pierwsze słowo albo obcięcie. */
private fun shortName(n: String, max: Int): String {
    val t = n.trim()
    if (t.length <= max) return t
    val first = t.split(' ', '-', '_').firstOrNull { it.isNotBlank() } ?: t
    return if (first.length <= max) first else first.take(max - 1) + "…"
}

private fun ClockScene.levelColor(lvl: Int): Int = when {
    lvl < 0 -> withAlpha(cfg.textColor, 140)
    lvl <= 15 -> 0xFFFF4D5E.toInt()
    lvl <= 30 -> 0xFFFFC043.toInt()
    else -> cfg.textColor
}

/** Wiersz akcesoriów: ikona rodzaju urządzenia, (nazwa, jeśli się mieści) i procent. */
internal fun ClockScene.drawAccessories(acc: List<BtBattery.Dev>, x: Float, y: Float, w: Float, cs: Float) {
    val iconW = if (pixel) 7f else cs * 1.05f
    val rowH = max(cap(cs), if (pixel) 7f else cs)
    val sp = if (pixel) 2f else cs * 0.3f
    val pcts = acc.map { if (it.level >= 0) "${it.level}%" else "—" }
    fun need(names: List<String>, n: Int): Float {
        var s = 0f
        for (i in 0 until n) s += iconW + 2f * u + (if (names[i].isEmpty()) 0f else width(names[i], cs) + sp) + width(pcts[i], cs)
        return s + 6f * u * (n - 1)
    }
    val none = acc.map { "" }
    if (need(none, 1) > w) { RenderDebug.accShown = 0; return }
    val variants = listOf(acc.map { shortName(it.name, 14) }, acc.map { shortName(it.name, 8) }, none)
    var names = variants.firstOrNull { need(it, acc.size) <= w } ?: none
    var n = acc.size
    while (n > 1 && need(names, n) > w) n--
    if (need(names, n) > w) names = none
    RenderDebug.accShown = n
    var ax = x
    val ty = y + (rowH - cap(cs)) / 2f
    val dim = withAlpha(cfg.textColor, 175)
    for (i in 0 until n) {
        val d = acc[i]
        drawDevIcon(d.kind, ax, y, rowH, cs, withAlpha(cfg.textColor, 225))
        ax += iconW + 2f * u
        if (names[i].isNotEmpty()) ax += text(names[i], ax, ty, cs, dim) + sp
        ax += text(pcts[i], ax, ty, cs, levelColor(d.level)) + 6f * u
    }
}

