package com.pixelwidget.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Dokładna pozycja „tu i teraz” (do przystanków w pobliżu i wyszukiwarki): GPS + sieć jednocześnie,
 * kończymy, gdy dokładność wystarczy albo minie czas. Pogoda dalej używa przybliżonej [Locator].
 */
object GeoFix {
    class Fix(val lat: Double, val lon: Double, val accuracy: Float, val time: Long)

    @Volatile var last: Fix? = null
        private set

    private const val PREFS = "pixelwidget_geo"

    private fun remember(ctx: Context, f: Fix): Fix {
        last = f
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("lat", f.lat.toString()).putString("lon", f.lon.toString()).putFloat("acc", f.accuracy).putLong("t", f.time).apply()
        return f
    }

    /** Ostatnia zapisana dokładna pozycja (także po restarcie aplikacji) — dla widgetu „w pobliżu”. */
    fun saved(ctx: Context, maxAgeMs: Long): Fix? {
        last?.let { if (System.currentTimeMillis() - it.time < maxAgeMs) return it }
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val t = p.getLong("t", 0L)
        if (t == 0L || System.currentTimeMillis() - t > maxAgeMs) return null
        val la = p.getString("lat", null)?.toDoubleOrNull() ?: return null
        val lo = p.getString("lon", null)?.toDoubleOrNull() ?: return null
        return Fix(la, lo, p.getFloat("acc", 50f), t).also { last = it }
    }

    fun precise(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun allowed(ctx: Context) = precise(ctx) ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Ostatnia znana pozycja, jeśli świeża i dokładna — bez czekania. */
    @Suppress("MissingPermission")
    fun quick(ctx: Context, maxAgeMs: Long = 90_000L, maxAcc: Float = 80f): Fix? {
        last?.let { if (System.currentTimeMillis() - it.time < maxAgeMs && it.accuracy <= maxAcc) return it }
        if (!allowed(ctx)) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        var best: Location? = null
        for (p in listOf(LocationManager.GPS_PROVIDER, "fused", LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            val l = try { lm.getLastKnownLocation(p) } catch (_: Throwable) { null } ?: continue
            if (System.currentTimeMillis() - l.time > maxAgeMs) continue
            if (best == null || l.accuracy < best.accuracy) best = l
        }
        return best?.takeIf { it.accuracy <= maxAcc }?.let { remember(ctx, Fix(it.latitude, it.longitude, it.accuracy, it.time)) }
    }

    /**
     * Świeża pozycja (blokuje — wywoływać poza wątkiem UI). Kończy, gdy dokładność ≤ [goodAcc] m
     * albo po [timeoutMs]; zwraca najlepszą zebraną (lub ostatnią znaną).
     */
    @Suppress("MissingPermission", "DEPRECATION")
    fun fresh(ctx: Context, timeoutMs: Long = 9000L, goodAcc: Float = 35f): Fix? {
        if (!allowed(ctx)) return null
        quick(ctx, 30_000L, goodAcc)?.let { return it }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val provs = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            try { lm.isProviderEnabled(it) && (it != LocationManager.GPS_PROVIDER || precise(ctx)) } catch (_: Throwable) { false }
        }
        var best: Location? = null
        val done = CountDownLatch(1)
        val l = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                synchronized(this) { if (best == null || loc.accuracy < best!!.accuracy) best = loc }
                if (loc.accuracy <= goodAcc) done.countDown()
            }
            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}
            @Deprecated("API < 29") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        try {
            for (p in provs) lm.requestLocationUpdates(p, 0L, 0f, l, Looper.getMainLooper())
            if (provs.isNotEmpty()) done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
        } finally {
            try { lm.removeUpdates(l) } catch (_: Throwable) {}
        }
        val b = best ?: return quick(ctx, 10 * 60_000L, 2000f)
        return remember(ctx, Fix(b.latitude, b.longitude, b.accuracy, System.currentTimeMillis()))
    }

    fun gpsOff(ctx: Context): Boolean {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return true
        return try { !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) && !lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) } catch (_: Throwable) { true }
    }
}
