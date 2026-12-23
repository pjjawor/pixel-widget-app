package com.pixelwidget

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/**
 * Wiadomości: pełne nagłówki i opisy (bez ucinania), czytnik bez reklam, strona w aplikacji, zapisywanie na później,
 * czytanie na głos. Linki Google News (które w przeglądarce kończyły się błędem) są tu zamieniane na adres artykułu.
 */
class NewsActivity : Activity() {
    companion object {
        fun intent(ctx: Context, i: NetFacts.Item? = null, tab: Int = 0): Intent = Intent(ctx, NewsActivity::class.java).putExtra("tab", tab).apply { if (i != null) putExtra("item", NewsStore.toJson(i).toString()) }
        const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"
        fun isGoogle(u: String): Boolean = try { val h = Uri.parse(u).host ?: ""; h == "news.google.com" || h == "consent.google.com" || h == "consent.youtube.com" || Regex("(www\\.)?google\\.[a-z.]{2,6}").matches(h) } catch (_: Throwable) { false }

        /** Treść artykułu ze strony (blokuje). null = strona nie daje się przeczytać (paywall, sam film…). */
        fun fetchArticle(url: String): Article? {
            val (final, html) = fetchHtml(url)
            return Article.extract(html, final)
        }

        private fun fetchHtml(url: String): Pair<String, String> {
            var u = url; var hops = 0; val jar = LinkedHashMap<String, String>()
            while (true) {
                val c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 12000; c.readTimeout = 15000; c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", MOBILE_UA); c.setRequestProperty("Accept", "text/html,application/xhtml+xml"); c.setRequestProperty("Accept-Language", "pl,en;q=0.6")
                if (jar.isNotEmpty()) c.setRequestProperty("Cookie", jar.entries.joinToString("; ") { "${it.key}=${it.value}" })
                try {
                    val code = c.responseCode
                    c.headerFields.filterKeys { it.equals("Set-Cookie", true) }.values.flatten().forEach { v -> val kv = v.substringBefore(';'); if ('=' in kv) jar[kv.substringBefore('=').trim()] = kv.substringAfter('=') }
                    if (code in 300..399 && hops < 8) { u = java.net.URL(java.net.URL(u), c.getHeaderField("Location") ?: throw java.io.IOException("HTTP $code")).toString().replaceFirst(Regex("^http://"), "https://"); hops++; continue }
                    if (code !in 200..299) throw java.io.IOException("HTTP $code")
                    val o = java.io.ByteArrayOutputStream(); val b = ByteArray(16384)
                    c.inputStream.use { i -> while (o.size() < 4_000_000) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n) } }
                    val bytes = o.toByteArray(); val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
                    val cs = Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).let { r -> r.find(c.contentType ?: "") ?: r.find(head) }?.groupValues?.get(1)
                    return u to String(bytes, try { charset(cs ?: "UTF-8") } catch (_: Throwable) { Charsets.UTF_8 })
                } finally { c.disconnect() }
            }
        }
    }

    private lateinit var ui: Ui
    private lateinit var sv: ScrollView
    private lateinit var root: LinearLayout
    private var tab = 0
    private var query = ""
    private var item: NetFacts.Item? = null
    private var article: Article? = null
    private var finalUrl = ""
    private var state = ""          // "" lista, load, ok, fail, web
    private var web: WebView? = null
    private var tts: TextToSpeech? = null
    private var speaking = false
    private var gen = 0
    private var listY = 0
    private var fromWidget = false
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); ui = Ui(this)
        try { window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG } catch (_: Throwable) {}
        sv = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(36)) }
        root.isFocusableInTouchMode = true   // pole szukania nie otwiera klawiatury samo
        sv.addView(root); setContentView(sv)
        take(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); take(i) }

    private fun take(i: Intent) {
        tab = i.getIntExtra("tab", 0)
        val it = i.getStringExtra("item")?.let { s -> try { NewsStore.fromJson(org.json.JSONObject(s)) } catch (_: Throwable) { null } }
        if (it != null) { fromWidget = true; open(it) } else { fromWidget = false; list(); if (stale()) refresh() }
    }

    private fun stale() = System.currentTimeMillis() - NetFacts.lastFetch(this, if (tab == 1) "local" else "news") > 15 * 60_000L

    @Deprecated("") override fun onBackPressed() {
        val w = web
        if (state == "web" && w != null && w.canGoBack()) { w.goBack(); return }
        if (state.isNotEmpty() && !fromWidget) { closeArticle(); return }
        if (state.isNotEmpty() && fromWidget) { fromWidget = false; closeArticle(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun closeArticle() { gen++; stopTts(); dropWeb(); state = ""; item = null; article = null; setContentView(sv); list(); sv.post { sv.scrollTo(0, listY) } }

    override fun onDestroy() { super.onDestroy(); gen++; stopTts(); try { tts?.shutdown() } catch (_: Throwable) {}; dropWeb() }
    override fun onPause() { super.onPause(); web?.onPause() }
    override fun onResume() { super.onResume(); web?.onResume() }

    // ---------- lista ----------

    private var busy = false

    private fun refresh() {
        if (busy) return
        busy = true; list(); val local = tab == 1; val app = applicationContext
        Thread {
            try { NetFacts.refreshNews(app, local) } catch (_: Throwable) {}
            main.post { busy = false; if (!isDestroyed && state.isEmpty()) list(); try { Updater.updateAll(app) } catch (_: Throwable) {} }
        }.start()
    }

    private fun list() {
        root.removeAllViews()
        val h = ui.hbox(); h.addView(ui.title("Wiadomości"), ui.weight())
        h.addView(ui.link(if (busy) "Pobieram…" else "↻ Odśwież") { refresh() })
        h.addView(ui.link("⚙", Ui.DIM) { settings() }.apply { textSize = 18f; contentDescription = "Ustawienia wiadomości" })
        root.addView(h)
        root.addView(ui.segmented(listOf("Kraj i świat", "Poznań", "Zapisane"), tab) { tab = it; query = ""; list(); sv.scrollTo(0, 0); if (it < 2 && stale()) refresh() }, ui.lp(8))
        val holder = ui.vbox()
        if (tab < 2) {
            val et = EditText(this).apply {
                hint = "Szukaj w nagłówkach"; setText(query); setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 15f; isSingleLine = true
                background = ui.rounded(Ui.CARD, 14, Ui.LINE); setPadding(ui.dp(14), ui.dp(11), ui.dp(14), ui.dp(11))
                addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: Editable?) { query = s?.toString() ?: ""; rows(holder) } })
            }
            root.addView(et, ui.lp(10))
        }
        root.addView(holder); rows(holder)
    }

    private fun rows(box: LinearLayout) {
        box.removeAllViews()
        val now = System.currentTimeMillis(); val read = NewsStore.read(this)
        val saved = if (tab == 2) NewsStore.saved(this) else emptyList()
        val items = (if (tab == 2) saved.map { it.item } else NetFacts.widgetItems(this, tab == 1)).filter { query.isBlank() || it.text.contains(query.trim(), true) || it.detail.contains(query.trim(), true) || it.source.contains(query.trim(), true) }
        if (items.isEmpty()) {
            val err = NetFacts.lastError(this, if (tab == 1) "local" else "news")
            box.addView(ui.hint(when { tab == 2 -> "Nic tu jeszcze nie ma. Otwórz wiadomość i dotknij „Zapisz” — przeczytasz ją także bez internetu."; query.isNotBlank() -> "Nic nie pasuje do „$query”."; busy -> "Pobieram wiadomości…"; err != null -> "Nie udało się pobrać. Sprawdź internet i dotknij „Odśwież”."; else -> "Brak wiadomości. Dotknij „Odśwież”." }, size = 15f), ui.lp(16))
            return
        }
        val at = NetFacts.lastFetch(this, if (tab == 1) "local" else "news")
        if (tab < 2 && at > 0) box.addView(ui.hint("Pobrano ${NetFacts.ago(at, now)} · ${items.size} wiadomości"))
        for (i in items) {
            val seen = tab < 2 && NewsStore.key(i) in read
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = ui.touchBg(Ui.CARD, 16); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(13)); setOnClickListener { listY = sv.scrollY; open(i) }; setOnLongClickListener { itemMenu(i); true } }
            c.addView(ui.text(i.text, 17f, if (seen) Ui.DIM else Ui.FG, !seen).apply { setLineSpacing(0f, 1.08f) })
            if (i.detail.isNotEmpty()) c.addView(ui.text(i.detail, 14f, Ui.DIM, lines = 2).apply { setPadding(0, ui.dp(5), 0, 0) })
            c.addView(ui.text(listOf(i.source, NetFacts.ago(i.at, now)).filter { it.isNotEmpty() }.joinToString(" · "), 13f, Ui.ACCENT).apply { setPadding(0, ui.dp(6), 0, 0) })
            box.addView(c, ui.lp(8))
        }
    }

    private fun itemMenu(i: NetFacts.Item) {
        val s = NewsStore.isSaved(this, i)
        AlertDialog.Builder(this).setTitle(i.text).setItems(arrayOf(if (s) "Usuń z zapisanych" else "Zapisz na później", "Udostępnij", "Otwórz w przeglądarce")) { _, w -> when (w) {
            0 -> { if (s) NewsStore.unsave(this, i) else keep(i, null); if (state.isEmpty()) list() }
            1 -> share(i, i.link); else -> browser(i.link) } }.show()
    }

    /** Zapis od razu, a treść dociągana w tle, żeby działała bez internetu. */
    private fun keep(i: NetFacts.Item, a: Article?) {
        NewsStore.save(this, i, a); Toaster.show(this, "Zapisano")
        if (a == null && i.link.isNotEmpty() && !isGoogle(i.link)) { val app = applicationContext; Thread { try { fetchArticle(i.link)?.let { x -> if (NewsStore.isSaved(app, i)) NewsStore.save(app, i, x) } } catch (_: Throwable) {} }.start() }
    }

    private fun settings() { startActivity(Tools.settingsIntent(this, "news")) }

    // ---------- artykuł ----------

    private fun open(i: NetFacts.Item) {
        NewsStore.markRead(this, i); stopTts(); dropWeb()
        item = i; article = null; finalUrl = i.link; val g = ++gen
        setContentView(sv)
        val stored = NewsStore.saved(this).firstOrNull { NewsStore.key(it.item) == NewsStore.key(i) }?.article
        if (stored != null) { article = stored; finalUrl = stored.url; state = "ok"; reader(); return }
        when {
            i.link.isEmpty() -> { state = "fail"; reader() }
            NewsStore.openMode(this) == "browser" -> { if (isGoogle(i.link)) { state = "load"; reader(); resolve(i.link, g) { u -> finalUrl = u; browser(u); state = "fail"; reader() } } else { state = "fail"; reader(); browser(i.link) } }
            NewsStore.openMode(this) == "web" -> showWeb(i.link)
            isGoogle(i.link) -> { state = "load"; reader(); resolve(i.link, g) { u -> finalUrl = u; load(u, g) } }
            else -> { state = "load"; reader(); load(i.link, g) }
        }
    }

    private fun load(u: String, g: Int) {
        Thread {
            val a = try { fetchArticle(u) } catch (_: Throwable) { null }
            main.post { if (g == gen && !isDestroyed) { article = a; if (a != null) finalUrl = a.url; state = if (a != null) "ok" else "fail"; reader(); if (a != null && NewsStore.isSaved(this, item!!)) NewsStore.save(this, item!!, a) } }
        }.start()
    }

    /** Ekran czytania: zawsze widać pełny tytuł i opis, nawet gdy strony nie da się przeczytać. */
    private fun reader() {
        val i = item ?: return; val a = article; root.removeAllViews(); sv.scrollTo(0, 0)
        val sp = NewsStore.textSp(this)
        val bar = ui.hbox()
        bar.addView(ui.link("‹ Lista", Ui.FG) { fromWidget = false; closeArticle() }); bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (a != null) bar.addView(ui.link(if (speaking) "■ Stop" else "▶ Czytaj") { speak() })
        bar.addView(ui.link("Aa", Ui.DIM) { textSize() }.apply { contentDescription = "Rozmiar tekstu" })
        val s = NewsStore.isSaved(this, i)
        bar.addView(ui.link(if (s) "★" else "☆", if (s) Ui.ACCENT else Ui.DIM) { if (s) { NewsStore.unsave(this, i); Toaster.show(this, "Usunięto z zapisanych") } else keep(i, a); val y = sv.scrollY; reader(); sv.post { sv.scrollTo(0, y) } }.apply { textSize = 20f; contentDescription = if (s) "Usuń z zapisanych" else "Zapisz na później" })
        root.addView(bar)
        root.addView(ui.text(i.text, sp + 7, Ui.FG, true).apply { setLineSpacing(0f, 1.08f); setTextIsSelectable(true) }, ui.lp(6))
        val meta = listOf(i.source.ifEmpty { a?.site ?: "" }, a?.author ?: "", NetFacts.ago(i.at), a?.let { "${it.minutes} min czytania" } ?: "").filter { it.isNotEmpty() }
        root.addView(ui.text(meta.joinToString(" · "), 14f, Ui.ACCENT), ui.lp(8))
        fun para(t: String, kind: String = "p") {
            val v = ui.text((if (kind == "li") "•  " else "") + t, if (kind == "h") sp + 2 else sp, if (kind == "q") Ui.DIM else Ui.FG, kind == "h").apply { setLineSpacing(0f, 1.28f); setTextIsSelectable(true) }
            if (kind == "q" || kind == "li") v.setPadding(ui.dp(14), 0, 0, 0)
            root.addView(v, ui.lp(if (kind == "h") 22 else if (kind == "li") 8 else 14))
        }
        if (a != null) for (b in a.blocks) para(b.text, b.kind)
        else {
            if (i.detail.isNotEmpty()) para(i.detail)
            if (state == "load") { val r = ui.hbox(); r.addView(ProgressBar(this), LinearLayout.LayoutParams(ui.dp(28), ui.dp(28))); r.addView(ui.text("Pobieram treść…", 15f, Ui.DIM).apply { setPadding(ui.dp(12), 0, 0, 0) }); root.addView(r, ui.lp(20)) }
            else root.addView(ui.hint(if (i.link.isEmpty()) "Ta wiadomość nie ma linku." else "Tej strony nie da się pokazać w czytniku. Otwórz ją w całości.", size = 15f), ui.lp(14))
        }
        if (i.link.isNotEmpty()) {
            val r = ui.hbox(); r.addView(ui.button("Cała strona", a == null && state != "load") { showWeb(finalUrl) }, ui.weight()); r.addView(ui.button("Udostępnij") { share(i, finalUrl) }, ui.weight(1f, 8)); root.addView(r, ui.lp(26))
            root.addView(ui.link("Otwórz w przeglądarce", Ui.DIM) { browser(finalUrl) }, ui.lp(4))
        }
        // co dalej: następna wiadomość z listy
        val l = if (tab == 2) NewsStore.saved(this).map { it.item } else NetFacts.widgetItems(this, tab == 1); val k = l.indexOfFirst { NewsStore.key(it) == NewsStore.key(i) }
        l.getOrNull(k + 1)?.takeIf { k >= 0 && state != "load" }?.let { n ->
            root.addView(ui.header("Następna")); root.addView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = ui.touchBg(Ui.CARD, 16); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(13)); addView(ui.text(n.text, 16f, Ui.FG, true)); addView(ui.text(n.source, 13f, Ui.ACCENT)); setOnClickListener { open(n) } })
        }
    }

    private fun textSize() {
        val n = arrayOf("Mały", "Zwykły", "Duży", "Bardzo duży"); val v = floatArrayOf(15f, 17f, 20f, 24f)
        AlertDialog.Builder(this).setTitle("Rozmiar tekstu").setSingleChoiceItems(n, v.indexOfFirst { it >= NewsStore.textSp(this) }.coerceAtLeast(0)) { d, i -> NewsStore.setTextSp(this, v[i]); d.dismiss(); reader() }.show()
    }

    private fun share(i: NetFacts.Item, u: String) { try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, i.text + "\n" + u), "Udostępnij")) } catch (_: Throwable) {} }
    private fun browser(u: String) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addCategory(Intent.CATEGORY_BROWSABLE)) } catch (_: Throwable) { Toaster.show(this, "Brak przeglądarki"); showWeb(u) } }

    // ---------- czytanie na głos ----------

    private fun speak() {
        if (speaking) { stopTts(); redraw(); return }
        val a = article ?: return; val parts = listOf(item!!.text) + a.blocks.map { it.text }.flatMap { t -> if (t.length < 3500) listOf(t) else t.chunked(3500) }
        fun go(t: TextToSpeech) {
            val r = t.setLanguage(Locale("pl", "PL")); if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) { Toaster.show(this, "Telefon nie ma polskiego głosu — doinstaluj go w ustawieniach syntezy mowy"); return }
            speaking = true; redraw()
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() { override fun onStart(id: String?) {}; @Deprecated("") override fun onError(id: String?) { end() }; override fun onDone(id: String?) { if (id == "p${parts.size - 1}") end() }; private fun end() { main.post { if (speaking) { speaking = false; if (!isDestroyed && state == "ok") redraw() } } } })
            for ((k, p) in parts.withIndex()) { t.speak(p, if (k == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "p$k"); t.playSilentUtterance(350, TextToSpeech.QUEUE_ADD, "s$k") }
        }
        val t = tts; if (t != null) go(t) else tts = TextToSpeech(this) { s -> main.post { val x = tts; if (s == TextToSpeech.SUCCESS && x != null && !isDestroyed) go(x) else { tts = null; Toaster.show(this, "Telefon nie ma syntezy mowy") } } }
    }
    private fun redraw() { val y = sv.scrollY; reader(); sv.post { sv.scrollTo(0, y) } }
    private fun stopTts() { speaking = false; try { tts?.stop() } catch (_: Throwable) {} }

    // ---------- strona w aplikacji i rozwiązywanie linków Google News ----------

    private fun dropWeb() { web?.let { w -> try { (w.parent as? ViewGroup)?.removeView(w); w.stopLoading(); w.destroy() } catch (_: Throwable) {} }; web = null }

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWeb(onUrl: (String) -> Boolean): WebView? = try {
        WebView(this).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.allowFileAccess = false; settings.allowContentAccess = false
            settings.builtInZoomControls = true; settings.displayZoomControls = false; settings.useWideViewPort = true; settings.loadWithOverviewMode = true
            setBackgroundColor(Ui.BG)
            webViewClient = object : WebViewClient() {
                // tylko strony; próby otwarcia aplikacji (intent:, market:) pomijamy — to one kończyły się błędem
                override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { val u = r.url.toString(); if (!u.startsWith("http://") && !u.startsWith("https://")) return true; if (!r.isForMainFrame) return false; if (onUrl(u)) return true
                    if (u.startsWith("http://") && u != upgraded) { upgraded = u; v.loadUrl("https://" + u.removePrefix("http://")); return true }; return false }
                private var upgraded = ""   // strona, która odsyła z powrotem na http, nie zapętli się
                override fun onPageStarted(v: WebView, u: String, f: android.graphics.Bitmap?) { if (onUrl(u)) v.stopLoading() }
                override fun doUpdateVisitedHistory(v: WebView, u: String, r: Boolean) { onUrl(u) }
            }
        }
    } catch (_: Throwable) { null }

    /** Czeka, aż link Google News przeniesie na stronę artykułu. Gdy Google pyta o zgodę — pokazuje jej stronę (raz). */
    private fun resolve(link: String, g: Int, done: (String) -> Unit) {
        var finished = false
        val w = newWeb { u -> if (finished) true else if (!isGoogle(u) && u.startsWith("http")) { finished = true; main.post { if (g == gen && !isDestroyed) { dropWeb(); setContentView(sv); done(u) } }; true }
            else { if (Uri.parse(u).host?.startsWith("consent.") == true && web != null && state != "web") main.post { if (!finished && g == gen) attachWeb("Google pyta o zgodę — wybierz raz, potem linki otwierają się same") }; false } }
        if (w == null) { state = "fail"; reader(); return }
        web = w; w.loadUrl(link)
        // Google nie przekierował — pokaż stronę, jaka jest
        main.postDelayed({ if (!finished && g == gen && state == "load" && !isDestroyed) { finished = true; attachWeb(null) } }, 12_000)
    }

    private fun showWeb(u: String) { gen++; stopTts(); dropWeb(); val w = newWeb { x -> if (!isGoogle(x)) finalUrl = x; false }; if (w == null) { browser(u); return }; web = w; w.loadUrl(u); attachWeb(null) }

    private fun attachWeb(note: String?) {
        val w = web ?: return; state = "web"
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG) }
        val bar = ui.hbox()
        bar.addView(ui.link("‹ Lista", Ui.FG) { fromWidget = false; closeArticle() }); bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(ui.link("Czytnik") { val u = w.url ?: finalUrl; dropWeb(); setContentView(sv); state = "load"; finalUrl = u; reader(); load(u, ++gen) })
        bar.addView(ui.link("Udostępnij", Ui.DIM) { item?.let { share(it, w.url ?: finalUrl) } })
        bar.addView(ui.link("↗", Ui.DIM) { browser(w.url ?: finalUrl) }.apply { textSize = 18f; contentDescription = "Otwórz w przeglądarce" })
        box.addView(bar)
        if (note != null) box.addView(ui.text(note, 14f, Ui.ORANGE).apply { setPadding(ui.dp(14), 0, ui.dp(14), ui.dp(8)) })
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        box.addView(pb, LinearLayout.LayoutParams(-1, ui.dp(3)))
        w.webChromeClient = object : android.webkit.WebChromeClient() { override fun onProgressChanged(v: WebView, p: Int) { pb.progress = p; pb.visibility = if (p >= 100) View.INVISIBLE else View.VISIBLE } }
        (w.parent as? ViewGroup)?.removeView(w); box.addView(w, LinearLayout.LayoutParams(-1, 0, 1f)); setContentView(box)
    }
}
