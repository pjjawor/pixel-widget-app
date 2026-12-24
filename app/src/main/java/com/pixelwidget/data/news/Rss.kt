package com.pixelwidget.data.news

import java.util.Locale

/** Czytanie kanałów RSS i Atom (bez sieci i bez stanu). */
object Rss {
    private val NAMED = mapOf("quot" to "\"", "apos" to "'", "lt" to "<", "gt" to ">", "nbsp" to " ", "amp" to "&", "ndash" to "–", "mdash" to "—", "hellip" to "…", "bdquo" to "„", "rdquo" to "”", "ldquo" to "“",
        "laquo" to "«", "raquo" to "»", "rsquo" to "’", "lsquo" to "‘", "sbquo" to "‚", "bull" to "•", "middot" to "·", "deg" to "°", "euro" to "€", "oacute" to "ó", "Oacute" to "Ó", "shy" to "", "times" to "×", "copy" to "©", "reg" to "®", "trade" to "™", "sect" to "§")

    private fun entities(s: String) = Regex("&(#[xX][0-9a-fA-F]{1,6}|#\\d{1,7}|[A-Za-z]{2,8});").replace(s) { m ->
        val k = m.groupValues[1]
        fun cp(n: Int?) = if (n == null || !Character.isValidCodePoint(n) || n < 9) "" else String(Character.toChars(n))
        if (k.startsWith("#x") || k.startsWith("#X")) cp(k.drop(2).toIntOrNull(16)) else if (k.startsWith("#")) cp(k.drop(1).toIntOrNull()) else NAMED[k] ?: m.value
    }

    /** Zwykły tekst z RSS: CDATA, znaczniki HTML (także zapisane jako &lt;p&gt;) i encje — nawet zakodowane podwójnie. */
    fun unescape(s0: String): String {
        val hadCdata = s0.contains("<![CDATA[")
        var s = s0.replace(Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL)) { it.groupValues[1] }
        val tag = Regex("</?[a-zA-Z][^<>]*>|<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
        s = s.replace(tag, " ")
        s = entities(s)
        // opis podany jako zakodowany HTML: po rozkodowaniu znów są znaczniki
        if (tag.containsMatchIn(s)) s = s.replace(tag, " ")
        if (hadCdata || Regex("&(#\\d+|#x[0-9a-fA-F]+|[a-z]{2,8});").containsMatchIn(s)) s = entities(s)
        return s.replace("\"\"", "\"").replace(Regex("[\\s\\u00a0]+"), " ").replace(Regex(" ([.,;:!?])(?=\\s|$)"), "$1").trim()
    }

    /** Adres z RSS: bez znaczników i z rozkodowanym &amp; (bez tego link prowadził do błędu). */
    fun cleanLink(s0: String): String {
        var s = s0.replace(Regex("<!\\[CDATA\\[(.*?)]]>", RegexOption.DOT_MATCHES_ALL)) { it.groupValues[1] }.trim()
        repeat(2) { s = s.replace("&amp;", "&").replace("&#38;", "&").replace("&#038;", "&") }
        s = s.replace(" ", "%20")
        if (s.startsWith("//")) s = "https:$s"
        // Android blokuje nieszyfrowane strony (stąd błędy po dotknięciu) — te same adresy działają przez https
        if (s.startsWith("http://")) s = "https://" + s.removePrefix("http://")
        return if (s.startsWith("https://")) s else ""
    }

    fun parse(xml: String, feed: String = ""): List<NewsItem> {
        val out = ArrayList<NewsItem>()
        val google = xml.contains("news.google.com")
        val dot = RegexOption.DOT_MATCHES_ALL
        val itemRe = Regex("<(item|entry)\\b[^>]*>(.*?)</\\1>", dot)
        val titleRe = Regex("<title\\b[^>]*>(.*?)</title>", dot)
        val linkRe = Regex("<link\\b[^>/]*>(.*?)</link>", dot)
        val linkTag = Regex("<(?:atom:)?link\\b[^>]*>")
        val guidRe = Regex("<(guid|id)\\b[^>]*>(.*?)</\\1>", dot)
        val descRe = Regex("<(description|summary|content:encoded|content)\\b[^>]*>(.*?)</\\1>", dot)
        val dateRe = Regex("<(pubDate|published|dc:date|updated)\\b[^>]*>(.*?)</\\1>", dot)
        val srcRe = Regex("<source\\b[^>]*>(.*?)</source>", dot)
        for (m in itemRe.findAll(xml)) {
            val block = m.groupValues[2]
            var title = titleRe.find(block)?.groupValues?.get(1)?.let { unescape(it) } ?: continue
            if (title.isBlank()) continue
            // RSS: <link>adres</link>, Atom: <link rel="alternate" href="adres"/>, ostatecznie guid z adresem
            val atom = linkTag.findAll(block).map { it.value }.filter { "href=" in it }.toList()
            val href = (atom.firstOrNull { "alternate" in it } ?: atom.firstOrNull { "rel=" !in it } ?: atom.firstOrNull { "self" !in it })
                ?.let { Regex("href=[\"']([^\"']+)[\"']").find(it)?.groupValues?.get(1) }
            val link = linkRe.find(block)?.groupValues?.get(1)?.let { cleanLink(it) }?.ifEmpty { null } ?: href?.let { cleanLink(it) }?.ifEmpty { null }
                ?: guidRe.find(block)?.groupValues?.get(2)?.let { cleanLink(it) } ?: ""
            var source = srcRe.find(block)?.groupValues?.get(1)?.let { unescape(it) } ?: ""
            // „Tytuł - Źródło” dopisuje tylko Google News; w innych kanałach myślnik to część tytułu i nie wolno go ucinać
            if (google) {
                if (source.isNotEmpty() && title.endsWith(" - $source")) title = title.removeSuffix(" - $source")
                else { val dash = title.lastIndexOf(" - "); if (dash > 20 && title.length - dash < 45) { if (source.isEmpty()) source = title.substring(dash + 3); title = title.substring(0, dash) } }
            }
            var desc = descRe.findAll(block).map { unescape(it.groupValues[2]) }.maxByOrNull { it.length } ?: ""
            // Google News w opisie powtarza tytuł i źródło: wtedy opis nic nie wnosi
            if (desc.length < 25 || (google && desc.startsWith(title.take(30)))) desc = ""
            if (desc.startsWith(title) && desc.length - title.length < 25) desc = ""
            if (desc.length > 1500) desc = desc.take(1500).substringBeforeLast(' ') + "…"
            val at = dateRe.find(block)?.groupValues?.get(2)?.let { parseDate(unescape(it)) } ?: 0L
            out += NewsItem(title, source, link, desc, source.ifEmpty { feed }, at)
        }
        return out
    }

    /** Data z RSS (RFC 822) albo Atom (ISO 8601); 0 gdy nieczytelna. */
    fun parseDate(s: String): Long {
        val t = s.trim()
        val fmts = listOf("EEE, d MMM yyyy HH:mm:ss Z", "EEE, d MMM yyyy HH:mm:ss zzz", "d MMM yyyy HH:mm:ss Z", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mmXXX", "EEE, d MMM yyyy HH:mm Z", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd HH:mm:ss")
        for (f in fmts) try {
            val df = java.text.SimpleDateFormat(f, Locale.ENGLISH)
            if (f.endsWith("'Z'")) df.timeZone = java.util.TimeZone.getTimeZone("UTC")
            return df.parse(t)?.time ?: continue
        } catch (_: Throwable) {}
        return 0L
    }
}
