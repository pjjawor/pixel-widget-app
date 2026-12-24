package com.pixelwidget.data.transit

/**
 * RAPTOR (Delling, Pajor, Werneck, 2012): runda k = połączenia z co najwyżej k pojazdami.
 * Zwraca połączenia optymalne w sensie Pareto (czas przyjazdu × liczba przesiadek).
 */
object Raptor {
    private const val INF = Int.MAX_VALUE / 2

    fun plan(net: TransitNet, q: PlanQuery): List<Journey> {
        val n = net.stopCount
        val rounds = q.maxTransfers + 1
        val tau = Array(rounds + 1) { IntArray(n) { INF } }
        val best = IntArray(n) { INF }
        // rodzic: 0 = jak w poprzedniej rundzie, 1 = dojście od startu, 2 = przejazd, 3 = przejście piesze
        val pKind = Array(rounds + 1) { ByteArray(n) }
        val pA = Array(rounds + 1) { IntArray(n) }   // przejazd: kurs | przejście: przystanek źródłowy | start: sekundy dojścia
        val pB = Array(rounds + 1) { IntArray(n) }   // przejazd: wzorzec
        val pC = Array(rounds + 1) { IntArray(n) }   // przejazd: pozycja wsiadania
        val pD = Array(rounds + 1) { IntArray(n) }   // przejazd: pozycja wysiadania
        val pE = Array(rounds + 1) { IntArray(n) }   // przejazd: przesunięcie doby
        var marked = BooleanArray(n)
        val targetWalk = HashMap<Int, Int>().apply { q.targets.forEach { (s, w) -> if (w < (this[s] ?: INF)) this[s] = w } }

        for ((s, w) in q.sources) {
            val t = q.time + w
            if (t < tau[0][s]) { tau[0][s] = t; best[s] = t; pKind[0][s] = 1; pA[0][s] = w; marked[s] = true }
        }
        // przejścia piesze od przystanków startowych (np. start „przystanek X”, a obok inny przystanek)
        for ((s, _) in q.sources) {
            val base = tau[0][s]
            // tylko start „na przystanku” (dojście 0); start z adresu/GPS ma już wszystkie przystanki w zasięgu
            if (pKind[0][s].toInt() != 1 || base >= INF || pA[0][s] != 0) continue
            for (j in net.fpOff[s] until net.fpOff[s + 1]) {
                val to = net.fpTo[j]
                val t = base + (net.fpSec[j] * q.walkFactor).toInt()
                if (t < tau[0][to]) { tau[0][to] = t; best[to] = t; pKind[0][to] = 3; pA[0][to] = s; marked[to] = true }
            }
        }
        var targetBest = q.time + q.maxTravelSec
        if (q.directWalkSec >= 0) targetBest = minOf(targetBest, q.time + q.directWalkSec)
        for ((s, w) in targetWalk) if (tau[0][s] < INF) targetBest = minOf(targetBest, tau[0][s] + w)

        // kursy z dnia poprzedniego (godziny > 24 h), bieżącego i następnego
        val offs = intArrayOf(-86400, 0, 86400)
        val dates = intArrayOf(Geo.ymdShift(q.date, -1), q.date, Geo.ymdShift(q.date, 1))

        val qPos = IntArray(net.patCount) { -1 }
        val touched = ArrayList<Int>()
        for (k in 1..rounds) {
            System.arraycopy(tau[k - 1], 0, tau[k], 0, n)
            touched.clear()
            for (s in 0 until n) {
                if (!marked[s]) continue
                for (j in net.stopPatOff[s] until net.stopPatOff[s + 1]) {
                    val p = net.stopPats[j]
                    if (q.modes != null && net.routeType[net.patRoute[p]] !in q.modes) continue
                    val pos = net.stopPatPos[j]
                    if (qPos[p] < 0) { qPos[p] = pos; touched += p } else if (pos < qPos[p]) qPos[p] = pos
                }
            }
            val newMarked = BooleanArray(n)
            var any = false
            for (p in touched) {
                val len = net.patLen(p)
                var trip = -1; var off = 0; var board = -1
                for (i in qPos[p] until len) {
                    val s = net.patStop(p, i)
                    if (trip >= 0) {
                        val a = net.arrAt(trip, i) + off
                        if (a < best[s] && a < targetBest) {
                            tau[k][s] = a; best[s] = a
                            pKind[k][s] = 2; pA[k][s] = trip; pB[k][s] = p; pC[k][s] = board; pD[k][s] = i; pE[k][s] = off
                            newMarked[s] = true; any = true
                        }
                    }
                    if (i == len - 1) break
                    val prev = tau[k - 1][s]
                    if (prev >= INF) continue
                    val ready = prev + if (k > 1) q.minTransferSec else 0
                    if (trip < 0 || ready <= net.depAt(trip, i) + off) {
                        val (t2, o2) = earliest(net, p, i, ready, offs, dates)
                        if (t2 >= 0 && (trip < 0 || net.depAt(t2, i) + o2 < net.depAt(trip, i) + off)) { trip = t2; off = o2; board = i }
                    }
                }
                qPos[p] = -1
            }
            // przejścia piesze z przystanków poprawionych w tej rundzie
            val fromRide = (0 until n).filter { newMarked[it] }
            for (s in fromRide) {
                val base = tau[k][s]
                for (j in net.fpOff[s] until net.fpOff[s + 1]) {
                    val t = base + (net.fpSec[j] * q.walkFactor).toInt()
                    val to = net.fpTo[j]
                    if (t < best[to] && t < targetBest) {
                        tau[k][to] = t; best[to] = t
                        pKind[k][to] = 3; pA[k][to] = s
                        newMarked[to] = true; any = true
                    }
                }
            }
            for ((s, w) in targetWalk) if (tau[k][s] < INF) targetBest = minOf(targetBest, tau[k][s] + w)
            marked = newMarked
            if (!any) break
        }

        // połączenia Pareto: każda kolejna runda musi dać wcześniejszy przyjazd
        val out = ArrayList<Journey>()
        var lastArr = if (q.directWalkSec >= 0) q.time + q.directWalkSec else INF
        if (q.directWalkSec >= 0) out += Journey(listOf(Leg.Walk(-1, -1, q.time, q.time + q.directWalkSec)))
        for (k in 1..rounds) {
            var bestS = -1; var bestArr = INF
            for ((s, w) in targetWalk) {
                val a = tau[k][s]
                if (a < INF && a + w < bestArr) { bestArr = a + w; bestS = s }
            }
            if (bestS < 0 || bestArr >= lastArr) continue
            val j = reconstruct(net, k, bestS, targetWalk[bestS] ?: 0, q, tau, pKind, pA, pB, pC, pD, pE) ?: continue
            if (j.rides.isEmpty()) continue
            out += j
            lastArr = bestArr
        }
        return out
    }

    /** Najwcześniejszy kurs wzorca [p] odjeżdżający z pozycji [i] nie wcześniej niż [t], kursujący w danym dniu. */
    private fun earliest(net: TransitNet, p: Int, i: Int, t: Int, offs: IntArray, dates: IntArray): Pair<Int, Int> {
        var bestT = -1; var bestOff = 0; var bestDep = INF
        val lo0 = net.patTripOff[p]; val hi0 = net.patTripOff[p + 1]
        for (d in offs.indices) {
            val off = offs[d]
            val need = t - off
            // wyszukiwanie binarne: pierwszy kurs z odjazdem ≥ need (kursy wzorca uporządkowane)
            var lo = lo0; var hi = hi0
            while (lo < hi) { val m = (lo + hi) ushr 1; if (net.depAt(m, i) < need) lo = m + 1 else hi = m }
            var x = lo
            while (x < hi0) {
                val dd = net.depAt(x, i) + off
                if (dd >= bestDep) break
                if (net.active(net.tripService[x], dates[d])) { bestT = x; bestOff = off; bestDep = dd; break }
                x++
            }
        }
        return bestT to bestOff
    }

    private fun reconstruct(net: TransitNet, k0: Int, target: Int, egressWalk: Int, q: PlanQuery,
                            tau: Array<IntArray>, pKind: Array<ByteArray>, pA: Array<IntArray>, pB: Array<IntArray>,
                            pC: Array<IntArray>, pD: Array<IntArray>, pE: Array<IntArray>): Journey? {
        val legs = ArrayList<Leg>()
        val endArr = tau[k0][target]
        legs += Leg.Walk(target, -1, endArr, endArr + egressWalk)
        var s = target; var k = k0; var guard = 0
        while (guard++ < 64) {
            when (pKind[k][s].toInt()) {
                0 -> { if (k == 0) return null; k-- }
                1 -> { val w = pA[k][s]; legs += Leg.Walk(-1, s, q.time, q.time + w); break }
                3 -> { val from = pA[k][s]; legs += Leg.Walk(from, s, tau[k][from], tau[k][s]); s = from }
                2 -> {
                    val trip = pA[k][s]; val p = pB[k][s]; val b = pC[k][s]; val a = pD[k][s]; val off = pE[k][s]
                    legs += Leg.Ride(p, trip, b, a, off, net.depAt(trip, b) + off, net.arrAt(trip, a) + off)
                    s = net.patStop(p, b); k--
                }
                else -> return null
            }
        }
        legs.reverse()
        // dojście od startu: wyjdź tak, by zdążyć na pierwszy pojazd (nie stój na przystanku bez potrzeby)
        val firstRide = legs.indexOfFirst { it is Leg.Ride }
        if (firstRide > 0) {
            val r = legs[firstRide]
            var t = r.dep
            for (i in firstRide - 1 downTo 0) {
                val w = legs[i] as Leg.Walk
                val dur = w.arr - w.dep
                legs[i] = Leg.Walk(w.fromStop, w.toStop, t - dur, t)
                t -= dur
            }
        }
        // pomijamy zerowe przejścia
        return Journey(legs.filter { it !is Leg.Walk || it.arr > it.dep || it.fromStop == -1 || it.toStop == -1 })
    }

    /**
     * Kilka kolejnych połączeń od [q.time]: po każdym wyszukiwaniu przesuwamy start za odjazd pierwszego pojazdu.
     * [comfortPenaltySec] — ile sekund „kosztuje” przesiadka przy wyborze między wariantami (wygodne > 0).
     */
    fun planMany(net: TransitNet, q: PlanQuery, count: Int = 6, windowSec: Int = 3 * 3600, comfortPenaltySec: Int = 0): List<Journey> {
        val seen = HashSet<String>()
        val all = ArrayList<Journey>()
        var t = q.time
        var guard = 0
        while (all.size < count * 2 && guard++ < count * 2 && t < q.time + windowSec) {
            val res = plan(net, PlanQuery(q.date, t, q.sources, q.targets, q.modes, q.maxTransfers, q.minTransferSec, q.walkFactor, if (guard == 1) q.directWalkSec else -1, q.maxTravelSec))
            if (res.isEmpty()) break
            var nextT = Int.MAX_VALUE
            for (j in res) {
                if (seen.add(j.key())) all += j
                if (j.rides.isNotEmpty()) nextT = minOf(nextT, j.firstRideDep)
            }
            if (nextT == Int.MAX_VALUE) break
            // następne wyszukiwanie: tuż po odjeździe pierwszego pojazdu najwcześniejszego wariantu (minus dojście)
            val access = res.filter { it.rides.isNotEmpty() }.minByOrNull { it.firstRideDep }?.let { it.firstRideDep - it.dep } ?: 0
            t = maxOf(t + 60, nextT - access + 60)
        }
        // ranking: wcześniejszy przyjazd; przesiadka „kosztuje” w trybie wygodnym; usuwamy warianty zdominowane
        val score = { j: Journey -> j.arr + j.transfers * comfortPenaltySec }
        val sorted = all.sortedWith(compareBy<Journey>({ it.firstRideDep }, { score(it) }))
        // wariant zdominowany: inny odjeżdża nie wcześniej, dojeżdża nie później, bez dodatkowych przesiadek i chodzenia
        val kept = sorted.filter { a ->
            sorted.none { b ->
                b !== a && b.firstRideDep >= a.firstRideDep && score(b) <= score(a) &&
                    (b.firstRideDep > a.firstRideDep || score(b) < score(a)) &&
                    b.transfers <= a.transfers && b.walkSec <= a.walkSec + 120
            }
        }
        return kept.take(count)
    }

    /** „Przyjazd do”: najpóźniej wyjeżdżające połączenia, które zdążą na [arriveBy]. */
    fun planArriveBy(net: TransitNet, q: PlanQuery, arriveBy: Int, count: Int = 4, comfortPenaltySec: Int = 0): List<Journey> {
        // szukamy od końca: najpierw okno 30 min przed przyjazdem, potem coraz szersze, aż będzie dość wyników
        val seen = HashSet<String>()
        val got = ArrayList<Journey>()
        var prev = 0
        for (back in intArrayOf(1800, 3600, 5400, 3 * 3600)) {
            val from = PlanQuery(q.date, arriveBy - back, q.sources, q.targets, q.modes, q.maxTransfers, q.minTransferSec, q.walkFactor, q.directWalkSec, q.maxTravelSec)
            for (j in planMany(net, from, count = 12, windowSec = back - prev, comfortPenaltySec = comfortPenaltySec)) {
                if (j.arr <= arriveBy && seen.add(j.key())) got += j
            }
            prev = back
            if (got.count { it.rides.isNotEmpty() } >= count) break
        }
        // najpóźniej wyjeżdżające; odpada wariant zdominowany: inny wyjeżdża nie wcześniej, dojeżdża nie później,
        // bez dodatkowych przesiadek i chodzenia (kilka kolejnych kursów tej samej linii zostaje)
        val sorted = got.sortedByDescending { it.firstRideDep }
        val kept = sorted.filter { a -> sorted.none { b -> b !== a && b.firstRideDep >= a.firstRideDep && b.arr <= a.arr && b.transfers <= a.transfers &&
            b.walkSec <= a.walkSec + 120 && (b.firstRideDep > a.firstRideDep || b.arr < a.arr || b.transfers < a.transfers) } }
        return kept.take(count).sortedBy { it.firstRideDep }
    }
}
