package com.pixelwidget

import com.pixelwidget.data.calendar.NextAlarm
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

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

    /** Pełna noc z budzikiem 8:00: zgłoszenia 7:00 → 7:45 → 8:00 zawsze dają 8:00. */
    @Test
    fun xiaomiCheckpointChain() {
        var prev: NextAlarm.XmState? = null
        fun step(rep: Long, now: Long): Long {
            val r = NextAlarm.xiaomiResolve(rep, now, prev, null, emptyList()); prev = NextAlarm.XmState(rep, r); return r
        }
        assertEquals(at(8, 0), step(at(7, 0), at(0, 30) - 0))          // wieczorem/w nocy: punkt −60
        assertEquals(at(8, 0), step(at(7, 0), at(5, 0)))                // to samo zgłoszenie później
        assertEquals(at(8, 0), step(at(7, 45), at(7, 0)))               // 7:00 minęło → punkt −15 (stary błąd: 7:45)
        assertEquals(at(8, 0), step(at(8, 0), at(7, 45)))               // ostatni kwadrans: prawdziwa godzina
        // wariant bez punktu −15 (starsze MIUI): 7:00 → od razu 8:00
        prev = null
        assertEquals(at(8, 0), step(at(7, 0), at(1, 0)))
        assertEquals(at(8, 0), step(at(8, 0), at(7, 0)))
    }

    @Test
    fun xiaomiFreshAlarms() {
        // zmiana budzika wieczorem z 8:00 na 8:30 (nowe zgłoszenie 7:30, daleko) → 8:30
        val prev = NextAlarm.XmState(at(7, 0), at(8, 0))
        assertEquals(at(8, 30), NextAlarm.xiaomiResolve(at(7, 30), at(1, 0), prev, null, emptyList()))
        // drzemka/krótki budzik za 10 minut → prawdziwa godzina
        assertEquals(at(1, 10), NextAlarm.xiaomiResolve(at(1, 10), at(1, 0), null, null, emptyList()))
        // budzik za 40 minut (zgłoszenie −15 za 25 min) → +15
        assertEquals(at(1, 40), NextAlarm.xiaomiResolve(at(1, 25), at(1, 0), null, null, emptyList()))
        // start telefonu o 7:10 przy budziku 8:00: zgłoszenie 7:45 → 8:00
        assertEquals(at(8, 0), NextAlarm.xiaomiResolve(at(7, 45), at(7, 10), null, null, emptyList()))
        // niejednoznaczne: tekst zegara wskazuje prawdziwą godzinę
        assertEquals(at(8, 25), NextAlarm.xiaomiResolve(at(7, 25), at(7, 0), null, 8 * 60 + 25, emptyList()))
        // niejednoznaczne: znana, typowa godzina budzika
        assertEquals(at(7, 30), NextAlarm.xiaomiResolve(at(7, 15), at(7, 1), null, null, listOf(7 * 60 + 30)))
        // tekst równy zgłoszeniu nic nie rozstrzyga (zegar mógł wpisać punkt kontrolny)
        assertEquals(at(8, 0), NextAlarm.xiaomiResolve(at(7, 45), at(7, 10), null, 7 * 60 + 45, emptyList()))
        // HyperOS zgłasza −15 min już w nocy (budzik 6:57, zgłoszenie 6:42 o 1:25): znana godzina rozstrzyga
        assertEquals(at(6, 57), NextAlarm.xiaomiResolve(at(6, 42), at(1, 25), null, null, listOf(6 * 60 + 57)))
        // … tekst zegara też
        assertEquals(at(6, 57), NextAlarm.xiaomiResolve(at(6, 42), at(1, 25), null, 6 * 60 + 57, emptyList()))
        // … i lista budzików z aplikacji zegara
        assertEquals(at(6, 57), NextAlarm.xiaomiResolve(at(6, 42), at(1, 25), null, null, emptyList(), listOf(6 * 60 + 57, 9 * 60)))
        // bez żadnych wskazówek: domysł −60 min (poprzednie zachowanie)
        assertEquals(at(7, 42), NextAlarm.xiaomiResolve(at(6, 42), at(1, 25), null, null, emptyList()))
        // po dzwonku: jutrzejszy budzik (zgłoszenie daleko w przyszłości) → nowy łańcuch
        val done = NextAlarm.XmState(at(8, 0), at(8, 0))
        val tomorrow7 = at(7, 0) + 24 * 3_600_000L
        assertEquals(tomorrow7 + 3_600_000L, NextAlarm.xiaomiResolve(tomorrow7, at(8, 1), done, null, emptyList()))
    }
}
