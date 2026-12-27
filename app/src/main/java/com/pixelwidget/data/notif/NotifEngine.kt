package com.pixelwidget.data.notif

import com.pixelwidget.core.Format
import com.pixelwidget.core.Text
import java.util.Calendar

/** Ustawienia modułu wspólne dla wszystkich reguł. */
data class NotifOpts(
    val on: Boolean = false,
    val history: Boolean = true,
    /** ile dni trzymać historię */
    val keepDays: Int = 7,
    /** aplikacje wyciszone w systemie, za które gra Pixel Widget */
    val takeover: Set<String> = emptySet(),
    val sound: String = "",
    val vib: String = "short",
    val burst: Int = 60,
    /** aplikacje pomijane w historii */
    val skip: Set<String> = emptySet(),
)

/** Stan telefonu w chwili powiadomienia. */
data class PhoneState(
    /** „Nie przeszkadzać” nie przepuszcza tego powiadomienia */
    val dnd: Boolean = false,
    /** 0 = wyciszony, 1 = wibracje, 2 = dźwięk */
    val ringer: Int = 2,
    val inCall: Boolean = false,
    val headphones: Boolean = false,
)

/** Co zrobić z powiadomieniem; [notes] trafia do historii, żeby było widać, co i dlaczego się stało. */
data class NotifPlan(
    val rule: NotifRule? = null,
    val hide: Boolean = false,
    val snoozeMin: Int = 0,
    /** null = nie graj, "" = domyślny dźwięk, inaczej adres dźwięku */
    val sound: String? = null,
    val vib: String? = null,
    val speak: Boolean = false,
    val reply: String? = null,
    val remindMin: Int = 0,
    val remindMax: Int = 0,
    val notes: List<String> = emptyList(),
) { val outcome: String get() = notes.joinToString(" · ") }

/** Dopasowanie reguł i decyzja, co zrobić. Same obliczenia: bez Androida, zegara i zapisu. */
object NotifEngine {
    private val INVISIBLE = Regex("\\p{Cf}")
    private val SPACES = Regex("\\s+")
    private val COUNT = Regex("\\s*\\(\\d+[^)]*\\)\\s*$")

    /** Porównywanie bez wielkości liter, polskich znaków i niewidocznych znaków, które komunikatory dokładają do nazw. */
    fun norm(s: String): String = Text.plain(s).replace(INVISIBLE, "").replace(SPACES, " ").trim()

    /** „Rodzina (3 wiadomości)” → „Rodzina” — inaczej każda wiadomość byłaby inną rozmową. */
    fun withoutCount(s: String): String = s.replace(COUNT, "").ifBlank { s }

    fun phrases(s: String): List<String> = s.split(',', ';', '\n').map { norm(it) }.filter { it.isNotEmpty() }

    /**
     * Czy [hay] zawiera [phrase] od początku słowa („faktur” pasuje do „faktury”, ale „ania” nie pasuje do „Hania”).
     * [whole] = także do końca słowa (nazwy osób).
     */
    fun contains(hay: String, phrase: String, whole: Boolean): Boolean {
        if (phrase.isEmpty()) return false
        var i = hay.indexOf(phrase)
        while (i >= 0) {
            val end = i + phrase.length
            val startOk = !phrase.first().isLetterOrDigit() || i == 0 || !hay[i - 1].isLetterOrDigit()
            val endOk = !whole || !phrase.last().isLetterOrDigit() || end == hay.length || !hay[end].isLetterOrDigit()
            if (startOk && endOk) return true
            i = hay.indexOf(phrase, i + 1)
        }
        return false
    }

    /** Numer telefonu bez względu na odstępy i +48. */
    private fun samePhone(hay: String, phrase: String): Boolean {
        if (phrase.any { it.isLetter() }) return false
        val p = phrase.filter { it.isDigit() }
        return p.length >= 9 && hay.filter { it.isDigit() }.contains(p.takeLast(9))
    }

    /** Dzień tygodnia 0 = poniedziałek i minuta doby. */
    fun clock(now: Long): Pair<Int, Int> = Calendar.getInstance().run { timeInMillis = now; (get(Calendar.DAY_OF_WEEK) + 5) % 7 to get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE) }

    /** Godziny i dni; zakres przez północ (22:00–7:00) należy do dnia, w którym się zaczął. */
    fun inTime(r: NotifRule, dow: Int, minute: Int): Boolean {
        fun day(d: Int) = r.days == 0 || (r.days shr ((d + 7) % 7)) and 1 == 1
        if (!r.timed) return day(dow)
        if (r.from < r.to) return minute >= r.from && minute < r.to && day(dow)
        return if (minute >= r.from) day(dow) else minute < r.to && day(dow - 1)
    }

    /** Pierwszy niespełniony warunek (null = reguła pasuje). */
    fun mismatch(r: NotifRule, e: NotifEvent, dow: Int, minute: Int): String? {
        if (r.apps.isNotEmpty() && e.pkg !in r.apps) return "inna aplikacja"
        if (r.person.isNotBlank()) {
            val who = listOf(e.sender, e.chat, e.title).map { norm(it) }
            if (phrases(r.person).none { p -> who.any { contains(it, p, whole = true) || samePhone(it, p) } }) return "inna osoba"
        }
        val body = norm(e.title + " \n " + e.sender + " \n " + e.text)
        if (r.words.isNotBlank() && phrases(r.words).none { contains(body, it, whole = false) }) return "brak szukanego słowa"
        phrases(r.notWords).firstOrNull { contains(body, it, whole = false) }?.let { return "zawiera wykluczone słowo „$it”" }
        if (!inTime(r, dow, minute)) return "poza godzinami lub dniami"
        return null
    }

    fun matches(r: NotifRule, e: NotifEvent, now: Long): Boolean = clock(now).let { (d, m) -> mismatch(r, e, d, m) == null }

    /** Pierwsza włączona reguła, która pasuje (kolejność na liście = ważność). */
    fun find(rules: List<NotifRule>, e: NotifEvent, now: Long): NotifRule? { val (d, m) = clock(now); return rules.firstOrNull { it.on && mismatch(it, e, d, m) == null } }

    /**
     * [lastSound] = kiedy ostatnio zagrano dla tej rozmowy, [lastReply] = kiedy ostatnio odpowiedziano (0 = nigdy).
     * [returned] = powiadomienie wróciło z odłożenia (nie odkładaj go drugi raz).
     */
    fun decide(rules: List<NotifRule>, o: NotifOpts, e: NotifEvent, phone: PhoneState, now: Long, lastSound: Long = 0L, lastReply: Long = 0L, returned: Boolean = false): NotifPlan {
        val r = find(rules, e, now)
        val notes = ArrayList<String>()
        if (returned) notes += "wróciło z odłożenia"
        val taken = e.pkg in o.takeover
        var hide = false
        var snooze = 0
        if (r != null && r.hide) { if (e.clearable) { hide = true; notes += "ukryte" } else notes += "nie da się ukryć (stałe powiadomienie)" }
        if (r != null && r.snooze > 0 && !returned && !hide) { if (e.clearable) { snooze = r.snooze; notes += "odłożone na ${Format.minutes(snooze)}" } else notes += "nie da się odłożyć (stałe powiadomienie)" }
        val quiet = hide || snooze > 0

        // dźwięk i wibracja
        var sound: String? = null
        var vib: String? = null
        val own = r?.alert == NotifRule.OWN
        val wants = !quiet && (own || (taken && r?.alert != NotifRule.SILENT))
        if (wants) {
            val s = if (own) r!!.sound else o.sound
            val v = if (own) r!!.vib else o.vib
            val gap = (if (own) r!!.burst else o.burst) * 1000L
            when {
                gap > 0 && lastSound > 0 && now - lastSound in 0 until gap -> notes += "bez dźwięku (seria wiadomości)"
                phone.dnd -> notes += "bez dźwięku (Nie przeszkadzać)"
                phone.ringer == 0 -> notes += "bez dźwięku (telefon wyciszony)"
                else -> {
                    if (s != NotifRule.NO_SOUND && phone.ringer == 2 && !phone.inCall) sound = s
                    if (v != "none") vib = v
                    notes += when {
                        sound != null -> if (own) "własny dźwięk" else "dźwięk (przejęty)"
                        vib != null -> if (s != NotifRule.NO_SOUND && phone.inCall) "wibracja (trwa rozmowa)" else "wibracja"
                        else -> "bez dźwięku"
                    }
                }
            }
            // przejęta = użytkownik wyciszył ją w systemie; na Xiaomi nie widać tego w danych powiadomienia, więc wierzymy ustawieniu
            if (!taken && e.appSound) notes += "aplikacja zagrała też swój dźwięk — wycisz ją w systemie"
        } else if (!quiet && r?.alert == NotifRule.SILENT) notes += if (!taken && e.appSound) "aplikacja zagrała swój dźwięk — wycisz ją w systemie" else "bez dźwięku"

        // czytanie na głos
        var speak = false
        if (r != null && r.speak.isNotEmpty() && !quiet) when {
            phone.dnd -> notes += "nie przeczytane (Nie przeszkadzać)"
            phone.inCall -> notes += "nie przeczytane (trwa rozmowa)"
            phone.headphones || (r.speak == "always" && phone.ringer == 2) -> { speak = true; notes += "przeczytane na głos" }
            r.speak == "always" -> notes += "nie przeczytane (telefon wyciszony)"
            else -> notes += "nie przeczytane (brak słuchawek)"
        }

        // automatyczna odpowiedź
        var reply: String? = null
        if (r != null && r.reply.isNotBlank() && !returned) when {
            !e.canReply -> notes += "bez odpowiedzi (brak przycisku „Odpowiedz”)"
            e.group -> notes += "bez odpowiedzi (rozmowa grupowa)"
            lastReply > 0 && now - lastReply in 0 until r.replyEvery * 60_000L -> notes += "bez odpowiedzi (już odpowiedziano)"
            else -> { reply = r.reply.trim(); notes += "wysłano odpowiedź" }
        }

        val remind = if (r != null && !quiet && e.clearable) r.remindMin else 0
        if (remind > 0) notes += "przypomnę za ${Format.minutes(remind)}"
        return NotifPlan(r, hide, snooze, sound, vib, speak, reply, remind, r?.remindMax ?: 0, notes)
    }

    private val URL = Regex("(https?://|www\\.)\\S+", RegexOption.IGNORE_CASE)
    private val EMOJI = Regex("[\\p{So}\\p{Cn}\\p{Cs}\\p{Sk}\\p{Cf}\\uFE0F]+")

    /** Treść do przeczytania na głos: kto, co; bez linków, emoji i za długich treści. */
    fun spoken(e: NotifEvent): String {
        fun clean(s: String) = s.replace(URL, " link ").replace(EMOJI, " ").replace(SPACES, " ").trim()
        val who = clean(e.sender.ifBlank { withoutCount(e.title) }.ifBlank { e.app })
        val where = if (e.group && e.chat.isNotBlank() && e.chat != e.sender) ", " + clean(withoutCount(e.chat)) else ""
        val what = clean(e.text)
        val cut = if (what.length > 300) what.take(300).substringBeforeLast(' ') + "… i dalej" else what
        return if (cut.isEmpty()) "$who$where: nowe powiadomienie" else "$who$where: $cut"
    }
}
