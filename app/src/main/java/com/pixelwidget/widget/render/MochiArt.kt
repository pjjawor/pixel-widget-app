package com.pixelwidget.widget.render

import android.graphics.Canvas
import android.graphics.Color
import com.pixelwidget.core.Colors
import com.pixelwidget.data.settings.Config
import com.pixelwidget.domain.mochi.MochiScene
import com.pixelwidget.domain.mochi.Pose

/** Mochi na siatce pikseli (1 jednostka = 1 piksel logiczny): kolory, animacja i wejścia do rysowania ([MochiFigure]). */
object MochiArt {

    fun dim(c: Int, k: Float): Int = Color.argb(
        Color.alpha(c), (Color.red(c) * k).toInt().coerceIn(0, 255), (Color.green(c) * k).toInt().coerceIn(0, 255), (Color.blue(c) * k).toInt().coerceIn(0, 255)
    )

    class Colors(val out: Int, val body: Int, val pink: Int, val acc: Int, val eye: Int, val blanket: Int)

    @Volatile var fur: String = "lavender"

    fun furColor(f: String): Int = when (f) {
        "pink" -> 0xFFFFC2DC.toInt()
        "mint" -> 0xFFBFF2DA.toInt()
        "white" -> 0xFFF4F2F6.toInt()
        "black" -> 0xFF3A3346.toInt()
        "orange" -> 0xFFFFC58F.toInt()
        "blue" -> 0xFFBFD9FF.toInt()
        else -> 0xFFD9C8FF.toInt()
    }

    fun colors(cfg: Config): Colors {
        val body = furColor(fur)
        val black = fur == "black"
        val eye = if (black) 0xFFFFE066.toInt() else if (cfg.goth()) 0xFF1A0F22.toInt() else 0xFF2A1D38.toInt()
        return if (cfg.goth() || black) Colors(0xFF0F0A17.toInt(), body, 0xFFB45A9C.toInt(), 0xFFB3121F.toInt(), eye, 0xFF3A2350.toInt())
        else Colors(0xFF3B2A4A.toInt(), body, 0xFFFF8FB8.toInt(), cfg.accentColor, eye, 0xFF7AA7FF.toInt())
    }

    /** Mochi stoi stopami na linii [by], środek w [cx]. [t] = numer klatki (do animacji skrzydełek itp.). */
    fun draw(c: Canvas, cx: Int, by: Int, t: Int, p: Pose, col: Colors) = MochiFigure(PixelPen(c), cx, by, t, p, col).draw()

    /** Efekty wokół Mochi (serduszka, deszcz, konfetti…). */
    fun drawFx(c: Canvas, fx: String, cx: Int, by: Int, t: Int, n: Int, w: Int, col: Colors) = PixelPen(c).mochiFx(fx, cx, by, t, n, w, col)

    /** Animacja: poza w klatce [t] z [n] (podskok, mrugnięcie, ogonek, taniec, headbang). */
    fun frame(scene: MochiScene, t: Int, n: Int): Pose {
        val p = Pose()
        scene.base(p)
        val wagSeq = intArrayOf(-1, 0, 1, 0)
        p.wag = wagSeq[t % 4]
        when (scene.anim) {
            "dance" -> {
                p.dy = if (t % 2 == 1) 1 else 0
                p.tilt = if (t % 4 == 1) -1 else if (t % 4 == 3) 1 else 0
                if (p.arms == "side") p.arms = listOf("up_l", "front", "up_r", "both_up")[t % 4]
            }
            "rock" -> {
                p.headDy = if (t % 2 == 0) 0 else 2
                p.hairSwing = if (t % 2 == 0) 0 else 2
                p.dy = if (t % 2 == 1) 1 else 0
            }
            "pet" -> { p.dy = if (t % 2 == 1) -1 else 0 }
            "worry" -> {
                p.look = listOf(-1, 0, 1, 0)[t % 4]
                p.dy = if (t % 4 == 2) 1 else 0
                if (t % 4 == 3) p.mouth = "o"
            }
            "panic" -> {
                p.dy = if (t % 2 == 0) -1 else 1
                p.tilt = if (t % 2 == 0) -1 else 1
                p.look = if (t % 2 == 0) -1 else 1
                p.arms = if (t % 2 == 0) "wave" else "both_up"
                if (t % 4 == 3) p.shake = 1
            }
            "panic2" -> {
                p.dy = listOf(-2, 1, -1, 1)[t % 4]
                p.tilt = listOf(-1, 1, 1, -1)[t % 4]
                p.look = if (t % 2 == 0) -1 else 1
                p.arms = listOf("both_up", "wave", "ears", "both_up")[t % 4]
                p.eyes = if (t % 2 == 0) "wide" else "dizzy"
                p.mouth = if (t % 2 == 0) "open" else "o"
                p.shake = 1
            }
            "wave" -> { p.arms = "wave" }
            "look" -> { p.look = listOf(0, 1, 0, -1)[t % 4]; if (t == n - 1) p.eyes = "closed" }
            "sleep" -> { if (p.blanket) p.dy = 0 }
            "stretch" -> { if (t % 2 == 1) p.arms = "both_up" }
            "hungry" -> { p.look = if (t % 2 == 0) 1 else 0 }
            else -> {
                p.dy = if (t == 1) 1 else 0
                if (t == n - 1 && p.eyes == "open") p.eyes = "closed"   // mrugnięcie
            }
        }
        return p
    }
}
