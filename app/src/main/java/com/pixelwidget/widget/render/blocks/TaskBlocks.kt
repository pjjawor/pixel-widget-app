package com.pixelwidget.widget.render.blocks

import android.graphics.Paint
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.render.Icons
import com.pixelwidget.widget.render.TextWrap
import com.pixelwidget.widget.render.opens
import com.pixelwidget.widget.render.sends
import java.text.SimpleDateFormat
import java.util.Date
import kotlin.math.max
import kotlin.math.min

// Zadania i notatki.

internal fun BlockScope.tasks() {
    val rows = tasksBlock()
    tapAll(opens { Screen.TODO.intent(ctx) })
    for ((r, key) in rows) tapRow(r, sends("task", key))
}

private fun BlockScope.checkbox(x: Float, y: Float, box: Float, done: Boolean) {
    val bw = max(1f, g.dp(1.3f))
    val bc = g.withAlpha(cfg.textColor, 190)
    if (g.pixel) {
        g.rect(x, y, box, bw, bc); g.rect(x, y + box - bw, box, bw, bc); g.rect(x, y, bw, box, bc); g.rect(x + box - bw, y, bw, box, bc)
        if (done) g.rect(x + bw, y + bw, box - 2 * bw, box - 2 * bw, cfg.accentColor)
    } else {
        if (done) g.card(x, y, box, box, cfg.accentColor, null, box * 0.3f)
        else g.card(x, y, box, box, android.graphics.Color.TRANSPARENT, bc, box * 0.3f)
        if (done) g.glyph(Icons.typeface(ctx), Icons.glyph(ctx, "check") ?: "", x + box / 2, y + box / 2, box * 0.9f,
            if (g.lum(cfg.accentColor) > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt())
    }
}

/** Zadania: nagłówek, potem lista z kratkami. Zwraca (wiersz siatki, klucz zadania). */
private fun BlockScope.tasksBlock(): List<Pair<Int, String>> {
    val items = TaskRepo.tasks(ctx)
    val google = TaskRepo.googleTasks(ctx) && TaskRepo.signedIn(ctx)
    val s = g.font(12f, h * 0.3f / g.capRatio(false))
    val done = items.count { it.done }
    g.icon(ctx, if (google) "mi:task_alt" else "mi:checklist", x, y - g.dp(1.5f), g.cap(s) + g.dp(3f), cfg.accentColor)
    // nagłówek nie może nachodzić na „+”
    val plusW = g.width("+", s * 1.25f) + g.dp(8f)
    val hx = x + g.cap(s) + g.dp(7f)
    val cnt = if (items.isNotEmpty()) "  ${items.size - done}" else ""
    val headTxt = (if (google) "Google Tasks" else "Zadania") + cnt
    g.text(if (g.width(headTxt, s) <= x + w - plusW - hx) headTxt else g.ellipsize(if (google) "Google$cnt" else "Zadania$cnt".trim(), s, x + w - plusW - hx), hx, y, s, cfg.accentColor)
    g.text("+", x + w, y, s * 1.25f, cfg.accentColor, Paint.Align.RIGHT)
    var cy = y + g.cap(s) + g.dp(11f)
    if (items.isEmpty()) {
        val lines = TextWrap.wrap({ t -> g.width(t, s) }, "Dotknij +, aby dodać", w, 2)
        for (l in lines) { if (cy + g.cap(s) > y + h + 1) break; g.text(l, x, cy, s, g.withAlpha(cfg.textColor, 170)); cy += g.cap(s) * 1.8f }
        return emptyList()
    }
    // odstęp między pozycjami: równo rozłożone, ale co najmniej ~22 dp na pozycję
    val rowH = max(g.cap(s) + g.dp(12f), min(g.dp(30f), grid.ch * 0.55f))
    val centers = ArrayList<Pair<Float, String>>()
    var i = 0
    while (i < items.size && cy + g.cap(s) <= y + h + 1) {
        val it = items[i]
        val box = g.cap(s) + g.dp(3f)
        checkbox(x, cy - g.dp(1.5f), box, it.done)
        val dueStr = if (it.due > 0 && !it.done) " · " + SimpleDateFormat("d.MM", g.locale).format(Date(it.due)) else ""
        g.text(g.ellipsize(it.title + dueStr, s, w - box - g.dp(26f)), x + box + g.dp(8f), cy, s,
            if (it.done) g.withAlpha(cfg.textColor, 165) else cfg.textColor, strike = it.done)
        centers.add(cy + g.cap(s) / 2 to it.key)
        cy += rowH
        i++
    }
    if (items.size > i) g.text("+${items.size - i}", x + w, cy - rowH, s * 0.9f, g.withAlpha(cfg.textColor, 150), Paint.Align.RIGHT)
    return rowsWithOneItem(centers)
}

internal fun BlockScope.notes() {
    val rows = notesBlock()
    tapAll(opens { Screen.NOTE.intent(ctx) })
    for ((r, idx) in rows) tapRow(r, opens {
        if (idx >= 0) Screen.NOTE.intent(ctx).putExtra(Extra.NOTE_INDEX, idx) else TaskRepo.openKeep(ctx) ?: Screen.NOTE.intent(ctx)
    })
}

/** Notatki: nagłówek + notatki (tytuł i początek treści). Zwraca (wiersz siatki, indeks notatki lokalnej albo -1). */
private fun BlockScope.notesBlock(): List<Pair<Int, Int>> {
    val google = TaskRepo.notesGoogle(ctx) && TaskRepo.signedIn(ctx)
    val keep = TaskRepo.notesKeep(ctx)
    val list = TaskRepo.notes(ctx)
    val s = g.font(12f, h * 0.3f / g.capRatio(false))
    g.icon(ctx, "mi:sticky_note_2", x, y - g.dp(1.5f), g.cap(s) + g.dp(3f), cfg.accentColor)
    val src = listOfNotNull(if (google) "Tasks" else null, if (keep) "Keep" else null).joinToString(" + ")
    g.text(g.ellipsize("Notatki" + if (src.isNotEmpty()) " · $src" else "", s, w - g.dp(30f)), x + g.cap(s) + g.dp(7f), y, s, cfg.accentColor)
    g.text("+", x + w, y, s * 1.25f, cfg.accentColor, Paint.Align.RIGHT)
    var cy = y + g.cap(s) + g.dp(11f)
    if (list.isEmpty()) {
        if (cy + g.cap(s) <= y + h + 1) g.text(g.ellipsize(if (keep) "Dotknij +: notatka trafi do Keep" else "Dotknij +, aby napisać", s, w), x, cy, s, g.withAlpha(cfg.textColor, 170))
        return emptyList()
    }
    val centers = ArrayList<Pair<Float, Int>>()
    for (n in list) {
        val body = n.notes.replace('\n', ' ')
        val two = body.isNotBlank()
        val need = g.cap(s) + (if (two) g.cap(s) * 0.88f + g.dp(6f) else 0f)
        if (cy + need > y + h + 1) break
        g.rect(x, cy - g.dp(1f), max(1f, g.dp(2.5f)), need + g.dp(2f), g.withAlpha(cfg.accent2Color, 200))
        g.text(g.ellipsize(n.title, s, w - g.dp(9f)), x + g.dp(8f), cy, s, cfg.textColor)
        if (two) g.text(g.ellipsize(body, s * 0.88f, w - g.dp(9f)), x + g.dp(8f), cy + g.cap(s) + g.dp(6f), s * 0.88f, g.withAlpha(cfg.textColor, 160))
        centers.add(cy + need / 2 to if (n.key.startsWith("n:")) n.key.removePrefix("n:").toInt() else -1)
        cy += need + g.dp(12f)
    }
    return rowsWithOneItem(centers)
}
