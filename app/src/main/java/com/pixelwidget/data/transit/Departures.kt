package com.pixelwidget.data.transit

import android.content.Context

/** Najbliższe odjazdy z wybranych przystanków: rozkład + opóźnienia na żywo. */
object Departures {
    /** Do diagnostyki: co wiemy o kursie (rozkład wokół przystanku, aktualizacje na żywo, pojazd). */
    fun debugTrip(ctx: Context, d: Ztm.Departure): String {
        val t = d.trip
        val sb = StringBuilder()
        val from = maxOf(0, d.stopIdx - 2); val to = minOf(t.stops.size - 1, d.stopIdx + 1)
        sb.append("rozkład[").append((from..to).joinToString(" ") { "${t.seqs[it]}:${t.stops[it]}@${t.times[it] / 3600}:${"%02d".format(t.times[it] / 60 % 60)}" }).append("] ")
        sb.append("sched=").append(android.text.format.DateFormat.format("HH:mm", d.sched)).append(" ")
        val u = LiveData.trips?.trips?.get(t.id)
        if (u != null) sb.append("rt[delay=${u.delay} ").append(u.stops.joinToString(" ") { "${it.seq}:${it.stopId} aD=${it.arrDelay} aT=${it.arrTime?.let { x -> android.text.format.DateFormat.format("HH:mm:ss", x * 1000) }} dD=${it.depDelay} dT=${it.depTime?.let { x -> android.text.format.DateFormat.format("HH:mm:ss", x * 1000) }}" }).append("] ")
        val v = LiveData.positions?.vehicles?.get(t.id)
        if (v != null) sb.append("veh[seq=${v.stopSeq} stop=${v.stopId} st=${v.status} ts=${android.text.format.DateFormat.format("HH:mm:ss", v.ts * 1000)}]")
        return sb.toString()
    }

    /** Najbliższe odjazdy z grupy przystanków (z uwzględnieniem opóźnień na żywo). */
    fun next(ctx: Context, g: Ztm.Group, now: Long, limit: Int = 8, horizonMin: Int = 120): List<Ztm.Departure> {
        val idx = Timetable.index(ctx) ?: return emptyList()
        val stopSet = g.stopIds.toHashSet()
        val feed = LiveData.trips
        val vf = LiveData.positions
        val out = ArrayList<Ztm.Departure>()
        val allDays = idx.services.values.flatten().toHashSet()
        for (back in 0..1) {
            val (realDate, start) = ServiceDay.dayStart(now, back)
            val date = if (realDate in allDays || allDays.isEmpty()) realDate else ServiceDay.sameWeekday(realDate, allDays)
            for (t in idx.trips) {
                if (g.lines.isNotEmpty() && t.line !in g.lines) continue
                val days = idx.services[t.service] ?: continue
                if (date !in days) continue
                for (i in 0 until t.stops.size - 1) {   // z ostatniego przystanku nie ma odjazdu
                    if (t.stops[i] !in stopSet) continue
                    val sched = start + t.times[i] * 1000L
                    if (sched < now - 30 * 60_000L || sched > now + horizonMin * 60_000L) continue
                    val u = feed?.trips?.get(t.id)
                    val v = vf?.vehicles?.get(t.id)
                    // pojazd już minął ten przystanek (jedzie do dalszego) — tego odjazdu nie pokazujemy
                    if (v != null && v.stopSeq >= 0 && v.stopSeq > t.seqs[i]) continue
                    if (v == null && u != null && u.stops.isNotEmpty() && u.stops.first().seq > t.seqs[i]) continue
                    val (time, delay) = LiveData.predict(t, i, start, u)
                    if (time < now - 45_000L) continue
                    out += Ztm.Departure(t, t.stops[i], i, sched, time, delay, u != null && delay != null, v, u?.canceled == true)
                }
            }
        }
        return out.sortedBy { it.time }.distinctBy { it.trip.id + it.stopIdx }.take(limit)
    }

    /** Ile przystanków i metrów dzieli pojazd od przystanku odjazdu. */
    fun approach(ctx: Context, d: Ztm.Departure): Pair<Int, Double>? {
        val v = d.vehicle ?: return null
        val st = Timetable.stops(ctx)
        val vi = d.trip.seqs.indexOfFirst { it >= v.stopSeq }.let { if (it < 0) d.trip.stops.indexOf(v.stopId) else it }
        if (vi < 0) return null
        val n = d.stopIdx - vi
        if (n < 0) return null
        var m = 0.0
        var lat = v.lat; var lon = v.lon
        for (k in vi..d.stopIdx) {
            val s = st[d.trip.stops[k]] ?: continue
            m += Geo.dist(lat, lon, s.lat, s.lon)
            lat = s.lat; lon = s.lon
        }
        return n to m
    }
}
