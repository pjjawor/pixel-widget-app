package com.pixelwidget.data.calendar

import java.util.Calendar

/** Polskie święta i dni szczególne (liczone lokalnie, bez internetu). */
object Holidays {
    class Hol(val y: Int, val doy: Int, val name: String, val free: Boolean)

    private fun easter(y: Int): Calendar {
        val a = y % 19; val b = y / 100; val c = y % 100; val d = b / 4; val e = b % 4
        val f = (b + 8) / 25; val g = (b - f + 1) / 3; val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4; val l = (32 + 2 * e + 2 * i - h - k) % 7; val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31; val day = ((h + l - 7 * m + 114) % 31) + 1
        return Calendar.getInstance().apply { clear(); set(y, month - 1, day, 12, 0) }
    }

    fun forYear(y: Int): List<Hol> {
        val out = ArrayList<Hol>()
        fun fixed(m: Int, d: Int, n: String, free: Boolean) {
            val c = Calendar.getInstance().apply { clear(); set(y, m - 1, d, 12, 0) }
            out += Hol(y, c.get(Calendar.DAY_OF_YEAR), n, free)
        }
        fun fromEaster(off: Int, n: String, free: Boolean) {
            val c = easter(y).apply { add(Calendar.DAY_OF_YEAR, off) }
            out += Hol(y, c.get(Calendar.DAY_OF_YEAR), n, free)
        }
        fixed(1, 1, "Nowy Rok", true); fixed(1, 6, "Trzech Króli", true)
        fromEaster(-52, "Tłusty Czwartek", false)
        fixed(2, 14, "Walentynki", false); fixed(3, 8, "Dzień Kobiet", false); fixed(4, 1, "Prima aprilis", false)
        fromEaster(0, "Wielkanoc", true); fromEaster(1, "Lany Poniedziałek", true)
        fixed(5, 1, "Święto Pracy", true); fixed(5, 3, "Święto Konstytucji 3 Maja", true)
        fromEaster(49, "Zielone Świątki", true); fromEaster(60, "Boże Ciało", true)
        fixed(5, 26, "Dzień Matki", false); fixed(6, 1, "Dzień Dziecka", false); fixed(6, 23, "Dzień Ojca", false)
        fixed(8, 15, "Wniebowzięcie NMP", true); fixed(9, 30, "Dzień Chłopaka", false)
        fixed(10, 31, "Halloween", false); fixed(11, 1, "Wszystkich Świętych", true); fixed(11, 11, "Święto Niepodległości", true)
        fixed(11, 29, "Andrzejki", false); fixed(12, 6, "Mikołajki", false)
        if (y >= 2025) fixed(12, 24, "Wigilia", true) else fixed(12, 24, "Wigilia", false)
        fixed(12, 25, "Boże Narodzenie", true); fixed(12, 26, "drugi dzień świąt", true); fixed(12, 31, "Sylwester", false)
        return out.sortedBy { it.doy }
    }

    /** (dni do święta, święto) dla najbliższych świąt w ciągu [days] dni, łącznie z dzisiejszym. */
    fun upcoming(now: Long, days: Int): List<Pair<Int, Hol>> {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val y = c.get(Calendar.YEAR)
        val doy = c.get(Calendar.DAY_OF_YEAR)
        val len = c.getActualMaximum(Calendar.DAY_OF_YEAR)
        val out = ArrayList<Pair<Int, Hol>>()
        for (h in forYear(y)) if (h.doy - doy in 0..days) out += (h.doy - doy) to h
        for (h in forYear(y + 1)) if (h.doy + len - doy in 0..days) out += (h.doy + len - doy) to h
        return out
    }
}
