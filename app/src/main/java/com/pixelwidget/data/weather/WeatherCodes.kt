package com.pixelwidget.data.weather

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
