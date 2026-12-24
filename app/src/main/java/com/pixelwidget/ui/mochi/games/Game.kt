package com.pixelwidget.ui.mochi.games

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import com.pixelwidget.core.Colors
import com.pixelwidget.data.settings.Config
import com.pixelwidget.domain.mochi.Pose
import com.pixelwidget.widget.render.MochiArt
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Jedna gra na siatce pikseli. Silnik ([GameView]) podaje czas, dotyk i płótno, a gra zna tylko swoje zasady.
 * Piłka to tablica: x, y, prędkość x, prędkość y.
 */
internal abstract class Game(protected val ctx: Context) {
    var width = 96; private set
    var height = 160; private set
    open val landscape get() = false
    var over = false; protected set
    /** Klatka animacji Mochi (0–3). */
    var frame = 0

    var message: String? = null; private set
    var messageUntil = 0L; private set
    /** Do kiedy tło błyska, bo gra przyspieszyła. */
    var flashUntil = 0L; protected set

    protected val balls = ArrayList<FloatArray>()
    protected val rnd = Random(System.nanoTime())
    protected val cfg: Config = Config.load(ctx)
    protected val me = MochiArt.colors(cfg)

    fun resize(w: Int, h: Int) { width = w; height = h; restart() }
    fun restart() { balls.clear(); over = false; begin() }

    protected abstract fun begin()
    abstract fun step(dt: Float)
    abstract fun draw(px: Pixels)
    /** Wynik nad planszą, w pełnej rozdzielczości. */
    abstract fun hud(c: Canvas, tp: Paint, w: Float, h: Float, d: Float)
    /** Strefa pod palcem: 0 — pierwszy gracz, 1 — drugi, −1 — nic. */
    open fun zone(x: Float): Int = 0
    open fun tap() {}
    abstract fun move(zone: Int, x: Float, y: Float)

    protected fun say(text: String, ms: Long = 1400) { message = text; messageUntil = System.currentTimeMillis() + ms }
    protected fun finish(text: String) { over = true; say("$text · dotknij", 60_000) }
    protected fun speed(b: FloatArray) = sqrt(b[2] * b[2] + b[3] * b[3])
    protected fun flash() { flashUntil = System.currentTimeMillis() + 900 }

    /** Trudność rośnie o stały procent na stopień, z sufitem — odczuwalnie, ale gra zostaje grywalna. */
    protected fun harder(base: Float, perStep: Double, steps: Int, cap: Float) = base * min(cap, Math.pow(perStep, steps.toDouble()).toFloat())

    protected fun Pixels.mochi(x: Int, by: Int, col: MochiArt.Colors, happy: Boolean = false, bow: Boolean = false) =
        MochiArt.draw(canvas, x, by, frame, Pose().apply { arms = "both_up"; eyes = if (happy) "happy" else "open"; mouth = if (happy) "open" else "w"; this.bow = bow; dy = if (frame % 2 == 0) 0 else 1 }, col)

    protected fun Pixels.balls() = balls.forEach { (x, y) ->
        rect(x - 1.5f, y - 2f, 3f, 4f, WHITE); rect(x - 2f, y - 1.5f, 4f, 3f, WHITE)
        rect(x - 0.5f, y - 1.5f, 1f, 1f, 0xFFFF5FA2.toInt())
    }

    protected companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val WOOD = 0xFFC9A06A.toInt()
    }
}

/** Plansza w małej rozdzielczości. */
internal class Pixels(val canvas: Canvas) {
    private val p = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
    fun rect(x: Float, y: Float, w: Float, h: Float, color: Int) { p.color = color; canvas.drawRect(x, y, x + w, y + h, p) }
    fun turned(angle: Float, x: Float, y: Float, draw: () -> Unit) { canvas.save(); canvas.rotate(angle, x, y); draw(); canvas.restore() }
}
