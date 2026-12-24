package com.pixelwidget.data.news

import com.pixelwidget.data.settings.Block
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/** Treść artykułu wyjęta ze strony: bez menu, reklam i „polecanych”. Czysta logika (jsoup), testowana na JVM. */
class Article(val url: String, val title: String, val site: String, val author: String, val image: String, val blocks: List<Block>) {
    /** [kind]: p, h, li, q */
    class Block(val kind: String, val text: String)

    val length get() = blocks.sumOf { it.text.length }
    val minutes get() = (length / 1000.0).let { Math.ceil(it).toInt() }.coerceAtLeast(1)
    fun plain() = blocks.joinToString("\n\n") { (if (it.kind == "li") "• " else "") + it.text }

    fun json(): JSONObject = JSONObject().put("u", url).put("t", title).put("s", site).put("a", author).put("i", image)
        .put("b", JSONArray().apply { blocks.forEach { put(JSONObject().put("k", it.kind).put("t", it.text)) } })

    companion object {
        fun from(o: JSONObject) = Article(o.optString("u"), o.optString("t"), o.optString("s"), o.optString("a"), o.optString("i"),
            o.optJSONArray("b")?.let { a -> List(a.length()) { a.getJSONObject(it).let { b -> Block(b.optString("k"), b.optString("t")) } } } ?: emptyList())

        private val JUNK = Regex("(^|[-_ ])(ad|ads|advert\\w*|reklam\\w*|related|share|social\\w*|newsletter|cookie\\w*|comment\\w*|koment\\w*|promo\\w*|recommend\\w*|polecan\\w*|sidebar|breadcrumb\\w*|menu|nav|footer|banner|popup|modal|tags?|author-box|paywall|subscribe|gallery-nav)([-_ ]|$)", RegexOption.IGNORE_CASE)
        private val SKIP = Regex("^(reklama|czytaj (też|także|również|więcej|dalej)|zobacz (też|także|również|wideo|więcej)|przeczytaj (też|także|również)|polecamy|advertisement|dalszy ciąg (materiału|artykułu|tekstu)|udostępnij|źródło zdjęci|fot\\.|autor:|obserwuj nas|dołącz do nas|zapisz się|materiał promocyjny|oglądaj)", RegexOption.IGNORE_CASE)

        fun extract(html: String, url: String): Article? {
            val d = Jsoup.parse(html, url)
            fun meta(vararg k: String): String { for (x in k) d.selectFirst("meta[property=$x],meta[name=$x]")?.attr("content")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }; return "" }
            val title = meta("og:title", "twitter:title").ifEmpty { d.selectFirst("h1")?.text() ?: d.title() }.trim()
            val site = meta("og:site_name").ifEmpty { try { java.net.URI(url).host?.removePrefix("www.") ?: "" } catch (_: Throwable) { "" } }
            val ld = jsonLd(d)
            val image = meta("og:image", "twitter:image").let { if (it.startsWith("//")) "https:$it" else it }.takeIf { it.startsWith("https://") } ?: ""
            val author = ld?.second ?: meta("author", "article:author").takeIf { !it.startsWith("http") } ?: ""
            var blocks = body(d, title)
            if (blocks.sumOf { it.text.length } < 400 && ld != null && ld.first.length > blocks.sumOf { it.text.length })
                blocks = paragraphs(ld.first).map { Block("p", it) }
            if (blocks.sumOf { it.text.length } < 160) return null
            return Article(url, title, site, author.take(80), image, blocks)
        }

        private fun jsonLd(d: Document): Pair<String, String?>? {
            var body = ""; var author: String? = null
            fun walk(o: Any?) { when (o) {
                is JSONArray -> for (i in 0 until o.length()) walk(o.opt(i))
                is JSONObject -> {
                    val b = o.optString("articleBody"); if (b.length > body.length) body = b
                    if (author == null && o.has("author")) author = when (val a = o.opt("author")) { is JSONObject -> a.optString("name"); is JSONArray -> a.optJSONObject(0)?.optString("name"); is String -> a; else -> null }?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("http") }
                    if (o.has("@graph")) walk(o.opt("@graph"))
                }
            } }
            for (s in d.select("script[type=application/ld+json]")) try { val t = s.data().trim(); walk(if (t.startsWith("[")) JSONArray(t) else JSONObject(t)) } catch (_: Throwable) {}
            val clean = if (body.contains('<')) Jsoup.parse(body.replace(Regex("(?i)</p>|<br ?/?>"), "\n\n")).wholeText() else body
            return if (clean.length < 80 && author == null) null else clean.trim() to author
        }

        /** Dzieli jednolity tekst na akapity po 2–4 zdania. */
        fun paragraphs(t: String): List<String> {
            val direct = t.split(Regex("\\s*\\n\\s*")).map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
            if (direct.size > 2 || t.length < 500) return direct
            val out = ArrayList<String>(); val sb = StringBuilder()
            for (s in t.replace(Regex("\\s+"), " ").split(Regex("(?<=[.!?…”\"])\\s+(?=[\\p{Lu}„\"–])"))) { if (sb.isNotEmpty()) sb.append(' '); sb.append(s); if (sb.length > 320) { out += sb.toString(); sb.setLength(0) } }
            if (sb.isNotEmpty()) out += sb.toString()
            return out
        }

        private fun body(d: Document, title: String): List<Block> {
            val b = d.body() ?: return emptyList()
            b.select("script,style,noscript,template,nav,aside,footer,form,iframe,svg,button,select,input,video,audio,figcaption,[aria-hidden=true],[hidden]").remove()
            for (e in b.select("div,section,ul,ol,p,span,header").toList()) {
                if (e.parent() == null || e.selectFirst("h1") != null) continue
                val k = e.className() + " " + e.id()
                // długi tekst zostaje mimo podejrzanej nazwy klasy (np. „main-content-ads-enabled”)
                if (JUNK.containsMatchIn(k) && e.select("p").sumOf { if (it.text().length > 80) it.text().length else 0 } < 900) e.remove()
            }
            val score = HashMap<Element, Double>()
            for (p in b.select("p,blockquote")) {
                val t = p.text(); if (t.length < 40) continue
                val links = p.select("a").sumOf { it.text().length }; if (links > t.length * 0.6) continue
                val s = 1.0 + t.count { it == ',' } + minOf(t.length / 100.0, 4.0)
                var a: Element? = p.parent(); var w = 1.0; var k = 0
                while (a != null && k < 4 && a !== b.parent()) { score[a] = (score[a] ?: 0.0) + s * w; w *= if (k == 0) 0.85 else 0.6; a = a.parent(); k++ }
            }
            for ((e, s) in score.toMap()) { val n = e.tagName() == "article" || e.attr("itemprop") == "articleBody" || Regex("article|content|story|tresc|body", RegexOption.IGNORE_CASE).containsMatchIn(e.className() + e.id()); score[e] = s * if (n) 1.25 else 1.0 }
            val top = score.maxByOrNull { it.value }?.key ?: return emptyList()
            val out = ArrayList<Block>(); val seen = HashSet<String>()
            for (e in top.select("p,h2,h3,h4,li,blockquote")) {
                if (e.tagName() == "blockquote" && e.selectFirst("p") != null) continue
                if (e.tagName() == "li" && e.select("p,li").any { it !== e }) continue
                if (e.tagName() == "p" && e.select("p").any { it !== e }) continue
                val t = e.text().replace('\u00a0', ' ').trim()
                if (t.length < 2 || t == title || !seen.add(t) || SKIP.containsMatchIn(t) && t.length < 160) continue
                val links = e.select("a").sumOf { it.text().length }
                if (links > t.length * 0.7 && e.tagName() != "p" || links >= t.length * 0.9 && t.length < 200) continue
                val quote = e.parents().any { it.tagName() == "blockquote" } || e.tagName() == "blockquote"
                out += Block(when { quote -> "q"; e.tagName().startsWith("h") -> "h"; e.tagName() == "li" -> "li"; else -> "p" }, t)
            }
            // podpis autora na początku („Dziennikarka działu Wydarzenia”): krótkie wiersze bez kropki przed pierwszym akapitem
            while (out.size > 3 && out[0].kind == "p" && out[0].text.length < 60 && out[0].text.last() !in ".!?…”\":") out.removeAt(0)
            // nagłówki bez tekstu pod spodem (resztki „polecanych”) na końcu
            while (out.isNotEmpty() && out.last().kind == "h") out.removeAt(out.size - 1)
            return out
        }
    }
}
