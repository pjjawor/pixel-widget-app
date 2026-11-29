package com.pixelwidget

import android.app.AlarmManager
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Najbliższy budzik. AlarmManager.getNextAlarmClock zwraca alarm ustawiony przez DOWOLNĄ aplikację (kalendarz
 * Xiaomi, aplikacje snu, automatyzacje, synchronizacje o północy). Bierzemy go tylko, gdy ustawiła go aplikacja
 * zegara/budzika albo aplikacja zegara wybrana w ustawieniach. Pominięte alarmy trafiają do raportu diagnostycznego.
 */
object NextAlarm {
    private val CLOCKS = setOf(
        "com.android.deskclock", "com.google.android.deskclock", "com.sec.android.app.clockpackage",
        "com.oneplus.deskclock", "com.coloros.alarmclock", "com.oplus.alarmclock", "com.huawei.deskclock",
        "com.hihonor.deskclock", "com.asus.deskclock", "com.lge.clock", "com.sonymobile.alarm", "com.motorola.timeweatherwidget",
        "com.urbandroid.sleep", "droom.sleepIfUCan", "com.alarmclock.xtreme.free", "com.simplemobiletools.clock",
        "org.fossify.clock", "com.vivo.alarmclock", "com.bbk.alarmclock", "com.transsion.deskclock",
    )

    fun get(ctx: Context): Long {
        val info = try { (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).nextAlarmClock } catch (_: Throwable) { null } ?: return 0L
        val creator = try { info.showIntent?.creatorPackage } catch (_: Throwable) { null }
        if (creator == null || isClock(ctx, creator)) return info.triggerTime
        try {
            ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit()
                .putString("alarmIgnored", creator + " " + SimpleDateFormat("d.MM HH:mm", Locale("pl", "PL")).format(Date(info.triggerTime))).apply()
        } catch (_: Throwable) {}
        return 0L
    }

    fun isClock(ctx: Context, pkg: String): Boolean {
        if (pkg in CLOCKS) return true
        val chosen = try { Config.load(ctx).clockApp.substringBefore('/') } catch (_: Throwable) { "" }
        if (chosen.isNotEmpty() && pkg == chosen) return true
        val p = pkg.lowercase(Locale.ROOT)
        return "deskclock" in p || "alarmclock" in p || p.endsWith(".clock") || ".alarm" in p
    }
}
