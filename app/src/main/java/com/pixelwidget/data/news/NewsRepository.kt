package com.pixelwidget.data.news

import android.content.Context
import com.pixelwidget.core.Http
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.TalkPrefs
import com.pixelwidget.data.settings.Widgets
import java.net.URL
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject

/**
 * Wiadomości z internetu dla Mochi: ciekawostki i „tego dnia” z Wikipedii, nagłówki (RSS), kursy NBP, imieniny.
 * Wszystkie źródła są darmowe i bez klucza. Pobieranie tylko w tle (WeatherWorker), wyniki w SharedPreferences.
 */
object NewsRepository {
    private const val PREFS = "mochi_net"

    /**
     * Czy źródło jest włączone. Domyślnie serwisy z bezpośrednimi linkami (otwierają się od razu, z pełnym opisem);
     * wcześniej wybrane jedno źródło zostaje włączone.
     */
    fun newsOn(ctx: Context, id: String): Boolean = prefs(ctx).getBoolean("src_$id", id == "rmf" || id == "polsat" || (id == newsSource(ctx) && id != "google"))
    fun setNewsOn(ctx: Context, id: String, on: Boolean) = prefs(ctx).edit().putBoolean("src_$id", on).putLong("at_news", 0L).apply()
    fun newsStatus(ctx: Context, id: String): String = prefs(ctx).getString("srcStat_$id", "") ?: ""
    fun newsSummary(ctx: Context): String { val l = NewsSources.COUNTRY.filter { newsOn(ctx, it.first) }; return if (l.isEmpty()) "brak źródeł" else l.take(2).joinToString(", ") { it.second.substringBefore(" (") } + if (l.size > 2) " i ${l.size - 2} inne" else "" }

    /** Pobiera wszystkie włączone źródła, scala i sortuje od najnowszych. */
    private fun fetchNews(ctx: Context): String {
        var srcs = NewsSources.COUNTRY.filter { newsOn(ctx, it.first) }.map { if (it.first == "custom") Triple("custom", "Własny kanał", customRss(ctx)) else it }.filter { it.third.startsWith("http") }
        if (srcs.isEmpty()) srcs = NewsSources.COUNTRY.filter { it.first == "rmf" }
        val all = ArrayList<NewsItem>(); var last: Throwable? = null; val e = prefs(ctx).edit(); var ok = 0
        fun one(t: Triple<String, String, String>) { try {
            val got = Rss.parse(Http.text(t.third, "application/rss+xml, application/xml, text/xml, */*"), t.second.substringBefore(" ("))
            if (got.isEmpty()) throw IllegalStateException("pusty kanał")
            all += got.take(30); ok++; e.putString("srcStat_${t.first}", "✓ ${got.size}")
        } catch (x: Throwable) { last = x; e.putString("srcStat_${t.first}", "✗ ${x.message ?: "błąd"}") } }
        srcs.forEach { one(it) }
        // żadne z wybranych nie odpowiada → zapasowe
        if (all.isEmpty()) for (id in listOf("rmf", "polsat", "bankier", "google")) { if (all.isEmpty() && srcs.none { it.first == id }) one(NewsSources.COUNTRY.first { it.first == id }) }
        e.apply()
        if (all.isEmpty()) throw (last ?: IllegalStateException("brak wiadomości"))
        val m = merge(all, 60); storeItems(ctx, "news", m)
        return "$ok źródeł, ${m.size} nagłówków: ${m[0].text.take(60)}"
    }

    /** Scala kanały: od najnowszych, bez powtórek; wiadomości bez daty (albo z datą z przyszłości) nie blokują góry listy. */
    fun merge(all: List<NewsItem>, max: Int, now: Long = System.currentTimeMillis()): List<NewsItem> {
        fun key(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), "").split(' ').filter { it.length > 3 }.take(6).joinToString(" ").ifEmpty { s }
        fun t(i: NewsItem) = if (i.at <= 0L || i.at > now + 10 * 60_000L) now - 6 * 3600_000L else i.at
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
    fun widgetItems(ctx: Context, local: Boolean): List<NewsItem> {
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

    // ---------- odczyt ----------

    private fun loadItems(ctx: Context, key: String): List<NewsItem> {
        val s = prefs(ctx).getString(key, null) ?: return emptyList()
        return try {
            val a = JSONArray(s)
            List(a.length()) { i -> a.getJSONObject(i).let { NewsItem(it.optString("t"), it.optString("h"), it.optString("l"), it.optString("d"), it.optString("s"), it.optLong("a")) } }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun storeItems(ctx: Context, key: String, items: List<NewsItem>) {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("t", it.text).put("h", it.title).put("l", it.link).put("d", it.detail).put("s", it.source).put("a", it.at)) }
        prefs(ctx).edit().putString(key, a.toString()).putLong("at_$key", System.currentTimeMillis()).remove("err_$key").apply()
    }

    fun facts(ctx: Context) = loadItems(ctx, "facts")
    fun localNews(ctx: Context): List<NewsItem> {
        val words = localFilter(ctx)
        val all = loadItems(ctx, "local")
        return if (words.isEmpty()) all else all.filter { i -> words.any { w -> i.text.contains(w, true) || i.detail.contains(w, true) } }.ifEmpty { all }
    }

    // ---------- wiadomości z Poznania i okolic ----------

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
        val html = Http.text(site, "text/html,*/*")
        val re = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
        for (m in re.findAll(html)) {
            val tag = m.value
            if (!Regex("type=[\"'](application/(rss|atom)\\+xml)[\"']", RegexOption.IGNORE_CASE).containsMatchIn(tag)) continue
            val href = Regex("href=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1) ?: continue
            return URL(URL(site), Rss.unescape(href)).toString()
        }
        // typowe adresy, gdy strona nie ogłasza kanału
        for (path in listOf("rss", "feed", "rss.xml", "feed/", "rss/")) {
            val u = URL(URL(site), path).toString()
            try { if (Rss.parse(Http.text(u, "application/rss+xml, application/xml, text/xml")).isNotEmpty()) return u } catch (_: Throwable) {}
        }
        return null
    }

    /** Pobiera wszystkie włączone źródła lokalne, scala, usuwa powtórki i sortuje od najnowszych. */
    fun fetchLocal(ctx: Context): List<Result> {
        val res = ArrayList<Result>()
        val all = ArrayList<NewsItem>()
        val srcs = NewsSources.LOCAL.filter { localOn(ctx, it.first) }.toMutableList()
        localCustom(ctx).takeIf { it.startsWith("http") }?.let { srcs += Triple("custom", "Własny kanał", it) }
        val e = prefs(ctx).edit()
        for ((id, name, spec) in srcs) {
            try {
                val url = if (spec.startsWith("site:")) {
                    prefs(ctx).getString("feed_$id", null) ?: discoverFeed(spec.removePrefix("site:"))?.also { e.putString("feed_$id", it) }
                    ?: throw IllegalStateException("strona nie ma kanału RSS")
                } else spec
                val items = Rss.parse(Http.text(url, "application/rss+xml, application/xml, text/xml, */*"), name)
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
    fun history(ctx: Context): List<NewsItem> = if (prefs(ctx).getString("historyDay", "") == dayKey()) loadItems(ctx, "history") else emptyList()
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
        if (TalkPrefs.cat(ctx, "facts") && due("facts", 2 * 3600_000L)) run("Ciekawostki (Wikipedia)", "facts") {
            val got = Wikipedia.randomFacts()
            if (got.isEmpty()) throw IllegalStateException("brak pasujących artykułów")
            // pula: nowe na początku, najwyżej 12
            storeItems(ctx, "facts", (got + facts(ctx)).distinctBy { it.title }.take(12))
            "${got.size} nowe: ${got[0].title}"
        }
        if (TalkPrefs.cat(ctx, "history") && (force || p.getString("historyDay", "") != dayKey())) run("Tego dnia (Wikipedia)", "history") {
            val got = Wikipedia.onThisDay()
            if (got.isEmpty()) throw IllegalStateException("nie znaleziono wydarzeń")
            storeItems(ctx, "history", got)
            p.edit().putString("historyDay", dayKey()).apply()
            "${got.size} wydarzeń, np. ${got[0].title}"
        }
        val blocks = try { Widgets.blockTypes(ctx) } catch (_: Throwable) { emptySet() }
        if ((TalkPrefs.cat(ctx, "news") || BlockType.NEWS in blocks) && due("news", 30 * 60_000L)) run("Wiadomości (RSS)", "news") {
            fetchNews(ctx)
        }
        if ((TalkPrefs.cat(ctx, "poznan") || force || BlockType.LOCAL_NEWS in blocks) && due("local", 30 * 60_000L)) {
            out += fetchLocal(ctx)
            p.edit().putLong("at_local", now).apply()
        }
        if ((TalkPrefs.cat(ctx, "rates") || BlockType.RATES in blocks) && due("rates", 3 * 3600_000L)) run("Kursy walut (NBP)", "rates") {
            val got = DailyFacts.rates()
            if (got.isEmpty()) throw IllegalStateException("brak kursów")
            storeItems(ctx, "rates", got)
            got.joinToString(" · ") { it.text }
        }
        if (TalkPrefs.cat(ctx, "holidays") && (force || p.getString("namesDay", "") != dayKey())) run("Imieniny", "names") {
            val n = DailyFacts.names()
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
