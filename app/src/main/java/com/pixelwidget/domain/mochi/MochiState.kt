package com.pixelwidget.domain.mochi

import android.content.Context
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min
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
