package com.pixelwidget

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
        Extras.startSteps(this)
        Music.register(this)
        BtBattery.register(this)
        Locator.startPassive(this)
        CallRec.register(this)
        MochiPhysics.start(this)
        Extras.watchTorch(this)
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // kanał o najniższej ważności: bez ikony na pasku stanu, zwinięty na dole listy (stary kanał usuwamy)
        try { nm.deleteNotificationChannel(OLD_CHANNEL) } catch (_: Throwable) {}
        val ch = NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_MIN)
        ch.setShowBadge(false)
        nm.createNotificationChannel(ch)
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
        Updater.scheduleTick(applicationContext)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        try { unregisterReceiver(receiver) } catch (_: Throwable) {}
        Extras.stopSteps(this)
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

        /** Skróty nagrywania w stałym powiadomieniu (rozwiń: Ekran / Dyktafon / Rozmowa). Domyślnie wyłączone (funkcje eksperymentalne). */
        fun recShortcuts(ctx: Context) = ctx.getSharedPreferences("pixelwidget_tools", Context.MODE_PRIVATE).getBoolean("rec_shortcuts2", false)
        fun setRecShortcuts(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences("pixelwidget_tools", Context.MODE_PRIVATE).edit().putBoolean("rec_shortcuts2", on).apply()
            refresh(ctx)
        }

        fun build(ctx: Context): Notification {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val open = PendingIntent.getActivity(ctx, 20, Intent(ctx, SettingsActivity::class.java), flags)
            val b = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(ctx.getString(R.string.notif_title))
                .setContentText(if (recShortcuts(ctx)) "Rozwiń, żeby zacząć nagrywanie" else ctx.getString(R.string.notif_text))
                .setContentIntent(open)
                .setDeleteIntent(PendingIntent.getBroadcast(ctx, 24, Intent(ctx, NotifDismissReceiver::class.java), flags))
                .setOngoing(true)
                .setShowWhen(false)
            if (recShortcuts(ctx)) {
                val screen = PendingIntent.getActivity(ctx, 21, Intent(ctx, ScreenRecActivity::class.java)
                    .putExtra(ScreenRecActivity.EXTRA_QUICK, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
                b.addAction(Notification.Action.Builder(null, "● Ekran", screen).build())
                val dict = Intent(ctx, DictService::class.java).setAction(DictService.ACTION_START)
                b.addAction(Notification.Action.Builder(null, "🎙 Dyktafon", PendingIntent.getForegroundService(ctx, 22, dict, flags)).build())
                if (CallEngine.paired(ctx)) {
                    val call = PendingIntent.getBroadcast(ctx, 23, Intent(ctx, CallRecReceiver::class.java).setAction(CallRec.ACTION_START), flags)
                    b.addAction(Notification.Action.Builder(null, "📞 Rozmowa", call).build())
                }
            }
            return b.build()
        }

        fun refresh(ctx: Context) {
            if (!running || dismissed) return
            try { ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(ctx)) } catch (_: Throwable) {}
        }
    }
}

/** Powiadomienie usługi przesunięte przez użytkownika: zapamiętaj i nie pokazuj go ponownie. */
class NotifDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { KeepAliveService.dismissed = true }
}
