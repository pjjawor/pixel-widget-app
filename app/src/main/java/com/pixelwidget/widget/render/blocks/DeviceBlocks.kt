package com.pixelwidget.widget.render.blocks

import android.content.Intent
import android.graphics.Paint
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.widget.render.CellFn
import com.pixelwidget.widget.render.opens
import com.pixelwidget.widget.render.sends
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

// Telefon: statystyki, baterie, muzyka.

internal fun BlockScope.stats() {
    val s = g.font(11f, h * 0.12f / g.capRatio(false) + g.dp(4f))
    val barH = max(g.dp(5f), if (g.pixel) 3f else 0f)
    val rowH = g.cap(s) + g.dp(4f) + barH + g.dp(7f)
    var cy = y
    fun row(label: String, frac: Float, color: Int) {
        if (cy + rowH - g.dp(6f) > y + h) return
        g.text(g.ellipsize(label, s, w), x, cy, s, cfg.textColor)
        g.bar(x, cy + g.cap(s) + g.dp(4f), w, barH, frac, color)
        cy += rowH
    }
    val cal = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
    if (snap.battery >= 0) row("Bateria ${snap.battery}%" + if (snap.charging) " ⚡" else "", snap.battery / 100f, batColor(snap.battery, snap.charging))
    if (snap.steps >= 0) row(String.format(g.locale, "Kroki %,d", snap.steps).replace(',', ' '), snap.steps / 10000f, okCol)
    if (snap.screenMin >= 0) row("Ekran ${snap.screenMin / 60}h ${snap.screenMin % 60}m", snap.screenMin / 300f, if (snap.screenMin > 240) 0xFFFF9F43.toInt() else cfg.accent2Color)
    val minOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    row("Dzień ${minOfDay * 100 / 1440}%", minOfDay / 1440f, cfg.accent2Color)
    if (cy + g.cap(s) <= y + h) {
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val toWeekend = when (dow) { Calendar.SATURDAY, Calendar.SUNDAY -> 0; else -> Calendar.SATURDAY - dow }
        g.text(g.ellipsize("tydz. ${cal.get(Calendar.WEEK_OF_YEAR)}" + if (toWeekend == 0) " · weekend ♥" else " · weekend za $toWeekend", s, w), x, cy, s, g.withAlpha(cfg.textColor, 180))
    }
}

private fun BlockScope.batColor(lvl: Int, charging: Boolean) = when {
    charging -> 0xFF50E3A4.toInt()
    lvl in 0..15 -> 0xFFFF4D5E.toInt()
    lvl in 16..30 -> 0xFFFFC043.toInt()
    else -> cfg.accentColor
}

/** Baterie: telefon i połączone urządzenia Bluetooth. */
internal fun BlockScope.battery() {
    val devs = ArrayList<Triple<String, String, Int>>()
    devs.add(Triple("mi:smartphone", "Telefon" + if (snap.charging) " ⚡" else "", snap.battery))
    for (d in BtBattery.devices(ctx)) devs.add(Triple(when (d.kind) {
        "headphones" -> "mi:headphones"; "watch" -> "mi:watch"; "mouse" -> "mi:mouse"; "computer" -> "mi:laptop"; else -> "mi:bluetooth"
    }, d.name, d.level))
    val n = devs.size
    val wide = w > g.dp(150f) && h < g.dp(90f) && n > 1
    if (wide) {
        // obok siebie: ikona, procent, pasek
        val colW = w / n
        val s = g.font(11f, h * 0.2f / g.capRatio(false))
        for ((i, d) in devs.withIndex()) {
            val cx = x + colW * i
            val ic = min(h * 0.38f, colW * 0.4f)
            g.icon(ctx, d.first, cx + (colW - ic) / 2, y, ic, cfg.textColor)
            val pct = if (d.third >= 0) "${d.third}%" else "—"
            g.text(pct, cx + colW / 2, y + ic + g.dp(5f), s, cfg.textColor, Paint.Align.CENTER, big = true)
            g.bar(cx + colW * 0.15f, y + ic + g.cap(s) + g.dp(10f), colW * 0.7f, max(g.dp(4f), 2f), max(0, d.third) / 100f, batColor(d.third, false))
        }
    } else {
        val hintH = if (devs.size == 1 && !BtBattery.allowed(ctx) && h > g.dp(70f)) g.dp(18f) else 0f
        val avail = h - hintH
        val rowH = min(avail / max(1, min(n, 4)), g.dp(46f))
        val s = g.font(11.5f, rowH * 0.36f / g.capRatio(false))
        val top0 = y + (avail - rowH * min(n, 4)) / 2
        for ((i, d) in devs.take(4).withIndex()) {
            val top = top0 + rowH * i
            val ic = min(rowH * 0.62f, g.dp(22f))
            g.icon(ctx, d.first, x, top + (rowH - ic) / 2 - g.dp(2f), ic, cfg.textColor)
            val tx = x + ic + g.dp(7f)
            val pct = if (d.third >= 0) "${d.third}%" else "—"
            g.text(pct, x + w, top + g.dp(2f), s, cfg.textColor, Paint.Align.RIGHT, big = true)
            g.text(g.ellipsize(d.second, s, w - (tx - x) - g.width(pct, s, true) - g.dp(6f)), tx, top + g.dp(2f), s, g.withAlpha(cfg.textColor, 200))
            g.bar(tx, top + g.cap(s) + g.dp(7f), x + w - tx, max(g.dp(4f), 2f), max(0, d.third) / 100f, batColor(d.third, i == 0 && snap.charging))
        }
    }
    if (devs.size == 1 && !BtBattery.allowed(ctx) && h > g.dp(70f))
        g.text(g.ellipsize("Dotknij, by pokazać słuchawki i zegarek", g.dp(10f), w), x, y + h - g.cap(g.dp(10f)), g.dp(10f), g.withAlpha(cfg.textColor, 160))
}

/** Przyciski odtwarzacza w swoich kolumnach, reszta klocka otwiera aplikację z muzyką. */
internal fun BlockScope.music() {
    val buttons = musicBlock()
    tapAll(opens {
        val m = snap.media
        when {
            m == null && snap.mediaDeclared && !snap.mediaAllowed -> Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            m != null && m.pkg.isNotEmpty() -> ctx.packageManager.getLaunchIntentForPackage(m.pkg)
            else -> null
        } ?: Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
    })
    val actions = HashMap<String, CellFn>()
    for ((col, what) in buttons) {
        val f = actions.getOrPut(what) { sends("media", what) }
        // ujemna kolumna = tylko dolne wiersze (przyciski pod okładką)
        if (col >= 0) rows().forEach { tapCell(col, it, f) }
        else (b.y + b.h - max(1, b.h / 3) until b.y + b.h).forEach { tapCell(-col - 1, it, f) }
    }
}

/** Muzyka: okładka, tytuł i przyciski w kolumnach siatki. Zwraca (kolumna siatki, akcja). */
private fun BlockScope.musicBlock(): List<Pair<Int, String>> {
    val m = snap.media
    val F = Layouts.FINE
    val bwc = max(1, b.w / F)   // szerokość w dużych polach
    val tallCheck = h > g.dp(70f)
    val btn = when {
        bwc == 1 -> listOf("play")
        bwc == 2 -> listOf("play", "next")
        bwc == 3 && !tallCheck -> listOf("play", "next")
        bwc >= 4 && !tallCheck -> listOf("play", "next")
        else -> listOf("prev", "play", "next")
    }
    // każdy przycisk zajmuje jedno duże pole (F kratek)
    val bcols = min(b.w, btn.size * F)
    val per = max(1, bcols / btn.size)
    val firstBtnCol = b.x + b.w - per * btn.size
    val textRight = firstBtnCol * grid.cw - g.dp(4f)
    val tall = h > g.dp(70f)
    val art = if (bwc >= 2) min(h, if (tall) h * 0.62f else h) else 0f
    if (art > 0f) {
        if (m?.art != null) g.image(m.art, x, y, art, art)
        else {
            g.card(x, y, art, art, g.withAlpha(cfg.accent2Color, 90), null, g.dp(6f))
            g.icon(ctx, "mi:music_note", x + art * 0.2f, y + art * 0.2f, art * 0.6f, cfg.textColor)
        }
    }
    val (t1, t2) = when {
        m != null -> m.title to (if (m.artist.isNotEmpty()) m.artist else if (m.playing) "gra" else "pauza")
        snap.mediaDeclared && !snap.mediaAllowed -> "Muzyka" to "dotknij, by dać dostęp"
        else -> "Nic nie gra" to "dotknij, by otworzyć odtwarzacz"
    }
    val s = g.font(12f, h * 0.25f / g.capRatio(false))
    if (bwc >= 2) {
        val tx = x + art + g.dp(8f)
        val tw = (if (!tall) textRight else x + w) - tx
        val ty = if (tall) y + g.dp(2f) else y + (h - g.cap(s) * 2 - g.dp(6f)) / 2
        g.text(g.ellipsize(t1, s, tw), tx, ty, s, cfg.textColor)
        g.text(g.ellipsize(t2, s * 0.9f, tw), tx, ty + g.cap(s) + g.dp(6f), s * 0.9f, g.withAlpha(cfg.textColor, 170))
    }
    // przyciski
    val by = if (tall && bwc >= 2) y + art + (h - art) / 2 else y + h / 2
    val bs = min(g.dp(9f), min(grid.cw * per * 0.22f, (if (tall) h - art else h) * 0.3f))
    val col = cfg.accentColor
    for ((i, what) in btn.withIndex()) {
        val c0 = firstBtnCol + i * per
        val cx = if (tall && bwc >= 2) x + w * (i + 0.5f) / btn.size else (c0 + per / 2f) * grid.cw
        when (what) {
            "prev" -> { g.triangle(cx + bs * 0.2f, by, bs, -1, col); g.rect(cx - bs * 0.9f, by - bs, max(1f, bs * 0.3f), bs * 2, col) }
            "play" -> if (m?.playing == true) {
                g.rect(cx - bs * 0.7f, by - bs, bs * 0.5f, bs * 2, col); g.rect(cx + bs * 0.2f, by - bs, bs * 0.5f, bs * 2, col)
            } else g.triangle(cx, by, bs, 1, col)
            "next" -> { g.triangle(cx - bs * 0.2f, by, bs, 1, col); g.rect(cx + bs * 0.6f, by - bs, max(1f, bs * 0.3f), bs * 2, col) }
        }
    }
    if (tall && bwc >= 2) {
        // przyciski w dolnym pasie: dolne wiersze siatki dzielone na trzy części
        val out = ArrayList<Pair<Int, String>>()
        for (c in b.x until b.x + b.w) {
            val third = (((c - b.x) + 0.5f) / b.w * btn.size).toInt().coerceIn(0, btn.size - 1)
            out.add(-(c + 1) to btn[third])   // ujemna kolumna = tylko dolne wiersze
        }
        return out
    }
    return btn.flatMapIndexed { i, wh -> (0 until per).map { k -> (firstBtnCol + i * per + k) to wh } }
}
