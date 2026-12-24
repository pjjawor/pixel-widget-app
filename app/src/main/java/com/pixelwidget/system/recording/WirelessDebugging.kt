package com.pixelwidget.system.recording

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings

/**
 * Przełącznik „Debugowanie bezprzewodowe”. Włączenie pokazuje systemowe pytanie o zgodę dla sieci Wi‑Fi,
 * dlatego wolno je włączać tylko po dotknięciu przycisku — nigdy w tle.
 */
object WirelessDebugging {
    private const val KEY = "adb_wifi_enabled"

    /** null = system nie pozwala odczytać. */
    fun isOn(ctx: Context): Boolean? = try { Settings.Global.getInt(ctx.contentResolver, KEY, 0) == 1 } catch (_: Throwable) { null }

    /** Uprawnienie nadawane przy parowaniu. */
    fun canTurnOn(ctx: Context) = ctx.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    /** Włącza; false = brak uprawnienia. Wołać wyłącznie z akcji użytkownika. */
    fun turnOn(ctx: Context): Boolean {
        if (!canTurnOn(ctx)) return false
        return try {
            Settings.Global.putInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)
            Settings.Global.putInt(ctx.contentResolver, KEY, 1)
        } catch (_: Throwable) { false }
    }
}
