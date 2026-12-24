package com.pixelwidget.system

import android.content.Context
import com.pixelwidget.widget.GuardWidget
import org.json.JSONArray

/** Ustawienia strażnika i lista pilnowanych aplikacji. */
object GuardPrefs {
    /** "auto" = uruchamiaj sam, "notify" = tylko powiadomienie */
    fun mode(ctx: Context) = AppGuard.p(ctx).getString("mode", "auto")!!

    fun modulesOn(ctx: Context) = AppGuard.p(ctx).getBoolean("modules", true)

    fun setModulesOn(ctx: Context, on: Boolean) = AppGuard.p(ctx).edit().putBoolean("modules", on).apply()

    fun setMode(ctx: Context, m: String) = AppGuard.p(ctx).edit().putString("mode", m).apply()

    /** Gdy przy zgaszonym ekranie się nie uda: uruchom zaraz po odblokowaniu (krótkie mignięcie). */
    /** Zamknięta (np. przesunięciem z ostatnich), a ty jesteś na ekranie głównym → uruchom od razu i wróć. */
    fun homeNow(ctx: Context) = AppGuard.p(ctx).getBoolean("homeNow", true)

    fun setHomeNow(ctx: Context, on: Boolean) = AppGuard.p(ctx).edit().putBoolean("homeNow", on).apply()

    fun unlockFallback(ctx: Context) = AppGuard.p(ctx).getBoolean("unlockFallback", true)

    fun setUnlockFallback(ctx: Context, on: Boolean) = AppGuard.p(ctx).edit().putBoolean("unlockFallback", on).apply()

    fun watched(ctx: Context): List<String> = try {
        val a = JSONArray(AppGuard.p(ctx).getString("apps", "[]"))
        (0 until a.length()).map { a.getString(it) }
    } catch (_: Throwable) { emptyList() }

    fun setWatched(ctx: Context, list: List<String>) {
        AppGuard.p(ctx).edit().putString("apps", JSONArray(list.distinct()).toString()).apply()
        AppGuard.learnFromActive(ctx)
        try { GuardWidget.refresh(ctx.applicationContext) } catch (_: Throwable) {}
    }

    /** Gdy stanu nie da się sprawdzić: odświeżanie (uruchomienie) przy zgaszonym ekranie co tyle minut. */
    fun refreshMin(ctx: Context) = AppGuard.p(ctx).getInt("refreshMin", 15)

    fun setRefreshMin(ctx: Context, m: Int) = AppGuard.p(ctx).edit().putInt("refreshMin", m).apply()

    fun refreshMs(ctx: Context) = refreshMin(ctx) * 60_000L

    fun refreshUnknown(ctx: Context) = AppGuard.p(ctx).getBoolean("refreshUnknown", true)

    fun setRefreshUnknown(ctx: Context, on: Boolean) = AppGuard.p(ctx).edit().putBoolean("refreshUnknown", on).apply()

    /**
     * Odświeżaj także wtedy, gdy system twierdzi, że aplikacja działa. Na Xiaomi proces bywa „żywy”
     * (usługa w tle zgłoszona), a aplikacja i tak nie synchronizuje — wtedy pomaga tylko ponowne uruchomienie.
     */
    fun refreshAlways(ctx: Context) = AppGuard.p(ctx).getBoolean("refreshAlways", true)

    fun setRefreshAlways(ctx: Context, on: Boolean) = AppGuard.p(ctx).edit().putBoolean("refreshAlways", on).apply()
}
