package com.pixelwidget.ui.transit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import com.pixelwidget.core.Colors
import com.pixelwidget.data.settings.Config
import com.pixelwidget.ui.kit.Ui
import kotlin.math.roundToInt

/** Rysuje znaczniki na mapę pojazdów; ikony linii są zapamiętywane. */
internal class VehicleIcons(private val res: android.content.res.Resources) {
    /** Linia, kierunek i wygląd pojazdu; [pat] — wzorzec trasy w sieci (−1 = nieznany). */
    class Vehicle(val line: String, val head: String, val color: Int, val tram: Boolean, val pat: Int)

    private val icons = HashMap<String, BitmapDrawable>()

    /** Kółko (tramwaj: zaokrąglony kwadrat) z numerem linii i strzałką jazdy; zwraca też klucz, po którym widać, czy ikona się zmieniła. */
    fun vehicle(d: Vehicle, bearing: Float, sel: Boolean): Pair<String, BitmapDrawable> {
        val dir = if (bearing.isNaN() || bearing < 0f) -1 else ((bearing / 22.5f).roundToInt() % 16)
        val key = "${d.line}|${d.color}|$dir|$sel|${d.tram}"
        icons[key]?.let { return key to it }
        val den = res.displayMetrics.density
        val sz = ((if (sel) 46 else 38) * den).toInt()
        val b = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val cx = sz / 2f
        val r = sz * 0.34f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // strzałka kierunku jazdy
        if (dir >= 0) {
            c.save()
            c.rotate(dir * 22.5f, cx, cx)
            val path = Path().apply {
                moveTo(cx, cx - r - sz * 0.15f)
                lineTo(cx - r * 0.55f, cx - r * 0.62f)
                lineTo(cx + r * 0.55f, cx - r * 0.62f)
                close()
            }
            p.color = d.color; p.style = Paint.Style.FILL
            c.drawPath(path, p)
            p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = den * 1.2f
            c.drawPath(path, p)
            c.restore()
        }
        // kółko (tramwaj: zaokrąglony kwadrat) z numerem
        p.style = Paint.Style.FILL; p.color = d.color
        if (d.tram) c.drawRoundRect(cx - r, cx - r, cx + r, cx + r, r * 0.35f, r * 0.35f, p) else c.drawCircle(cx, cx, r, p)
        p.style = Paint.Style.STROKE; p.color = if (sel) 0xFFFFD84D.toInt() else Color.WHITE; p.strokeWidth = den * (if (sel) 3f else 1.6f)
        if (d.tram) c.drawRoundRect(cx - r, cx - r, cx + r, cx + r, r * 0.35f, r * 0.35f, p) else c.drawCircle(cx, cx, r, p)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Colors.onColor(d.color); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
            textSize = r * (if (d.line.length >= 3) 0.82f else 1.0f)
        }
        val fm = tp.fontMetrics
        c.drawText(d.line, cx, cx - (fm.ascent + fm.descent) / 2f, tp)
        val dr = BitmapDrawable(res, b)
        icons[key] = dr
        return key to dr
    }

    /** Etykieta nad pojazdem (opóźnienie, za ile będzie na przystanku). */
    fun tag(text: String): BitmapDrawable {
        val den = res.displayMetrics.density
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 13f * den; typeface = Typeface.DEFAULT_BOLD }
        val pad = 9 * den
        val tw = tp.measureText(text)
        val w = (tw + pad * 2).toInt()
        val bodyH = (tp.textSize + pad * 1.3f).toInt()
        val arrow = (7 * den).toInt()
        val gap = (18 * den).toInt()   // grot etykiety 18 dp nad środkiem pojazdu: środek bitmapy = środek pojazdu
        val b = Bitmap.createBitmap(w, (bodyH + arrow + gap) * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 23, 18, 31) }
        c.drawRoundRect(0f, 0f, w.toFloat(), bodyH.toFloat(), bodyH / 2f, bodyH / 2f, p)
        val path = Path().apply { moveTo(w / 2f - arrow, bodyH.toFloat()); lineTo(w / 2f + arrow, bodyH.toFloat()); lineTo(w / 2f, (bodyH + arrow).toFloat()); close() }
        c.drawPath(path, p)
        p.style = Paint.Style.STROKE; p.color = 0xFFFFD84D.toInt(); p.strokeWidth = den * 1.5f
        c.drawRoundRect(den, den, w - den, bodyH - den, bodyH / 2f, bodyH / 2f, p)
        val fm = tp.fontMetrics
        c.drawText(text, pad, bodyH / 2f - (fm.ascent + fm.descent) / 2f, tp)
        return BitmapDrawable(res, b)
    }

    /** Znak przystanku. */
    fun stop(): BitmapDrawable {
        val den = res.displayMetrics.density
        val w = (22 * den).toInt(); val hh = (30 * den).toInt()
        val b = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ACCENT }
        c.drawRoundRect(0f, 0f, w.toFloat(), w.toFloat(), 6 * den, 6 * den, p)
        c.drawRect(w / 2f - den * 1.5f, w.toFloat(), w / 2f + den * 1.5f, hh.toFloat(), p)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = w * 0.62f; typeface = Typeface.DEFAULT_BOLD }
        c.drawText("P", w / 2f, w * 0.72f, tp)
        return BitmapDrawable(res, b)
    }
}
