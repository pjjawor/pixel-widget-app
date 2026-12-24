package com.pixelwidget.data.transit

import java.io.DataOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Buduje [TransitNet] z surowych danych rozkładu (bez zależności od Androida) i zapisuje/wczytuje go binarnie.
 * Kursy przekazuje się płasko (wszystkie przystanki/czasy w jednych tablicach), żeby przy ~1 mln postojów
 * nie tworzyć milionów obiektów.
 */
class NetBuilder {
    private val stopIds = ArrayList<String>(); private val stopNames = ArrayList<String>(); private val stopCodes = ArrayList<String>()
    private val lats = ArrayList<Double>(); private val lons = ArrayList<Double>()
    private val stopIndex = HashMap<String, Int>()
    private val routeShort = ArrayList<String>(); private val routeType = ArrayList<Int>(); private val routeColor = ArrayList<Int>()
    private val serviceIdx = HashMap<String, Int>(); private val serviceDates = ArrayList<IntArray>()

    // kursy (płasko)
    private val tId = ArrayList<String>(); private val tRoute = IntList(); private val tService = IntList(); private val tHead = ArrayList<String>()
    private val tOff = IntList(); private val tLen = IntList()
    private val sStop = IntList(); private val sArr = IntList(); private val sDep = IntList(); private val sSeq = IntList()

    fun stop(id: String, name: String, code: String, lat: Double, lon: Double): Int {
        stopIndex[id]?.let { return it }
        val i = stopIds.size
        stopIds += id; stopNames += name; stopCodes += code; lats += lat; lons += lon
        stopIndex[id] = i
        return i
    }

    fun stopIdx(id: String) = stopIndex[id] ?: -1

    fun route(short: String, type: Int, color: Int): Int { routeShort += short; routeType += type; routeColor += color; return routeShort.size - 1 }

    fun service(id: String, dates: IntArray): Int {
        serviceIdx[id]?.let { return it }
        serviceDates += dates.sortedArray(); serviceIdx[id] = serviceDates.size - 1
        return serviceDates.size - 1
    }

    fun serviceIndex(id: String) = serviceIdx[id] ?: -1

    /** Rozpoczyna kurs; potem [addStopTime] dla kolejnych postojów (dowolna kolejność — posortujemy po seq). */
    fun beginTrip(id: String, route: Int, service: Int, head: String) {
        tId += id; tRoute.add(route); tService.add(service); tHead += head; tOff.add(sStop.size); tLen.add(0)
    }

    fun addStopTime(stop: Int, arr: Int, dep: Int, seq: Int) {
        sStop.add(stop); sArr.add(arr); sDep.add(dep); sSeq.add(seq)
        tLen.set(tLen.size - 1, tLen.get(tLen.size - 1) + 1)
    }

    /** Odrzuca ostatni rozpoczęty kurs (np. linia spoza rozkładu). */
    fun dropLastTrip() {
        val n = tLen.get(tLen.size - 1)
        repeat(n) { sStop.removeLast(); sArr.removeLast(); sDep.removeLast(); sSeq.removeLast() }
        tId.removeAt(tId.size - 1); tRoute.removeLast(); tService.removeLast(); tHead.removeAt(tHead.size - 1); tOff.removeLast(); tLen.removeLast()
    }

    /**
     * Składa sieć: wzorce (linia + kolejność przystanków), kursy posortowane po odjeździe, indeks przystanek → wzorce,
     * przejścia piesze do [footM] m (czas: odległość × 1,25 / [walkSpeed]).
     */
    fun build(footM: Double = 450.0, walkSpeed: Double = 1.3): TransitNet {
        val nT = tId.size
        // posortuj postoje w kursach po seq i wyznacz klucz wzorca
        val patKey = HashMap<String, Int>()
        val patTrips = ArrayList<IntList>()
        val patFirstTrip = IntList()
        val order = Array(nT) { IntArray(0) }
        for (t in 0 until nT) {
            val off = tOff.get(t); val len = tLen.get(t)
            if (len < 2) continue
            val idx = (0 until len).sortedBy { sSeq.get(off + it) }.toIntArray()
            order[t] = idx
            val sb = StringBuilder().append(tRoute.get(t)).append('|').append(tHead[t]).append('|')
            for (i in idx) sb.append(sStop.get(off + i)).append(',')
            val key = sb.toString()
            val p = patKey.getOrPut(key) { patTrips += IntList(); patFirstTrip.add(t); patTrips.size - 1 }
            patTrips[p].add(t)
        }
        val P = patTrips.size
        val patRoute = IntArray(P); val patHead = Array(P) { "" }
        val patStopOff = IntArray(P + 1); val patTripOff = IntArray(P + 1)
        val patStopsL = IntList(); val patSeqL = IntList()
        val newTripIds = ArrayList<String>(); val newTripSvc = IntList(); val newTimeOff = IntList()
        val arrL = IntList(); val depL = IntList()
        for (p in 0 until P) {
            val t0 = patFirstTrip.get(p)
            val off0 = tOff.get(t0); val idx0 = order[t0]
            patRoute[p] = tRoute.get(t0); patHead[p] = tHead[t0]
            patStopOff[p] = patStopsL.size
            for (i in idx0) { patStopsL.add(sStop.get(off0 + i)); patSeqL.add(sSeq.get(off0 + i)) }
            // kursy wzorca po odjeździe z pierwszego przystanku
            val trips = patTrips[p].toArray().sortedBy { t -> sDep.get(tOff.get(t) + order[t][0]) }
            patTripOff[p] = newTripIds.size
            for (t in trips) {
                val off = tOff.get(t); val idx = order[t]
                newTripIds += tId[t]; newTripSvc.add(tService.get(t)); newTimeOff.add(depL.size)
                for (i in idx) {
                    val d = sDep.get(off + i); val a = sArr.get(off + i)
                    arrL.add(if (a > 0 || d == 0) a else d); depL.add(if (d > 0 || a == 0) d else a)
                }
            }
        }
        patStopOff[P] = patStopsL.size; patTripOff[P] = newTripIds.size
        val patStops = patStopsL.toArray()
        // przystanek → (wzorzec, pozycja)
        val n = stopIds.size
        val cnt = IntArray(n)
        for (p in 0 until P) for (i in patStopOff[p] until patStopOff[p + 1]) cnt[patStops[i]]++
        val stopPatOff = IntArray(n + 1)
        for (s in 0 until n) stopPatOff[s + 1] = stopPatOff[s] + cnt[s]
        val fill = stopPatOff.copyOf()
        val stopPats = IntArray(stopPatOff[n]); val stopPatPos = IntArray(stopPatOff[n])
        for (p in 0 until P) for (i in patStopOff[p] until patStopOff[p + 1]) {
            val s = patStops[i]; val j = fill[s]++
            stopPats[j] = p; stopPatPos[j] = i - patStopOff[p]
        }
        // przejścia piesze (siatka ~ 500 m, żeby nie porównywać każdego z każdym)
        val la = lats.toDoubleArray(); val lo = lons.toDoubleArray()
        val cell = HashMap<Long, IntList>()
        fun key(a: Double, b: Double): Long = (Math.floor(a / 0.0045).toLong() shl 32) xor (Math.floor(b / 0.0072).toLong() and 0xffffffffL)
        for (s in 0 until n) cell.getOrPut(key(la[s], lo[s])) { IntList() }.add(s)
        val fpOff = IntArray(n + 1); val fpTo = IntList(); val fpSec = IntList()
        for (s in 0 until n) {
            fpOff[s] = fpTo.size
            val ca = Math.floor(la[s] / 0.0045).toLong(); val cb = Math.floor(lo[s] / 0.0072).toLong()
            val near = ArrayList<Pair<Int, Int>>()
            for (da in -1L..1L) for (db in -1L..1L) {
                val k = ((ca + da) shl 32) xor ((cb + db) and 0xffffffffL)
                val list = cell[k] ?: continue
                for (j in 0 until list.size) {
                    val o = list.get(j)
                    if (o == s) continue
                    val d = Geo.dist(la[s], lo[s], la[o], lo[o])
                    if (d <= footM) near += o to maxOf(30, Geo.walkSec(d, walkSpeed))
                }
            }
            for ((o, sec) in near.sortedBy { it.second }) { fpTo.add(o); fpSec.add(sec) }
        }
        fpOff[n] = fpTo.size
        return TransitNet(
            stopIds.toTypedArray(), stopNames.toTypedArray(), stopCodes.toTypedArray(), la, lo,
            routeShort.toTypedArray(), routeType.toIntArray(), routeColor.toIntArray(),
            patRoute, patHead, patStopOff, patStops, patSeqL.toArray(), patTripOff,
            newTripIds.toTypedArray(), newTripSvc.toArray(), newTimeOff.toArray(), arrL.toArray(), depL.toArray(),
            stopPatOff, stopPats, stopPatPos, fpOff, fpTo.toArray(), fpSec.toArray(), serviceDates.toTypedArray(),
        )
    }

    companion object {
        private const val MAGIC = 0x50574E31   // „PWN1”

        fun write(net: TransitNet, out: OutputStream) {
            val o = DataOutputStream(out.buffered(1 shl 16))
            fun ints(a: IntArray) { o.writeInt(a.size); for (v in a) o.writeInt(v) }
            fun doubles(a: DoubleArray) { o.writeInt(a.size); for (v in a) o.writeDouble(v) }
            fun strs(a: Array<String>) { o.writeInt(a.size); for (v in a) o.writeUTF(v) }
            o.writeInt(MAGIC)
            strs(net.stopId); strs(net.stopName); strs(net.stopCode); doubles(net.lat); doubles(net.lon)
            strs(net.routeShort); ints(net.routeType); ints(net.routeColor)
            ints(net.patRoute); strs(net.patHead); ints(net.patStopOff); ints(net.patStops); ints(net.patSeq); ints(net.patTripOff)
            strs(net.tripId); ints(net.tripService); ints(net.tripTimeOff); ints(net.arr); ints(net.dep)
            ints(net.stopPatOff); ints(net.stopPats); ints(net.stopPatPos)
            ints(net.fpOff); ints(net.fpTo); ints(net.fpSec)
            o.writeInt(net.serviceDates.size); for (d in net.serviceDates) ints(d)
            o.flush()
        }

        /** Szybkie wczytanie z bajtów (ByteBuffer — kilkaset ms dla całego Poznania). */
        fun read(bytes: ByteArray): TransitNet {
            val b = ByteBuffer.wrap(bytes)
            require(b.int == MAGIC) { "zły format sieci" }
            fun ints(): IntArray { val n = b.int; val a = IntArray(n); b.asIntBuffer().get(a); b.position(b.position() + n * 4); return a }
            fun doubles(): DoubleArray { val n = b.int; val a = DoubleArray(n); b.asDoubleBuffer().get(a); b.position(b.position() + n * 8); return a }
            fun str(): String { val len = b.short.toInt() and 0xffff; val s = String(bytes, b.position(), len, Charsets.UTF_8); b.position(b.position() + len); return s }
            fun strs(): Array<String> { val n = b.int; return Array(n) { str() } }
            val stopId = strs(); val stopName = strs(); val stopCode = strs(); val lat = doubles(); val lon = doubles()
            val rs = strs(); val rt = ints(); val rc = ints()
            val pr = ints(); val ph = strs(); val pso = ints(); val ps = ints(); val pseq = ints(); val pto = ints()
            val tid = strs(); val tsv = ints(); val tto = ints(); val arr = ints(); val dep = ints()
            val spo = ints(); val sp = ints(); val spp = ints()
            val fo = ints(); val ft = ints(); val fs = ints()
            val ns = b.int
            val sd = Array(ns) { ints() }
            return TransitNet(stopId, stopName, stopCode, lat, lon, rs, rt, rc, pr, ph, pso, ps, pseq, pto, tid, tsv, tto, arr, dep, spo, sp, spp, fo, ft, fs, sd)
        }
    }
}

/** Rosnąca tablica intów bez pudełkowania (ważne przy ~1 mln postojów). */
class IntList(cap: Int = 16) {
    private var a = IntArray(cap)
    var size = 0; private set
    fun add(v: Int) { if (size == a.size) a = a.copyOf(maxOf(16, size * 2)); a[size++] = v }
    fun get(i: Int) = a[i]
    fun set(i: Int, v: Int) { a[i] = v }
    fun removeLast() { size-- }
    fun toArray(): IntArray = a.copyOf(size)
}
