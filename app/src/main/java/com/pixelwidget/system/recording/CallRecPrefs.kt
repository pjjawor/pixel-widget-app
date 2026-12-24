package com.pixelwidget.system.recording

import android.content.Context
import org.json.JSONObject

/** Ustawienia nagrywania rozmów. */
object CallRecPrefs {
    private const val P = "pixelwidget_callrec"
    private fun p(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
    fun flag(ctx: Context, k: String) = p(ctx).getBoolean(k, false)

    val MODES = listOf("off" to "Tylko wybrane osoby", "ask" to "Pytaj przy każdej", "auto" to "Nagrywaj wszystkie")
    val KEEP = listOf(0 to "Nigdy", 7 to "7 dni", 30 to "30 dni", 90 to "90 dni", 365 to "Rok")

    fun mode(ctx: Context) = p(ctx).getString("mode", "ask")!!
    fun phone(ctx: Context) = p(ctx).getBoolean("src_phone", true)
    fun whatsapp(ctx: Context) = p(ctx).getBoolean("src_whatsapp", true)
    fun messenger(ctx: Context) = p(ctx).getBoolean("src_messenger", true)
    fun otherVoip(ctx: Context) = p(ctx).getBoolean("src_other", true)
    /** Przeglądarki (Meet / Messenger w Chrome) — domyślnie wyłączone: dyktowanie głosowe też włącza „tryb rozmowy”. */
    fun browsers(ctx: Context) = p(ctx).getBoolean("src_browser", false)
    fun format(ctx: Context) = p(ctx).getString("format", "m4a")!!
    fun split(ctx: Context) = p(ctx).getBoolean("split", false)
    fun bubble(ctx: Context) = p(ctx).getBoolean("bubble", true)
    fun keepDays(ctx: Context) = p(ctx).getInt("keep", 0)
    fun skipContacts(ctx: Context): Set<String> = p(ctx).getStringSet("skip", emptySet()) ?: emptySet()
    /** Strategia dla zwykłych rozmów wybrana autotestem: "call" (obie strony), "updown", "mic". */
    fun gsmStrategy(ctx: Context) = p(ctx).getString("gsm", "call")!!
    /** Po rozmowie od razu zamień na tekst (w tle). */
    fun autoText(ctx: Context) = p(ctx).getBoolean("autoText", false)
    /** „Zawsze nagrywaj”: wpisy „Nazwa|numer” — rozmowy z tymi osobami nagrywają się same, w każdym trybie. */
    fun always(ctx: Context): Set<String> = p(ctx).getStringSet("always", emptySet()) ?: emptySet()
    fun digits9(n: String) = n.filter { it.isDigit() }.takeLast(9)
    /** Wpis listy: „Nazwa|numer|tryb” (tryb: auto = nagrywaj sam, ask = zapytaj). Stare wpisy bez trybu = auto. */
    fun entryName(e: String) = e.split('|').getOrElse(0) { "" }
    fun entryNumber(e: String) = e.split('|').getOrElse(1) { "" }
    fun entryMode(e: String) = e.split('|').getOrElse(2) { "auto" }.ifBlank { "auto" }
    fun entry(name: String, number: String, mode: String) = "${name.replace('|', ' ').trim()}|${number.replace('|', ' ').trim()}|$mode"
    /** Po restarcie: przypomnij o Wi‑Fi (jedno dotknięcie) i uruchom nagrywanie samo, gdy tylko złapie sieć. */
    /** Powiadomienie „czeka na Wi‑Fi” — domyślnie wyłączone (samo uruchomienie po połączeniu z Wi‑Fi działa zawsze). */
    fun bootWifi(ctx: Context) = p(ctx).getBoolean("bootWifi2", false)
    /** Po uruchomieniu wyłącz Wi‑Fi z powrotem, jeśli było wyłączone. */
    fun wifiOffAfter(ctx: Context) = p(ctx).getBoolean("wifiOffAfter", true)

    fun set(ctx: Context, k: String, v: Any) {
        val e = p(ctx).edit()
        when (v) { is String -> e.putString(k, v); is Int -> e.putInt(k, v); is Boolean -> e.putBoolean(k, v); is Set<*> -> e.putStringSet(k, v.map { it.toString() }.toSet()) }
        e.apply()
    }

    /** Znaczniki nagrań (nazwa pliku → lista sekund) i opis rozmowy. */
    fun meta(ctx: Context, name: String): JSONObject? = p(ctx).getString("meta_$name", null)?.let { try { JSONObject(it) } catch (_: Throwable) { null } }
    fun setMeta(ctx: Context, name: String, o: JSONObject) = p(ctx).edit().putString("meta_$name", o.toString()).apply()
}
