package com.pixelwidget.data.device

import android.app.ActivityManager
import android.content.Context

/**
 * Czy proces innej aplikacji żyje. System ma funkcję stanu procesu przeznaczoną dla aplikacji z dostępem do danych
 * o użyciu (ActivityManager.getPackageImportance). To funkcja systemowa — na części telefonów Android nie udostępnia
 * jej zwykłym aplikacjom. Pytamy raz zwykłym wywołaniem; jeśli system odmówi, uznajemy to i strażnik korzysta
 * z innych sygnałów (wymuszone zatrzymanie, stałe powiadomienie, restart telefonu) oraz odświeżania co 30 min.
 *
 * Zwraca stan w skali ActivityManager.PROCESS_STATE_* ([GONE] = proces nie istnieje) albo null, gdy nie da się sprawdzić.
 */
object ProcState {
    const val GONE = 20
    const val CACHED = 16           // od tego progu: proces tylko „uśpiony” w pamięci

    @Volatile var method: String = "jeszcze nie sprawdzano"; private set
    @Volatile private var unavailable = false

    /** Podmiana w testach (null = prawdziwy system). */
    @Volatile var testOverride: ((String) -> Int?)? = null

    fun state(ctx: Context, pkg: String): Int? {
        testOverride?.let { method = "test"; return it(pkg) }
        if (!PhoneStats.usageAllowed(ctx)) { method = "brak dostępu do danych o użyciu"; return null }
        if (unavailable) return null
        return try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val m = ActivityManager::class.java.getMethod("getPackageImportance", String::class.java)
            val imp = m.invoke(am, pkg) as Int
            method = "stan procesu z systemu"
            fromImportance(imp)
        } catch (t: Throwable) {
            val e = t.cause ?: t
            method = "system nie udostępnia (${e.javaClass.simpleName})"
            if (e !is SecurityException) unavailable = true   // brak funkcji: nie pytaj co chwilę
            null
        }
    }

    /** Opis stanu po polsku. */
    fun describe(st: Int): String = when {
        st >= GONE -> "proces nie działa"
        st <= 1 -> "proces systemowy"
        st == 2 -> "otwarta na ekranie"
        st <= 5 -> "usługa w tle działa"
        st <= 15 -> "działa w tle"
        else -> "uśpiona w pamięci"
    }

    private fun fromImportance(imp: Int): Int = when {
        imp >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE -> GONE
        imp >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> 17
        imp >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> 10
        imp >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> 6
        imp >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> 4
        else -> 2
    }

    /** Do testów. */
    fun reset() { unavailable = false; method = "jeszcze nie sprawdzano" }
}
