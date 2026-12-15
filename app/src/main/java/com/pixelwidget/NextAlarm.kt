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
 * Zegar Xiaomi/POCO (HyperOS, MIUI) nie zgłasza systemowi godziny dzwonka, tylko kolejne „punkty kontrolne”:
 *  - do godziny przed dzwonkiem: dzwonek − 60 min,
 *  - od godziny do kwadransa przed: dzwonek − 15 min,
 *  - w ostatnim kwadransie: prawdziwą godzinę.
 * (Opisane m.in. w projektach alarm-glow i Home Glance; stąd np. 7:45 zamiast 8:00 w ostatniej godzinie.)
 * Dlatego śledzimy łańcuch zgłoszeń jednego budzika: kolejne punkty kontrolne rosną, ale nie przekraczają
 * ustalonej godziny dzwonka, i pojawiają się dopiero, gdy poprzedni punkt minął. Nowy budzik (zmiana
 * w zegarze, start telefonu) rozpoznajemy po odstępie od teraz; przy niejednoznaczności pomaga tekst
 * „next_alarm_formatted” i godziny, które już wcześniej okazały się prawdziwe (budziki zwykle się powtarzają).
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
        val fixed = if (xiaomi) xiaomiFix(ctx, info.triggerTime, formatted) else correct(info.triggerTime, formatted)
        val f = SimpleDateFormat("EEE d.MM HH:mm", Locale("pl", "PL"))
        val shift = (fixed - info.triggerTime) / 60_000L
        lastInfo = "system: ${f.format(Date(info.triggerTime))} (${creator ?: "?"}), zegar: ${formatted ?: "—"}, pokazuję: ${f.format(Date(fixed))}" +
            if (xiaomi) " (Xiaomi: ${if (shift == 0L) "prawdziwa godzina" else "punkt kontrolny −$shift min"})" else ""
        return fixed
    }

    private fun isXiaomi(): Boolean {
        val m = (android.os.Build.MANUFACTURER + " " + android.os.Build.BRAND).lowercase(Locale.ROOT)
        return "xiaomi" in m || "redmi" in m || "poco" in m
    }

    private const val MIN = 60_000L

    /** Poprzednie zgłoszenie Xiaomi: zgłoszona godzina i ustalona godzina dzwonka. */
    data class XmState(val reported: Long, val ring: Long)

    private fun minuteOfDay(t: Long): Int {
        val c = Calendar.getInstance().apply { timeInMillis = t }
        return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
    }

    /**
     * Prawdziwa godzina dzwonka dla zgłoszenia zegara Xiaomi (czysta logika, do testów).
     * [formattedMin] — godzina z „next_alarm_formatted” (minuty od północy), [usual] — godziny (minuty od
     * północy), które wcześniej okazały się prawdziwymi dzwonkami.
     */
    fun xiaomiResolve(reported: Long, now: Long, prev: XmState?, formattedMin: Int?, usual: Collection<Int>): Long {
        if (prev != null) {
            if (reported == prev.reported && prev.ring >= reported) return prev.ring
            // kolejny punkt kontrolny tego samego budzika: rośnie, nie przekracza dzwonka, poprzedni punkt już minął
            if (reported > prev.reported && reported <= prev.ring && now >= prev.reported - MIN) return prev.ring
        }
        val gap = reported - now
        val candidates = when {
            gap > 45 * MIN -> return reported + 60 * MIN          // tylko pierwszy punkt kontrolny bywa tak daleko
            gap > 15 * MIN -> listOf(reported + 15 * MIN, reported + 60 * MIN)
            else -> listOf(reported, reported + 15 * MIN, reported + 60 * MIN)
        }
        // tekst zegara wskazuje jedną z późniejszych godzin → to dzwonek (ten sam tekst co zgłoszenie nic nie mówi)
        if (formattedMin != null) candidates.firstOrNull { it != reported && minuteOfDay(it) == formattedMin }?.let { return it }
        candidates.firstOrNull { minuteOfDay(it) in usual }?.let { return it }
        return candidates[0]
    }

    private fun xiaomiFix(ctx: Context, trigger: Long, formatted: String?): Long {
        val p = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        val pr = p.getLong("xmRep", 0L)
        val prev = if (pr > 0L) XmState(pr, p.getLong("xmRing", 0L)) else null
        val usual = (p.getString("xmUsual", "") ?: "").split(',').mapNotNull { it.toIntOrNull() }
        val ring = xiaomiResolve(trigger, System.currentTimeMillis(), prev, parseMinutes(formatted), usual)
        if (prev == null || prev.reported != trigger || prev.ring != ring) {
            val e = p.edit().putLong("xmRep", trigger).putLong("xmRing", ring)
            // łańcuch potwierdzony (kolejny punkt kontrolny trafił w tę samą godzinę) → zapamiętaj ją jako typową
            if (prev != null && prev.ring == ring && trigger > prev.reported) {
                val m = minuteOfDay(ring)
                e.putString("xmUsual", (listOf(m) + usual.filter { it != m }).take(8).joinToString(","))
            }
            e.apply()
        }
        return ring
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
