package com.pixelwidget.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pixelwidget.core.WidgetRefresh
import com.pixelwidget.data.DataSource
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.WidgetTicker

/** Start telefonu, aktualizacja aplikacji, zmiana czasu/strefy: przywraca działanie widgetu. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        DataSource.resetEventCache()
        WidgetTicker.ensureRunning(context)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) try { Updater.reloadIfUpdated(context) } catch (_: Throwable) {}
        val a = intent.action
        if (a == android.app.AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED || a == Intent.ACTION_TIME_CHANGED || a == Intent.ACTION_TIMEZONE_CHANGED) {
            try { Updater.updateAll(context) } catch (_: Throwable) {}
        }
        if (a == Intent.ACTION_BOOT_COMPLETED || a == Intent.ACTION_MY_PACKAGE_REPLACED || a == "android.intent.action.QUICKBOOT_POWERON") {
            WidgetRefresh.fetch(context)
            // strażnik aplikacji: po starcie telefonu daj systemowi chwilę, potem uruchom pilnowane aplikacje
            if (AppGuard.enabled(context) && a != Intent.ACTION_MY_PACKAGE_REPLACED) {
                val app = context.applicationContext
                val pr = goAsync()
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                    try { AppGuard.check(app, "boot") } catch (_: Throwable) {}
                    pr.finish()
                }, 8_000L)
                WidgetTicker.scheduleTick(app)
            }
        }
    }
}
