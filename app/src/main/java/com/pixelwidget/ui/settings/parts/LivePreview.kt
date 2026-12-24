package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.data.DataSource
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.Preview
import com.pixelwidget.widget.PreviewOut
import com.pixelwidget.widget.WidgetSizes
import com.pixelwidget.widget.WidgetViews
import kotlin.math.min

/** Podgląd edytowanego widgetu: ten sam widok, który dostaje ekran główny. */
class LivePreview(host: SettingsHost) : SettingsPart(host) {
    private var preview: ImageView? = null

    private var frameIdx = 0

    private var lastDrawn: PreviewOut? = null

    private val handler = Handler(Looper.getMainLooper())

    private val animate = object : Runnable {
        override fun run() {
            val d = lastDrawn
            if (d != null && d.frames.isNotEmpty()) {
                frameIdx = (frameIdx + 1) % d.frames.size
                preview?.setImageBitmap(d.compose(frameIdx))
                handler.postDelayed(this, d.intervalMs.toLong().coerceAtLeast(250L))
            }
        }
    }

    fun previewPart(root: LinearLayout) {
        val frame = FrameLayout(a)
        frame.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#2F4B7C"), Color.parseColor("#A0587A"))).apply {
            cornerRadius = dp(12).toFloat()
        }
        val iv = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_XY }
        preview = iv
        val (pw, ph) = previewSizeDp()
        frame.addView(iv, FrameLayout.LayoutParams(dp(pw), dp(ph)).apply {
            setMargins(dp(10), dp(10), dp(10), dp(10))
            gravity = Gravity.CENTER_HORIZONTAL
        })
        root.addView(frame, lp(top = 12))
        refreshPreview()
    }

    private val previewWidthDp: Int
        get() {
            val m = a.resources.displayMetrics
            return ((m.widthPixels / m.density) - 32f - 20f).toInt().coerceIn(200, 420)
        }

    private fun previewSizeDp(): Pair<Int, Int> {
        val w = previewWidthDp
        val k = host.kind ?: return w to HEIGHT_DP
        val (pw, ph) = Preview.sizeDp(a, k, host.widgetId, w)
        // mały kafelek pokazujemy większy, ale z tymi samymi proporcjami
        return if (pw < 160) (160 to ph * 160 / pw.coerceAtLeast(1)) else pw to ph
    }

    private var liveHost: FrameLayout? = null

    private var liveInfo: TextView? = null

    /** wysokość podglądu w rzędach ekranu głównego; 0 = jak na ekranie */
    private var liveRows = 0

    private val liveRender = Runnable { renderLive() }

    fun livePreviewPart(root: LinearLayout) {
        val frame = FrameLayout(a)
        frame.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#2F4B7C"), Color.parseColor("#A0587A"))).apply {
            cornerRadius = dp(12).toFloat()
        }
        val box = FrameLayout(a).apply { clipChildren = true }
        liveHost = box
        frame.addView(box, FrameLayout.LayoutParams(dp(previewWidthDp), dp(HEIGHT_DP)).apply {
            setMargins(dp(8), dp(8), dp(8), dp(8))
            gravity = Gravity.CENTER_HORIZONTAL
        })
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val bar = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val info = TextView(a).apply { setTextColor(Ui.DIM); textSize = 12f }
        liveInfo = info
        bar.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sizes = listOf(0 to "Jak na ekranie", 2 to "2 rzędy", 3 to "3 rzędy", 4 to "4 rzędy", 5 to "5 rzędów")
        bar.addView(TextView(a).apply {
            setTextColor(Ui.ACCENT); textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(10), dp(4), dp(10))
            text = "Rozmiar ▾"
            setOnClickListener {
                AlertDialog.Builder(a).setTitle("Wysokość w podglądzie")
                    .setItems(sizes.map { it.second }.toTypedArray()) { _, i -> liveRows = sizes[i].first; renderLive() }.show()
            }
        })
        root.addView(bar)
        box.post { renderLive() }
    }

    /** Rozmiar podglądu w dp (szerokość, wysokość) i opis. */
    private fun liveSize(k: WidgetKind): Triple<Int, Int, String> {
        val (w0, h0) = if (host.widgetId > 0) WidgetSizes.sizeFor(a, AppWidgetManager.getInstance(a), host.widgetId, k) else k.defW to k.defH
        val w = if (w0 > 0) w0 else k.defW
        if (liveRows <= 0) return Triple(w, if (h0 > 0) h0 else k.defH, "Tak jak na ekranie głównym")
        // wysokość rzędu w przybliżeniu jak u typowego launchera (4 kolumny)
        val row = (w / 4f * 1.05f).toInt()
        return Triple(w, row * liveRows, "Przybliżony podgląd: $liveRows rzędy wysokości")
    }

    private fun renderLive() {
        val box = liveHost ?: return
        val k = host.kind ?: return
        val (w, h, label) = liveSize(k)
        val snap = DataSource.snapshot(a)
        val rv = try {
            WidgetViews.previewing = true
            WidgetViews.views(a, host.widgetId, k, cfg, snap, w, h)
        } catch (_: Throwable) {
            null
        } finally {
            WidgetViews.previewing = false
        }
        val v: View? = try { rv?.apply(a, box) } catch (_: Throwable) { null }
        box.removeAllViews()
        val maxW = previewWidthDp
        val maxH = a.resources.displayMetrics.heightPixels / a.resources.displayMetrics.density * 0.42f
        val sc = min(1f, min(maxW.toFloat() / w.coerceAtLeast(1), maxH / h.coerceAtLeast(1)))
        if (v == null) {
            // awaryjnie: dawny podgląd z obrazka
            val iv = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_XY }
            val out = Preview.render(a, cfg, k, host.widgetId, dp(w), dp(h), a.resources.displayMetrics.density)
            iv.setImageBitmap(out.compose(0))
            box.addView(iv, FrameLayout.LayoutParams(dp((w * sc).toInt()), dp((h * sc).toInt())))
        } else {
            // podgląd nie reaguje na dotyk (żeby nie otwierał budzików itp.)
            val inner = object : FrameLayout(a) {
                override fun onInterceptTouchEvent(ev: android.view.MotionEvent?) = true
                override fun onTouchEvent(ev: android.view.MotionEvent?): Boolean {
                    if (ev?.action == android.view.MotionEvent.ACTION_UP) toast("To podgląd widgetu. Zmiany robisz poniżej.")
                    return true
                }
            }
            inner.addView(v, FrameLayout.LayoutParams(dp(w), dp(h)))
            inner.pivotX = 0f; inner.pivotY = 0f
            inner.scaleX = sc; inner.scaleY = sc
            box.addView(inner, FrameLayout.LayoutParams(dp(w), dp(h)))
        }
        box.layoutParams = (box.layoutParams as FrameLayout.LayoutParams).apply {
            width = (dp(w) * sc).toInt()
            height = (dp(h) * sc).toInt()
        }
        liveInfo?.text = "$label · ${w}×${h} dp"
    }

    fun refreshPreview() {
        if (liveHost != null) {
            handler.removeCallbacks(liveRender)
            handler.postDelayed(liveRender, 90)
        }
        val iv = preview ?: return
        val d = a.resources.displayMetrics.density
        val (pw, ph) = previewSizeDp()
        val out = Preview.render(a, cfg, host.kind, host.widgetId, (pw * d).toInt(), (ph * d).toInt(), d)
        lastDrawn = out
        iv.setImageBitmap(out.compose(frameIdx))
        iv.contentDescription = "podgląd"
    }

    /** Animacja klatek Mochi w podglądzie. */
    fun start() { handler.removeCallbacks(animate); handler.postDelayed(animate, 600) }
    fun stop() { handler.removeCallbacks(animate); handler.removeCallbacks(liveRender) }

    private companion object { const val HEIGHT_DP = 130 }
}
