package com.pixelwidget.data.settings

import android.content.Context

/** Wygląd ekranu pogody: które karty, w jakiej kolejności, większy tekst. */
object WxUi {
    val SECTIONS = listOf(Arrangement.Item("alerts", "Ostrzeżenia"), Arrangement.Item("advice", "W skrócie (co ubrać, kiedy wyjść)"), Arrangement.Item("places", "Inne miejsca"), Arrangement.Item("rain", "Opady na 2 godziny"), Arrangement.Item("hours", "Najbliższe godziny"),
        Arrangement.Item("days", "Prognoza na 16 dni"), Arrangement.Item("tiles", "Warunki teraz"), Arrangement.Item("chart", "Wykres 48 godzin"), Arrangement.Item("month", "Najbliższe tygodnie"))
    val TILES = listOf("wind" to "Wiatr", "hum" to "Wilgotność", "uv" to "Indeks UV", "precip" to "Opady dziś", "press" to "Ciśnienie", "sun" to "Wschód i zachód", "vis" to "Widoczność", "air" to "Powietrze", "pollen" to "Pyłki", "moon" to "Księżyc")

    fun tileId(title: String) = when (title) { "Wiatr" -> "wind"; "Wilgotność" -> "hum"; "Indeks UV" -> "uv"; "Opady dziś" -> "precip"; "Ciśnienie" -> "press"; "Wschód", "Zachód" -> "sun"; "Widoczność" -> "vis"; "Powietrze" -> "air"; "Pyłki" -> "pollen"; else -> "moon" }

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("pixelwidget_wxui", Context.MODE_PRIVATE)
    val cards = Arrangement("pixelwidget_wxui", SECTIONS)
    fun tileOn(ctx: Context, id: String) = cards.isOn(ctx, "t_$id")
    fun setTileOn(ctx: Context, id: String, on: Boolean) = cards.setOn(ctx, "t_$id", on)
    fun scale(ctx: Context) = if (p(ctx).getBoolean("big", false)) 1.18f else 1f
    fun setBig(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("big", v).apply()
}
