package com.pixelwidget.core

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Zapis liczb, czasu i odległości — jeden dla całej aplikacji. */
object Format {
    val PL: Locale = Locale("pl", "PL")

    /** Czy obie chwile są tego samego dnia kalendarzowego. */
    fun sameDay(a: Long, b: Long): Boolean {
        fun day(ms: Long) = Calendar.getInstance().run { timeInMillis = ms; get(Calendar.YEAR) * 1000 + get(Calendar.DAY_OF_YEAR) }
        return day(a) == day(b)
    }

    /** Odległość: „350 m”, „1,2 km”. */
    fun km(m: Double) = if (m < 1000) "${(m / 10).roundToInt() * 10} m" else String.format(PL, "%.1f km", m / 1000)

    /** Godzina „14:05”. */
    fun hm(ms: Long): String = SimpleDateFormat("HH:mm", PL).format(Date(ms))

    /** Godzina według ustawienia 24 h / 12 h. */
    fun clock(ms: Long, use24h: Boolean): String = SimpleDateFormat(if (use24h) "HH:mm" else "h:mm a", PL).format(Date(ms))

    /** Minuta doby jako godzina: 425 → „7:05”. */
    fun hm(minuteOfDay: Int): String = "%d:%02d".format(minuteOfDay / 60, minuteOfDay % 60)

    /** Minuta doby według ustawienia 24 h / 12 h (bez „am/pm”). */
    fun clock(minuteOfDay: Int, use24h: Boolean): String {
        val h = minuteOfDay / 60
        return hm(minuteOfDay % 60 + 60 * if (use24h) h else if (h % 12 == 0) 12 else h % 12)
    }

    /** Rozmiar pliku: „812 KB”, „3,4 MB”, „1,25 GB”. */
    fun bytes(b: Long): String = when {
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> "${b / 1024} KB"
        b < 1024L * 1024 * 1024 -> String.format(PL, "%.1f MB", b / 1048576.0)
        else -> String.format(PL, "%.2f GB", b / 1073741824.0)
    }

    /** Czas trwania nagrania: „3:07”, „1:02:33”. */
    fun duration(ms: Long): String { val t = ms / 1000; return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60) }

    /** Ile minut/godzin: „45 min”, „2 h 10 min”. */
    fun minutes(min: Int): String = when { min < 60 -> "$min min"; min % 60 == 0 -> "${min / 60} h"; else -> "${min / 60} h ${min % 60} min" }

    /** Temperatura w wybranej skali, bez litery: „7°”. */
    fun temp(celsius: Double, fahrenheit: Boolean): String = "${(if (fahrenheit) celsius * 9 / 5 + 32 else celsius).roundToInt()}°"
}
