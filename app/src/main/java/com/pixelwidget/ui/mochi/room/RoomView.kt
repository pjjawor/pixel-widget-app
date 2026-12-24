package com.pixelwidget.ui.mochi.room

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.weather.Weather
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.domain.mochi.MochiState
import com.pixelwidget.domain.mochi.Pose
import com.pixelwidget.widget.render.MochiArt
import com.pixelwidget.widget.render.WeatherIcons
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Rysuje pokój Mochi w stylu pixel art i przyjmuje dotyk; ruch liczy [RoomWorld]. */
class RoomView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
    val world = RoomWorld(ctx)

    private var k = 4f
    private var buf: Bitmap? = null
    private var cfg = Config.load(ctx)
    private var col = MochiArt.colors(cfg)
    private var running = false
    private var last = 0L

    private var downAt = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var touchVx = 0f
    private var touchVy = 0f

    private val p = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
    private val tp = Paint().apply { isAntiAlias = true; color = Color.parseColor("#2A1D38"); textAlign = Paint.Align.CENTER }

    fun reloadLook() { cfg = Config.load(context); MochiArt.fur = MochiState.load(context).fur; col = MochiArt.colors(cfg); world.goth = cfg.goth(); world.accent = cfg.accentColor }

    init { reloadLook() }

    private var weather: Weather? = null

    fun start() {
        weather = WeatherRepo.cached(context)
        if (!running) { running = true; last = 0L; Choreographer.getInstance().postFrameCallback(this) }
    }
    fun stop() { running = false }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        k = w / world.LW.toFloat()
        world.LH = max(80, (h / k).toInt())
        buf = Bitmap.createBitmap(world.LW, world.LH, Bitmap.Config.ARGB_8888)
        world.my = (world.LH - 8).toFloat()
    }

    override fun doFrame(t: Long) {
        if (!running) return
        val dt = if (last == 0L) 0.016f else min(0.05f, (t - last) / 1e9f)
        last = t
        world.step(dt)
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDraw(c: Canvas) {
        val b = buf ?: return
        val bc = Canvas(b)
        val now = System.currentTimeMillis()
        drawRoom(bc)
        drawParty(bc, now)
        // Mochi
        val pose = Pose()
        val st = MochiState.load(context)
        pose.goth = cfg.goth() || st.fur == "black"
        pose.bow = st.level >= 3
        when (st.hat) { "auto", "none" -> {}; else -> pose.hat = st.hat }
        when (st.eyewear) { "glasses" -> pose.glasses = true; "shades" -> pose.shades = true }
        pose.scarf = st.scarf
        val speed = hypot(world.vx, world.vy)
        val t = ((now / 160) % 4).toInt()
        when {
            world.held -> { pose.eyes = "happy"; pose.mouth = "open"; pose.arms = "both_up"; pose.dy = t % 2 }
            world.turbo(now) -> { pose.eyes = "happy"; pose.mouth = "open"; pose.arms = "both_up" }
            now < world.dizzyUntil -> { pose.eyes = "dizzy"; pose.mouth = "open"; pose.tilt = if (t % 2 == 0) -1 else 1 }
            now < world.happyUntil -> { pose.eyes = "happy"; pose.mouth = "open"; pose.arms = if (t % 2 == 0) "both_up" else "up_l" }
            now < world.eatUntil -> { pose.mouth = "chew"; pose.eyes = "happy"; pose.arms = "front" }
            now < world.hearts -> { pose.eyes = "happy"; pose.mouth = "open"; pose.arms = "both_up" }
            speed > 120f -> { pose.eyes = "happy"; pose.arms = "both_up"; pose.mouth = "open" }
            world.night -> { pose.eyes = "sleep"; pose.hat = "nightcap" }
            world.ball != null && abs(world.vx) > 10f -> { pose.eyes = "happy"; pose.arms = if (t % 2 == 0) "up_l" else "up_r"; pose.dy = t % 2 }
            else -> { if (t == 3 && (now / 640) % 5 == 0L) pose.eyes = "closed"; pose.wag = intArrayOf(-1, 0, 1, 0)[t] }
        }
        bc.save()
        bc.rotate(world.rot + world.spin, world.mx, world.my - 10f)
        MochiArt.draw(bc, world.mx.toInt(), world.my.toInt(), t, pose, col)
        bc.restore()
        if (now < world.hearts) MochiArt.drawFx(bc, "hearts", world.mx.toInt(), world.my.toInt(), t, 4, world.LW, col)
        if (now < world.dizzyUntil) MochiArt.drawFx(bc, "stars", world.mx.toInt(), world.my.toInt(), t, 4, world.LW, col)
        if (world.night && !world.held) MochiArt.drawFx(bc, "zzz", world.mx.toInt(), world.my.toInt(), t, 4, world.LW, col)
        world.ball?.let { bl -> ballSprite(bc, bl[0].toInt(), bl[1].toInt()) }
        drawParts(bc)
        if (world.foodY >= 0f) { p.color = 0xFFFFB36B.toInt(); bc.drawRect(world.LW - 18f, world.foodY - 2f, world.LW - 14f, world.foodY + 1f, p) }
        c.drawBitmap(b, null, RectF(0f, 0f, world.LW * k, world.LH * k), p)
        // licznik world.combo (jak w Icy Tower): duży, z „wyskoczeniem” przy każdym odbiciu
        if (world.combo >= 2 && now < world.comboShowUntil) {
            val pop = 1f + 0.35f * max(0f, 1f - (now - world.lastHit) / 180f)
            val d = resources.displayMetrics.density
            val cp = Paint().apply { isAntiAlias = true; textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD; textSize = (26f + min(world.combo, 12) * 1.5f) * d * pop }
            val txt = if (world.turbo(now)) "TURBO ×${world.combo}" else "COMBO ×${world.combo}"
            cp.color = col.out; cp.style = Paint.Style.STROKE; cp.strokeWidth = 6f * d
            c.drawText(txt, width / 2f, 64f * d, cp)
            cp.style = Paint.Style.FILL; cp.color = if (world.turbo(now)) cfg.accentColor else Color.WHITE
            c.drawText(txt, width / 2f, 64f * d, cp)
        }
        // dymek w pełnej rozdzielczości
        val bb = if (now < world.bubbleUntil) world.bubble else if (world.night) null else null
        if (bb != null) {
            tp.textSize = 15f * resources.displayMetrics.density
            val w = tp.measureText(bb) + 24f
            val h = tp.textSize + 16f
            val cx = (world.mx * k).coerceIn(w / 2 + 8f, width - w / 2 - 8f)
            val top = max(8f, (world.my - 34f) * k - h)
            val bg = Paint().apply { color = Color.WHITE; isAntiAlias = true }
            val ol = Paint().apply { color = col.out; isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 4f }
            c.drawRoundRect(RectF(cx - w / 2, top, cx + w / 2, top + h), 10f, 10f, bg)
            c.drawRoundRect(RectF(cx - w / 2, top, cx + w / 2, top + h), 10f, 10f, ol)
            tp.color = col.eye
            c.drawText(bb, cx, top + h / 2 + tp.textSize * 0.35f, tp)
        }
    }

    private fun f(cv: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) { p.color = color; cv.drawRect(x, y, x + w, y + h, p) }

    private val beam = android.graphics.Path()

    /** TURBO: pulsujące tło i obracające się snopy światła w kolorze akcentu motywu. */
    private fun drawParty(cv: Canvas, now: Long) {
        if (!world.turbo(now) && world.turboUntil == 0L) return
        val left = (world.turboUntil - now).coerceAtLeast(0L)
        val fade = min(1f, left / 500f)
        val acc = cfg.accentColor
        val pulse = (0.5f + 0.5f * kotlin.math.sin(now / 140.0).toFloat())
        p.color = (acc and 0x00FFFFFF) or (((18 + 40 * pulse) * fade).toInt().coerceIn(0, 255) shl 24)
        cv.drawRect(0f, 0f, world.LW.toFloat(), world.LH.toFloat(), p)
        val cx = world.LW / 2f
        val a0 = now / 900.0
        for (i in 0 until 4) {
            val a = a0 + i * Math.PI / 2
            val l = world.LH * 1.4f
            beam.reset(); beam.moveTo(cx, -4f)
            beam.lineTo(cx + (kotlin.math.cos(a - 0.12) * l).toFloat(), -4f + (abs(kotlin.math.sin(a - 0.12)) * l).toFloat())
            beam.lineTo(cx + (kotlin.math.cos(a + 0.12) * l).toFloat(), -4f + (abs(kotlin.math.sin(a + 0.12)) * l).toFloat())
            beam.close()
            p.color = (if (i % 2 == 0) acc else 0xFFFFFFFF.toInt()) and 0x00FFFFFF or ((26 * fade).toInt().coerceIn(0, 255) shl 24)
            cv.drawPath(beam, p)
        }
    }

    private fun drawParts(cv: Canvas) {
        for (q in world.parts) {
            val x = q[0].toInt(); val y = q[1].toInt(); val c0 = q[6].toInt()
            val a = (min(1f, q[4] / 0.4f) * 255).toInt()
            val c = (c0 and 0x00FFFFFF) or (a shl 24)
            when (q[5].toInt()) {
                0 -> { // serduszko 5×4
                    f(cv, x - 2f, y - 1f, 2f, 1f, c); f(cv, x + 1f, y - 1f, 2f, 1f, c)
                    f(cv, x - 2f, y.toFloat(), 5f, 1f, c); f(cv, x - 1f, y + 1f, 3f, 1f, c); f(cv, x.toFloat(), y + 2f, 1f, 1f, c)
                }
                1 -> { f(cv, x.toFloat(), y - 2f, 1f, 5f, c); f(cv, x - 2f, y.toFloat(), 5f, 1f, c) }   // gwiazdka
                else -> f(cv, x.toFloat(), y.toFloat(), 1f, 1f, c)                                       // iskra
            }
        }
    }

    private fun drawRoom(cv: Canvas) {
        val wall = if (world.night) 0xFF120D1F.toInt() else 0xFF2A1F3D.toInt()
        cv.drawColor(wall)
        // cegiełki
        val brick = if (world.night) 0xFF181127.toInt() else 0xFF33264A.toInt()
        var y = 4
        while (y < world.LH - 10) {
            var x = if ((y / 8) % 2 == 0) 0 else 6
            while (x < world.LW) { f(cv, x.toFloat(), y.toFloat(), 10f, 1f, brick); f(cv, x.toFloat(), y.toFloat(), 1f, 6f, brick); x += 12 }
            y += 8
        }
        // okno z niebem
        val w = weather
        val day = (w?.isDay ?: true) && !world.night
        f(cv, 12f, 14f, 30f, 26f, cfg.accentColor)
        f(cv, 13f, 15f, 28f, 24f, if (day) 0xFF8FC9FF.toInt() else 0xFF1B1840.toInt())
        if (w != null) WeatherIcons.draw(cv, p, WeatherCodes.kind(w.code), day, 17f, 17f, 20f, 0xFF2A2140.toInt())
        f(cv, 26.5f, 15f, 1f, 24f, cfg.accentColor); f(cv, 13f, 26.5f, 28f, 1f, cfg.accentColor)
        // podłoga
        f(cv, 0f, world.floor + 1f, world.LW.toFloat(), world.LH - world.floor, if (world.night) 0xFF1E1530.toInt() else 0xFF4A3466.toInt())
        var x = 0
        while (x < world.LW) { f(cv, x.toFloat(), world.floor + 1f, 1f, world.LH - world.floor, if (world.night) 0xFF150F22.toInt() else 0xFF3B2A52.toInt()); x += 14 }
        // miska
        f(cv, world.LW - 21f, world.floor - 4f, 10f, 5f, col.out)
        f(cv, world.LW - 20f, world.floor - 3f, 8f, 3f, col.acc)
        // dywanik
        f(cv, 30f, world.floor, 36f, 2f, 0xFFFF8FB8.toInt())
        if (world.night) { p.color = 0x66000000; cv.drawRect(0f, 0f, world.LW.toFloat(), world.LH.toFloat(), p) }
    }

    private fun ballSprite(cv: Canvas, x: Int, y: Int) {
        f(cv, x - 3f, y - 4f, 6f, 8f, col.out); f(cv, x - 4f, y - 3f, 8f, 6f, col.out)
        f(cv, x - 2f, y - 3f, 4f, 6f, 0xFFFF5FA2.toInt()); f(cv, x - 3f, y - 2f, 6f, 4f, 0xFFFF5FA2.toInt())
        f(cv, x - 1f, y - 2f, 1f, 1f, Color.WHITE)
        f(cv, x - 3f, y.toFloat(), 6f, 1f, 0xFFFFD75E.toInt())
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val lx = e.x / k
        val ly = e.y / k
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downAt = System.currentTimeMillis(); downX = lx; downY = ly
                lastTouchX = lx; lastTouchY = ly; touchVx = 0f; touchVy = 0f
                // złapanie piłki albo Mochi
                val bl = world.ball
                if (bl != null && hypot(bl[0] - lx, bl[1] - ly) < 9f) { world.held = false; bl[2] = 0f; bl[3] = 0f; grabBall = true; return true }
                world.held = hypot(world.mx - lx, (world.my - 12f) - ly) < 16f
                if (world.held) { world.vx = 0f; world.vy = 0f }
            }
            MotionEvent.ACTION_MOVE -> {
                val dt = 0.016f
                touchVx = touchVx * 0.5f + (lx - lastTouchX) / dt * 0.5f
                touchVy = touchVy * 0.5f + (ly - lastTouchY) / dt * 0.5f
                lastTouchX = lx; lastTouchY = ly
                if (grabBall) world.ball?.let { it[0] = lx; it[1] = ly }
                else if (world.held) { world.mx = lx; world.my = ly + 12f }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val short = System.currentTimeMillis() - downAt < 250 && hypot(lx - downX, ly - downY) < 4f
                if (grabBall) {
                    world.ball?.let { it[2] = touchVx.coerceIn(-400f, 400f); it[3] = touchVy.coerceIn(-400f, 400f) }
                    grabBall = false
                } else if (world.held && short) {
                    world.held = false
                    world.hearts = System.currentTimeMillis() + 1600
                    MochiState.pet(context)
                    world.say(listOf("purr~ ♥", "Nyaha!", "hehe", "mrrr~", "♥♥♥")[(System.currentTimeMillis() / 100 % 5).toInt()])
                } else if (world.held) {
                    world.held = false
                    world.vx = touchVx.coerceIn(-500f, 500f)
                    world.vy = touchVy.coerceIn(-500f, 500f)
                    if (hypot(world.vx, world.vy) > 200f) { world.say("wiiii!", 1000); world.buzz(0.3f, 10) }
                }
            }
        }
        return true
    }

    private var grabBall = false
}
