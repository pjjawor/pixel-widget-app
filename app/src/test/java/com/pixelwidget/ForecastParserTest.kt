package com.pixelwidget

import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.weather.WeatherRepo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Odpowiedź Open-Meteo → dane widgetów. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class ForecastParserTest {
    private fun json(rainAt: Int?, code: Int = 3): String {
        val hours = (0 until 48).map { "2026-12-${24 + it / 24}T%02d:00".format(it % 24) }
        // kwadranse od 23:00, przez północ
        val quarters = (0 until 24).map { val m = 23 * 60 + it * 15; "2026-12-${24 + m / 1440}T%02d:%02d".format(m / 60 % 24, m % 60) }
        fun arr(l: List<Any>) = l.joinToString(",", "[", "]") { if (it is String) "\"$it\"" else "$it" }
        return """{"current":{"time":"2026-12-24T23:20","temperature_2m":1.5,"apparent_temperature":-2,"weather_code":$code,"is_day":0,"relative_humidity_2m":80,"wind_speed_10m":12},
            "hourly":{"time":${arr(hours)},"temperature_2m":${arr(hours.indices.map { it / 2.0 })},"weather_code":${arr(hours.map { 3 })},"is_day":${arr(hours.indices.map { if (it % 24 in 8..15) 1 else 0 })},"precipitation_probability":${arr(hours.indices.toList())}},
            "minutely_15":{"time":${arr(quarters)},"precipitation":${arr(quarters.indices.map { if (it == rainAt) 0.4 else 0.0 })}},
            "daily":{"time":["2026-12-24","2026-12-27"],"weather_code":[3,61],"temperature_2m_max":[4,6],"temperature_2m_min":[-1,2],"precipitation_probability_max":[10,80],"sunrise":["2026-12-24T07:44","x"],"sunset":["2026-12-24T15:42","x"],"uv_index_max":[0.4,0.5]}}"""
    }

    @Test fun rainAfterMidnightIsSeen() {
        assertEquals(40, WeatherRepo.parse(json(rainAt = 4), 1L).rainInMin)     // 00:00, za 40 minut
        assertEquals(0, WeatherRepo.parse(json(rainAt = 1), 1L).rainInMin)      // kwadrans 23:15 właśnie trwa
        assertEquals(-1, WeatherRepo.parse(json(rainAt = 0), 1L).rainInMin)     // 23:00 już minął
        assertEquals(-1, WeatherRepo.parse(json(rainAt = 20), 1L).rainInMin)    // dalej niż 3 godziny
        assertEquals(0, WeatherRepo.parse(json(rainAt = null, code = 61), 1L).rainInMin)
    }

    @Test fun hoursAndDays() {
        val w = WeatherRepo.parse(json(null), 1L)
        assertEquals(23, w.hourly[0].hour); assertEquals(0, w.hourly[1].hour); assertEquals(13, w.hourly.size); assertEquals(24, w.hourly[1].pop)
        assertEquals(listOf(2, 5, 8), w.slots.map { it.hour }); assertEquals(9, w.rain15.size)
        assertEquals(java.util.Calendar.THURSDAY, w.days[0].dayOfWeek); assertEquals(java.util.Calendar.SUNDAY, w.days[1].dayOfWeek)
        assertEquals(7 * 60 + 44, w.sunriseMin); assertEquals(15 * 60 + 42, w.sunsetMin); assertTrue(!w.isDay)
    }
}
