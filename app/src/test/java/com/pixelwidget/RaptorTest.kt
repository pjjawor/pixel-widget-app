package com.pixelwidget

import com.pixelwidget.data.transit.Leg
import com.pixelwidget.data.transit.NetBuilder
import com.pixelwidget.data.transit.PlanQuery
import com.pixelwidget.data.transit.Raptor
import com.pixelwidget.data.transit.TransitNet
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wyszukiwarka połączeń (RAPTOR) na małej sztucznej sieci — bez Androida. */
class RaptorTest {
    private fun hm(s: String): Int { val (h, m) = s.split(":").map { it.toInt() }; return h * 3600 + m * 60 }

    /** Tramwaj 1: A→B→C→D co 10 min; autobus 162: H→E→F co 15 min (H 50 m od C); tramwaj 3: B→G→F tylko w sobotę. */
    private fun net(): TransitNet {
        val b = NetBuilder()
        val coords = mapOf(
            "A" to (52.400 to 16.900), "B" to (52.400 to 16.909), "C" to (52.400 to 16.918), "D" to (52.400 to 16.927),
            "E" to (52.406 to 16.918), "F" to (52.412 to 16.918), "G" to (52.406 to 16.909), "H" to (52.4005 to 16.9185),
        )
        for ((n, c) in coords) b.stop(n, "Przystanek $n", n, c.first, c.second)
        val all = b.service("ALL", intArrayOf(20261127, 20261128, 20261129))
        val sat = b.service("SAT", intArrayOf(20261128))
        val tram1 = b.route("1", 0, 0); val bus = b.route("162", 3, 0); val tram3 = b.route("3", 0, 0)
        fun trip(id: String, r: Int, svc: Int, start: Int, stops: List<String>, gap: Int) {
            b.beginTrip(id, r, svc, stops.last())
            for ((i, s) in stops.withIndex().reversed()) { val t = start + i * gap; b.addStopTime(b.stopIdx(s), t, t, i + 1) }
        }
        for (k in 0 until 12) trip("t1_$k", tram1, all, hm("07:00") + k * 600, listOf("A", "B", "C", "D"), 120)
        for (k in 0 until 8) trip("b_$k", bus, all, hm("07:05") + k * 900, listOf("H", "E", "F"), 150)
        for (k in 0 until 6) trip("t3_$k", tram3, sat, hm("07:03") + k * 1200, listOf("B", "G", "F"), 180)
        trip("night", tram1, all, hm("25:10"), listOf("A", "B", "C", "D"), 120)
        val net = b.build()
        val bos = ByteArrayOutputStream(); NetBuilder.write(net, bos)
        return NetBuilder.read(bos.toByteArray())
    }

    private val n = net()
    private val a = n.stopIndex("A"); private val d = n.stopIndex("D"); private val f = n.stopIndex("F")
    private fun line(l: Leg.Ride) = n.routeShort[n.patRoute[l.pat]]

    @Test fun transferWithWalk() {
        val r = Raptor.plan(n, PlanQuery(20261127, hm("07:00"), listOf(a to 120), listOf(f to 60)))
        val j = r.first()
        assertEquals(listOf("1", "162"), j.rides.map { line(it) })
        assertEquals(hm("07:26"), j.arr)
        assertTrue(j.legs.any { it is Leg.Walk && it.fromStop >= 0 && it.toStop >= 0 })
    }

    @Test fun modeFilters() {
        assertTrue(Raptor.plan(n, PlanQuery(20261127, hm("07:00"), listOf(a to 120), listOf(f to 60), modes = setOf(3))).isEmpty())
        assertTrue(Raptor.plan(n, PlanQuery(20261127, hm("07:00"), listOf(a to 120), listOf(f to 60), modes = setOf(0))).isEmpty())
        // sobota: tylko tramwaje — 1 + 3
        val sat = Raptor.plan(n, PlanQuery(20261128, hm("07:00"), listOf(a to 120), listOf(f to 60), modes = setOf(0)))
        assertEquals(listOf("1", "3"), sat.first().rides.map { line(it) })
    }

    @Test fun noTransfers() {
        val r = Raptor.plan(n, PlanQuery(20261127, hm("07:00"), listOf(a to 120), listOf(d to 0), maxTransfers = 0))
        assertEquals(1, r.size); assertEquals(0, r[0].transfers)
        assertTrue(Raptor.plan(n, PlanQuery(20261127, hm("07:00"), listOf(a to 120), listOf(f to 60), maxTransfers = 0)).isEmpty())
    }

    @Test fun nightTripFromPreviousDay() {
        val r = Raptor.plan(n, PlanQuery(20261128, hm("01:00"), listOf(a to 120), listOf(d to 0)))
        assertEquals(hm("01:10"), r.first().rides.first().dep)
    }

    @Test fun nextConnectionsAreOrderedAndNotDominated() {
        val m = Raptor.planMany(n, PlanQuery(20261127, hm("07:00"), listOf(a to 120), listOf(f to 60)), count = 4)
        assertTrue(m.size >= 3)
        assertTrue(m.zipWithNext().all { (x, y) -> x.firstRideDep < y.firstRideDep && x.arr <= y.arr })
    }

    @Test fun arriveBy() {
        val r = Raptor.planArriveBy(n, PlanQuery(20261127, 0, listOf(a to 120), listOf(f to 60)), hm("07:45"))
        assertTrue(r.isNotEmpty() && r.all { it.arr <= hm("07:45") })
        assertEquals(hm("07:20"), r.last().firstRideDep)
    }

    @Test fun arriveByGivesSeveralLatestOptions() {
        val r = Raptor.planArriveBy(n, PlanQuery(20261127, 0, listOf(a to 120), listOf(d to 0)), hm("08:00"), count = 3)
        assertEquals(listOf(hm("07:30"), hm("07:40"), hm("07:50")), r.map { it.firstRideDep })
    }

    @Test fun walkingIsOfferedWhenShort() {
        val r = Raptor.plan(n, PlanQuery(20261127, hm("07:00"), listOf(a to 120), listOf(f to 60), directWalkSec = 600))
        assertTrue(r.first().rides.isEmpty())
    }

    @Test fun stopOriginUsesNearbyPlatformsOnFoot() {
        val r = Raptor.plan(n, PlanQuery(20261127, hm("07:00"), listOf(n.stopIndex("C") to 0), listOf(f to 60)))
        assertEquals("162", line(r.first().rides.first()))
    }
}
