package com.pixelwidget.ui.mochi.games

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import com.pixelwidget.data.settings.Config
import kotlin.math.min

/** Silnik gier: pętla klatek, skalowanie planszy do ekranu, dotyk wielu palców i komunikaty. */
internal class GameView(ctx: Context, private val game: Game) : View(ctx), Choreographer.FrameCallback {
    private var k = 4f
    private var board: Bitmap? = null
    private var running = false
    private var last = 0L
    var paused = false
    private val p = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
    private val tp = Paint().apply { isAntiAlias = true; color = Color.WHITE; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textAlign = Paint.Align.CENTER }
    private val accent = Config.load(ctx).accentColor

    /** Palec → strefa wybrana przy dotknięciu; palec nie „przejmie” deski drugiej osoby, nawet gdy zjedzie na środek. */
    private val zones = HashMap<Int, Int>()

    fun start() {
        if (running) return
        // testy (Robolectric): zegar stoi, a pętla klatek bez opóźnienia kręciłaby się bez końca
        if (android.os.Build.FINGERPRINT == "robolectric") return
        running = true; last = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun stop() { running = false }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (w <= 0 || h <= 0) return
        k = (if (game.landscape) h else w) / SHORT_SIDE.toFloat()
        val long = ((if (game.landscape) w else h) / k).toInt()
        if (game.landscape) game.resize(long, SHORT_SIDE) else game.resize(SHORT_SIDE, long)
        board = Bitmap.createBitmap(game.width, game.height, Bitmap.Config.ARGB_8888)
    }

    override fun doFrame(now: Long) {
        if (!running) return
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
        last = now
        // kilka kroków fizyki na klatkę — szybka piłka nie przeskakuje przez deskę
        if (!paused && board != null) repeat(3) { if (!game.over) game.step(dt / 3) }
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(c: Canvas) {
        val b = board ?: return
        val now = System.currentTimeMillis()
        game.frame = ((now / 160) % 4).toInt()
        val px = Pixels(Canvas(b))
        background(px, now)
        game.draw(px)
        c.drawBitmap(b, null, RectF(0f, 0f, game.width * k, game.height * k), p)
        val d = resources.displayMetrics.density
        tp.textSize = 20f * d; tp.color = Color.WHITE; tp.textAlign = Paint.Align.CENTER
        game.hud(c, tp, width.toFloat(), height.toFloat(), d)
        game.message?.takeIf { now < game.messageUntil }?.let { message(c, it, d) }
    }

    /** Siatka retro i krótki błysk w kolorze motywu, gdy gra przyspiesza. */
    private fun background(px: Pixels, now: Long) {
        val w = game.width.toFloat(); val h = game.height.toFloat()
        px.canvas.drawColor(0xFF120D1A.toInt())
        for (x in 0 until game.width step 8) px.rect(x.toFloat(), 0f, 1f, h, 0xFF1C1428.toInt())
        for (y in 0 until game.height step 8) px.rect(0f, y.toFloat(), w, 1f, 0xFF1C1428.toInt())
        val left = (game.flashUntil - now).coerceIn(0L, FLASH_MS) // przycięte przed zamianą na Int, bo inaczej się przepełnia
        if (left > 0) px.rect(0f, 0f, w, h, (accent and 0x00FFFFFF) or ((left * 60 / FLASH_MS).toInt() shl 24))
    }

    private fun message(c: Canvas, text: String, d: Float) {
        tp.textAlign = Paint.Align.CENTER; tp.textSize = 18f * d; tp.color = Color.WHITE
        val w = min(tp.measureText(text) + 30f * d, width - 16f * d)
        val y = height * 0.42f
        c.drawRoundRect(RectF((width - w) / 2, y - 20f * d, (width + w) / 2, y + 20f * d), 14f * d, 14f * d, Paint().apply { color = 0xE0221833.toInt(); isAntiAlias = true })
        c.drawText(text, width / 2f, y + tp.textSize * 0.35f, tp)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val id = e.getPointerId(e.actionIndex)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (game.over) { game.restart(); return true }
                zones[id] = game.zone(e.getX(e.actionIndex) / k)
                game.tap()
                move(e)
            }
            MotionEvent.ACTION_MOVE -> move(e)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> zones.remove(id)
        }
        return true
    }

    private fun move(e: MotionEvent) {
        for (i in 0 until e.pointerCount) zones[e.getPointerId(i)]?.takeIf { it >= 0 }?.let { game.move(it, e.getX(i) / k, e.getY(i) / k) }
    }

    private companion object { const val SHORT_SIDE = 96; const val FLASH_MS = 900L }
}
