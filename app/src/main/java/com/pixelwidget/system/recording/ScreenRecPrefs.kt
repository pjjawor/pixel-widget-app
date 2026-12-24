package com.pixelwidget.system.recording

import android.content.Context

/** Ustawienia nagrywania ekranu. */
object ScreenRecPrefs {
    private const val P = "pixelwidget_rec"
    private fun p(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)

    /** Dźwięk: telefon + mikrofon / tylko telefon / tylko mikrofon / bez dźwięku. */
    val AUDIO = listOf("all" to "Wszystko: Ty, rozmówca i dźwięki telefonu", "system_mic" to "Telefon + mikrofon (bez rozmówcy)", "system" to "Tylko dźwięk telefonu", "mic" to "Tylko mikrofon", "none" to "Bez dźwięku")
    val RES = listOf("native" to "Pełna", "1080" to "1080p", "720" to "720p")
    val QUALITY = listOf("high" to "Wysoka", "normal" to "Normalna", "small" to "Mały plik")

    fun audio(ctx: Context) = p(ctx).getString("audio", "all")!!.let { if (it == "videocall") "all" else it }
    /** Czy tryb chce głosu rozmówcy (przez proces pomocniczy nagrywania rozmów). */
    fun wantsPeer(mode: String) = mode == "all" || mode == "videocall"
    fun res(ctx: Context) = p(ctx).getString("res", "1080")!!
    fun quality(ctx: Context) = p(ctx).getString("quality", "high")!!
    fun fps(ctx: Context) = p(ctx).getInt("fps", 30)
    fun countdown(ctx: Context) = p(ctx).getInt("countdown", 3)
    fun bubble(ctx: Context) = p(ctx).getBoolean("bubble", true)
    fun stopOnScreenOff(ctx: Context) = p(ctx).getBoolean("screenOff", false)
    /** Po zapisaniu od razu zamień mowę na tekst (w tle). */
    fun autoText(ctx: Context) = p(ctx).getBoolean("autoText", false)

    fun set(ctx: Context, k: String, v: Any) {
        val e = p(ctx).edit()
        when (v) { is String -> e.putString(k, v); is Int -> e.putInt(k, v); is Boolean -> e.putBoolean(k, v) }
        e.apply()
    }

    // „wideorozmowa”: dźwięk z procesu pomocniczego (jak przy nagrywaniu rozmów); gdy niedostępny — zwykły telefon + mikrofon
    fun usesMic(mode: String) = mode == "system_mic" || mode == "mic" || wantsPeer(mode)
    fun usesSystem(mode: String) = mode == "system_mic" || mode == "system" || wantsPeer(mode)
}
