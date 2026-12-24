package com.pixelwidget

import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.transit.Departures
import com.pixelwidget.data.transit.GtfsImport
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.ServiceDay
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.Ztm
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Mała, sztuczna paczka GTFS przechodzi całą drogę: zip → spis przystanków, kursy, sieć → odjazdy. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class GtfsImportTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun zip(vararg tables: Pair<String, String>) = ZipOutputStream(Timetable.zipFile(app).outputStream()).use { z ->
        for ((name, csv) in tables) { z.putNextEntry(ZipEntry(name)); z.write(csv.trimIndent().toByteArray()); z.closeEntry() }
    }

    @Test fun packageBecomesTimetable() {
        val now = ServiceDay.msOf(20261221, 12 * 3600)   // poniedziałek, południe
        MyStops.save(app, listOf(Ztm.Group("Rondo", listOf("A"))))
        zip(
            "routes.txt" to "\uFEFFroute_id,route_short_name,route_type,route_color\n16,16,0,FFD500\n174,174,3,",
            "trips.txt" to "route_id,service_id,trip_id,trip_headsign\n16,ROB,t1,\"Os. \"\"Lecha\"\", pętla\"\n16,ROB,t2,Franowo\n174,SOB,t3,Sołacz",
            // ROB: dni robocze; wyjątek: 22.12 nie kursuje
            "calendar.txt" to "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nROB,1,1,1,1,1,0,0,20261218,20261231\nSOB,0,0,0,0,0,1,0,20261218,20261231",
            "calendar_dates.txt" to "service_id,date,exception_type\nROB,20261222,2",
            "stops.txt" to "stop_id,stop_code,stop_name,stop_lat,stop_lon\nA,RO1,Rondo,52.40,16.92\nB,LE1,Lecha,52.41,16.93\nC,SO1,Sołacz,52.42,16.90",
            // kolejność wierszy pomieszana: liczy się stop_sequence
            "stop_times.txt" to "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nt1,12:20:00,12:20:00,B,2\nt1,12:10:00,12:10:00,A,1\nt2,25:05:00,25:05:00,A,1\nt2,25:15:00,25:15:00,B,2\nt3,12:30:00,12:30:00,C,1\nt3,12:40:00,12:40:00,A,2",
        )
        assertNull(GtfsImport.run(app))

        val stops = Timetable.stops(app)
        assertEquals(setOf("A", "B", "C"), stops.keys); assertEquals("16, 174", stops["A"]!!.lines)
        val index = Timetable.index(app)!!
        assertEquals(listOf("t1", "t2", "t3"), index.trips.map { it.id })
        assertEquals("Os. \"Lecha\", pętla", index.trips[0].head); assertEquals(listOf("A", "B"), index.trips[0].stops.toList())
        assertTrue(20261221 in index.services["ROB"]!! && 20261222 !in index.services["ROB"]!! && 20261220 !in index.services["ROB"]!!)
        assertEquals(20261231, index.feedEnd)
        assertNotNull(Timetable.network(app)); assertEquals(3, Timetable.network(app)!!.stopId.size)

        val next = Departures.next(app, MyStops.all(app)[0], now)
        assertEquals(listOf("16"), next.map { it.trip.line }); assertEquals(ServiceDay.msOf(20261221, 12 * 3600 + 600), next[0].sched)
        // kurs po północy należy do poprzedniej doby
        val night = Departures.next(app, MyStops.all(app)[0], ServiceDay.msOf(20261221, 25 * 3600))
        assertEquals(listOf("t2"), night.map { it.trip.id })
    }

    @Test fun brokenPackageIsReported() {
        Timetable.zipFile(app).writeText("to nie jest zip")
        assertNotNull(GtfsImport.run(app)); assertTrue(Timetable.info(app).contains("błąd") || Timetable.info(app).contains("nie pobrany"))
    }
}
