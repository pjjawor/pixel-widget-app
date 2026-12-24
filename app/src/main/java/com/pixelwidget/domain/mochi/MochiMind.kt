package com.pixelwidget.domain.mochi

import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.device.BatteryMood
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.weather.WeatherCodes
import java.util.Calendar

/**
 * Wybiera zajęcie Mochi. Reakcje są ustawione od najważniejszej; pierwsza, która ma coś do pokazania, wygrywa.
 * Losowe wybory zmieniają się co 10 minut ([seed]), żeby widget nie migał przy każdym odświeżeniu.
 */
internal class MochiMind(private val cfg: Config, private val snap: Snapshot, private val st: MochiState.St) {
    private val now = snap.nowMs
    private val cal = Calendar.getInstance().apply { timeInMillis = now }
    private val hour = cal.get(Calendar.HOUR_OF_DAY)
    private val weekday = cal.get(Calendar.DAY_OF_WEEK)
    private val month = cal.get(Calendar.MONTH)
    private val day = cal.get(Calendar.DAY_OF_MONTH)
    private val seed = now / 600_000L
    private val w = snap.weather
    private val cold = w != null && w.tempC < 3.0
    private val hot = w != null && w.tempC >= 25.0 && w.isDay && WeatherCodes.kind(w.code) == WeatherCodes.Kind.CLEAR

    fun decide(): MochiScene =
        touch() ?: birthday() ?: lowBattery() ?: music() ?: upcomingEvent() ?: night() ?: lonely() ?: charging() ?: hungry()
            ?: weather() ?: calendarMood() ?: phone() ?: idle()

    // ---------- wygląd ----------

    /** Czapka na okazję. */
    private val season: String? = when {
        month == Calendar.DECEMBER && day <= 26 -> "santa"
        month == Calendar.OCTOBER && day >= 25 -> "witch"
        month == Calendar.DECEMBER && day == 31 || month == Calendar.JANUARY && day == 1 -> "party"
        weekday == Calendar.FRIDAY && hour >= 18 -> "party"
        else -> null
    }

    /** Dodatki zależne od dnia, pogody i garderoby — nakładane na każdą pozę. */
    private fun dress(p: Pose) {
        p.goth = cfg.goth() || st.fur == "black"
        p.bow = when (st.bow) { "on" -> true; "off" -> false; else -> st.level >= 3 }
        if (p.hat == null) p.hat = when (st.hat) { "auto" -> season; "none" -> null; "crown" -> if (st.level >= 5) "crown" else null; else -> st.hat }
        when (st.eyewear) { "glasses" -> p.glasses = true; "shades" -> p.shades = true }
        if (cold || st.scarf) p.scarf = true
        if (hot) p.shades = true
    }

    private fun scene(anim: String, bubble: String?, fx: String?, ms: Int = 600, pose: Pose.() -> Unit = {}) =
        MochiScene(anim, bubble, fx, ms) { p -> dress(p); p.pose() }

    private fun pick(seed: Long, vararg options: String) = options[Math.floorMod(seed, options.size.toLong()).toInt()]

    // ---------- reakcje od najważniejszej ----------

    private fun touch(): MochiScene? = when {
        now - st.petAt in 0 until MochiState.REACT_MS ->
            scene("pet", pick(st.pets.toLong(), "purr~ ♥Lv${st.level}", "Nyaha!", "♥♥♥", "mrrr~"), "hearts", 450) { eyes = "happy"; mouth = "open"; arms = "both_up" }
        now - st.feedAt in 0 until MochiState.REACT_MS ->
            scene("eat", if (st.feeds % 2 == 0) "YUM!" else "itadakimasu!", "sparkle", 400) { mouth = "chew"; eyes = "happy"; prop = "bowl_full"; arms = "front" }
        else -> null
    }

    /** Rocznica pierwszego uruchomienia. */
    private fun birthday(): MochiScene? {
        val born = Calendar.getInstance().apply { timeInMillis = st.born }
        if (st.born <= 0 || now - st.born <= 300L * 24 * 3600_000L || born.get(Calendar.DAY_OF_YEAR) != cal.get(Calendar.DAY_OF_YEAR)) return null
        return scene("dance", "urodziny ${st.name}! ♥", "confetti", 380) { hat = "party"; eyes = "happy"; mouth = "open" }
    }

    /** Próg i krok z ustawień; im niżej, tym większa panika, a między napadami — spokojne zmęczenie. */
    private fun lowBattery(): MochiScene? {
        val tier = BatteryMood.tier(snap.battery, snap.charging)
        if (tier <= 0) return null
        if (!BatteryMood.wild(now)) return if (tier < 2 && !BatteryMood.showNow(tier, now)) null
            else scene("tired", "${snap.battery}% baterii…", null, 1200) { earsDown = true; mouth = "flat"; eyes = if (tier >= 3) "closed" else "open" }
        val text = BatteryMood.bubble(snap.battery, tier, now / 20_000L)
        return when (tier) {
            1 -> scene("worry", text, "sweat", 650) { earsDown = true; mouth = "flat"; eyes = "open" }
            2 -> scene("panic", text, "excl", 320) { eyes = "wide"; mouth = "o"; arms = "wave"; earsDown = true }
            else -> scene("panic2", text, "excl", 180) { eyes = "wide"; mouth = "open"; arms = "both_up"; earsDown = true }
        }
    }

    private fun music(): MochiScene? {
        val m = snap.media?.takeIf { it.playing } ?: return null
        return when (val genre = Bands.genre(m.title, m.artist)) {
            "synth" -> scene("dance", "NEON!", "notes", 380) { shades = true; prop = "keys"; arms = "front" }
            null, "alt" -> scene("dance", pick(seed, "♪♪", "NEW ♪", "Maahaa ;o", "♪ ${m.artist}".take(16)), "notes", 380) { headphones = true; eyes = "happy" }
            else -> rock(genre)
        }
    }

    private fun upcomingEvent(): MochiScene? {
        val ev = snap.events.firstOrNull { !it.allDay && it.begin > now }?.takeIf { it.begin - now <= 15 * 60_000L } ?: return null
        val mins = ((ev.begin - now) / 60_000L).toInt()
        return scene("alert", if (mins <= 0) "TERAZ: ${ev.title}" else "za $mins min: ${ev.title}", "excl", 500) { eyes = "wide"; prop = "bell"; arms = "wave"; mouth = "open" }
    }

    private fun night(): MochiScene? = when {
        hour in 1..5 && seed % 3 == 0L -> scene("sleep", "Go to bed! ;o", null, 900) { hat = "nightcap"; eyes = "wide"; mouth = "o"; arms = "front" }
        hour in 1..5 -> scene("sleep", "zZz", "zzz", 900) { blanket = true; eyes = "sleep"; hat = "nightcap" }
        hour >= 23 || hour == 0 -> scene("sleepy", pick(seed, "*ziew*", "spać...", "jeszcze 5 min"), "zzz", 900) { hat = "nightcap"; eyes = "closed"; mouth = "o" }
        else -> null
    }

    private fun lonely(): MochiScene? = if (st.petAt <= 0 || now - st.petAt <= 36L * 3600_000L || seed % 2 != 0L) null
        else scene("idle", "tęsknię… pogłaszcz?", null, 900) { earsDown = true; mouth = "flat"; look = -1 }

    private fun charging(): MochiScene? = if (!snap.charging || snap.battery !in 0..99) null
        else scene("happy", "+${snap.battery}% ♥", "spark", 500) { eyes = "happy"; mouth = "open" }

    private fun hungry(): MochiScene? = if (st.hunger <= 70) null
        else scene("hungry", "FOOD?", null, 800) { mouth = "flat"; prop = "bowl"; earsDown = true; look = 1 }

    private fun weather(): MochiScene? {
        if (w == null) return null
        val kind = WeatherCodes.kind(w.code)
        return when {
            kind == WeatherCodes.Kind.STORM -> scene("storm", "!!", "rain", 300) { blanket = true; eyes = "wide"; shake = 1 }
            kind == WeatherCodes.Kind.RAIN -> scene("rain", pick(seed, "plum plum", "parasol!", "kap kap"), "rain", 500) { prop = "umbrella"; arms = "umbrella" }
            kind == WeatherCodes.Kind.SNOW -> scene("snow", pick(seed, "brr!", "śnieg!", "*_*"), "snow", 600) { scarf = true; eyes = "happy"; arms = "both_up" }
            kind == WeatherCodes.Kind.FOG && seed % 2 == 0L -> scene("fog", "?", null, 700) { glasses = true; look = -1 }
            w.rainInMin in 1..90 -> scene("idle", "deszcz za ${w.rainInMin} min!", null, 600) { prop = "umbrella"; arms = "front" }
            hot && seed % 2 == 0L -> scene("hot", "hot!", "sweat", 600) { prop = "fan"; arms = "up_r" }
            cold && seed % 3 == 0L -> scene("idle", "brr!", null, 450) { shake = 1 }
            else -> null
        }
    }

    /** Dzień tygodnia i pora dnia. */
    private fun calendarMood(): MochiScene? = when {
        weekday == Calendar.MONDAY && hour < 11 && seed % 2 == 0L -> scene("idle", "mondays...", null, 800) { mouth = "flat"; earsDown = true }
        season == "party" && weekday == Calendar.FRIDAY -> scene("dance", "weekend!", "confetti", 380) { eyes = "happy" }
        hour == 12 && seed % 2 == 0L -> scene("eat", "itadakimasu!", null, 400) { mouth = "chew"; prop = "bowl_full"; arms = "front" }
        st.streak >= 3 && hour in 6..11 && seed % 4 == 1L -> scene("happy", "${st.streak} dni z rzędu ♥", "hearts", 500) { eyes = "happy" }
        hour in 6..9 && seed % 3 == 0L -> scene("wave", pick(seed / 3, "Dzień dobry!", "ohayo!", "wstawaj ;o"), null, 450) { eyes = "happy"; mouth = "open" }
        else -> null
    }

    private fun phone(): MochiScene? = when {
        snap.notifCount >= 5 && seed % 2 == 0L -> scene("alert", "${snap.notifCount} powiad.!", "excl", 500) { prop = "bell"; arms = "wave" }
        snap.steps >= 10_000 && seed % 3 == 0L -> scene("happy", "${snap.steps / 1000}k kroków ♥", "spark", 450) { hat = "crown"; eyes = "happy" }
        snap.screenMin >= 240 && seed % 3 == 1L -> scene("idle", "odpocznij oczy", null, 700) { eyes = "dizzy"; glasses = true }
        else -> null
    }

    /** Nic się nie dzieje: losowe zajęcie, inne co 10 minut. */
    private fun idle(): MochiScene {
        val dark = !(w?.isDay ?: (hour in 7..18))
        val options = listOf("look", "stretch", "read", "tea", "wave", "heart", "yawn", "dance", "guitar") + if (dark) listOf("stars") else emptyList()
        return when (pick(seed * 7 + st.pets, *options.toTypedArray())) {
            "stretch" -> scene("stretch", null, null, 800) { arms = "stretch"; eyes = "closed"; mouth = "o" }
            "read" -> scene("idle", pick(seed, "hmm...", "ciekawe"), null, 900) { glasses = true; prop = "book"; arms = "front"; look = 1 }
            "tea" -> scene("idle", null, "steam", 800) { prop = "mug"; arms = "front"; eyes = "happy" }
            "wave" -> scene("wave", "hej! ♥", null, 450) { eyes = "happy"; mouth = "open" }
            "heart" -> scene("idle", "♥", "hearts", 700) { eyes = "happy" }
            "yawn" -> scene("idle", "*ziew*", null, 900) { mouth = "o"; eyes = "closed"; arms = "front" }
            "dance" -> scene("dance", "♪", "notes", 420) { eyes = "happy" }
            "guitar" -> scene("idle", "♪~", "notes", 500) { prop = "guitar"; arms = "front" }
            "stars" -> scene("idle", "gwiazdy ✦", "stars", 700) { look = -1; eyes = "wide" }
            else -> scene("look", null, null, 700)
        }
    }

    /** Metal i rock: fryzura, makijaż i rogi z dłoni zależnie od gatunku. */
    private fun rock(g: String): MochiScene {
        val hair: Pair<Int, String>? = when (g) {
            "black" -> 0xFF0D0D12.toInt() to "long"
            "death" -> 0xFF2A1A12.toInt() to "long"
            "thrash" -> 0xFF5A3A1E.toInt() to "long"
            "heavy" -> 0xFF3A2A1A.toInt() to "long"
            "power" -> 0xFFE8C75A.toInt() to "long"
            "doom" -> 0xFF3B2B3F.toInt() to "long"
            "prog" -> 0xFF4A3526.toInt() to "long"
            "folk" -> 0xFFD9B75C.toInt() to "long"
            "gothic" -> 0xFF15101C.toInt() to "long"
            "glam" -> 0xFFF2D24B.toInt() to "big"
            "hard" -> 0xFF4A2F1A.toInt() to "long"
            "rock" -> 0xFF6B4A2A.toInt() to "long"
            "punk" -> 0xFF5CFF5C.toInt() to "mohawk"
            "grunge" -> 0xFFC9A55A.toInt() to "long"
            else -> null
        }
        val name = when (g) {
            "black" -> "BLACK METAL"; "death" -> "DEATH METAL"; "thrash" -> "THRASH"; "heavy" -> "HEAVY METAL"
            "power" -> "POWER METAL"; "doom" -> "DOOM"; "folk" -> "FOLK METAL"; "punk" -> "PUNK"; "glam" -> "GLAM ROCK"
            "grunge" -> "GRUNGE"; "nu" -> "NU METAL"; "core" -> "METALCORE"; "gothic" -> "GOTHIC"; else -> "ROCK"
        }
        return MochiScene("rock", "\\m/ $name", "spark", 300) { p ->
            dress(p)
            p.hair = hair
            p.paint = when (g) { "black" -> "corpse"; "glam" -> "glam"; "gothic" -> "pale"; else -> null }
            p.hat = when (g) { "folk" -> "viking"; "hard" -> "bandana"; "nu" -> "cap"; else -> p.hat }
            p.shades = g == "rock" || g == "industrial"
            p.arms = "horns"
            p.mouth = "open"
            p.eyes = if (g == "black" || g == "death" || g == "doom") "angry" else "closed"
        }
    }
}
