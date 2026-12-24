package com.pixelwidget.data.settings

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context

/** Rodzaje widgetów w aplikacji. */
enum class WidgetKind(val title: String, val defW: Int, val defH: Int, provider: String, val blocks: Boolean = false) {
    CLOCK("Zegar", 280, 120, "WidgetProvider"),
    CLOCK_MOCHI("Zegar z Mochi", 340, 170, "ClockMochiWidgetProvider"),
    PANEL("Panel z Mochi", 340, 500, "PanelWidgetProvider", true),
    MOCHI("Mochi", 150, 150, "MochiWidgetProvider"),
    WEATHER("Pogoda", 300, 160, "WeatherWidgetProvider"),
    DAY("Plan dnia", 320, 330, "DayWidgetProvider", true),
    WEEK("Tydzień", 330, 250, "WeekWidgetProvider", true),
    TASKS("Zadania i notatki", 320, 250, "TasksWidgetProvider", true),
    BATTERY("Baterie", 160, 110, "BatteryWidgetProvider", true),
    MUSIC("Muzyka", 320, 80, "MusicWidgetProvider", true),
    TILES("Kafelki skrótów", 320, 90, "TilesWidgetProvider", true),
    TILE("Kafelek", 80, 80, "TileWidgetProvider", true);

    /** Pełna nazwa klasy, pod którą launcher zna widget. Klasy są w [com.pixelwidget] i nie wolno zmieniać ich nazw. */
    val provider: String = "com.pixelwidget.$provider"
}

/** Widgety na ekranie głównym: które są, jakiego rodzaju i z jakimi klockami. */
object Widgets {
    fun ids(ctx: Context, kind: WidgetKind): IntArray = ids(ctx, kind.provider)

    fun ids(ctx: Context, provider: String): IntArray = try {
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, provider))
    } catch (_: Throwable) { IntArray(0) }

    /** Wszystkie widgety aplikacji: (id, rodzaj). */
    fun all(ctx: Context): List<Pair<Int, WidgetKind>> = WidgetKind.values().flatMap { k -> ids(ctx, k).map { it to k } }

    fun any(ctx: Context): Boolean = all(ctx).isNotEmpty()

    fun kindOf(ctx: Context, id: Int): WidgetKind {
        val cls = try { AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id)?.provider?.className } catch (_: Throwable) { null }
        return WidgetKind.values().firstOrNull { it.provider == cls } ?: WidgetKind.CLOCK
    }

    /** Rodzaje klocków na wszystkich widgetach (np. czy jest widget wiadomości — wtedy pobieramy je niezależnie od Mochi). */
    fun blockTypes(ctx: Context): Set<BlockType> =
        all(ctx).filter { it.second.blocks }.flatMap { (id, k) -> Layouts.load(ctx, id, k).map { it.type } }.toSet()
}
