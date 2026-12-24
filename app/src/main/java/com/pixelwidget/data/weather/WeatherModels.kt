package com.pixelwidget.data.weather

class Slot(val hour: Int, val tempC: Double, val code: Int, val isDay: Boolean, val pop: Int = -1)

class Day(val dayOfWeek: Int, val code: Int, val maxC: Double, val minC: Double, val pop: Int)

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
