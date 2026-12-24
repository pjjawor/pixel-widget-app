package com.pixelwidget.domain.mochi

import android.content.Context
import com.pixelwidget.core.Format
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.device.BatteryMood
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.TalkPrefs
import com.pixelwidget.data.weather.WeatherCodes
import java.util.Calendar
import kotlin.math.roundToInt

/**
 * Co mówi Mochi: reaguje na godzinę, pogodę i jej zmiany, kalendarz, telefon, muzykę, święta,
 * a co jakiś czas opowiada ciekawostkę, wydarzenie „tego dnia”, nagłówek albo kurs walut z internetu.
 * Tematy zmieniają się co [every] minut; dotknięcie dymka przechodzi do następnego.
 */
object MochiTalk {
    private val pl = Format.PL
    private fun p(ctx: Context) = ctx.getSharedPreferences(TalkPrefs.PREFS, Context.MODE_PRIVATE)

    /** Zapamiętuje pokazaną wypowiedź (historia na ekranie „Mochi mówi”). */
    fun remember(ctx: Context, t: Talk) {
        val pr = p(ctx)
        val a = try { org.json.JSONArray(pr.getString("history", "[]")) } catch (_: Throwable) { org.json.JSONArray() }
        if (a.length() > 0 && a.getJSONObject(0).optString("text") == t.text) return
        val n = org.json.JSONArray().put(t.toJson().put("at", System.currentTimeMillis()))
        for (i in 0 until minOf(a.length(), 39)) n.put(a.get(i))
        pr.edit().putString("history", n.toString()).apply()
    }

    fun history(ctx: Context): List<Pair<Long, Talk>> {
        val a = try { org.json.JSONArray(p(ctx).getString("history", "[]")) } catch (_: Throwable) { return emptyList() }
        return (0 until a.length()).map { a.getJSONObject(it).let { o -> o.optLong("at") to Talk.fromJson(o) } }
    }

    /** Dotknięcie dymka: następny temat. */
    fun next(ctx: Context) {
        val e = p(ctx)
        e.edit().putInt("offset", e.getInt("offset", 0) + 1).putLong("pinAt", System.currentTimeMillis()).apply()
    }

    // ---------- zmiany (wywoływane raz na odświeżenie widgetów) ----------

    /** Zapamiętuje stan i wykrywa zmiany: pogoda, temperatura, ładowanie, utwór. */
    fun observe(ctx: Context, snap: Snapshot) {
        val pr = p(ctx)
        val e = pr.edit()
        val now = snap.nowMs
        fun change(text: String, cat: String, pose: String?) {
            e.putString("chg", text).putString("chgCat", cat).putString("chgPose", pose).putLong("chgAt", now)
        }
        val w = snap.weather
        if (w != null) {
            val kind = WeatherCodes.kind(w.code).name
            val prevKind = pr.getString("wKind", null)
            if (prevKind != null && prevKind != kind) {
                val wasWet = prevKind == "RAIN" || prevKind == "STORM" || prevKind == "SNOW"
                when (kind) {
                    "RAIN" -> change("Zaczęło padać! ☂ Weź parasol.", "weather", "umbrella")
                    "SNOW" -> change("Pada śnieg! ❄ Ubierz się ciepło.", "weather", "cold")
                    "STORM" -> change("Burza! ⚡ Lepiej zostań w środku.", "weather", "storm")
                    "FOG" -> change("Zrobiła się mgła — uważaj na drodze.", "weather", "read")
                    // w nocy nie ma „słońca” — przejaśnienie to gwiazdy na niebie
                    "CLEAR" -> if (w.isDay) change(if (wasWet) "Przestało padać, wyszło słońce! ☀" else "Wyszło słońce! ☀", "weather", "happy")
                        else change(if (wasWet) "Przestało padać, niebo się przejaśnia ✨" else "Przejaśniło się — widać gwiazdy ✨", "weather", "happy")
                    else -> if (wasWet) change("Przestało padać! ♥", "weather", "happy")
                }
            }
            e.putString("wKind", kind)
            // temperatura: porównanie z wartością sprzed ≥ 2 h
            val refAt = pr.getLong("tRefAt", 0L)
            val ref = pr.getFloat("tRef", Float.NaN)
            if (refAt == 0L || now - refAt > 2 * 3600_000L) {
                if (!ref.isNaN() && refAt > 0 && now - refAt < 5 * 3600_000L) {
                    val d = (w.tempC - ref).roundToInt()
                    if (d <= -4) change("Ochłodziło się o ${-d}° — teraz ${w.tempC.roundToInt()}°.", "weather", "cold")
                    else if (d >= 4) change("Ociepliło się o $d° — teraz ${w.tempC.roundToInt()}°!", "weather", "happy")
                }
                e.putFloat("tRef", w.tempC.toFloat()).putLong("tRefAt", now)
            }
        }
        // ładowanie
        val wasCharging = pr.getBoolean("charging", snap.charging)
        if (snap.charging && !wasCharging) change("Ładuję się! ⚡ ${snap.battery}%", "phone", "happy")
        if (!snap.charging && wasCharging && snap.battery in 0..100) change("Odłączono ładowarkę — ${snap.battery}%.", "phone", null)
        if (snap.charging && snap.battery >= 100 && !pr.getBoolean("fullSaid", false)) {
            change("Bateria pełna! Możesz odłączyć ładowarkę ♥", "phone", "happy"); e.putBoolean("fullSaid", true)
        }
        if (!snap.charging) e.putBoolean("fullSaid", false)
        // niska bateria: nowy komunikat przy każdym przekroczonym kroku (np. 20%, 16%, 12%…)
        BatteryMood.ensure(ctx)
        val bl = BatteryMood.level(snap.battery, snap.charging)
        val prevBl = pr.getInt("batLvl", 0)
        if (bl > prevBl) change(BatteryMood.talkText(snap.battery, BatteryMood.tier(snap.battery, snap.charging)), "phone", "tired")
        e.putInt("batLvl", bl)
        e.putBoolean("charging", snap.charging)
        // muzyka: nowy utwór
        val m = snap.media
        val track = if (m != null && m.playing) "${m.title}|${m.artist}" else ""
        if (track.isNotEmpty() && track != pr.getString("track", "")) {
            e.putString("track", track).putLong("trackAt", now)
        } else if (track.isEmpty()) e.putString("track", "")
        e.apply()
    }

    // ---------- wybór wypowiedzi ----------

    /** Do podglądów w testach: stała wypowiedź. */
    @JvmStatic var override: Talk? = null

    fun current(ctx: Context, cfg: Config, snap: Snapshot): Talk? {
        override?.let { return it }
        if (!TalkPrefs.on(ctx)) return null
        val pr = p(ctx)
        val now = snap.nowMs
        val periodMs = TalkPrefs.every(ctx) * 60_000L
        val offset = pr.getInt("offset", 0)
        val period = now / periodMs + offset
        // po dotknięciu dymka pokaż od razu zwykły temat (nie pilny)
        val pinned = now - pr.getLong("pinAt", 0L) < periodMs

        val urgent = urgent(ctx, cfg, snap)
        val top = urgent.filter { it.prio >= 3 }
        if (top.isNotEmpty() && !pinned) return top[(period % top.size).toInt()]
        val important = urgent.filter { it.prio == 2 }
        if (important.isNotEmpty() && !pinned && period % 2 == 0L) return important[((period / 2) % important.size).toInt()]

        if (TalkPrefs.cat(ctx, "hour") && !pinned) chime(ctx, cfg, snap)?.let { return it }

        val groups = MochiTopics(ctx, cfg, snap).groups()
        if (groups.isEmpty()) return important.firstOrNull()
        val g = groups[(period % groups.size).toInt()]
        return g[((period / groups.size) % g.size).toInt()]
    }

    private fun urgent(ctx: Context, cfg: Config, snap: Snapshot): List<Talk> {
        val out = ArrayList<Talk>()
        val now = snap.nowMs
        val pr = p(ctx)
        // zmiana wykryta w ciągu ostatnich 15 min
        val chgAt = pr.getLong("chgAt", 0L)
        val chgCat = pr.getString("chgCat", "") ?: ""
        if (now - chgAt in 0 until 15 * 60_000L && TalkPrefs.cat(ctx, chgCat)) {
            pr.getString("chg", null)?.let { out += Talk(it, chgCat, "Zmiana", 2, pose = pr.getString("chgPose", null), open = if (chgCat == "weather") "weather" else "") }
        }
        if (TalkPrefs.cat(ctx, "events")) {
            val ev = snap.events.firstOrNull { !it.allDay && it.end > now && it.begin > now - 5 * 60_000L }
            if (ev != null) {
                val mins = ((ev.begin - now) / 60_000L).toInt()
                when {
                    mins <= 0 -> out += Talk("Zaczyna się: ${ev.title}" + (if (ev.location.isNotBlank()) " (${ev.location})" else ""), "events", "Teraz", 3, pose = "bell", open = "calendar")
                    mins <= 5 -> out += Talk("Za $mins min: ${ev.title}!", "events", "Kalendarz", 3, pose = "bell", open = "calendar")
                    mins <= 30 -> out += Talk("Za $mins min: ${ev.title}" + (if (ev.location.isNotBlank()) " — ${ev.location}" else ""), "events", "Kalendarz", 2, pose = "bell", open = "calendar")
                }
            }
        }
        val w = snap.weather
        if (TalkPrefs.cat(ctx, "weather") && w != null) {
            val kind = WeatherCodes.kind(w.code)
            if (w.rainInMin in 1..45 && kind != WeatherCodes.Kind.RAIN) out += Talk("Za ${w.rainInMin} min zacznie padać — weź parasol! ☂", "weather", "Deszcz", if (w.rainInMin <= 15) 3 else 2, pose = "umbrella", source = "Open-Meteo (prognoza minutowa)", open = "weather")
            if (kind == WeatherCodes.Kind.STORM) out += Talk("Burza nad okolicą ⚡ Zostań w środku!", "weather", "Uwaga", 3, pose = "storm", source = "Open-Meteo", open = "weather")
            if (w.windKmh >= 55) out += Talk("Bardzo mocno wieje: ${w.windKmh.roundToInt()} km/h! Uważaj.", "weather", "Wiatr", 2, pose = "cold", source = "Open-Meteo", open = "weather")
        }
        if (TalkPrefs.cat(ctx, "phone")) {
            BatteryMood.ensure(ctx)
            val bt = BatteryMood.tier(snap.battery, snap.charging)
            if (bt > 0) out += Talk(BatteryMood.talkText(snap.battery, bt), "phone", "Bateria", if (bt >= 2) 3 else 2, pose = "tired")
        }
        if (TalkPrefs.cat(ctx, "music")) {
            val m = snap.media
            if (m != null && m.playing && now - pr.getLong("trackAt", 0L) < 2 * 60_000L)
                out += Talk("♪ ${m.title}" + (if (m.artist.isNotBlank()) " — ${m.artist}" else ""), "music", "Teraz gra", 2, pose = "music")
        }
        return out
    }

    /** Pełna godzina (pierwsze 2 minuty). */
    private fun chime(ctx: Context, cfg: Config, snap: Snapshot): Talk? {
        val c = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
        if (c.get(Calendar.MINUTE) > 1) return null
        val h = c.get(Calendar.HOUR_OF_DAY)
        val hh = if (cfg.use24h) String.format(pl, "%02d:00", h) else "${if (h % 12 == 0) 12 else h % 12}:00"
        val w = snap.weather
        val evToday = snap.events.count { Format.sameDay(it.begin, snap.nowMs) && it.begin > snap.nowMs }
        return when (h) {
            in 5..9 -> {
                val wx = if (w != null) " Dziś ${Format.temp(w.tMinC, cfg.fahrenheit)}…${Format.temp(w.tMaxC, cfg.fahrenheit)}, ${WeatherCodes.describe(w.code).lowercase(pl)}." else ""
                val ev = when (evToday) { 0 -> ""; 1 -> " Masz 1 wydarzenie."; in 2..4 -> " Masz $evToday wydarzenia."; else -> " Masz $evToday wydarzeń." }
                Talk("Dzień dobry! Jest $hh.$wx$ev", "hour", "Pobudka", 1, pose = "wave")
            }
            12 -> Talk("Południe! Pora na przerwę i coś dobrego ☕", "hour", hh, 1, pose = "eat")
            in 13..17 -> Talk("Jest $hh. " + listOf("Napij się wody ♥", "Rozprostuj nogi!", "Dasz radę!", "Jeszcze trochę i fajrant ;)")[h % 4], "hour", hh, 1, pose = "wave")
            in 18..21 -> Talk("Dobry wieczór! Jest $hh." + (if (w != null && w.days.size > 1) " Jutro ${Format.temp(w.days[1].maxC, cfg.fahrenheit)}, ${WeatherCodes.short(w.days[1].code).lowercase(pl)}." else ""), "hour", hh, 1, pose = "wave")
            22 -> Talk("Już 22:00 — pora się wyciszać 🌙", "hour", hh, 1, pose = "sleep")
            23, 0, 1, 2, 3, 4 -> Talk("Jest $hh… idź spać! zZz", "hour", hh, 1, pose = "sleep")
            else -> Talk("Wybiła $hh!", "hour", hh, 1, pose = "wave")
        }
    }

    /** Ustawia pozę Mochi pasującą do tematu wypowiedzi. */
    fun pose(t: Talk, p: Pose) {
        when (t.pose) {
            "umbrella" -> { p.prop = "umbrella"; p.arms = "umbrella" }
            "bell" -> { p.prop = "bell"; p.arms = "wave"; p.eyes = "wide"; p.mouth = "open" }
            "read" -> { p.glasses = true; p.prop = "book"; p.arms = "front"; p.look = 1 }
            "wave" -> { p.arms = "wave"; p.eyes = "happy"; p.mouth = "open" }
            "party" -> { p.hat = "party"; p.eyes = "happy"; p.mouth = "open"; p.arms = "both_up" }
            "sleep" -> { p.hat = "nightcap"; p.eyes = "closed"; p.mouth = "o" }
            "cold" -> { p.scarf = true; p.shake = 1 }
            "hot" -> { p.shades = true; p.prop = "fan"; p.arms = "up_r" }
            "happy" -> { p.eyes = "happy"; p.mouth = "open" }
            "music" -> { p.headphones = true; p.eyes = "happy" }
            "storm" -> { p.blanket = true; p.eyes = "wide"; p.shake = 1 }
            "tired" -> { p.earsDown = true; p.mouth = "flat"; p.eyes = "dizzy" }
            "hungry" -> { p.prop = "bowl"; p.earsDown = true; p.mouth = "flat" }
            "eat" -> { p.prop = "bowl_full"; p.mouth = "chew"; p.arms = "front"; p.eyes = "happy" }
        }
    }

    fun anim(t: Talk): String = when (t.pose) {
        "wave" -> "wave"
        "party" -> "dance"
        "music" -> "dance"
        "storm" -> "storm"
        "sleep" -> "sleepy"
        else -> "idle"
    }
}
