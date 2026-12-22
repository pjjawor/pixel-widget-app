package com.pixelwidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Wygląd ekranu pogody: które karty, w jakiej kolejności, większy tekst i pogoda w innych miejscach. */
object WxUi {
    val SECTIONS = listOf("alerts" to "Ostrzeżenia", "advice" to "W skrócie (co ubrać, kiedy wyjść)", "places" to "Inne miejsca", "rain" to "Opady na 2 godziny", "hours" to "Najbliższe godziny",
        "days" to "Prognoza na 16 dni", "tiles" to "Warunki teraz", "chart" to "Wykres 48 godzin", "month" to "Najbliższe tygodnie")
    val TILES = listOf("wind" to "Wiatr", "hum" to "Wilgotność", "uv" to "Indeks UV", "precip" to "Opady dziś", "press" to "Ciśnienie", "sun" to "Wschód i zachód", "vis" to "Widoczność", "air" to "Powietrze", "pollen" to "Pyłki", "moon" to "Księżyc")

    fun tileId(title: String) = when (title) { "Wiatr" -> "wind"; "Wilgotność" -> "hum"; "Indeks UV" -> "uv"; "Opady dziś" -> "precip"; "Ciśnienie" -> "press"; "Wschód", "Zachód" -> "sun"; "Widoczność" -> "vis"; "Powietrze" -> "air"; "Pyłki" -> "pollen"; else -> "moon" }

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("pixelwidget_wxui", Context.MODE_PRIVATE)
    fun order(ctx: Context): List<String> { val s = (p(ctx).getString("order", "") ?: "").split(',').filter { x -> SECTIONS.any { it.first == x } }.distinct(); return s + SECTIONS.map { it.first }.filter { it !in s } }
    fun setOrder(ctx: Context, l: List<String>) = p(ctx).edit().putString("order", l.joinToString(",")).apply()
    fun on(ctx: Context, id: String) = !p(ctx).getBoolean("off_$id", false)
    fun setOn(ctx: Context, id: String, v: Boolean) = p(ctx).edit().putBoolean("off_$id", !v).apply()
    fun scale(ctx: Context) = if (p(ctx).getBoolean("big", false)) 1.18f else 1f
    fun setBig(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("big", v).apply()

    class Place(val name: String, val lat: Double, val lon: Double, val at: Long = 0L, val temp: Double = 0.0, val code: Int = 0, val isDay: Boolean = true, val max: Double = 0.0, val min: Double = 0.0, val pop: Int = -1)

    fun places(ctx: Context): List<Place> = try { val a = JSONArray(p(ctx).getString("places", "[]")); List(a.length()) { a.getJSONObject(it).let { o -> Place(o.optString("n"), o.optDouble("la"), o.optDouble("lo"), o.optLong("at"), o.optDouble("t"), o.optInt("c"), o.optBoolean("d", true), o.optDouble("x"), o.optDouble("m"), o.optInt("p", -1)) } } } catch (_: Throwable) { emptyList() }
    fun setPlaces(ctx: Context, l: List<Place>) = p(ctx).edit().putString("places", JSONArray().apply { l.forEach { put(JSONObject().put("n", it.name).put("la", it.lat).put("lo", it.lon).put("at", it.at).put("t", it.temp).put("c", it.code).put("d", it.isDay).put("x", it.max).put("m", it.min).put("p", it.pop)) } }.toString()).apply()

    /** Bieżąca pogoda i zakres dnia dla wszystkich miejsc jednym zapytaniem (blokuje). */
    fun fetchPlaces(ctx: Context) {
        val l = places(ctx); if (l.isEmpty()) return
        val s = NetFacts.get("https://api.open-meteo.com/v1/forecast?latitude=${l.joinToString(",") { "${it.lat}" }}&longitude=${l.joinToString(",") { "${it.lon}" }}" +
            "&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&forecast_days=1&timezone=auto", "application/json")
        val fresh = parse(s, l, System.currentTimeMillis())
        // miejsca mogły się zmienić w trakcie pobierania
        setPlaces(ctx, places(ctx).map { p -> fresh.firstOrNull { it.name == p.name && it.lat == p.lat } ?: p })
    }

    fun parse(s: String, l: List<Place>, now: Long): List<Place> {
        val a = if (s.trimStart().startsWith("[")) JSONArray(s) else JSONArray().put(JSONObject(s))
        return l.mapIndexedNotNull { i, p -> val o = a.optJSONObject(i) ?: return@mapIndexedNotNull null; val c = o.getJSONObject("current"); val d = o.getJSONObject("daily")
            Place(p.name, p.lat, p.lon, now, c.getDouble("temperature_2m"), c.getInt("weather_code"), c.optInt("is_day", 1) == 1, d.getJSONArray("temperature_2m_max").getDouble(0), d.getJSONArray("temperature_2m_min").getDouble(0), d.optJSONArray("precipitation_probability_max")?.optInt(0, -1) ?: -1) }
    }
}
