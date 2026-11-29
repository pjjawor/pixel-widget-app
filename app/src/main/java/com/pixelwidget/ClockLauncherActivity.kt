package com.pixelwidget

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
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

/** Niewidoczna aktywność: otwiera aplikację zegara (budziki / stoper / minutnik). */
class ClockLauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openClock()
        finish()
    }

    private fun launch(pkg: String): Boolean {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun openClock() {
        // 0) aplikacja wybrana w ustawieniach widgetu
        val chosen = Config.load(this).clockApp
        if (chosen.isNotEmpty() && launch(chosen)) return
        // 1) standardowa akcja Androida: lista budzików
        try {
            startActivity(Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
        // 2) znane pakiety aplikacji zegara
        for (pkg in ClockApps.KNOWN_PACKAGES) if (launch(pkg)) return
    }
}
