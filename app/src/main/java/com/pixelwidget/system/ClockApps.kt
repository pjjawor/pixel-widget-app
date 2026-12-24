package com.pixelwidget.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock

/** Aplikacje zegara, które można wybrać jako cel kliknięcia godziny. */
object ClockApps {
    val KNOWN_PACKAGES = listOf(
        "com.android.deskclock",            // Xiaomi/AOSP
        "com.google.android.deskclock",      // Google
        "com.sec.android.app.clockpackage",  // Samsung
        "com.oneplus.deskclock",
        "com.coloros.alarmclock",
        "com.huawei.deskclock",
    )

    /** Zainstalowane aplikacje zegara: (pakiet, nazwa). */
    fun installed(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val pkgs = LinkedHashSet<String>()
        try {
            pm.queryIntentActivities(Intent(AlarmClock.ACTION_SHOW_ALARMS), 0).forEach { pkgs.add(it.activityInfo.packageName) }
        } catch (_: Throwable) {
        }
        KNOWN_PACKAGES.forEach { if (pm.getLaunchIntentForPackage(it) != null) pkgs.add(it) }
        return pkgs.mapNotNull { pkg ->
            try {
                pkg to pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
        }
    }
}
