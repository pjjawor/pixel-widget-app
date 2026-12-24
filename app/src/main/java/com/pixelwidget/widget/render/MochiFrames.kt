package com.pixelwidget.widget.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.pixelwidget.core.Colors
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.settings.Config
import com.pixelwidget.domain.mochi.MochiScene
import com.pixelwidget.domain.mochi.MochiState
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Klatki animacji Mochi (przezroczyste, nakładane przez ViewFlipper na tło widgetu). */
object MochiFrames {

    fun render(ctx: Context, cfg: Config, snap: Snapshot, scene: MochiScene, wPx: Int, hPx: Int, density: Float, hud: Boolean): List<Bitmap> {
        if (wPx < 8 || hPx < 8) return emptyList()
        // Mochi ma ~30 pikseli logicznych wysokości z czapką; dymek nad nim
        val k = max(2, min(hPx / 50, wPx / 44))
        val lw = wPx / k
        val lh = hPx / k
        val st = MochiState.load(ctx)
        MochiArt.fur = st.fur
        val col = MochiArt.colors(cfg)
        val tf = Fonts.smallTypeface(ctx, cfg)
        val now = System.currentTimeMillis()
        // fizyka: gdy Mochi się rusza, jedna klatka zamiast animacji (świeża co ~0,25 s)
        val phys = MochiPhysics.enabled(ctx) && MochiPhysics.active(now)
        val walk = !phys && MochiWalk.walking && MochiWalk.enabled(ctx)
        val range = max(0f, lw / 2f - 14f)
        // fizyka przesuwa Mochi po podłodze; poza tym stoi tam, dokąd ostatnio doszła na spacerze
        val px = if (phys) MochiPhysics.x else if (MochiWalk.enabled(ctx)) MochiWalk.x else 0f
        val cx = ((lw * 0.46f) + px * range).roundToInt()
        val by = lh - 4
        val n = if (phys || walk) 1 else PanelRenderer.FRAMES
        val out = ArrayList<Bitmap>()
        for (t in 0 until n) {
            val low = Bitmap.createBitmap(lw, lh, Bitmap.Config.ARGB_8888)
            val c = Canvas(low)
            val pose = MochiArt.frame(scene, if (walk) MochiWalk.step % 4 else t, PanelRenderer.FRAMES)
            if (walk) {
                // krok: podskok co drugą klatkę, patrzy, dokąd idzie, rekwizyt chowa
                pose.dy = MochiWalk.step % 2
                pose.look = MochiWalk.dir()
                pose.wag = if (MochiWalk.step % 2 == 0) -1 else 1
                pose.blanket = false
                if (pose.prop != "umbrella") pose.prop = null
                if (pose.eyes == "closed" || pose.eyes == "sleep") pose.eyes = "open"
            }
            var bubble = scene.bubble
            if (phys) MochiPhysics.apply(pose, now)?.let { bubble = it }
            val jump = if (phys) MochiPhysics.y.roundToInt() else 0
            if (scene.fx == "rain" || scene.fx == "snow" || scene.fx == "confetti") MochiArt.drawFx(c, scene.fx, cx, by, t, PanelRenderer.FRAMES, lw, col)
            // miska (dotknięcie = karmienie): pełna, gdy Mochi najedzony
            if (pose.prop?.startsWith("bowl") != true) drawBowl(c, lw - 12, by, st.hunger < 50, col)
            if (phys && MochiPhysics.upside) {
                // do góry nogami: Mochi trzyma się sufitu
                c.save()
                c.scale(1f, -1f, 0f, lh / 2f)
                MochiArt.draw(c, cx, by, t, pose, col)
                c.restore()
            } else {
                MochiArt.draw(c, cx, by - jump, t, pose, col)
            }
            if (!phys && scene.fx != null && scene.fx != "rain" && scene.fx != "snow" && scene.fx != "confetti") MochiArt.drawFx(c, scene.fx, cx, by, t, PanelRenderer.FRAMES, lw, col)
            if (phys && System.currentTimeMillis() < MochiPhysics.dizzyUntil) MochiArt.drawFx(c, "stars", cx, by - jump, (now / 250).toInt(), 4, lw, col)
            val bmp = Bitmap.createBitmap(lw * k, lh * k, Bitmap.Config.ARGB_8888)
            val oc = Canvas(bmp)
            oc.drawBitmap(low, null, RectF(0f, 0f, (lw * k).toFloat(), (lh * k).toFloat()), Paint().apply { isFilterBitmap = false })
            // dymek (pikselowa ramka, tekst w pełnej rozdzielczości)
            val bb = bubble
            if (bb != null) drawBubble(oc, bb, cx, if (phys && MochiPhysics.upside) lh - 2 else by - jump, lw, k, col, tf, density)
            if (hud) drawHud(oc, st, k, col, tf, density, cfg)
            out.add(bmp)
        }
        while (out.size < PanelRenderer.FRAMES) out.add(out[0])   // ta sama bitmapa: launcher dostaje ją raz
        return out
    }

    private fun drawBowl(c: Canvas, x: Int, by: Int, full: Boolean, col: MochiArt.Colors) {
        val p = Paint().apply { isAntiAlias = false }
        fun f(xx: Int, yy: Int, w: Int, h: Int, cc: Int) { p.color = cc; c.drawRect(xx.toFloat(), yy.toFloat(), (xx + w).toFloat(), (yy + h).toFloat(), p) }
        f(x - 1, by - 4, 10, 5, col.out)
        f(x, by - 3, 8, 3, col.acc)
        f(x + 1, by - 1, 6, 1, MochiArt.dim(col.acc, 0.7f))
        if (full) for (i in 0 until 3) f(x + 1 + i * 2, by - 5, 2, 2, 0xFFFFB36B.toInt())
    }

    fun wrap(tp: Paint, text: String, maxW: Float, maxLines: Int): List<String> = TextWrap.wrap(tp, text, maxW, maxLines)

    private fun drawBubble(oc: Canvas, text: String, cx: Int, by: Int, lw: Int, k: Int, col: MochiArt.Colors, tf: Typeface, density: Float) {
        val tp = Paint().apply { isAntiAlias = true; typeface = tf; textSize = max(k * 4f, 11.5f * density) }
        val maxW = ((lw - 10) * k).toFloat()
        // dłuższe wypowiedzi: do 3 wierszy, ile się zmieści nad Mochi
        val lineH = tp.textSize * 1.15f
        val room = ((by - 24) * k - 10 * k).toFloat()
        val maxLines = (room / lineH).toInt().coerceIn(1, 3)
        val lines = wrap(tp, text, maxW, maxLines)
        val s = lines.maxByOrNull { tp.measureText(it) } ?: ""
        val r = Rect()
        tp.getTextBounds("Hg", 0, 2, r)
        val tw = (tp.measureText(s) / k).toInt() + 2
        val th = ((lineH * (lines.size - 1) + tp.textSize * 0.95f) / k).toInt() + 2
        var x = (cx - tw / 2).coerceIn(3, max(3, lw - tw - 4))
        // pod paskiem poziomu (górne ~9 pikseli logicznych)
        var y = max(by - 30 - th, 10)
        if (y + th > by - 22) y = max(1, by - 22 - th)
        val p = Paint().apply { isAntiAlias = false }
        fun f(xx: Int, yy: Int, w: Int, h: Int, cc: Int) { p.color = cc; oc.drawRect((xx * k).toFloat(), (yy * k).toFloat(), ((xx + w) * k).toFloat(), ((yy + h) * k).toFloat(), p) }
        f(x - 1, y - 2, tw + 2, th + 4, col.out); f(x - 2, y - 1, tw + 4, th + 2, col.out)
        f(x, y - 1, tw, th + 2, 0xFFFFFFFF.toInt()); f(x - 1, y, tw + 2, th, 0xFFFFFFFF.toInt())
        // ogonek dymka
        val tx = cx.coerceIn(x + 1, x + tw - 2)
        f(tx, y + th + 1, 2, 1, col.out); f(tx, y + th + 2, 1, 1, col.out)
        f(tx, y + th, 1, 1, 0xFFFFFFFF.toInt())
        val cxText = (x + tw / 2f) * k
        val firstBase = (y + 1f) * k - r.top
        for ((li, line) in lines.withIndex()) {
            val base = firstBase + li * lineH
            // serduszka i nutki na różowo
            var xx = cxText - tp.measureText(line) / 2
            tp.textAlign = Paint.Align.LEFT
            if (line.any { it == '♥' || it == '♪' }) {
                for (ch in line) {
                    tp.color = if (ch == '♥' || ch == '♪') 0xFFFF5FA2.toInt() else col.eye
                    oc.drawText(ch.toString(), xx, base, tp)
                    xx += tp.measureText(ch.toString())
                }
            } else {
                tp.color = col.eye
                oc.drawText(line, xx, base, tp)
            }
        }
    }

    /** Poziom i głód w rogu pokoju. */
    private fun drawHud(oc: Canvas, st: MochiState.St, k: Int, col: MochiArt.Colors, tf: Typeface, density: Float, cfg: Config) {
        val w = oc.width
        val tp = Paint().apply { isAntiAlias = true; typeface = tf; textSize = 10f * density; color = cfg.textColor; textAlign = Paint.Align.RIGHT }
        val r = Rect()
        tp.getTextBounds("Lv", 0, 2, r)
        val x1 = w - 3 * k - (if (cfg.showGear) (14 * density).toInt() + k else 0)
        val y = 2 * k - r.top
        oc.drawText("Lv${st.level}", x1.toFloat(), y.toFloat(), tp)
        // pasek sytości (obok napisu)
        val p = Paint()
        val bw = max(10 * k, (28 * density).toInt())
        val bh = max(k, (4 * density).toInt())
        val bx = x1 - tp.measureText("Lv${st.level}").toInt() - bw - k
        val byy = y + r.top / 2 - bh / 2
        p.color = 0x66000000
        oc.drawRect(bx.toFloat(), byy.toFloat(), (bx + bw).toFloat(), (byy + bh).toFloat(), p)
        val full = (100f - st.hunger) / 100f
        p.color = if (full < 0.3f) 0xFFFF4D5E.toInt() else 0xFFFFB36B.toInt()
        oc.drawRect(bx.toFloat(), byy.toFloat(), bx + bw * full, (byy + bh).toFloat(), p)
    }
}
