package com.pixelwidget.widget.render.blocks

import android.graphics.RectF
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.TalkPrefs
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.domain.mochi.MochiState
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.domain.mochi.Talk
import com.pixelwidget.nav.Nav
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.render.Px
import com.pixelwidget.widget.render.TextWrap
import com.pixelwidget.widget.render.opens
import com.pixelwidget.widget.render.sends
import kotlin.math.max
import kotlin.math.min

// Pokój Mochi i jej dymek.

/** Pokój Mochi: ściana, okno z pogodą, podłoga (Mochi i miska są w klatkach animacji). */
fun mochiRoom(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
    g.card(x, y, w, h, g.withAlpha(cfg.accent2Color, 38), if (g.pixel) g.withAlpha(cfg.accentColor, 170) else null, if (g.pixel) 0f else g.dp(4f + cfg.radius * 6f))
    val floorY = y + h - g.dp(10f)
    g.rect(x + g.dp(3f), floorY, w - g.dp(6f), max(1f, g.dp(2f)), g.withAlpha(cfg.accentColor, 120))
    val ws = min(w * 0.2f, h * 0.24f)
    val wx = x + w - ws - g.dp(10f)
    val wy = y + h * 0.40f
    val day = snap.weather?.isDay ?: true
    g.rect(wx - 1, wy - 1, ws + 2, ws + 2, cfg.accentColor)
    g.rect(wx, wy, ws, ws, if (day) 0xFF8FC9FF.toInt() else 0xFF1B1840.toInt())
    if (snap.weather != null) g.weatherIcon(snap.weather.code, day, wx + ws * 0.1f, wy + ws * 0.1f, ws * 0.8f, fx = true)
    g.rect(wx + ws / 2 - 0.5f, wy, 1f, ws, g.withAlpha(cfg.accentColor, 200))
    g.rect(wx, wy + ws / 2 - 0.5f, ws, 1f, g.withAlpha(cfg.accentColor, 200))
}

/** Pokój; dotknięcie głaszcze, prawy dolny róg karmi, lewy otwiera pełny pokój. Mochi wchodzi jako osobne klatki. */
internal fun BlockScope.mochi(): RectF {
    mochiRoom(g, cfg, snap, card.left, card.top, card.width(), card.height())
    tapAll(sends(TapAction.PET))
    tapCell(b.x + b.w - 1, b.y + b.h - 1, sends("feed"))
    if (b.w >= 2 * Layouts.FINE) tapCell(b.x, b.y + b.h - 1, opens { Screen.MOCHI_ROOM.intent(ctx) })
    return RectF(card.left * g.scale, card.top * g.scale, card.right * g.scale, card.bottom * g.scale)
}

/** Dotknięcie wypowiedzi: pełna treść ze źródłem (tam też „Następny temat”). */
internal fun BlockScope.talk() {
    val shown = talkBlock()
    tapAll(opens { Nav.talk(ctx, shown) })
}

/** Dymek Mochi: temat (mała linijka) i wypowiedź zawinięta w tyle wierszy, ile się zmieści. */
private fun BlockScope.talkBlock(): Talk? {
    val t = MochiTalk.current(ctx, cfg, snap)
    val ts = g.font(10f, h * 0.2f / g.capRatio(false))
    val head = "♥ " + (t?.title?.takeIf { it.isNotBlank() } ?: MochiState.load(ctx).name)
    g.text(g.ellipsize(head, ts, w), x, y, ts, cfg.accentColor)
    val top = y + g.cap(ts) + g.dp(8f)
    val text = t?.text ?: if (TalkPrefs.on(ctx)) "Mochi myśli, co powiedzieć…" else "Mochi milczy (włącz „Mochi mówi” w ustawieniach)."
    var s = g.font(13f, (y + h - top) * 0.5f / g.capRatio(false))
    var lines: List<String>
    while (true) {
        val lineH = g.cap(s) * 1.75f
        val maxLines = max(1, ((y + h - top + g.cap(s) * 0.75f) / lineH).toInt())
        lines = TextWrap.wrap({ str -> g.width(str, s) }, text, w, maxLines)
        if (lines.isEmpty() || !lines.last().endsWith("…") || s <= g.dp(10f)) break
        s = max(g.dp(10f), s - g.dp(0.5f))
    }
    var cy = top
    for (l in lines) { g.text(l, x, cy, s, cfg.textColor); cy += g.cap(s) * 1.75f }
    return t
}
