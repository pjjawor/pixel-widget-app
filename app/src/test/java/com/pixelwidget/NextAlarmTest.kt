package com.pixelwidget

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Budzik Xiaomi: system podaje godzinę wcześniej, prawdziwa jest w „next_alarm_formatted”. */
class NextAlarmTest {
    private fun at(h: Int, m: Int): Long {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        return Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 2, h, m, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    }

    @Test
    fun parsesFormattedText() {
        assertEquals(5 * 60 + 30, NextAlarm.parseMinutes("śr. 05:30"))
        assertEquals(17 * 60 + 5, NextAlarm.parseMinutes("Wed 5:05 PM"))
        assertEquals(30, NextAlarm.parseMinutes("Thu 12:30 AM"))
        assertEquals(null, NextAlarm.parseMinutes(""))
    }

    @Test
    fun correctsXiaomiOneHourEarly() {
        assertEquals(at(5, 30), NextAlarm.correct(at(4, 30), "śr. 05:30"))
        // zgodne: bez zmian
        assertEquals(at(5, 30), NextAlarm.correct(at(5, 30), "śr. 05:30"))
        // nieaktualny tekst (godzina wcześniej niż system): nie ruszamy
        assertEquals(at(7, 0), NextAlarm.correct(at(7, 0), "śr. 05:30"))
        // brak tekstu
        assertEquals(at(6, 0), NextAlarm.correct(at(6, 0), null))
        // przez północ
        assertEquals(at(0, 15), NextAlarm.correct(at(0, 15) - 3_600_000L, "śr. 00:15"))
    }
}
