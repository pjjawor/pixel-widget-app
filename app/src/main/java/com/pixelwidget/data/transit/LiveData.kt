package com.pixelwidget.data.transit

import android.content.Context
import com.pixelwidget.core.Http
import kotlin.math.abs

/** Dane na żywo (GTFS-RT): opóźnienia i pozycje pojazdów z ostatniego pobrania. */
object LiveData {
    private const val TRIPS_URL = "https://www.ztm.poznan.pl/pl/dla-deweloperow/getGtfsRtFile?file=trip_updates.pb"
    private const val VEHICLES_URL = "https://www.ztm.poznan.pl/pl/dla-deweloperow/getGtfsRtFile?file=vehicle_positions.pb"

    /** Ostatnio pobrane opóźnienia i pozycje pojazdów z chwilą pobrania (0 = jeszcze nie). */
    @Volatile internal var trips: GtfsRt.Feed? = null; private set
    @Volatile private var tripsAt = 0L
    @Volatile internal var positions: GtfsRt.Feed? = null; private set
    @Volatile private var positionsAt = 0L
    @Volatile private var fetching = false

    /** Przewidywany czas (ms) i opóźnienie (s) na pozycji [pos] kursu sieci — z danych na żywo, gdy są. */
    fun prediction(net: TransitNet, trip: Int, pos: Int, schedMs: Long): Pair<Long, Int?> {
        val u = trips?.trips?.get(net.tripId[trip]) ?: return schedMs to null
        val pat = patOfTrip(net, trip)
        val len = net.patLen(pat)
        val stops = Array(len) { net.stopId[net.patStop(pat, it)] }
        val times = IntArray(len) { net.depAt(trip, it) }
        val seqs = IntArray(len) { net.patSeq[net.patStopOff[pat] + it] }
        val t = Ztm.Trip(net.tripId[trip], net.routeShort[net.patRoute[pat]], net.routeType[net.patRoute[pat]], 0, net.patHead[pat], "", stops, times, seqs)
        val start = schedMs - times[pos] * 1000L
        return predict(t, pos, start, u)
    }

    fun vehicleOf(net: TransitNet, trip: Int): GtfsRt.Vehicle? = positions?.vehicles?.get(net.tripId[trip])

    fun isCanceled(net: TransitNet, trip: Int): Boolean = trips?.trips?.get(net.tripId[trip])?.canceled == true

    /** Wzorzec, do którego należy kurs (kursy są ułożone wzorcami po kolei). */
    fun patOfTrip(net: TransitNet, trip: Int): Int {
        var lo = 0; var hi = net.patCount - 1
        while (lo < hi) { val m = (lo + hi + 1) ushr 1; if (net.patTripOff[m] <= trip) lo = m else hi = m - 1 }
        return lo
    }

    /** Dane na żywo bez wymogu wybranych przystanków (dla wyszukiwarki). */
    fun refresh(ctx: Context, maxAge: Long = 30_000L): String? {
        if (tripsAt != 0L && System.currentTimeMillis() - tripsAt < maxAge && positionsAt != 0L) return null
        return fetch(ctx.applicationContext, true)
    }

    fun age(): Long = if (tripsAt == 0L) -1L else System.currentTimeMillis() - tripsAt

    /** Chwila ostatniego pobrania danych na żywo (zmienia się przy każdym odświeżeniu). */
    fun stamp(): Long = tripsAt

    /** Pobiera opóźnienia (i opcjonalnie pozycje pojazdów). Wywoływać poza wątkiem UI. */
    fun fetch(ctx: Context, vehicles: Boolean = false): String? {
        return try {
            // opóźnienia i pozycje pojazdów pobieramy równocześnie (dwa osobne pliki ZTM)
            var vErr: Throwable? = null
            var vFeed: GtfsRt.Feed? = null
            val vt = if (vehicles) Thread { try { vFeed = GtfsRt.parse(Http.bytes(VEHICLES_URL)) } catch (t: Throwable) { vErr = t } }.apply { start() } else null
            val f = GtfsRt.parse(Http.bytes(TRIPS_URL))
            vt?.join(35_000L)
            vFeed?.let { positions = it; positionsAt = System.currentTimeMillis() }
            trips = f; tripsAt = System.currentTimeMillis()
            if (vehicles && vFeed == null) vErr?.let { throw it }
            ZtmPrefs.of(ctx).edit().putLong("rtAt", tripsAt).remove("rtErr").apply()
            null
        } catch (t: Throwable) {
            val m = Http.explain(t)
            ZtmPrefs.of(ctx).edit().putString("rtErr", m).apply()
            m
        }
    }

    fun error(ctx: Context): String? = ZtmPrefs.of(ctx).getString("rtErr", null)

    /** Odświeża dane na żywo w tle, jeśli są starsze niż [maxAge] (dla widgetów co minutę, przy włączonym ekranie). */
    fun refreshAsync(ctx: Context, maxAge: Long = 50_000L, vehicles: Boolean = true, done: () -> Unit = {}) {
        val app = ctx.applicationContext
        if (fetching || (MyStops.all(app).isEmpty() && !(MyStops.widgetNearby(app) && Timetable.hasNetwork(app)))) return
        if (tripsAt != 0L && System.currentTimeMillis() - tripsAt < maxAge) return
        fetching = true
        Thread {
            try { fetch(app, vehicles) } finally { fetching = false }
            done()
        }.start()
    }

    fun vehicle(tripId: String): GtfsRt.Vehicle? = positions?.vehicles?.get(tripId)

    /** Opóźnienie kursu w sekundach z danych na żywo (null = brak danych). */
    fun tripDelay(tripId: String): Int? = trips?.trips?.get(tripId)?.let { u -> u.delay ?: u.stops.firstOrNull()?.let { it.arrDelay ?: it.depDelay } }

    /** Wszystkie pojazdy z ostatniego pobrania. */
    fun vehicles(): Collection<GtfsRt.Vehicle> = positions?.vehicles?.values ?: emptyList()

    /** Same pozycje pojazdów (mapa). Poza wątkiem UI. */
    fun fetchVehicles(): String? = try {
        positions = GtfsRt.parse(Http.bytes(VEHICLES_URL)); positionsAt = System.currentTimeMillis(); null
    } catch (t: Throwable) { Http.explain(t) }

    /** Do diagnostyki: (kursów w danych na żywo, pojazdów, kursów z indeksu, które mają dane na żywo). */
    fun stats(ctx: Context): Triple<Int, Int, Int> {
        val f = trips
        val idx = Timetable.index(ctx)
        return Triple(f?.trips?.size ?: 0, positions?.vehicles?.size ?: 0, idx?.trips?.count { f?.trips?.containsKey(it.id) == true } ?: 0)
    }

    /** Do diagnostyki: przykładowe identyfikatory kursów (rozkład vs dane na żywo). */
    fun sampleIds(ctx: Context): Pair<List<String>, List<String>> = (Timetable.index(ctx)?.trips?.take(3)?.map { it.id } ?: emptyList()) to (trips?.trips?.keys?.take(3)?.toList() ?: emptyList())

    fun vehiclesAge(): Long = if (positionsAt == 0L) -1L else System.currentTimeMillis() - positionsAt

    /** Przewidywany czas na przystanku [idx] kursu na podstawie danych na żywo. */
    internal fun predict(t: Ztm.Trip, idx: Int, start: Long, u: GtfsRt.TripUpd?): Pair<Long, Int?> {
        val sched = start + t.times[idx] * 1000L
        if (u == null) return sched to null
        val r = predictRaw(t, idx, start, sched, u)
        val d = r.second ?: return r
        // pojazd, który jeszcze nie ruszył z pętli, nie odjedzie przed czasem (ZTM podaje wtedy „przyspieszenie” postoju);
        // w trasie dopuszczamy najwyżej 3 min przed rozkładem
        val first = u.stops.firstOrNull()
        val notStarted = first != null && first.seq <= t.seqs[0]
        val clamped = if (notStarted && d < 0) 0 else maxOf(d, -180)
        return sched + clamped * 1000L to clamped
    }

    private fun predictRaw(t: Ztm.Trip, idx: Int, start: Long, sched: Long, u: GtfsRt.TripUpd): Pair<Long, Int?> {
        val seq = t.seqs[idx]
        val stop = t.stops[idx]
        val exact = u.stops.firstOrNull { it.seq == seq || (it.seq < 0 && it.stopId == stop) }
        if (exact != null) {
            exact.depTime?.let { return it * 1000 to ((it * 1000 - sched) / 1000).toInt() }
            exact.arrTime?.let { return it * 1000 to ((it * 1000 - sched) / 1000).toInt() }
            (exact.depDelay ?: exact.arrDelay)?.let { return sched + it * 1000L to it }
        }
        // opóźnienie z ostatniego znanego przystanku przed naszym (przenosi się dalej)
        fun delayOf(s: GtfsRt.StopUpd): Int? {
            (s.depDelay ?: s.arrDelay)?.let { return it }
            val abs = s.depTime ?: s.arrTime ?: return null
            val bi = t.seqs.indexOf(s.seq)
            return if (bi >= 0) ((abs * 1000 - (start + t.times[bi] * 1000L)) / 1000).toInt() else null
        }
        val before = u.stops.lastOrNull { it.seq in 0 until seq }
        val d = before?.let { delayOf(it) } ?: u.delay ?: u.stops.firstOrNull()?.let { delayOf(it) }
        return if (d != null) sched + d * 1000L to d else sched to null
    }
}
