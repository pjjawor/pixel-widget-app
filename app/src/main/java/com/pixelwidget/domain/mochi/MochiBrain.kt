package com.pixelwidget.domain.mochi

import android.content.Context
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.device.BatteryMood
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.weather.WeatherCodes
import java.util.Calendar

/** Poza Mochi w jednej klatce (jak słownik pose w mochi.py). */
class Pose {
    var dy = 0
    var headDy = 0
    var tilt = 0
    var eyes = "open"        // open, closed, sleep, happy, dizzy, wide, angry
    var look = 0             // -1 lewo, 0, 1 prawo
    var mouth = "w"          // w, open, o, flat, chew
    var arms = "side"        // side, up_l, up_r, both_up, front, pet, wave, ears, stretch, horns, umbrella
    var wag = 0
    var earsDown = false
    var headphones = false
    var blanket = false
    var scarf = false
    var shades = false
    var glasses = false
    var bow = false
    var goth = false
    var hat: String? = null  // party, santa, nightcap, witch, crown, viking, cap, bandana
    var hair: Pair<Int, String>? = null  // kolor, long/big/mohawk
    var hairSwing = 0
    var paint: String? = null  // corpse, glam, pale
    var prop: String? = null   // umbrella, mug, book, bowl, bell, guitar, fan, keys
    var shake = 0
}

/** Co Mochi robi teraz: poza bazowa, animacja, efekty i dymek. */
class MochiScene(val anim: String, val bubble: String?, val fx: String?, val intervalMs: Int, val base: (Pose) -> Unit)

object MochiBrain {

    private fun pick(list: List<String>, seed: Long): String = list[((seed % list.size + list.size) % list.size).toInt()]

    fun decide(cfg: Config, snap: Snapshot, st: MochiState.St): MochiScene {
        val now = snap.nowMs
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val month = cal.get(Calendar.MONTH)
        val dom = cal.get(Calendar.DAY_OF_MONTH)
        val seed = now / 600_000L          // zmiana co 10 minut
        val w = snap.weather
        val goth = cfg.goth()

        // dodatki zależne od dnia i stanu (nakładane na każdą pozę)
        val season: String? = when {
            month == Calendar.DECEMBER && dom <= 26 -> "santa"
            month == Calendar.OCTOBER && dom >= 25 -> "witch"
            month == Calendar.DECEMBER && dom == 31 || month == Calendar.JANUARY && dom == 1 -> "party"
            dow == Calendar.FRIDAY && hour >= 18 -> "party"
            else -> null
        }
        val cold = w != null && w.tempC < 3.0
        val hot = w != null && w.tempC >= 25.0 && w.isDay && WeatherCodes.kind(w.code) == WeatherCodes.Kind.CLEAR
        fun common(p: Pose) {
            p.goth = goth || st.fur == "black"
            p.bow = when (st.bow) { "on" -> true; "off" -> false; else -> st.level >= 3 }
            when (st.hat) {
                "auto" -> if (season != null && p.hat == null) p.hat = season
                "none" -> {}
                "crown" -> if (p.hat == null && st.level >= 5) p.hat = "crown"
                else -> if (p.hat == null) p.hat = st.hat
            }
            when (st.eyewear) { "glasses" -> p.glasses = true; "shades" -> p.shades = true }
            if (cold || st.scarf) p.scarf = true
            if (hot) p.shades = true
        }
        fun scene(anim: String, bubble: String?, fx: String?, ms: Int = 600, f: (Pose) -> Unit = {}) =
            MochiScene(anim, bubble, fx, ms) { p -> common(p); f(p) }

        // 1. reakcje na dotyk
        if (now - st.petAt in 0 until MochiState.REACT_MS)
            return scene("pet", pick(listOf("purr~ ♥Lv${st.level}", "Nyaha!", "♥♥♥", "mrrr~"), st.pets.toLong()), "hearts", 450) {
                it.eyes = "happy"; it.mouth = "open"; it.arms = "both_up"
            }
        if (now - st.feedAt in 0 until MochiState.REACT_MS)
            return scene("eat", if (st.feeds % 2 == 0) "YUM!" else "itadakimasu!", "sparkle", 400) {
                it.mouth = "chew"; it.eyes = "happy"; it.prop = "bowl_full"; it.arms = "front"
            }
        // 1b. urodziny Mochi (rocznica pierwszego uruchomienia)
        val bornCal = Calendar.getInstance().apply { timeInMillis = st.born }
        if (st.born > 0 && now - st.born > 300L * 24 * 3600_000L && bornCal.get(Calendar.DAY_OF_YEAR) == cal.get(Calendar.DAY_OF_YEAR))
            return scene("dance", "urodziny ${st.name}! ♥", "confetti", 380) { it.hat = "party"; it.eyes = "happy"; it.mouth = "open" }
        // 2. niska bateria (próg i krok z ustawień) — im niżej, tym większa panika
        val bt = BatteryMood.tier(snap.battery, snap.charging)
        val wild = BatteryMood.wild(now)
        if (bt > 0 && !wild && (BatteryMood.showNow(bt, now) || bt >= 2)) {
            // spokojnie: smutna, zmęczona Mochi i krótki dymek, bez szybkiej animacji
            return scene("tired", "${snap.battery}% baterii…", null, 1200) {
                it.earsDown = true; it.mouth = "flat"; it.eyes = if (bt >= 3) "closed" else "open"
            }
        }
        if (bt > 0 && wild) {
            val msg = BatteryMood.bubble(snap.battery, bt, now / 20_000L)
            return when (bt) {
                1 -> scene("worry", msg, "sweat", 650) { it.earsDown = true; it.mouth = "flat"; it.eyes = "open" }
                2 -> scene("panic", msg, "excl", 320) { it.eyes = "wide"; it.mouth = "o"; it.arms = "wave"; it.earsDown = true }
                else -> scene("panic2", msg, "excl", 180) { it.eyes = "wide"; it.mouth = "open"; it.arms = "both_up"; it.earsDown = true }
            }
        }
        // 3. muzyka
        val m = snap.media
        if (m != null && m.playing) {
            val g = Bands.genre(m.title, m.artist)
            if (g != null && g != "synth" && g != "alt") return rockScene(g, cfg, ::common)
            if (g == "synth") return scene("dance", "NEON!", "notes", 380) { it.shades = true; it.prop = "keys"; it.arms = "front" }
            return scene("dance", pick(listOf("♪♪", "NEW ♪", "Maahaa ;o", "♪ ${m.artist}".take(16)), seed), "notes", 380) {
                it.headphones = true; it.eyes = "happy"
            }
        }
        // 4. wydarzenie za chwilę
        val ev = snap.events.firstOrNull { !it.allDay && it.begin > now }
        if (ev != null && ev.begin - now <= 15 * 60_000L) {
            val mins = ((ev.begin - now) / 60_000L).toInt()
            return scene("alert", if (mins <= 0) "TERAZ: ${ev.title}" else "za $mins min: ${ev.title}", "excl", 500) {
                it.eyes = "wide"; it.prop = "bell"; it.arms = "wave"; it.mouth = "open"
            }
        }
        // 5. noc
        if (hour in 1..5) {
            return if (seed % 3 == 0L) scene("sleep", "Go to bed! ;o", null, 900) { it.hat = "nightcap"; it.eyes = "wide"; it.mouth = "o"; it.arms = "front" }
            else scene("sleep", "zZz", "zzz", 900) { it.blanket = true; it.eyes = "sleep"; it.hat = "nightcap" }
        }
        if (hour >= 23 || hour == 0)
            return scene("sleepy", pick(listOf("*ziew*", "spać...", "jeszcze 5 min"), seed), "zzz", 900) {
                it.hat = "nightcap"; it.eyes = "closed"; it.mouth = "o"
            }
        // 5b. długo bez głaskania
        if (st.petAt > 0 && now - st.petAt > 36L * 3600_000L && seed % 2 == 0L)
            return scene("idle", "tęsknię… pogłaszcz?", null, 900) { it.earsDown = true; it.mouth = "flat"; it.look = -1 }
        // 6. ładowanie
        if (snap.charging && snap.battery in 0..99)
            return scene("happy", "+${snap.battery}% ♥", "spark", 500) { it.eyes = "happy"; it.mouth = "open" }
        // 7. głód
        if (st.hunger > 70) return scene("hungry", "FOOD?", null, 800) { it.mouth = "flat"; it.prop = "bowl"; it.earsDown = true; it.look = 1 }
        // 8. pogoda
        if (w != null) {
            when (WeatherCodes.kind(w.code)) {
                WeatherCodes.Kind.STORM -> return scene("storm", "!!", "rain", 300) { it.blanket = true; it.eyes = "wide"; it.shake = 1 }
                WeatherCodes.Kind.RAIN -> return scene("rain", pick(listOf("plum plum", "parasol!", "kap kap"), seed), "rain", 500) {
                    it.prop = "umbrella"; it.arms = "umbrella"
                }
                WeatherCodes.Kind.SNOW -> return scene("snow", pick(listOf("brr!", "śnieg!", "*_*"), seed), "snow", 600) {
                    it.scarf = true; it.eyes = "happy"; it.arms = "both_up"
                }
                WeatherCodes.Kind.FOG -> if (seed % 2 == 0L) return scene("fog", "?", null, 700) { it.glasses = true; it.look = -1 }
                else -> {}
            }
            if (w.rainInMin in 1..90) return scene("idle", "deszcz za ${w.rainInMin} min!", null, 600) { it.prop = "umbrella"; it.arms = "front" }
            if (hot && seed % 2 == 0L) return scene("hot", "hot!", "sweat", 600) { it.prop = "fan"; it.arms = "up_r" }
            if (cold && seed % 3 == 0L) return scene("idle", "brr!", null, 450) { it.shake = 1 }
        }
        // 9. dni i pory
        if (dow == Calendar.MONDAY && hour < 11 && seed % 2 == 0L) return scene("idle", "mondays...", null, 800) { it.mouth = "flat"; it.earsDown = true }
        if (season == "party" && dow == Calendar.FRIDAY) return scene("dance", "weekend!", "confetti", 380) { it.eyes = "happy" }
        if (hour == 12 && seed % 2 == 0L) return scene("eat", "itadakimasu!", null, 400) { it.mouth = "chew"; it.prop = "bowl_full"; it.arms = "front" }
        if (st.streak >= 3 && hour in 6..11 && seed % 4 == 1L) return scene("happy", "${st.streak} dni z rzędu ♥", "hearts", 500) { it.eyes = "happy" }
        if (hour in 6..9 && seed % 3 == 0L) return scene("wave", pick(listOf("Dzień dobry!", "ohayo!", "wstawaj ;o"), seed / 3), null, 450) {
            it.eyes = "happy"; it.mouth = "open"
        }
        // 10. telefon
        if (snap.notifCount >= 5 && seed % 2 == 0L) return scene("alert", "${snap.notifCount} powiad.!", "excl", 500) { it.prop = "bell"; it.arms = "wave" }
        if (snap.steps >= 10_000 && seed % 3 == 0L) return scene("happy", "${snap.steps / 1000}k kroków ♥", "spark", 450) { it.hat = "crown"; it.eyes = "happy" }
        if (snap.screenMin >= 240 && seed % 3 == 1L) return scene("idle", "odpocznij oczy", null, 700) { it.eyes = "dizzy"; it.glasses = true }
        // 11. zabawy w bezczynności (losowane co 10 min)
        val night = !(w?.isDay ?: (hour in 7..18))
        val idles = mutableListOf("look", "stretch", "read", "tea", "wave", "heart", "yawn", "dance", "guitar")
        if (night) idles += "stars"
        return when (pick(idles, seed * 7 + st.pets)) {
            "stretch" -> scene("stretch", null, null, 800) { it.arms = "stretch"; it.eyes = "closed"; it.mouth = "o" }
            "read" -> scene("idle", pick(listOf("hmm...", "ciekawe"), seed), null, 900) { it.glasses = true; it.prop = "book"; it.arms = "front"; it.look = 1 }
            "tea" -> scene("idle", null, "steam", 800) { it.prop = "mug"; it.arms = "front"; it.eyes = "happy" }
            "wave" -> scene("wave", "hej! ♥", null, 450) { it.eyes = "happy"; it.mouth = "open" }
            "heart" -> scene("idle", "♥", "hearts", 700) { it.eyes = "happy" }
            "yawn" -> scene("idle", "*ziew*", null, 900) { it.mouth = "o"; it.eyes = "closed"; it.arms = "front" }
            "dance" -> scene("dance", "♪", "notes", 420) { it.eyes = "happy" }
            "guitar" -> scene("idle", "♪~", "notes", 500) { it.prop = "guitar"; it.arms = "front" }
            "stars" -> scene("idle", "gwiazdy ✦", "stars", 700) { it.look = -1; it.eyes = "wide" }
            else -> scene("look", null, null, 700)
        }
    }

    /**
     * Scena z wypowiedzią: poza i animacja z [decide], dymek i dodatki z [MochiTalk].
     * Reakcje na dotyk, sen w nocy i metal mają pierwszeństwo przed pozą tematu (ale dymek i tak mówi).
     */
    fun decideFull(ctx: Context, cfg: Config, snap: Snapshot): Pair<MochiScene, Talk?> {
        BatteryMood.ensure(ctx)
        BatteryMood.observe(ctx, snap.battery, snap.charging)
        val st = MochiState.load(ctx)
        val base = decide(cfg, snap, st)
        val now = snap.nowMs
        if (now - st.petAt in 0 until MochiState.REACT_MS || now - st.feedAt in 0 until MochiState.REACT_MS) return base to null
        val t = try { MochiTalk.current(ctx, cfg, snap) } catch (_: Throwable) { null } ?: return base to null
        // Mochi zachowuje swoje zajęcia i animację (rozglądanie się, przeciąganie, taniec…);
        // temat wypowiedzi tylko dodaje rekwizyt (parasol, książka, dzwonek), gdy akurat nic nie robi
        if (base.anim == "worry" || base.anim.startsWith("panic") || (base.anim == "tired" && BatteryMood.tier(snap.battery, snap.charging) > 0)) {
            val tier = BatteryMood.tier(snap.battery, snap.charging)
            return base to Talk(BatteryMood.talkText(snap.battery, tier), "phone", "Bateria", if (tier >= 2) 3 else 2, pose = "tired")
        }
        val calm = base.anim in setOf("idle", "look", "happy", "wave", "stretch")
        if (!calm) return MochiScene(base.anim, t.text, base.fx, base.intervalMs, base.base) to t
        val ta = MochiTalk.anim(t)
        val anim = if (ta == "idle") (if (base.anim == "idle") "look" else base.anim) else ta
        val fx = when (t.pose) { "party" -> "confetti"; "music" -> "notes"; else -> base.fx }
        return MochiScene(anim, t.text, fx, if (anim == "dance") 380 else 650) { p -> base.base(p); MochiTalk.pose(t, p) } to t
    }

    private fun rockScene(g: String, cfg: Config, common: (Pose) -> Unit): MochiScene {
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
            common(p)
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
