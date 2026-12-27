package com.pixelwidget.ui.settings.parts

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.LinearLayout
import com.pixelwidget.R
import com.pixelwidget.data.DataSource
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.weather.Locator
import com.pixelwidget.system.ClockApps
import com.pixelwidget.system.KeepAliveService
import com.pixelwidget.widget.WidgetTicker

/** Działanie w tle, uprawnienia i aplikacja zegara. */
class SystemPart(host: SettingsHost) : SettingsPart(host) {
    fun missingPermissions(): Int {
        var n = 0
        if (!granted(Manifest.permission.READ_CALENDAR)) n++
        if (!Locator.allowed(a)) n++
        if (NotificationAccess.declared(a) && !NotificationAccess.allowed(a)) n++
        if (!PhoneStats.usageAllowed(a)) n++
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) n++
        return n
    }

    fun clockAppPart(root: LinearLayout) {
        val apps = listOf("" to "Domyślna systemowa") + ClockApps.installed(a).map { it.first to "${it.second} (${it.first})" }
        root.addView(dropdown(apps.map { it.second }, apps.indexOfFirst { it.first == cfg.clockApp }) { cfg.clockApp = apps[it].first; host.changed() })
        root.addView(note("Wybierz, którą aplikację zegara (budziki, stoper) ma otwierać dotknięcie godziny na widgecie."))
    }

    fun backgroundPart(root: LinearLayout) {
        // działanie w tle
        root.addView(switchRow("Tryb niezawodny (usługa z małym powiadomieniem)", cfg.keepAlive) {
            cfg.keepAlive = it
            if (it) WidgetTicker.startService(a)
            else a.stopService(Intent(a, KeepAliveService::class.java))
        })
        root.addView(button("Ukryj stałe powiadomienie (usługa działa dalej)") {
            try { a.startActivity(Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, a.packageName)
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, KeepAliveService.CHANNEL)) } catch (_: Throwable) { openAppInfo() }
        })
        root.addView(note("Powiadomienie jest już ciche i zwinięte na dole listy. Po przesunięciu nie wraca. Żeby nie pojawiało się wcale: przycisk wyżej → wyłącz „Pokazuj powiadomienia”."))
        root.addView(note(
            "Widget jest wyświetlany przez launcher, więc „Wyczyść wszystko” go nie usuwa. " +
                "Xiaomi potrafi jednak uśpić aplikację, i wtedy pogoda, bateria i Mochi odświeżają się rzadziej. " +
                "Te dwa kroki temu zapobiegają:"
        ))
        root.addView(button("1. Autostart: włącz dla Pixel Widget") { openAutostart() })
        root.addView(button("2. Bateria: wybierz „Bez ograniczeń”") { openBattery() })
        root.addView(note("Godzina i data chodzą same (natywny zegar), bez kłódki. Kłódka w ostatnich aplikacjach jest opcjonalna: pomaga tylko pogodzie, Mochi i reszcie odświeżać się bez opóźnień."))
        root.addView(button("Ustawienia aplikacji w systemie") { openAppInfo() })

    }

    fun permissionsPart(root: LinearLayout) {
        // uprawnienia
        root.addView(button(check(DataSource.snapshot(a).calendarAllowed) + "Kalendarz (wydarzenia, plan dnia)") {
            ask(Manifest.permission.READ_CALENDAR, SettingsHost.REQ_CAL)
        })
        root.addView(button(check(Locator.allowed(a)) + "Lokalizacja (pogoda tam, gdzie jesteś)") {
            ask(Manifest.permission.ACCESS_COARSE_LOCATION, SettingsHost.REQ_LOC)
        })
        if (NotificationAccess.declared(a)) {
            root.addView(button(check(NotificationAccess.allowed(a)) + "Dostęp do powiadomień (muzyka, licznik, reguły powiadomień)") {
                try { a.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Throwable) { openAppInfo() }
            })
            root.addView(note("Dzięki temu panel pokazuje tytuł i okładkę z każdego odtwarzacza, a Mochi rozpoznaje ponad 1000 kapel rock/metal. Na Xiaomi pomaga też w działaniu w tle. Na Androidzie 13+ najpierw: Informacje o aplikacji → ⋮ → „Zezwól na ustawienia z ograniczeniami”."))
        } else {
            root.addView(note("Muzyka: przyciski w panelu sterują każdym odtwarzaczem, a Mochi tańczy, gdy coś gra. Tytuł (i rozpoznawanie kapel metalowych) pokazuje się dla odtwarzaczy, które go rozgłaszają. W Spotify włącz: Ustawienia → „Stan transmisji urządzenia” (Device Broadcast Status)."))
        }
        if (Build.VERSION.SDK_INT >= 29 && PhoneStats.hasStepSensor(a)) {
            root.addView(button(check(PhoneStats.stepsAllowed(a)) + "Aktywność fizyczna (kroki)") {
                ask(Manifest.permission.ACTIVITY_RECOGNITION, SettingsHost.REQ_STEPS)
            })
        }
        root.addView(button(check(PhoneStats.usageAllowed(a)) + "Dostęp do danych o użyciu (czas przed ekranem)") {
            try { a.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (_: Throwable) { openAppInfo() }
        })
        if (Build.VERSION.SDK_INT >= 33) {
            root.addView(button("Zezwól na powiadomienia (dla trybu niezawodnego)") {
                ask(Manifest.permission.POST_NOTIFICATIONS, SettingsHost.REQ_NOTIF)
            })
        }

    }

    private fun check(ok: Boolean) = if (ok) "✓ " else ""

    private fun openAppInfo() {
        a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
    }

    private fun openBattery() {
        try {
            val pm = a.getSystemService(Context.POWER_SERVICE) as PowerManager
            if (pm.isIgnoringBatteryOptimizations(a.packageName)) {
                toast("Optymalizacja baterii jest już wyłączona. Na Xiaomi sprawdź jeszcze tryb „Bez ograniczeń”.")
                openBatterySaverXiaomi()
            } else {
                a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${a.packageName}")))
            }
        } catch (_: Throwable) {
            openAppInfo()
        }
    }

    private fun openBatterySaverXiaomi() {
        val tries = listOf(
            Intent().setComponent(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"))
                .putExtra("package_name", a.packageName).putExtra("package_label", a.getString(R.string.app_name)),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")),
        )
        for (i in tries) {
            try { a.startActivity(i); return } catch (_: Throwable) {}
        }
    }

    private fun openAutostart() {
        val tries = listOf(
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent().setComponent(ComponentName("com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity")),
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")),
        )
        for (i in tries) {
            try { a.startActivity(i); return } catch (_: Throwable) {}
        }
    }
}
