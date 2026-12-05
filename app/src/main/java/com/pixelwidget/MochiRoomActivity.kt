package com.pixelwidget

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pokój Mochi: pełna fizyka w 60 klatkach na sekundę.
 *  - grawitacja z akcelerometru: przechyl telefon, a Mochi spadnie na ścianę, sufit albo podłogę,
 *  - złap Mochi palcem i rzuć nim (odbija się od ścian, „ała!” przy mocnym uderzeniu),
 *  - dotknięcie = głaskanie, potrząśnięcie telefonem = zawroty głowy,
 *  - piłka do zabawy (Mochi ją goni i kopie), jedzenie do miski, światło (Mochi śpi po ciemku).
 */
class MochiRoomActivity : Activity(), SensorEventListener {
    private lateinit var room: RoomView
    private var sm: SensorManager? = null
    private var gx = 0f
    private var gy = 1f
    private val shakes = ArrayList<Long>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        room = RoomView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#120D1A")) }
        root.addView(room, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(6), dp(4), dp(6), dp(8)) }
        fun b(t: String, f: () -> Unit) = bar.addView(Button(this).apply { text = t; isAllCaps = false; setOnClickListener { f() } },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        b("Piłka") { room.spawnBall() }
        b("Jedzenie") { room.food() }
        b("Światło") { room.night = !room.night }
        b("Garderoba") { Editors(this, 0) { room.reloadLook() }.wardrobe() }
        b("Gry") { startActivity(android.content.Intent(this, MochiGamesActivity::class.java)) }
        root.addView(bar)
        setContentView(root)
        sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    }

    override fun onResume() {
        super.onResume()
        sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        room.start()
    }

    override fun onPause() {
        sm?.unregisterListener(this)
        room.stop()
        Updater.updateAll(this)
        super.onPause()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val ax = e.values[0]
        val ay = e.values[1]
        val az = e.values[2]
        // wygładzona grawitacja w płaszczyźnie ekranu (x w prawo, y w dół)
        gx = gx * 0.8f + (-ax / 9.81f) * 0.2f
        gy = gy * 0.8f + (ay / 9.81f) * 0.2f
        val mag = sqrt(ax * ax + ay * ay + az * az)
        if (abs(mag - 9.81f) > 11f) {
            val now = System.currentTimeMillis()
            shakes.add(now)
            shakes.removeAll { now - it > 900 }
            if (shakes.size >= 4) { room.dizzy(); shakes.clear() }
            room.jolt(-ax * 6f, ay * 6f)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    inner class RoomView(ctx: Context) : View(ctx), Choreographer.FrameCallback {
        private val LW = 96
        private var LH = 150
        private var k = 4f
        private var buf: Bitmap? = null
        private var cfg = Config.load(ctx)
        private var col = MochiArt.colors(cfg)
        private var running = false
        private var last = 0L
        var night = false

        // Mochi: punkt odniesienia = środek stóp, „dół” zależny od grawitacji
        private var mx = 48f
        private var my = 100f
        private var vx = 0f
        private var vy = 0f
        private var held = false
        private var downAt = 0L
        private var downX = 0f
        private var downY = 0f
        private var lastTouchX = 0f
        private var lastTouchY = 0f
        private var touchVx = 0f
        private var touchVy = 0f
        private var bubble: String? = null
        private var bubbleUntil = 0L
        private var dizzyUntil = 0L
        private var hearts = 0L
        private var eatUntil = 0L
        private var rot = 0f

        // piłka i jedzenie
        private var ball: FloatArray? = null   // x, y, vx, vy
        private var foodY = -1f

        private val p = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
        private val tp = Paint().apply { isAntiAlias = true; color = Color.parseColor("#2A1D38"); textAlign = Paint.Align.CENTER }

        fun reloadLook() { cfg = Config.load(context); MochiArt.fur = MochiState.load(context).fur; col = MochiArt.colors(cfg) }

        init { reloadLook() }

        private var weather: Weather? = null

        fun start() {
            weather = WeatherRepo.cached(context)
            if (!running) { running = true; last = 0L; Choreographer.getInstance().postFrameCallback(this) }
        }
        fun stop() { running = false }

        fun say(s: String, ms: Long = 1800) { bubble = s; bubbleUntil = System.currentTimeMillis() + ms }
        fun dizzy() { dizzyUntil = System.currentTimeMillis() + 5000; say("@_@", 2500) }
        fun jolt(ix: Float, iy: Float) { if (!held) { vx += ix; vy -= abs(iy) } }

        fun spawnBall() { ball = floatArrayOf(LW * 0.7f, 20f, -30f, 0f); say("piłka!") }
        fun food() { foodY = 10f; say("jedzonko?") }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            k = w / LW.toFloat()
            LH = max(80, (h / k).toInt())
            buf = Bitmap.createBitmap(LW, LH, Bitmap.Config.ARGB_8888)
            my = (LH - 8).toFloat()
        }

        override fun doFrame(t: Long) {
            if (!running) return
            val dt = if (last == 0L) 0.016f else min(0.05f, (t - last) / 1e9f)
            last = t
            step(dt)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }

        private val floor get() = (LH - 8).toFloat()

        private fun step(dt: Float) {
            val now = System.currentTimeMillis()
            val G = 320f
            val ggx = gx
            val ggy = if (abs(gx) < 0.15f && abs(gy) < 0.15f) 1f else gy   // telefon płasko: normalnie w dół
            // „dół” Mochi: w stronę dominującej grawitacji
            rot = when {
                abs(ggy) >= abs(ggx) -> if (ggy >= 0) 0f else 180f
                else -> if (ggx > 0) -90f else 90f
            }
            if (!held) {
                vx += ggx * G * dt
                vy += ggy * G * dt
                // pogoń za piłką, gdy stoi na podłodze
                val bl = ball
                if (bl != null && rot == 0f && my >= floor - 0.5f && now > dizzyUntil) {
                    val dir = if (bl[0] > mx) 1f else -1f
                    if (abs(bl[0] - mx) > 6f) vx += dir * 140f * dt
                }
                vx *= (1f - min(1f, 0.6f * dt))
                mx += vx * dt
                my += vy * dt
                val impact = max(abs(vx), abs(vy))
                var hit = false
                if (mx < 9f) { mx = 9f; if (vx < -60f) hit = true; vx = -vx * 0.35f }
                if (mx > LW - 9f) { mx = LW - 9f; if (vx > 60f) hit = true; vx = -vx * 0.35f }
                if (my > floor) { my = floor; if (vy > 80f) hit = true; vy = -vy * 0.3f; vx *= 0.85f }
                if (my < 26f) { my = 26f; if (vy < -80f) hit = true; vy = -vy * 0.3f }
                if (hit && impact > 160f) say(listOf("ała!", "uff!", "hej!")[(now / 300 % 3).toInt()], 900)
            }
            // piłka
            ball?.let { bl ->
                bl[2] += ggx * G * dt
                bl[3] += ggy * G * dt
                bl[0] += bl[2] * dt
                bl[1] += bl[3] * dt
                if (bl[0] < 4f) { bl[0] = 4f; bl[2] = -bl[2] * 0.75f }
                if (bl[0] > LW - 4f) { bl[0] = LW - 4f; bl[2] = -bl[2] * 0.75f }
                if (bl[1] > floor - 3f) { bl[1] = floor - 3f; bl[3] = -bl[3] * 0.7f; bl[2] *= 0.98f }
                if (bl[1] < 4f) { bl[1] = 4f; bl[3] = -bl[3] * 0.7f }
                // kopnięcie
                if (hypot(bl[0] - mx, bl[1] - (my - 6f)) < 10f && !held) {
                    val dir = if (bl[0] >= mx) 1f else -1f
                    bl[2] = dir * (90f + abs(vx)); bl[3] = -120f
                    if (now > bubbleUntil) say(listOf("kop!", "hihi", "łap!")[(now / 200 % 3).toInt()], 700)
                }
            }
            // jedzenie spada do miski, Mochi biegnie i je
            if (foodY >= 0f) {
                foodY += 60f * dt
                if (foodY > floor - 4f) {
                    foodY = floor - 4f
                    val bowlX = LW - 16f
                    if (abs(mx - bowlX) > 6f && rot == 0f && !held) vx += (if (bowlX > mx) 1f else -1f) * 160f * dt
                    else if (eatUntil == 0L) {
                        eatUntil = now + 2500
                        MochiState.feed(context)
                        say("YUM!", 2200)
                    }
                }
            }
            if (eatUntil != 0L && now > eatUntil) { eatUntil = 0L; foodY = -1f }
        }

        override fun onDraw(c: Canvas) {
            val b = buf ?: return
            val bc = Canvas(b)
            val now = System.currentTimeMillis()
            drawRoom(bc)
            // Mochi
            val pose = Pose()
            val st = MochiState.load(context)
            pose.goth = cfg.goth() || st.fur == "black"
            pose.bow = st.level >= 3
            when (st.hat) { "auto", "none" -> {}; else -> pose.hat = st.hat }
            when (st.eyewear) { "glasses" -> pose.glasses = true; "shades" -> pose.shades = true }
            pose.scarf = st.scarf
            val speed = hypot(vx, vy)
            val t = ((now / 160) % 4).toInt()
            when {
                held -> { pose.eyes = "wide"; pose.mouth = "open"; pose.arms = "both_up"; pose.dy = t % 2 }
                now < dizzyUntil -> { pose.eyes = "dizzy"; pose.mouth = "o"; pose.tilt = if (t % 2 == 0) -1 else 1 }
                now < eatUntil -> { pose.mouth = "chew"; pose.eyes = "happy"; pose.arms = "front" }
                now < hearts -> { pose.eyes = "happy"; pose.mouth = "open"; pose.arms = "both_up" }
                speed > 120f -> { pose.eyes = "wide"; pose.arms = "both_up"; pose.mouth = "open" }
                night -> { pose.eyes = "sleep"; pose.hat = "nightcap" }
                ball != null && abs(vx) > 10f -> { pose.eyes = "happy"; pose.arms = if (t % 2 == 0) "up_l" else "up_r"; pose.dy = t % 2 }
                else -> { if (t == 3 && (now / 640) % 5 == 0L) pose.eyes = "closed"; pose.wag = intArrayOf(-1, 0, 1, 0)[t] }
            }
            bc.save()
            bc.rotate(rot, mx, my - 10f)
            MochiArt.draw(bc, mx.toInt(), my.toInt(), t, pose, col)
            bc.restore()
            if (now < hearts) MochiArt.drawFx(bc, "hearts", mx.toInt(), my.toInt(), t, 4, LW, col)
            if (now < dizzyUntil) MochiArt.drawFx(bc, "stars", mx.toInt(), my.toInt(), t, 4, LW, col)
            if (night && !held) MochiArt.drawFx(bc, "zzz", mx.toInt(), my.toInt(), t, 4, LW, col)
            ball?.let { bl -> ballSprite(bc, bl[0].toInt(), bl[1].toInt()) }
            if (foodY >= 0f) { p.color = 0xFFFFB36B.toInt(); bc.drawRect(LW - 18f, foodY - 2f, LW - 14f, foodY + 1f, p) }
            c.drawBitmap(b, null, RectF(0f, 0f, LW * k, LH * k), p)
            // dymek w pełnej rozdzielczości
            val bb = if (now < bubbleUntil) bubble else if (night) null else null
            if (bb != null) {
                tp.textSize = 15f * resources.displayMetrics.density
                val w = tp.measureText(bb) + 24f
                val h = tp.textSize + 16f
                val cx = (mx * k).coerceIn(w / 2 + 8f, width - w / 2 - 8f)
                val top = max(8f, (my - 34f) * k - h)
                val bg = Paint().apply { color = Color.WHITE; isAntiAlias = true }
                val ol = Paint().apply { color = col.out; isAntiAlias = true; style = Paint.Style.STROKE; strokeWidth = 4f }
                c.drawRoundRect(RectF(cx - w / 2, top, cx + w / 2, top + h), 10f, 10f, bg)
                c.drawRoundRect(RectF(cx - w / 2, top, cx + w / 2, top + h), 10f, 10f, ol)
                tp.color = col.eye
                c.drawText(bb, cx, top + h / 2 + tp.textSize * 0.35f, tp)
            }
        }

        private fun f(cv: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) { p.color = color; cv.drawRect(x, y, x + w, y + h, p) }

        private fun drawRoom(cv: Canvas) {
            val wall = if (night) 0xFF120D1F.toInt() else 0xFF2A1F3D.toInt()
            cv.drawColor(wall)
            // cegiełki
            val brick = if (night) 0xFF181127.toInt() else 0xFF33264A.toInt()
            var y = 4
            while (y < LH - 10) {
                var x = if ((y / 8) % 2 == 0) 0 else 6
                while (x < LW) { f(cv, x.toFloat(), y.toFloat(), 10f, 1f, brick); f(cv, x.toFloat(), y.toFloat(), 1f, 6f, brick); x += 12 }
                y += 8
            }
            // okno z niebem
            val w = weather
            val day = (w?.isDay ?: true) && !night
            f(cv, 12f, 14f, 30f, 26f, cfg.accentColor)
            f(cv, 13f, 15f, 28f, 24f, if (day) 0xFF8FC9FF.toInt() else 0xFF1B1840.toInt())
            if (w != null) WeatherIcons.draw(cv, p, WeatherCodes.kind(w.code), day, 17f, 17f, 20f, 0xFF2A2140.toInt())
            f(cv, 26.5f, 15f, 1f, 24f, cfg.accentColor); f(cv, 13f, 26.5f, 28f, 1f, cfg.accentColor)
            // podłoga
            f(cv, 0f, floor + 1f, LW.toFloat(), LH - floor, if (night) 0xFF1E1530.toInt() else 0xFF4A3466.toInt())
            var x = 0
            while (x < LW) { f(cv, x.toFloat(), floor + 1f, 1f, LH - floor, if (night) 0xFF150F22.toInt() else 0xFF3B2A52.toInt()); x += 14 }
            // miska
            f(cv, LW - 21f, floor - 4f, 10f, 5f, col.out)
            f(cv, LW - 20f, floor - 3f, 8f, 3f, col.acc)
            // dywanik
            f(cv, 30f, floor, 36f, 2f, 0xFFFF8FB8.toInt())
            if (night) { p.color = 0x66000000; cv.drawRect(0f, 0f, LW.toFloat(), LH.toFloat(), p) }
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
                    val bl = ball
                    if (bl != null && hypot(bl[0] - lx, bl[1] - ly) < 9f) { held = false; bl[2] = 0f; bl[3] = 0f; grabBall = true; return true }
                    held = hypot(mx - lx, (my - 12f) - ly) < 16f
                    if (held) { vx = 0f; vy = 0f }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dt = 0.016f
                    touchVx = touchVx * 0.5f + (lx - lastTouchX) / dt * 0.5f
                    touchVy = touchVy * 0.5f + (ly - lastTouchY) / dt * 0.5f
                    lastTouchX = lx; lastTouchY = ly
                    if (grabBall) ball?.let { it[0] = lx; it[1] = ly }
                    else if (held) { mx = lx; my = ly + 12f }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val short = System.currentTimeMillis() - downAt < 250 && hypot(lx - downX, ly - downY) < 4f
                    if (grabBall) {
                        ball?.let { it[2] = touchVx.coerceIn(-400f, 400f); it[3] = touchVy.coerceIn(-400f, 400f) }
                        grabBall = false
                    } else if (held && short) {
                        held = false
                        hearts = System.currentTimeMillis() + 1600
                        MochiState.pet(context)
                        say(listOf("purr~ ♥", "Nyaha!", "hehe", "mrrr~", "♥♥♥")[(System.currentTimeMillis() / 100 % 5).toInt()])
                    } else if (held) {
                        held = false
                        vx = touchVx.coerceIn(-500f, 500f)
                        vy = touchVy.coerceIn(-500f, 500f)
                        if (hypot(vx, vy) > 200f) say("wiiii!", 1000)
                    }
                }
            }
            return true
        }

        private var grabBall = false
    }
}
