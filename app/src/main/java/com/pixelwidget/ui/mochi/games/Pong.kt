package com.pixelwidget.ui.mochi.games

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.pixelwidget.core.Colors
import com.pixelwidget.widget.render.MochiArt
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pong do 5 punktów: solo (pionowo, komputer u góry) albo we dwoje ([duo], poziomo, każdy po swojej stronie).
 * Zasady liczone są „wzdłuż” i „w poprzek” boiska, więc oba układy mają ten sam kod. Gracz A: dół / prawa strona.
 */
internal class Pong(ctx: Context, private val duo: Boolean) : Game(ctx) {
    override val landscape get() = duo

    private var padA = 0f
    private var padB = 0f
    private var scoreA = 0
    private var scoreB = 0
    private var serveAt = 0L
    private var serveDir = 1f
    // druga postać: inna sierść i kokardka, żeby było widać, kto jest kim
    private val other = MochiArt.Colors(me.out, MochiArt.furColor(if (MochiArt.fur == "pink") "mint" else "pink"), me.pink, 0xFF7AE0B8.toInt(), me.eye, me.blanket)

    private val length get() = (if (duo) width else height).toFloat()
    private val breadth get() = (if (duo) height else width).toFloat()
    /** Indeksy położenia w tablicy piłki: wzdłuż i w poprzek (prędkość = +2). */
    private val along = if (duo) 0 else 1
    private val across = 1 - along

    /** Z każdym punktem trochę szybciej. */
    private val points get() = scoreA + scoreB
    private fun serveSpeed() = harder(55f, 1.07, points, 1.7f)
    private fun topSpeed() = harder(150f, 1.04, points, 1.35f)

    override fun begin() {
        padA = breadth / 2f; padB = padA; scoreA = 0; scoreB = 0
        serve(if (rnd.nextBoolean()) 1f else -1f)
    }

    private fun serve(dir: Float) {
        balls.clear()
        serveDir = dir
        serveAt = System.currentTimeMillis() + 900
        balls += floatArrayOf(width / 2f, height / 2f, 0f, 0f)
    }

    override fun step(dt: Float) {
        val b = balls.firstOrNull() ?: return
        if (b[2] == 0f && b[3] == 0f) {
            if (System.currentTimeMillis() < serveAt) return
            b[along + 2] = serveSpeed() * serveDir
            b[across + 2] = serveSpeed() * (rnd.nextFloat() - 0.5f) * 0.9f
        }
        if (!duo) computer(b, dt)
        padA = padA.coerceIn(PAD / 2, breadth - PAD / 2)
        padB = padB.coerceIn(PAD / 2, breadth - PAD / 2)
        b[0] += b[2] * dt; b[1] += b[3] * dt
        if (b[across] < 2f) { b[across] = 2f; b[across + 2] = abs(b[across + 2]) }
        if (b[across] > breadth - 2f) { b[across] = breadth - 2f; b[across + 2] = -abs(b[across + 2]) }
        val lineA = length - LINE
        if (b[along + 2] > 0 && b[along] in lineA - 1.5f..lineA + 3f && abs(b[across] - padA) <= PAD / 2 + 2f) bounce(b, padA, -1f, lineA - 2f)
        if (b[along + 2] < 0 && b[along] in LINE - 3f..LINE + 1.5f && abs(b[across] - padB) <= PAD / 2 + 2f) bounce(b, padB, 1f, LINE + 2f)
        if (b[along] > length + 4f) point(forA = false) else if (b[along] < -4f) point(forA = true)
    }

    /** Komputer goni piłkę z ograniczoną szybkością i odrobiną błędu; przyspiesza z każdym punktem, ale da się wygrać. */
    private fun computer(b: FloatArray, dt: Float) {
        val target = if (b[along + 2] < 0) b[across] + (rnd.nextFloat() - 0.5f) * 4f else breadth / 2f
        val max = min(88f, harder(42f, 1.07, points, Float.MAX_VALUE) + scoreA * 3f) * dt
        padB += (target - padB).coerceIn(-max, max)
    }

    /** Odbicie: kąt zależy od miejsca trafienia w deskę, a wymiana lekko przyspiesza. */
    private fun bounce(b: FloatArray, pad: Float, dir: Float, line: Float) {
        val off = ((b[across] - pad) / (PAD / 2)).coerceIn(-1f, 1f)
        val speed = min(topSpeed(), speed(b) * 1.06f + 2f)
        b[along + 2] = speed * 0.85f * dir
        b[across + 2] = speed * 0.75f * off
        b[along] = line
    }

    private fun point(forA: Boolean) {
        if (forA) scoreA++ else scoreB++
        val (a, b) = if (duo) "Prawy" to "Lewy" else "Ty" to "Komputer"
        if (maxOf(scoreA, scoreB) >= TO_WIN) {
            if (!duo) GameScores.pongResult(ctx, scoreA > scoreB)
            finish((if (scoreA > scoreB) a else b) + " wygrywa!")
            return
        }
        say("Punkt: ${if (forA) a else b}! · szybciej ⚡", 1000)
        flash()
        serve(if (forA) -1f else 1f)
    }

    override fun zone(x: Float) = if (!duo || x > width * 0.62f) 0 else if (x < width * 0.38f) 1 else -1

    override fun move(zone: Int, x: Float, y: Float) {
        val at = if (duo) y else x
        if (zone == 0) padA = at else if (duo) padB = at
    }

    override fun draw(px: Pixels) = px.run {
        val w = width.toFloat(); val h = height.toFloat()
        if (duo) {
            rect(w - LINE, padA - PAD / 2, 2f, PAD, WOOD); rect(LINE - 2f, padB - PAD / 2, 2f, PAD, WOOD)
            turned(-90f, w - 12f, padA) { mochi((w - 12f).toInt(), (padA + 10).toInt(), me) }
            turned(90f, 12f, padB) { mochi(12, (padB + 10).toInt(), other, bow = true) }
            for (y in 0 until height step 6) rect(w / 2f, y.toFloat(), 1f, 3f, NET)
            // pasy sterowania, środek bez dotyku
            rect(0f, 0f, w * 0.38f, h, 0x14FFFFFF); rect(w * 0.62f, 0f, w * 0.38f, h, 0x14FFFFFF)
        } else {
            rect(padA - PAD / 2, h - LINE, PAD, 2f, WOOD); rect(padB - PAD / 2, LINE - 2f, PAD, 2f, WOOD)
            mochi(padA.toInt(), height - 4, me)
            turned(180f, padB.toInt().toFloat(), 14f) { mochi(padB.toInt(), 24, other, bow = true) }
            for (x in 0 until width step 6) rect(x.toFloat(), h / 2f, 3f, 1f, NET)
        }
        balls()
    }

    override fun hud(c: Canvas, tp: Paint, w: Float, h: Float, d: Float) {
        if (duo) { c.drawText("$scoreB   :   $scoreA", w / 2f, 28f * d, tp); return }
        tp.textAlign = Paint.Align.LEFT
        tp.color = 0xFFFFB3D1.toInt(); c.drawText("$scoreB", 10f * d, h / 2f - 10f * d, tp)
        tp.color = Color.WHITE; c.drawText("$scoreA", 10f * d, h / 2f + 28f * d, tp)
    }

    private companion object {
        const val PAD = 18f
        /** Odległość deski od końca boiska (za nią stoi Mochi). */
        const val LINE = 26f
        const val TO_WIN = 5
        const val NET = 0xFF3A2C4F.toInt()
    }
}
