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
 *  - złap Mochi palcem i rzuć nim albo potrząśnij telefonem — dla Mochi to frajda („jupi!”, „nyaha!”),
 *    przy mocnych odbiciach telefon lekko wibruje; kilka odbić z rzędu = COMBO, a od 4 — TURBO:
 *    Mochi przez chwilę sama skacze po ścianach i robi salta (jak w Icy Tower), w tle serduszka/gwiazdki
 *    i światła w kolorze motywu,
 *  - dotknięcie = głaskanie, bardzo długie trzęsienie = wesołe zawroty głowy,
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
            if (shakes.size >= 4) { room.party(); shakes.clear() }
            room.jolt(-ax * 6f, ay * 6f, abs(mag - 9.81f))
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

        // ---- frajda: combo, turbo, salta, cząsteczki ----
        private var combo = 0
        private var lastHit = 0L
        private var comboShowUntil = 0L
        private var turboUntil = 0L
        private var spin = 0f
        private var spinDir = 1f
        private var happyUntil = 0L
        private var lastBuzz = 0L
        private var shakeCount = 0
        private var shakeWindow = 0L
        private val parts = ArrayList<FloatArray>()   // x, y, vx, vy, życie(s), rodzaj, kolor
        private val rng = java.util.Random()
        private val happyWords = listOf("jupi!", "nyaha!", "wiii!", "juhuu!", "hihi!", "jeszcze!", "hop!", "boing!", "nyan~", "wheee!")
        private fun happy() = happyWords[rng.nextInt(happyWords.size)]
        private fun turbo(now: Long) = now < turboUntil

        private val vib: android.os.Vibrator? by lazy {
            try {
                if (android.os.Build.VERSION.SDK_INT >= 31) (context.getSystemService(android.os.VibratorManager::class.java))?.defaultVibrator
                else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator)
            } catch (_: Throwable) { null }
        }

        /** Krótka, lekka wibracja (siła 0..1); nie częściej niż co 70 ms. */
        private fun buzz(strength: Float, ms: Long = 18) {
            val now = System.currentTimeMillis()
            if (now - lastBuzz < 70) return
            lastBuzz = now
            try {
                val v = vib ?: return
                val amp = (30 + strength.coerceIn(0f, 1f) * 170).toInt()
                if (v.hasAmplitudeControl()) v.vibrate(android.os.VibrationEffect.createOneShot(ms, amp))
                else if (strength > 0.5f) v.vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_TICK))
            } catch (_: Throwable) {}
        }

        /** Kolory cząsteczek zależne od motywu (goth: gwiazdki w akcencie i fiolecie, reszta: serduszka). */
        private fun partColor(): Int {
            val goth = cfg.goth()
            val pal = if (goth) intArrayOf(cfg.accentColor, 0xFFB98BFF.toInt(), 0xFFE8E0FF.toInt())
                      else intArrayOf(0xFFFF5FA2.toInt(), 0xFFFF8FB8.toInt(), cfg.accentColor, 0xFFFFE066.toInt())
            return pal[rng.nextInt(pal.size)]
        }

        private fun burst(x: Float, y: Float, n: Int, up: Boolean = false) {
            val goth = cfg.goth()
            repeat(n) {
                val a = rng.nextFloat() * 6.283f
                val sp = 20f + rng.nextFloat() * 50f
                val kind = if (goth) (if (rng.nextInt(3) == 0) 2f else 1f) else (if (rng.nextInt(3) == 0) 2f else 0f)  // 0 serce, 1 gwiazdka, 2 iskra
                parts += floatArrayOf(x, y, kotlin.math.cos(a) * sp, if (up) -abs(kotlin.math.sin(a) * sp) - 15f else kotlin.math.sin(a) * sp, 0.9f + rng.nextFloat() * 0.6f, kind, partColor().toFloat())
            }
            if (parts.size > 140) repeat(parts.size - 140) { parts.removeAt(0) }
        }

        /** Odbicie od ściany: combo, wibracja, okrzyk radości; od 4 odbić z rzędu — TURBO. */
        private fun bounced(now: Long, impact: Float, x: Float, y: Float) {
            combo = if (now - lastHit < 1300) combo + 1 else 1
            lastHit = now
            buzz(min(1f, impact / 420f), if (impact > 300f) 26 else 14)
            burst(x, y, if (turbo(now)) 5 else 3)
            if (combo >= 2) comboShowUntil = now + 1100
            if (combo >= 4 && !turbo(now)) {
                turboUntil = now + 3600
                spinDir = if (vx >= 0) 1f else -1f
                say(listOf("TURBO!", "SUPER!", "JUHUUU!", "SALTO!")[rng.nextInt(4)], 1200)
                buzz(1f, 40)
                burst(mx, my - 10f, 16, up = true)
            } else if (turbo(now)) {
                turboUntil = min(now + 7000, turboUntil + 350)   // każde odbicie przedłuża zabawę
                if (combo % 3 == 0) say("COMBO ×$combo!", 700)
            } else if (impact > 140f && now > bubbleUntil - 600) say(happy(), 800)
        }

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
        fun dizzy() { dizzyUntil = System.currentTimeMillis() + 3000; say("kręci mi się… hihi ✨", 2200) }

        /** Potrząsanie: zabawa (dużo potrząsania z rzędu → wesołe zawroty głowy, nigdy „ała”). */
        fun party() {
            val now = System.currentTimeMillis()
            if (now - shakeWindow > 4000) { shakeWindow = now; shakeCount = 0 }
            shakeCount++
            happyUntil = now + 1500
            if (shakeCount >= 5 && !turbo(now)) { dizzy(); shakeCount = 0 }
            else if (now > bubbleUntil) say(happy(), 900)
        }

        fun jolt(ix: Float, iy: Float, force: Float = 0f) {
            if (held) return
            vx += ix; vy -= abs(iy)
            if (force > 14f) buzz(min(1f, (force - 11f) / 25f) * 0.6f, 12)
        }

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
                val tb = turbo(now)
                if (tb) {
                    // TURBO: Mochi „napędzona” — mniejsza grawitacja (odjęta część), utrzymuje prędkość, kręci salta
                    vx -= ggx * G * dt * 0.6f; vy -= ggy * G * dt * 0.6f
                    val sp = hypot(vx, vy)
                    if (sp < 230f) { val s2 = if (sp < 1f) 1f else sp; vx = vx / s2 * 230f; vy = vy / s2 * 230f; if (sp < 1f) { vx = 160f * spinDir; vy = -160f } }
                    spin += 760f * spinDir * dt
                    if (rng.nextInt(3) == 0) parts += floatArrayOf(mx, my - 10f, 0f, 0f, 0.35f, 2f, partColor().toFloat())  // smuga
                    if (rng.nextInt(6) == 0) parts += floatArrayOf(rng.nextFloat() * LW, LH + 2f, (rng.nextFloat() - 0.5f) * 10f, -25f - rng.nextFloat() * 25f, 3f, if (cfg.goth()) 1f else 0f, partColor().toFloat())  // tło
                } else {
                    vx *= (1f - min(1f, 0.6f * dt))
                    // po turbo salto dokręca się do pozycji pionowej
                    if (spin != 0f) { val r = ((spin % 360f) + 360f) % 360f; spin = if (r < 12f || r > 348f) 0f else spin + (if (r > 180f) 1f else -1f) * 540f * dt }
                }
                mx += vx * dt
                my += vy * dt
                val impact = max(abs(vx), abs(vy))
                var hit = false
                val keep = if (tb) 0.96f else 0.45f   // sprężystość odbicia
                if (mx < 9f) { mx = 9f; if (vx < -60f) hit = true; vx = -vx * keep }
                if (mx > LW - 9f) { mx = LW - 9f; if (vx > 60f) hit = true; vx = -vx * keep }
                if (my > floor) { my = floor; if (vy > 80f) hit = true; vy = -vy * (if (tb) 0.96f else 0.3f); if (!tb) vx *= 0.85f }
                if (my < 26f) { my = 26f; if (vy < -80f) hit = true; vy = -vy * (if (tb) 0.96f else 0.3f) }
                if (hit && impact > 90f) bounced(now, impact, mx, my - 10f)
                if (!tb && turboUntil != 0L) {   // koniec turbo
                    turboUntil = 0L; combo = 0
                    happyUntil = now + 2200; hearts = now + 2000
                    say(listOf("jupi! jeszcze raz!", "ale frajda!", "nyaha! ♥", "huuura!")[rng.nextInt(4)], 1800)
                    burst(mx, my - 12f, 12, up = true)
                    MochiState.pet(context)
                }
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
            // cząsteczki
            val itp = parts.iterator()
            while (itp.hasNext()) {
                val q = itp.next()
                q[0] += q[2] * dt; q[1] += q[3] * dt
                if (q[5] != 2f) q[3] += 12f * dt else { q[2] *= 0.92f; q[3] *= 0.92f }
                q[4] -= dt
                if (q[4] <= 0f) itp.remove()
            }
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
            val speed = hypot(vx, vy)
            val t = ((now / 160) % 4).toInt()
            when {
                held -> { pose.eyes = "happy"; pose.mouth = "open"; pose.arms = "both_up"; pose.dy = t % 2 }
                turbo(now) -> { pose.eyes = "happy"; pose.mouth = "open"; pose.arms = "both_up" }
                now < dizzyUntil -> { pose.eyes = "dizzy"; pose.mouth = "open"; pose.tilt = if (t % 2 == 0) -1 else 1 }
                now < happyUntil -> { pose.eyes = "happy"; pose.mouth = "open"; pose.arms = if (t % 2 == 0) "both_up" else "up_l" }
                now < eatUntil -> { pose.mouth = "chew"; pose.eyes = "happy"; pose.arms = "front" }
                now < hearts -> { pose.eyes = "happy"; pose.mouth = "open"; pose.arms = "both_up" }
                speed > 120f -> { pose.eyes = "happy"; pose.arms = "both_up"; pose.mouth = "open" }
                night -> { pose.eyes = "sleep"; pose.hat = "nightcap" }
                ball != null && abs(vx) > 10f -> { pose.eyes = "happy"; pose.arms = if (t % 2 == 0) "up_l" else "up_r"; pose.dy = t % 2 }
                else -> { if (t == 3 && (now / 640) % 5 == 0L) pose.eyes = "closed"; pose.wag = intArrayOf(-1, 0, 1, 0)[t] }
            }
            bc.save()
            bc.rotate(rot + spin, mx, my - 10f)
            MochiArt.draw(bc, mx.toInt(), my.toInt(), t, pose, col)
            bc.restore()
            if (now < hearts) MochiArt.drawFx(bc, "hearts", mx.toInt(), my.toInt(), t, 4, LW, col)
            if (now < dizzyUntil) MochiArt.drawFx(bc, "stars", mx.toInt(), my.toInt(), t, 4, LW, col)
            if (night && !held) MochiArt.drawFx(bc, "zzz", mx.toInt(), my.toInt(), t, 4, LW, col)
            ball?.let { bl -> ballSprite(bc, bl[0].toInt(), bl[1].toInt()) }
            drawParts(bc)
            if (foodY >= 0f) { p.color = 0xFFFFB36B.toInt(); bc.drawRect(LW - 18f, foodY - 2f, LW - 14f, foodY + 1f, p) }
            c.drawBitmap(b, null, RectF(0f, 0f, LW * k, LH * k), p)
            // licznik combo (jak w Icy Tower): duży, z „wyskoczeniem” przy każdym odbiciu
            if (combo >= 2 && now < comboShowUntil) {
                val pop = 1f + 0.35f * max(0f, 1f - (now - lastHit) / 180f)
                val d = resources.displayMetrics.density
                val cp = Paint().apply { isAntiAlias = true; textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD; textSize = (26f + min(combo, 12) * 1.5f) * d * pop }
                val txt = if (turbo(now)) "TURBO ×$combo" else "COMBO ×$combo"
                cp.color = col.out; cp.style = Paint.Style.STROKE; cp.strokeWidth = 6f * d
                c.drawText(txt, width / 2f, 64f * d, cp)
                cp.style = Paint.Style.FILL; cp.color = if (turbo(now)) cfg.accentColor else Color.WHITE
                c.drawText(txt, width / 2f, 64f * d, cp)
            }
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

        private val beam = android.graphics.Path()

        /** TURBO: pulsujące tło i obracające się snopy światła w kolorze akcentu motywu. */
        private fun drawParty(cv: Canvas, now: Long) {
            if (!turbo(now) && turboUntil == 0L) return
            val left = (turboUntil - now).coerceAtLeast(0L)
            val fade = min(1f, left / 500f)
            val acc = cfg.accentColor
            val pulse = (0.5f + 0.5f * kotlin.math.sin(now / 140.0).toFloat())
            p.color = (acc and 0x00FFFFFF) or (((18 + 40 * pulse) * fade).toInt().coerceIn(0, 255) shl 24)
            cv.drawRect(0f, 0f, LW.toFloat(), LH.toFloat(), p)
            val cx = LW / 2f
            val a0 = now / 900.0
            for (i in 0 until 4) {
                val a = a0 + i * Math.PI / 2
                val l = LH * 1.4f
                beam.reset(); beam.moveTo(cx, -4f)
                beam.lineTo(cx + (kotlin.math.cos(a - 0.12) * l).toFloat(), -4f + (abs(kotlin.math.sin(a - 0.12)) * l).toFloat())
                beam.lineTo(cx + (kotlin.math.cos(a + 0.12) * l).toFloat(), -4f + (abs(kotlin.math.sin(a + 0.12)) * l).toFloat())
                beam.close()
                p.color = (if (i % 2 == 0) acc else 0xFFFFFFFF.toInt()) and 0x00FFFFFF or ((26 * fade).toInt().coerceIn(0, 255) shl 24)
                cv.drawPath(beam, p)
            }
        }

        private fun drawParts(cv: Canvas) {
            for (q in parts) {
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
                        if (hypot(vx, vy) > 200f) { say("wiiii!", 1000); buzz(0.3f, 10) }
                    }
                }
            }
            return true
        }

        private var grabBall = false
    }
}
