package com.pixelwidget.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import com.pixelwidget.core.WidgetRefresh
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.system.AppGuard
import com.pixelwidget.system.KeepAliveService
import com.pixelwidget.system.TickReceiver

/** Cykl odświeżania: tyknięcie co minutę (alarm) i usługa trybu niezawodnego. */
object WidgetTicker {
    const val ACTION_TICK = "com.pixelwidget.TICK"

    private fun tickIntent(ctx: Context): PendingIntent {
        val i = Intent(ctx, TickReceiver::class.java).setAction(ACTION_TICK)
        return PendingIntent.getBroadcast(ctx, 10, i, WidgetViews.flags())
    }

    /** Alarm na początek kolejnej minuty. */
    fun scheduleTick(ctx: Context) {
        val app = ctx.applicationContext
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = System.currentTimeMillis()
        val next = (now / 60000L + 1L) * 60000L + 200L
        val pi = tickIntent(app)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
        } catch (_: Throwable) {
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi) } catch (_: Throwable) {}
        }
    }

    fun cancelTick(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(tickIntent(ctx))
    }

    /**
     * Pilnuje wszystkich mechanizmów naraz: wywoływać przy starcie telefonu,
     * dodaniu widgetu, zmianie ustawień i w każdym zdarzeniu systemowym.
     */
    fun ensureRunning(ctx: Context) {
        val app = ctx.applicationContext
        if (!Widgets.any(app) && AppGuard.enabled(app)) {
            scheduleTick(app)
            startService(app)
            return
        }
        if (!Widgets.any(app)) {
            cancelTick(app)
            WidgetRefresh.cancel(app)
            app.stopService(Intent(app, KeepAliveService::class.java))
            return
        }
        val cfg = Config.load(app)
        WidgetRefresh.schedule(app)
        PhoneStats.watchTorch(app)
        scheduleTick(app)
        if (cfg.keepAlive || AppGuard.enabled(app)) startService(app) else app.stopService(Intent(app, KeepAliveService::class.java))
        Updater.updateAll(app)
    }

    fun startService(ctx: Context) {
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, KeepAliveService::class.java))
        } catch (_: Throwable) {
            // start z tła może być zablokowany przez system; zadziała przy następnym zdarzeniu
        }
    }
}
