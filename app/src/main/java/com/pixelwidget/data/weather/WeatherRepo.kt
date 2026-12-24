package com.pixelwidget.data.weather

import android.content.Context
import com.pixelwidget.core.Http
import com.pixelwidget.data.settings.Config
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONObject

object WeatherRepo {
    private const val KEY_JSON = "weather_json"
    private const val KEY_TIME = "weather_time"
    private const val KEY_AIR = "air_json"
    private const val MAX_AGE_MS = 12L * 3600 * 1000

    fun cached(ctx: Context): Weather? {
        val p = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        val json = p.getString(KEY_JSON, null) ?: return null
        val t = p.getLong(KEY_TIME, 0L)
        if (System.currentTimeMillis() - t > MAX_AGE_MS) return null
        return try { parse(json, t).also { applyAir(ctx, it) } } catch (_: Throwable) { null }
    }

    /** Jakość powietrza (europejski indeks AQI) z Open-Meteo. */
    private fun fetchAir(ctx: Context, cfg: Config) {
        val url = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=${cfg.lat}&longitude=${cfg.lon}" +
            "&hourly=european_aqi,pm2_5&past_days=1&forecast_days=2"
        val pr = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        try {
            // serwis jakości powietrza bywa wolny: dłuższy czas oczekiwania i jedna ponowna próba
            val body = try { Http.text(url, readMs = 30_000) } catch (e: Throwable) { Thread.sleep(2000); Http.text(url, readMs = 30_000) }
            pr.edit().putString(KEY_AIR, body).remove("air_err").apply()
        } catch (t: Throwable) {
            pr.edit().putString("air_err", t.toString()).apply()
        }
    }

    private fun applyAir(ctx: Context, w: Weather) {
        try {
            val body = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).getString(KEY_AIR, null) ?: "{}"
            val o = JSONObject(body)
            val cur = o.optJSONObject("current")
            var aqi = cur?.optDouble("european_aqi", Double.NaN) ?: Double.NaN
            var pm = cur?.optDouble("pm2_5", Double.NaN) ?: Double.NaN
            // „teraz” bywa puste (np. w nocy) — wtedy ostatni dostępny pomiar godzinowy
            val h = o.optJSONObject("hourly")
            if (h != null && (aqi.isNaN() || pm.isNaN())) {
                val t = h.optJSONArray("time"); val a = h.optJSONArray("european_aqi"); val p = h.optJSONArray("pm2_5")
                // czasy godzinowe w UTC (zapytanie bez strefy czasowej)
                val nowS = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(Date())
                if (t != null) for (i in t.length() - 1 downTo 0) {
                    if (t.optString(i) > nowS) continue
                    if (aqi.isNaN()) a?.optDouble(i, Double.NaN)?.let { if (!it.isNaN()) aqi = it }
                    if (pm.isNaN()) p?.optDouble(i, Double.NaN)?.let { if (!it.isNaN()) pm = it }
                    if (!aqi.isNaN() && !pm.isNaN()) break
                }
            }
            w.aqi = if (aqi.isNaN()) -1 else aqi.toInt()
            w.pm25 = if (pm.isNaN()) -1.0 else pm
        } catch (_: Throwable) {
        }
        // zapas: jakość powietrza z ekranu szczegółów pogody (osobne, sprawdzone zapytanie)
        if (w.aqi < 0) try {
            WeatherDetailRepo.load(ctx)?.airNow(System.currentTimeMillis())?.let { a ->
                if (a.aqi >= 0) { w.aqi = a.aqi; if (w.pm25 < 0) w.pm25 = a.pm25 }
            }
        } catch (_: Throwable) {
        }
    }

    /** Surowa odpowiedź prognozy widgetu (zapas dla ekranu szczegółów). */
    fun cachedJson(ctx: Context): String? = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).getString(KEY_JSON, null)

    /** Opis jakości powietrza (skala europejska). */
    fun airLabel(aqi: Int): String = when {
        aqi < 0 -> "—"
        aqi <= 20 -> "b. dobre"
        aqi <= 40 -> "dobre"
        aqi <= 60 -> "średnie"
        aqi <= 80 -> "złe"
        aqi <= 100 -> "b. złe"
        else -> "fatalne"
    }

    fun airColor(aqi: Int): Int = when {
        aqi < 0 -> 0xFF9A9AA8.toInt()
        aqi <= 20 -> 0xFF50E3A4.toInt()
        aqi <= 40 -> 0xFF9BE15D.toInt()
        aqi <= 60 -> 0xFFFFD84D.toInt()
        aqi <= 80 -> 0xFFFF9F43.toInt()
        aqi <= 100 -> 0xFFFF4D5E.toInt()
        else -> 0xFFB35CFF.toInt()
    }

    /** Pobiera pogodę z Open-Meteo (bez klucza API). Wywoływać poza wątkiem UI. */
    fun fetch(ctx: Context, cfg: Config): Weather? {
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${cfg.lat}&longitude=${cfg.lon}" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,is_day,wind_speed_10m" +
            "&hourly=temperature_2m,weather_code,is_day,precipitation_probability" +
            "&minutely_15=precipitation" +
            "&daily=sunrise,sunset,temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max,uv_index_max" +
            "&timezone=auto&forecast_days=5"
        return try {
            // ponowne próby z rosnącą przerwą (chwilowe błędy sieci, słaby zasięg albo limit zapytań)
            val body = try { Http.text(url) } catch (e: Throwable) {
                Thread.sleep(1500)
                try { Http.text(url) } catch (e2: Throwable) { Thread.sleep(5000); Http.text(url) }
            }
            val now = System.currentTimeMillis()
            val w = parse(body, now)
            ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_JSON, body).putLong(KEY_TIME, now).apply()
            fetchAir(ctx, cfg)
            applyAir(ctx, w)
            w
        } catch (_: Throwable) {
            null
        }
    }

    fun parse(json: String, fetchedAt: Long): Weather = ForecastParser(JSONObject(json)).weather(fetchedAt)

    class Place(val label: String, val name: String, val lat: Double, val lon: Double)

    /** Wyszukiwanie miejscowości (geokodowanie Open-Meteo). */
    fun search(query: String): List<Place> {
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=" +
            URLEncoder.encode(query, "UTF-8") + "&count=8&language=pl&format=json"
        val o = JSONObject(Http.text(url))
        val arr = o.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<Place>()
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val name = r.optString("name")
            val admin = r.optString("admin1", "")
            val country = r.optString("country", "")
            val label = listOf(name, admin, country).filter { it.isNotEmpty() }.joinToString(", ")
            out.add(Place(label, name, r.optDouble("latitude"), r.optDouble("longitude")))
        }
        return out
    }
}
