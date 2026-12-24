package com.pixelwidget.data.weather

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
