package com.pixelwidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import java.util.Locale

/**
 * Wiadomości z internetu dla Mochi: ciekawostki i „tego dnia” z Wikipedii, nagłówki (RSS), kursy NBP, imieniny.
 * Wszystkie źródła są darmowe i bez klucza. Pobieranie tylko w tle (WeatherWorker), wyniki w SharedPreferences.
 */
object NetFacts {
    private const val PREFS = "mochi_net"
    const val UA = "PixelWidget/1.0 (https://github.com/pjjawor/pixel-widget-app; Android widget)"

    /** [detail] = pełna treść (do ekranu „Mochi mówi”), [source] = nazwa źródła */
    class Item(val text: String, val title: String = "", val link: String = "", val detail: String = "", val source: String = "", val at: Long = 0L)

    /** Źródła nagłówków z kraju i ze świata: id → (nazwa, adres RSS). Można włączyć kilka naraz. */
    val NEWS_SOURCES: List<Triple<String, String, String>> = listOf(
        Triple("rmf", "RMF24", "https://www.rmf24.pl/feed"),
        Triple("polsat", "Polsat News", "https://www.polsatnews.pl/rss/wszystkie.xml"),
        Triple("tvn24", "TVN24", "https://tvn24.pl/najnowsze.xml"),
        Triple("interia", "Interia Wydarzenia", "https://wydarzenia.interia.pl/feed"),
        Triple("bankier", "Bankier.pl (gospodarka)", "https://www.bankier.pl/rss/wiadomosci.xml"),
        Triple("spidersweb", "Spider's Web (technologia)", "https://spidersweb.pl/feed"),
        Triple("antyweb", "Antyweb (technologia)", "https://antyweb.pl/feed"),
        Triple("niebezpiecznik", "Niebezpiecznik (bezpieczeństwo)", "https://niebezpiecznik.pl/feed/"),
        Triple("nauka", "Nauka w Polsce", "https://naukawpolsce.pl/rss.xml"),
        Triple("sportowefakty", "WP SportoweFakty", "https://sportowefakty.wp.pl/rss.xml"),
        Triple("google", "Google News – Polska", "https://news.google.com/rss?hl=pl&gl=PL&ceid=PL:pl"),
        Triple("google_tech", "Google News – technologia", "https://news.google.com/rss/headlines/section/topic/TECHNOLOGY?hl=pl&gl=PL&ceid=PL:pl"),
        Triple("google_sci", "Google News – nauka", "https://news.google.com/rss/headlines/section/topic/SCIENCE?hl=pl&gl=PL&ceid=PL:pl"),
        Triple("custom", "Własny adres RSS…", ""),
    )

    /**
     * Czy źródło jest włączone. Domyślnie serwisy z bezpośrednimi linkami (otwierają się od razu, z pełnym opisem);
     * wcześniej wybrane jedno źródło zostaje włączone.
     */
    fun newsOn(ctx: Context, id: String): Boolean = prefs(ctx).getBoolean("src_$id", id == "rmf" || id == "polsat" || (id == newsSource(ctx) && id != "google"))
    fun setNewsOn(ctx: Context, id: String, on: Boolean) = prefs(ctx).edit().putBoolean("src_$id", on).putLong("at_news", 0L).apply()
    fun newsStatus(ctx: Context, id: String): String = prefs(ctx).getString("srcStat_$id", "") ?: ""
    fun newsSummary(ctx: Context): String { val l = NEWS_SOURCES.filter { newsOn(ctx, it.first) }; return if (l.isEmpty()) "brak źródeł" else l.take(2).joinToString(", ") { it.second.substringBefore(" (") } + if (l.size > 2) " i ${l.size - 2} inne" else "" }

    /** Pobiera wszystkie włączone źródła, scala i sortuje od najnowszych. */
    private fun fetchNews(ctx: Context): String {
        var srcs = NEWS_SOURCES.filter { newsOn(ctx, it.first) }.map { if (it.first == "custom") Triple("custom", "Własny kanał", customRss(ctx)) else it }.filter { it.third.startsWith("http") }
        if (srcs.isEmpty()) srcs = NEWS_SOURCES.filter { it.first == "rmf" }
        val all = ArrayList<Item>(); var last: Throwable? = null; val e = prefs(ctx).edit(); var ok = 0
        fun one(t: Triple<String, String, String>) { try {
            val got = parseRss(get(t.third, "application/rss+xml, application/xml, text/xml, */*"), t.second.substringBefore(" ("))
            if (got.isEmpty()) throw IllegalStateException("pusty kanał")
            all += got.take(30); ok++; e.putString("srcStat_${t.first}", "✓ ${got.size}")
        } catch (x: Throwable) { last = x; e.putString("srcStat_${t.first}", "✗ ${x.message ?: "błąd"}") } }
        srcs.forEach { one(it) }
        // żadne z wybranych nie odpowiada → zapasowe
        if (all.isEmpty()) for (id in listOf("rmf", "polsat", "bankier", "google")) { if (all.isEmpty() && srcs.none { it.first == id }) one(NEWS_SOURCES.first { it.first == id }) }
        e.apply()
        if (all.isEmpty()) throw (last ?: IllegalStateException("brak wiadomości"))
        val m = merge(all, 60); storeItems(ctx, "news", m)
        return "$ok źródeł, ${m.size} nagłówków: ${m[0].text.take(60)}"
    }

    /** Scala kanały: od najnowszych, bez powtórek; wiadomości bez daty (albo z datą z przyszłości) nie blokują góry listy. */
    fun merge(all: List<Item>, max: Int, now: Long = System.currentTimeMillis()): List<Item> {
        fun key(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), "").split(' ').filter { it.length > 3 }.take(6).joinToString(" ").ifEmpty { s }
        fun t(i: Item) = if (i.at <= 0L || i.at > now + 10 * 60_000L) now - 6 * 3600_000L else i.at
        return all.sortedByDescending { t(it) }.distinctBy { key(it.text) }.distinctBy { it.link.ifEmpty { it.text } }.take(max)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun newsSource(ctx: Context): String = prefs(ctx).getString("newsSrc", "google")!!
    fun customRss(ctx: Context): String = prefs(ctx).getString("newsUrl", "")!!
    fun setCustomRss(ctx: Context, url: String) = prefs(ctx).edit().putString("newsUrl", if (url.isBlank()) "" else "https://" + url.trim().substringAfter("://")).putLong("at_news", 0L).apply()
    fun setNewsSource(ctx: Context, id: String, url: String? = null) {
        val e = prefs(ctx).edit().putString("newsSrc", id).putLong("at_news", 0L)
        if (url != null) e.putString("newsUrl", url)
        e.apply()
    }
    // ---------- widget wiadomości ----------

    /** Ile linii na nagłówek (1–3). */
    fun wLines(ctx: Context) = prefs(ctx).getInt("wLines", 2).coerceIn(1, 3)
    fun setWLines(ctx: Context, n: Int) = prefs(ctx).edit().putInt("wLines", n).apply()
    /** Pod nagłówkiem: źródło i „x min temu”. */
    fun wMeta(ctx: Context) = prefs(ctx).getBoolean("wMeta", true)
    fun setWMeta(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("wMeta", on).apply()
    /** Ukrywane tematy (słowa, po przecinku). */
    fun wMute(ctx: Context): List<String> = prefs(ctx).getString("wMute", "")!!.split(',').map { it.trim().lowercase() }.filter { it.length >= 2 }
    fun setWMute(ctx: Context, s: String) = prefs(ctx).edit().putString("wMute", s).apply()
    fun lastFetch(ctx: Context, key: String) = prefs(ctx).getLong("at_$key", 0L)
    fun lastError(ctx: Context, key: String): String? = prefs(ctx).getString("err_$key", null)

    /** Nagłówki do widgetu: bez ukrytych tematów. */
    fun widgetItems(ctx: Context, local: Boolean): List<Item> {
        val mute = wMute(ctx)
        val items = if (local) localNews(ctx) else news(ctx)
        return if (mute.isEmpty()) items else items.filter { i -> val t = i.text.lowercase(); mute.none { t.contains(it) } }
    }

    /** „5 min temu”, „2 godz. temu”, „wczoraj”. */
    fun ago(at: Long, now: Long = System.currentTimeMillis()): String {
        if (at <= 0L) return ""
        val m = (now - at) / 60_000L
        return when {
            m < 1 -> "teraz"
            m < 60 -> "$m min temu"
            m < 24 * 60 -> "${m / 60} godz. temu"
            m < 48 * 60 -> "wczoraj"
            else -> "${m / (24 * 60)} dni temu"
        }
    }

    // ---------- HTTP ----------

    /** Adres z nagłówka Location; polskie litery bywają w nim niezakodowane i serwer odpowiadał wtedy błędem 400/404. */
    fun redirect(base: String, loc: String): String {
        val raw = loc.trim()
        val fixed = if (raw.all { it.code in 33..126 }) raw else {
            // nagłówek bywa odczytany jako ISO-8859-1 (bajty UTF-8 osobno) albo już jako tekst
            val iso = if (raw.all { it.code < 256 }) raw.toByteArray(Charsets.ISO_8859_1) else null
            val bytes = if (iso != null && !String(iso, Charsets.UTF_8).contains('\uFFFD')) iso else raw.toByteArray(Charsets.UTF_8)
            buildString { for (b in bytes) { val c = b.toInt() and 255; if (c in 33..126) append(c.toChar()) else append("%%%02X".format(c)) } }
        }
        return URL(URL(base), fixed).toString()
    }

    fun get(url: String, accept: String = "*/*"): String {
        var u = url
        var hops = 0
        while (true) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 12000
            c.readTimeout = 15000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept", accept)
            c.setRequestProperty("Accept-Language", "pl,en;q=0.5")
            try {
                val code = c.responseCode
                if (code in 300..399 && hops < 4) {
                    val loc = c.getHeaderField("Location") ?: throw IllegalStateException("HTTP $code")
                    u = redirect(u, loc); hops++
                    continue
                }
                if (code !in 200..299) throw IllegalStateException("HTTP $code")
                val ct = c.contentType ?: ""
                val cs = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(ct)?.groupValues?.get(1)
                val bytes = c.inputStream.use { it.readBytes() }
                val charset = try { if (cs != null) charset(cs) else Charsets.UTF_8 } catch (_: Throwable) { Charsets.UTF_8 }
                var s = String(bytes, charset)
                // XML z deklaracją innego kodowania (np. ISO-8859-2)
                if (cs == null) Regex("<\\?xml[^>]*encoding=\"([\\w-]+)\"").find(s.take(200))?.groupValues?.get(1)?.let { enc ->
                    if (!enc.equals("UTF-8", true)) try { s = String(bytes, charset(enc)) } catch (_: Throwable) {}
                }
                return s
            } finally {
                c.disconnect()
            }
        }
    }

    // ---------- odczyt ----------

    private fun loadItems(ctx: Context, key: String): List<Item> {
        val s = prefs(ctx).getString(key, null) ?: return emptyList()
        return try {
            val a = JSONArray(s)
            List(a.length()) { i -> a.getJSONObject(i).let { Item(it.optString("t"), it.optString("h"), it.optString("l"), it.optString("d"), it.optString("s"), it.optLong("a")) } }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun storeItems(ctx: Context, key: String, items: List<Item>) {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("t", it.text).put("h", it.title).put("l", it.link).put("d", it.detail).put("s", it.source).put("a", it.at)) }
        prefs(ctx).edit().putString(key, a.toString()).putLong("at_$key", System.currentTimeMillis()).remove("err_$key").apply()
    }

    fun facts(ctx: Context) = loadItems(ctx, "facts")
    fun localNews(ctx: Context): List<Item> {
        val words = localFilter(ctx)
        val all = loadItems(ctx, "local")
        return if (words.isEmpty()) all else all.filter { i -> words.any { w -> i.text.contains(w, true) || i.detail.contains(w, true) } }.ifEmpty { all }
    }

    // ---------- wiadomości z Poznania i okolic ----------

    /** Źródła lokalne: id → (nazwa, adres kanału albo „site:” strona, z której wykrywamy kanał RSS). */
    val LOCAL_SOURCES: List<Triple<String, String, String>> = listOf(
        Triple("gn_poznan", "Google News: Poznań", "https://news.google.com/rss/search?q=Pozna%C5%84&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("gn_wlkp", "Google News: Wielkopolska", "https://news.google.com/rss/search?q=Wielkopolska&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("epoznan", "epoznan.pl", "site:https://epoznan.pl/"),
        // serwisy bez własnego kanału RSS: nagłówki z Google News tylko z ich strony
        Triple("radiopoznan", "Radio Poznań", "https://news.google.com/rss/search?q=site:radiopoznan.fm&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("glos", "Głos Wielkopolski", "site:https://gloswielkopolski.pl/"),
        Triple("tvp3", "TVP3 Poznań", "https://news.google.com/rss/search?q=site:poznan.tvp.pl&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("poznanpl", "poznan.pl (miasto)", "https://news.google.com/rss/search?q=site:poznan.pl&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("naszemiasto", "Poznań Nasze Miasto", "https://news.google.com/rss/search?q=site:poznan.naszemiasto.pl&hl=pl&gl=PL&ceid=PL:pl"),
        Triple("tenpoznan", "tenPoznań", "site:https://tenpoznan.pl/"),
    )
    private val LOCAL_DEFAULT = setOf("gn_poznan", "epoznan", "radiopoznan", "glos")

    fun localOn(ctx: Context, id: String): Boolean = prefs(ctx).getBoolean("loc_$id", id in LOCAL_DEFAULT)
    fun setLocalOn(ctx: Context, id: String, v: Boolean) = prefs(ctx).edit().putBoolean("loc_$id", v).putLong("at_local", 0L).apply()
    fun localCustom(ctx: Context): String = prefs(ctx).getString("locCustom", "")!!
    fun setLocalCustom(ctx: Context, v: String) = prefs(ctx).edit().putString("locCustom", v).putLong("at_local", 0L).apply()
    /** Słowa (np. dzielnice), po których filtrujemy wiadomości lokalne; puste = wszystkie. */
    fun localFilter(ctx: Context): List<String> = (prefs(ctx).getString("locFilter", "") ?: "").split(',').map { it.trim() }.filter { it.length >= 3 }
    fun setLocalFilter(ctx: Context, v: String) = prefs(ctx).edit().putString("locFilter", v).apply()
    fun localStatus(ctx: Context, id: String): String = prefs(ctx).getString("locStat_$id", "") ?: ""

    /** Znajduje adres kanału RSS/Atom w kodzie strony (link rel="alternate"). */
    fun discoverFeed(site: String): String? {
        val html = get(site, "text/html,*/*")
        val re = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
        for (m in re.findAll(html)) {
            val tag = m.value
            if (!Regex("type=[\"'](application/(rss|atom)\\+xml)[\"']", RegexOption.IGNORE_CASE).containsMatchIn(tag)) continue
            val href = Regex("href=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: continue
            return URL(URL(site), unescape(href)).toString()
        }
        // typowe adresy, gdy strona nie ogłasza kanału
        for (path in listOf("rss", "feed", "rss.xml", "feed/", "rss/")) {
            val u = URL(URL(site), path).toString()
            try { if (parseRss(get(u, "application/rss+xml, application/xml, text/xml")).isNotEmpty()) return u } catch (_: Throwable) {}
        }
        return null
    }

    /** Pobiera wszystkie włączone źródła lokalne, scala, usuwa powtórki i sortuje od najnowszych. */
    fun fetchLocal(ctx: Context): List<Result> {
        val res = ArrayList<Result>()
        val all = ArrayList<Item>()
        val srcs = LOCAL_SOURCES.filter { localOn(ctx, it.first) }.toMutableList()
        localCustom(ctx).takeIf { it.startsWith("http") }?.let { srcs += Triple("custom", "Własny kanał", it) }
        val e = prefs(ctx).edit()
        for ((id, name, spec) in srcs) {
            try {
                val url = if (spec.startsWith("site:")) {
                    prefs(ctx).getString("feed_$id", null) ?: discoverFeed(spec.removePrefix("site:"))?.also { e.putString("feed_$id", it) }
                    ?: throw IllegalStateException("strona nie ma kanału RSS")
                } else spec
                val items = parseRss(get(url, "application/rss+xml, application/xml, text/xml, */*"), name)
                if (items.isEmpty()) throw IllegalStateException("pusty kanał")
                all += items.take(25)
                e.putString("locStat_$id", "✓ ${items.size}")
                res += Result("Poznań: $name", true, "${items.size}: ${items[0].text.take(60)}")
            } catch (t: Throwable) {
                e.remove("feed_$id")
                e.putString("locStat_$id", "✗ ${t.message ?: "błąd"}")
                res += Result("Poznań: $name", false, t.message ?: t.javaClass.simpleName)
            }
        }
        e.apply()
        if (all.isNotEmpty()) {
            val merged = merge(all, 60)
            storeItems(ctx, "local", merged)
        }
        return res
    }
    fun news(ctx: Context) = loadItems(ctx, "news")
    fun history(ctx: Context): List<Item> = if (prefs(ctx).getString("historyDay", "") == dayKey()) loadItems(ctx, "history") else emptyList()
    fun rates(ctx: Context) = loadItems(ctx, "rates")
    fun names(ctx: Context): String? = if (prefs(ctx).getString("namesDay", "") == dayKey()) prefs(ctx).getString("names", null) else null

    private fun dayKey(now: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
    }

    // ---------- pobieranie ----------

    /** Wynik jednego źródła do ekranu diagnostyki. */
    class Result(val name: String, val ok: Boolean, val info: String)

    /**
     * Odświeża źródła, których czas minął (albo wszystkie przy [force]). Tylko włączone kategorie.
     * Wywoływać poza wątkiem UI.
     */
    fun refresh(ctx: Context, force: Boolean = false): List<Result> {
        val out = ArrayList<Result>()
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        fun due(key: String, ms: Long) = force || now - p.getLong("at_$key", 0L) > ms
        fun run(name: String, key: String, block: () -> String) {
            try {
                out += Result(name, true, block())
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                p.edit().putString("err_$key", msg).apply()
                out += Result(name, false, msg)
            }
        }
        if (MochiTalk.cat(ctx, "facts") && due("facts", 2 * 3600_000L)) run("Ciekawostki (Wikipedia)", "facts") {
            val got = fetchFacts()
            if (got.isEmpty()) throw IllegalStateException("brak pasujących artykułów")
            // pula: nowe na początku, najwyżej 12
            storeItems(ctx, "facts", (got + facts(ctx)).distinctBy { it.title }.take(12))
            "${got.size} nowe: ${got[0].title}"
        }
        if (MochiTalk.cat(ctx, "history") && (force || p.getString("historyDay", "") != dayKey())) run("Tego dnia (Wikipedia)", "history") {
            val got = fetchHistory()
            if (got.isEmpty()) throw IllegalStateException("nie znaleziono wydarzeń")
            storeItems(ctx, "history", got)
            p.edit().putString("historyDay", dayKey()).apply()
            "${got.size} wydarzeń, np. ${got[0].title}"
        }
        val blocks = try { Updater.blockTypes(ctx) } catch (_: Throwable) { emptySet() }
        if ((MochiTalk.cat(ctx, "news") || BlockType.NEWS in blocks) && due("news", 30 * 60_000L)) run("Wiadomości (RSS)", "news") {
            fetchNews(ctx)
        }
        if ((MochiTalk.cat(ctx, "poznan") || force || BlockType.LOCAL_NEWS in blocks) && due("local", 30 * 60_000L)) {
            out += fetchLocal(ctx)
            p.edit().putLong("at_local", now).apply()
        }
        if ((MochiTalk.cat(ctx, "rates") || BlockType.RATES in blocks) && due("rates", 3 * 3600_000L)) run("Kursy walut (NBP)", "rates") {
            val got = fetchRates()
            if (got.isEmpty()) throw IllegalStateException("brak kursów")
            storeItems(ctx, "rates", got)
            got.joinToString(" · ") { it.text }
        }
        if (MochiTalk.cat(ctx, "holidays") && (force || p.getString("namesDay", "") != dayKey())) run("Imieniny", "names") {
            val n = fetchNames()
            p.edit().putString("names", n).putString("namesDay", dayKey()).apply()
            n
        }
        return out
    }

    /** Odświeża same nagłówki (przycisk na ekranie Wiadomości). */
    fun refreshNews(ctx: Context, local: Boolean) {
        if (local) { fetchLocal(ctx); return }
        try { fetchNews(ctx) } catch (t: Throwable) { prefs(ctx).edit().putString("err_news", t.message ?: "błąd").apply(); throw t }
    }

    // ---------- Wikipedia: losowe artykuły ----------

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

    private fun fetchFacts(): List<Item> {
        val out = ArrayList<Item>()
        var tries = 0
        while (out.size < 3 && tries < 7) {
            tries++
            // jeden nieudany artykuł nie może zabrać wszystkich ciekawostek
            val o = try { JSONObject(get("https://pl.wikipedia.org/api/rest_v1/page/random/summary", "application/json")) } catch (t: Throwable) { if (out.isEmpty() && tries >= 4) throw t; continue }
            if (o.optString("type") != "standard") continue
            val ex = o.optString("extract")
            val title = o.optString("title")
            if (ex.length < 80 || title.isBlank()) continue
            // listy, ujednoznacznienia i bardzo techniczne strony pomijamy
            if (title.startsWith("Lista") || ex.contains("może oznaczać")) continue
            val link = o.optJSONObject("content_urls")?.optJSONObject("mobile")?.optString("page") ?: ""
            out += Item(shortExtract(ex), title, link, ex.trim(), "Wikipedia")
        }
        return out
    }

    // ---------- Wikipedia: „tego dnia” (strona dnia, np. „22 listopada”) ----------

    private val MONTHS_GEN = arrayOf("stycznia", "lutego", "marca", "kwietnia", "maja", "czerwca", "lipca", "sierpnia", "września", "października", "listopada", "grudnia")

    fun dayPageTitle(cal: Calendar = Calendar.getInstance()): String = "${cal.get(Calendar.DAY_OF_MONTH)} ${MONTHS_GEN[cal.get(Calendar.MONTH)]}"

    private fun fetchHistory(): List<Item> {
        val title = dayPageTitle()
        val url = "https://pl.wikipedia.org/w/api.php?action=parse&format=json&formatversion=2&prop=wikitext&page=" +
            URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
        val o = JSONObject(get(url, "application/json"))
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

    fun parseDayPage(wt: String, dayTitle: String): List<Item> {
        val events = ArrayList<Item>()
        val births = ArrayList<Item>()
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
                births += Item(text.replaceFirstChar { it.uppercase() }, "Urodzeni $dayTitle $year", link, "", "Wikipedia: $dayTitle")
            } else {
                if (text.length > 240) continue
                events += Item(text.replaceFirstChar { it.uppercase() }, "$dayTitle $year", link, "", "Wikipedia: $dayTitle")
            }
        }
        // przemieszane: najpierw wydarzenia, co trzecie urodziny
        val out = ArrayList<Item>()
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

    // ---------- RSS ----------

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

    fun parseRss(xml: String, feed: String = ""): List<Item> {
        val out = ArrayList<Item>()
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
            out += Item(title, source, link, desc, source.ifEmpty { feed }, at)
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

    // ---------- NBP ----------

    private fun fetchRates(): List<Item> {
        // NBP czasem odpowiada 404 na jeden z adresów: próbujemy kolejnych (ostatni daje sam bieżący kurs, bez strzałek)
        var a: JSONArray? = null
        var err: Throwable? = null
        for (u in listOf(
            "https://api.nbp.pl/api/exchangerates/tables/A/last/2/?format=json",
            "https://api.nbp.pl/api/exchangerates/tables/a/last/2?format=json",
            "https://api.nbp.pl/api/exchangerates/tables/A/?format=json",
        )) {
            try { a = JSONArray(get(u, "application/json")); break } catch (t: Throwable) { err = t }
        }
        if (a == null) {
            // NBP nie odpowiada (np. w nocy): kursy Europejskiego Banku Centralnego
            try { return fetchRatesEcb() } catch (_: Throwable) {}
            throw (err ?: IllegalStateException("brak odpowiedzi NBP"))
        }
        if (a.length() == 0) return emptyList()
        val last = a.getJSONObject(a.length() - 1).getJSONArray("rates")
        val prev = if (a.length() > 1) a.getJSONObject(a.length() - 2).getJSONArray("rates") else null
        fun mid(arr: JSONArray?, code: String): Double? {
            if (arr == null) return null
            for (i in 0 until arr.length()) arr.getJSONObject(i).let { if (it.optString("code") == code) return it.optDouble("mid") }
            return null
        }
        val sym = linkedMapOf("EUR" to "€", "USD" to "$", "GBP" to "£", "CHF" to "CHF")
        val out = ArrayList<Item>()
        for ((code, s) in sym) {
            val now = mid(last, code) ?: continue
            val before = mid(prev, code)
            val arrow = when {
                before == null -> ""
                now - before > 0.0049 -> " ▲"
                before - now > 0.0049 -> " ▼"
                else -> ""
            }
            val ch = if (before != null) String.format(Locale("pl"), " (poprzednio %.4f zł)", before) else ""
            out += Item(String.format(Locale("pl"), "%s %.2f zł%s", s, now, arrow), code, "https://nbp.pl/statystyka-i-sprawozdawczosc/kursy/tabela-a/",
                String.format(Locale("pl"), "1 %s = %.4f zł%s", code, now, ch), "Narodowy Bank Polski, tabela A")
        }
        return out
    }

    private fun fetchRatesEcb(): List<Item> {
        val o = JSONObject(get("https://api.frankfurter.app/latest?from=PLN&to=EUR,USD,GBP,CHF", "application/json"))
        val r = o.getJSONObject("rates")
        val date = o.optString("date")
        val sym = linkedMapOf("EUR" to "€", "USD" to "$", "GBP" to "£", "CHF" to "CHF")
        val out = ArrayList<Item>()
        for ((code, s) in sym) {
            val v = r.optDouble(code, 0.0)
            if (v <= 0.0) continue
            val mid = 1.0 / v
            out += Item(String.format(Locale("pl"), "%s %.2f zł", s, mid), code, "https://www.ecb.europa.eu/stats/policy_and_exchange_rates/euro_reference_exchange_rates/html/index.en.html",
                String.format(Locale("pl"), "1 %s = %.4f zł (kurs z %s)", code, mid, date), "Europejski Bank Centralny (NBP chwilowo niedostępny)")
        }
        if (out.isEmpty()) throw IllegalStateException("brak kursów EBC")
        return out
    }

    // ---------- imieniny ----------

    private fun fetchNames(): String {
        val o = JSONObject(get("https://nameday.abalin.net/api/V2/today?country=pl&timezone=Europe%2FWarsaw", "application/json"))
        return findPl(o)?.takeIf { it.isNotBlank() && it != "n/a" } ?: throw IllegalStateException("brak imienin w odpowiedzi")
    }

    /** Szuka pola "pl" w dowolnym miejscu odpowiedzi (format API bywa różny). */
    private fun findPl(v: Any?): String? = when (v) {
        is JSONObject -> {
            if (v.has("pl") && v.opt("pl") is String) v.getString("pl")
            else v.keys().asSequence().mapNotNull { findPl(v.opt(it)) }.firstOrNull()
        }
        is JSONArray -> (0 until v.length()).asSequence().mapNotNull { findPl(v.opt(it)) }.firstOrNull()
        else -> null
    }

    // ---------- diagnostyka ----------

    fun status(ctx: Context, key: String): String {
        val p = prefs(ctx)
        val at = p.getLong("at_$key", 0L)
        val err = p.getString("err_$key", null)
        return when {
            err != null -> "błąd: $err"
            at > 0 -> "ok, " + android.text.format.DateUtils.getRelativeTimeSpanString(at).toString()
            else -> "jeszcze nie pobrano"
        }
    }
}

/** Polskie święta i dni szczególne (liczone lokalnie, bez internetu). */
object Holidays {
    class Hol(val y: Int, val doy: Int, val name: String, val free: Boolean)

    private fun easter(y: Int): Calendar {
        val a = y % 19; val b = y / 100; val c = y % 100; val d = b / 4; val e = b % 4
        val f = (b + 8) / 25; val g = (b - f + 1) / 3; val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4; val l = (32 + 2 * e + 2 * i - h - k) % 7; val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31; val day = ((h + l - 7 * m + 114) % 31) + 1
        return Calendar.getInstance().apply { clear(); set(y, month - 1, day, 12, 0) }
    }

    fun forYear(y: Int): List<Hol> {
        val out = ArrayList<Hol>()
        fun fixed(m: Int, d: Int, n: String, free: Boolean) {
            val c = Calendar.getInstance().apply { clear(); set(y, m - 1, d, 12, 0) }
            out += Hol(y, c.get(Calendar.DAY_OF_YEAR), n, free)
        }
        fun fromEaster(off: Int, n: String, free: Boolean) {
            val c = easter(y).apply { add(Calendar.DAY_OF_YEAR, off) }
            out += Hol(y, c.get(Calendar.DAY_OF_YEAR), n, free)
        }
        fixed(1, 1, "Nowy Rok", true); fixed(1, 6, "Trzech Króli", true)
        fromEaster(-52, "Tłusty Czwartek", false)
        fixed(2, 14, "Walentynki", false); fixed(3, 8, "Dzień Kobiet", false); fixed(4, 1, "Prima aprilis", false)
        fromEaster(0, "Wielkanoc", true); fromEaster(1, "Lany Poniedziałek", true)
        fixed(5, 1, "Święto Pracy", true); fixed(5, 3, "Święto Konstytucji 3 Maja", true)
        fromEaster(49, "Zielone Świątki", true); fromEaster(60, "Boże Ciało", true)
        fixed(5, 26, "Dzień Matki", false); fixed(6, 1, "Dzień Dziecka", false); fixed(6, 23, "Dzień Ojca", false)
        fixed(8, 15, "Wniebowzięcie NMP", true); fixed(9, 30, "Dzień Chłopaka", false)
        fixed(10, 31, "Halloween", false); fixed(11, 1, "Wszystkich Świętych", true); fixed(11, 11, "Święto Niepodległości", true)
        fixed(11, 29, "Andrzejki", false); fixed(12, 6, "Mikołajki", false)
        if (y >= 2025) fixed(12, 24, "Wigilia", true) else fixed(12, 24, "Wigilia", false)
        fixed(12, 25, "Boże Narodzenie", true); fixed(12, 26, "drugi dzień świąt", true); fixed(12, 31, "Sylwester", false)
        return out.sortedBy { it.doy }
    }

    /** (dni do święta, święto) dla najbliższych świąt w ciągu [days] dni, łącznie z dzisiejszym. */
    fun upcoming(now: Long, days: Int): List<Pair<Int, Hol>> {
        val c = Calendar.getInstance().apply { timeInMillis = now }
        val y = c.get(Calendar.YEAR)
        val doy = c.get(Calendar.DAY_OF_YEAR)
        val len = c.getActualMaximum(Calendar.DAY_OF_YEAR)
        val out = ArrayList<Pair<Int, Hol>>()
        for (h in forYear(y)) if (h.doy - doy in 0..days) out += (h.doy - doy) to h
        for (h in forYear(y + 1)) if (h.doy + len - doy in 0..days) out += (h.doy + len - doy) to h
        return out
    }
}
