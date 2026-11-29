package com.pixelwidget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.text.Normalizer
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * Mochi: maskotka przeniesiona z projektu panelu Display (mochi.py). Wygląd rysowany tak samo
 * (głowa 14×11, uszka, ogonek, łapki, rumieńce, pyszczek „w”), zachowanie dopasowane do telefonu:
 * reaguje na porę dnia, pogodę, baterię, muzykę (kapele z mochi_bands.py), wydarzenia, powiadomienia,
 * kroki i czas przed ekranem. Animacja to kilka klatek przełączanych przez launcher (ViewFlipper),
 * więc rusza się nawet wtedy, gdy proces aplikacji śpi.
 */

/** Stan Mochi: głód, głaskanie, karmienie, poziom. */
object MochiState {
    private const val PREFS = "pixelwidget_mochi"
    const val REACT_MS = 40_000L

    class St(
        val hunger: Float, val pets: Int, val feeds: Int, val petAt: Long, val feedAt: Long,
        val name: String = "Mochi", val fur: String = "lavender", val hat: String = "auto", val eyewear: String = "none",
        val scarf: Boolean = false, val bow: String = "auto", val streak: Int = 0, val born: Long = 0L,
    ) {
        val level: Int get() = 1 + (sqrt((pets + feeds * 5).toDouble()) / 3).toInt()
    }

    val FURS = listOf(
        "lavender" to "lawendowe", "pink" to "różowe", "mint" to "miętowe", "white" to "białe",
        "black" to "czarne (gotyk)", "orange" to "rude", "blue" to "błękitne",
    )
    val HATS = listOf(
        "auto" to "wg pory roku i dnia", "none" to "bez czapki", "party" to "imprezowa", "santa" to "Mikołaja",
        "witch" to "wiedźmy", "crown" to "korona (od poz. 5)", "viking" to "wiking", "cap" to "czapka z daszkiem",
        "bandana" to "bandana", "nightcap" to "szlafmyca",
    )
    val EYEWEAR = listOf("none" to "bez okularów", "glasses" to "okulary", "shades" to "okulary przeciwsłoneczne")

    fun wardrobe(ctx: Context, name: String, fur: String, hat: String, eyewear: String, scarf: Boolean, bow: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("name", name.ifBlank { "Mochi" }).putString("fur", fur).putString("hat", hat)
            .putString("eyewear", eyewear).putBoolean("scarf", scarf).putString("bow", bow).apply()
    }

    fun load(ctx: Context): St {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val t = p.getLong("t", now)
        // głód rośnie ~6 pkt na godzinę (pełny po ok. 16 h)
        val hunger = min(100f, p.getFloat("hunger", 20f) + max(0L, now - t) / 3_600_000f * 6f)
        if (!p.contains("born")) p.edit().putLong("born", now).apply()
        return St(
            hunger, p.getInt("pets", 0), p.getInt("feeds", 0), p.getLong("petAt", 0L), p.getLong("feedAt", 0L),
            p.getString("name", "Mochi")!!, p.getString("fur", "lavender")!!, p.getString("hat", "auto")!!,
            p.getString("eyewear", "none")!!, p.getBoolean("scarf", false), p.getString("bow", "auto")!!,
            p.getInt("streak", 0), p.getLong("born", now),
        )
    }

    private fun store(ctx: Context, f: (St, android.content.SharedPreferences.Editor) -> Unit) {
        val s = load(ctx)
        val pr = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val e = pr.edit()
        e.putFloat("hunger", s.hunger).putLong("t", System.currentTimeMillis())
        // dni z rzędu, w które ktoś zajrzał do Mochi
        val today = java.util.Calendar.getInstance().let { it.get(java.util.Calendar.YEAR) * 1000 + it.get(java.util.Calendar.DAY_OF_YEAR) }
        val last = pr.getInt("visitDay", -1)
        if (last != today) {
            val yesterday = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
                .let { it.get(java.util.Calendar.YEAR) * 1000 + it.get(java.util.Calendar.DAY_OF_YEAR) }
            e.putInt("streak", if (last == yesterday) pr.getInt("streak", 0) + 1 else 1).putInt("visitDay", today)
        }
        f(s, e)
        e.apply()
    }

    fun pet(ctx: Context) = store(ctx) { s, e -> e.putInt("pets", s.pets + 1).putLong("petAt", System.currentTimeMillis()) }

    fun feed(ctx: Context) = store(ctx) { s, e ->
        e.putFloat("hunger", 0f).putInt("feeds", s.feeds + 1).putLong("feedAt", System.currentTimeMillis())
    }
}

/** Rozpoznawanie kapel rock/metal (baza z mochi_bands.py). */
object Bands {
    private val map: Map<String, Pair<String, Boolean>> by lazy {
        val m = HashMap<String, Pair<String, Boolean>>()
        for (item in BandData.RAW.split(';')) {
            val s = item.trim()
            val eq = s.lastIndexOf('=')
            if (eq <= 0) continue
            val amb = s.startsWith("!")
            m[s.substring(if (amb) 1 else 0, eq)] = s.substring(eq + 1) to amb
        }
        m
    }

    fun norm(s: String): String {
        var t = s.lowercase().replace("ł", "l").replace("ø", "o").replace("ß", "ss").replace("æ", "ae")
            .replace("'", "").replace("’", "").replace(".", "").replace("!", "")
        t = Normalizer.normalize(t, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "")
        return t.replace(Regex("[^a-z0-9]+"), " ").trim()
    }

    /** Gatunek (black, death, thrash, heavy, power, doom, folk, punk, glam, hard, rock, synth…) albo null. */
    fun genre(title: String, artist: String): String? {
        val a = norm(artist)
        map[a]?.let { return it.first }
        // wykonawca typu "Behemoth - Topic", "Mgła, Furia"
        for (part in a.split(" topic", " official", ",", " x ", " feat", " ft ").map { it.trim() }) {
            map[part]?.let { return it.first }
        }
        val t = norm(title)
        val dash = title.indexOf(" - ")
        if (dash > 0) map[norm(title.substring(0, dash))]?.let { return it.first }
        // nazwa gdzieś w tytule: tylko jednoznaczne, co najmniej 2 słowa albo 6 liter
        val words = t.split(' ')
        for (n in 3 downTo 1) {
            for (i in 0..words.size - n) {
                val key = words.subList(i, i + n).joinToString(" ")
                val hit = map[key] ?: continue
                if (!hit.second && (n > 1 || key.length >= 6)) return hit.first
            }
        }
        return null
    }
}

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

/** Rysowanie Mochi na siatce pikseli (1 jednostka = 1 piksel logiczny), port draw_mochi z mochi.py. */
object MochiArt {
    private val fp = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
    private lateinit var cv: Canvas

    private fun f(x: Int, y: Int, w: Int, h: Int, col: Int) {
        if (w <= 0 || h <= 0) return
        fp.color = col
        cv.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), fp)
    }

    private fun rr(x: Int, y: Int, w: Int, h: Int, col: Int) {
        if (w <= 2 || h <= 2) { f(x, y, w, h, col); return }
        f(x + 1, y, w - 2, h, col)
        f(x, y + 1, w, h - 2, col)
    }

    fun dim(c: Int, k: Float): Int = Color.argb(
        Color.alpha(c), (Color.red(c) * k).toInt().coerceIn(0, 255), (Color.green(c) * k).toInt().coerceIn(0, 255), (Color.blue(c) * k).toInt().coerceIn(0, 255)
    )

    class Colors(val out: Int, val body: Int, val pink: Int, val acc: Int, val eye: Int, val blanket: Int)

    @Volatile var fur: String = "lavender"

    fun furColor(f: String): Int = when (f) {
        "pink" -> 0xFFFFC2DC.toInt()
        "mint" -> 0xFFBFF2DA.toInt()
        "white" -> 0xFFF4F2F6.toInt()
        "black" -> 0xFF3A3346.toInt()
        "orange" -> 0xFFFFC58F.toInt()
        "blue" -> 0xFFBFD9FF.toInt()
        else -> 0xFFD9C8FF.toInt()
    }

    fun colors(cfg: Config): Colors {
        val body = furColor(fur)
        val black = fur == "black"
        val eye = if (black) 0xFFFFE066.toInt() else if (cfg.goth()) 0xFF1A0F22.toInt() else 0xFF2A1D38.toInt()
        return if (cfg.goth() || black) Colors(0xFF0F0A17.toInt(), body, 0xFFB45A9C.toInt(), 0xFFB3121F.toInt(), eye, 0xFF3A2350.toInt())
        else Colors(0xFF3B2A4A.toInt(), body, 0xFFFF8FB8.toInt(), cfg.accentColor, eye, 0xFF7AA7FF.toInt())
    }

    private const val WHITE = 0xFFFFFFFF.toInt()

    /** Mochi stoi stopami na linii [by], środek w [cx]. [t] = numer klatki (do animacji skrzydełek itp.). */
    fun draw(c: Canvas, cx0: Int, by: Int, t: Int, p: Pose, col: Colors) {
        cv = c
        val OUT = col.out
        val BODY = col.body
        val PINK = col.pink
        val ACC = col.acc
        val EYE = col.eye
        val SHADE = dim(BODY, 0.86f)
        val cx = cx0 + p.shake * (if (t % 2 == 0) 1 else -1)
        val dy = p.dy
        val hx0 = cx - 7 + p.tilt
        val hy0 = by - 19 + dy + p.headDy
        val bx0 = cx - 5
        val byy = by - 8 + dy
        val feet = arrayOf(intArrayOf(cx - 4, by - 2, 3, 2), intArrayOf(cx + 1, by - 2, 3, 2))
        val arms: List<IntArray> = when (p.arms) {
            "up_l" -> listOf(intArrayOf(cx - 8, byy - 4, 2, 4), intArrayOf(cx + 5, byy + 1, 2, 3))
            "up_r" -> listOf(intArrayOf(cx - 7, byy + 1, 2, 3), intArrayOf(cx + 6, byy - 4, 2, 4))
            "both_up" -> listOf(intArrayOf(cx - 8, byy - 4, 2, 4), intArrayOf(cx + 6, byy - 4, 2, 4))
            "front" -> listOf(intArrayOf(cx - 5, byy + 2, 3, 2), intArrayOf(cx + 2, byy + 2, 3, 2))
            "ears" -> listOf(intArrayOf(hx0 - 1, hy0 + 3, 2, 3), intArrayOf(hx0 + 13, hy0 + 3, 2, 3))
            "pet" -> listOf(intArrayOf(cx - 7, byy + 1, 2, 3), intArrayOf(cx + 6, byy - 1 + t % 2, 4, 2))
            "wave" -> listOf(intArrayOf(cx - 7, byy + 1, 2, 3), intArrayOf(cx + 6, byy - 4 + t % 2, 2, 4))
            "stretch" -> listOf(intArrayOf(cx - 9, byy - 6, 2, 5), intArrayOf(cx + 7, byy - 6, 2, 5))
            "umbrella" -> listOf(intArrayOf(cx - 7, byy + 1, 2, 3), intArrayOf(cx + 5, byy - 3, 2, 4))
            "horns" -> {
                // rogi z dłoni: ręce w górze, pięść i dwa palce
                val up = t % 2
                listOf(
                    intArrayOf(cx - 9, byy - 5 + up, 2, 5), intArrayOf(cx - 10, byy - 8 + up, 1, 2), intArrayOf(cx - 8, byy - 8 + up, 1, 2),
                    intArrayOf(cx + 7, byy - 5 + up, 2, 5), intArrayOf(cx + 6, byy - 8 + up, 1, 2), intArrayOf(cx + 8, byy - 8 + up, 1, 2),
                )
            }
            else -> listOf(intArrayOf(cx - 7, byy + 1, 2, 3), intArrayOf(cx + 5, byy + 1, 2, 3))
        }
        val wag = p.wag
        val tail = listOf(cx + 5 to by - 4 + dy, cx + 6 to by - 5 + dy, cx + 7 to by - 6 + dy + wag, cx + 7 to by - 7 + dy + wag)
        val ears = ArrayList<Pair<Int, Int>>()
        for (side in 0..1) {
            val ex = hx0 + if (side == 0) 1 else 10
            ears += listOf(ex to hy0 - 1, ex + 1 to hy0 - 1, ex + 2 to hy0 - 1, ex + (if (side == 0) 0 else 2) to hy0 - 2,
                ex + 1 to hy0 - 2, ex + (if (side == 0) 0 else 2) to hy0 - 3)
        }
        val earPts = if (p.earsDown) ears.filter { it.second >= hy0 - 2 }.map { it.first to it.second + 1 } else ears
        val hc = p.hair?.first ?: 0
        val sw = p.hairSwing
        when (p.hair?.second) {
            "big" -> {
                rr(hx0 - 4, hy0 - 5, 22, 15, OUT); rr(hx0 - 3, hy0 - 4, 20, 13, hc)
                for (k in 0 until 20 step 3) f(hx0 - 3 + k, hy0 - 4 + k % 2, 1, 1, dim(hc, 0.8f))
            }
            "long" -> { rr(hx0 - 2, hy0 - 1, 18, 14 + sw, OUT); rr(hx0 - 1, hy0, 16, 12 + sw, hc) }
        }
        // skrzydełka nietoperza (gotycki Mochi) machają co klatkę
        if (p.goth && !p.blanket) {
            val fl = t % 2
            val wc = 0xFF7A58B8.toInt()
            val wd = 0xFF4A3478.toInt()
            val pts = listOf(0 to 1, 1 to -fl, 2 to -1 - fl, 3 to -2 - fl, 4 to -1 - fl, 3 to 0, 4 to 1, 2 to 1, 3 to 2, 1 to 2, 2 to 3, 0 to 3, 1 to 1, 2 to -fl)
            for (sgn in intArrayOf(-1, 1)) {
                val ax = if (sgn < 0) bx0 - 1 else bx0 + 10
                val cells = pts.map { (dx, dyw) -> ax + sgn * dx to byy + dyw }
                for ((x, y) in cells) f(x - 1, y - 1, 3, 3, OUT)
                cells.forEachIndexed { i, (x, y) -> f(x, y, 1, 1, if (i in intArrayOf(5, 7, 9, 11)) wd else wc) }
            }
        }
        // obrys
        if (!p.blanket) {
            rr(bx0 - 1, byy - 1, 12, 9, OUT)
            for (r in feet) rr(r[0] - 1, r[1] - 1, r[2] + 2, r[3] + 2, OUT)
            for (r in arms) rr(r[0] - 1, r[1] - 1, r[2] + 2, r[3] + 2, OUT)
            for ((x, y) in tail) f(x - 1, y - 1, 3, 3, OUT)
        }
        rr(hx0 - 1, hy0 - 1, 16, 13, OUT)
        for ((x, y) in earPts) f(x - 1, y - 1, 3, 3, OUT)
        if (p.headphones) {
            f(hx0 + 1, hy0 - 3, 12, 3, OUT)
            rr(hx0 - 2, hy0 + 2, 4, 6, OUT)
            rr(hx0 + 12, hy0 + 2, 4, 6, OUT)
        }
        // wypełnienie
        if (!p.blanket) {
            for ((x, y) in tail) f(x, y, 1, 1, SHADE)
            for (r in feet) rr(r[0], r[1], r[2], r[3], SHADE)
            rr(bx0, byy, 10, 7, BODY)
            f(bx0 + 3, byy + 2, 4, 3, if (BODY == 0xFF3A3346.toInt()) 0xFF5A5068.toInt() else WHITE)
        }
        for ((x, y) in earPts) f(x, y, 1, 1, BODY)
        if (!p.earsDown) { f(hx0 + 2, hy0 - 1, 1, 1, PINK); f(hx0 + 11, hy0 - 1, 1, 1, PINK) }
        rr(hx0, hy0, 14, 11, BODY)
        if (p.paint != null) rr(hx0 + 1, hy0 + 1, 12, 9, 0xFFF4F2F6.toInt())
        // twarz
        val ex1 = hx0 + 3
        val ex2 = hx0 + 9
        val ey = hy0 + 4
        for (ex in intArrayOf(ex1, ex2)) {
            when (p.eyes) {
                "closed", "sleep" -> f(ex, ey + 1, 2, 1, EYE)
                "happy" -> { f(ex, ey + 1, 1, 1, EYE); f(ex + 1, ey, 1, 1, EYE); f(ex + 2, ey + 1, 1, 1, EYE) }
                "dizzy" -> {
                    val ph = t % 4
                    listOf(0 to 0, 1 to 0, 1 to 1, 0 to 1).forEachIndexed { k, (a, b) -> if (k != ph) f(ex + a, ey + b, 1, 1, EYE) }
                }
                "wide" -> { f(ex, ey - 1, 2, 3, EYE); f(ex, ey - 1, 1, 1, WHITE) }
                "angry" -> { f(ex, ey + 1, 2, 1, EYE); f(ex + if (ex == ex1) 1 else 0, ey, 1, 1, EYE) }
                else -> {
                    val x = ex + max(0, p.look)
                    f(x, ey, 2, 2, EYE)
                    f(x + if (p.look >= 0) 1 else 0, ey, 1, 1, WHITE)
                }
            }
        }
        f(hx0 + 1, hy0 + 7, 2, 1, PINK)
        f(hx0 + 11, hy0 + 7, 2, 1, PINK)
        val mx = hx0 + 7
        val my = hy0 + 7
        when (p.mouth) {
            "open" -> { f(mx - 1, my, 2, 2, EYE); f(mx - 1, my + 1, 2, 1, PINK) }
            "o" -> f(mx - 1, my, 2, 2, EYE)
            "flat" -> f(mx - 1, my, 2, 1, EYE)
            "chew" -> f(mx - 1, my, 2, 1 + t % 2, EYE)
            else -> for ((dx, dyy) in listOf(-2 to 0, -1 to 1, 0 to 0, 1 to 1, 2 to 0)) f(mx + dx, my + dyy, 1, 1, EYE)
        }
        if (p.goth && p.paint == null && p.mouth != "o") f(mx + 1, my + 1, 1, 1, WHITE)   // mały kieł
        when (p.paint) {
            "corpse" -> { f(ex1 - 1, ey - 1, 4, 1, EYE); f(ex2 - 1, ey - 1, 4, 1, EYE); f(ex1, ey + 2, 1, 2, EYE); f(ex2 + 1, ey + 2, 1, 2, EYE); f(mx, my + 2, 1, 1, EYE) }
            "glam" -> { f(ex2 + 2, ey - 2, 1, 3, 0xFF5BC0FF.toInt()); f(ex2 + 1, ey - 1, 3, 1, 0xFF5BC0FF.toInt()); f(mx - 1, my, 3, 1, 0xFFE5323B.toInt()) }
            "pale" -> { f(ex1, ey - 1, 2, 1, 0xFF6A2F6E.toInt()); f(ex2, ey - 1, 2, 1, 0xFF6A2F6E.toInt()) }
        }
        if (p.glasses) {
            for (ex in intArrayOf(ex1, ex2)) {
                f(ex - 1, ey - 1, 4, 1, EYE); f(ex - 1, ey + 2, 4, 1, EYE); f(ex - 1, ey - 1, 1, 4, EYE); f(ex + 2, ey - 1, 1, 4, EYE)
            }
            f(ex1 + 3, ey, 3, 1, EYE)
        }
        if (p.headphones) {
            f(hx0 + 2, hy0 - 2, 10, 1, ACC)
            rr(hx0 - 1, hy0 + 3, 2, 4, ACC)
            rr(hx0 + 13, hy0 + 3, 2, 4, ACC)
        }
        if (p.shades) {
            f(hx0 + 2, hy0 + 4, 10, 2, EYE)
            f(hx0 + 3, hy0 + 4, 1, 1, WHITE)
            f(hx0 + 9, hy0 + 4, 1, 1, WHITE)
        }
        if (p.scarf && !p.blanket) {
            val sc = 0xFFE5323B.toInt()
            f(bx0 - 1, byy - 1, 12, 2, sc)
            f(bx0 + 7, byy + 1, 2, 3 + t % 2, sc)
            f(bx0 + 1, byy, 1, 1, WHITE)
        }
        if (p.goth && !p.blanket && !p.scarf) {
            f(bx0 + 1, byy, 8, 1, 0xFF0D0A12.toInt())
            f(bx0 + 4, byy, 2, 1, 0xFFD01F2E.toInt())
            f(bx0 + 4, byy + 1, 1, 1, 0xFFFF6B78.toInt())
        }
        if (p.bow && p.hat == null && p.hair == null) {
            val bc = if (p.goth) 0xFF1A1420.toInt() else 0xFFFF5FA2.toInt()
            val bxx = hx0 + 10
            f(bxx - 1, hy0 - 1, 2, 2, bc)
            f(bxx + 2, hy0 - 1, 2, 2, bc)
            f(bxx + 1, hy0 - 1, 1, 2, if (p.goth) 0xFFD01F2E.toInt() else dim(bc, 0.7f))
        }
        when (p.hair?.second) {
            "long" -> {
                val d = if (Color.red(hc) + Color.green(hc) > 120) dim(hc, 0.7f) else dim(hc, 1.5f)
                f(hx0 + 1, hy0, 12, 2, hc)
                f(hx0, hy0 + 1, 2, 11 + sw, hc)
                f(hx0 + 12, hy0 + 1, 2, 11 + sw, hc)
                f(hx0 + 1, hy0 + 3, 1, 9 + sw, d)
                f(hx0 + 12, hy0 + 3, 1, 9 + sw, d)
            }
            "big" -> {
                f(hx0 + 1, hy0 - 1, 12, 2, hc); f(hx0 - 1, hy0 + 1, 2, 9, hc); f(hx0 + 13, hy0 + 1, 2, 9, hc)
                for (k in intArrayOf(2, 6, 10)) f(hx0 + k, hy0, 2, 1, hc)
            }
            "mohawk" -> {
                rr(hx0 + 4, hy0 - 7, 6, 8, OUT)
                for (k in 0 until 4) f(hx0 + 5 + k, hy0 - 6 + k % 2, 1, 6 - k % 2, hc)
                f(hx0 + 6, hy0 - 6, 1, 6, dim(hc, 0.75f))
            }
        }
        p.hat?.let { drawHat(it, hx0, hy0, t, col) }
        if (p.blanket) {
            val bc = col.blanket
            val sh = if (p.shake != 0) t % 2 else 0
            val top = hy0 + 8
            rr(hx0 - 2 + sh, top - 1, 18, by - top + 1, OUT)
            rr(hx0 - 1 + sh, top, 16, by - top - 1, bc)
            var k = hx0 + 1
            while (k < hx0 + 14) {
                f(k + sh, top + 2 + (k % 2) * 2, 1, 1, dim(bc, 0.75f))
                f(k + 1 + sh, top + 5 - k % 2, 1, 1, WHITE)
                k += 3
            }
            f(hx0 + 2 + sh, top, 3, 1, BODY)
            f(hx0 + 9 + sh, top, 3, 1, BODY)
        }
        p.prop?.let { drawProp(it, cx, by, hx0, hy0, byy, t, col) }
        if (!p.blanket) for (r in arms) rr(r[0], r[1], r[2], r[3], BODY)
    }

    private fun drawHat(hat: String, hx0: Int, hy0: Int, t: Int, col: Colors) {
        val OUT = col.out
        when (hat) {
            "party" -> {
                for (k in 0 until 5) {
                    val w = 5 - k
                    f(hx0 + 5 + (5 - w) / 2, hy0 - 2 - k, w, 1, if (k % 2 == 0) 0xFFFF5FA2.toInt() else 0xFFFFD75E.toInt())
                }
                f(hx0 + 7, hy0 - 8, 1, 1, 0xFF7FE3D0.toInt())
            }
            "santa" -> {
                f(hx0 + 2, hy0 - 1, 10, 2, WHITE)
                for (k in 0 until 4) f(hx0 + 3 + k, hy0 - 2 - k, 8 - k * 2, 1, 0xFFE5323B.toInt())
                f(hx0 + 10, hy0 - 5, 2, 2, WHITE)
            }
            "nightcap" -> {
                val c = 0xFF6F7CFF.toInt()
                for (k in 0 until 3) f(hx0 + 3 + k, hy0 - 1 - k, 9 - k, 1, c)
                f(hx0 + 12, hy0 - 2, 2, 1, c)
                f(hx0 + 14, hy0 - 1, 2, 2, 0xFFFFF5B0.toInt())
            }
            "witch" -> {
                f(hx0 - 1, hy0 - 1, 16, 1, 0xFF3B2A5A.toInt())
                for (k in 0 until 5) f(hx0 + 4 + k / 2, hy0 - 2 - k, 6 - k, 1, 0xFF5A3F8F.toInt())
                f(hx0 + 5, hy0 - 3, 4, 1, 0xFFFF9F1C.toInt())
            }
            "crown" -> {
                val y = hy0 - 3
                f(hx0 + 4, y, 6, 2, 0xFFFFD75E.toInt())
                for (k in intArrayOf(0, 2, 5)) f(hx0 + 4 + k, y - 1, 1, 1, 0xFFFFD75E.toInt())
                f(hx0 + 6, y, 1, 1, 0xFFFF5FA2.toInt())
            }
            "viking" -> {
                rr(hx0 + 1, hy0 - 4, 12, 5, OUT)
                rr(hx0 + 2, hy0 - 3, 10, 4, 0xFF9AA0AD.toInt())
                f(hx0 + 2, hy0, 10, 1, 0xFF6F7480.toInt())
                f(hx0 + 6, hy0 - 3, 2, 3, 0xFFC9CCD6.toInt())
                val horn = 0xFFFFF5D6.toInt()
                f(hx0 - 1, hy0 - 3, 3, 3, OUT); f(hx0 - 2, hy0 - 6, 3, 4, OUT); f(hx0, hy0 - 2, 2, 1, horn); f(hx0, hy0 - 4, 1, 2, horn); f(hx0 - 1, hy0 - 5, 1, 2, horn)
                f(hx0 + 12, hy0 - 3, 3, 3, OUT); f(hx0 + 13, hy0 - 6, 3, 4, OUT); f(hx0 + 12, hy0 - 2, 2, 1, horn); f(hx0 + 13, hy0 - 4, 1, 2, horn); f(hx0 + 14, hy0 - 5, 1, 2, horn)
            }
            "cap" -> {
                rr(hx0, hy0 - 3, 14, 5, OUT)
                rr(hx0 + 1, hy0 - 2, 12, 3, 0xFFD8262F.toInt())
                f(hx0 + 5, hy0, 4, 1, 0xFF16141C.toInt())
                f(hx0 + 6, hy0 - 2, 2, 1, WHITE)
            }
            "bandana" -> {
                val r = 0xFFD8262F.toInt()
                f(hx0, hy0 + 1, 14, 2, r)
                for (k in 1 until 13 step 3) f(hx0 + k, hy0 + 1, 1, 1, WHITE)
                f(hx0 + 14, hy0 + 2, 2, 1, r)
                f(hx0 + 15, hy0 + 3, 1, 2 + t % 2, r)
            }
        }
    }

    private fun drawProp(prop: String, cx: Int, by: Int, hx0: Int, hy0: Int, byy: Int, t: Int, col: Colors) {
        val OUT = col.out
        when (prop) {
            "umbrella" -> {
                val c1 = col.acc
                val c2 = 0xFFFFFFFF.toInt()
                val top = hy0 - 7
                f(cx + 6, top + 3, 1, byy - top - 1, OUT)                 // rączka
                rr(cx - 6, top - 1, 26, 5, OUT)
                for (i in 0 until 24) f(cx - 5 + i, top + (if (i in 3..20) 0 else 1), 1, if (i in 3..20) 3 else 2, if ((i / 4) % 2 == 0) c1 else c2)
            }
            "mug" -> {
                rr(cx - 3, byy, 7, 6, OUT)
                f(cx - 2, byy + 1, 5, 4, 0xFFFFFFFF.toInt())
                f(cx - 2, byy + 1, 5, 1, 0xFF8B5A3C.toInt())
                f(cx + 4, byy + 2, 2, 2, OUT)
            }
            "book" -> {
                rr(cx - 6, byy - 1, 13, 7, OUT)
                f(cx - 5, byy, 5, 5, 0xFFFFF5D6.toInt())
                f(cx + 1, byy, 5, 5, 0xFFFFF5D6.toInt())
                f(cx, byy, 1, 5, col.acc)
                for (k in 0 until 3) { f(cx - 4, byy + 1 + k * 2 - (if (k == 2) 1 else 0), 3, 1, 0xFF9A8F7A.toInt()); f(cx + 2, byy + 1 + k * 2 - (if (k == 2) 1 else 0), 3, 1, 0xFF9A8F7A.toInt()) }
            }
            "bowl", "bowl_full" -> {
                val x = cx + 9
                rr(x - 1, by - 5, 10, 6, OUT)
                f(x, by - 4, 8, 4, col.acc)
                f(x + 1, by - 1, 6, 1, dim(col.acc, 0.7f))
                if (prop == "bowl_full") for (k in 0 until 3) f(x + 1 + k * 2, by - 6 + (k + t) % 2, 2, 2, 0xFFFFB36B.toInt())
            }
            "bell" -> {
                val x = cx + 9
                val y = byy - 6 + t % 2
                rr(x - 1, y - 1, 7, 7, OUT)
                f(x, y + 1, 5, 4, 0xFFFFD75E.toInt())
                f(x + 1, y, 3, 1, 0xFFFFD75E.toInt())
                f(x + 2, y + 5, 1, 1, OUT)
            }
            "fan" -> {
                val x = cx + 8
                val y = byy - 8
                f(x, y + 4, 1, 5, OUT)
                val open = t % 2 == 0
                for (k in 0 until 5) f(x - 2 + k, y + (if (open) k % 2 else 1), 1, 4 - (if (open) k % 2 else 0), if (k % 2 == 0) 0xFFFF8FB8.toInt() else 0xFFFFFFFF.toInt())
            }
            "keys" -> {
                rr(cx - 9, byy + 2, 19, 5, OUT)
                for (k in 0 until 8) f(cx - 8 + k * 2, byy + 3, 1, 3, 0xFFFFFFFF.toInt())
                for (k in intArrayOf(0, 1, 3, 4, 5)) f(cx - 7 + k * 2, byy + 3, 1, 2, 0xFF1A1420.toInt())
            }
            "guitar" -> {
                val rows = listOf("..........hh", ".........nh.", "........n...", ".......n....", "......n.....", ".bbbbn......", "bbbwsbb.....", "bbbwsbb.....", ".bbbbb......")
                val x = cx - 7
                val y = byy - 3
                for ((j, row) in rows.withIndex()) for ((i, ch) in row.withIndex()) if (ch != '.') f(x + i - 1, y + j, 3, 1, OUT)
                for ((j, row) in rows.withIndex()) for ((i, ch) in row.withIndex()) {
                    val c = when (ch) { 'b' -> col.acc; 'w' -> 0xFF2A1D38.toInt(); 's' -> 0xFFFFFFFF.toInt(); 'n' -> 0xFF8B5A3C.toInt(); 'h' -> 0xFFC9CCD6.toInt(); else -> 0 }
                    if (c != 0) f(x + i, y + j, 1, 1, c)
                }
            }
        }
    }

    /** Efekty wokół Mochi; [t] = klatka 0..n-1, przesuwa elementy w górę/dół. */
    fun drawFx(c: Canvas, fx: String, cx: Int, by: Int, t: Int, n: Int, w: Int, col: Colors) {
        cv = c
        val ph = t
        when (fx) {
            "hearts" -> for (k in 0 until 3) {
                val x = cx - 12 + k * 11
                val y = by - 24 - ((ph + k) % n) * 3
                heart(x, y, if (k == 1) 0xFFFF5FA2.toInt() else 0xFFFF8FB8.toInt(), col.out)
            }
            "notes" -> for (k in 0 until 3) {
                val x = cx + (if (k % 2 == 0) -14 else 11) + k
                val y = by - 18 - ((ph + k * 2) % n) * 3
                note(x, y, if (k == 1) col.acc else 0xFFFFFFFF.toInt(), col.out)
            }
            "zzz" -> for (k in 0 until 3) {
                val x = cx + 9 + k * 4 + (ph + k) % 2
                val y = by - 18 - k * 5 - ph % 2
                zz(x, y, 0xFFFFFFFF.toInt(), col.out, if (k == 2) 4 else 3)
            }
            "rain" -> {
                var i = 0
                while (i < w) {
                    val y0 = ((i * 7 + ph * 5) % 30)
                    f(i, by - 32 + y0, 1, 2, 0xFF7AB8FF.toInt())
                    i += 4
                }
            }
            "snow" -> {
                var i = 1
                while (i < w) {
                    val y0 = ((i * 5 + ph * 3) % 30)
                    f(i, by - 32 + y0, 1, 1, 0xFFFFFFFF.toInt())
                    i += 5
                }
            }
            "spark", "sparkle", "stars" -> for (k in 0 until 4) {
                if ((k + ph) % 2 != 0) continue
                val x = cx + listOf(-15, 13, -10, 16)[k]
                val y = by - listOf(20, 24, 30, 12)[k]
                val cc = if (fx == "stars") 0xFFFFF5B0.toInt() else 0xFFFFD75E.toInt()
                f(x, y - 1, 1, 3, cc); f(x - 1, y, 3, 1, cc)
            }
            "sweat" -> {
                val x = cx + 7
                val y = by - 20 + ph % n
                f(x, y, 1, 1, 0xFF9FD8FF.toInt()); f(x - 1, y + 1, 3, 2, 0xFF9FD8FF.toInt())
            }
            "steam" -> for (k in 0 until 2) {
                val x = cx - 1 + k * 2 + (ph + k) % 2
                f(x, by - 13 - (ph % 2) - k * 2, 1, 2, 0xCCFFFFFF.toInt())
            }
            "excl" -> {
                val x = cx + 10
                val y = by - 26 - ph % 2
                f(x - 1, y - 1, 4, 9, col.out)
                f(x, y, 2, 5, 0xFFFFD75E.toInt()); f(x, y + 6, 2, 1, 0xFFFFD75E.toInt())
            }
            "confetti" -> {
                val cols = intArrayOf(0xFFFF5FA2.toInt(), 0xFFFFD75E.toInt(), 0xFF7FE3D0.toInt(), 0xFF8C7BFF.toInt())
                for (k in 0 until 12) f((k * 11 + ph * 3) % w, by - 34 + (k * 7 + ph * 4) % 30, 1, 1, cols[k % 4])
            }
        }
    }

    private fun heart(x: Int, y: Int, c: Int, out: Int) {
        val rows = listOf(".x.x.", "xxxxx", ".xxx.", "..x..")
        for ((j, r) in rows.withIndex()) for ((i, ch) in r.withIndex()) if (ch == 'x') f(x + i - 1, y + j - 1, 3, 3, out)
        for ((j, r) in rows.withIndex()) for ((i, ch) in r.withIndex()) if (ch == 'x') f(x + i, y + j, 1, 1, c)
    }

    private fun note(x: Int, y: Int, c: Int, out: Int) {
        val rows = listOf("..xx", "..xx", "..x.", "..x.", "xxx.", "xxx.")
        for ((j, r) in rows.withIndex()) for ((i, ch) in r.withIndex()) if (ch == 'x') f(x + i - 1, y + j - 1, 3, 3, out)
        for ((j, r) in rows.withIndex()) for ((i, ch) in r.withIndex()) if (ch == 'x') f(x + i, y + j, 1, 1, c)
    }

    private fun zz(x: Int, y: Int, c: Int, out: Int, s: Int) {
        f(x - 1, y - 1, s + 2, s + 2, out)
        f(x, y, s, 1, c)
        for (k in 1 until s - 1) f(x + s - 1 - k, y + k, 1, 1, c)
        f(x, y + s - 1, s, 1, c)
    }

    /** Animacja: poza w klatce [t] z [n] (podskok, mrugnięcie, ogonek, taniec, headbang). */
    fun frame(scene: MochiScene, t: Int, n: Int): Pose {
        val p = Pose()
        scene.base(p)
        val wagSeq = intArrayOf(-1, 0, 1, 0)
        p.wag = wagSeq[t % 4]
        when (scene.anim) {
            "dance" -> {
                p.dy = if (t % 2 == 1) 1 else 0
                p.tilt = if (t % 4 == 1) -1 else if (t % 4 == 3) 1 else 0
                if (p.arms == "side") p.arms = listOf("up_l", "front", "up_r", "both_up")[t % 4]
            }
            "rock" -> {
                p.headDy = if (t % 2 == 0) 0 else 2
                p.hairSwing = if (t % 2 == 0) 0 else 2
                p.dy = if (t % 2 == 1) 1 else 0
            }
            "pet" -> { p.dy = if (t % 2 == 1) -1 else 0 }
            "worry" -> {
                p.look = listOf(-1, 0, 1, 0)[t % 4]
                p.dy = if (t % 4 == 2) 1 else 0
                if (t % 4 == 3) p.mouth = "o"
            }
            "panic" -> {
                p.dy = if (t % 2 == 0) -1 else 1
                p.tilt = if (t % 2 == 0) -1 else 1
                p.look = if (t % 2 == 0) -1 else 1
                p.arms = if (t % 2 == 0) "wave" else "both_up"
                if (t % 4 == 3) p.shake = 1
            }
            "panic2" -> {
                p.dy = listOf(-2, 1, -1, 1)[t % 4]
                p.tilt = listOf(-1, 1, 1, -1)[t % 4]
                p.look = if (t % 2 == 0) -1 else 1
                p.arms = listOf("both_up", "wave", "ears", "both_up")[t % 4]
                p.eyes = if (t % 2 == 0) "wide" else "dizzy"
                p.mouth = if (t % 2 == 0) "open" else "o"
                p.shake = 1
            }
            "wave" -> { p.arms = "wave" }
            "look" -> { p.look = listOf(0, 1, 0, -1)[t % 4]; if (t == n - 1) p.eyes = "closed" }
            "sleep" -> { if (p.blanket) p.dy = 0 }
            "stretch" -> { if (t % 2 == 1) p.arms = "both_up" }
            "hungry" -> { p.look = if (t % 2 == 0) 1 else 0 }
            else -> {
                p.dy = if (t == 1) 1 else 0
                if (t == n - 1 && p.eyes == "open") p.eyes = "closed"   // mrugnięcie
            }
        }
        return p
    }
}
