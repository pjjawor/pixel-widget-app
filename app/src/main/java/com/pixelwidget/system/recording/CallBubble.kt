package com.pixelwidget.system.recording

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/** Pływający przycisk nagrywania nad innymi aplikacjami. */
object CallBubble {
    private var bubble: View? = null

    private var bubbleLabel: TextView? = null

    private var bubbleDot: TextView? = null

    private var bubblePause: TextView? = null

    private var bubbleStop: TextView? = null

    /** Schowany przez użytkownika (✕) — do końca tej rozmowy już się nie pokaże. */
    internal var bubbleDismissed = false

    internal fun showBubble(ctx: Context) {
        if (bubble != null || bubbleDismissed || !Settings.canDrawOverlays(ctx)) return
        val app = ctx.applicationContext
        val wm = app.getSystemService(WindowManager::class.java)
        val d = app.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply { setColor(0xE015121E.toInt()); cornerRadius = dp(22).toFloat() }
        }
        fun btn(s: String, onClick: () -> Unit) = TextView(app).apply {
            text = s; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(16).toFloat() }
            setOnClickListener { onClick() }
        }
        val dot = TextView(app).apply { text = "●"; textSize = 14f; setTextColor(0xFF8A8A8A.toInt()) }
        // etykieta: „Nagraj” (dotknij = start) albo licznik czasu
        val label = TextView(app).apply {
            text = "Nagraj"; textSize = 14f; setTextColor(Color.WHITE); setPadding(dp(6), 0, dp(8), 0)
            setOnClickListener { if (CallRec.session == null) CallRec.start(app) }
        }
        val pause = btn("❚❚") { val s = CallRec.session ?: return@btn; CallRec.handle(app, if (s.paused) CallRec.ACTION_RESUME else CallRec.ACTION_PAUSE) }
        val stop = btn("■") { CallRec.handle(app, CallRec.ACTION_STOP) }
        val close = btn("✕") { bubbleDismissed = true; hideBubble(app) }.apply { setTextColor(0xFFB0B0B8.toInt()) }
        box.addView(dot); box.addView(label)
        box.addView(pause, LinearLayout.LayoutParams(dp(32), dp(32)))
        box.addView(stop, LinearLayout.LayoutParams(dp(32), dp(32)).apply { leftMargin = dp(6) })
        box.addView(close, LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(6) })
        val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.END; x = dp(12); y = dp(200) }
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var drag = false
        box.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; drag = false; false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - sx) + abs(e.rawY - sy) > dp(8)) drag = true
                    if (drag) { lp.x = ox - (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); try { wm.updateViewLayout(v, lp) } catch (_: Throwable) {} }
                    drag
                }
                else -> drag
            }
        }
        try {
            wm.addView(box, lp); bubble = box; bubbleLabel = label; bubbleDot = dot; bubblePause = pause; bubbleStop = stop
            updateBubble()
            CallRec.main.post(object : Runnable {
                override fun run() {
                    if (bubble == null) return
                    updateBubble()
                    watchdog(app)
                    CallRec.main.postDelayed(this, 1000)
                }
            })
        } catch (_: Throwable) {}
    }

    internal fun updateBubble() {
        val s = CallRec.session
        bubbleDot?.setTextColor(if (s != null && !s.paused) 0xFFFF4D5E.toInt() else 0xFF8A8A8A.toInt())
        bubbleLabel?.text = when {
            s == null -> "Nagraj"
            else -> { val t = s.recordedMs / 1000; "%d:%02d".format(t / 60, t % 60) + if (s.paused) " ❚❚" else "" }
        }
        bubblePause?.visibility = if (s == null) View.GONE else View.VISIBLE
        bubblePause?.text = if (s?.paused == true) "▶" else "❚❚"
        bubbleStop?.visibility = if (s == null) View.GONE else View.VISIBLE
    }

    /** Rozmowa skończyła się, a sygnał końca nie dotarł (np. komunikator nie wrócił do zwykłego trybu dźwięku)? Sprzątamy. */
    internal var idleTicks = 0

    private fun watchdog(ctx: Context) {
        val c = CallRec.call
        if (c == null) { if (CallRec.session == null) hideBubble(ctx); return }
        val mode = try { ctx.getSystemService(AudioManager::class.java).mode } catch (_: Throwable) { return }
        val inCall = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE
        idleTicks = if (inCall) 0 else idleTicks + 1
        if (idleTicks >= 4 && c.kind != "manual") { idleTicks = 0; CallRec.callEnded(ctx) }
    }

    internal fun hideBubble(ctx: Context) {
        val b = bubble ?: return
        try { ctx.applicationContext.getSystemService(WindowManager::class.java).removeView(b) } catch (_: Throwable) {}
        bubble = null; bubbleLabel = null; bubbleDot = null; bubblePause = null; bubbleStop = null
    }
}
