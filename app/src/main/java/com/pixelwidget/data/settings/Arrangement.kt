package com.pixelwidget.data.settings

import android.content.Context

/**
 * Lista elementów, które można włączać i ustawiać w dowolnej kolejności („Dziś”, karty pogody).
 * Nowe elementy, których nie ma w zapisanej kolejności, trafiają na koniec.
 */
class Arrangement(private val file: String, private val items: List<Item>) {
    class Item(val id: String, val name: String, val onByDefault: Boolean = true)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE)

    fun name(id: String): String = items.first { it.id == id }.name

    fun order(ctx: Context): List<String> {
        val known = items.map { it.id }
        val saved = (prefs(ctx).getString("order", "") ?: "").split(',').filter { it in known }.distinct()
        return saved + (known - saved.toSet())
    }

    fun setOrder(ctx: Context, ids: List<String>) = prefs(ctx).edit().putString("order", ids.joinToString(",")).apply()

    fun isOn(ctx: Context, id: String): Boolean = !prefs(ctx).getBoolean("off_$id", items.firstOrNull { it.id == id }?.onByDefault == false)

    fun setOn(ctx: Context, id: String, on: Boolean) = prefs(ctx).edit().putBoolean("off_$id", !on).apply()

    fun visible(ctx: Context): List<String> = order(ctx).filter { isOn(ctx, it) }

    /** Przesuwa element o [by] miejsc. */
    fun move(ctx: Context, id: String, by: Int) {
        val ids = order(ctx).toMutableList()
        val from = ids.indexOf(id)
        val to = from + by
        if (from >= 0 && to in ids.indices) { ids.add(to, ids.removeAt(from)); setOrder(ctx, ids) }
    }
}
