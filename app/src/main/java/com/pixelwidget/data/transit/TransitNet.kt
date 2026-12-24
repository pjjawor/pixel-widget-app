package com.pixelwidget.data.transit

import java.time.LocalDate

/**
 * Sieć komunikacyjna w zwartych tablicach (dla algorytmu RAPTOR). Bez zależności od Androida — testowalna na JVM.
 * Czasy w sekundach od północy dnia rozkładowego (mogą przekraczać 24 h — kursy nocne).
 *
 * Wzorzec (pattern) = linia + dokładna kolejność przystanków; kursy wzorca posortowane po odjeździe.
 */
class TransitNet(
    val stopId: Array<String>, val stopName: Array<String>, val stopCode: Array<String>,
    val lat: DoubleArray, val lon: DoubleArray,
    val routeShort: Array<String>, val routeType: IntArray, val routeColor: IntArray,
    val patRoute: IntArray, val patHead: Array<String>,
    val patStopOff: IntArray, val patStops: IntArray, val patSeq: IntArray,
    val patTripOff: IntArray,
    val tripId: Array<String>, val tripService: IntArray, val tripTimeOff: IntArray,
    val arr: IntArray, val dep: IntArray,
    val stopPatOff: IntArray, val stopPats: IntArray, val stopPatPos: IntArray,
    val fpOff: IntArray, val fpTo: IntArray, val fpSec: IntArray,
    val serviceDates: Array<IntArray>,
) {
    val stopCount get() = stopId.size
    val patCount get() = patRoute.size
    val tripCount get() = tripId.size
    private val byId: HashMap<String, Int> by lazy { HashMap<String, Int>(stopId.size * 2).also { m -> stopId.forEachIndexed { i, s -> m[s] = i } } }
    fun stopIndex(id: String): Int = byId[id] ?: -1
    fun patLen(p: Int) = patStopOff[p + 1] - patStopOff[p]
    fun patStop(p: Int, i: Int) = patStops[patStopOff[p] + i]
    fun depAt(t: Int, i: Int) = dep[tripTimeOff[t] + i]
    fun arrAt(t: Int, i: Int) = arr[tripTimeOff[t] + i]
    fun active(service: Int, date: Int): Boolean = java.util.Arrays.binarySearch(serviceDates[service], date) >= 0
    /** Wszystkie daty, w które kursuje cokolwiek (do zastępowania dnia spoza paczki rozkładu). */
    val allDates: IntArray by lazy { serviceDates.flatMap { it.asList() }.toSortedSet().toIntArray() }

    /** Przystanki w promieniu [maxM] m od punktu: (indeks, metry w linii prostej). */
    fun near(la: Double, lo: Double, maxM: Double): List<Pair<Int, Double>> {
        val out = ArrayList<Pair<Int, Double>>()
        for (i in 0 until stopCount) {
            val d = Geo.dist(la, lo, lat[i], lon[i])
            if (d <= maxM) out += i to d
        }
        return out.sortedBy { it.second }
    }
}

object Geo {
    fun dist(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1); val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2)
        return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
    }

    /** Czas dojścia pieszo: odległość w linii prostej × 1,25 (ulice nie są proste) / prędkość. */
    fun walkSec(m: Double, speed: Double) = (m * 1.25 / speed).toInt()

    fun ymdShift(date: Int, days: Int): Int {
        val d = LocalDate.of(date / 10000, date / 100 % 100, date % 100).plusDays(days.toLong())
        return d.year * 10000 + d.monthValue * 100 + d.dayOfMonth
    }

    fun weekday(date: Int): Int = LocalDate.of(date / 10000, date / 100 % 100, date % 100).dayOfWeek.value
}

/** Parametry wyszukiwania. Czasy względem północy dnia [date] (rrrrmmdd). */
class PlanQuery(
    val date: Int,
    val time: Int,
    val sources: List<Pair<Int, Int>>,      // przystanek → sekundy dojścia od punktu startu
    val targets: List<Pair<Int, Int>>,      // przystanek → sekundy dojścia do celu
    val modes: Set<Int>? = null,            // dozwolone route_type (null = wszystkie)
    val maxTransfers: Int = 3,
    val minTransferSec: Int = 120,
    val walkFactor: Double = 1.0,           // mnożnik czasu przejść między przystankami
    val directWalkSec: Int = -1,            // dojście pieszo prosto do celu (−1 = za daleko)
    val maxTravelSec: Int = 4 * 3600,       // dłuższych podróży nie szukamy (np. „jutro rano” przy braku kursów)
)

sealed class Leg {
    abstract val dep: Int
    abstract val arr: Int
    /** Dojście pieszo: fromStop/toStop = −1 oznacza punkt startu / celu. */
    class Walk(val fromStop: Int, val toStop: Int, override val dep: Int, override val arr: Int) : Leg()
    /** Przejazd kursem [trip] wzorca [pat] od pozycji [board] do [alight]; [dayOff] = przesunięcie doby (s). */
    class Ride(val pat: Int, val trip: Int, val board: Int, val alight: Int, val dayOff: Int, override val dep: Int, override val arr: Int) : Leg()
}

class Journey(val legs: List<Leg>) {
    val dep get() = legs.first().dep
    val arr get() = legs.last().arr
    val rides get() = legs.filterIsInstance<Leg.Ride>()
    val transfers get() = (rides.size - 1).coerceAtLeast(0)
    val walkSec get() = legs.filterIsInstance<Leg.Walk>().sumOf { it.arr - it.dep }
    /** Odjazd pierwszego pojazdu (to on decyduje, kiedy wyjść z domu). */
    val firstRideDep get() = rides.firstOrNull()?.dep ?: dep
    fun key() = rides.joinToString("|") { "${it.trip}@${it.board}-${it.alight}" }
}
