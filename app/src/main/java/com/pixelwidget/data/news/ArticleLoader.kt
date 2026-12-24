package com.pixelwidget.data.news

import android.net.Uri
import com.pixelwidget.core.Http

/** Pobiera stronę artykułu i wyciąga z niej treść (blokuje — wołać w tle). */
object ArticleLoader {
    const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"
    fun isGoogle(u: String): Boolean = try { val h = Uri.parse(u).host ?: ""; h == "news.google.com" || h == "consent.google.com" || h == "consent.youtube.com" || Regex("(www\\.)?google\\.[a-z.]{2,6}").matches(h) } catch (_: Throwable) { false }

    /** Treść artykułu ze strony (blokuje). null = strona nie daje się przeczytać (paywall, sam film…). */
    fun fetchArticle(url: String): Article? {
        val (final, html) = Http.page(url, MOBILE_UA, max = 4_000_000)
        return Article.extract(html, final)
    }
}
