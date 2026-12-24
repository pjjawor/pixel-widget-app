package com.pixelwidget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.pixelwidget.core.WidgetRefresh
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.settings.WidgetMemory
import com.pixelwidget.system.AppGuard
import com.pixelwidget.widget.GuardWidget
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.WidgetTicker

// Nazwy tych klas zna launcher. Zmiana nazwy lub pakietu = widget znika z ekranu użytkownika po aktualizacji.
/** Wspólna logika wszystkich widgetów. */
abstract class BaseProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // Wywoływane też przez launcher co ~30 min i przez system po aktualizacji aplikacji:
        // odtwarza alarm, WorkManager i usługę po ubiciu procesu.
        try { Updater.reloadIfUpdated(context) } catch (_: Throwable) {}
        WidgetTicker.ensureRunning(context)
        WidgetRefresh.fetch(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        Updater.updateAll(context)
    }

    override fun onEnabled(context: Context) {
        WidgetTicker.ensureRunning(context)
        WidgetRefresh.fetch(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        // ustawienia usuwanego widgetu zostają jako wzór dla następnego widgetu tego rodzaju
        val kind = WidgetKind.values().firstOrNull { it.provider == this::class.java.name }
        for (id in appWidgetIds) {
            try { WidgetMemory.remember(context, id, kind) } catch (_: Throwable) {}
            Config.delete(context, id)
        }
    }

    override fun onDisabled(context: Context) {
        WidgetTicker.ensureRunning(context) // brak widgetów -> posprząta
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Updater.ACTION_REFRESH) {
            WidgetRefresh.fetch(context)
            Updater.updateAll(context)
        }
    }
}

/** Widget zegara (nazwa klasy bez zmian, żeby już dodane widgety działały dalej). */
class WidgetProvider : BaseProvider()

class PanelWidgetProvider : BaseProvider()

class ClockMochiWidgetProvider : BaseProvider()

class MochiWidgetProvider : BaseProvider()

class WeatherWidgetProvider : BaseProvider()

class DayWidgetProvider : BaseProvider()

class WeekWidgetProvider : BaseProvider()

class TasksWidgetProvider : BaseProvider()

class BatteryWidgetProvider : BaseProvider()

class MusicWidgetProvider : BaseProvider()

class TilesWidgetProvider : BaseProvider()

class TileWidgetProvider : BaseProvider()

class GuardWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        GuardWidget.refresh(context)
        if (AppGuard.enabled(context)) WidgetTicker.scheduleTick(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        GuardWidget.refresh(context)
    }

    override fun onEnabled(context: Context) {
        GuardWidget.refresh(context)
    }
}
