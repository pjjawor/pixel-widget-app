package com.pixelwidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

/** Godzina prognozy (albo stan bieżący). */
class WxHour(
    val t: Long, val temp: Double, val feels: Double, val pop: Int, val precip: Double, val code: Int, val isDay: Boolean,
    val wind: Double, val gust: Double, val dir: Int, val hum: Int, val uv: Double, val cloud: Int,
    val pressure: Double, val vis: Double, val dew: Double,
)

class WxDay(
    val t: Long, val code: Int, val max: Double, val min: Double, val feelsMax: Double, val feelsMin: Double,
    val precip: Double, val pop: Int, val precipHours: Double, val windMax: Double, val gustMax: Double, val dir: Int,
    val uvMax: Double, val sunrise: Long, val sunset: Long, val daylight: Double, val sunshine: Double,
)

class WxTrend(val t: Long, val max: Double, val min: Double, val precip: Double)

class WxAir(val t: Long, val aqi: Int, val pm25: Double, val pm10: Double, val no2: Double, val o3: Double, val pollen: Map<String, Double>)

class WxDetail(
    val fetchedAt: Long, val city: String, val lat: Double, val lon: Double,
    val current: WxHour?, val hours: List<WxHour>, val days: List<WxDay>,
    val rain15: List<Pair<Long, Double>>, val air: List<WxAir>, val trend: List<WxTrend>,
) {
    fun airNow(now: Long): WxAir? = air.lastOrNull { it.t <= now } ?: air.firstOrNull()
}

/**
 * Szczegółowa prognoza do ekranu pogody. Źródła:
 *  - Open-Meteo Forecast API (modele służb meteorologicznych: DWD ICON, ECMWF IFS, NOAA GFS, Météo-France i inne,
 *    automatyczny wybór najlepszego dla miejsca), 16 dni, godzinowo, opady co 15 minut,
 *  - Open-Meteo Air Quality API (Copernicus CAMS): jakość powietrza i pyłki,
 *  - Open-Meteo Seasonal API (ECMWF EC46 / SEAS5, średnia ensemblu): trend do ~46 dni.
 * Dane: licencja CC BY 4.0, open-meteo.com.
 */
object WeatherDetailRepo {
    private const val PREFS = "pixelwidget_wxdetail"
    private const val FRESH_MS = 20 * 60 * 1000L

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "PixelWidget/1.0 (Android; open-source widget)")
        c.setRequestProperty("Accept", "application/json")
        try {
            val code = c.responseCode
            if (code !in 200..299) {
                // Open-Meteo zwraca powód błędu w JSON: {"error":true,"reason":"..."}
                val body = try { c.errorStream?.bufferedReader()?.use { it.readText() } } catch (_: Throwable) { null }
                val reason = try { body?.let { JSONObject(it).optString("reason") } } catch (_: Throwable) { null }
                throw IllegalStateException("HTTP $code" + if (!reason.isNullOrBlank()) " ($reason)" else "")
            }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun fresh(ctx: Context): Boolean =
        System.currentTimeMillis() - ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("at", 0L) < FRESH_MS

    /**
     * Pobiera prognozę w kilku mniejszych zapytaniach (duże jedno zapytanie bywa odrzucane): godziny na 3 dni,
     * dni na 16 dni, powietrze, trend. Jeśli pełny zestaw godzin się nie uda, próbuje skromniejszego.
     * Wywoływać poza wątkiem UI. Zwraca komunikat błędu albo null.
     */
    fun fetch(ctx: Context): String? {
        val cfg = Config.load(ctx)
        val ll = "latitude=${cfg.lat}&longitude=${cfg.lon}&timezone=auto"
        val base = "https://api.open-meteo.com/v1/forecast?$ll"
        val hourlyFull = "$base&forecast_days=3" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m,weather_code,is_day,wind_speed_10m,wind_gusts_10m," +
            "wind_direction_10m,pressure_msl,cloud_cover,visibility,uv_index,precipitation" +
            "&hourly=temperature_2m,apparent_temperature,precipitation_probability,precipitation,weather_code,is_day,wind_speed_10m," +
            "wind_gusts_10m,wind_direction_10m,relative_humidity_2m,uv_index,cloud_cover,pressure_msl,visibility,dew_point_2m" +
            "&minutely_15=precipitation"
        val hourlyLite = "$base&forecast_days=3" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,is_day,wind_speed_10m,wind_direction_10m,pressure_msl,cloud_cover" +
            "&hourly=temperature_2m,apparent_temperature,precipitation_probability,precipitation,weather_code,is_day,wind_speed_10m,wind_direction_10m,relative_humidity_2m"
        val dailyUrl = "$base&forecast_days=16" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,apparent_temperature_max,apparent_temperature_min,precipitation_sum," +
            "precipitation_probability_max,precipitation_hours,wind_speed_10m_max,wind_gusts_10m_max,wind_direction_10m_dominant,uv_index_max," +
            "sunrise,sunset,daylight_duration,sunshine_duration"
        val airUrl = "https://air-quality-api.open-meteo.com/v1/air-quality?$ll" +
            "&hourly=european_aqi,pm2_5,pm10,nitrogen_dioxide,ozone,alder_pollen,birch_pollen,grass_pollen,mugwort_pollen,ragweed_pollen&forecast_days=2"
        val trendUrl = "https://seasonal-api.open-meteo.com/v1/seasonal?$ll&daily=temperature_2m_max,temperature_2m_min,precipitation_sum&forecast_days=46"
        val e = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        var err: String? = null
        var ok = false
        try {
            e.putString("fc", get(hourlyFull)); ok = true
        } catch (t1: Throwable) {
            try { e.putString("fc", get(hourlyLite)); ok = true } catch (t2: Throwable) { err = "Prognoza: ${t2.message ?: t1.message}" }
        }
        try { e.putString("daily", get(dailyUrl)) } catch (t: Throwable) { if (err == null) err = "Dni: ${t.message}" }
        try { e.putString("air", get(airUrl)) } catch (_: Throwable) {}
        try { e.putString("trend", get(trendUrl)) } catch (_: Throwable) {}
        if (ok) e.putLong("at", System.currentTimeMillis())
        e.putString("city", cfg.city).putString("lat", cfg.lat.toString()).putString("lon", cfg.lon.toString())
        e.apply()
        return if (ok) null else err
    }

    /** Zapis surowych odpowiedzi (podgląd w testach). */
    fun store(ctx: Context, fc: String, air: String?, trend: String?, city: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("fc", fc).remove("daily").putString("air", air).putString("trend", trend)
            .putString("city", city).putLong("at", System.currentTimeMillis()).apply()
    }

    /** Szczegóły z pamięci; gdy ich brak, skromniejszy zestaw z prognozy, którą ma już widget. */
    fun load(ctx: Context): WxDetail? {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val fc = p.getString("fc", null)
        try {
            if (fc != null) return parse(fc, p.getString("air", null), p.getString("trend", null), p.getString("city", "") ?: "",
                p.getString("lat", "0")!!.toDoubleOrNull() ?: 0.0, p.getString("lon", "0")!!.toDoubleOrNull() ?: 0.0, p.getLong("at", 0L),
                p.getString("daily", null))
        } catch (_: Throwable) {
        }
        val w = WeatherRepo.cachedJson(ctx) ?: return null
        val cfg = Config.load(ctx)
        return try {
            parse(w, null, null, cfg.city, cfg.lat, cfg.lon,
                ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).getLong("weather_time", System.currentTimeMillis()))
        } catch (_: Throwable) {
            null
        }
    }

    private val tsFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
    private val dFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private fun ts(s: String): Long = try { (if (s.length > 10) tsFmt else dFmt).parse(s)!!.time } catch (_: Throwable) { 0L }

    private fun JSONObject.d(name: String, i: Int, def: Double = 0.0): Double {
        val a = optJSONArray(name) ?: return def
        val v = a.optDouble(i, def)
        return if (v.isNaN()) def else v
    }

    private fun JSONObject.n(name: String, i: Int, def: Int = 0): Int = d(name, i, def.toDouble()).roundToInt()

    fun parse(fc: String, air: String?, trend: String?, city: String, lat: Double, lon: Double, at: Long, dailyJson: String? = null): WxDetail {
        val o = JSONObject(fc)
        val cur = o.optJSONObject("current")
        val current = cur?.let {
            WxHour(
                ts(it.optString("time")), it.optDouble("temperature_2m"), it.optDouble("apparent_temperature"), -1, it.optDouble("precipitation", 0.0),
                it.optInt("weather_code"), it.optInt("is_day", 1) == 1, it.optDouble("wind_speed_10m", 0.0), it.optDouble("wind_gusts_10m", 0.0),
                it.optInt("wind_direction_10m"), it.optInt("relative_humidity_2m"), it.optDouble("uv_index", 0.0), it.optInt("cloud_cover"),
                it.optDouble("pressure_msl", 0.0), it.optDouble("visibility", 0.0), it.optDouble("dew_point_2m", 0.0),
            )
        }
        val hours = ArrayList<WxHour>()
        o.optJSONObject("hourly")?.let { h ->
            val t = h.optJSONArray("time") ?: JSONArray()
            for (i in 0 until t.length()) hours.add(
                WxHour(
                    ts(t.getString(i)), h.d("temperature_2m", i), h.d("apparent_temperature", i), h.n("precipitation_probability", i, -1),
                    h.d("precipitation", i), h.n("weather_code", i), h.n("is_day", i, 1) == 1, h.d("wind_speed_10m", i), h.d("wind_gusts_10m", i),
                    h.n("wind_direction_10m", i), h.n("relative_humidity_2m", i), h.d("uv_index", i), h.n("cloud_cover", i),
                    h.d("pressure_msl", i), h.d("visibility", i), h.d("dew_point_2m", i),
                )
            )
        }
        val days = ArrayList<WxDay>()
        (dailyJson?.let { try { JSONObject(it).optJSONObject("daily") } catch (_: Throwable) { null } } ?: o.optJSONObject("daily"))?.let { d ->
            val t = d.optJSONArray("time") ?: JSONArray()
            for (i in 0 until t.length()) days.add(
                WxDay(
                    ts(t.getString(i)), d.n("weather_code", i), d.d("temperature_2m_max", i), d.d("temperature_2m_min", i),
                    d.d("apparent_temperature_max", i), d.d("apparent_temperature_min", i), d.d("precipitation_sum", i),
                    d.n("precipitation_probability_max", i, -1), d.d("precipitation_hours", i), d.d("wind_speed_10m_max", i),
                    d.d("wind_gusts_10m_max", i), d.n("wind_direction_10m_dominant", i), d.d("uv_index_max", i),
                    ts(d.optJSONArray("sunrise")?.optString(i) ?: ""), ts(d.optJSONArray("sunset")?.optString(i) ?: ""),
                    d.d("daylight_duration", i), d.d("sunshine_duration", i),
                )
            )
        }
        val r15 = ArrayList<Pair<Long, Double>>()
        o.optJSONObject("minutely_15")?.let { m ->
            val t = m.optJSONArray("time") ?: JSONArray()
            for (i in 0 until t.length()) r15.add(ts(t.getString(i)) to m.d("precipitation", i))
        }
        val airList = ArrayList<WxAir>()
        if (air != null) try {
            val h = JSONObject(air).getJSONObject("hourly")
            val t = h.getJSONArray("time")
            for (i in 0 until t.length()) {
                val pol = LinkedHashMap<String, Double>()
                for (k in listOf("birch", "alder", "grass", "mugwort", "ragweed")) {
                    val v = h.d("${k}_pollen", i, -1.0)
                    if (v >= 0) pol[k] = v
                }
                airList.add(WxAir(ts(t.getString(i)), h.n("european_aqi", i, -1), h.d("pm2_5", i, -1.0), h.d("pm10", i, -1.0),
                    h.d("nitrogen_dioxide", i, -1.0), h.d("ozone", i, -1.0), pol))
            }
        } catch (_: Throwable) {
        }
        return WxDetail(at, city, lat, lon, current, hours, days, r15, airList, parseTrend(trend))
    }

    /** Trend sezonowy: jeśli API zwraca członków ensemblu (…_member01…), liczymy średnią. */
    private fun parseTrend(trend: String?): List<WxTrend> {
        if (trend == null) return emptyList()
        return try {
            val d = JSONObject(trend).getJSONObject("daily")
            val t = d.getJSONArray("time")
            fun mean(prefix: String, i: Int): Double {
                if (d.has(prefix)) return d.d(prefix, i, Double.NaN)
                var s = 0.0
                var n = 0
                for (k in d.keys()) if (k.startsWith(prefix)) {
                    val v = d.optJSONArray(k)?.optDouble(i, Double.NaN) ?: Double.NaN
                    if (!v.isNaN()) { s += v; n++ }
                }
                return if (n == 0) Double.NaN else s / n
            }
            val out = ArrayList<WxTrend>()
            for (i in 0 until t.length()) {
                val mx = mean("temperature_2m_max", i)
                val mn = mean("temperature_2m_min", i)
                if (mx.isNaN() || mn.isNaN()) continue
                out.add(WxTrend(ts(t.getString(i)), mx, mn, mean("precipitation_sum", i).let { if (it.isNaN()) 0.0 else it }))
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    // ---------- opisy ----------

    fun describeFull(code: Int): String = when (code) {
        0 -> "Bezchmurnie"
        1 -> "Prawie bezchmurnie"
        2 -> "Częściowe zachmurzenie"
        3 -> "Pochmurno"
        45 -> "Mgła"
        48 -> "Mgła osadzająca szadź"
        51 -> "Słaba mżawka"
        53 -> "Mżawka"
        55 -> "Gęsta mżawka"
        56, 57 -> "Marznąca mżawka"
        61 -> "Słaby deszcz"
        63 -> "Deszcz"
        65 -> "Ulewny deszcz"
        66, 67 -> "Marznący deszcz"
        71 -> "Słaby śnieg"
        73 -> "Śnieg"
        75 -> "Intensywny śnieg"
        77 -> "Ziarna śniegu"
        80 -> "Przelotny deszcz"
        81 -> "Przelotne opady deszczu"
        82 -> "Gwałtowne ulewy"
        85, 86 -> "Przelotny śnieg"
        95 -> "Burza"
        96, 99 -> "Burza z gradem"
        else -> WeatherCodes.describe(code)
    }

    fun windDir(deg: Int): String {
        val names = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return names[(((deg % 360) + 360 + 22) % 360) / 45]
    }

    fun windDirPl(deg: Int): String {
        val names = arrayOf("północny", "północno-wschodni", "wschodni", "południowo-wschodni", "południowy", "południowo-zachodni", "zachodni", "północno-zachodni")
        return names[(((deg % 360) + 360 + 22) % 360) / 45]
    }

    fun beaufortLabel(kmh: Double): String = when {
        kmh < 2 -> "cisza"
        kmh < 12 -> "słaby"
        kmh < 29 -> "umiarkowany"
        kmh < 50 -> "dość silny"
        kmh < 75 -> "silny"
        kmh < 103 -> "bardzo silny"
        else -> "huraganowy"
    }

    fun uvLabel(uv: Double): String = when {
        uv < 3 -> "niski"
        uv < 6 -> "umiarkowany"
        uv < 8 -> "wysoki"
        uv < 11 -> "bardzo wysoki"
        else -> "ekstremalny"
    }

    val POLLEN_PL = mapOf("birch" to "Brzoza", "alder" to "Olcha", "grass" to "Trawy", "mugwort" to "Bylica", "ragweed" to "Ambrozja")

    /** Poziom pylenia 0 brak, 1 niski, 2 średni, 3 wysoki (progi przybliżone, ziarna/m³). */
    fun pollenLevel(kind: String, v: Double): Int {
        val (lo, hi) = when (kind) {
            "birch", "alder" -> 10.0 to 100.0
            else -> 5.0 to 50.0
        }
        return when {
            v < 1 -> 0
            v < lo -> 1
            v < hi -> 2
            else -> 3
        }
    }

    /** Faza księżyca 0..1 (0 = nów, 0.5 = pełnia) i oświetlenie. */
    fun moonPhase(ms: Long): Double {
        val days = (ms - 947182440000L) / 86400000.0   // nów 6 I 2000 18:14 UTC
        val p = (days / 29.530588853) % 1.0
        return if (p < 0) p + 1 else p
    }

    fun moonName(p: Double): String = when {
        p < 0.03 || p > 0.97 -> "Nów"
        p < 0.22 -> "Przybywający sierp"
        p < 0.28 -> "Pierwsza kwadra"
        p < 0.47 -> "Przybywający garb"
        p < 0.53 -> "Pełnia"
        p < 0.72 -> "Ubywający garb"
        p < 0.78 -> "Ostatnia kwadra"
        else -> "Ubywający sierp"
    }

    fun moonLight(p: Double): Int = ((1 - cos(2 * Math.PI * p)) / 2 * 100).roundToInt()

    /** Opis słowny dnia, jak w dobrych aplikacjach pogodowych. */
    fun summary(d: WxDetail, dayIndex: Int, now: Long, fahrenheit: Boolean): String {
        val day = d.days.getOrNull(dayIndex) ?: return ""
        fun t(v: Double) = "${(if (fahrenheit) v * 9 / 5 + 32 else v).roundToInt()}°"
        val start = day.t
        val end = start + 24 * 3600_000L
        val hrs = d.hours.filter { it.t in start until end && (dayIndex > 0 || it.t >= now - 3600_000L) }
        val sb = StringBuilder()
        // dziś: opis z godzin, które jeszcze przed nami (najczęstszy stan), a nie z całej doby
        val code = if (dayIndex == 0 && hrs.isNotEmpty()) hrs.groupingBy { WeatherCodes.kind(it.code) }.eachCount().maxByOrNull { it.value }!!.key
            .let { k -> hrs.first { WeatherCodes.kind(it.code) == k }.code } else day.code
        sb.append(if (dayIndex == 0 && hrs.isNotEmpty()) "Do końca dnia: " + describeFull(code).replaceFirstChar { it.lowercase() } else describeFull(code))
            .append(", ").append(t(day.min)).append("…").append(t(day.max)).append(". ")
        // okna opadów
        val wet = hrs.filter { it.precip >= 0.1 || it.pop >= 60 }
        if (wet.isNotEmpty()) {
            val hf = SimpleDateFormat("H:mm", Locale("pl", "PL"))
            val first = wet.first().t
            val last = wet.last().t + 3600_000L
            val kind = if (wet.any { WeatherCodes.kind(it.code) == WeatherCodes.Kind.SNOW }) "Śnieg" else if (wet.any { WeatherCodes.kind(it.code) == WeatherCodes.Kind.STORM }) "Burze" else "Opady"
            val mm = wet.sumOf { it.precip }
            sb.append("$kind ").append(if (last - first >= 20 * 3600_000L) "przez większość dnia" else "od ${hf.format(first)} do ${hf.format(last)}")
            if (mm >= 0.5) sb.append(String.format(Locale("pl", "PL"), " (ok. %.1f mm)", mm))
            sb.append(". ")
        } else sb.append("Bez opadów. ")
        if (day.gustMax >= 50) sb.append("Porywy wiatru do ${day.gustMax.roundToInt()} km/h. ")
        else if (day.windMax >= 25) sb.append("Wietrznie, do ${day.windMax.roundToInt()} km/h. ")
        if (day.uvMax >= 6) sb.append("Wysoki UV (${day.uvMax.roundToInt()}) — krem z filtrem. ")
        if (dayIndex == 0) d.days.getOrNull(1)?.let { tm ->
            val diff = tm.max - day.max
            if (abs(diff) >= 3) sb.append("Jutro ").append(if (diff > 0) "cieplej" else "chłodniej").append(" o ${abs(diff).roundToInt()}°.")
        }
        return sb.toString().trim()
    }

    fun dayLabel(t: Long, now: Long): String {
        val a = Calendar.getInstance().apply { timeInMillis = now }
        val b = Calendar.getInstance().apply { timeInMillis = t }
        val diff = ((b.apply { set(Calendar.HOUR_OF_DAY, 12) }.timeInMillis - a.apply { set(Calendar.HOUR_OF_DAY, 12) }.timeInMillis) / 86400000.0).roundToInt()
        return when (diff) {
            0 -> "Dziś"
            1 -> "Jutro"
            else -> arrayOf("", "ndz", "pon", "wt", "śr", "czw", "pt", "sob")[b.get(Calendar.DAY_OF_WEEK)] + " " + SimpleDateFormat("d.MM", Locale("pl", "PL")).format(t)
        }
    }
}
