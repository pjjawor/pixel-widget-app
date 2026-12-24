package com.pixelwidget.data.settings

import android.content.Context

/** Rodzaje klocków, z których składa się widget. [minW]/[minH] w „dużych” polach (1 pole = 2×2 kratki siatki 8×16). */
enum class BlockType(val title: String, val minW: Int, val minH: Int, val maxCount: Int = 9) {
    CLOCK("Zegar i data", 1, 1, 1),
    MOCHI("Mochi w pokoju", 1, 2, 1),
    DATE("Kartka z kalendarza", 1, 1),
    WEATHER_NOW("Pogoda teraz", 1, 1),
    HOURLY("Pogoda godzinowa", 2, 1),
    DAYS("Pogoda na dni", 2, 1),
    RAIN("Opady na 2 godziny", 2, 1),
    AGENDA("Plan dnia (kalendarz)", 2, 1),
    WEEK("Tydzień (kalendarz)", 4, 2),
    TASKS("Zadania", 2, 1),
    NOTES("Notatki", 2, 1),
    STATS("Bateria, kroki, ekran, dzień", 1, 1),
    BATTERY("Baterie (telefon i Bluetooth)", 1, 1),
    MUSIC("Muzyka", 1, 1),
    TILES("Kafelki skrótów", 1, 1),
    TALK("Mochi mówi (dymek z wiadomościami)", 2, 1),
    NEWS("Wiadomości z internetu", 2, 2),
    RATES("Kursy walut NBP", 1, 1),
    DEPARTURES("Odjazdy ZTM na żywo", 2, 2),
    LOCAL_NEWS("Wiadomości z Poznania i okolic", 2, 2),
    WX_FACTS("Pogoda w skrócie (ciekawostki)", 2, 1),
    TODAY("Dziś: najważniejsze w prostych zdaniach", 2, 2, 1),
}

class Block(var type: BlockType, var x: Int, var y: Int, var w: Int, var h: Int) {
    fun copy() = Block(type, x, y, w, h)
    fun contains(cx: Int, cy: Int) = cx >= x && cx < x + w && cy >= y && cy < y + h
    fun overlaps(o: Block) = x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h
}

class Preset(val id: String, val title: String, val blocks: List<Block>)

object Layouts {
    /** ile kratek siatki przypada na jedno „duże” pole (dawna siatka 4×8) */
    const val FINE = 2
    const val COLS = 4 * FINE
    const val ROWS = 8 * FINE

    /** gotowe układy opisane w dużych polach (4×8) */
    private fun b(t: BlockType, x: Int, y: Int, w: Int, h: Int) = Block(t, x * FINE, y * FINE, w * FINE, h * FINE)

    fun minW(t: BlockType) = t.minW * FINE
    fun minH(t: BlockType) = t.minH * FINE

    val PRESETS: List<Preset> = listOf(
        Preset("panel", "Panel z Mochi", listOf(
            b(BlockType.CLOCK, 0, 0, 2, 2), b(BlockType.MOCHI, 2, 0, 2, 2),
            b(BlockType.WEATHER_NOW, 0, 2, 2, 2), b(BlockType.AGENDA, 2, 2, 2, 3),
            b(BlockType.TASKS, 0, 4, 2, 3), b(BlockType.MUSIC, 2, 5, 2, 2),
            b(BlockType.TILES, 0, 7, 4, 1),
        )),
        Preset("panel_full", "Panel rozbudowany (duży ekran)", listOf(
            b(BlockType.CLOCK, 0, 0, 2, 2), b(BlockType.MOCHI, 2, 0, 2, 2),
            b(BlockType.WEATHER_NOW, 0, 2, 2, 1), b(BlockType.HOURLY, 2, 2, 2, 1),
            b(BlockType.AGENDA, 0, 3, 2, 2), b(BlockType.STATS, 2, 3, 2, 2),
            b(BlockType.MUSIC, 0, 5, 4, 1),
            b(BlockType.TASKS, 0, 6, 2, 2), b(BlockType.TILES, 2, 6, 2, 2),
        )),
        Preset("day", "Mój dzień", listOf(
            b(BlockType.DATE, 0, 0, 1, 2), b(BlockType.WEATHER_NOW, 1, 0, 3, 2),
            b(BlockType.AGENDA, 0, 2, 4, 4), b(BlockType.TASKS, 0, 6, 4, 2),
        )),
        Preset("mochi_talk", "Mochi i wiadomości", listOf(
            b(BlockType.CLOCK, 0, 0, 2, 2), b(BlockType.MOCHI, 2, 0, 2, 2),
            b(BlockType.TALK, 0, 2, 4, 2), b(BlockType.WEATHER_NOW, 0, 4, 2, 2), b(BlockType.RATES, 2, 4, 2, 2),
            b(BlockType.NEWS, 0, 6, 4, 2),
        )),
        Preset("poznan", "Poznań: odjazdy i wiadomości", listOf(
            b(BlockType.CLOCK, 0, 0, 2, 2), b(BlockType.WEATHER_NOW, 2, 0, 2, 2),
            b(BlockType.DEPARTURES, 0, 2, 4, 3), b(BlockType.LOCAL_NEWS, 0, 5, 4, 3),
        )),
        Preset("today", "Dziś w prostych zdaniach", listOf(
            b(BlockType.CLOCK, 0, 0, 2, 2), b(BlockType.WEATHER_NOW, 2, 0, 2, 2),
            b(BlockType.TODAY, 0, 2, 4, 4), b(BlockType.AGENDA, 0, 6, 4, 2),
        )),
        Preset("week", "Tydzień", listOf(b(BlockType.WEEK, 0, 0, 4, 8))),
        Preset("tasks", "Zadania i notatki", listOf(b(BlockType.TASKS, 0, 0, 2, 8), b(BlockType.NOTES, 2, 0, 2, 8))),
        Preset("battery", "Baterie", listOf(b(BlockType.BATTERY, 0, 0, 4, 8))),
        Preset("music", "Muzyka", listOf(b(BlockType.MUSIC, 0, 0, 4, 8))),
        Preset("tiles", "Kafelki skrótów", listOf(b(BlockType.TILES, 0, 0, 4, 8))),
        Preset("dashboard", "Pulpit", listOf(
            b(BlockType.CLOCK, 0, 0, 2, 2), b(BlockType.WEATHER_NOW, 2, 0, 2, 2),
            b(BlockType.RAIN, 0, 2, 4, 1), b(BlockType.WEEK, 0, 3, 4, 3), b(BlockType.TILES, 0, 6, 4, 2),
        )),
        Preset("minimal", "Minimal", listOf(
            b(BlockType.CLOCK, 0, 0, 4, 5), b(BlockType.WEATHER_NOW, 0, 5, 2, 3), b(BlockType.RAIN, 2, 5, 2, 3),
        )),
        Preset("mochi", "Mochi i pogoda", listOf(
            b(BlockType.MOCHI, 0, 0, 4, 5), b(BlockType.WEATHER_NOW, 0, 5, 2, 3), b(BlockType.STATS, 2, 5, 2, 3),
        )),
    )

    fun preset(id: String): Preset = PRESETS.firstOrNull { it.id == id } ?: PRESETS[0]

    fun defaultFor(kind: WidgetKind): String = when (kind) {
        WidgetKind.DAY -> "day"
        WidgetKind.WEEK -> "week"
        WidgetKind.TASKS -> "tasks"
        WidgetKind.BATTERY -> "battery"
        WidgetKind.MUSIC -> "music"
        WidgetKind.TILES, WidgetKind.TILE -> "tiles"
        else -> "panel"
    }

    fun encode(list: List<Block>): String = "v2|" + list.joinToString(";") { "${it.type.name}:${it.x},${it.y},${it.w},${it.h}" }

    /** Układy zapisane przed siatką 8×16 (bez „v2|”) są przeliczane ×2. */
    fun decode(s0: String): List<Block>? = try {
        val v2 = s0.startsWith("v2|")
        val s = s0.removePrefix("v2|")
        val k = if (v2) 1 else FINE
        s.split(';').filter { it.isNotBlank() }.mapNotNull { item ->
            val (t, r) = item.split(':')
            val n = r.split(',').map { it.toInt() * k }
            val type = try { BlockType.valueOf(t) } catch (_: Throwable) { null } ?: return@mapNotNull null
            Block(type, n[0], n[1], n[2], n[3])
        }.filter { it.x >= 0 && it.y >= 0 && it.w >= 1 && it.h >= 1 && it.x + it.w <= COLS && it.y + it.h <= ROWS }
    } catch (_: Throwable) {
        null
    }

    /** Tryb awaryjny rysowania: domyślny układ zamiast zapisanego (gdy zapisany powoduje błąd). */
    @Volatile var safeMode = false

    fun load(ctx: Context, widgetId: Int, kind: WidgetKind): List<Block> {
        val s = if (widgetId > 0 && !safeMode) WidgetMemory.prefs(ctx, widgetId, kind).getString("layout", null) else null
        return s?.let { decode(it) }?.takeIf { it.isNotEmpty() } ?: preset(defaultFor(kind)).blocks.map { it.copy() }
    }

    fun save(ctx: Context, widgetId: Int, list: List<Block>) {
        if (widgetId <= 0) return
        ctx.getSharedPreferences(Config.widgetPrefs(widgetId), Context.MODE_PRIVATE).edit().putString("layout", encode(list)).apply()
        WidgetMemory.remember(ctx, widgetId)
    }

    /** Pierwsze wolne miejsce na klocek w×h, albo null. */
    fun findSpot(list: List<Block>, w: Int, h: Int): Pair<Int, Int>? {
        for (y in 0..ROWS - h) for (x in 0..COLS - w) {
            val cand = Block(BlockType.CLOCK, x, y, w, h)
            if (list.none { it.overlaps(cand) }) return x to y
        }
        return null
    }
}
