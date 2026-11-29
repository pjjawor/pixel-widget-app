package com.pixelwidget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** Rodzaje widgetów w aplikacji. */
enum class WidgetKind(val title: String, val defW: Int, val defH: Int, val blocks: Boolean = false) {
    CLOCK("Zegar", 280, 120),
    CLOCK_MOCHI("Zegar z Mochi", 340, 170),
    PANEL("Panel z Mochi", 340, 500, true),
    MOCHI("Mochi", 150, 150),
    WEATHER("Pogoda", 300, 160),
    DAY("Plan dnia", 320, 330, true),
    WEEK("Tydzień", 330, 250, true),
    TASKS("Zadania i notatki", 320, 250, true),
    BATTERY("Baterie", 160, 110, true),
    MUSIC("Muzyka", 320, 80, true),
    TILES("Kafelki skrótów", 320, 90, true),
    TILE("Kafelek", 80, 80, true),
}

object WidgetKinds {
    fun provider(kind: WidgetKind): Class<out AppWidgetProvider> = when (kind) {
        WidgetKind.CLOCK -> WidgetProvider::class.java
        WidgetKind.CLOCK_MOCHI -> ClockMochiWidgetProvider::class.java
        WidgetKind.PANEL -> PanelWidgetProvider::class.java
        WidgetKind.MOCHI -> MochiWidgetProvider::class.java
        WidgetKind.WEATHER -> WeatherWidgetProvider::class.java
        WidgetKind.DAY -> DayWidgetProvider::class.java
        WidgetKind.WEEK -> WeekWidgetProvider::class.java
        WidgetKind.TASKS -> TasksWidgetProvider::class.java
        WidgetKind.BATTERY -> BatteryWidgetProvider::class.java
        WidgetKind.MUSIC -> MusicWidgetProvider::class.java
        WidgetKind.TILES -> TilesWidgetProvider::class.java
        WidgetKind.TILE -> TileWidgetProvider::class.java
    }

    fun ids(ctx: Context, kind: WidgetKind): IntArray =
        try {
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, provider(kind)))
        } catch (_: Throwable) {
            IntArray(0)
        }

    fun kindOf(ctx: Context, id: Int): WidgetKind {
        val cls = try {
            AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id)?.provider?.className
        } catch (_: Throwable) {
            null
        }
        return WidgetKind.values().firstOrNull { provider(it).name == cls } ?: WidgetKind.CLOCK
    }
}

/** Wspólna logika wszystkich widgetów. */
abstract class BaseProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // Wywoływane też przez launcher co ~30 min i przez system po aktualizacji aplikacji:
        // odtwarza alarm, WorkManager i usługę po ubiciu procesu.
        try { Updater.reloadIfUpdated(context) } catch (_: Throwable) {}
        Updater.ensureRunning(context)
        WeatherWorker.runNow(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        Updater.updateAll(context)
    }

    override fun onEnabled(context: Context) {
        Updater.ensureRunning(context)
        WeatherWorker.runNow(context)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        // ustawienia usuwanego widgetu zostają jako wzór dla następnego widgetu tego rodzaju
        val kind = WidgetKind.values().firstOrNull { WidgetKinds.provider(it) == this::class.java }
        for (id in appWidgetIds) {
            try { WidgetMemory.remember(context, id, kind) } catch (_: Throwable) {}
            Config.delete(context, id)
        }
    }

    override fun onDisabled(context: Context) {
        Updater.ensureRunning(context) // brak widgetów -> posprząta
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Updater.ACTION_REFRESH) {
            WeatherWorker.runNow(context)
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
