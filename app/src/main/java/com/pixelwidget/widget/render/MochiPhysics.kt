package com.pixelwidget.widget.render

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.pixelwidget.data.device.BatteryMood
import com.pixelwidget.data.settings.Config
import com.pixelwidget.domain.mochi.Pose
import com.pixelwidget.widget.MochiTicker
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Mochi reaguje na ruch telefonu (akcelerometr, gdy ekran jest włączony):
 *  - przechylenie: zjeżdża po podłodze w stronę, w którą przechylasz, i odbija się od ścian,
 *  - podrzucenie: podskakuje,
 *  - potrząsanie: kręci mu się w głowie (@_@),
 *  - do góry nogami: trzyma się sufitu,
 *  - spadanie telefonu: krzyczy „AAA!”.
 * Widget dostaje nowe klatki najwyżej ~4 razy na sekundę i tylko wtedy, gdy Mochi się rusza.
 */
object MochiPhysics {
    /** pozycja w pokoju: -1 (lewa ściana) .. 1 (prawa), wysokość podskoku (w pikselach logicznych) */
    @Volatile var x = 0f
    @Volatile var y = 0f
    private var vx = 0f
    private var vy = 0f
    @Volatile var upside = false
    @Volatile var squash = 0f
    @Volatile var dizzyUntil = 0L
    @Volatile var screamUntil = 0L
    @Volatile var wheeUntil = 0L
    private val spikes = ArrayList<Long>()
    private var lowSince = 0L
    private var lastT = 0L
    private var lastPush = 0L
    private var wasMoving = false

    private var sm: SensorManager? = null
    private var listener: SensorEventListener? = null
    private var screenRx: BroadcastReceiver? = null
    private val main = Handler(Looper.getMainLooper())

    fun enabled(ctx: Context) = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).getBoolean("mochiMotion", true)
    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit().putBoolean("mochiMotion", on).apply()
        if (on) start(ctx) else stop(ctx)
    }

    fun active(now: Long = System.currentTimeMillis()): Boolean =
        abs(x) > 0.02f || y > 0.3f || upside || now < dizzyUntil || now < screamUntil || now < wheeUntil

    /** Włącza czujnik (z usługi trybu niezawodnego); sam wyłącza się przy zgaszonym ekranie. */
    fun start(ctx: Context) {
        if (!enabled(ctx)) return
        val app = ctx.applicationContext
        if (screenRx == null) {
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (i.action == Intent.ACTION_SCREEN_OFF) sensorOff() else sensorOn(app)
                }
            }
            val f = IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) }
            try { app.registerReceiver(r, f); screenRx = r } catch (_: Throwable) {}
        }
        val pm = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isInteractive) sensorOn(app)
    }

    fun stop(ctx: Context) {
        sensorOff()
        screenRx?.let { try { ctx.applicationContext.unregisterReceiver(it) } catch (_: Throwable) {} }
        screenRx = null
        x = 0f; y = 0f; vx = 0f; vy = 0f; upside = false
    }

    private fun sensorOn(app: Context) {
        if (listener != null) return
        if (MochiTicker.mochiTargets.isEmpty() && !MochiTicker.hasMochi(app)) return
        val m = app.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val s = m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) = onAccel(app, e.values[0], e.values[1], e.values[2], e.timestamp)
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (m.registerListener(l, s, SensorManager.SENSOR_DELAY_UI)) { sm = m; listener = l }
        lastT = 0L
    }

    private fun sensorOff() {
        listener?.let { sm?.unregisterListener(it) }
        listener = null
    }

    /** Krok symulacji: ax, ay, az w m/s² (oś x w prawo, y w górę ekranu). Wspólne z pokojem Mochi w aplikacji. */
    fun onAccel(app: Context, ax: Float, ay: Float, az: Float, tsNanos: Long) {
        val now = System.currentTimeMillis()
        val dt = if (lastT == 0L) 0.06f else min(0.1f, (tsNanos - lastT) / 1e9f)
        lastT = tsNanos
        val mag = sqrt(ax * ax + ay * ay + az * az)
        // potrząsanie: kilka mocnych szarpnięć w krótkim czasie
        if (abs(mag - 9.81f) > 11f) {
            spikes.add(now)
            spikes.removeAll { now - it > 900 }
            if (spikes.size >= 4 && now > dizzyUntil) { dizzyUntil = now + 6000; spikes.clear() }
            vx += (if (ax > 0) -1 else 1) * 2.2f
            vy = max(vy, 9f)
        } else if (mag - 9.81f > 4.5f && ay > 6f && y < 0.5f) {
            vy = 14f  // podrzucenie telefonu w górę
            wheeUntil = now + 1500
        }
        // spadanie (prawie zerowe przyspieszenie)
        if (mag < 2.5f) {
            if (lowSince == 0L) lowSince = now
            if (now - lowSince > 140) screamUntil = now + 2500
        } else lowSince = 0L

        val flat = abs(ax) < 2.2f && abs(ay) < 2.2f
        upside = !flat && ay < -5f
        val gx = if (flat) 0f else -ax / 9.81f       // w prawo dodatnie
        vx += gx * 5.5f * dt
        vx *= (1f - min(1f, 2.4f * dt))
        x += vx * dt
        if (x > 1f) { x = 1f; if (vx > 0.35f) squash = 1f; vx = -vx * 0.45f }
        if (x < -1f) { x = -1f; if (vx < -0.35f) squash = 1f; vx = -vx * 0.45f }
        if (flat && abs(vx) < 0.05f) x *= (1f - min(1f, 0.8f * dt))  // na płasko wraca powoli na środek
        vy -= 40f * dt
        y += vy * dt
        if (y <= 0f) { if (vy < -8f) squash = 1f; y = 0f; vy = 0f }
        squash = max(0f, squash - 3f * dt)

        val moving = abs(vx) > 0.04f || y > 0.2f || squash > 0f
        val interesting = moving || active(now)
        if ((interesting || wasMoving) && now - lastPush > 240) {
            lastPush = now
            wasMoving = interesting
            main.post { MochiTicker.mochiTick(app) }
        }
    }

    /** Nakłada fizykę na pozę i dymek. */
    fun apply(p: Pose, now: Long): String? {
        var bubble: String? = null
        if (now < dizzyUntil) { p.eyes = "dizzy"; p.mouth = "open"; p.tilt = if ((now / 300) % 2 == 0L) -1 else 1; bubble = "@_@ hihi" }
        if (now < screamUntil) { p.eyes = "happy"; p.mouth = "open"; p.arms = "both_up"; bubble = "WIIII!" }
        else if (now < wheeUntil || y > 2f) { p.eyes = "happy"; p.mouth = "open"; p.arms = "both_up"; if (bubble == null) bubble = "WHEE!" }
        if (abs(vx) > 0.5f && now >= dizzyUntil) { p.eyes = "happy"; p.mouth = "open"; p.arms = if (vx > 0) "up_l" else "up_r"; if (bubble == null) bubble = "wiii~" }
        if (squash > 0.3f) { p.dy = 1; if (bubble == null) bubble = if ((now / 700) % 2 == 0L) "boing!" else "hop!" }
        if (upside && bubble == null) bubble = "hej! odwróć!"
        return bubble
    }
}

/**
 * Spacery Mochi: co kilkanaście–kilkadziesiąt sekund (przy włączonym ekranie) Mochi przechodzi w inne miejsce
 * swojego kawałka widgetu — krok po kroku, ~4 klatki na sekundę — i tam zostaje.
 */
object MochiWalk {
    /** pozycja -1 (lewo) .. 1 (prawo) i cel spaceru */
    @Volatile var x = 0.2f
    @Volatile var target = 0.2f
    @Volatile var walking = false
    @Volatile var step = 0
    private var scheduled = false
    private val main = Handler(Looper.getMainLooper())
    private val rnd = java.util.Random()

    fun enabled(ctx: Context) = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).getBoolean("mochiWalk", true)
    fun setEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit().putBoolean("mochiWalk", on).apply()
        if (on) schedule(ctx) else { walking = false }
    }

    /** kierunek patrzenia podczas spaceru */
    fun dir(): Int = if (target > x) 1 else -1

    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        if (scheduled || !enabled(app)) return
        scheduled = true
        // przy niskiej baterii Mochi biega nerwowo: częściej i szybciej
        val delay = when (BatteryMood.walkTier(app)) {
            3 -> 1_500L + rnd.nextInt(3_000)
            2 -> 4_000L + rnd.nextInt(8_000)
            1 -> 8_000L + rnd.nextInt(16_000)
            else -> 12_000L + rnd.nextInt(30_000)
        }
        main.postDelayed({ scheduled = false; start(app) }, delay)
    }

    private fun screenOn(app: Context) = try { (app.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive } catch (_: Throwable) { false }

    private fun start(app: Context) {
        if (!enabled(app)) return
        if (!screenOn(app) || MochiTicker.mochiTargets.isEmpty() || MochiPhysics.active()) { schedule(app); return }
        if (BatteryMood.walkTier(app) < 0) { schedule(app); return }   // niska bateria: Mochi siedzi i oszczędza prąd
        var t: Float
        var guard = 0
        do { t = rnd.nextFloat() * 1.8f - 0.9f; guard++ } while (abs(t - x) < 0.45f && guard < 10)
        target = t
        walking = true
        step = 0
        tick(app)
    }

    private fun tick(app: Context) {
        if (!walking) return
        if (MochiPhysics.active() || !screenOn(app)) { walking = false; schedule(app); return }
        val d = target - x
        val tier = BatteryMood.walkTier(app)
        val s = when (tier) { 3 -> 0.22f; 2 -> 0.16f; else -> 0.11f }
        if (abs(d) <= s) {
            x = target
            walking = false
            MochiTicker.mochiTick(app)   // z powrotem zwykła animacja w nowym miejscu
            schedule(app)
            return
        }
        x += if (d > 0) s else -s
        step++
        MochiTicker.mochiTick(app)
        main.postDelayed({ tick(app) }, if (tier >= 2) 200L else 250L)
    }
}
