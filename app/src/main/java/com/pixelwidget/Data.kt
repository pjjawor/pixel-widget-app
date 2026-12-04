package com.pixelwidget

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.Manifest
import android.app.AlarmManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.max

class Slot(val hour: Int, val tempC: Double, val code: Int, val isDay: Boolean, val pop: Int = -1)

class Day(val dayOfWeek: Int, val code: Int, val maxC: Double, val minC: Double, val pop: Int)

class Ev(
    val title: String, val begin: Long, val allDay: Boolean,
    val end: Long = begin + 3600_000L, val color: Int = 0, val id: Long = 0L, val location: String = "", val calId: Long = 0L,
)

class MediaInfo(val title: String, val artist: String, val playing: Boolean, val pkg: String, val art: android.graphics.Bitmap?)

class Weather(
    val tempC: Double,
    val feelsC: Double,
    val code: Int,
    val isDay: Boolean,
    val humidity: Int,
    val windKmh: Double,
    val sunriseMin: Int,   // minuty od północy, -1 = brak
    val sunsetMin: Int,
    val tMaxC: Double,
    val tMinC: Double,
    val slots: List<Slot>,
    val fetchedAt: Long,
    val hourly: List<Slot> = emptyList(),
    val days: List<Day> = emptyList(),
    /** minuty do początku opadów w ciągu 3 h; 0 = pada teraz; -1 = sucho */
    val rainInMin: Int = -1,
    val uvMax: Double = -1.0,
    var aqi: Int = -1,
    var pm25: Double = -1.0,
    /** opady (mm) co 15 minut od bieżącego kwadransa, ~2 h */
    val rain15: List<Double> = emptyList(),
)

class Snapshot(
    val nowMs: Long,
    val battery: Int,            // -1 = nieznana
    val charging: Boolean,
    val alarmAt: Long,           // 0 = brak
    val eventTitle: String?,
    val eventAt: Long,
    val weather: Weather?,
    val events: List<Ev> = emptyList(),
    val media: MediaInfo? = null,
    val steps: Int = -1,
    val screenMin: Int = -1,
    val notifCount: Int = -1,
    val torchOn: Boolean = false,
    val calendarAllowed: Boolean = true,
    val mediaAllowed: Boolean = false,
    val mediaDeclared: Boolean = false,
    /** połączone akcesoria Bluetooth (słuchawki, zegarek…) z poziomem baterii, jeśli znany */
    val bt: List<BtBattery.Dev> = emptyList(),
)

/** Opisy pogody po polsku dla kodów WMO z Open-Meteo. */
object WeatherCodes {
    fun describe(code: Int): String = when (code) {
        0 -> "Bezchmurnie"
        1 -> "Prawie czyste niebo"
        2 -> "Częściowe zachm."
        3 -> "Pochmurno"
        45, 48 -> "Mgła"
        51, 53, 55 -> "Mżawka"
        56, 57 -> "Marznąca mżawka"
        61, 63 -> "Deszcz"
        65 -> "Ulewa"
        66, 67 -> "Marznący deszcz"
        71, 73, 75 -> "Śnieg"
        77 -> "Ziarna śniegu"
        80, 81, 82 -> "Przelotny deszcz"
        85, 86 -> "Przelotny śnieg"
        95 -> "Burza"
        96, 99 -> "Burza z gradem"
        else -> "—"
    }

    /** Krótkie nazwy do wąskich miejsc na widgecie. */
    fun short(code: Int): String = when (code) {
        0 -> "Słońce"
        1 -> "Pogodnie"
        2 -> "Chmurki"
        3 -> "Pochmurno"
        45, 48 -> "Mgła"
        51, 53, 55, 56, 57 -> "Mżawka"
        61, 63, 80, 81 -> "Deszcz"
        65, 82 -> "Ulewa"
        66, 67 -> "Marznie"
        71, 73, 75, 77, 85, 86 -> "Śnieg"
        else -> "Burza"
    }

    /** Najkrótsze nazwy (ostateczność, gdy nawet krótka nazwa się nie mieści). */
    fun tiny(code: Int): String = when (code) {
        0 -> "Słońce"
        1 -> "Pogoda"
        2 -> "Chmurki"
        3 -> "Chmury"
        45, 48 -> "Mgła"
        51, 53, 55 -> "Mżawka"
        56, 57, 66, 67 -> "Ślisko"
        61, 63, 80, 81 -> "Deszcz"
        65, 82 -> "Ulewa"
        71, 73, 75, 77, 85, 86 -> "Śnieg"
        else -> "Burza"
    }

    enum class Kind { CLEAR, PARTLY, CLOUD, FOG, RAIN, SNOW, STORM }

    fun kind(code: Int): Kind = when (code) {
        0, 1 -> Kind.CLEAR
        2 -> Kind.PARTLY
        3 -> Kind.CLOUD
        45, 48 -> Kind.FOG
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> Kind.RAIN
        71, 73, 75, 77, 85, 86 -> Kind.SNOW
        95, 96, 99 -> Kind.STORM
        else -> Kind.CLOUD
    }
}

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
            val body = try { httpGet(url, 30_000) } catch (e: Throwable) { Thread.sleep(2000); httpGet(url, 30_000) }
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
            val body = try { httpGet(url) } catch (e: Throwable) {
                Thread.sleep(1500)
                try { httpGet(url) } catch (e2: Throwable) { Thread.sleep(5000); httpGet(url) }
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

    private fun minutesOf(iso: String?): Int {
        // "2026-11-18T07:05"
        if (iso == null || iso.length < 16) return -1
        val h = iso.substring(11, 13).toIntOrNull() ?: return -1
        val m = iso.substring(14, 16).toIntOrNull() ?: return -1
        return h * 60 + m
    }

    fun parse(json: String, fetchedAt: Long): Weather {
        val o = JSONObject(json)
        val cur = o.getJSONObject("current")
        val curTime = cur.optString("time", "")
        val hourly = o.getJSONObject("hourly")
        val times = hourly.getJSONArray("time")
        val temps = hourly.getJSONArray("temperature_2m")
        val codes = hourly.getJSONArray("weather_code")
        val days = hourly.getJSONArray("is_day")

        // indeks bieżącej godziny
        var idx = 0
        val prefix = if (curTime.length >= 13) curTime.substring(0, 13) else ""
        for (i in 0 until times.length()) {
            if (prefix.isNotEmpty() && times.getString(i).startsWith(prefix)) { idx = i; break }
        }
        val slots = ArrayList<Slot>()
        for (step in intArrayOf(3, 6, 9)) {
            val i = idx + step
            if (i < times.length()) {
                slots.add(
                    Slot(
                        hour = times.getString(i).substring(11, 13).toInt(),
                        tempC = temps.optDouble(i, 0.0),
                        code = codes.optInt(i, 0),
                        isDay = days.optInt(i, 1) == 1,
                    )
                )
            }
        }
        val pops = hourly.optJSONArray("precipitation_probability")
        val hourlyList = ArrayList<Slot>()
        for (i in idx until minOf(times.length(), idx + 13)) {
            hourlyList.add(
                Slot(
                    hour = times.getString(i).substring(11, 13).toInt(),
                    tempC = temps.optDouble(i, 0.0),
                    code = codes.optInt(i, 0),
                    isDay = days.optInt(i, 1) == 1,
                    pop = pops?.optInt(i, -1) ?: -1,
                )
            )
        }
        val daily = o.optJSONObject("daily")
        val dayList = ArrayList<Day>()
        if (daily != null) {
            val dt = daily.optJSONArray("time")
            val dc = daily.optJSONArray("weather_code")
            val dmax = daily.optJSONArray("temperature_2m_max")
            val dmin = daily.optJSONArray("temperature_2m_min")
            val dpop = daily.optJSONArray("precipitation_probability_max")
            if (dt != null) for (i in 0 until dt.length()) {
                val cal = java.util.Calendar.getInstance()
                try {
                    cal.time = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(dt.getString(i))!!
                } catch (_: Throwable) {
                }
                dayList.add(Day(cal.get(java.util.Calendar.DAY_OF_WEEK), dc?.optInt(i, 3) ?: 3, dmax?.optDouble(i, 0.0) ?: 0.0, dmin?.optDouble(i, 0.0) ?: 0.0, dpop?.optInt(i, -1) ?: -1))
            }
        }
        // opady w najbliższych 3 godzinach (co 15 minut)
        var rainIn = -1
        val curKind = WeatherCodes.kind(cur.optInt("weather_code", 0))
        if (curKind == WeatherCodes.Kind.RAIN || curKind == WeatherCodes.Kind.STORM || curKind == WeatherCodes.Kind.SNOW) rainIn = 0
        val m15 = o.optJSONObject("minutely_15")
        val r15 = ArrayList<Double>()
        if (m15 != null) {
            val mt = m15.optJSONArray("time")
            val mp = m15.optJSONArray("precipitation")
            if (mt != null && mp != null) {
                val curMin = minutesOf(curTime)
                val curDay = if (curTime.length >= 10) curTime.substring(0, 10) else ""
                for (i in 0 until mt.length()) {
                    val ts = mt.getString(i)
                    if (ts < curTime.substring(0, minOf(curTime.length, 10)) || (ts.startsWith(curDay) && minutesOf(ts) + 15 <= curMin)) continue
                    r15.add(mp.optDouble(i, 0.0))
                    if (r15.size >= 9) break
                }
            }
        }
        if (rainIn < 0 && m15 != null) {
            val mt = m15.optJSONArray("time")
            val mp = m15.optJSONArray("precipitation")
            if (mt != null && mp != null) {
                val curMin = minutesOf(curTime)
                val curDay = if (curTime.length >= 10) curTime.substring(0, 10) else ""
                for (i in 0 until mt.length()) {
                    val ts = mt.getString(i)
                    if (!ts.startsWith(curDay)) continue
                    val mm = minutesOf(ts)
                    if (mm + 15 <= curMin) continue
                    if (mm - curMin > 180) break
                    if (mp.optDouble(i, 0.0) >= 0.1) { rainIn = max(0, mm - curMin); break }
                }
            }
        }
        return Weather(
            tempC = cur.optDouble("temperature_2m", 0.0),
            feelsC = cur.optDouble("apparent_temperature", 0.0),
            code = cur.optInt("weather_code", 0),
            isDay = cur.optInt("is_day", 1) == 1,
            humidity = cur.optInt("relative_humidity_2m", 0),
            windKmh = cur.optDouble("wind_speed_10m", 0.0),
            sunriseMin = minutesOf(daily?.optJSONArray("sunrise")?.optString(0)),
            sunsetMin = minutesOf(daily?.optJSONArray("sunset")?.optString(0)),
            tMaxC = daily?.optJSONArray("temperature_2m_max")?.optDouble(0, 0.0) ?: 0.0,
            tMinC = daily?.optJSONArray("temperature_2m_min")?.optDouble(0, 0.0) ?: 0.0,
            slots = slots,
            fetchedAt = fetchedAt,
            hourly = hourlyList,
            days = dayList,
            rainInMin = rainIn,
            rain15 = r15,
            uvMax = daily?.optJSONArray("uv_index_max")?.optDouble(0, -1.0) ?: -1.0,
        )
    }

    class Place(val label: String, val name: String, val lat: Double, val lon: Double)

    /** Wyszukiwanie miejscowości (geokodowanie Open-Meteo). */
    fun search(query: String): List<Place> {
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=" +
            URLEncoder.encode(query, "UTF-8") + "&count=8&language=pl&format=json"
        val o = JSONObject(httpGet(url))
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

    private fun httpGet(url: String, timeoutMs: Int = 15000): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", "PixelWidget/1.0 (Android; open-source widget)")
            c.requestMethod = "GET"
            if (c.responseCode != 200) throw RuntimeException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

object DataSource {
    private var evCacheAt = 0L
    private var evTitle: String? = null
    private var evTime = 0L
    private var evList: List<Ev> = emptyList()

    fun snapshot(ctx: Context): Snapshot {
        val now = System.currentTimeMillis()

        // bateria (sticky broadcast, bez rejestracji odbiornika)
        var level = -1
        var charging = false
        try {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (l >= 0 && s > 0) level = (l * 100) / s
                val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (_: Throwable) {
        }

        // następny budzik — tylko z aplikacji zegara/budzika (system podaje też „alarmy” kalendarza,
        // aplikacji synchronizujących dane itp., stąd dziwne godziny na widgecie)
        val alarmAt = NextAlarm.get(ctx)

        // wydarzenia z kalendarza na 7 dni (cache 5 min)
        val calOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        if (now - evCacheAt > 5 * 60 * 1000L) {
            evCacheAt = now
            evTitle = null
            evTime = 0L
            val list = Calendars.query(ctx, now - 12L * 3600 * 1000, now + 14L * 24 * 3600 * 1000, 40)
            for (e in list) if (!e.allDay && e.begin < now + 24L * 3600 * 1000 && e.end > now) { evTitle = e.title; evTime = e.begin; break }
            evList = list
        }

        val extras = Extras.read(ctx)
        val media = MediaListener.current(ctx) ?: Music.current(ctx)
        return Snapshot(
            nowMs = now,
            battery = level,
            charging = charging,
            alarmAt = alarmAt,
            eventTitle = evTitle,
            eventAt = evTime,
            weather = WeatherRepo.cached(ctx),
            events = evList,
            media = media,
            steps = extras.steps,
            screenMin = Extras.screenMinutes(ctx),
            notifCount = MediaListener.notifCount,
            torchOn = Extras.torchOn,
            calendarAllowed = calOk,
            mediaAllowed = MediaListener.allowed(ctx),
            mediaDeclared = MediaListener.declared(ctx),
            bt = BtBattery.devices(ctx),
        )
    }

    fun resetEventCache() { evCacheAt = 0L }
}
