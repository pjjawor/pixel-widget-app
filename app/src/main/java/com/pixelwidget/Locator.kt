package com.pixelwidget

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Automatyczna lokalizacja dla pogody: przybliżona pozycja z sieci/GPS + nazwa miejscowości. */
object Locator {

    fun allowed(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Suppress("MissingPermission")
    private fun bestLast(lm: LocationManager): Location? {
        var best: Location? = null
        for (prov in listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            val l = try { lm.getLastKnownLocation(prov) } catch (_: Throwable) { null } ?: continue
            if (best == null || l.time > best.time) best = l
        }
        return best
    }

    /** Pobiera pozycję (wywoływać poza wątkiem UI). Zwraca true, gdy lokalizacja się zmieniła. */
    @Suppress("MissingPermission")
    fun update(ctx: Context, cfg: Config, fresh: Boolean): Boolean {
        if (!cfg.autoLocation || !allowed(ctx)) return false
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        var loc = bestLast(lm)
        val old = loc == null || System.currentTimeMillis() - loc.time > 30 * 60 * 1000L
        if ((fresh || old) && Build.VERSION.SDK_INT >= 30) {
            val prov = when {
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                else -> null
            }
            if (prov != null) {
                val latch = CountDownLatch(1)
                var got: Location? = null
                try {
                    lm.getCurrentLocation(prov, null, ctx.mainExecutor) { l -> got = l; latch.countDown() }
                    latch.await(12, TimeUnit.SECONDS)
                } catch (_: Throwable) {
                }
                if (got != null) loc = got
            }
        }
        if (loc == null) return false
        val moved = FloatArray(1)
        Location.distanceBetween(cfg.lat, cfg.lon, loc.latitude, loc.longitude, moved)
        if (moved[0] < 1500f && cfg.city.isNotEmpty() && !fresh) return false
        val name = placeName(ctx, loc.latitude, loc.longitude)
        cfg.lat = Math.round(loc.latitude * 10000.0) / 10000.0
        cfg.lon = Math.round(loc.longitude * 10000.0) / 10000.0
        if (name != null) cfg.city = name
        else if (moved[0] >= 1500f) cfg.city = String.format(Locale.US, "%.2f, %.2f", cfg.lat, cfg.lon)
        cfg.saveGlobal(ctx)
        return true
    }

    @Suppress("DEPRECATION")
    private fun placeName(ctx: Context, lat: Double, lon: Double): String? {
        try {
            if (Geocoder.isPresent()) {
                val a = Geocoder(ctx, Locale("pl", "PL")).getFromLocation(lat, lon, 1)?.firstOrNull()
                val n = a?.locality ?: a?.subAdminArea ?: a?.adminArea
                if (!n.isNullOrBlank()) return n
            }
        } catch (_: Throwable) {
        }
        // zapas: darmowe odwrotne geokodowanie bez klucza
        return try {
            val c = URL("https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=$lat&longitude=$lon&localityLanguage=pl")
                .openConnection() as HttpURLConnection
            c.connectTimeout = 10000
            c.readTimeout = 10000
            val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            c.disconnect()
            o.optString("city").ifBlank { o.optString("locality") }.ifBlank { null }
        } catch (_: Throwable) {
            null
        }
    }
}
