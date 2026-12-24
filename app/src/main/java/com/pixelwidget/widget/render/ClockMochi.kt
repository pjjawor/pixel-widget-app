package com.pixelwidget.widget.render

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.news.NewsItem
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.domain.mochi.MochiBrain
import com.pixelwidget.domain.mochi.MochiScene
import com.pixelwidget.domain.mochi.Talk
import com.pixelwidget.nav.Nav
import com.pixelwidget.widget.Actions
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Widget „Zegar z Mochi”: zwykły widget zegara (natywna godzina, pogoda, bateria, budzik, strefy dotyku)
 * z wydzielonym miejscem na animowaną Mochi i jej dymek z wypowiedzią.
 */
object ClockMochi {

    class Out(
        val bitmap: Bitmap,
        val clock: ClockPlacement?,
        /** prostokąt klatek Mochi (px bitmapy) */
        val mochiRect: RectF?,
        val frames: List<Bitmap>,
        val intervalMs: Int,
        val scene: MochiScene?,
        val talk: Talk?,
        /** strefy dotyku od najważniejszej: prostokąt (px bitmapy) → akcja */
        val zones: List<Pair<RectF, CellFn>>,
    )

    /** Rzeczywiste położenie Mochi: right, left, bottom, bottom_left. */
    fun resolvePos(cfg: Config, wPx: Int, hPx: Int): String = when (cfg.mochiPos) {
        "right", "left", "bottom", "bottom_left", "top", "top_left" -> cfg.mochiPos
        // dymek na dole zostawia zegarowi całą szerokość; z boku tylko na bardzo płaskim widgecie (np. 4×1)
        else -> if (hPx > wPx * 0.40f) (if (cfg.clockRight) "bottom_left" else "bottom") else if (cfg.clockRight) "left" else "right"
    }

    val POSITIONS = listOf(
        "auto" to "Automatycznie (na dole; z boku na płaskim widgecie)",
        "right" to "Z prawej strony",
        "left" to "Z lewej strony",
        "bottom" to "Na dole, Mochi z prawej (szeroki dymek)",
        "bottom_left" to "Na dole, Mochi z lewej (szeroki dymek)",
        "top" to "Na górze, Mochi z prawej (szeroki dymek)",
        "top_left" to "Na górze, Mochi z lewej (szeroki dymek)",
    )
    val STACKS = listOf(
        "" to "Obok siebie",
        "below" to "Pogoda pod zegarem",
        "above" to "Pogoda nad zegarem",
    )
    val ALIGNS = listOf("top" to "U góry", "center" to "Pośrodku", "bottom" to "Na dole")

    /** Gotowe układy (jednym dotknięciem): nazwa → ustawienia. */
    class LayoutPreset(val name: String, val apply: (Config) -> Unit)
    val PRESETS = listOf(
        LayoutPreset("Klasyczny: zegar z lewej, pogoda z prawej, Mochi na dole") { it.mochiPos = "bottom"; it.stack = ""; it.clockRight = false; it.clockAlign = "center"; it.mochiSize = 34 },
        LayoutPreset("Lustro: pogoda z lewej, zegar z prawej, Mochi na dole z lewej") { it.mochiPos = "bottom_left"; it.stack = ""; it.clockRight = true; it.clockAlign = "center"; it.mochiSize = 34 },
        LayoutPreset("Mochi na górze, pod nią zegar i pogoda") { it.mochiPos = "top"; it.stack = ""; it.clockRight = false; it.clockAlign = "top"; it.mochiSize = 34 },
        LayoutPreset("Zegar na górze, pod nim pogoda, Mochi na dole") { it.mochiPos = "bottom"; it.stack = "below"; it.clockAlign = "center"; it.mochiSize = 30 },
        LayoutPreset("Pogoda na górze, zegar pod nią, Mochi na dole") { it.mochiPos = "bottom"; it.stack = "above"; it.clockAlign = "center"; it.mochiSize = 30 },
        LayoutPreset("Mochi z boku (płaski widget)") { it.mochiPos = "right"; it.stack = ""; it.clockRight = false; it.clockAlign = "center"; it.mochiSize = 30 },
        LayoutPreset("Duży zegar, mała Mochi") { it.mochiPos = "bottom"; it.stack = "below"; it.clockAlign = "top"; it.mochiSize = 24; it.clockScale = 120 },
    )
    val BUBBLES = listOf("white" to "Dymek komiksowy (biały)", "theme" to "Dymek w kolorach motywu", "off" to "Bez dymka (sama Mochi)")

    private fun cfgAction(a: String): CellFn = { ctx, id, slot -> Actions.pending(ctx, a, id, slot) }

    fun render(ctx: Context, cfg: Config, snap: Snapshot, wPx: Int, hPx: Int, density: Float, nativeClock: Boolean, animate: Boolean): Out {
        val zoom = cfg.uiScale / 100f
        val pos = resolvePos(cfg, wPx, hPx)
        val side = pos == "right" || pos == "left"
        val topBand = pos == "top" || pos == "top_left"
        val edge = 7f * density
        val frac = cfg.mochiSize.coerceIn(18, 55) / 100f
        // miejsce na Mochi i dymek
        val reserve: RectF
        val area: RectF
        if (side) {
            val stripW = wPx * frac
            reserve = if (pos == "right") RectF(0f, 0f, stripW, 0f) else RectF(stripW, 0f, 0f, 0f)
            area = if (pos == "right") RectF(wPx - stripW, edge, wPx - edge, hPx - edge) else RectF(edge, edge, stripW, hPx - edge)
        } else {
            val bandH = hPx * frac
            if (topBand) {
                reserve = RectF(0f, bandH, 0f, 0f)
                area = RectF(edge * 1.4f, edge, wPx - edge * 1.4f, bandH)
            } else {
                reserve = RectF(0f, 0f, 0f, bandH)
                area = RectF(edge * 1.4f, hPx - bandH, wPx - edge * 1.4f, hPx - edge)
            }
        }
        val r = Renderer.renderFull(ctx, cfg, snap, wPx, hPx, density, nativeClock, reserve)
        val bmp = if (r.bitmap.isMutable) r.bitmap else r.bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(bmp)

        // Mochi: pudełko na klatki
        val box: RectF = if (side) {
            val bh = min(area.height() * 0.62f, area.width() * 1.3f)
            RectF(area.left, area.bottom - bh, area.right, area.bottom)
        } else {
            // pudełko sięga ponad pas dymka (wolne miejsce pod pogodą), żeby Mochi była duża; rysuje się przy dolnej krawędzi
            // na górze Mochi mieści się w swoim pasie (pod nią jest zegar)
            val bh = if (topBand) area.height() else min(area.height() * 1.75f, hPx * 0.62f)
            // szeroki kawałek podłogi: Mochi ma gdzie chodzić
            val bw = max(min(area.height() * 1.25f, area.width() * 0.3f), area.width() * 0.38f)
            if (pos == "bottom" || pos == "top") RectF(area.right - bw, area.bottom - bh, area.right, area.bottom)
            else RectF(area.left, area.bottom - bh, area.left + bw, area.bottom)
        }
        val k = max(2, min(box.height().toInt() / 50, box.width().toInt() / 44))
        val mochiCx = box.left + (box.width() / k * 0.46f).roundToInt() * k
        val headTop = box.bottom - 4 * k - 31 * k

        val (scene0, talk) = MochiBrain.decideFull(ctx, cfg, snap)
        val text = talk?.text ?: scene0.bubble
        // dymek rysujemy sami (szeroki, wielowierszowy), klatki bez dymka
        val scene = MochiScene(scene0.anim, null, scene0.fx, scene0.intervalMs, scene0.base)
        var bubbleRect: RectF? = null
        if (cfg.bubbleStyle != "off" && !text.isNullOrBlank()) {
            val gearPad = if (cfg.showGear && (pos == "right" || !side)) 18f * density else 0f
            val title = talk?.title?.takeIf { it.isNotBlank() } ?: ""
            bubbleRect = if (side) {
                val top = area.top + (if (pos == "right") gearPad else 0f)
                val rect = RectF(area.left, top, area.right, max(top + 30f * density, headTop - 7f * density))
                drawBubble(ctx, c, cfg, rect, "down", mochiCx, title, text, density, zoom, alignEnd = false, more = talk != null)
            } else {
                // dymek kończy się tam, gdzie zaczyna się podłoga Mochi (Mochi chodzi i nie może na niego wchodzić)
                val mochiRight = pos == "bottom" || pos == "top"
                val rect = if (mochiRight) RectF(area.left, area.top + 2f * density, max(area.left + 60f * density, box.left + 2f * density), area.bottom)
                else RectF(min(area.right - 60f * density, box.right - 2f * density), area.top + 2f * density, area.right, area.bottom)
                drawBubble(ctx, c, cfg, rect, if (mochiRight) "right" else "left", box.bottom - 22f * k, title, text, density, zoom, alignEnd = mochiRight, more = talk != null)
            }
        }

        var frames: List<Bitmap> = emptyList()
        var interval = 0
        if (cfg.showMascot) {
            frames = MochiFrames.render(ctx, cfg, snap, scene, box.width().roundToInt(), box.height().roundToInt(), density, false)
            interval = scene.intervalMs
            if (!animate && frames.isNotEmpty()) {
                c.drawBitmap(frames[0], null, box, Paint().apply { isFilterBitmap = false })
                frames = emptyList()
            }
        }

        // strefy dotyku
        val zones = ArrayList<Pair<RectF, CellFn>>()
        bubbleRect?.let { br ->
            val link = talk?.link ?: ""
            val f: CellFn = when {
                cfg.tapBubble == "next" -> { cx, id, slot -> Actions.broadcast(cx, "talk_next", id, slot) }
                cfg.tapBubble == "link" && talk != null && (talk.cat == "news" || talk.cat == "poznan") -> { cx, id, slot -> Actions.activity(cx, Nav.news(cx, NewsItem(talk.text, "", link, talk.detail, talk.source)), id, slot) }
                cfg.tapBubble == "link" && link.startsWith("http") -> { cx, id, slot -> Actions.activity(cx, Intent(Intent.ACTION_VIEW, Uri.parse(link)), id, slot) }
                // domyślnie: pełna treść, źródło i historia
                else -> { cx, id, slot -> Actions.activity(cx, Nav.talk(cx, talk), id, slot) }
            }
            zones += RectF(br.left - 4f, br.top - 4f, br.right + 4f, br.bottom + 4f) to f
        }
        val mochiFn: CellFn = if (cfg.tapMochi == TapAction.PET) { cx, id, slot -> Actions.broadcast(cx, TapAction.PET, id, slot) } else cfgAction(cfg.tapMochi)
        zones += RectF(box.left, max(box.top, if (side) box.top else area.top), box.right, box.bottom) to mochiFn
        zones += RectF(area.left, if (side) 0f else area.top, area.right, if (side) hPx.toFloat() else area.bottom + edge) to mochiFn
        // zegar i pogoda w pozostałej części
        val cl = reserve.left + edge
        val cr = wPx - reserve.right - edge
        val ct = reserve.top
        val cb = hPx - reserve.bottom
        val cw = cr - cl
        val clockFirst = !cfg.clockRight
        val clockRect: RectF
        val wxRect: RectF
        if (Renderer.stackOk(cfg, (cb - ct) / density)) {
            // jedno pod drugim: dzielimy wysokość tak jak Renderer
            val mid = ct + (cb - ct) * (0.56f + (cfg.clockScale / 100f - 1f) * 0.5f).coerceIn(0.38f, 0.72f)
            val wxH = cb - mid
            if (cfg.stack == "above") { wxRect = RectF(0f, ct, wPx.toFloat(), ct + wxH); clockRect = RectF(0f, ct + wxH, wPx.toFloat(), cb) }
            else { clockRect = RectF(0f, ct, wPx.toFloat(), mid); wxRect = RectF(0f, mid, wPx.toFloat(), cb) }
        } else {
            val split = if (clockFirst) cl + cw * 0.55f else cl + cw * 0.45f
            clockRect = if (clockFirst) RectF(0f, ct, split, cb) else RectF(split, ct, wPx.toFloat(), cb)
            wxRect = if (clockFirst) RectF(split, ct, cr, cb) else RectF(0f, ct, split, cb)
        }
        zones += clockRect to cfgAction(cfg.tapClock)
        if (cfg.showWeather && cfg.tapWeather != TapAction.NONE) zones += RectF(wxRect.left, wxRect.top, wxRect.right, wxRect.top + wxRect.height() * 0.55f) to cfgAction(cfg.tapWeather)
        zones += wxRect to cfgAction(cfg.tapOther)
        zones += RectF(0f, 0f, wPx.toFloat(), hPx.toFloat()) to cfgAction(cfg.tapOther)

        return Out(bmp, r.clock, if (frames.isNotEmpty()) box else null, frames, interval, scene, talk, zones)
    }

    /**
     * Dymek z tytułem (mała linijka) i tekstem zawiniętym w kilka wierszy. Rozmiar tekstu dobierany tak,
     * żeby zmieściło się jak najwięcej, ale nie mniej niż czytelne minimum. Zwraca prostokąt dymka.
     */
    private fun drawBubble(
        ctx: Context, c: Canvas, cfg: Config, rect: RectF, tail: String, tailAt: Float,
        title: String, text: String, density: Float, zoom: Float, alignEnd: Boolean, more: Boolean = false,
    ): RectF {
        val spec = Themes.byId(cfg.themeId)
        val pixel = spec.pixel
        val ps = if (pixel) max(2f, (spec.pixelDp * density).roundToInt().toFloat()) else 1f
        val white = cfg.bubbleStyle != "theme"
        val mochiCol = MochiArt.colors(cfg)
        val fill = if (white) 0xF7FFFFFF.toInt() else Color.argb(240, Color.red(cfg.bgColor), Color.green(cfg.bgColor), Color.blue(cfg.bgColor))
        val border = if (white) mochiCol.out else cfg.accentColor
        val textCol = if (white) 0xFF2B1B3A.toInt() else cfg.textColor
        val titleCol = if (white) {
            val a = cfg.accentColor
            val l = (0.299f * Color.red(a) + 0.587f * Color.green(a) + 0.114f * Color.blue(a)) / 255f
            if (l > 0.55f) MochiArt.dim(a, 0.55f) else a
        } else cfg.accentColor
        val tailS = 7f * density
        val inner = RectF(rect)
        when (tail) {
            "down" -> inner.bottom -= tailS
            "right" -> inner.right -= tailS
            "left" -> inner.left += tailS
        }
        val pad = 7f * density * zoom.coerceIn(0.85f, 1.3f)
        val tf = Fonts.smallTypeface(ctx, cfg)
        val tp = Paint().apply { isAntiAlias = true; typeface = tf }
        val titleSize = 10f * density * zoom
        val minSize = 9.5f * density * zoom
        // „›” w prawym dolnym rogu: dotknij, żeby przeczytać całość
        val chevW = if (more) 7f * density * zoom.coerceIn(0.85f, 1.3f) else 0f
        val maxW = inner.width() - 2 * pad - (if (more) chevW + 4f * density else 0f)
        // tytuł tylko wtedy, gdy obok niego zmieści się choć jeden wiersz treści
        val withTitle = title.isNotEmpty() && inner.height() - 2 * pad - titleSize * 1.25f >= minSize * 1.18f
        val titleH = if (withTitle) titleSize * 1.25f else 0f
        val maxH = inner.height() - 2 * pad - titleH
        // największy rozmiar, przy którym całość się mieści; poniżej minimum — wielokropek
        var size = 14f * density * zoom
        var lines: List<String>
        while (true) {
            tp.textSize = size
            val maxLines = max(1, (maxH / (size * 1.18f)).toInt())
            lines = TextWrap.wrap(tp, text, maxW, maxLines)
            val fits = lines.isNotEmpty() && !lines.last().endsWith("…") || lines.joinToString(" ") == text
            if (fits || size <= minSize) break
            size = max(minSize, size - 0.5f * density)
        }
        tp.textSize = size
        val lineH = size * 1.18f
        // dymek dopasowany do treści
        tp.textSize = titleSize
        val titleShown = if (withTitle) PanelRendererText.ellipsize(tp, title, maxW) else ""
        val tw = max(if (titleShown.isNotEmpty()) tp.measureText(titleShown) else 0f, run { tp.textSize = size; lines.maxOfOrNull { tp.measureText(it) } ?: 0f })
        val bw = min(inner.width(), max(tw + 2 * pad + (if (more) chevW + 4f * density else 0f), min(inner.width(), 70f * density)))
        val bh = min(inner.height(), titleH + lines.size * lineH + 2 * pad - (lineH - size) * 0.6f)
        val b = when (tail) {
            "down" -> {
                val cx = tailAt.coerceIn(inner.left + bw / 2, inner.right - bw / 2)
                RectF(cx - bw / 2, inner.bottom - bh, cx + bw / 2, inner.bottom)
            }
            else -> {
                val top = inner.top + (inner.height() - bh) / 2
                if (alignEnd) RectF(inner.right - bw, top, inner.right, top + bh) else RectF(inner.left, top, inner.left + bw, top + bh)
            }
        }
        if (pixel) snap(b, ps)
        val fp = Paint().apply { isAntiAlias = !pixel; style = Paint.Style.FILL }
        // ogonek
        val path = Path()
        when (tail) {
            "down" -> {
                val tx = tailAt.coerceIn(b.left + tailS * 1.5f, b.right - tailS * 1.5f)
                path.moveTo(tx - tailS, b.bottom - 1); path.lineTo(tx + tailS * 0.3f, b.bottom + tailS); path.lineTo(tx + tailS * 0.6f, b.bottom - 1)
            }
            "right" -> {
                val ty = tailAt.coerceIn(b.top + tailS * 1.5f, b.bottom - tailS * 1.5f)
                path.moveTo(b.right - 1, ty - tailS * 0.8f); path.lineTo(b.right + tailS, ty + tailS * 0.2f); path.lineTo(b.right - 1, ty + tailS * 0.5f)
            }
            else -> {
                val ty = tailAt.coerceIn(b.top + tailS * 1.5f, b.bottom - tailS * 1.5f)
                path.moveTo(b.left + 1, ty - tailS * 0.8f); path.lineTo(b.left - tailS, ty + tailS * 0.2f); path.lineTo(b.left + 1, ty + tailS * 0.5f)
            }
        }
        path.close()
        val bwStroke = if (pixel) ps else max(1.5f, 1.6f * density)
        if (pixel) {
            // pikselowa ramka ze ściętymi rogami
            fp.color = border
            c.drawRect(b.left + ps, b.top, b.right - ps, b.bottom, fp)
            c.drawRect(b.left, b.top + ps, b.right, b.bottom - ps, fp)
            fp.color = fill
            c.drawRect(b.left + ps, b.top + ps, b.right - ps, b.bottom - ps, fp)
            fp.color = border; c.drawPath(path, fp)
            // wnętrze ogonka
            val ip = Path()
            when (tail) {
                "down" -> { val tx = tailAt.coerceIn(b.left + tailS * 1.5f, b.right - tailS * 1.5f); ip.moveTo(tx - tailS + ps * 1.5f, b.bottom - ps - 1); ip.lineTo(tx + tailS * 0.25f, b.bottom + tailS - ps * 2f); ip.lineTo(tx + tailS * 0.6f - ps, b.bottom - ps - 1) }
                "right" -> { val ty = tailAt.coerceIn(b.top + tailS * 1.5f, b.bottom - tailS * 1.5f); ip.moveTo(b.right - ps - 1, ty - tailS * 0.8f + ps * 1.5f); ip.lineTo(b.right + tailS - ps * 2f, ty + tailS * 0.15f); ip.lineTo(b.right - ps - 1, ty + tailS * 0.5f - ps) }
                else -> { val ty = tailAt.coerceIn(b.top + tailS * 1.5f, b.bottom - tailS * 1.5f); ip.moveTo(b.left + ps + 1, ty - tailS * 0.8f + ps * 1.5f); ip.lineTo(b.left - tailS + ps * 2f, ty + tailS * 0.15f); ip.lineTo(b.left + ps + 1, ty + tailS * 0.5f - ps) }
            }
            ip.close()
            fp.color = fill; c.drawPath(ip, fp)
        } else {
            val rad = (6f + cfg.radius * 4f) * density
            fp.color = fill
            c.drawRoundRect(b, rad, rad, fp)
            c.drawPath(path, fp)
            fp.style = Paint.Style.STROKE; fp.strokeWidth = bwStroke; fp.color = border
            c.drawRoundRect(RectF(b.left + bwStroke / 2, b.top + bwStroke / 2, b.right - bwStroke / 2, b.bottom - bwStroke / 2), rad, rad, fp)
            fp.style = Paint.Style.FILL
            // przykrycie ramki w miejscu ogonka + obrys ogonka
            fp.style = Paint.Style.STROKE; c.drawPath(path, fp); fp.style = Paint.Style.FILL
            fp.color = fill
            val cover = Path()
            when (tail) {
                "down" -> { val tx = tailAt.coerceIn(b.left + tailS * 1.5f, b.right - tailS * 1.5f); cover.addRect(tx - tailS + bwStroke, b.bottom - bwStroke * 1.5f, tx + tailS * 0.6f - bwStroke, b.bottom + bwStroke * 0.3f, Path.Direction.CW) }
                "right" -> { val ty = tailAt.coerceIn(b.top + tailS * 1.5f, b.bottom - tailS * 1.5f); cover.addRect(b.right - bwStroke * 1.5f, ty - tailS * 0.8f + bwStroke, b.right + bwStroke * 0.3f, ty + tailS * 0.5f - bwStroke, Path.Direction.CW) }
                else -> { val ty = tailAt.coerceIn(b.top + tailS * 1.5f, b.bottom - tailS * 1.5f); cover.addRect(b.left - bwStroke * 0.3f, ty - tailS * 0.8f + bwStroke, b.left + bwStroke * 1.5f, ty + tailS * 0.5f - bwStroke, Path.Direction.CW) }
            }
            c.drawPath(cover, fp)
        }
        // treść
        var y = b.top + pad
        val fm = Paint.FontMetrics()
        if (titleShown.isNotEmpty()) {
            tp.textSize = titleSize; tp.color = titleCol
            tp.getFontMetrics(fm)
            c.drawText(titleShown, b.left + pad, y - fm.ascent * 0.92f, tp)
            y += titleH
        }
        tp.textSize = size
        tp.getFontMetrics(fm)
        if (more) {
            // strzałka „›” (pikselowa w motywach pikselowych)
            val cxv = b.right - pad * 0.7f - chevW / 2
            val cyv = b.bottom - pad - min(lineH, b.height() / 2) / 2
            val hw = chevW / 2
            val cp = Paint().apply { isAntiAlias = !pixel; color = titleCol; style = Paint.Style.STROKE; strokeWidth = max(2f, chevW * 0.28f); strokeCap = if (pixel) Paint.Cap.SQUARE else Paint.Cap.ROUND }
            val pth = Path().apply { moveTo(cxv - hw * 0.5f, cyv - hw); lineTo(cxv + hw * 0.5f, cyv); lineTo(cxv - hw * 0.5f, cyv + hw) }
            c.drawPath(pth, cp)
        }
        for (line in lines) {
            val base = y - fm.ascent * 0.92f
            var x = b.left + pad
            if (line.any { it == '♥' || it == '♪' }) {
                for (ch in line) {
                    tp.color = if (ch == '♥' || ch == '♪') 0xFFFF5FA2.toInt() else textCol
                    c.drawText(ch.toString(), x, base, tp)
                    x += tp.measureText(ch.toString())
                }
            } else {
                tp.color = textCol
                c.drawText(line, x, base, tp)
            }
            y += lineH
        }
        return b
    }

    private fun snap(r: RectF, s: Float) {
        r.left = (r.left / s).roundToInt() * s; r.top = (r.top / s).roundToInt() * s
        r.right = (r.right / s).roundToInt() * s; r.bottom = (r.bottom / s).roundToInt() * s
    }
}

object PanelRendererText {
    fun ellipsize(tp: Paint, s: String, maxW: Float): String {
        if (tp.measureText(s) <= maxW) return s
        var t = s
        while (t.length > 1 && tp.measureText("$t…") > maxW) t = t.dropLast(1)
        return "$t…"
    }
}
