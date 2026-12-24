package com.pixelwidget.data.weather

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import org.json.JSONObject

/** Czyta odpowiedź Open-Meteo: osobne tabele (kolumny z tablicami) dla „teraz”, godzin, dni i kwadransów. */
internal class ForecastParser(json: JSONObject) {
    /** Tabela Open-Meteo: każda kolumna to tablica, wiersz = wspólny indeks. */
    private class Table(private val o: JSONObject?) {
        val size = o?.optJSONArray("time")?.length() ?: 0
        fun text(column: String, i: Int): String = o?.optJSONArray(column)?.optString(i) ?: ""
        fun num(column: String, i: Int, none: Double = 0.0): Double = o?.optJSONArray(column)?.optDouble(i, none) ?: none
        fun int(column: String, i: Int, none: Int): Int = o?.optJSONArray(column)?.optInt(i, none) ?: none
        fun time(i: Int) = text("time", i)
    }

    private val now = json.getJSONObject("current")
    private val time: LocalDateTime = LocalDateTime.parse(now.getString("time"))
    private val hours = Table(json.getJSONObject("hourly"))
    private val days = Table(json.optJSONObject("daily"))
    private val quarters = Table(json.optJSONObject("minutely_15"))

    /** Wiersz bieżącej godziny. */
    private val current = (0 until hours.size).firstOrNull { hours.time(it).take(13) == now.getString("time").take(13) } ?: 0

    fun weather(fetchedAt: Long): Weather {
        val rain = rainAhead()
        val code = now.optInt("weather_code", 0)
        return Weather(
            tempC = now.optDouble("temperature_2m", 0.0),
            feelsC = now.optDouble("apparent_temperature", 0.0),
            code = code,
            isDay = now.optInt("is_day", 1) == 1,
            humidity = now.optInt("relative_humidity_2m", 0),
            windKmh = now.optDouble("wind_speed_10m", 0.0),
            sunriseMin = minuteOfDay(days.text("sunrise", 0)),
            sunsetMin = minuteOfDay(days.text("sunset", 0)),
            tMaxC = days.num("temperature_2m_max", 0),
            tMinC = days.num("temperature_2m_min", 0),
            slots = listOf(3, 6, 9).map { current + it }.filter { it < hours.size }.map { hour(it) },
            fetchedAt = fetchedAt,
            hourly = (current until minOf(hours.size, current + 13)).map { hour(it) },
            days = (0 until days.size).map { day(it) },
            rainInMin = when {
                WeatherCodes.kind(code) in setOf(WeatherCodes.Kind.RAIN, WeatherCodes.Kind.STORM, WeatherCodes.Kind.SNOW) -> 0
                else -> rain.firstOrNull { (wait, mm) -> wait <= 180 && mm >= 0.1 }?.first?.coerceAtLeast(0) ?: -1
            },
            rain15 = rain.take(9).map { it.second },
            uvMax = days.num("uv_index_max", 0, -1.0),
        )
    }

    private fun hour(i: Int) = Slot(
        hour = hours.time(i).substring(11, 13).toInt(), tempC = hours.num("temperature_2m", i), code = hours.int("weather_code", i, 0),
        isDay = hours.int("is_day", i, 1) == 1, pop = hours.int("precipitation_probability", i, -1),
    )

    private fun day(i: Int) = Day(
        weekday(days.time(i)), days.int("weather_code", i, 3), days.num("temperature_2m_max", i), days.num("temperature_2m_min", i),
        days.int("precipitation_probability_max", i, -1),
    )

    /** Opady co kwadrans od teraz: za ile minut (ujemne = trwający kwadrans) i ile mm. */
    private fun rainAhead(): List<Pair<Int, Double>> = (0 until quarters.size)
        .map { Duration.between(time, LocalDateTime.parse(quarters.time(it))).toMinutes().toInt() to quarters.num("precipitation", it) }
        .filter { (wait, _) -> wait > -15 }

    /** Dzień tygodnia jak w [java.util.Calendar]: 1 = niedziela … 7 = sobota. */
    private fun weekday(date: String): Int = try { LocalDate.parse(date).dayOfWeek.let { if (it == DayOfWeek.SUNDAY) 1 else it.value + 1 } } catch (_: Throwable) { 1 }

    private fun minuteOfDay(iso: String): Int = try { LocalDateTime.parse(iso).let { it.hour * 60 + it.minute } } catch (_: Throwable) { -1 }
}
