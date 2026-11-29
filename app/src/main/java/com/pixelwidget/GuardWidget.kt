package com.pixelwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.widget.RemoteViews
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Widget „Strażnik”: ikona tarczy w kolorze stanu pilnowanych aplikacji.
 *  zielona — wszystkie działają, żółta — część nie działa, czerwona — żadna nie działa, szara — strażnik wyłączony.
 * Dotknięcie uruchamia te, które nie działają, i wraca na ekran główny (gdy strażnik wyłączony: otwiera ustawienia).
 */
object GuardWidget {
    const val GREEN = 0xFF2DBE60.toInt()
    const val YELLOW = 0xFFF5B400.toInt()
    const val RED = 0xFFE5484D.toInt()
    const val GREY = 0xFF6B6F7B.toInt()

    class State(val color: Int, val glyph: String, val title: String, val sub: String, val launch: List<String>)

    fun ids(ctx: Context): IntArray = try {
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, GuardWidgetProvider::class.java))
    } catch (_: Throwable) { IntArray(0) }

    /** Policz stan sam (np. z alarmu) i przerysuj. */
    fun refresh(ctx: Context) {
        if (ids(ctx).isEmpty()) return
        if (!AppGuard.enabled(ctx)) { update(ctx, null); return }
        update(ctx, AppGuard.watched(ctx).filter { AppGuard.installed(ctx, it) }.map { it to AppGuard.status(ctx, it) })
    }

    fun state(ctx: Context, all: List<Pair<String, AppGuard.Status>>?): State {
        if (all == null) return State(GREY, "shield", "Strażnik", "wyłączony", emptyList())
        if (all.isEmpty()) return State(GREY, "shield", "Strażnik", "dodaj aplikacje", emptyList())
        val ok = all.filter { AppGuard.countsAsRunning(ctx, it.first, it.second) }
        val bad = all.filter { it !in ok }.map { it.first }
        return when {
            bad.isEmpty() -> State(GREEN, "gpp_good", "${ok.size}/${all.size}", "wszystko działa", emptyList())
            ok.isEmpty() -> State(RED, "gpp_bad", "0/${all.size}", "nic nie działa", bad)
            else -> State(YELLOW, "gpp_maybe", "${ok.size}/${all.size}", "nie działa: " + bad.joinToString(", ") { AppGuard.label(ctx, it) }, bad)
        }
    }

    fun update(ctx: Context, all: List<Pair<String, AppGuard.Status>>?) {
        val ids = ids(ctx)
        if (ids.isEmpty()) return
        val mgr = AppWidgetManager.getInstance(ctx)
        val st = state(ctx, all)
        for (id in ids) try {
            mgr.updateAppWidget(id, views(ctx, mgr.getAppWidgetOptions(id), st))
        } catch (_: Throwable) {}
    }

    fun views(ctx: Context, opts: Bundle?, st: State): RemoteViews {
        val d = ctx.resources.displayMetrics.density
        val wDp = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)?.takeIf { it > 0 } ?: 72
        val hDp = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)?.takeIf { it > 0 } ?: 72
        val w = (wDp * d).roundToInt().coerceIn(48, 900)
        val h = (hDp * d).roundToInt().coerceIn(48, 900)
        val res = ctx.resources
        val img = res.getIdentifier("guard_img", "id", ctx.packageName)
        val v = RemoteViews(ctx.packageName, res.getIdentifier("widget_guard", "layout", ctx.packageName))
        v.setImageViewBitmap(img, render(ctx, st, w, h))
        v.setContentDescription(img, "Strażnik aplikacji: ${st.sub}")
        val i = if (AppGuard.enabled(ctx) && AppGuard.watched(ctx).isNotEmpty())
            Intent(ctx, GuardLaunchActivity::class.java).putExtra("fromWidget", true)
        else Intent(ctx, SettingsActivity::class.java).putExtra("open", "guard")
        v.setOnClickPendingIntent(img, PendingIntent.getActivity(ctx, 77, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        return v
    }

    /** Rysunek: kolorowa tarcza z ikoną; gdy jest miejsce — licznik i krótki opis. */
    fun render(ctx: Context, st: State, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val wide = w > h * 1.6f
        val s = if (wide) h * 0.86f else min(w, h) * (if (h > w * 1.25f) 0.66f else 0.8f)
        val cx = if (wide) h * 0.5f else w / 2f
        val cy = if (wide) h / 2f else (if (h > w * 1.25f) h * 0.40f else h / 2f)
        // tło: zaokrąglony kwadrat z gradientem w kolorze stanu
        val r = RectF(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2)
        p.color = 0x40000000
        c.drawRoundRect(RectF(r.left, r.top + s * 0.03f, r.right, r.bottom + s * 0.03f), s * 0.28f, s * 0.28f, p)
        p.color = Color.WHITE        // pełne krycie — inaczej gradient przejmie przezroczystość cienia
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, lighten(st.color), st.color, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, s * 0.28f, s * 0.28f, p)
        p.shader = null
        // ikona
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; color = Color.WHITE }
        tp.typeface = Icons.typeface(ctx)
        tp.textSize = s * 0.58f
        val g = Icons.glyph(ctx, st.glyph) ?: ""
        val fm = tp.fontMetrics
        c.drawText(g, cx, cy - (fm.ascent + fm.descent) / 2, tp)
        // podpis
        tp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        tp.setShadowLayer(3f, 0f, 1f, 0x99000000.toInt())
        if (wide) {
            tp.textAlign = Paint.Align.LEFT
            val x = h * 1.02f
            tp.textSize = (h * 0.30f).coerceAtMost(w * 0.14f)
            c.drawText(st.title, x, h * 0.46f, tp)
            tp.textSize = (h * 0.17f).coerceAtMost(w * 0.08f)
            tp.color = 0xE6FFFFFF.toInt()
            c.drawText(ellipsize(tp, st.sub, w - x - 4f), x, h * 0.72f, tp)
        } else if (h > w * 1.25f) {
            tp.textSize = (w * 0.17f)
            c.drawText(ellipsize(tp, if (st.color == GREY) st.sub else st.title, w - 6f), w / 2f, h * 0.88f, tp)
        }
        return bmp
    }

    private fun ellipsize(p: Paint, s: String, max: Float): String {
        if (p.measureText(s) <= max) return s
        var t = s
        while (t.length > 1 && p.measureText("$t…") > max) t = t.dropLast(1)
        return "$t…"
    }

    private fun lighten(c: Int): Int {
        val f = 0.28f
        return Color.argb(255, (Color.red(c) + (255 - Color.red(c)) * f).toInt(), (Color.green(c) + (255 - Color.green(c)) * f).toInt(), (Color.blue(c) + (255 - Color.blue(c)) * f).toInt())
    }
}

class GuardWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        GuardWidget.refresh(context)
        if (AppGuard.enabled(context)) Updater.scheduleTick(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        GuardWidget.refresh(context)
    }

    override fun onEnabled(context: Context) {
        GuardWidget.refresh(context)
    }
}
