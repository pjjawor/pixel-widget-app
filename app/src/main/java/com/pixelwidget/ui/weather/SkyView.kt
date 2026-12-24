package com.pixelwidget.ui.weather

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.provider.Settings
import android.view.View
import com.pixelwidget.data.weather.WeatherCodes
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Animowane tło karty pogody: deszcz spada skośnie, śnieg wiruje, słońce delikatnie pulsuje promieniami,
 * chmury dryfują, w nocy migoczą gwiazdy, przy burzy co jakiś czas błyska.
 * Rysuje tylko, gdy jest na ekranie; przy „Usuń animacje” w systemie pokazuje nieruchomą klatkę.
 */
class SkyView(ctx: Context, private val code: Int, private val day: Boolean) : View(ctx) {

    private val kind = WeatherCodes.kind(code)
    private val d = resources.displayMetrics.density
    private val rnd = Random(code * 31 + if (day) 1 else 0)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val start = System.nanoTime()
    private val still: Boolean = try {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Throwable) { false }

    private class Drop(var x: Float, var y: Float, val len: Float, val speed: Float, val a: Int)
    private class Flake(var x: Float, var y: Float, val r: Float, val speed: Float, val phase: Float)
    private class Star(val x: Float, val y: Float, val r: Float, val phase: Float)
    private class Cloud(var x: Float, val y: Float, val s: Float, val speed: Float, val a: Int)

    private val drops = ArrayList<Drop>()
    private val flakes = ArrayList<Flake>()
    private val stars = ArrayList<Star>()
    private val clouds = ArrayList<Cloud>()
    private var lastT = 0f
    private var flash = 0f

    private val rainy = kind == WeatherCodes.Kind.RAIN || kind == WeatherCodes.Kind.STORM
    private val snowy = kind == WeatherCodes.Kind.SNOW
    private val heavy = code in setOf(63, 65, 67, 81, 82, 95, 96, 99)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        drops.clear(); flakes.clear(); stars.clear(); clouds.clear()
        if (w == 0 || h == 0) return
        if (rainy) repeat(if (heavy) 90 else 50) {
            drops += Drop(rnd.nextFloat() * w * 1.2f, rnd.nextFloat() * h, (10 + rnd.nextFloat() * 14) * d, (520 + rnd.nextFloat() * 380) * d, 70 + rnd.nextInt(90))
        }
        if (snowy) repeat(55) {
            flakes += Flake(rnd.nextFloat() * w, rnd.nextFloat() * h, (1.4f + rnd.nextFloat() * 2.4f) * d, (22 + rnd.nextFloat() * 40) * d, rnd.nextFloat() * 6.28f)
        }
        if (!day && (kind == WeatherCodes.Kind.CLEAR || kind == WeatherCodes.Kind.PARTLY)) repeat(40) {
            stars += Star(rnd.nextFloat() * w, rnd.nextFloat() * h * 0.75f, (0.6f + rnd.nextFloat() * 1.3f) * d, rnd.nextFloat() * 6.28f)
        }
        val nClouds = when (kind) {
            WeatherCodes.Kind.CLEAR -> 0; WeatherCodes.Kind.PARTLY -> 3; WeatherCodes.Kind.FOG -> 5
            else -> 4
        }
        repeat(nClouds) {
            clouds += Cloud(rnd.nextFloat() * w, h * (0.08f + rnd.nextFloat() * 0.5f), (60 + rnd.nextFloat() * 70) * d,
                (6 + rnd.nextFloat() * 10) * d, if (kind == WeatherCodes.Kind.FOG) 34 else if (day) 40 else 26)
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); postInvalidateOnAnimation() }

    /** Promień zaokrąglenia karty, w której leży niebo (rysujemy tylko wewnątrz — promienie nie wystają za rogi). */
    var cornerRadius = 0f
    private val clip = android.graphics.Path()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (cornerRadius > 0f) {
            clip.reset()
            clip.addRoundRect(0f, 0f, w, h, cornerRadius, cornerRadius, android.graphics.Path.Direction.CW)
            c.clipPath(clip)
        }
        val t = if (still) 2f else (System.nanoTime() - start) / 1e9f
        val dt = (t - lastT).coerceIn(0f, 0.05f)
        lastT = t

        // gwiazdy
        for (s in stars) {
            val a = (0.45f + 0.55f * (0.5f + 0.5f * sin(t * 1.6f + s.phase))).coerceIn(0f, 1f)
            p.color = Color.argb((a * 200).toInt(), 255, 255, 255)
            c.drawCircle(s.x, s.y, s.r, p)
        }
        // słońce: poświata i obracające się promienie w prawym górnym rogu
        if (day && (kind == WeatherCodes.Kind.CLEAR || kind == WeatherCodes.Kind.PARTLY)) {
            val cx = w * 0.82f; val cy = h * 0.2f
            val pulse = 1f + 0.06f * sin(t * 1.3f)
            val r = 120 * d * pulse
            p.shader = RadialGradient(cx, cy, r, intArrayOf(0x55FFE9A0, 0x22FFD36B, 0x00FFD36B), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            p.shader = null
            c.save()
            c.rotate(t * 6f, cx, cy)
            p.color = 0x26FFF2C0
            val path = Path()
            for (i in 0 until 12) {
                val a0 = (i * 30.0) * PI / 180.0
                val a1 = a0 + 0.09
                path.reset()
                path.moveTo(cx, cy)
                path.lineTo(cx + (cos(a0) * r * 2.2).toFloat(), cy + (sin(a0) * r * 2.2).toFloat())
                path.lineTo(cx + (cos(a1) * r * 2.2).toFloat(), cy + (sin(a1) * r * 2.2).toFloat())
                path.close()
                c.drawPath(path, p)
            }
            c.restore()
        }
        // chmury: miękkie owale dryfujące w prawo
        for (cl in clouds) {
            if (!still) { cl.x += cl.speed * dt; if (cl.x - cl.s * 1.5f > w) cl.x = -cl.s * 1.5f }
            p.color = Color.argb(cl.a, 255, 255, 255)
            c.drawOval(cl.x - cl.s, cl.y - cl.s * 0.28f, cl.x + cl.s, cl.y + cl.s * 0.28f, p)
            c.drawOval(cl.x - cl.s * 0.55f, cl.y - cl.s * 0.5f, cl.x + cl.s * 0.35f, cl.y + cl.s * 0.15f, p)
        }
        // deszcz: skośne kreski
        if (drops.isNotEmpty()) {
            p.strokeWidth = 1.4f * d; p.strokeCap = Paint.Cap.ROUND
            for (r in drops) {
                if (!still) {
                    r.y += r.speed * dt; r.x -= r.speed * dt * 0.18f
                    if (r.y > h + r.len) { r.y = -r.len - rnd.nextFloat() * h * 0.3f; r.x = rnd.nextFloat() * w * 1.2f }
                }
                p.color = Color.argb(r.a, 200, 225, 255)
                c.drawLine(r.x, r.y, r.x + r.len * 0.18f, r.y - r.len, p)
            }
        }
        // śnieg: płatki opadają z lekkim kołysaniem
        for (f in flakes) {
            if (!still) {
                f.y += f.speed * dt
                if (f.y > h + f.r) { f.y = -f.r; f.x = rnd.nextFloat() * w }
            }
            p.color = 0xDDFFFFFF.toInt()
            c.drawCircle(f.x + sin(t * 1.2f + f.phase) * 8 * d, f.y, f.r, p)
        }
        // mgła: przesuwający się poziomy welon
        if (kind == WeatherCodes.Kind.FOG) {
            val off = (t * 12 * d) % w
            p.shader = LinearGradient(-off, 0f, w - off, 0f, intArrayOf(0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF), null, Shader.TileMode.MIRROR)
            c.drawRect(0f, h * 0.45f, w, h, p)
            p.shader = null
        }
        // burza: krótki błysk co kilka sekund
        if (kind == WeatherCodes.Kind.STORM && !still) {
            if (flash <= 0f && rnd.nextFloat() < dt * 0.22f) flash = 1f
            if (flash > 0f) {
                c.drawColor(Color.argb((flash * 110).toInt(), 255, 255, 255))
                flash -= dt * 4f
            }
        }
        if (!still && isShown) postInvalidateOnAnimation()
    }
}
