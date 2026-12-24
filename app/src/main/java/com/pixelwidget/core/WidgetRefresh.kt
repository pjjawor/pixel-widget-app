package com.pixelwidget.core

import android.content.Context

/**
 * „Dane się zmieniły” — dane i logika zgłaszają potrzebę odświeżenia, nie wiedząc nic o widgetach.
 * Kto to wykonuje, ustala [App] przy starcie procesu.
 */
object WidgetRefresh {
    interface Handler {
        /** Narysuj widgety od nowa ([first] = widget rysowany jako pierwszy, 0 = dowolnie). */
        fun redraw(ctx: Context, first: Int)
        /** Pobierz świeże dane w tle, potem narysuj. */
        fun fetch(ctx: Context)
        /** Zaplanuj cykliczne pobieranie. */
        fun schedule(ctx: Context)
        fun cancel(ctx: Context)
    }

    @Volatile var handler: Handler? = null

    fun redraw(ctx: Context, first: Int = 0) { handler?.redraw(ctx.applicationContext, first) }
    fun fetch(ctx: Context) { handler?.fetch(ctx.applicationContext) }
    fun schedule(ctx: Context) { handler?.schedule(ctx.applicationContext) }
    fun cancel(ctx: Context) { handler?.cancel(ctx.applicationContext) }
}
