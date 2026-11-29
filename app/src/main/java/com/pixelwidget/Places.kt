package com.pixelwidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Miejsca dla wyszukiwarki połączeń: moja lokalizacja, przystanki (z rozkładu, offline),
 * adresy i miejsca (OpenStreetMap przez Photon, gdy jest internet), ulubione i ostatnie.
 */
object Places {
    const val MY = "my"
    const val STOP = "stop"
    const val ADDR = "addr"

    /** [kind]: MY / STOP / ADDR; [label] — np. „Dom”, gdy zapisane w ulubionych. */
    class Place(val kind: String, val name: String, val sub: String, val lat: Double, val lon: Double, val label: String = "") {
        val isMy get() = kind == MY
        val title get() = if (label.isNotEmpty()) label else name
        fun toJson(): JSONObject = JSONObject().put("k", kind).put("n", name).put("s", sub).put("la", lat).put("lo", lon).put("l", label)
        fun same(o: Place) = kind == o.kind && (isMy || (name == o.name && Math.abs(lat - o.lat) < 1e-4 && Math.abs(lon - o.lon) < 1e-4))
        fun withLabel(l: String) = Place(kind, name, sub, lat, lon, l)
        companion object {
            fun fromJson(o: JSONObject) = Place(o.optString("k"), o.optString("n"), o.optString("s"), o.optDouble("la"), o.optDouble("lo"), o.optString("l"))
            fun my() = Place(MY, "Moja lokalizacja", "", 0.0, 0.0)
        }
    }

    private const val PREFS = "pixelwidget_places"
    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun list(ctx: Context, key: String): List<Place> = try {
        val a = JSONArray(p(ctx).getString(key, "[]"))
        List(a.length()) { Place.fromJson(a.getJSONObject(it)) }
    } catch (_: Throwable) { emptyList() }

    private fun save(ctx: Context, key: String, l: List<Place>) =
        p(ctx).edit().putString(key, JSONArray().apply { l.forEach { put(it.toJson()) } }.toString()).apply()

    fun favorites(ctx: Context) = list(ctx, "fav")
    fun recents(ctx: Context) = list(ctx, "recent")

    fun addFavorite(ctx: Context, pl: Place, label: String) {
        val l = favorites(ctx).filterNot { it.same(pl) || (label.isNotEmpty() && it.label.equals(label, true)) }
        save(ctx, "fav", l + pl.withLabel(label))
    }

    fun removeFavorite(ctx: Context, pl: Place) = save(ctx, "fav", favorites(ctx).filterNot { it.same(pl) })

    fun addRecent(ctx: Context, pl: Place) {
        if (pl.isMy) return
        val l = listOf(pl) + recents(ctx).filterNot { it.same(pl) }
        save(ctx, "recent", l.take(8))
    }

    /** Ostatnio wyszukiwane trasy (skąd → dokąd) do szybkiego powtórzenia. */
    fun recentRoutes(ctx: Context): List<Pair<Place, Place>> = try {
        val a = JSONArray(p(ctx).getString("routes", "[]"))
        List(a.length()) { val o = a.getJSONObject(it); Place.fromJson(o.getJSONObject("a")) to Place.fromJson(o.getJSONObject("b")) }
    } catch (_: Throwable) { emptyList() }

    fun addRecentRoute(ctx: Context, a: Place, b: Place) {
        val l = (listOf(a to b) + recentRoutes(ctx).filterNot { it.first.same(a) && it.second.same(b) }).take(5)
        p(ctx).edit().putString("routes", JSONArray().apply { l.forEach { put(JSONObject().put("a", it.first.toJson()).put("b", it.second.toJson())) } }.toString()).apply()
    }

    /** Przystanki po nazwie (offline, z rozkładu): jedna pozycja na nazwę, punkt = środek słupków. */
    fun stops(ctx: Context, q: String): List<Place> = Ztm.search(ctx, q).take(12).map { (name, pl) ->
        val lines = pl.flatMap { it.lines.split(", ") }.filter { it.isNotBlank() }.distinct().sortedWith(Ztm.lineOrder)
        Place(STOP, name, if (lines.isEmpty()) "przystanek" else "przystanek · " + lines.take(10).joinToString(", ") + if (lines.size > 10) "…" else "",
            pl.map { it.lat }.average(), pl.map { it.lon }.average())
    }

    // okolice Poznania (zasięg ZTM z gminami ościennymi)
    private const val BBOX = "16.55,52.22,17.30,52.62"

    /**
     * Adresy i miejsca z OpenStreetMap (Photon, komoot). Wywoływać poza wątkiem UI, z opóźnieniem po wpisaniu
     * (szanujemy zasady fair use: bez zapytań przy każdej literze).
     */
    fun addresses(q: String, nearLat: Double?, nearLon: Double?): List<Place> {
        if (q.trim().length < 3) return emptyList()
        val sb = StringBuilder("https://photon.komoot.io/api/?limit=8&lang=default&bbox=").append(BBOX)
            .append("&q=").append(URLEncoder.encode(q.trim(), "UTF-8"))
        if (nearLat != null && nearLon != null && nearLat != 0.0) sb.append("&lat=").append(nearLat).append("&lon=").append(nearLon)
        val c = URL(sb.toString()).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", NetFacts.UA)
        return try {
            if (c.responseCode !in 200..299) return emptyList()
            val js = JSONObject(c.inputStream.bufferedReader().readText())
            val f = js.optJSONArray("features") ?: return emptyList()
            val out = ArrayList<Place>()
            for (i in 0 until f.length()) {
                val o = f.getJSONObject(i)
                val pr = o.optJSONObject("properties") ?: continue
                val co = o.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
                val lon = co.optDouble(0); val lat = co.optDouble(1)
                // przystanki mamy własne (dokładniejsze, z liniami)
                if (pr.optString("osm_value") in setOf("bus_stop", "tram_stop", "platform", "stop_position")) continue
                val street = pr.optString("street"); val hn = pr.optString("housenumber")
                val nm = pr.optString("name")
                val title = when {
                    nm.isNotEmpty() && street.isNotEmpty() -> nm
                    nm.isNotEmpty() -> nm
                    street.isNotEmpty() -> street + (if (hn.isNotEmpty()) " $hn" else "")
                    else -> continue
                }
                val subParts = ArrayList<String>()
                if (nm.isNotEmpty() && street.isNotEmpty()) subParts += street + (if (hn.isNotEmpty()) " $hn" else "")
                pr.optString("district").takeIf { it.isNotEmpty() }?.let { subParts += it }
                (pr.optString("city").ifEmpty { pr.optString("locality") }).takeIf { it.isNotEmpty() }?.let { subParts += it }
                val pl = Place(ADDR, title, subParts.distinct().joinToString(", "), lat, lon)
                if (out.none { it.name == pl.name && it.sub == pl.sub }) out += pl
            }
            out
        } catch (_: Throwable) {
            emptyList()
        } finally {
            c.disconnect()
        }
    }

    /** Link do Google Maps z trasą komunikacją miejską (bez filtrów — Google ich nie przyjmuje w linku). */
    fun googleMapsUrl(from: Place?, to: Place): String {
        val sb = StringBuilder("https://www.google.com/maps/dir/?api=1&travelmode=transit")
        if (from != null && !from.isMy) sb.append("&origin=").append(from.lat).append(',').append(from.lon)
        sb.append("&destination=").append(to.lat).append(',').append(to.lon)
        return sb.toString()
    }
}
