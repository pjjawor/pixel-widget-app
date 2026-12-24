package com.pixelwidget.ui.mochi.games

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Arkanoid: Mochi nosi deskę, zbija klocki i łapie bonusy; co 8 klocków piłka przyspiesza, po stracie życia zwalnia. */
internal class Arkanoid(ctx: Context) : Game(ctx) {
    private class Brick(val x: Float, val y: Float, val w: Float, val h: Float, var hits: Int, val color: Int)
    private enum class Bonus(val color: Int) { BALLS(0xFFFF5FA2.toInt()), WIDE(0xFF7AA7FF.toInt()), SLOW(0xFF7AE0B8.toInt()), LIFE(0xFFFF6B6B.toInt()) }
    private class Drop(val x: Float, var y: Float, val bonus: Bonus)

    private var pad = 0f
    private var wideUntil = 0L
    private var slowUntil = 0L
    private var lives = 3
    private var score = 0
    private var level = 1
    /** Piłka leży na desce i czeka na dotknięcie. */
    private var waiting = true
    private var tier = 0
    private var broken = 0
    private val bricks = ArrayList<Brick>()
    private val drops = ArrayList<Drop>()

    private val padW get() = if (System.currentTimeMillis() < wideUntil) 32f else 20f
    /** Deska nad głową Mochi. */
    private val padY get() = height - 28f
    private fun ballSpeed() = harder(BASE, 1.065, tier, 2.2f)

    override fun begin() {
        pad = width / 2f; lives = 3; score = 0; level = 1; tier = 0; broken = 0
        buildLevel(); newBall()
    }

    /** Kolejne poziomy: więcej rzędów, wzory z dziurami i twardsze klocki. */
    private fun buildLevel() {
        bricks.clear(); drops.clear()
        val cols = 8
        val w = (width - 4) / cols
        val palette = intArrayOf(0xFFFF5FA2.toInt(), 0xFFFFB45A.toInt(), 0xFFFFE066.toInt(), 0xFF7AE0B8.toInt(), 0xFF7AA7FF.toInt(), 0xFFB98BFF.toInt(), cfg.accentColor, 0xFFFF8F8F.toInt())
        for (r in 0 until min(8, 4 + level)) for (c in 0 until cols) {
            if (level % 3 == 2 && (r + c) % 4 == 0) continue
            if (level % 3 == 0 && c in 3..4 && r % 2 == 0) continue
            bricks += Brick(((width - cols * w) / 2 + c * w).toFloat(), 14f + r * 6, w - 1f, 5f, if (level >= 3 && r == 0) 2 else 1, palette[r % palette.size])
        }
    }

    private fun newBall() { waiting = true; balls.clear(); balls += floatArrayOf(pad, height - 30f, 0f, 0f) }

    override fun tap() {
        if (!waiting) return
        waiting = false
        val b = balls.firstOrNull() ?: return
        b[2] = ballSpeed() * (if (rnd.nextBoolean()) 0.5f else -0.5f); b[3] = -ballSpeed() * 0.85f
    }

    override fun move(zone: Int, x: Float, y: Float) { pad = x }

    override fun step(dt: Float) {
        pad = pad.coerceIn(padW / 2 + 1, width - padW / 2 - 1)
        if (waiting) { balls.firstOrNull()?.let { it[0] = pad; it[1] = padY - 3f }; return }
        val slow = if (System.currentTimeMillis() < slowUntil) 0.65f else 1f
        balls.removeAll { b -> moveBall(b, dt * slow); b[1] > height + 4f }
        catchDrops(dt)
        if (balls.isEmpty()) loseLife()
        else if (bricks.isEmpty()) { level++; say("Poziom $level!"); buildLevel(); newBall() }
    }

    private fun moveBall(b: FloatArray, dt: Float) {
        b[0] += b[2] * dt; b[1] += b[3] * dt
        if (b[0] < 2f) { b[0] = 2f; b[2] = abs(b[2]) }
        if (b[0] > width - 2f) { b[0] = width - 2f; b[2] = -abs(b[2]) }
        if (b[1] < 10f) { b[1] = 10f; b[3] = abs(b[3]) }
        // kąt odbicia od deski zależy od miejsca trafienia
        if (b[3] > 0 && abs(b[1] - padY) <= 2f && abs(b[0] - pad) <= padW / 2 + 1.5f) {
            val off = ((b[0] - pad) / (padW / 2)).coerceIn(-1f, 1f)
            val sp = ballSpeed()
            b[2] = sp * 0.8f * off; b[3] = -sqrt(max(400f, sp * sp - b[2] * b[2]))
            b[1] = padY - 2.5f
        }
        bricks.lastOrNull { b[0] + 1 >= it.x && b[0] - 1 <= it.x + it.w && b[1] + 1 >= it.y && b[1] - 1 <= it.y + it.h }?.let { hit(it, b) }
    }

    private fun hit(k: Brick, b: FloatArray) {
        // z której strony uderzyła: mniejsze zagłębienie decyduje
        val dx = min(abs(b[0] - k.x), abs(b[0] - (k.x + k.w)))
        val dy = min(abs(b[1] - k.y), abs(b[1] - (k.y + k.h)))
        if (dx < dy) b[2] = -b[2] else b[3] = -b[3]
        if (--k.hits > 0) { score += 2; return }
        bricks -= k
        score += 10 * level + 2 * tier
        if (++broken % 8 == 0 && ballSpeed() < BASE * 2.2f) {
            tier++
            val target = ballSpeed()
            for (x in balls) speed(x).let { sp -> if (sp > 1f) { x[2] *= target / sp; x[3] *= target / sp } }
            flash()
            if (messageUntil < System.currentTimeMillis()) say("Szybciej! ⚡", 800)
        }
        if (rnd.nextInt(100) < 14) drops += Drop(k.x + k.w / 2f, k.y, Bonus.values()[rnd.nextInt(4)])
    }

    private fun catchDrops(dt: Float) = drops.removeAll { d ->
        d.y += 28f * dt
        val caught = abs(d.y - padY) <= 3f && abs(d.x - pad) <= padW / 2 + 2f
        if (caught) give(d.bonus)
        caught || d.y > height
    }

    private fun give(bonus: Bonus) = when (bonus) {
        Bonus.BALLS -> {
            balls.firstOrNull()?.let { b -> for (k in listOf(-1f, 0.6f)) balls += floatArrayOf(b[0], b[1], b[2] * k + 10f, -abs(b[3])) }
            say("× 3 piłki!")
        }
        Bonus.WIDE -> { wideUntil = System.currentTimeMillis() + 15_000; say("szeroka deska!") }
        Bonus.SLOW -> { slowUntil = System.currentTimeMillis() + 12_000; say("wolniej…") }
        Bonus.LIFE -> { lives = min(5, lives + 1); say("+1 życie ♥") }
    }

    private fun loseLife() {
        if (--lives <= 0) { finish(if (GameScores.submit(ctx, "arkanoid", score)) "NOWY REKORD: $score!" else "Koniec gry · $score pkt"); return }
        if (tier > 0) tier--
        say("Zostało żyć: $lives"); newBall()
    }

    override fun draw(px: Pixels) = px.run {
        for (k in bricks) {
            rect(k.x, k.y, k.w, k.h, k.color)
            if (k.hits > 1) rect(k.x + 1f, k.y + 1f, k.w - 2f, 1f, WHITE) else rect(k.x, k.y + k.h - 1f, k.w, 1f, 0x55000000)
        }
        for (d in drops) { rect(d.x - 3f, d.y - 2f, 6f, 4f, d.bonus.color); rect(d.x - 1f, d.y - 1f, 2f, 2f, WHITE) }
        rect(pad - padW / 2, padY, padW, 2f, WOOD); rect(pad - padW / 2, padY + 2f, padW, 1f, 0xFF7A5A3A.toInt())
        mochi(pad.toInt(), height - 6, me, happy = System.currentTimeMillis() < messageUntil && message?.contains("!") == true)
        balls()
    }

    override fun hud(c: Canvas, tp: Paint, w: Float, h: Float, d: Float) {
        tp.textAlign = Paint.Align.LEFT; tp.color = 0xFFFF6B8A.toInt(); c.drawText("♥".repeat(max(0, lives)), 10f * d, 26f * d, tp)
        tp.textAlign = Paint.Align.RIGHT; tp.color = Color.WHITE; c.drawText("$score", w - 10f * d, 26f * d, tp)
        tp.textAlign = Paint.Align.CENTER; tp.textSize = 13f * d; tp.color = 0xFFB8A9CC.toInt()
        c.drawText("poz. $level · ⚡×${"%.1f".format(ballSpeed() / BASE)} · rekord ${max(GameScores.best(ctx, "arkanoid"), if (over) score else 0)}", w / 2f, 24f * d, tp)
        if (waiting && !over) { tp.textSize = 15f * d; tp.color = Color.WHITE; c.drawText("dotknij, żeby wypuścić piłkę", w / 2f, h * 0.62f, tp) }
    }

    private companion object { const val BASE = 66f }
}
