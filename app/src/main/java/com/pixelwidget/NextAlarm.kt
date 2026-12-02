package com.pixelwidget

import android.app.AlarmManager
import android.content.Context
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Najbliższy budzik. AlarmManager.getNextAlarmClock zwraca alarm ustawiony przez DOWOLNĄ aplikację (kalendarz
 * Xiaomi, aplikacje snu, automatyzacje, synchronizacje o północy). Bierzemy go tylko, gdy ustawiła go aplikacja
 * zegara/budzika albo aplikacja zegara wybrana w ustawieniach. Pominięte alarmy trafiają do raportu diagnostycznego.
 *
 * Zegar Xiaomi/POCO (HyperOS, MIUI) zgłasza systemowi budzik o godzinę wcześniej niż naprawdę dzwoni, gdy do
 * dzwonka zostało ponad godzinę (budzi wtedy telefon zawczasu) — i tę samą, za wczesną godzinę wpisuje do
 * „next_alarm_formatted”. Gdy wczesne budzenie minie, zgłasza już prawdziwą godzinę. Dlatego na Xiaomi:
 *  - zgłoszona godzina dalej niż za godzinę → to wczesne budzenie, budzik dzwoni godzinę później;
 *  - zgłoszona godzina = poprzednie wczesne budzenie + 1 h → wczesne budzenie minęło, to prawdziwa godzina;
 *  - inaczej (budzik ustawiony na najbliższą godzinę) → prawdziwa.
 * Na innych telefonach godzinę poprawiamy według „next_alarm_formatted”.
 */
object NextAlarm {
    private val CLOCKS = setOf(
        "com.android.deskclock", "com.google.android.deskclock", "com.sec.android.app.clockpackage",
        "com.oneplus.deskclock", "com.coloros.alarmclock", "com.oplus.alarmclock", "com.huawei.deskclock",
        "com.hihonor.deskclock", "com.asus.deskclock", "com.lge.clock", "com.sonymobile.alarm", "com.motorola.timeweatherwidget",
        "com.urbandroid.sleep", "droom.sleepIfUCan", "com.alarmclock.xtreme.free", "com.simplemobiletools.clock",
        "org.fossify.clock", "com.vivo.alarmclock", "com.bbk.alarmclock", "com.transsion.deskclock",
    )

    /** Ostatnie odczyty (do ekranu diagnostyki): co podał system, co podał zegar, co pokazujemy. */
    @Volatile var lastInfo: String = ""

    fun get(ctx: Context): Long {
        val info = try { (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).nextAlarmClock } catch (_: Throwable) { null }
        if (info == null) { lastInfo = "brak budzika"; return 0L }
        val creator = try { info.showIntent?.creatorPackage } catch (_: Throwable) { null }
        if (creator != null && !isClock(ctx, creator)) {
            try {
                ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit()
                    .putString("alarmIgnored", creator + " " + SimpleDateFormat("d.MM HH:mm", Locale("pl", "PL")).format(Date(info.triggerTime))).apply()
            } catch (_: Throwable) {}
            lastInfo = "pominięty alarm aplikacji $creator"
            return 0L
        }
        val formatted = try { Settings.System.getString(ctx.contentResolver, "next_alarm_formatted") } catch (_: Throwable) { null }
        val xiaomi = isXiaomi() && (creator == null || creator == "com.android.deskclock")
        val fixed = if (xiaomi) xiaomiFix(ctx, info.triggerTime) else correct(info.triggerTime, formatted)
        val f = SimpleDateFormat("EEE d.MM HH:mm", Locale("pl", "PL"))
        lastInfo = "system: ${f.format(Date(info.triggerTime))} (${creator ?: "?"}), zegar: ${formatted ?: "—"}, pokazuję: ${f.format(Date(fixed))}" +
            if (xiaomi) " (poprawka Xiaomi${if (fixed != info.triggerTime) " +1 h" else ", bez zmian"})" else ""
        return fixed
    }

    private fun isXiaomi(): Boolean {
        val m = (android.os.Build.MANUFACTURER + " " + android.os.Build.BRAND).lowercase(Locale.ROOT)
        return "xiaomi" in m || "redmi" in m || "poco" in m
    }

    private const val HOUR = 3_600_000L

    /** Czy zgłoszona godzina to wczesne budzenie Xiaomi (czysta logika, do testów). */
    fun xiaomiIsEarly(trigger: Long, now: Long, lastTrigger: Long, lastEarly: Boolean): Boolean = when {
        trigger == lastTrigger -> lastEarly
        lastEarly && trigger == lastTrigger + HOUR -> false
        trigger - now > HOUR -> true
        else -> false
    }

    private fun xiaomiFix(ctx: Context, trigger: Long): Long {
        val p = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        val early = xiaomiIsEarly(trigger, System.currentTimeMillis(), p.getLong("xmAlarmT", 0L), p.getBoolean("xmAlarmEarly", false))
        p.edit().putLong("xmAlarmT", trigger).putBoolean("xmAlarmEarly", early).apply()
        return if (early) trigger + HOUR else trigger
    }

    /**
     * Poprawia godzinę z AlarmManagera według tekstu „next_alarm_formatted” (np. „śr. 05:30”, „Wed 5:30 AM”).
     * Przesuwamy tylko do przodu i najwyżej o 2 godziny: tak działa wczesne budzenie Xiaomi; inny tekst
     * (np. nieaktualny po wyłączeniu budzika) ignorujemy.
     */
    fun correct(trigger: Long, formatted: String?): Long {
        val want = parseMinutes(formatted) ?: return trigger
        val c = Calendar.getInstance().apply { timeInMillis = trigger }
        val have = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val diff = ((want - have) % 1440 + 1440) % 1440
        return if (diff in 1..120) trigger + diff * 60_000L else trigger
    }

    /** Godzina z tekstu budzika jako minuty od północy (null = nie da się odczytać). */
    fun parseMinutes(s: String?): Int? {
        if (s.isNullOrBlank()) return null
        val m = Regex("(\\d{1,2})[:.](\\d{2})").find(s) ?: return null
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        if (h > 23 || min > 59) return null
        val rest = s.substring(m.range.last + 1).lowercase(Locale.ROOT)
        val pm = rest.contains("pm") || rest.contains("p.m")
        val am = rest.contains("am") || rest.contains("a.m")
        if (pm && h < 12) h += 12
        if (am && h == 12) h = 0
        return h * 60 + min
    }

    fun isClock(ctx: Context, pkg: String): Boolean {
        if (pkg in CLOCKS) return true
        val chosen = try { Config.load(ctx).clockApp.substringBefore('/') } catch (_: Throwable) { "" }
        if (chosen.isNotEmpty() && pkg == chosen) return true
        val p = pkg.lowercase(Locale.ROOT)
        return "deskclock" in p || "alarmclock" in p || p.endsWith(".clock") || ".alarm" in p
    }
}
