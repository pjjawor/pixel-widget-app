package com.pixelwidget.data.transit

/**
 * Minimalny czytnik Protocol Buffers dla GTFS-Realtime (bez zewnętrznych bibliotek):
 * aktualizacje kursów (opóźnienia, przewidywane godziny) i pozycje pojazdów.
 */
object GtfsRt {

    class StopUpd(val seq: Int, val stopId: String, val arrDelay: Int?, val arrTime: Long?, val depDelay: Int?, val depTime: Long?, val skipped: Boolean)

    class TripUpd(
        val tripId: String,
        val routeId: String,
        val vehicleId: String,
        val vehicleLabel: String,
        val delay: Int?,
        val ts: Long,
        val stops: List<StopUpd>,
        val canceled: Boolean,
    )

    class Vehicle(
        val tripId: String,
        val routeId: String,
        val id: String,
        val label: String,
        val lat: Double,
        val lon: Double,
        val bearing: Float,
        val speed: Float,
        val stopSeq: Int,
        val stopId: String,
        /** 0 = dojeżdża, 1 = stoi na przystanku, 2 = w drodze */
        val status: Int,
        val ts: Long,
    )

    class Feed(val ts: Long, val trips: Map<String, TripUpd>, val vehicles: Map<String, Vehicle>)

    // ---------- protobuf ----------

    private class R(val b: ByteArray, var p: Int, val end: Int) {
        fun more() = p < end
        fun varint(): Long {
            var shift = 0
            var r = 0L
            while (p < end) {
                val x = b[p++].toInt() and 0xFF
                r = r or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) return r
                shift += 7
                if (shift > 63) break
            }
            return r
        }
        fun fixed32(): Int {
            val v = (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8) or ((b[p + 2].toInt() and 0xFF) shl 16) or ((b[p + 3].toInt() and 0xFF) shl 24)
            p += 4
            return v
        }
        fun fixed64(): Long {
            var v = 0L
            for (i in 0 until 8) v = v or ((b[p + i].toLong() and 0xFF) shl (8 * i))
            p += 8
            return v
        }
        fun sub(): R { val n = varint().toInt(); val r = R(b, p, p + n); p += n; return r }
        fun str(): String { val n = varint().toInt(); val s = String(b, p, n, Charsets.UTF_8); p += n; return s }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> p += 8
                2 -> { val n = varint().toInt(); p += n }
                5 -> p += 4
                else -> p = end
            }
        }
    }

    private inline fun fields(r: R, f: (field: Int, wire: Int) -> Unit) {
        while (r.more()) {
            val tag = r.varint().toInt()
            val field = tag ushr 3
            val wire = tag and 7
            val before = r.p
            f(field, wire)
            if (r.p == before) r.skip(wire)
        }
    }

    private class Desc { var tripId = ""; var routeId = ""; var rel = 0 }

    private fun trip(r: R): Desc {
        val d = Desc()
        fields(r) { f, w ->
            when {
                f == 1 && w == 2 -> d.tripId = r.str()
                f == 5 && w == 2 -> d.routeId = r.str()
                f == 4 && w == 0 -> d.rel = r.varint().toInt()
            }
        }
        return d
    }

    private fun vehDesc(r: R): Pair<String, String> {
        var id = ""; var label = ""
        fields(r) { f, w ->
            when {
                f == 1 && w == 2 -> id = r.str()
                f == 2 && w == 2 -> label = r.str()
            }
        }
        return id to label
    }

    private fun event(r: R): Pair<Int?, Long?> {
        var delay: Int? = null; var time: Long? = null
        fields(r) { f, w ->
            when {
                f == 1 && w == 0 -> delay = r.varint().toInt()
                f == 2 && w == 0 -> time = r.varint()
            }
        }
        return delay to time
    }

    private fun stopUpd(r: R): StopUpd {
        var seq = -1; var stop = ""; var arr: Pair<Int?, Long?> = null to null; var dep: Pair<Int?, Long?> = null to null; var rel = 0
        fields(r) { f, w ->
            when {
                f == 1 && w == 0 -> seq = r.varint().toInt()
                f == 2 && w == 2 -> arr = event(r.sub())
                f == 3 && w == 2 -> dep = event(r.sub())
                f == 4 && w == 2 -> stop = r.str()
                f == 5 && w == 0 -> rel = r.varint().toInt()
            }
        }
        return StopUpd(seq, stop, arr.first, arr.second, dep.first, dep.second, rel == 1)
    }

    private fun tripUpdate(r: R): TripUpd {
        var d = Desc(); var veh = "" to ""; var delay: Int? = null; var ts = 0L
        val stops = ArrayList<StopUpd>()
        fields(r) { f, w ->
            when {
                f == 1 && w == 2 -> d = trip(r.sub())
                f == 2 && w == 2 -> stops += stopUpd(r.sub())
                f == 3 && w == 2 -> veh = vehDesc(r.sub())
                f == 4 && w == 0 -> ts = r.varint()
                f == 5 && w == 0 -> delay = r.varint().toInt()
            }
        }
        return TripUpd(d.tripId, d.routeId, veh.first, veh.second, delay, ts, stops.sortedBy { it.seq }, d.rel == 3)
    }

    private fun vehicle(r: R): Vehicle {
        var d = Desc(); var veh = "" to ""; var lat = 0.0; var lon = 0.0; var bearing = 0f; var speed = 0f
        var seq = -1; var status = 2; var ts = 0L; var stop = ""
        fields(r) { f, w ->
            when {
                f == 1 && w == 2 -> d = trip(r.sub())
                f == 2 && w == 2 -> {
                    val pr = r.sub()
                    fields(pr) { pf, pw ->
                        when {
                            pf == 1 && pw == 5 -> lat = java.lang.Float.intBitsToFloat(pr.fixed32()).toDouble()
                            pf == 2 && pw == 5 -> lon = java.lang.Float.intBitsToFloat(pr.fixed32()).toDouble()
                            pf == 3 && pw == 5 -> bearing = java.lang.Float.intBitsToFloat(pr.fixed32())
                            pf == 5 && pw == 5 -> speed = java.lang.Float.intBitsToFloat(pr.fixed32())
                            pf == 4 && pw == 1 -> pr.fixed64()
                        }
                    }
                }
                f == 3 && w == 0 -> seq = r.varint().toInt()
                f == 4 && w == 0 -> status = r.varint().toInt()
                f == 5 && w == 0 -> ts = r.varint()
                f == 7 && w == 2 -> stop = r.str()
                f == 8 && w == 2 -> veh = vehDesc(r.sub())
            }
        }
        return Vehicle(d.tripId, d.routeId, veh.first, veh.second, lat, lon, bearing, speed, seq, stop, status, ts)
    }

    /** Dekoduje FeedMessage (trip_updates.pb, vehicle_positions.pb albo połączony feeds.pb). */
    fun parse(bytes: ByteArray): Feed {
        val r = R(bytes, 0, bytes.size)
        var ts = 0L
        val trips = HashMap<String, TripUpd>()
        val vehicles = HashMap<String, Vehicle>()
        fields(r) { f, w ->
            when {
                f == 1 && w == 2 -> {
                    val h = r.sub()
                    fields(h) { hf, hw -> if (hf == 3 && hw == 0) ts = h.varint() }
                }
                f == 2 && w == 2 -> {
                    val e = r.sub()
                    fields(e) { ef, ew ->
                        when {
                            ef == 3 && ew == 2 -> tripUpdate(e.sub()).let { if (it.tripId.isNotEmpty()) trips[it.tripId] = it }
                            ef == 4 && ew == 2 -> vehicle(e.sub()).let { if (it.tripId.isNotEmpty()) vehicles[it.tripId] = it }
                        }
                    }
                }
            }
        }
        return Feed(ts, trips, vehicles)
    }
}
