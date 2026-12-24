package com.pixelwidget.data.weather

import android.content.Context
import com.pixelwidget.core.Http
import org.json.JSONArray
import org.json.JSONObject

/** Pogoda w innych miejscach (karta na ekranie pogody). */
object OtherPlaces {
    class Place(
        val name: String, val lat: Double, val lon: Double, val at: Long = 0L, val temp: Double = 0.0, val code: Int = 0,
        val isDay: Boolean = true, val max: Double = 0.0, val min: Double = 0.0, val pop: Int = -1,
    ) {
        fun toJson(): JSONObject = JSONObject().put("n", name).put("la", lat).put("lo", lon).put("at", at).put("t", temp).put("c", code)
            .put("d", isDay).put("x", max).put("m", min).put("p", pop)

        companion object {
            fun from(o: JSONObject) = Place(
                o.optString("n"), o.optDouble("la"), o.optDouble("lo"), o.optLong("at"), o.optDouble("t"), o.optInt("c"),
                o.optBoolean("d", true), o.optDouble("x"), o.optDouble("m"), o.optInt("p", -1),
            )
        }
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("pixelwidget_wxui", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<Place> = try {
        val a = JSONArray(prefs(ctx).getString("places", "[]"))
        List(a.length()) { Place.from(a.getJSONObject(it)) }
    } catch (_: Throwable) { emptyList() }

    fun save(ctx: Context, places: List<Place>) =
        prefs(ctx).edit().putString("places", JSONArray(places.map { it.toJson() }).toString()).apply()

    /** Bieżąca pogoda i zakres dnia dla wszystkich miejsc jednym zapytaniem (blokuje). */
    fun refresh(ctx: Context) {
        val list = all(ctx)
        if (list.isEmpty()) return
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${list.joinToString(",") { "${it.lat}" }}&longitude=${list.joinToString(",") { "${it.lon}" }}" +
            "&current=temperature_2m,weather_code,is_day&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max&forecast_days=1&timezone=auto"
        val fresh = parse(Http.text(url, "application/json"), list, System.currentTimeMillis())
        // miejsca mogły się zmienić w trakcie pobierania
        save(ctx, all(ctx).map { p -> fresh.firstOrNull { it.name == p.name && it.lat == p.lat } ?: p })
    }

    /** Odpowiedź dla jednego miejsca to obiekt, dla kilku — tablica w tej samej kolejności. */
    fun parse(s: String, places: List<Place>, now: Long): List<Place> {
        val a = if (s.trimStart().startsWith("[")) JSONArray(s) else JSONArray().put(JSONObject(s))
        return places.mapIndexedNotNull { i, p ->
            val o = a.optJSONObject(i) ?: return@mapIndexedNotNull null
            val c = o.getJSONObject("current")
            val d = o.getJSONObject("daily")
            Place(
                p.name, p.lat, p.lon, now, c.getDouble("temperature_2m"), c.getInt("weather_code"), c.optInt("is_day", 1) == 1,
                d.getJSONArray("temperature_2m_max").getDouble(0), d.getJSONArray("temperature_2m_min").getDouble(0),
                d.optJSONArray("precipitation_probability_max")?.optInt(0, -1) ?: -1,
            )
        }
    }
}
