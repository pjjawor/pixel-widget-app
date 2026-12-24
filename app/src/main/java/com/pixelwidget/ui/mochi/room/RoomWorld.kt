package com.pixelwidget.ui.mochi.room

import android.content.Context
import android.graphics.Color
import com.pixelwidget.domain.mochi.MochiState
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Świat pokoju Mochi: położenie i ruch Mochi, piłki, jedzenia i cząsteczek. Liczy samą fizykę — rysuje [RoomView].
 * Jednostka to „piksel” pokoju (szerokość [LW]); [gx], [gy] — grawitacja z czujnika, [goth] i [accent] — kolory motywu.
 */
class RoomWorld(private val ctx: Context) {
    var gx = 0f
    var gy = 1f
    var goth = false
    var accent = Color.WHITE

    val LW = 96

    var LH = 150

    var night = false

    // Mochi: punkt odniesienia = środek stóp, „dół” zależny od grawitacji
    var mx = 48f

    var my = 100f

    var vx = 0f

    var vy = 0f

    var held = false

    var bubble: String? = null

    var bubbleUntil = 0L

    var dizzyUntil = 0L

    var hearts = 0L

    var eatUntil = 0L

    var rot = 0f

    var combo = 0

    var lastHit = 0L

    var comboShowUntil = 0L

    var turboUntil = 0L

    var spin = 0f

    private var spinDir = 1f

    var happyUntil = 0L

    private var lastBuzz = 0L

    private var shakeCount = 0

    private var shakeWindow = 0L

    val parts = ArrayList<FloatArray>()   // x, y, vx, vy, życie(s), rodzaj, kolor

    private val rng = java.util.Random()

    private val happyWords = listOf("jupi!", "nyaha!", "wiii!", "juhuu!", "hihi!", "jeszcze!", "hop!", "boing!", "nyan~", "wheee!")

    private fun happy() = happyWords[rng.nextInt(happyWords.size)]

    fun turbo(now: Long) = now < turboUntil

    private val vib: android.os.Vibrator? by lazy {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(android.os.VibratorManager::class.java))?.defaultVibrator
            else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator)
        } catch (_: Throwable) { null }
    }

    /** Krótka, lekka wibracja (siła 0..1); nie częściej niż co 70 ms. */
    fun buzz(strength: Float, ms: Long = 18) {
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
        val goth = goth
        val pal = if (goth) intArrayOf(accent, 0xFFB98BFF.toInt(), 0xFFE8E0FF.toInt())
                  else intArrayOf(0xFFFF5FA2.toInt(), 0xFFFF8FB8.toInt(), accent, 0xFFFFE066.toInt())
        return pal[rng.nextInt(pal.size)]
    }

    private fun burst(x: Float, y: Float, n: Int, up: Boolean = false) {
        val goth = goth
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
    var ball: FloatArray? = null   // x, y, vx, vy

    var foodY = -1f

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

    val floor get() = (LH - 8).toFloat()

    fun step(dt: Float) {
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
                if (rng.nextInt(6) == 0) parts += floatArrayOf(rng.nextFloat() * LW, LH + 2f, (rng.nextFloat() - 0.5f) * 10f, -25f - rng.nextFloat() * 25f, 3f, if (goth) 1f else 0f, partColor().toFloat())  // tło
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
                MochiState.pet(ctx)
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
                    MochiState.feed(ctx)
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
}
