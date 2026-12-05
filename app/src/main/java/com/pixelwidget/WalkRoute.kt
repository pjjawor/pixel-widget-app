package com.pixelwidget

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Prawdziwa trasa piesza (chodniki, przejścia, kładki) z OSRM — serwer pieszy FOSSGIS na danych OpenStreetMap.
 * Używana do „Wyjdź o …”: odległość w linii prostej potrafi być 2× krótsza niż droga, którą naprawdę idziesz.
 * Wyniki trzymamy w pamięci i w preferencjach (trasa dom → przystanek się nie zmienia).
 */
object WalkRoute {
    private const val PREFS = "pixelwidget_walk"
    private val mem = ConcurrentHashMap<String, Double>()

    private fun key(aLat: Double, aLon: Double, bLat: Double, bLon: Double) =
        "%.4f,%.4f;%.4f,%.4f".format(java.util.Locale.ROOT, aLat, aLon, bLat, bLon)

    /** Zapamiętana długość trasy (m) albo null — bez sieci. */
    fun cached(ctx: Context, aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double? {
        val k = key(aLat, aLon, bLat, bLon)
        mem[k]?.let { return it }
        val v = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(k, -1f)
        return if (v > 0f) v.toDouble().also { mem[k] = it } else null
    }

    /** Długość trasy pieszej w metrach (blokuje — poza wątkiem UI). null — brak sieci / błąd. */
    fun meters(ctx: Context, aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double? {
        cached(ctx, aLat, aLon, bLat, bLon)?.let { return it }
        val straight = Geo.dist(aLat, aLon, bLat, bLon)
        if (straight < 40) return straight
        val url = "https://routing.openstreetmap.de/routed-foot/route/v1/driving/" +
            "%.6f,%.6f;%.6f,%.6f?overview=false&alternatives=false&steps=false".format(java.util.Locale.ROOT, aLon, aLat, bLon, bLat)
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 4000; c.readTimeout = 5000
            c.setRequestProperty("User-Agent", ctx.packageName)
            val body = c.inputStream.bufferedReader().use { it.readText() }
            val r = JSONObject(body).optJSONArray("routes")?.optJSONObject(0) ?: return null
            val m = r.optDouble("distance", -1.0)
            // zabezpieczenie przed absurdami (np. trasa dookoła rzeki z punktu przyciągniętego do złej ulicy)
            if (m <= 0 || m > straight * 4 + 300) return null
            val k = key(aLat, aLon, bLat, bLon)
            mem[k] = m
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(k, m.toFloat()).apply()
            m
        } catch (_: Throwable) { null }
    }

    /** Czas marszu (s) po trasie z tempem [speed] m/s (+ światła na przejściach, ok. 20 s na każde 250 m). */
    fun sec(routeM: Double, speed: Double): Int = (routeM / speed + (routeM / 250.0) * 20).toInt()
}
