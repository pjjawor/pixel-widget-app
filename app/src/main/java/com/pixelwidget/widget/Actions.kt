package com.pixelwidget.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.pixelwidget.data.calendar.Calendars
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.nav.Nav
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.tiles.Shortcuts

/** Co się dzieje po dotknięciu fragmentu widgetu. */
object Actions {
    fun label(ctx: Context, a: String): String {
        if (a.startsWith("app:")) return "Aplikacja: " + Shortcuts.appLabel(ctx, a.removePrefix("app:"))
        return TapAction.CHOICES.firstOrNull { it.first == a }?.second ?: a
    }

    private fun flags() = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun rc(widgetId: Int, slot: Int) = (widgetId and 0xFFFFF) * 64 + slot

    fun activity(ctx: Context, i: Intent, widgetId: Int, slot: Int): PendingIntent =
        PendingIntent.getActivity(ctx, rc(widgetId, slot), i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags())

    /** Akcja w odbiorniku aplikacji (bez otwierania okna). */
    fun broadcast(ctx: Context, action: String, widgetId: Int, slot: Int, arg: String = ""): PendingIntent {
        val i = Intent(ctx, ActionReceiver::class.java)
            .setAction(ActionReceiver.ACTION)
            .setData(Uri.parse("pixelwidget://a/$widgetId/$slot"))
            .putExtra("what", action)
            .putExtra("arg", arg)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        return PendingIntent.getBroadcast(ctx, rc(widgetId, slot), i, flags())
    }

    /** PendingIntent dla akcji wybranej w ustawieniach; null = nic. */
    fun pending(ctx: Context, action: String, widgetId: Int, slot: Int): PendingIntent? = when {
        action == TapAction.CLOCK -> activity(ctx, Screen.CLOCK_LAUNCHER.intent(ctx), widgetId, slot)
        action == TapAction.CALENDAR -> activity(ctx, Calendars.todayIntent(), widgetId, slot)
        action == TapAction.WEATHER -> activity(ctx, Screen.WEATHER.intent(ctx), widgetId, slot)
        action == TapAction.SETTINGS -> activity(ctx, Nav.widgetSettings(ctx, widgetId), widgetId, slot)
        action == TapAction.REFRESH || action == TapAction.PET -> broadcast(ctx, action, widgetId, slot)
        action.startsWith("app:") -> Shortcuts.intent(ctx, action)?.let { activity(ctx, it, widgetId, slot) }
        else -> null
    }
}
