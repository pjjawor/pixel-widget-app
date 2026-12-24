package com.pixelwidget.data.news

import com.pixelwidget.core.Http
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** Kursy walut (NBP, zapasowo EBC) i imieniny. */
object DailyFacts {
    fun rates(): List<NewsItem> {
        // NBP czasem odpowiada 404 na jeden z adresów: próbujemy kolejnych (ostatni daje sam bieżący kurs, bez strzałek)
        var a: JSONArray? = null
        var err: Throwable? = null
        for (u in listOf(
            "https://api.nbp.pl/api/exchangerates/tables/A/last/2/?format=json",
            "https://api.nbp.pl/api/exchangerates/tables/a/last/2?format=json",
            "https://api.nbp.pl/api/exchangerates/tables/A/?format=json",
        )) {
            try { a = JSONArray(Http.text(u, "application/json")); break } catch (t: Throwable) { err = t }
        }
        if (a == null) {
            // NBP nie odpowiada (np. w nocy): kursy Europejskiego Banku Centralnego
            try { return ratesEcb() } catch (_: Throwable) {}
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
        val out = ArrayList<NewsItem>()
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
            out += NewsItem(String.format(Locale("pl"), "%s %.2f zł%s", s, now, arrow), code, "https://nbp.pl/statystyka-i-sprawozdawczosc/kursy/tabela-a/",
                String.format(Locale("pl"), "1 %s = %.4f zł%s", code, now, ch), "Narodowy Bank Polski, tabela A")
        }
        return out
    }

    private fun ratesEcb(): List<NewsItem> {
        val o = JSONObject(Http.text("https://api.frankfurter.app/latest?from=PLN&to=EUR,USD,GBP,CHF", "application/json"))
        val r = o.getJSONObject("rates")
        val date = o.optString("date")
        val sym = linkedMapOf("EUR" to "€", "USD" to "$", "GBP" to "£", "CHF" to "CHF")
        val out = ArrayList<NewsItem>()
        for ((code, s) in sym) {
            val v = r.optDouble(code, 0.0)
            if (v <= 0.0) continue
            val mid = 1.0 / v
            out += NewsItem(String.format(Locale("pl"), "%s %.2f zł", s, mid), code, "https://www.ecb.europa.eu/stats/policy_and_exchange_rates/euro_reference_exchange_rates/html/index.en.html",
                String.format(Locale("pl"), "1 %s = %.4f zł (kurs z %s)", code, mid, date), "Europejski Bank Centralny (NBP chwilowo niedostępny)")
        }
        if (out.isEmpty()) throw IllegalStateException("brak kursów EBC")
        return out
    }

    fun names(): String {
        val o = JSONObject(Http.text("https://nameday.abalin.net/api/V2/today?country=pl&timezone=Europe%2FWarsaw", "application/json"))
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
}
