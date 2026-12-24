package com.pixelwidget.widget.render.blocks

import android.graphics.Paint
import com.pixelwidget.data.news.NewsItem
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.domain.Today
import com.pixelwidget.nav.Nav
import com.pixelwidget.widget.render.TextWrap
import com.pixelwidget.widget.render.opens
import kotlin.math.max

// Informacje z internetu i „Dziś”: nagłówki, kursy walut, najważniejsze zdania.

/** Cały obszar nagłówka (wszystkie jego linie) otwiera tę wiadomość. */
internal fun BlockScope.news(local: Boolean) {
    val shown = newsBlock(local)
    val tab = if (local) 1 else 0
    tapAll(opens { Nav.news(ctx, tab = tab) })
    for (r in rows()) {
        val cy = (r + 0.5f) * grid.ch
        val item = shown.firstOrNull { cy >= it.top - g.dp(4f) && cy <= it.bottom + g.dp(4f) }?.item ?: continue
        tapRow(r, opens { Nav.news(ctx, item, tab) })
    }
}

/** Nagłówki wiadomości; zwraca (środek wiersza, link). */
private class NewsRow(val top: Float, val bottom: Float, val item: NewsItem)

private fun BlockScope.newsBlock(local: Boolean): List<NewsRow> {
    val ts = g.font(10.5f, h * 0.1f / g.capRatio(false))
    g.icon(ctx, "mi:newspaper", x, y - g.dp(1.5f), g.cap(ts) + g.dp(3f), cfg.accentColor)
    val key = if (local) "local" else "news"
    // nagłówek: tytuł + kiedy pobrano (po prawej, przygaszone)
    val fetched = NewsRepository.lastFetch(ctx, key)
    val now = System.currentTimeMillis()
    val ageTxt = if (fetched > 0L) NewsRepository.ago(fetched, now) else ""
    val aw = if (ageTxt.isNotEmpty()) g.width(ageTxt, ts * 0.9f) else 0f
    val tx = x + g.cap(ts) + g.dp(8f)
    g.text(g.ellipsize(if (local) "Poznań i okolice" else "Wiadomości", ts, w - (tx - x) - aw - g.dp(8f)), tx, y, ts, cfg.accentColor)
    if (ageTxt.isNotEmpty() && aw < w * 0.45f) g.text(ageTxt, x + w, y + (g.cap(ts) - g.cap(ts * 0.9f)), ts * 0.9f, g.withAlpha(cfg.textColor, 140), Paint.Align.RIGHT)
    val items = NewsRepository.widgetItems(ctx, local)
    var cy = y + g.cap(ts) + g.dp(10f)
    val out = ArrayList<NewsRow>()
    if (items.isEmpty()) {
        val err = NewsRepository.lastError(ctx, key)
        val msg = when {
            err != null && fetched == 0L -> "Brak połączenia — spróbuję za chwilę"
            else -> if (local) "Pobieram wiadomości z Poznania…" else "Pobieram nagłówki…"
        }
        val ms = g.font(12f, h * 0.09f / g.capRatio(false))
        if (err == null || fetched > 0L) { g.skeleton(x, cy, w, y + h - cy, 4, cfg.textColor); return out }
        for (l in TextWrap.wrap({ t -> g.width(t, ms) }, msg, w, 2)) { g.text(l, x, cy, ms, g.withAlpha(cfg.textColor, 200)); cy += g.cap(ms) * 1.8f }
        return out
    }
    val s = g.font(12f, h * 0.09f / g.capRatio(false))
    val lineH = g.cap(s) * 1.7f
    val meta = NewsRepository.wMeta(ctx)
    val ms = s * 0.78f
    val maxL = NewsRepository.wLines(ctx)
    for (item in items) {
        if (cy + g.cap(s) > y + h) break
        // ile linii się zmieści (ostatni nagłówek może być krótszy, ale nigdy nie wychodzi poza klocek)
        var fit = 1
        while (fit < maxL && cy + lineH * fit + g.cap(s) <= y + h) fit++
        val lines = TextWrap.wrap({ str -> g.width(str, s) }, item.text, w - g.dp(9f), fit)
        val metaTxt = if (meta) listOf(item.source, NewsRepository.ago(item.at, now)).filter { it.isNotEmpty() }.joinToString(" · ") else ""
        val textBottom = cy + lineH * (lines.size - 1) + g.cap(s)
        val showMeta = metaTxt.isNotEmpty() && textBottom + g.dp(5f) + g.cap(ms) <= y + h
        val barH = (if (showMeta) textBottom + g.dp(5f) + g.cap(ms) else textBottom) - cy + g.dp(2f)
        g.rect(x, cy - g.dp(1f), max(1f, g.dp(2.5f)), barH, g.withAlpha(cfg.accent2Color, 200))
        var ly = cy
        for (l in lines) { g.text(l, x + g.dp(8f), ly, s, cfg.textColor); ly += lineH }
        if (showMeta) g.text(g.ellipsize(metaTxt, ms, w - g.dp(9f)), x + g.dp(8f), textBottom + g.dp(5f), ms, g.withAlpha(cfg.textColor, 150))
        out += NewsRow(cy, cy + barH, item)
        cy += barH + g.dp(7f)
    }
    return out
}

/** „Dziś”: najprostsze informacje, jedna pod drugą; zawijane, nigdy nie wychodzą poza klocek. */
internal fun BlockScope.today() {
    val ts = g.font(10.5f, h * 0.12f / g.capRatio(false)); val s = g.font(13f, h * 0.13f / g.capRatio(false))
    var cy = y
    if (h >= g.cap(ts) + g.dp(9f) + g.cap(s) * 3.2f) { g.text("Dziś", x, y, ts, cfg.accentColor); cy += g.cap(ts) + g.dp(9f) }
    val list = Today.lines(ctx, snap, widget = true)
    if (list.isEmpty()) { g.skeleton(x, cy, w, y + h - cy, 3, cfg.textColor); return }
    val ic = g.cap(s) + g.dp(5f); val tx = x + ic + g.dp(6f); val lh = g.cap(s) * 1.7f
    for (l in list) {
        val fit = ((y + h - cy - g.cap(s)) / lh).toInt() + 1
        if (cy + g.cap(s) > y + h || fit < 1) break
        val lines = TextWrap.wrap({ t -> g.width(t, s) }, l.short.ifEmpty { l.text }, w - (tx - x), fit.coerceAtMost(2))
        g.icon(ctx, "mi:" + l.icon, x, cy - g.dp(2.5f), ic, if (l.urgent) cfg.accentColor else cfg.accent2Color)
        for (q in lines) { g.text(q, tx, cy, s, cfg.textColor); cy += lh }
        cy += g.dp(4f)
    }
}

internal fun BlockScope.rates() {
    val ts = g.font(10.5f, h * 0.14f / g.capRatio(false))
    g.text("Kursy NBP", x, y, ts, cfg.accentColor)
    val r = NewsRepository.rates(ctx)
    var cy = y + g.cap(ts) + g.dp(10f)
    if (r.isEmpty()) {
        if (NewsRepository.lastError(ctx, "rates") == null) g.skeleton(x, cy, w, y + h - cy, 3, cfg.textColor)
        else g.text(g.ellipsize("Brak połączenia — spróbuję później", ts, w), x, cy, ts, g.withAlpha(cfg.textColor, 200))
        return
    }
    val s = g.font(13f, (y + h - cy) / r.size * 0.55f / g.capRatio(false))
    for (item in r) {
        if (cy + g.cap(s) > y + h) break
        val col = when { item.text.endsWith("▲") -> okCol; item.text.endsWith("▼") -> badCol; else -> cfg.textColor }
        g.text(g.ellipsize(item.text, s, w), x, cy, s, col)
        cy += g.cap(s) * 1.9f
    }
}
