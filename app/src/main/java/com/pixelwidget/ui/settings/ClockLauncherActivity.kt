package com.pixelwidget.ui.settings

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.AlarmClock
import com.pixelwidget.data.settings.Config
import com.pixelwidget.system.ClockApps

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
