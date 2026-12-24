package com.pixelwidget.data.settings

import android.content.Context

/** O czym i jak często mówi Mochi. */
object TalkPrefs {
    const val PREFS = "mochi_talk"

    val CATS: List<Pair<String, String>> = listOf(
        "hour" to "Pełne godziny i pory dnia (poranne podsumowanie)",
        "weather" to "Pogoda: deszcz, zmiany pogody, mróz, wiatr, UV, powietrze",
        "events" to "Kalendarz i zadania",
        "phone" to "Telefon: bateria, ładowanie, budzik, powiadomienia, kroki",
        "music" to "Muzyka (co teraz gra)",
        "holidays" to "Święta, dni wolne i imieniny",
        "facts" to "Ciekawostki z Wikipedii (internet)",
        "history" to "Tego dnia w historii (internet)",
        "news" to "Najnowsze wiadomości (internet)",
        "rates" to "Kursy walut NBP (internet)",
        "poznan" to "Poznań: odjazdy ZTM i wiadomości lokalne (internet)",
        "mochi" to "Humorki i teksty Mochi",
    )

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun on(ctx: Context) = p(ctx).getBoolean("on", true)
    fun setOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("on", v).apply()
    fun cat(ctx: Context, id: String) = p(ctx).getBoolean("c_$id", true)
    fun setCat(ctx: Context, id: String, v: Boolean) = p(ctx).edit().putBoolean("c_$id", v).apply()
    /** co ile minut nowy temat */
    fun every(ctx: Context) = p(ctx).getInt("every", 2).coerceIn(1, 30)
    fun setEvery(ctx: Context, v: Int) = p(ctx).edit().putInt("every", v).apply()
}
