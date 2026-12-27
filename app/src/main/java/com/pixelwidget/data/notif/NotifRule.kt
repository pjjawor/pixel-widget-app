package com.pixelwidget.data.notif

import com.pixelwidget.core.Format
import org.json.JSONArray
import org.json.JSONObject

/** Nowe powiadomienie sprowadzone do prostych danych (bez klas Androida — reguły da się sprawdzić w teście). */
data class NotifEvent(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    /** kto napisał ostatnią wiadomość (komunikatory) */
    val sender: String = "",
    /** nazwa rozmowy lub grupy (komunikatory) */
    val chat: String = "",
    val group: Boolean = false,
    val at: Long = 0L,
    val clearable: Boolean = true,
    val canReply: Boolean = false,
    /** aplikacja sama gra dźwięk (jej powiadomienia nie są wyciszone w systemie) */
    val appSound: Boolean = false,
) {
    /** Jedna rozmowa: do tłumienia serii i pilnowania, żeby nie odpowiadać dwa razy. */
    val conversation: String get() = pkg + "|" + NotifEngine.norm(chat.ifBlank { sender.ifBlank { title } })
}

/** Reguła: kiedy (wszystkie warunki naraz) i co zrobić. Puste pole = warunek nie obowiązuje. */
data class NotifRule(
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val name: String = "",
    val on: Boolean = true,
    // ---- kiedy ----
    val apps: List<String> = emptyList(),
    val person: String = "",
    val words: String = "",
    val notWords: String = "",
    /** bity: 1 = poniedziałek … 64 = niedziela; 0 = codziennie */
    val days: Int = 0,
    /** minuty doby; -1 = cała doba */
    val from: Int = -1,
    val to: Int = -1,
    // ---- co ----
    /** keep = jak dotąd, own = własny dźwięk i wibracja, silent = cicho (dla aplikacji z przejętym dźwiękiem) */
    val alert: String = KEEP,
    /** "" = domyślny dźwięk powiadomień, "none" = bez dźwięku, inaczej adres dźwięku */
    val sound: String = "",
    val vib: String = "short",
    /** sekundy: w tym czasie kolejne wiadomości z tej samej rozmowy nie grają */
    val burst: Int = 60,
    val hide: Boolean = false,
    /** minuty; 0 = nie odkładaj */
    val snooze: Int = 0,
    /** co ile minut przypominać; 0 = wcale */
    val remindMin: Int = 0,
    val remindMax: Int = 3,
    val reply: String = "",
    /** minuty: najwyżej jedna odpowiedź na rozmowę w tym czasie */
    val replyEvery: Int = 120,
    /** "" = nie czytaj, "headphones" = tylko na słuchawkach, "always" = zawsze */
    val speak: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("on", on).put("apps", JSONArray(apps)).put("person", person).put("words", words)
        .put("notWords", notWords).put("days", days).put("from", from).put("to", to).put("alert", alert).put("sound", sound).put("vib", vib).put("burst", burst)
        .put("hide", hide).put("snooze", snooze).put("remindMin", remindMin).put("remindMax", remindMax).put("reply", reply).put("replyEvery", replyEvery).put("speak", speak)

    fun conditions(label: (String) -> String): String = buildList {
        add(if (apps.isEmpty()) "każda aplikacja" else apps.joinToString(", ", transform = label))
        if (person.isNotBlank()) add("od: ${person.trim()}")
        if (words.isNotBlank()) add("zawiera: ${words.trim()}")
        if (notWords.isNotBlank()) add("bez: ${notWords.trim()}")
        if (days != 0 && days != ALL_DAYS) add(DAYS.filterIndexed { i, _ -> days shr i and 1 == 1 }.joinToString(" "))
        if (timed) add("${Format.hm(from)}–${Format.hm(to)}")
    }.joinToString(" · ")

    fun actions(): String = buildList {
        if (hide) add("ukryj")
        if (snooze > 0) add("odłóż na ${Format.minutes(snooze)}")
        if (!hide) {
            when (alert) { OWN -> add(if (sound == NO_SOUND) "tylko wibracja" else "własny dźwięk"); SILENT -> add("bez dźwięku") }
            if (remindMin > 0) add("przypominaj co ${Format.minutes(remindMin)}")
            if (speak.isNotEmpty()) add(if (speak == "always") "przeczytaj na głos" else "przeczytaj na słuchawkach")
        }
        if (reply.isNotBlank()) add("odpowiedz automatycznie")
    }.joinToString(" · ").ifEmpty { NOTHING }

    /** Reguła bez żadnej akcji: chroni pasujące powiadomienia przed regułami niżej na liście. */
    val isException: Boolean get() = actions() == NOTHING

    fun title(label: (String) -> String): String = name.ifBlank { person.trim().ifEmpty { words.trim().ifEmpty { apps.firstOrNull()?.let(label) ?: "Reguła" } } }

    val timed: Boolean get() = from in 0..1439 && to in 0..1439 && from != to

    /** Co jest nie tak z regułą (null = można zapisać). */
    fun problem(): String? = when {
        hide && apps.isEmpty() && person.isBlank() && words.isBlank() -> "Ta reguła ukryłaby wszystkie powiadomienia. Wybierz aplikację, osobę albo słowo."
        reply.isNotBlank() && apps.isEmpty() -> "Automatyczna odpowiedź wymaga wybrania aplikacji."
        from >= 0 && from == to -> "Godzina początku i końca jest taka sama."
        else -> null
    }

    companion object {
        private const val NOTHING = "nic nie rób (wyjątek)"
        const val KEEP = "keep"
        const val OWN = "own"
        const val SILENT = "silent"
        const val NO_SOUND = "none"
        const val ALL_DAYS = 127
        val DAYS = listOf("pn", "wt", "śr", "cz", "pt", "sb", "nd")

        fun fromJson(o: JSONObject): NotifRule {
            val d = NotifRule(id = o.optString("id"))
            val a = o.optJSONArray("apps") ?: JSONArray()
            return NotifRule(
                id = d.id.ifBlank { java.util.UUID.randomUUID().toString().take(8) }, name = o.optString("name"), on = o.optBoolean("on", true),
                apps = (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }.distinct(),
                person = o.optString("person"), words = o.optString("words"), notWords = o.optString("notWords"),
                days = o.optInt("days").coerceIn(0, ALL_DAYS), from = o.optInt("from", -1).coerceIn(-1, 1439), to = o.optInt("to", -1).coerceIn(-1, 1439),
                alert = o.optString("alert", KEEP).takeIf { it in listOf(KEEP, OWN, SILENT) } ?: KEEP, sound = o.optString("sound"), vib = o.optString("vib", d.vib),
                burst = o.optInt("burst", d.burst).coerceIn(0, 86_400), hide = o.optBoolean("hide"), snooze = o.optInt("snooze").coerceIn(0, 7 * 1440),
                remindMin = o.optInt("remindMin").coerceIn(0, 1440), remindMax = o.optInt("remindMax", d.remindMax).coerceIn(1, 50),
                reply = o.optString("reply"), replyEvery = o.optInt("replyEvery", d.replyEvery).coerceIn(1, 7 * 1440), speak = o.optString("speak"),
            )
        }

        fun list(json: String?): List<NotifRule> = try {
            val a = JSONArray(json ?: "[]")
            (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { fromJson(it) } }.distinctBy { it.id }
        } catch (_: Throwable) { emptyList() }

        fun json(rules: List<NotifRule>): String = JSONArray(rules.map { it.toJson() }).toString()
    }
}
