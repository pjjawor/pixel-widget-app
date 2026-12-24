package com.pixelwidget.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.pixelwidget.R
import com.pixelwidget.data.device.BatteryMood
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.device.Music
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.weather.Locator
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Screen
import com.pixelwidget.system.recording.CallEngine
import com.pixelwidget.system.recording.CallRec
import com.pixelwidget.system.recording.ScreenRecPrefs
import com.pixelwidget.system.recording.ScreenRecService
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.WidgetTicker
import com.pixelwidget.widget.render.MochiPhysics

/**
 * Tryb niezawodny: usługa pierwszoplanowa (z małym powiadomieniem), która co minutę
 * i przy każdym włączeniu ekranu odświeża widget. Dzięki niej zegar nie "zamarza".
 */
class KeepAliveService : Service() {

    private var lastLevel = -1

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_USER_PRESENT -> try { AppGuard.check(applicationContext, "unlock") } catch (_: Throwable) {}
                Intent.ACTION_SCREEN_ON -> try { BatteryMood.onScreenOn(applicationContext) } catch (_: Throwable) {}
                Intent.ACTION_SCREEN_OFF -> { try { AppGuard.check(applicationContext, "screen_off") } catch (_: Throwable) {}; return }
            }
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                val l = intent.getIntExtra("level", -1)
                if (l == lastLevel) return
                lastLevel = l
            }
            Updater.updateAll(applicationContext)
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        startAsForeground()
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        ContextCompat.registerReceiver(this, receiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
        PhoneStats.startSteps(this)
        Music.register(this)
        BtBattery.register(this)
        Locator.startPassive(this)
        CallRec.register(this)
        MochiPhysics.start(this)
        PhoneStats.watchTorch(this)
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // kanał o najniższej ważności: bez ikony na pasku stanu, zwinięty na dole listy (stary kanał usuwamy)
        try { nm.deleteNotificationChannel(OLD_CHANNEL) } catch (_: Throwable) {}
        ensureChannel(this)
        dismissed = false

        val n = build(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Updater.updateAll(applicationContext)
        WidgetTicker.scheduleTick(applicationContext)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        try { unregisterReceiver(receiver) } catch (_: Throwable) {}
        PhoneStats.stopSteps(this)
        Music.unregister(this)
        BtBattery.unregister(this)
        Locator.stopPassive(this)
        CallRec.unregister(this)
        MochiPhysics.stop(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile var running = false
        /** Użytkownik przesunął powiadomienie — nie wysyłamy go ponownie (do następnego startu usługi). */
        @Volatile var dismissed = false
        private const val OLD_CHANNEL = "pixelwidget_keepalive"
        const val CHANNEL = "pixelwidget_keepalive_quiet"
        private const val NOTIF_ID = 42

        /** Kanał stałego powiadomienia (tworzony też, gdy powiadomienie wystawia usługa nagrywania). */
        fun ensureChannel(ctx: Context) {
            try {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, ctx.getString(R.string.channel_name), NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
            } catch (_: Throwable) {}
        }

        /** Wspólny identyfikator: to jedno powiadomienie pokazuje też trwające nagrywanie ekranu. */
        const val SHARED_ID = 42

        /** Co trafi do nagrania ekranu: Ty (mikrofon), dźwięki telefonu, rozmówca (proces pomocniczy). */
        fun sourcesLine(ctx: Context): Pair<String, String?> {
            val mode = ScreenRecPrefs.audio(ctx)
            val mic = ScreenRecPrefs.usesMic(mode) && ScreenRecService.micAllowed(ctx)
            val sys = ScreenRecPrefs.usesSystem(mode) && Build.VERSION.SDK_INT >= 29
            val wantsPeer = ScreenRecPrefs.wantsPeer(mode)
            val peer = wantsPeer && CallEngine.engineUp
            fun m(ok: Boolean) = if (ok) "✓" else "✗"
            val line = "${m(mic)} Ty   ${m(sys)} Dźwięki telefonu   ${m(peer)} Rozmówca"
            val hint = when {
                mode == "none" -> "Ustawiono nagrywanie bez dźwięku."
                ScreenRecPrefs.usesMic(mode) && !ScreenRecService.micAllowed(ctx) -> "Ty: zezwól na mikrofon w ustawieniach nagrywania."
                wantsPeer && !CallEngine.paired(ctx) -> "Rozmówca: wymaga jednorazowej konfiguracji nagrywania rozmów."
                wantsPeer && !peer -> "Rozmówca: połącz się raz z dowolnym Wi‑Fi (po restarcie telefonu)."
                else -> null
            }
            return line to hint
        }

        fun build(ctx: Context): Notification {
            ensureChannel(ctx)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val settings = PendingIntent.getActivity(ctx, 20, Screen.SETTINGS.intent(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
            val (line, hint) = sourcesLine(ctx)
            val st = ScreenRecService.state
            val b = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentIntent(settings)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setDeleteIntent(PendingIntent.getBroadcast(ctx, 24, Intent(ctx, NotifDismissReceiver::class.java), flags))
            fun svc(action: String, rc: Int) = PendingIntent.getService(ctx, rc, Intent(ctx, ScreenRecService::class.java).setAction(action), flags)
            when (st) {
                ScreenRecService.State.IDLE -> {
                    val rec = PendingIntent.getActivity(ctx, 21, Screen.SCREEN_REC.intent(ctx)
                        .putExtra(Extra.QUICK, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
                    b.setContentTitle("Pixel Widget jest aktywny")
                        .setContentText("Rozwiń, aby nagrać ekran")
                        .setShowWhen(false)
                        .setStyle(Notification.BigTextStyle().bigText("Nagrywanie ekranu z dźwiękiem:\n$line" + (hint?.let { "\n$it" } ?: "")))
                        .addAction(Notification.Action.Builder(null, "⏺ Nagraj ekran", rec).build())
                        .addAction(Notification.Action.Builder(null, "⚙ Ustawienia", settings).build())
                }
                else -> {
                    val paused = st == ScreenRecService.State.PAUSED
                    val title = when (st) { ScreenRecService.State.COUNTDOWN -> "Za chwilę start nagrywania…"; ScreenRecService.State.PAUSED -> "⏸ Nagrywanie wstrzymane"; else -> "⏺ Nagrywam ekran" }
                    b.setContentTitle(title)
                        .setContentText(line)
                        .setStyle(Notification.BigTextStyle().bigText(line + (hint?.let { "\n$it" } ?: "")))
                        .setCategory(Notification.CATEGORY_STATUS)
                        .setVisibility(Notification.VISIBILITY_PUBLIC)
                    if (st == ScreenRecService.State.RECORDING) b.setUsesChronometer(true).setWhen(System.currentTimeMillis() - ScreenRecService.elapsedMs()).setShowWhen(true)
                    else b.setShowWhen(false)
                    if (st == ScreenRecService.State.RECORDING) b.addAction(Notification.Action.Builder(null, "⏸ Pauza", svc(ScreenRecService.ACTION_PAUSE, 25)).build())
                    if (paused) b.addAction(Notification.Action.Builder(null, "▶ Wznów", svc(ScreenRecService.ACTION_RESUME, 26)).build())
                    b.addAction(Notification.Action.Builder(null, if (st == ScreenRecService.State.COUNTDOWN) "✕ Anuluj" else "⏹ Zatrzymaj i zapisz", svc(ScreenRecService.ACTION_STOP, 27)).build())
                    b.addAction(Notification.Action.Builder(null, "⚙ Ustawienia", settings).build())
                }
            }
            return b.build()
        }

        fun refresh(ctx: Context) {
            if (ScreenRecService.state != ScreenRecService.State.IDLE) { try { ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(ctx)) } catch (_: Throwable) {}; return }
            if (!running || dismissed) return
            try { ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(ctx)) } catch (_: Throwable) {}
        }
    }
}
