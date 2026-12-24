package com.pixelwidget.domain

import com.pixelwidget.core.Format
import com.pixelwidget.data.weather.Slot
import com.pixelwidget.data.weather.Weather
import com.pixelwidget.data.weather.WeatherCodes
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Krótkie, lokalne ciekawostki pogodowe liczone z prognozy (bez internetu i bez AI):
 * „Dziś najcieplej ok. 14:00: 9°”, „Najcieplej w tym tygodniu: sobota, 11°”, „Deszcz od ok. 13:00 — weź parasol”…
 * Pilne (opady, burza, przymrozek, wiatr) są na początku listy.
 */
object WeatherFacts {

    class Fact(val icon: String, val text: String, val urgent: Boolean = false)

    private val DAYS = arrayOf("", "niedziela", "poniedziałek", "wtorek", "środa", "czwartek", "piątek", "sobota")
    private val DAYS_ON = arrayOf("", "niedzielę", "poniedziałek", "wtorek", "środę", "czwartek", "piątek", "sobotę")

    private fun hh(h: Int) = "%d:00".format(h)

    fun build(w: Weather?, fahrenheit: Boolean = false, now: Long = System.currentTimeMillis()): List<Fact> {
        if (w == null) return emptyList()
        val urgent = ArrayList<Fact>()
        val out = ArrayList<Fact>()
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hourNow = cal.get(Calendar.HOUR_OF_DAY)

        // godziny do końca dzisiejszego dnia (prognoza godzinowa zaczyna się od teraz; doba kończy się, gdy godzina „zawija”)
        val src = if (w.hourly.isNotEmpty()) w.hourly else w.slots
        val today = ArrayList<Slot>()
        var prev = -1
        for (s in src) { if (s.hour < prev) break; today += s; prev = s.hour }
        val next12 = src.take(12)

        // 1. opady w najbliższych godzinach
        val k0 = WeatherCodes.kind(w.code)
        val wet = setOf(WeatherCodes.Kind.RAIN, WeatherCodes.Kind.SNOW, WeatherCodes.Kind.STORM)
        if (k0 in wet) {
            val stop = next12.indexOfFirst { WeatherCodes.kind(it.code) !in wet && (it.pop in 0..30) }
            urgent += Fact(if (k0 == WeatherCodes.Kind.SNOW) "❄" else "☂",
                (if (k0 == WeatherCodes.Kind.SNOW) "Pada śnieg" else "Pada") + if (stop > 0) " — przestanie ok. ${hh(next12[stop].hour)}" else " — jeszcze przez kilka godzin")
        } else if (w.rainInMin in 1..180) {
            urgent += Fact("☂", "Deszcz za ok. ${w.rainInMin} min — weź parasol")
        } else {
            next12.firstOrNull { WeatherCodes.kind(it.code) in wet || it.pop >= 60 }?.let {
                val snow = WeatherCodes.kind(it.code) == WeatherCodes.Kind.SNOW
                urgent += Fact(if (snow) "❄" else "☂", (if (snow) "Śnieg" else "Deszcz") + " od ok. ${hh(it.hour)}" + if (snow) "" else " — weź parasol")
            }
        }
        next12.firstOrNull { WeatherCodes.kind(it.code) == WeatherCodes.Kind.STORM }?.let {
            if (k0 != WeatherCodes.Kind.STORM) urgent += Fact("⚡", "Możliwa burza ok. ${hh(it.hour)}")
        }
        if (w.windKmh >= 40) urgent += Fact("≋", "Silny wiatr: ${w.windKmh.roundToInt()} km/h")

        // 2. dzisiejsze maksimum i godzina
        if (today.size >= 3) {
            val mx = today.maxBy { it.tempC }
            val mn = today.minBy { it.tempC }
            if (mx.hour > hourNow && mx.tempC - w.tempC >= 1.5) out += Fact("↑", "Dziś najcieplej ok. ${hh(mx.hour)}: ${Format.temp(mx.tempC, fahrenheit)}")
            else if (mn.hour > hourNow && w.tempC - mn.tempC >= 2.0) out += Fact("↓", "Ochłodzi się do ${Format.temp(mn.tempC, fahrenheit)} ok. ${hh(mn.hour)}")
        }
        if (out.isEmpty() && w.tMaxC > -90) out += Fact("◐", "Dziś ${Format.temp(w.tMinC, fahrenheit)} … ${Format.temp(w.tMaxC, fahrenheit)}")

        // 3. tydzień: najcieplejszy dzień, przymrozek, jutro vs dziś
        val days = w.days.take(7)
        if (days.size >= 4) {
            val warm = days.withIndex().maxBy { it.value.maxC }
            out += Fact("☀", if (warm.index == 0) "Dziś najcieplejszy dzień tygodnia: ${Format.temp(warm.value.maxC, fahrenheit)}"
                else "Najcieplej w tym tygodniu: ${if (warm.index == 1) "jutro" else DAYS[warm.value.dayOfWeek]}, ${Format.temp(warm.value.maxC, fahrenheit)}")
            val cold = days.withIndex().minBy { it.value.minC }
            if (cold.value.minC < 0 && cold.index > 0) {
                urgent += Fact("❄", "Przymrozek ${if (cold.index == 1) "jutro" else "w " + DAYS_ON[cold.value.dayOfWeek]}: do ${Format.temp(cold.value.minC, fahrenheit)}")
            } else if (cold.index > 0) out += Fact("☾", "Najzimniej: ${if (cold.index == 1) "jutro" else DAYS[cold.value.dayOfWeek]}, ${Format.temp(cold.value.minC, fahrenheit)}")
        }
        if (days.size >= 2) {
            val d = days[1].maxC - days[0].maxC
            if (abs(d) >= 3) out += Fact(if (d > 0) "↗" else "↘", "Jutro ${if (d > 0) "cieplej" else "chłodniej"} o ${abs(d).roundToInt()}°")
            val dry = days.drop(1).takeWhile { it.pop in 0..25 }.size
            if (dry >= 3) out += Fact("☀", "Najbliższe $dry dni bez deszczu")
            else if (days.drop(1).take(3).count { it.pop >= 60 } >= 2) out += Fact("☂", "Deszczowe dni przed nami — ${days.drop(1).take(3).count { it.pop >= 60 }} z 3")
        }

        // 4. słońce, UV, powietrze
        if (w.sunriseMin >= 0 && w.sunsetMin > w.sunriseMin) {
            val len = w.sunsetMin - w.sunriseMin
            out += Fact("☼", "Wschód %d:%02d, zachód %d:%02d · dzień %d h %d min".format(
                w.sunriseMin / 60, w.sunriseMin % 60, w.sunsetMin / 60, w.sunsetMin % 60, len / 60, len % 60))
        }
        if (w.uvMax >= 6) out += Fact("☀", "UV wysokie (${w.uvMax.roundToInt()}) — krem z filtrem")
        if (w.aqi >= 60) urgent += Fact("☁", "Powietrze ${if (w.aqi >= 100) "złe" else "średnie"} (AQI ${w.aqi})")
        if (abs(w.feelsC - w.tempC) >= 3) out += Fact("✋", "Odczuwalnie ${Format.temp(w.feelsC, fahrenheit)} — ${if (w.feelsC < w.tempC) "wiatr wychładza" else "parno"}")

        return urgent.map { Fact(it.icon, it.text, true) } + out
    }

    /** Ciekawostka na „teraz”: zmienia się co [periodMs], pilne częściej. */
    fun current(facts: List<Fact>, now: Long = System.currentTimeMillis(), periodMs: Long = 60_000L): Fact? {
        if (facts.isEmpty()) return null
        return facts[((now / periodMs) % facts.size).toInt()]
    }
}
