package com.pixelwidget.widget.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.weather.WeatherCodes
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Animowana ikona pogody na widgecie. Launcher nie odtwarza zwykłych animacji, więc — jak przy Mochi —
 * podajemy kilka klatek w ViewFlipper (deszcz spada z chmurki, promienie słońca się obracają, piorun błyska,
 * płatki śniegu opadają). Główna ikona pogody nie jest wtedy rysowana w tle widgetu, tylko w klatkach nad nim.
 *
 * Działa na Androidzie 12+ (położenie nakładki ustawiane z kodu). Wyłącza się w oszczędzaniu baterii
 * i przy systemowym „Usuń animacje”.
 */
object WeatherFx {
    class Spot(val rect: RectF, val code: Int, val day: Boolean, val pixel: Boolean, val scale: Int, val outline: Int?)

    private val rec = ThreadLocal<ArrayList<Spot>?>()

    val MODES = listOf("full" to "Pełne (płynne)", "subtle" to "Subtelne (wolniej)", "off" to "Wyłączone")

    /** Czy w ogóle animować (ustawienie, system, bateria). */
    fun enabled(ctx: Context, cfg: Config): Boolean {
        if (cfg.animations == "off" || Build.VERSION.SDK_INT < 31) return false
        return try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            val saver = pm.isPowerSaveMode
            val still = Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            !saver && !still
        } catch (_: Throwable) { true }
    }

    /** Czy ta pogoda ma animację (pochmurno i mgła — nie). */
    fun animated(code: Int, day: Boolean): Boolean = when (WeatherCodes.kind(code)) {
        WeatherCodes.Kind.RAIN, WeatherCodes.Kind.SNOW, WeatherCodes.Kind.STORM -> true
        WeatherCodes.Kind.CLEAR, WeatherCodes.Kind.PARTLY -> true
        else -> false
    }

    fun start() = rec.set(ArrayList())

    /**
     * Wołane przez rysującego główną ikonę pogody. true = ikona trafi do klatek animacji, więc NIE rysuj jej w tle.
     * [x],[y],[s] w jednostkach logicznych płótna; [scale] = ile pikseli bitmapy na jednostkę.
     */
    fun claim(code: Int, day: Boolean, x: Float, y: Float, s: Float, pixel: Boolean, scale: Int, outline: Int?): Boolean {
        val l = rec.get() ?: return false
        if (!animated(code, day) || l.isNotEmpty()) return false
        l += Spot(RectF(x * scale, y * scale, (x + s) * scale, (y + s) * scale), code, day, pixel, scale, outline)
        return true
    }

    fun finish(): Spot? { val l = rec.get(); rec.set(null); return l?.firstOrNull() }

    /** Klatki ikony (przezroczyste tło) i odstęp między nimi w ms. */
    fun frames(spot: Spot, subtle: Boolean): Pair<List<Bitmap>, Int> {
        val n = if (subtle) 4 else 6
        val out = ArrayList<Bitmap>(n)
        if (spot.pixel) {
            // pixel art: rysujemy na małej siatce i powiększamy bez wygładzania
            val s = max(4f, spot.rect.width() / spot.scale)
            val lowS = s.roundToInt()
            val k = max(1, min(spot.scale, 120 / max(1, lowS)))
            val p = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
            for (i in 0 until n) {
                val low = Bitmap.createBitmap(lowS, lowS, Bitmap.Config.ARGB_8888)
                WeatherIcons.draw(Canvas(low), p, WeatherCodes.kind(spot.code), spot.day, 0f, 0f, s, spot.outline, i.toFloat() / n)
                out += if (k > 1) Bitmap.createScaledBitmap(low, lowS * k, lowS * k, false).also { low.recycle() } else low
            }
        } else {
            // gładkie: najwyżej ~140 px (pamięć widgetu), ImageView i tak skaluje do miejsca ikony
            val px = min(140, spot.rect.width().roundToInt()).coerceAtLeast(16)
            for (i in 0 until n) {
                val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                WeatherArt.draw(Canvas(b), spot.code, spot.day, 0f, 0f, px.toFloat(), i.toFloat() / n)
                out += b
            }
        }
        return out to if (subtle) 420 else 170
    }
}
