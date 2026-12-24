package com.pixelwidget.data.transit

import android.content.Context
import com.pixelwidget.core.Text
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** Rozkład zapisany w telefonie: spis przystanków, kursy wybranych przystanków i cała sieć dla wyszukiwarki. */
object Timetable {
    internal fun dir(ctx: Context) = File(ctx.filesDir, "ztm").apply { mkdirs() }

    internal fun zipFile(ctx: Context) = File(dir(ctx), "gtfs.zip")

    /** Paczka, która zacznie obowiązywać w przyszłości (ZTM publikuje je z wyprzedzeniem). */
    internal fun nextZipFile(ctx: Context) = File(dir(ctx), "gtfs_next.zip")

    private fun stopsFile(ctx: Context) = File(dir(ctx), "stops.bin")

    private fun indexFile(ctx: Context) = File(dir(ctx), "index.bin")

    /** Cała sieć (wszystkie kursy) dla wyszukiwarki połączeń. */
    private fun netFile(ctx: Context) = File(dir(ctx), "net.bin")

    fun isDownloaded(ctx: Context) = stopsFile(ctx).exists()

    fun info(ctx: Context): String {
        val at = ZtmPrefs.of(ctx).getLong("staticAt", 0L)
        return if (at == 0L) "rozkład nie pobrany" else "rozkład z " + android.text.format.DateFormat.format("d.MM HH:mm", at) +
            (ZtmPrefs.of(ctx).getString("staticErr", null)?.let { " (ostatni błąd: $it)" } ?: "")
    }

    @Volatile private var cachedStops: Map<String, Ztm.Stop>? = null
    @Volatile private var cachedNet: TransitNet? = null

    fun hasNetwork(ctx: Context) = netFile(ctx).exists()

    /** Sieć, jeśli już wczytana (bez czytania pliku — bezpieczne w wątku UI). */
    fun networkInMemory(): TransitNet? = cachedNet

    /** Tylko testy: sieć zbudowana w pamięci. */
    fun setNetworkForTest(net: TransitNet?) { cachedNet = net }

    /** Sieć do wyszukiwania połączeń (wczytywana raz, ok. 5 MB). Wywoływać poza wątkiem UI. */
    fun network(ctx: Context): TransitNet? {
        cachedNet?.let { return it }
        val f = netFile(ctx)
        if (!f.exists()) return null
        return try { NetBuilder.read(f.readBytes()).also { cachedNet = it } } catch (_: Throwable) { null }
    }

    @Volatile private var cachedIndex: Ztm.Index? = null

    fun stops(ctx: Context): Map<String, Ztm.Stop> {
        cachedStops?.let { return it }
        val f = stopsFile(ctx)
        if (!f.exists()) return emptyMap()
        return try {
            DataInputStream(f.inputStream().buffered()).use { i ->
                val n = i.readInt()
                val m = LinkedHashMap<String, Ztm.Stop>(n * 2)
                repeat(n) {
                    val s = Ztm.Stop(i.readUTF(), i.readUTF(), i.readUTF(), i.readDouble(), i.readDouble(), i.readUTF(), i.readUTF())
                    m[s.id] = s
                }
                m
            }.also { cachedStops = it }
        } catch (_: Throwable) { emptyMap() }
    }

    fun index(ctx: Context): Ztm.Index? {
        cachedIndex?.let { return it }
        val f = indexFile(ctx)
        if (!f.exists()) return null
        return try {
            DataInputStream(f.inputStream().buffered()).use { i ->
                val feedEnd = i.readInt()
                val sel = HashSet<String>(); repeat(i.readInt()) { sel += i.readUTF() }
                val svc = HashMap<String, Set<Int>>()
                repeat(i.readInt()) { val id = i.readUTF(); val n = i.readInt(); svc[id] = HashSet<Int>().apply { repeat(n) { add(i.readInt()) } } }
                val trips = ArrayList<Ztm.Trip>()
                repeat(i.readInt()) {
                    val id = i.readUTF(); val line = i.readUTF(); val type = i.readInt(); val color = i.readInt(); val head = i.readUTF(); val sv = i.readUTF()
                    val n = i.readInt()
                    val st = arrayOfNulls<String>(n); val tm = IntArray(n); val sq = IntArray(n)
                    for (k in 0 until n) { st[k] = i.readUTF(); tm[k] = i.readInt(); sq[k] = i.readInt() }
                    @Suppress("UNCHECKED_CAST")
                    trips += Ztm.Trip(id, line, type, color, head, sv, st as Array<String>, tm, sq)
                }
                Ztm.Index(ZtmPrefs.of(ctx).getLong("staticAt", 0L), feedEnd, stops(ctx), trips, svc, sel)
            }.also { cachedIndex = it }
        } catch (_: Throwable) { null }
    }

    /** Wyszukiwanie przystanków po nazwie: nazwa → słupki. */
    fun search(ctx: Context, q: String): List<Pair<String, List<Ztm.Stop>>> {
        val n = Text.plain(q)
        if (n.length < 2) return emptyList()
        return stops(ctx).values.filter { Text.plain(it.name).contains(n) && it.lines.isNotEmpty() }
            .groupBy { it.name }.entries
            .sortedWith(compareBy({ !Text.plain(it.key).startsWith(n) }, { it.key }))
            .take(40).map { it.key to it.value.sortedBy { s -> s.code } }
    }

    /** Najbliższe przystanki (nazwa → słupki) względem punktu. */
    fun nearby(ctx: Context, lat: Double, lon: Double): List<Pair<String, List<Ztm.Stop>>> =
        stops(ctx).values.filter { it.lines.isNotEmpty() }.sortedBy { Geo.dist(lat, lon, it.lat, it.lon) }.take(40)
            .groupBy { it.name }.entries.take(10).map { it.key to it.value }

    // ---------- zapis (wołany po imporcie paczki) ----------

    internal fun saveNetwork(ctx: Context, net: TransitNet) {
        val tmp = File(dir(ctx), "net.tmp")
        tmp.outputStream().use { NetBuilder.write(net, it) }
        netFile(ctx).delete(); tmp.renameTo(netFile(ctx))
        cachedNet = null
    }

    internal fun saveStops(ctx: Context, stops: List<Ztm.Stop>) {
        DataOutputStream(stopsFile(ctx).outputStream().buffered()).use { o ->
            o.writeInt(stops.size)
            for (s in stops) {
                o.writeUTF(s.id); o.writeUTF(s.code); o.writeUTF(s.name); o.writeDouble(s.lat); o.writeDouble(s.lon); o.writeUTF(s.lines); o.writeUTF(s.dirs)
            }
        }
        cachedStops = null
        cachedIndex = null
    }

    internal fun saveIndex(ctx: Context, feedEnd: Int, selected: Set<String>, services: Map<String, Set<Int>>, trips: List<Ztm.Trip>) {
        DataOutputStream(indexFile(ctx).outputStream().buffered()).use { o ->
            o.writeInt(feedEnd)
            o.writeInt(selected.size); selected.forEach { o.writeUTF(it) }
            o.writeInt(services.size)
            for ((id, days) in services) { o.writeUTF(id); o.writeInt(days.size); days.forEach { o.writeInt(it) } }
            o.writeInt(trips.size)
            for (t in trips) {
                o.writeUTF(t.id); o.writeUTF(t.line); o.writeInt(t.type); o.writeInt(t.color); o.writeUTF(t.head); o.writeUTF(t.service)
                o.writeInt(t.stops.size)
                for (i in t.stops.indices) { o.writeUTF(t.stops[i]); o.writeInt(t.times[i]); o.writeInt(t.seqs[i]) }
            }
        }
        cachedIndex = null
    }
}
