package com.pixelwidget

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import kotlin.math.abs

/**
 * Usługa nagrywania ekranu: odliczanie, nagrywanie w tle, pauza/wznowienie/stop z powiadomienia,
 * z pływającego sterowania i z kafelka w szybkich ustawieniach. Kończy się też, gdy system zatrzyma
 * udostępnianie ekranu (np. blokada ekranu na Androidzie 15+).
 */
class ScreenRecService : Service() {
    enum class State { IDLE, COUNTDOWN, RECORDING, PAUSED }

    companion object {
        const val ACTION_START = "com.pixelwidget.rec.START"
        const val ACTION_PAUSE = "com.pixelwidget.rec.PAUSE"
        const val ACTION_RESUME = "com.pixelwidget.rec.RESUME"
        const val ACTION_STOP = "com.pixelwidget.rec.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val CH = "screenrec"
        private const val CH_DONE = "screenrec_done"
        private const val NID = 7301
        private const val NID_DONE = 7302

        @Volatile var state = State.IDLE
            private set
        @Volatile private var rec: ScreenRecording? = null
        /** Ostatnio zapisane nagranie (do ekranu narzędzia). */
        @Volatile var lastSaved: Uri? = null
        @Volatile var lastError: String? = null
        private val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

        fun elapsedMs(): Long = rec?.elapsedMs() ?: 0L
        fun addListener(l: () -> Unit) { listeners.add(l) }
        fun removeListener(l: () -> Unit) { listeners.remove(l) }
        private fun notifyListeners() { for (l in listeners) try { l() } catch (_: Throwable) {} }

        fun send(ctx: Context, action: String) {
            val i = Intent(ctx, ScreenRecService::class.java).setAction(action)
            try { ctx.startService(i) } catch (_: Throwable) {}
        }

        /** Zgoda na nagrywanie mikrofonu (potrzebna też do dźwięku telefonu). */
        fun micAllowed(ctx: Context) = ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    private lateinit var worker: Handler
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var bubble: View? = null
    private var bubbleText: TextView? = null
    private var bubblePause: TextView? = null
    private var screenOff: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        worker = Handler(HandlerThread("screenrec").apply { start() }.looper)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Nagrywanie ekranu", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "Zapisane nagrania", NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_PAUSE -> worker.post { rec?.pause(); if (rec != null) { state = State.PAUSED; changed() } }
            ACTION_RESUME -> worker.post { rec?.resume(); if (rec != null) { state = State.RECORDING; changed() } }
            ACTION_STOP -> worker.post { finish() }
            else -> if (state == State.IDLE) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startFg(text: String) {
        val mode = ScreenRecPrefs.audio(this)
        var type = 0
        if (Build.VERSION.SDK_INT >= 29) type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= 30 && ScreenRecPrefs.usesMic(mode) && micAllowed(this)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        val n = notif(text)
        if (Build.VERSION.SDK_INT >= 29) startForeground(KeepAliveService.SHARED_ID, n, type) else startForeground(KeepAliveService.SHARED_ID, n)
    }

    private fun start(intent: Intent) {
        if (state != State.IDLE) return
        val code = intent.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED)
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>(EXTRA_DATA) ?: run { stopSelf(); return }
        // Android 14+: najpierw usługa pierwszoplanowa typu „udostępnianie ekranu”, dopiero potem token
        try { startFg("Przygotowanie…") } catch (t: Throwable) { lastError = "Nie mogę uruchomić nagrywania: ${t.message}"; stopSelf(); return }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val p = try { mpm.getMediaProjection(code, data) } catch (t: Throwable) { null }
        if (p == null) { lastError = "Brak zgody na nagrywanie ekranu"; stopSelf(); return }
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { worker.post { finish() } }
        }, worker)
        val cd = ScreenRecPrefs.countdown(this)
        state = State.COUNTDOWN
        changed()
        if (ScreenRecPrefs.bubble(this)) main.post { showBubble() }
        fun tick(left: Int) {
            if (state != State.COUNTDOWN) return
            if (left <= 0) { worker.post { begin() }; return }
            updateNotif("Start za $left…")
            main.post { bubbleText?.text = "  $left  " }
            worker.postDelayed({ tick(left - 1) }, 1000)
        }
        tick(cd)
    }

    private fun begin() {
        val p = projection ?: return
        val r = ScreenRecording(this, p, ScreenRecPrefs.audio(this), ScreenRecPrefs.res(this), ScreenRecPrefs.quality(this), ScreenRecPrefs.fps(this))
        try {
            r.start()
        } catch (t: Throwable) {
            lastError = "Nie udało się zacząć: ${t.message}"
            try { r.stop() } catch (_: Throwable) {}
            state = State.IDLE
            cleanup()
            return
        }
        rec = r
        state = State.RECORDING
        lastError = if (r.helperFallback != null) r.helperFallback
            else if (ScreenRecPrefs.usesSystem(ScreenRecPrefs.audio(this)) && !r.hasSystemAudio) "Dźwięk telefonu niedostępny — nagrywam bez niego"
            else if (ScreenRecPrefs.usesMic(ScreenRecPrefs.audio(this)) && !r.hasMic) "Mikrofon niedostępny (brak zgody albo zajęty)" else null
        if (ScreenRecPrefs.stopOnScreenOff(this)) {
            val rcv = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { worker.post { finish() } } }
            ContextCompat.registerReceiver(this, rcv, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
            screenOff = rcv
        }
        changed()
        // co sekundę: licznik w pływającym sterowaniu
        main.post(object : Runnable {
            override fun run() {
                if (state != State.RECORDING && state != State.PAUSED) return
                bubbleText?.text = fmt(elapsedMs())
                main.postDelayed(this, 500)
            }
        })
    }

    private fun finish() {
        val r = rec
        rec = null
        val was = state
        state = State.IDLE
        val ok = try { r?.stop() ?: false } catch (_: Throwable) { false }
        if (r == null) try { projection?.stop() } catch (_: Throwable) {}
        projection = null
        if (ok) {
            lastSaved = r?.uri ?: r?.file?.let { Uri.fromFile(it) }
            doneNotif(r!!, lastSaved)
            lastSaved?.let { u -> if (ScreenRecPrefs.autoText(this) && r.hasMic) Transcriber.enqueue(applicationContext, u, r.displayName) }
        } else if (was == State.RECORDING || was == State.PAUSED) {
            lastError = r?.error ?: "Nagranie było puste — nic nie zapisano"
        }
        cleanup()
    }

    private fun cleanup() {
        screenOff?.let { try { unregisterReceiver(it) } catch (_: Throwable) {} }
        screenOff = null
        main.post { hideBubble() }
        notifyListeners()
        // wspólne powiadomienie wraca do zwykłej postaci (albo znika, gdy aplikacja nie działa w tle)
        try { stopForeground(STOP_FOREGROUND_DETACH) } catch (_: Throwable) {}
        if (KeepAliveService.running && !KeepAliveService.dismissed) KeepAliveService.refresh(this)
        else try { getSystemService(NotificationManager::class.java).cancel(KeepAliveService.SHARED_ID) } catch (_: Throwable) {}
        stopSelf()
        try { TileService.requestListeningState(this, android.content.ComponentName(this, ScreenRecTileService::class.java)) } catch (_: Throwable) {}
    }

    private fun changed() {
        updateNotif(when (state) {
            State.COUNTDOWN -> "Za chwilę start…"
            State.PAUSED -> "Wstrzymane"
            else -> "Nagrywam ekran"
        })
        main.post { bubblePause?.text = if (state == State.PAUSED) "▶" else "❚❚" }
        notifyListeners()
        try { TileService.requestListeningState(this, android.content.ComponentName(this, ScreenRecTileService::class.java)) } catch (_: Throwable) {}
    }

    private fun fmt(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

    private fun pi(action: String, rc: Int) = PendingIntent.getService(this, rc, Intent(this, ScreenRecService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    @Suppress("UNUSED_PARAMETER")
    private fun notif(text: String): Notification = KeepAliveService.build(this)

    private fun oldNotif(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, ScreenRecActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
        if (state == State.RECORDING) b.setContentText("Rozwiń: pauza / zakończ i zapisz")
        if (state == State.RECORDING) b.setUsesChronometer(true).setWhen(System.currentTimeMillis() - elapsedMs()).setShowWhen(true)
        if (state == State.RECORDING) b.addAction(Notification.Action.Builder(null, "Pauza", pi(ACTION_PAUSE, 1)).build())
        if (state == State.PAUSED) b.addAction(Notification.Action.Builder(null, "Wznów", pi(ACTION_RESUME, 2)).build())
        b.addAction(Notification.Action.Builder(null, if (state == State.COUNTDOWN) "Anuluj" else "Zakończ i zapisz", pi(ACTION_STOP, 3)).build())
        if (state == State.PAUSED) b.setContentText("Dotknij „Wznów”, żeby kontynuować · " + fmt(elapsedMs()))
        return b.build()
    }

    private fun updateNotif(text: String) {
        try { getSystemService(NotificationManager::class.java).notify(KeepAliveService.SHARED_ID, notif(text)) } catch (_: Throwable) {}
    }

    private fun doneNotif(r: ScreenRecording, uri: Uri?) {
        if (uri == null) return
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Udostępnij nagranie")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val mb = r.bytesWritten / 1_048_576.0
        val n = Notification.Builder(this, CH_DONE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Nagranie zapisane")
            .setContentText("${r.displayName} · ${"%.1f".format(mb)} MB · Filmy/PixelWidget")
            .setContentIntent(PendingIntent.getActivity(this, 10, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(Notification.Action.Builder(null, "Odtwórz", PendingIntent.getActivity(this, 11, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            .addAction(Notification.Action.Builder(null, "Udostępnij", PendingIntent.getActivity(this, 12, share, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            .setAutoCancel(true)
            .build()
        try { getSystemService(NotificationManager::class.java).notify(NID_DONE, n) } catch (_: Throwable) {}
    }

    // ---------- pływające sterowanie ----------

    private fun showBubble() {
        if (bubble != null || !Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WindowManager::class.java)
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply { setColor(0xCC15121E.toInt()); cornerRadius = dp(22).toFloat() }
            alpha = 0.92f
        }
        val dot = TextView(this).apply { text = "●"; setTextColor(0xFFFF4D5E.toInt()); textSize = 13f }
        val t = TextView(this).apply { text = "…"; setTextColor(Color.WHITE); textSize = 14f; setPadding(dp(6), 0, dp(8), 0); typeface = android.graphics.Typeface.MONOSPACE }
        fun btn(s: String, onClick: () -> Unit) = TextView(this).apply {
            text = s; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = dp(16).toFloat() }
            setOnClickListener { onClick() }
        }
        val pause = btn("❚❚") { send(this, if (state == State.PAUSED) ACTION_RESUME else ACTION_PAUSE) }
        val stop = btn("■") { send(this, ACTION_STOP) }
        // ✕ chowa tylko przycisk — nagrywanie trwa dalej, sterowanie zostaje w powiadomieniu
        val close = btn("✕") { hideBubble(); Toaster.show(this, "Przycisk schowany — pauza i stop są w powiadomieniu") }.apply { setTextColor(0xFFB0B0B8.toInt()) }
        box.addView(dot); box.addView(t)
        box.addView(pause, LinearLayout.LayoutParams(dp(32), dp(32)))
        box.addView(stop, LinearLayout.LayoutParams(dp(32), dp(32)).apply { leftMargin = dp(6) })
        box.addView(close, LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(6) })
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(12); y = dp(120) }
        // przeciąganie
        var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var drag = false
        box.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; drag = false; false }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - sx) + abs(e.rawY - sy) > dp(6)) drag = true
                    if (drag) { lp.x = ox + (e.rawX - sx).toInt(); lp.y = oy + (e.rawY - sy).toInt(); try { wm.updateViewLayout(v, lp) } catch (_: Throwable) {} }
                    drag
                }
                else -> drag
            }
        }
        try { wm.addView(box, lp); bubble = box; bubbleText = t; bubblePause = pause } catch (_: Throwable) {}
    }

    private fun hideBubble() {
        val b = bubble ?: return
        try { getSystemService(WindowManager::class.java).removeView(b) } catch (_: Throwable) {}
        bubble = null; bubbleText = null; bubblePause = null
    }

    override fun onDestroy() {
        if (rec != null) finish()
        hideBubble()
        super.onDestroy()
    }
}

/** Kafelek w szybkich ustawieniach: start (z prośbą o zgodę) albo zatrzymanie nagrywania. */
class ScreenRecTileService : TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        val on = ScreenRecService.state != ScreenRecService.State.IDLE
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = if (on) "Zakończ nagrywanie" else "Nagraj ekran"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) "nagrywam" else ScreenRecPrefs.AUDIO.firstOrNull { it.first == ScreenRecPrefs.audio(this) }?.second
        t.updateTile()
    }

    override fun onClick() {
        if (ScreenRecService.state != ScreenRecService.State.IDLE) {
            ScreenRecService.send(this, ScreenRecService.ACTION_STOP)
            return
        }
        val i = Intent(this, ScreenRecActivity::class.java).putExtra(ScreenRecActivity.EXTRA_QUICK, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}
