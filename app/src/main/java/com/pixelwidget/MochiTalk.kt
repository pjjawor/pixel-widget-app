package com.pixelwidget

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Jedna wypowiedź Mochi. [prio]: 3 = pilne (zawsze), 2 = ważne (co drugi raz), 1 = zwykłe. */
class Talk(
    val text: String,
    val cat: String,
    val title: String = "",
    val prio: Int = 1,
    val link: String = "",
    /** poza Mochi: umbrella, bell, read, wave, party, sleep, cold, hot, happy, music, null = jak zwykle */
    val pose: String? = null,
    /** pełna treść (gdy w dymku jest skrót) */
    val detail: String = "",
    /** skąd pochodzi informacja */
    val source: String = "",
    /** ekran aplikacji do otwarcia: weather, calendar, tasks */
    val open: String = "",
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject().put("text", text).put("cat", cat).put("title", title).put("prio", prio)
        .put("link", link).put("pose", pose ?: "").put("detail", detail).put("source", source).put("open", open)

    companion object {
        fun fromJson(o: org.json.JSONObject) = Talk(o.optString("text"), o.optString("cat"), o.optString("title"), o.optInt("prio", 1),
            o.optString("link"), o.optString("pose").ifEmpty { null }, o.optString("detail"), o.optString("source"), o.optString("open"))
    }
}

/**
 * Co mówi Mochi: reaguje na godzinę, pogodę i jej zmiany, kalendarz, telefon, muzykę, święta,
 * a co jakiś czas opowiada ciekawostkę, wydarzenie „tego dnia”, nagłówek albo kurs walut z internetu.
 * Tematy zmieniają się co [every] minut; dotknięcie dymka przechodzi do następnego.
 */
object MochiTalk {
    private const val PREFS = "mochi_talk"

    val CATS: List<Pair<String, String>> = listOf(
        "hour" to "Pełne godziny i pory dnia (poranne podsumowanie)",
        "weather" to "Pogoda: deszcz, zmiany pogody, mróz, wiatr, UV, powietrze",
        "events" to "Kalendarz i zadania",
        "phone" to "Telefon: bateria, ładowanie, budzik, powiadomienia, kroki",
        "music" to "Muzyka (co teraz gra)",
        "holidays" to "Święta, dni wolne i imieniny",
        "facts" to "Ciekawostki z Wikipedii (internet)",
        "history" to "Tego dnia w historii (internet)",
        "news" to "Najnowsze wiadomości (internet)",
        "rates" to "Kursy walut NBP (internet)",
        "poznan" to "Poznań: odjazdy ZTM i wiadomości lokalne (internet)",
        "mochi" to "Humorki i teksty Mochi",
    )

    private val pl = Locale("pl", "PL")
    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun on(ctx: Context) = p(ctx).getBoolean("on", true)
    fun setOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("on", v).apply()
    fun cat(ctx: Context, id: String) = p(ctx).getBoolean("c_$id", true)
    fun setCat(ctx: Context, id: String, v: Boolean) = p(ctx).edit().putBoolean("c_$id", v).apply()
    /** co ile minut nowy temat */
    fun every(ctx: Context) = p(ctx).getInt("every", 2).coerceIn(1, 30)
    fun setEvery(ctx: Context, v: Int) = p(ctx).edit().putInt("every", v).apply()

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
        if (!on(ctx)) return null
        val pr = p(ctx)
        val now = snap.nowMs
        val periodMs = every(ctx) * 60_000L
        val offset = pr.getInt("offset", 0)
        val period = now / periodMs + offset
        // po dotknięciu dymka pokaż od razu zwykły temat (nie pilny)
        val pinned = now - pr.getLong("pinAt", 0L) < periodMs

        val urgent = urgent(ctx, cfg, snap)
        val top = urgent.filter { it.prio >= 3 }
        if (top.isNotEmpty() && !pinned) return top[(period % top.size).toInt()]
        val important = urgent.filter { it.prio == 2 }
        if (important.isNotEmpty() && !pinned && period % 2 == 0L) return important[((period / 2) % important.size).toInt()]

        if (cat(ctx, "hour") && !pinned) chime(ctx, cfg, snap)?.let { return it }

        val groups = topics(ctx, cfg, snap).filter { it.isNotEmpty() }
        if (groups.isEmpty()) return important.firstOrNull()
        val g = groups[(period % groups.size).toInt()]
        return g[((period / groups.size) % g.size).toInt()]
    }

    private fun fmt(cfg: Config, ms: Long) = SimpleDateFormat(if (cfg.use24h) "HH:mm" else "h:mm a", pl).format(Date(ms))
    private fun t(cfg: Config, c: Double): String = "${(if (cfg.fahrenheit) c * 9 / 5 + 32 else c).roundToInt()}°"

    private fun urgent(ctx: Context, cfg: Config, snap: Snapshot): List<Talk> {
        val out = ArrayList<Talk>()
        val now = snap.nowMs
        val pr = p(ctx)
        // zmiana wykryta w ciągu ostatnich 15 min
        val chgAt = pr.getLong("chgAt", 0L)
        val chgCat = pr.getString("chgCat", "") ?: ""
        if (now - chgAt in 0 until 15 * 60_000L && cat(ctx, chgCat)) {
            pr.getString("chg", null)?.let { out += Talk(it, chgCat, "Zmiana", 2, pose = pr.getString("chgPose", null), open = if (chgCat == "weather") "weather" else "") }
        }
        if (cat(ctx, "events")) {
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
        if (cat(ctx, "weather") && w != null) {
            val kind = WeatherCodes.kind(w.code)
            if (w.rainInMin in 1..45 && kind != WeatherCodes.Kind.RAIN) out += Talk("Za ${w.rainInMin} min zacznie padać — weź parasol! ☂", "weather", "Deszcz", if (w.rainInMin <= 15) 3 else 2, pose = "umbrella", source = "Open-Meteo (prognoza minutowa)", open = "weather")
            if (kind == WeatherCodes.Kind.STORM) out += Talk("Burza nad okolicą ⚡ Zostań w środku!", "weather", "Uwaga", 3, pose = "storm", source = "Open-Meteo", open = "weather")
            if (w.windKmh >= 55) out += Talk("Bardzo mocno wieje: ${w.windKmh.roundToInt()} km/h! Uważaj.", "weather", "Wiatr", 2, pose = "cold", source = "Open-Meteo", open = "weather")
        }
        if (cat(ctx, "phone")) {
            BatteryMood.ensure(ctx)
            val bt = BatteryMood.tier(snap.battery, snap.charging)
            if (bt > 0) out += Talk(BatteryMood.talkText(snap.battery, bt), "phone", "Bateria", if (bt >= 2) 3 else 2, pose = "tired")
        }
        if (cat(ctx, "music")) {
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
        val evToday = snap.events.count { sameDay(it.begin, snap.nowMs) && it.begin > snap.nowMs }
        return when (h) {
            in 5..9 -> {
                val wx = if (w != null) " Dziś ${t(cfg, w.tMinC)}…${t(cfg, w.tMaxC)}, ${WeatherCodes.describe(w.code).lowercase(pl)}." else ""
                val ev = when (evToday) { 0 -> ""; 1 -> " Masz 1 wydarzenie."; in 2..4 -> " Masz $evToday wydarzenia."; else -> " Masz $evToday wydarzeń." }
                Talk("Dzień dobry! Jest $hh.$wx$ev", "hour", "Pobudka", 1, pose = "wave")
            }
            12 -> Talk("Południe! Pora na przerwę i coś dobrego ☕", "hour", hh, 1, pose = "eat")
            in 13..17 -> Talk("Jest $hh. " + listOf("Napij się wody ♥", "Rozprostuj nogi!", "Dasz radę!", "Jeszcze trochę i fajrant ;)")[h % 4], "hour", hh, 1, pose = "wave")
            in 18..21 -> Talk("Dobry wieczór! Jest $hh." + (if (w != null && w.days.size > 1) " Jutro ${t(cfg, w.days[1].maxC)}, ${WeatherCodes.short(w.days[1].code).lowercase(pl)}." else ""), "hour", hh, 1, pose = "wave")
            22 -> Talk("Już 22:00 — pora się wyciszać 🌙", "hour", hh, 1, pose = "sleep")
            23, 0, 1, 2, 3, 4 -> Talk("Jest $hh… idź spać! zZz", "hour", hh, 1, pose = "sleep")
            else -> Talk("Wybiła $hh!", "hour", hh, 1, pose = "wave")
        }
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val ca = Calendar.getInstance().apply { timeInMillis = a }
        val cb = Calendar.getInstance().apply { timeInMillis = b }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
    }

    /** Zwykłe tematy pogrupowane: każda grupa to jedna kategoria (kategorie się przeplatają). */
    private fun topics(ctx: Context, cfg: Config, snap: Snapshot): List<List<Talk>> {
        val now = snap.nowMs
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minOfDay = hour * 60 + cal.get(Calendar.MINUTE)
        val groups = ArrayList<List<Talk>>()
        val w = snap.weather

        if (cat(ctx, "weather") && w != null) {
            val l = ArrayList<Talk>()
            l += Talk("Teraz ${t(cfg, w.tempC)}, odczuwalna ${t(cfg, w.feelsC)}. ${WeatherCodes.describe(w.code)}.", "weather", "Pogoda", source = "Open-Meteo", open = "weather")
            if (hour < 18) l += Talk("Dziś od ${t(cfg, w.tMinC)} do ${t(cfg, w.tMaxC)}" + (if (w.days.isNotEmpty() && w.days[0].pop >= 40) ", szansa opadów ${w.days[0].pop}% ☂" else "") + ".", "weather", "Dzisiaj", source = "Open-Meteo", open = "weather")
            if (w.days.size > 1) {
                val d1 = w.days[1]
                val diff = (d1.maxC - w.tMaxC).roundToInt()
                val cmp = when { diff >= 3 -> " Cieplej o $diff°!"; diff <= -3 -> " Chłodniej o ${-diff}°."; else -> "" }
                l += Talk("Jutro ${WeatherCodes.describe(d1.code).lowercase(pl)}, ${t(cfg, d1.maxC)}/${t(cfg, d1.minC)}.$cmp", "weather", "Jutro",
                    pose = if (WeatherCodes.kind(d1.code) == WeatherCodes.Kind.RAIN) "umbrella" else null, source = "Open-Meteo", open = "weather")
            }
            if (w.tMinC <= 0.5 || (w.days.size > 1 && w.days[1].minC <= 0.5 && hour >= 16))
                l += Talk("W nocy przymrozek (${t(cfg, minOf(w.tMinC, w.days.getOrNull(1)?.minC ?: w.tMinC))}) — skrobaczka do szyb gotowa? ❄", "weather", "Mróz", pose = "cold", source = "Open-Meteo", open = "weather")
            if (w.windKmh in 35.0..54.9) l += Talk("Wieje ${w.windKmh.roundToInt()} km/h — trzymaj czapkę!", "weather", "Wiatr", pose = "cold", source = "Open-Meteo", open = "weather")
            if (w.uvMax >= 6 && hour in 9..16) l += Talk("UV dziś ${w.uvMax.roundToInt()} — krem z filtrem! ☀", "weather", "Słońce", pose = "hot", source = "Open-Meteo", open = "weather")
            if (w.aqi >= 60) l += Talk("Powietrze: ${WeatherRepo.airLabel(w.aqi)} (AQI ${w.aqi}). Lepiej nie wietrz długo.", "weather", "Powietrze", source = "Open-Meteo", open = "weather")
            else if (w.aqi in 0..25) l += Talk("Powietrze dziś czyste (AQI ${w.aqi}) — dobry dzień na spacer!", "weather", "Powietrze", pose = "happy", source = "Open-Meteo", open = "weather")
            // ciekawostki z prognozy na cały tydzień (bez powtórek tego, co Mochi mówi wyżej)
            for (f in WeatherFacts.build(w, cfg.fahrenheit).filter { !it.urgent && (it.text.startsWith("Najcieplej") || it.text.startsWith("Dziś najciepl") || it.text.startsWith("Najbliższe") || it.text.startsWith("Deszczowe") || it.text.startsWith("Najzimniej")) })
                l += Talk(f.text + ".", "weather", "Ciekawostka", pose = if (f.text.contains("deszcz", true)) "umbrella" else "happy", source = "Open-Meteo", open = "weather")
            // pora dnia: przed wschodem (noc po północy) → dzisiejszy wschód; w dzień → zachód; po zachodzie → jutrzejszy wschód
            when {
                w.sunriseMin > 0 && minOfDay < w.sunriseMin ->
                    l += Talk("Wschód słońca dziś o ${hm(cfg, w.sunriseMin)}.", "weather", "Słońce", source = "Open-Meteo", open = "weather")
                w.sunsetMin > 0 && minOfDay < w.sunsetMin ->
                    l += Talk("Zachód słońca o ${hm(cfg, w.sunsetMin)}.", "weather", "Słońce", source = "Open-Meteo", open = "weather")
                w.sunriseMin > 0 ->
                    l += Talk("Jutro wschód słońca ok. ${hm(cfg, w.sunriseMin)}.", "weather", "Słońce", source = "Open-Meteo", open = "weather")
            }
            groups += l
        }
        if (cat(ctx, "events")) {
            val l = ArrayList<Talk>()
            val today = snap.events.filter { sameDay(it.begin, now) && (it.allDay || it.begin > now) }
            val next = today.firstOrNull { !it.allDay }
            if (next != null) l += Talk("Dziś o ${fmt(cfg, next.begin)}: ${next.title}", "events", "Plan dnia", pose = "bell", open = "calendar")
            today.filter { it.allDay }.take(2).forEach { l += Talk("Dziś: ${it.title}", "events", "Plan dnia", open = "calendar") }
            val tomorrow = snap.events.firstOrNull { sameDay(it.begin, now + 24 * 3600_000L) }
            if (tomorrow != null && hour >= 15) l += Talk("Jutro " + (if (tomorrow.allDay) "" else "o ${fmt(cfg, tomorrow.begin)} ") + ": ${tomorrow.title}", "events", "Jutro", open = "calendar")
            if (today.isEmpty() && hour in 7..20) l += Talk("Dziś w kalendarzu już nic — luz ♥", "events", "Plan dnia", pose = "happy", open = "calendar")
            val open = try { TaskRepo.tasks(ctx).filter { !it.done } } catch (_: Throwable) { emptyList() }
            if (open.isNotEmpty()) l += Talk("Do zrobienia: ${open.size}. Najpierw: ${open[0].title}", "events", "Zadania", pose = "read", open = "calendar")
            groups += l
        }
        if (cat(ctx, "phone")) {
            val l = ArrayList<Talk>()
            if (snap.alarmAt > now && hour >= 19) l += Talk("Budzik nastawiony na ${fmt(cfg, snap.alarmAt)}.", "phone", "Budzik", pose = "sleep")
            if (snap.notifCount >= 5) l += Talk("Masz ${snap.notifCount} powiadomień!", "phone", "Telefon", pose = "bell")
            if (snap.steps >= 0) l += Talk(if (snap.steps >= 10_000) "${snap.steps} kroków — brawo! ♥" else "Dziś ${snap.steps} kroków." + (if (hour >= 16 && snap.steps < 5000) " Może spacer?" else ""), "phone", "Kroki", pose = if (snap.steps >= 10_000) "party" else null)
            if (snap.screenMin >= 180) l += Talk("Już ${snap.screenMin / 60} h na ekranie — daj odpocząć oczom.", "phone", "Ekran", pose = "tired")
            if (snap.battery in 16..100) l += Talk("Bateria ${snap.battery}%" + (if (snap.charging) " i rośnie ⚡" else "."), "phone", "Bateria")
            groups += l
        }
        if (cat(ctx, "music")) {
            val m = snap.media
            if (m != null && m.playing) {
                val g = Bands.genre(m.title, m.artist)
                groups += listOf(Talk("♪ ${m.title}" + (if (m.artist.isNotBlank()) " — ${m.artist}" else "") + (if (g != null && g != "synth" && g != "alt") " \\m/" else ""), "music", "Teraz gra", pose = "music"))
            }
        }
        if (cat(ctx, "holidays")) {
            val l = ArrayList<Talk>()
            for ((d, h) in Holidays.upcoming(now, 14)) {
                when {
                    d == 0 -> l += Talk("Dziś ${h.name}!" + (if (h.free) " Dzień wolny ♥" else ""), "holidays", "Święto", pose = "party")
                    d == 1 -> l += Talk("Jutro ${h.name}!" + (if (h.free) " (wolne)" else ""), "holidays", "Jutro", pose = "party")
                    h.free -> l += Talk("Za $d dni wolne: ${h.name}.", "holidays", "Kalendarz")
                    d <= 3 -> l += Talk("Za $d dni ${h.name}.", "holidays", "Kalendarz")
                }
            }
            NetFacts.names(ctx)?.let { l += Talk("Dziś imieniny: $it", "holidays", "Imieniny", pose = "party", source = "nameday.abalin.net") }
            groups += l
        }
        if (cat(ctx, "facts")) groups += NetFacts.facts(ctx).map {
            Talk(if (it.text.startsWith(it.title)) it.text else "${it.title}: ${it.text}", "facts", "Ciekawostka: ${it.title}", link = it.link, pose = "read", detail = it.detail, source = it.source.ifEmpty { "Wikipedia" })
        }
        if (cat(ctx, "history")) groups += NetFacts.history(ctx).map { Talk(it.text, "history", it.title, link = it.link, pose = "read", source = it.source.ifEmpty { "Wikipedia" }) }
        if (cat(ctx, "news")) groups += NetFacts.news(ctx).map { Talk(it.text, "news", if (it.title.isNotBlank()) it.title else "Wiadomości", link = it.link, pose = "read", detail = it.detail, source = it.source) }
        if (cat(ctx, "poznan")) {
            val l = ArrayList<Talk>()
            // najbliższy odjazd z pierwszego wybranego przystanku
            try {
                Ztm.groups(ctx).firstOrNull()?.let { g ->
                    Ztm.departures(ctx, g, now, 2).firstOrNull()?.let { d ->
                        val dl = Ztm.fmtDelay(d)
                        l += Talk("${if (Ztm.isTram(d.trip)) "Tramwaj" else "Autobus"} ${d.trip.line} → ${d.trip.head}: ${Ztm.fmtWait(d, now)}" +
                            (if (dl != null) " ($dl min)" else if (d.live) " (o czasie)" else "") + " z ${g.name}.",
                            "poznan", "Odjazdy ZTM", pose = "bell", source = Ztm.SOURCE, open = "transit")
                    }
                }
            } catch (_: Throwable) {}
            NetFacts.localNews(ctx).take(15).forEach {
                l += Talk(it.text, "poznan", "Poznań" + (if (it.title.isNotBlank()) ": ${it.title}" else ""), link = it.link, pose = "read", detail = it.detail, source = it.source)
            }
            if (l.isNotEmpty()) groups += l
        }
        if (cat(ctx, "rates")) {
            val r = NetFacts.rates(ctx)
            if (r.isNotEmpty()) groups += listOf(Talk(r.joinToString(" · ") { it.text }, "rates", "Kursy NBP", link = r[0].link, pose = "read",
                detail = r.joinToString("\n") { it.detail.ifEmpty { it.text } }, source = r[0].source.ifEmpty { "NBP" }))
        }
        if (cat(ctx, "mochi")) {
            val st = MochiState.load(ctx)
            val l = ArrayList<Talk>()
            if (st.hunger > 60) l += Talk("Burczy mi w brzuszku… nakarmisz mnie? (dotknij miski)", "mochi", st.name, pose = "hungry")
            l += Talk("Poziom ${st.level}! Głaskania: ${st.pets}, posiłki: ${st.feeds} ♥", "mochi", st.name, pose = "happy")
            if (st.streak >= 2) l += Talk("Jesteśmy razem już ${st.streak} dni z rzędu ♥", "mochi", st.name, pose = "happy")
            l += Talk(listOf("Lubię, jak na mnie patrzysz ♥", "Pogłaszcz mnie! (dotknij)", "Co dziś robimy?", "Nuda… pobujaj telefonem! :D", "Jestem z Ciebie dumny ♥")[((now / 3600_000L) % 5).toInt()], "mochi", st.name, pose = "wave")
            groups += l
        }
        return groups
    }

    private fun hm(cfg: Config, min: Int): String {
        val h = min / 60; val m = min % 60
        return if (cfg.use24h) String.format(pl, "%d:%02d", h, m) else String.format(pl, "%d:%02d", if (h % 12 == 0) 12 else h % 12, m)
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
