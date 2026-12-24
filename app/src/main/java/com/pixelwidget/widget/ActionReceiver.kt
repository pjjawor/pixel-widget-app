package com.pixelwidget.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pixelwidget.core.WidgetRefresh
import com.pixelwidget.data.device.Music
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.data.tasks.Todo
import com.pixelwidget.domain.mochi.MochiState
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.system.TickReceiver

/** Dotknięcia, które nie otwierają okna: głaskanie Mochi, karmienie, lista zadań, muzyka, latarka. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val ctx = context.applicationContext
        val arg = intent.getStringExtra("arg") ?: ""
        when (intent.getStringExtra("what")) {
            TapAction.REFRESH -> WidgetRefresh.fetch(ctx)
            TapAction.PET -> { MochiState.pet(ctx); later(ctx) }
            "feed" -> { MochiState.feed(ctx); later(ctx) }
            "todo" -> arg.toIntOrNull()?.let { Todo.toggle(ctx, it) }
            "task" -> TaskRepo.toggle(ctx, arg)
            "week" -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
                val pr = ctx.getSharedPreferences(Config.widgetPrefs(id), Context.MODE_PRIVATE)
                val cur = pr.getInt("weekOffset", 0)
                pr.edit().putInt("weekOffset", when (arg) { "+1" -> cur + 1; "-1" -> cur - 1; else -> 0 }).apply()
            }
            "media" -> if (!NotificationAccess.control(ctx, arg)) Music.key(ctx, arg)
            "torch" -> PhoneStats.toggleTorch(ctx)
            "talk_next" -> MochiTalk.next(ctx)
        }
        Updater.updateAll(ctx, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
        if (intent.getStringExtra("what") == "media") {
            // odtwarzacz potrzebuje chwili, żeby zmienić stan
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Updater.updateAll(ctx) }, 900)
        }
    }

    /** Po reakcji Mochi wróć do zwykłego zachowania. */
    private fun later(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            ctx, 11, Intent(ctx, TickReceiver::class.java).setAction(WidgetTicker.ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.set(AlarmManager.RTC, System.currentTimeMillis() + MochiState.REACT_MS + 500, pi)
    }

    companion object {
        const val ACTION = "com.pixelwidget.ACTION"
    }
}
