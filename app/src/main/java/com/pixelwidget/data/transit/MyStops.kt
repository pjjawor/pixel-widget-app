package com.pixelwidget.data.transit

import android.content.Context
import org.json.JSONArray

/** Przystanki wybrane przez użytkownika i ustawienia widgetu odjazdów. */
object MyStops {
    fun all(ctx: Context): List<Ztm.Group> = try {
        val a = JSONArray(ZtmPrefs.of(ctx).getString("groups", "[]"))
        List(a.length()) { Ztm.Group.fromJson(a.getJSONObject(it)) }
    } catch (_: Throwable) { emptyList() }

    fun save(ctx: Context, g: List<Ztm.Group>) {
        ZtmPrefs.of(ctx).edit().putString("groups", JSONArray().apply { g.forEach { put(it.toJson()) } }.toString()).apply()
    }

    /** Widget Odjazdy: najpierw najbliższy przystanek (z ostatniej dokładnej pozycji). */
    fun widgetNearby(ctx: Context) = ZtmPrefs.of(ctx).getBoolean("wNearby", true)

    fun setWidgetNearby(ctx: Context, on: Boolean) { ZtmPrefs.of(ctx).edit().putBoolean("wNearby", on).apply(); if (on) usePlanner(ctx) }

    /** Wyszukiwarka używana — rozkład ma się odświeżać także bez wybranych przystanków. */
    fun usePlanner(ctx: Context) { if (!ZtmPrefs.of(ctx).getBoolean("planner", false)) ZtmPrefs.of(ctx).edit().putBoolean("planner", true).apply() }
}
