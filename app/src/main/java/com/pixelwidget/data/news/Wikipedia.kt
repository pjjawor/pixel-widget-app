package com.pixelwidget.data.news

import com.pixelwidget.core.Http
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale
import org.json.JSONObject

/** Ciekawostki (losowe artykuły) i „tego dnia” z polskiej Wikipedii. */
object Wikipedia {
    private val parens = Regex("\\s*\\([^()]*\\)")

    /** Pierwsze 1–2 zdania, bez nawiasów (daty urodzenia, wymowa…), najwyżej ~220 znaków. */
    fun shortExtract(extract: String): String {
        var s = extract.replace("\n", " ")
        repeat(2) { s = s.replace(parens, "") }
        s = s.replace(Regex("\\s{2,}"), " ").trim()
        if (s.length <= 220) return s
        val cut = Regex("[.!?](\\s|$)").findAll(s).map { it.range.first + 1 }.filter { it in 50..220 }.lastOrNull()
        return if (cut != null) s.substring(0, cut).trim() else s.take(200).trimEnd() + "…"
    }

    fun randomFacts(): List<NewsItem> {
        val out = ArrayList<NewsItem>()
        var tries = 0
        while (out.size < 3 && tries < 7) {
            tries++
            // jeden nieudany artykuł nie może zabrać wszystkich ciekawostek
            val o = try { JSONObject(Http.text("https://pl.wikipedia.org/api/rest_v1/page/random/summary", "application/json")) } catch (t: Throwable) { if (out.isEmpty() && tries >= 4) throw t; continue }
            if (o.optString("type") != "standard") continue
            val ex = o.optString("extract")
            val title = o.optString("title")
            if (ex.length < 80 || title.isBlank()) continue
            // listy, ujednoznacznienia i bardzo techniczne strony pomijamy
            if (title.startsWith("Lista") || ex.contains("może oznaczać")) continue
            val link = o.optJSONObject("content_urls")?.optJSONObject("mobile")?.optString("page") ?: ""
            out += NewsItem(shortExtract(ex), title, link, ex.trim(), "Wikipedia")
        }
        return out
    }

    private val MONTHS_GEN = arrayOf("stycznia", "lutego", "marca", "kwietnia", "maja", "czerwca", "lipca", "sierpnia", "września", "października", "listopada", "grudnia")

    fun dayPageTitle(cal: Calendar = Calendar.getInstance()): String = "${cal.get(Calendar.DAY_OF_MONTH)} ${MONTHS_GEN[cal.get(Calendar.MONTH)]}"

    fun onThisDay(): List<NewsItem> {
        val title = dayPageTitle()
        val url = "https://pl.wikipedia.org/w/api.php?action=parse&format=json&formatversion=2&prop=wikitext&page=" +
            URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
        val o = JSONObject(Http.text(url, "application/json"))
        val wt = o.optJSONObject("parse")?.optString("wikitext") ?: throw IllegalStateException(o.optJSONObject("error")?.optString("info") ?: "brak strony")
        return parseDayPage(wt, title)
    }

    /** Usuwa znaczniki wiki: linki, szablony, przypisy, pogrubienia. */
    fun stripWiki(s0: String): String {
        var s = s0
        s = s.replace(Regex("<ref[^>]*/>"), "").replace(Regex("<ref[^>]*>.*?</ref>", RegexOption.DOT_MATCHES_ALL), "")
        repeat(3) { s = s.replace(Regex("\\{\\{[^{}]*\\}\\}"), "") }
        s = s.replace(Regex("\\[\\[(?:Plik|File|Grafika|Image):[^\\]]*\\]\\]"), "")
        s = s.replace(Regex("\\[\\[(?:[^|\\]]*\\|)?([^\\]]*)\\]\\]"), "$1")
        s = s.replace(Regex("\\[https?://\\S+\\s([^\\]]*)\\]"), "$1")
        s = s.replace("'''", "").replace("''", "").replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ")
        return s.replace(Regex("\\s{2,}"), " ").trim()
    }

    fun parseDayPage(wt: String, dayTitle: String): List<NewsItem> {
        val events = ArrayList<NewsItem>()
        val births = ArrayList<NewsItem>()
        var section = ""
        var pendingYear: String? = null
        val yearLine = Regex("^\\*+\\s*\\[\\[(\\d{1,4})(?:\\|[^\\]]*)?\\]\\]\\s*(?:p\\.n\\.e\\.)?\\s*[–—:-]?\\s*(.*)$")
        for (raw in wt.lines()) {
            val line = raw.trim()
            if (line.startsWith("==") && !line.startsWith("===")) {
                section = line.trim('=', ' ').lowercase(Locale("pl"))
                pendingYear = null
                continue
            }
            val inEvents = section.startsWith("wydarzenia")
            val inBirths = section.startsWith("urodzili")
            if (!inEvents && !inBirths) continue
            if (!line.startsWith("*")) continue
            val m = yearLine.find(line)
            val year: String
            var text: String
            if (m != null) {
                year = m.groupValues[1]
                text = m.groupValues[2]
                if (stripWiki(text).length < 3) { pendingYear = year; continue }
            } else if (line.startsWith("**") && pendingYear != null) {
                year = pendingYear
                text = line.trimStart('*', ' ')
            } else continue
            // pierwszy link w wierszu, który nie jest rokiem ani datą = główny artykuł wydarzenia
            val art = Regex("\\[\\[([^|\\]]+)(?:\\|[^\\]]*)?\\]\\]").findAll(text).map { it.groupValues[1].trim() }
                .firstOrNull { !it.matches(Regex("\\d{1,4}")) && !it.matches(Regex("\\d{1,2} \\p{L}+")) && !it.contains(':') }
            val link = "https://pl.wikipedia.org/wiki/" + URLEncoder.encode((art ?: dayTitle).replace(' ', '_'), "UTF-8")
            text = stripWiki(text).trimStart('–', '-', ':', ' ')
            if (text.length < 12) continue
            if (inBirths) {
                text = text.replace(Regex("\\s*\\(zm\\.[^)]*\\)"), "").trim().trimEnd(',', '.')
                if (text.length > 200) text = text.take(197).trimEnd() + "…"
                births += NewsItem(text.replaceFirstChar { it.uppercase() }, "Urodzeni $dayTitle $year", link, "", "Wikipedia: $dayTitle")
            } else {
                if (text.length > 240) continue
                events += NewsItem(text.replaceFirstChar { it.uppercase() }, "$dayTitle $year", link, "", "Wikipedia: $dayTitle")
            }
        }
        // przemieszane: najpierw wydarzenia, co trzecie urodziny
        val out = ArrayList<NewsItem>()
        val ev = events.shuffled(java.util.Random(dayTitle.hashCode().toLong()))
        val bi = births.shuffled(java.util.Random(dayTitle.hashCode().toLong() + 1))
        var i = 0; var j = 0
        while ((i < ev.size || j < bi.size) && out.size < 40) {
            if (i < ev.size) out += ev[i++]
            if (i < ev.size) out += ev[i++]
            if (j < bi.size) out += bi[j++]
        }
        return out
    }
}
