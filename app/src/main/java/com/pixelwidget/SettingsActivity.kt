package com.pixelwidget

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import kotlin.math.min

@Suppress("DEPRECATION")
class SettingsActivity : Activity() {

    private lateinit var cfg: Config
    private lateinit var scroll: ScrollView
    private var preview: ImageView? = null
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    /** edytowany widget (0 = wygląd domyślny dla nowych widgetów) */
    private var editId = 0
    private var kind: WidgetKind? = null
    private var frameIdx = 0
    private var resumedOnce = false
    private var lastDrawn: PreviewOut? = null
    private val handler = Handler(Looper.getMainLooper())
    private val animate = object : Runnable {
        override fun run() {
            val d = lastDrawn
            if (d != null && d.frames.isNotEmpty()) {
                frameIdx = (frameIdx + 1) % d.frames.size
                preview?.setImageBitmap(d.compose(frameIdx))
                handler.postDelayed(this, d.intervalMs.toLong().coerceAtLeast(250L))
            }
        }
    }
    private val widgetUpdate = Runnable { Updater.updateAll(this) }

    private val pink = Color.parseColor("#FF8FD0")
    private val dim = Color.parseColor("#B8A9CC")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appWidgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            // otwarto jako konfigurację nowego widgetu: dodaj go od razu (ustawienia zapisują się na bieżąco)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            editId = appWidgetId
        } else {
            editId = intent?.getIntExtra(EXTRA_EDIT_ID, 0) ?: 0
        }
        if (editId > 0) kind = WidgetKinds.kindOf(this, editId)
        // nowy widget przejmuje zapamiętane ustawienia swojego rodzaju (zanim je wczytamy)
        if (editId > 0) WidgetMemory.adopt(this, editId, kind)
        cfg = Config.load(this, editId)
        // pierwsze otwarcie po aktualizacji aplikacji: przeładuj wszystkie widgety
        try {
            if (Updater.reloadIfUpdated(this)) android.widget.Toast.makeText(this, "Aplikacja zaktualizowana — widgety przeładowane", android.widget.Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {}
        if (intent?.getStringExtra(EXTRA_ASK) == "calendar") requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQ_CAL)
        if (intent?.getStringExtra(EXTRA_ASK) == "bluetooth" && Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT)
        if (cfg.autoLocation && Locator.allowed(this)) detectLocation(false, null)
        scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG) }
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        if (intent?.getStringExtra("open") == "guard") page = "guard"
        // skróty narzędzi (ekran główny, menu ikony aplikacji): od razu właściwa podstrona
        intent?.getStringExtra("open")?.let { o -> if (entries().any { it.id == o }) page = o }
        intent?.getStringExtra("tool")?.let { t -> if (Tools.byId(t) != null) page = "tool:$t" }
        if (kind != null) {
            // podgląd przyklejony u góry: widać go przy każdej zmianie, a ustawienia przewijają się pod nim
            val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG) }
            val pinned = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(6))
                setBackgroundColor(Ui.BG)
                elevation = dp(4).toFloat()
            }
            livePreviewPart(pinned)
            outer.addView(pinned, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            outer.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            setContentView(outer)
        } else {
            setContentView(scroll)
        }
        build()
        fetchWeather(false)
    }

    override fun onResume() {
        super.onResume()
        if (resumedOnce) { cfg = Config.load(this, editId); build(); refreshPreview() }
        resumedOnce = true
        handler.removeCallbacks(animate)
        handler.postDelayed(animate, 600)
    }

    override fun onPause() {
        handler.removeCallbacks(animate)
        cfg.save(this, editId)
        val app = applicationContext
        Thread { Tools.publishDynamic(app) }.start()
        handler.removeCallbacks(widgetUpdate)
        Updater.ensureRunning(this)
        super.onPause()
    }

    // ---------- budowanie interfejsu ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Zwinięte/rozwinięte sekcje (zapamiętane między przebudowami ekranu). */
    private val openSections = HashSet<String>()
    private var sectionsInit = false

    /** Zwijana sekcja: nagłówek z ▸/▾, treść rysowana od razu (szybkie przełączanie). */
    private fun section(parent: LinearLayout, title: String, open: Boolean, fill: (LinearLayout) -> Unit) {
        if (!sectionsInit && open) openSections.add(title)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, dp(4), dp(8)) }
        val head = TextView(this).apply {
            textSize = 17f
            setTextColor(Ui.FG); typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(56); gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = ui.touchBg(Ui.CARD, 16)
        }
        fun upd() {
            val o = title in openSections
            head.text = (if (o) "▾  " else "▸  ") + title
            body.visibility = if (o) View.VISIBLE else View.GONE
        }
        head.setOnClickListener { if (!openSections.remove(title)) openSections.add(title); upd() }
        parent.addView(head, lp(top = 10))
        parent.addView(body)
        fill(body)
        upd()
    }

    private fun build() {
        val keepScroll = scroll.scrollY
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(32))
        }
        scroll.removeAllViews()
        scroll.addView(top, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val k = kind
        if (k == null) {
            // ===== ekran główny: przegląd ustawień z bieżącymi wartościami → podstrony =====
            val pg = page
            val e = entries().firstOrNull { it.id == pg }
            val tp = if (pg != null && pg.startsWith("tool:")) Tools.byId(pg.removePrefix("tool:")) else null
            if (tp != null) buildToolPage(top, tp)
            else if (e == null) { page = null; buildHub(top) } else buildPage(top, e)
        } else {
            // ===== edycja jednego widgetu =====
            top.addView(title("Pixel Widget"))
            val sz = getSharedPreferences(Config.PREFS, MODE_PRIVATE).getString("size_$editId", null)
            top.addView(note("${k.title}: zmiany dotyczą tylko tego widgetu i zapisują się od razu." + (if (sz != null) "\nRozmiar na ekranie: $sz" else "")))
            if (k == WidgetKind.CLOCK || k == WidgetKind.CLOCK_MOCHI) {
                section(top, "Układ: gdzie jest zegar, pogoda" + (if (k == WidgetKind.CLOCK_MOCHI) " i Mochi" else ""), true) { layoutPart(it, k == WidgetKind.CLOCK_MOCHI) }
            }
            section(top, "Wygląd: motyw, czcionka, kolory", k != WidgetKind.CLOCK && k != WidgetKind.CLOCK_MOCHI) { themePart(it); fontPart(it); colorsPart(it) }
            if (k == WidgetKind.CLOCK) {
                section(top, "Dotyk", false) { kindSections(it) }
                section(top, "Co pokazywać", false) { showPart(it) }
            } else if (k == WidgetKind.CLOCK_MOCHI) {
                section(top, "Co pokazywać", false) { showPart(it) }
                section(top, "Mochi i dymek: wygląd i dotyk", false) { clockMochiPart(it) }
                section(top, "Dotyk zegara i pogody", false) { kindSections(it) }
                val ed = Editors(this, editId) { changed(); build() }.also { it.headers = false }
                section(top, "Mochi mówi (o czym, jak często, internet)", false) { ed.talkSection(it) }
                section(top, "Szafa Mochi i karmienie", false) { mochiStyleRow(it); ed.mochiSection(it) }
            } else {
                section(top, if (k.blocks) "Układ i zawartość" else "Zawartość i dotyk", k.blocks) { kindSections(it) }
                section(top, "Co pokazywać", false) { showPart(it) }
            }
            top.addView(button("Ustawienia ogólne (lokalizacja, Mochi, kalendarze, zadania, uprawnienia)") {
                startActivity(Intent(this, SettingsActivity::class.java))
            }, lp(top = 16))
        }
        sectionsInit = true
        if (k != null) top.addView(button("Gotowe") { finish() }, lp(top = 12))
        scroll.post { scroll.scrollTo(0, keepScroll) }
    }

    // ---------- przegląd ustawień (wzorzec Androida: grupy, bieżąca wartość pod nazwą, podstrony) ----------

    private val ui by lazy { Ui(this) }
    /** Otwarta podstrona ustawień ogólnych (null = przegląd). */
    private var page: String? = null
    private var query = ""

    /**
     * Pozycja przeglądu ustawień. [listed] = widoczna na przeglądzie (ukryte nadal działają jako cel skrótów).
     * [open] — zamiast podstrony otwiera inny ekran (ustawienia narzędzia przy samym narzędziu).
     */
    private class Entry(val id: String, val group: String, val icon: String, val title: String, val keywords: String,
                        val value: () -> String?, val listed: Boolean = true, val open: (() -> Unit)? = null,
                        val fill: (LinearLayout) -> Unit = {})

    /** Pojedyncze ustawienie wewnątrz podstrony — tylko dla wyszukiwarki (wynik pokazuje ścieżkę). */
    private class Deep(val title: String, val entry: String, val keywords: String = "")

    private fun ed() = Editors(this, 0) { changed(); build() }.also { it.headers = false }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun missingPermissions(): Int {
        var n = 0
        if (!granted(Manifest.permission.READ_CALENDAR)) n++
        if (!Locator.allowed(this)) n++
        if (MediaListener.declared(this) && !MediaListener.allowed(this)) n++
        if (!Extras.usageAllowed(this)) n++
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) n++
        return n
    }

    private fun appLabel(pkg: String): String? = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { null }

    /** Ustawienia narzędzia otwierane przy samym narzędziu (kontekstowo), z przeglądu — jednym dotknięciem. */
    private fun toolSettings(id: String): () -> Unit = {
        Tools.settingsIntent(this, id)?.let { i -> try { startActivity(i) } catch (_: Throwable) { Toaster.show(this, "Nie udało się otworzyć") } }
    }

    private fun callRecValue(): String {
        val mode = CallRecPrefs.MODES.firstOrNull { it.first == CallRecPrefs.mode(this) }?.second ?: ""
        val n = CallRecPrefs.always(this).size
        return when {
            !CallEngine.paired(this) -> "nieskonfigurowane"
            else -> mode + (if (n > 0) " · osoby: $n" else "")
        }
    }

    // Kolejność grup: najczęściej zmieniane u góry, system i kopia na dole (wytyczne Androida).
    private fun entries(): List<Entry> = listOf(
        Entry("widgets", "Widgety", "📱", "Widgety na ekranie", "edytuj dodaj ekran główny panel zegar twoje widgety",
            { val n = Updater.all(this).size; if (n == 0) "brak na ekranie głównym" else "$n na ekranie głównym" }) { homeSection(it) },
        Entry("clock", "Widgety", "⏰", "Dotknięcie zegara", "budzik alarm aplikacja zegara",
            { "otwiera: " + if (cfg.clockApp.isEmpty()) "zegar systemowy" else appLabel(cfg.clockApp) ?: cfg.clockApp }) { clockAppPart(it) },
        Entry("refresh", "Widgety", "⟳", "Odśwież wszystkie widgety", "przeładuj napraw błąd nie działa",
            { "gdy któryś widget się nie aktualizuje" }, open = {
                val n = Updater.reloadAll(this)
                val errs = Updater.all(this).count { (id, _) -> getSharedPreferences(Config.PREFS, MODE_PRIVATE).contains("render_err_$id") }
                Toaster.show(this, if (n == 0) "Nie ma jeszcze widgetów na ekranie głównym" else "Odświeżono widgety: $n" + if (errs > 0) " (błędy: $errs — raport w „Strażnik aplikacji”)" else "")
            }),

        Entry("look", "Wygląd", "🎨", "Wygląd nowych widgetów", "motyw kolory czcionka font styl",
            { Themes.byId(cfg.themeId).name }) {
            it.addView(ui.explain("Tak będą wyglądać nowo dodane widgety. Każdy widget ustawisz potem osobno (trybik w rogu widgetu albo „Widgety na ekranie”)."))
            previewPart(it); themePart(it); fontPart(it); colorsPart(it)
        },
        Entry("style", "Wygląd", "🖼", "Ikona aplikacji i tapeta", "ikona motyw tapeta wallpaper launcher skróty",
            { val c = AppStyle.currentIcon(this); (if (c.isEmpty()) "ikona domyślna" else "ikona: " + Themes.byId(c).name.substringBefore(" (")) }) { stylePart(it) },

        Entry("location", "Dane w widgetach", "🌤", "Lokalizacja i pogoda", "miasto gps pogoda wschód zachód",
            { if (cfg.autoLocation) "automatycznie · ${cfg.city}" else cfg.city }) { locationPart(it) },
        Entry("calendar", "Dane w widgetach", "📅", "Kalendarze", "google microsoft outlook wydarzenia plan dnia",
            { if (granted(Manifest.permission.READ_CALENDAR)) "dostęp włączony" else "brak dostępu" }) { ed().calendarSection(it) },
        Entry("transit", "Dane w widgetach", "🚏", "Komunikacja miejska ZTM", "odjazdy przystanki tramwaj autobus trasa połączenia rozkład poznań",
            { val g = Ztm.groups(this).size; (if (g > 0) "przystanki: $g · " else "") + (if (Ztm.hasNet(this)) "wyszukiwarka gotowa" else if (Ztm.hasStatic(this)) "rozkład pobrany" else "rozkład niepobrany") }) { ed().poznanSection(it) },
        Entry("news", "Dane w widgetach", "📰", "Wiadomości", "rss nagłówki źródło tematy ukryj poznań lokalne",
            { (NetFacts.NEWS_SOURCES.firstOrNull { it.first == NetFacts.newsSource(this) }?.second ?: "Google News") + " · " + arrayOf("1 linia", "2 linie", "3 linie")[NetFacts.wLines(this) - 1] }) { ed().newsSection(it) },
        Entry("bt", "Dane w widgetach", "🎧", "Baterie Bluetooth", "słuchawki zegarek bateria",
            { null }) { ed().bluetoothSection(it) },

        Entry("callrec_s", "Narzędzia", "📞", "Nagrywanie rozmów", "rozmowy telefon whatsapp messenger osoby lista wifi restart transkrypcja",
            { "eksperymentalne · " + callRecValue() }, open = toolSettings("callrec")),
        Entry("screenrec_s", "Narzędzia", "🎬", "Nagrywanie ekranu", "dźwięk mikrofon jakość rozdzielczość skróty powiadomienie wideorozmowa",
            { "eksperymentalne · " + (ScreenRecPrefs.AUDIO.firstOrNull { it.first == ScreenRecPrefs.audio(this) }?.second ?: "") }, open = toolSettings("screenrec")),
        Entry("recorder_s", "Narzędzia", "🎙", "Dyktafon", "notatki głosowe transkrypcja tekst",
            { "eksperymentalne · notatki głosowe, zamiana na tekst" }, open = toolSettings("recorder")),
        Entry("tasks", "Narzędzia", "✅", "Zadania i notatki", "google tasks keep lista arkusz synchronizacja sheets",
            { if (SheetSync.enabled(this)) "synchronizacja z Arkuszem włączona" else "tylko na telefonie" }) { ed().tasksSection(it) },
        Entry("mochi", "Narzędzia", "🐱", "Mochi", "szafa karmienie maskotka mówi dymek wiadomości ciekawostki",
            { "szafa, karmienie, o czym mówi" }) { root ->
            root.addView(ui.header("Szafa i karmienie")); ed().mochiSection(root)
            root.addView(ui.header("Mochi mówi")); ed().talkSection(root)
        },
        Entry("talk", "Narzędzia", "💬", "Mochi mówi", "dymek wiadomości ciekawostki internet",
            { null }, listed = false) { ed().talkSection(it) },

        Entry("background", "Telefon", "🔋", "Działanie w tle", "xiaomi autostart bateria usługa niezawodny powiadomienie",
            { if (cfg.keepAlive) "tryb niezawodny" else "standardowe" }) { backgroundPart(it) },
        Entry("perms", "Telefon", "🔐", "Uprawnienia", "zgody lokalizacja kalendarz powiadomienia kroki",
            { val m = missingPermissions(); if (m == 0) "wszystkie przyznane" else "brakuje: $m" }) { permissionsPart(it) },
        Entry("guard", "Telefon", "🛡", "Strażnik aplikacji", "sync zegarek uruchamianie aplikacji w tle moduły",
            { if (AppGuard.enabled(this)) "włączony" else "wyłączony" }) { ed().guardSection(it) },

        Entry("sync", "Kopia i aktualizacja", "💾", "Kopia ustawień", "kopia zapasowa eksport import plik nowy telefon przenieś",
            { "eksport i import do pliku" }) { syncPart(it) },
        Entry("update", "Kopia i aktualizacja", "⬆", "Aktualizacja", "update wersja github nowa pobierz zainstaluj",
            { if (AppUpdate.knownNewer(this)) "jest nowa wersja!" else "wersja " + AppUpdate.shortSha(AppUpdate.currentSha(this)) }) { updatePart(it) },
    )

    /** Indeks wyszukiwarki: pojedyncze ustawienia z podstron (wynik prowadzi na właściwą podstronę). */
    private val deep = listOf(
        Deep("Motyw", "look", "kolory styl goth kawaii pixel"), Deep("Czcionka", "look", "font krój"), Deep("Kolory", "look", "akcent tło tekst"),
        Deep("Ikona aplikacji", "style", "launcher"), Deep("Tapeta w stylu motywu", "style", "wallpaper tło ekranu gwiazdki"),
        Deep("Skróty narzędzi w menu ikony", "style", "przytrzymanie ikony aplikacji"),
        Deep("Miasto", "location", "gps lokalizacja"), Deep("Automatyczna lokalizacja", "location", "gps"),
        Deep("Przystanki w widgecie", "transit", "odjazdy ulubione"), Deep("Pobierz rozkład", "transit", "gtfs dane"),
        Deep("Wiadomości z Poznania", "news", "lokalne źródła"), Deep("Liczba linii nagłówka", "news", "rozmiar"),
        Deep("Synchronizacja z Arkuszem Google", "tasks", "sheets skrypt notatki zadania"),
        Deep("Szafa Mochi", "mochi", "ubranka wygląd"), Deep("Karmienie Mochi", "mochi", "jedzenie"), Deep("O czym mówi Mochi", "mochi", "dymek tematy"),
        Deep("Autostart (Xiaomi)", "background", "uruchamianie"), Deep("Oszczędzanie baterii", "background", "optymalizacja bez ograniczeń"),
        Deep("Tryb niezawodny", "background", "powiadomienie usługa"),
        Deep("Uprawnienie do lokalizacji", "perms"), Deep("Uprawnienie do kalendarza", "perms"), Deep("Dostęp do powiadomień", "perms", "muzyka media"),
        Deep("Moduły Pixel Widget", "guard", "widgety usługi"), Deep("Raport błędów widgetów", "guard"),
        Deep("Lista osób do nagrywania", "callrec_s", "kontakty numery wybrane"), Deep("Wi‑Fi po restarcie", "callrec_s", "debugowanie połączenie"),
        Deep("Tryb nagrywania rozmów", "callrec_s", "pytaj automatycznie"), Deep("Diagnostyka nagrywania", "callrec_s", "test"),
        Deep("Skróty w powiadomieniu", "screenrec_s", "pauza stop"), Deep("Dźwięk nagrania ekranu", "screenrec_s", "mikrofon wideorozmowa"),
        Deep("Automatyczna transkrypcja", "recorder_s", "zamiana na tekst"),
        Deep("Eksport ustawień do pliku", "sync"), Deep("Wczytaj ustawienia z pliku", "sync", "import"),
    )

    private fun openEntry(e: Entry) {
        query = ""
        if (e.open != null) { e.open.invoke(); return }
        page = e.id; build(); scroll.post { scroll.scrollTo(0, 0) }
    }

    // ---------- aktualizacja z GitHuba ----------

    private var updating = false

    private fun updatePart(root: LinearLayout) {
        val cur = AppUpdate.currentSha(this)
        root.addView(note("Zainstalowana wersja: " + AppUpdate.shortSha(cur) + (if (cur == "dev") " (zbudowana lokalnie)" else "")))
        val status = note(if (AppUpdate.knownNewer(this)) "Na GitHubie jest nowsza wersja." else "")
        root.addView(button("⬆ Sprawdź i zainstaluj aktualizację") { runUpdate(status) })
        root.addView(status)
        root.addView(note(
            "Aplikacja pobiera najnowszą wersję z publicznego repozytorium ${AppUpdate.REPO} (to samo APK, które buduje GitHub po każdej zmianie) " +
                "i otwiera systemowy instalator. Android zawsze pyta „Zainstalować?” — aplikacje spoza Sklepu Play nie mogą tego pominąć. " +
                "Ustawienia i widgety zostają."
        ))
    }

    private fun runUpdate(status: TextView) {
        if (updating) return
        if (!AppUpdate.canInstall(this)) {
            AlertDialog.Builder(this).setTitle("Jedno pozwolenie")
                .setMessage("Żeby aplikacja mogła sama się aktualizować, włącz na następnym ekranie „Zezwalaj z tego źródła”. Potem wróć i dotknij przycisku jeszcze raz.")
                .setPositiveButton("Otwórz") { _, _ -> AppUpdate.askInstallPermission(this) }
                .setNegativeButton("Anuluj", null).show()
            return
        }
        updating = true
        status.text = "Sprawdzam GitHuba…"
        Thread {
            try {
                val r = AppUpdate.check(this)
                if (!AppUpdate.isNewer(this, r)) {
                    runOnUiThread { status.text = "Masz najnowszą wersję (${AppUpdate.shortSha(r.sha)} z ${r.date})."; updating = false }
                    return@Thread
                }
                runOnUiThread { status.text = "Pobieram wersję ${AppUpdate.shortSha(r.sha)} z ${r.date}…" }
                val apk = AppUpdate.download(this, r) { pct -> runOnUiThread { status.text = "Pobieram wersję ${AppUpdate.shortSha(r.sha)}: $pct%" } }
                runOnUiThread { status.text = "Otwieram instalator — dotknij „Zainstaluj” / „Aktualizuj”." }
                AppUpdate.install(this, apk)
            } catch (t: Throwable) {
                runOnUiThread { status.text = "Nie udało się: " + (t.message ?: t.javaClass.simpleName) }
            } finally {
                updating = false
            }
        }.start()
    }

    /** Raz na kilka godzin sprawdza w tle, czy jest nowa wersja (dla paska na ekranie ustawień). */
    private fun checkUpdateQuietly() {
        if (System.currentTimeMillis() - AppUpdate.lastCheckAt(this) < 3 * 3600_000L) return
        Thread {
            try {
                AppUpdate.check(this)
                runOnUiThread { if (!isFinishing && kind == null && page == null && AppUpdate.knownNewer(this)) build() }
            } catch (_: Throwable) {}
        }.start()
    }

    private fun norm(t: String) = java.text.Normalizer.normalize(t.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").replace('ł', 'l').replace(Regex("[-‐‑]"), "")

    private fun matches(q: String, vararg parts: String): Boolean {
        val words = norm(parts.joinToString(" ")).split(' ', ',', '·', '(', ')', '/')
        return q.split(' ').filter { it.isNotEmpty() }.all { w -> words.any { it.startsWith(w) } || norm(parts.first()).contains(w) }
    }

    /**
     * Przegląd: wyszukiwarka na górze, ostrzeżenia tylko gdy trzeba, siatka narzędzi, potem ustawienia w grupach
     * (nazwa + bieżąca wartość pod spodem; wszystko jednym dotknięciem — płasko zamiast głęboko).
     */
    private fun buildHub(top: LinearLayout) {
        top.addView(ui.title("Pixel Widget"))
        val et = EditText(this).apply {
            hint = "🔍 Szukaj narzędzi i ustawień"
            setText(query); setSelection(query.length)
            setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 16f; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            minHeight = dp(52)
            background = ui.rounded(Ui.CARD, 26, Ui.LINE)
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        top.addView(et, ui.lp(12))
        // stan, który wymaga uwagi (zamiast chować go w podstronach)
        val alerts = ui.vbox()
        top.addView(alerts)
        fun alert(text: String, sub: String, onClick: () -> Unit) {
            val c = ui.hbox().apply {
                background = ui.touchBg(Ui.CARD2, 16); minimumHeight = dp(56); setPadding(dp(14), dp(10), dp(14), dp(10))
                setOnClickListener { ui.tick(it); onClick() }
            }
            val mid = ui.vbox()
            mid.addView(ui.text(text, 15f, Ui.FG, true))
            mid.addView(ui.text(sub, 13f, Ui.DIM, lines = 2))
            c.addView(mid, ui.weight())
            c.addView(ui.text("›", 22f, Ui.ACCENT, true))
            alerts.addView(c, ui.lp(10))
        }
        if (AppUpdate.knownNewer(this)) alert("⬆ Jest nowa wersja aplikacji", "Dotknij, żeby pobrać i zainstalować") { goPage("update") }
        else checkUpdateQuietly()
        val miss = missingPermissions()
        if (miss > 0) alert("🔐 Brakuje uprawnień: $miss", "Część widgetów może nie mieć danych — dotknij, żeby przyznać") { goPage("perms") }

        val body = ui.vbox()
        top.addView(body)
        fun render() {
            body.removeAllViews()
            val q = norm(query.trim())
            val all = entries()
            if (q.isEmpty()) {
                toolsGrid(body)
                body.addView(ui.header("Ustawienia"), ui.lp(6))
                var group = ""
                var card: LinearLayout? = null
                for (e in all.filter { it.listed }) {
                    if (e.group != group || card == null) {
                        group = e.group
                        body.addView(ui.text(group, 13f, Ui.DIM, true).apply { setPadding(dp(4), dp(14), dp(4), dp(6)) })
                        card = ui.card(6).also { body.addView(it) }
                    } else card.addView(ui.divider())
                    val v = try { e.value() } catch (_: Throwable) { null }
                    card.addView(ui.row(e.icon, e.title, v, "›", { openEntry(e) }))
                }
                body.addView(ui.hint("Wygląd jednego widgetu zmienisz trybikiem w jego rogu. Ustawienia narzędzia są też przy samym narzędziu (przytrzymaj jego ikonę).", Ui.DIM, 12f), ui.lp(10))
                return
            }
            // ---- wyniki wyszukiwania: narzędzia, ustawienia, pojedyncze opcje (ze ścieżką) ----
            var any = false
            val tools = Tools.ALL.filter { t -> t.hub && matches(q, t.name, t.desc) }
            if (tools.isNotEmpty()) {
                any = true
                body.addView(ui.header("Narzędzia"))
                val c = ui.card(6).also { body.addView(it) }
                for ((i, t) in tools.withIndex()) {
                    if (i > 0) c.addView(ui.divider())
                    c.addView(ui.row("", t.name, t.desc, "›", { query = ""; openTool(t) }, { toolMenu(t) }))
                }
            }
            val shown = all.filter { e -> matches(q, e.title, e.keywords, e.group) }
            val byId = all.associateBy { it.id }
            val opts = deep.filter { d -> matches(q, d.title, d.keywords) && byId[d.entry] != null && shown.none { it.id == d.entry && norm(it.title) == norm(d.title) } }
            if (shown.isNotEmpty() || opts.isNotEmpty()) {
                any = true
                body.addView(ui.header("Ustawienia"))
                val c = ui.card(6).also { body.addView(it) }
                var first = true
                for (e in shown) {
                    if (!first) c.addView(ui.divider()); first = false
                    c.addView(ui.row(e.icon, e.title, e.group, "›", { openEntry(e) }))
                }
                for (d in opts) {
                    val e = byId[d.entry]!!
                    if (!first) c.addView(ui.divider()); first = false
                    c.addView(ui.row(e.icon, d.title, "${e.group} › ${e.title}", "›", { openEntry(e) }))
                }
            }
            if (!any) body.addView(ui.hint("Nic nie pasuje do „$query”. Spróbuj innego słowa, np. „tapeta”, „przystanki”, „Wi‑Fi”."), ui.lp(8))
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { query = s?.toString() ?: ""; render() }
        })
        render()
    }

    /** Pasek podstrony: strzałka wstecz (48 dp) i tytuł zgodny z nazwą pozycji na przeglądzie. */
    private fun pageBar(top: LinearLayout, title: String, back: () -> Unit) {
        val bar = ui.hbox()
        bar.addView(TextView(this).apply {
            text = "←"; textSize = 24f; setTextColor(Ui.FG); gravity = Gravity.CENTER
            contentDescription = "Wstecz"
            background = ui.touchBg(Color.TRANSPARENT, 24)
            setOnClickListener { ui.tick(it); back() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        bar.addView(ui.title(title).apply { textSize = 22f; setPadding(dp(6), 0, 0, 0); maxLines = 2 }, ui.weight())
        top.addView(bar)
    }

    private fun buildPage(top: LinearLayout, e: Entry) {
        top.setPadding(dp(12), dp(12), dp(16), dp(32))
        pageBar(top, e.title) { page = null; build(); scroll.post { scroll.scrollTo(0, 0) } }
        val body = ui.vbox().apply { setPadding(dp(4), 0, 0, 0) }
        e.fill(body)
        top.addView(body, ui.lp(4))
    }

    @Deprecated("Android 13+ też wywołuje")
    override fun onBackPressed() {
        if (kind == null && page != null) { page = null; build(); scroll.post { scroll.scrollTo(0, 0) } }
        else super.onBackPressed()
    }

    private fun previewPart(root: LinearLayout) {
        val frame = FrameLayout(this)
        frame.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#2F4B7C"), Color.parseColor("#A0587A"))).apply {
            cornerRadius = dp(12).toFloat()
        }
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
        preview = iv
        val (pw, ph) = previewSizeDp()
        frame.addView(iv, FrameLayout.LayoutParams(dp(pw), dp(ph)).apply {
            setMargins(dp(10), dp(10), dp(10), dp(10))
            gravity = Gravity.CENTER_HORIZONTAL
        })
        root.addView(frame, lp(top = 12))
        refreshPreview()
    }

    private fun themePart(root: LinearLayout) {
        // animacja ikony pogody
        root.addView(button("Animacja pogody: " + (WeatherFx.MODES.firstOrNull { it.first == cfg.animations }?.second ?: cfg.animations)) {
            AlertDialog.Builder(this).setTitle("Animacja ikony pogody")
                .setItems(WeatherFx.MODES.map { it.second }.toTypedArray()) { _, i -> cfg.animations = WeatherFx.MODES[i].first; changed(); build() }
                .show()
        })
        root.addView(note("Deszcz spada z chmurki, promienie słońca się obracają, piorun błyska. Wyłącza się sama w oszczędzaniu baterii i przy „Usuń animacje” w systemie. Android 12+."))
        // motyw
        val themeSpinner = Spinner(this)
        themeSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, Themes.all.map { it.name }).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val curTheme = Themes.all.indexOfFirst { it.id == cfg.themeId }.coerceAtLeast(0)
        themeSpinner.setSelection(curTheme)
        themeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position == curTheme) return
                cfg.applyTheme(Themes.all[position])
                changed()
                handler.post { build() }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        root.addView(themeSpinner)
        root.addView(note("Wybór motywu ustawia jego kolory, czcionkę i przezroczystość. Potem możesz wszystko zmienić poniżej."))

    }

    private fun clockAppPart(root: LinearLayout) {
        // aplikacja zegara otwierana po kliknięciu godziny
        val apps = ClockApps.installed(this)
        val appNames = ArrayList<String>().apply {
            add("Domyślna systemowa")
            apps.forEach { add("${it.second} (${it.first})") }
        }
        val appSpinner = Spinner(this)
        appSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, appNames).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        appSpinner.setSelection(apps.indexOfFirst { it.first == cfg.clockApp } + 1)
        appSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                val pkg = if (pos == 0) "" else apps[pos - 1].first
                if (pkg != cfg.clockApp) { cfg.clockApp = pkg; changed() }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        root.addView(appSpinner)
        root.addView(note("Wybierz, którą aplikację zegara (budziki, stoper) ma otwierać dotknięcie godziny na widgecie."))

    }

    private fun fontPart(root: LinearLayout) {
        // czcionka
        val fontNames = ArrayList<String>()
        fontNames.add("Czcionka motywu")
        Fonts.all.forEach { fontNames.add(it.name) }
        fontNames.add(if (cfg.customFontName.isNotEmpty()) "Własna: ${cfg.customFontName}" else "Własny plik (.ttf / .otf)…")
        val fontSpinner = Spinner(this)
        fontSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, fontNames).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val curFont = when (cfg.fontId) {
            "theme" -> 0
            "custom" -> fontNames.size - 1
            else -> Fonts.all.indexOfFirst { it.id == cfg.fontId } + 1
        }.coerceIn(0, fontNames.size - 1)
        fontSpinner.setSelection(curFont)
        fontSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position == curFont) return
                when {
                    position == 0 -> { cfg.fontId = "theme"; changed() }
                    position == fontNames.size - 1 -> {
                        if (cfg.customFontPath.isNotEmpty() && File(cfg.customFontPath).exists()) {
                            cfg.fontId = "custom"; changed()
                        } else {
                            pickFont()
                        }
                    }
                    else -> { cfg.fontId = Fonts.all[position - 1].id; changed() }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        root.addView(fontSpinner)
        root.addView(button("Wczytaj własną czcionkę z telefonu…") { pickFont() })
        root.addView(button("Godzina: " + (Fonts.CLOCK_MODES.firstOrNull { it.first == cfg.clockMode }?.second ?: cfg.clockMode)) {
            AlertDialog.Builder(this).setTitle("Jak wyświetlać godzinę")
                .setItems(Fonts.CLOCK_MODES.map { it.second }.toTypedArray()) { _, i -> cfg.clockMode = Fonts.CLOCK_MODES[i].first; changed(); build() }
                .show()
        })
        root.addView(note(
            "Systemowy zegar to zegar Androida: zawsze pokazuje dokładną godzinę, nawet gdy telefon ubije aplikację. " +
                "Launcher Xiaomi/POCO wyświetla go jednak swoją czcionką. „W wybranej czcionce” rysuje godzinę jak resztę widgetu " +
                "i odświeża ją co minutę, więc gdy telefon uśpi aplikację, godzina może się spóźniać. Własna czcionka (.ttf) zawsze działa w ten sposób."
        ))

    }

    private fun colorsPart(root: LinearLayout) {
        // kolory
        root.addView(colorRow("Tekst (zegar)", cfg.textColor) { cfg.textColor = it })
        root.addView(colorRow("Akcent (data, ramka)", cfg.accentColor) { cfg.accentColor = it })
        root.addView(colorRow("Drugi akcent", cfg.accent2Color) { cfg.accent2Color = it })
        root.addView(colorRow("Tło panelu", cfg.bgColor) { cfg.bgColor = it })
        root.addView(seekRow("Przezroczystość tła", 0, 100, cfg.bgAlpha, { "tło ${it}% kryjące (0 = całkiem przezroczyste)" }) { cfg.bgAlpha = it })
        if (kind != WidgetKind.CLOCK && kind != WidgetKind.CLOCK_MOCHI) root.addView(seekRow("Rozmiar zegara", 60, 130, cfg.clockScale, { "${it}%" }) { cfg.clockScale = it })
        if (kind != WidgetKind.CLOCK && kind != WidgetKind.CLOCK_MOCHI) root.addView(seekRow("Wielkość tekstu i elementów", 80, 180, cfg.uiScale, { "${it}% (większe = czytelniej, mniej się mieści)" }) { cfg.uiScale = it })
        root.addView(switchRow("Cień pod tekstem (czytelność na tapecie)", cfg.textShadow) { cfg.textShadow = it })

    }

    private fun showPart(root: LinearLayout) {
        // elementy
        if (kind == null || kind == WidgetKind.CLOCK || kind == WidgetKind.CLOCK_MOCHI) {
        root.addView(switchRow("Zegar 24-godzinny", cfg.use24h) { cfg.use24h = it })
        root.addView(switchRow("Data", cfg.showDate) { cfg.showDate = it })
        root.addView(switchRow("Pełna data (dzień tygodnia i miesiąc)", cfg.dateFull) { cfg.dateFull = it })
        root.addView(switchRow("Pogoda", cfg.showWeather) { cfg.showWeather = it })
        root.addView(switchRow("Prognoza na kolejne godziny", cfg.showForecast) { cfg.showForecast = it })
        root.addView(switchRow("Temperatura w °F", cfg.fahrenheit) { cfg.fahrenheit = it })
        root.addView(switchRow("Bateria telefonu", cfg.showBattery) { cfg.showBattery = it })
        root.addView(switchRow("Baterie akcesoriów (słuchawki, zegarek) pod baterią telefonu", cfg.showBtBattery) { cfg.showBtBattery = it; if (it && !BtBattery.allowed(this) && Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT) })
        if (cfg.showBtBattery && !BtBattery.allowed(this)) root.addView(button("Zezwól na „Urządzenia w pobliżu”, żeby widzieć słuchawki i zegarek") {
            if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT)
        })
        root.addView(switchRow("Następny budzik", cfg.showAlarm) { cfg.showAlarm = it })
        if (cfg.showAlarm) alarmCheck()?.let { root.addView(it) }
        root.addView(switchRow("Następne wydarzenie z kalendarza", cfg.showEvent) { cfg.showEvent = it })
        root.addView(switchRow("Faza księżyca i wschód/zachód słońca", cfg.showSun) { cfg.showSun = it })
        root.addView(switchRow(if (kind == WidgetKind.CLOCK_MOCHI) "Mochi (animowana)" else "Maskotka (nastrój zależy od pory dnia i baterii)", cfg.showMascot) { cfg.showMascot = it })
        root.addView(switchRow("Ozdoby w rogach (motywy pixel)", cfg.showDeco) { cfg.showDeco = it })
        root.addView(switchRow("Trybik ustawień na widgecie", cfg.showGear) { cfg.showGear = it })
        root.addView(switchRow("Ostrzeżenie „deszcz za … min”", cfg.showRain) { cfg.showRain = it })
        root.addView(note("Maskotka i prognoza zmieszczą się razem tylko na większym widgecie. Rozciągnij widget, żeby zobaczyć wszystko."))
        } else {
            root.addView(header("Co pokazywać"))
            root.addView(switchRow("Zegar 24-godzinny", cfg.use24h) { cfg.use24h = it })
            root.addView(switchRow("Pełna data", cfg.dateFull) { cfg.dateFull = it })
            root.addView(switchRow("Ostrzeżenie „deszcz za … min”", cfg.showRain) { cfg.showRain = it })
            root.addView(switchRow("Jakość powietrza (AQI)", cfg.showAir) { cfg.showAir = it })
            root.addView(switchRow("Temperatura w °F", cfg.fahrenheit) { cfg.fahrenheit = it })
            if (kind == WidgetKind.PANEL) root.addView(switchRow("Mochi w panelu", cfg.showMascot) { cfg.showMascot = it })
            root.addView(switchRow("Trybik ustawień na widgecie", cfg.showGear) { cfg.showGear = it })
        }

    }

    private fun locationPart(root: LinearLayout) {
        // pogoda
        val cityLabel = TextView(this).apply {
            text = "Teraz: ${cfg.city}"
            setTextColor(Color.WHITE)
            textSize = 15f
        }
        root.addView(cityLabel, lp(top = 4))
        root.addView(switchRow("Wykrywaj lokalizację automatycznie", cfg.autoLocation) {
            cfg.autoLocation = it
            if (it) detectLocation(true, cityLabel)
        })
        root.addView(button("Wykryj lokalizację teraz") { cfg.autoLocation = true; detectLocation(true, cityLabel) })
        if (cfg.autoLocation && Locator.allowed(this) && !Locator.backgroundAllowed(this) && Build.VERSION.SDK_INT >= 29)
            root.addView(button("🚗 Aktualizuj też w tle (w trasie)") {
                AlertDialog.Builder(this).setTitle("Lokalizacja w tle")
                    .setMessage("Żeby widgety same zmieniały miejsce, gdy jedziesz, wybierz na następnym ekranie „Zezwalaj zawsze”. Aplikacja tylko słucha pozycji, o które i tak prosi telefon — bez dodatkowego zużycia baterii.")
                    .setPositiveButton("Dalej") { _, _ -> requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQ_BGLOC) }
                    .setNegativeButton("Nie teraz", null).show()
            })
        else if (cfg.autoLocation && Locator.backgroundAllowed(this)) root.addView(note("✓ Lokalizacja aktualizuje się też w tle — w trasie widgety same zmieniają miejsce."))
        root.addView(note("Przybliżona lokalizacja (sieć) wystarcza do pogody. Gdy wpiszesz miejscowość ręcznie, automatyczne wykrywanie się wyłączy (włączysz je z powrotem przełącznikiem albo na ekranie pogody)."))
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cityInput = EditText(this).apply {
            hint = "Wpisz miejscowość"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(Color.WHITE)
            setHintTextColor(dim)
        }
        searchRow.addView(cityInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val search = Button(this).apply {
            text = "Szukaj"
            setOnClickListener { searchCity(cityInput.text.toString().trim(), cityLabel) }
        }
        searchRow.addView(search)
        root.addView(searchRow)
        root.addView(button("Odśwież pogodę teraz") { fetchWeather(true) })

    }

    private fun backgroundPart(root: LinearLayout) {
        // działanie w tle
        root.addView(switchRow("Tryb niezawodny (usługa z małym powiadomieniem)", cfg.keepAlive) {
            cfg.keepAlive = it
            if (it) Updater.startService(this)
            else stopService(Intent(this, KeepAliveService::class.java))
        })
        root.addView(button("Ukryj stałe powiadomienie (usługa działa dalej)") {
            try { startActivity(Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, KeepAliveService.CHANNEL)) } catch (_: Throwable) { openAppInfo() }
        })
        root.addView(note("Powiadomienie jest już ciche i zwinięte na dole listy. Po przesunięciu nie wraca. Żeby nie pojawiało się wcale: przycisk wyżej → wyłącz „Pokazuj powiadomienia”."))
        root.addView(note(
            "Widget jest wyświetlany przez launcher, więc „Wyczyść wszystko” go nie usuwa. " +
                "Xiaomi potrafi jednak uśpić aplikację, i wtedy pogoda, bateria i Mochi odświeżają się rzadziej. " +
                "Te dwa kroki temu zapobiegają:"
        ))
        root.addView(button("1. Autostart: włącz dla Pixel Widget") { openAutostart() })
        root.addView(button("2. Bateria: wybierz „Bez ograniczeń”") { openBattery() })
        root.addView(note("Godzina i data chodzą same (natywny zegar), bez kłódki. Kłódka w ostatnich aplikacjach jest opcjonalna: pomaga tylko pogodzie, Mochi i reszcie odświeżać się bez opóźnień."))
        root.addView(button("Ustawienia aplikacji w systemie") { openAppInfo() })

    }

    private fun permissionsPart(root: LinearLayout) {
        // uprawnienia
        root.addView(button(check(DataSource.snapshot(this).calendarAllowed) + "Kalendarz (wydarzenia, plan dnia)") {
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQ_CAL)
        })
        root.addView(button(check(Locator.allowed(this)) + "Lokalizacja (pogoda tam, gdzie jesteś)") {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
        })
        if (MediaListener.declared(this)) {
            root.addView(button(check(MediaListener.allowed(this)) + "Dostęp do powiadomień (muzyka, licznik powiadomień)") {
                try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: Throwable) { openAppInfo() }
            })
            root.addView(note("Dzięki temu panel pokazuje tytuł i okładkę z każdego odtwarzacza, a Mochi rozpoznaje ponad 1000 kapel rock/metal. Na Xiaomi pomaga też w działaniu w tle. Na Androidzie 13+ najpierw: Informacje o aplikacji → ⋮ → „Zezwól na ustawienia z ograniczeniami”."))
        } else {
            root.addView(note("Muzyka: przyciski w panelu sterują każdym odtwarzaczem, a Mochi tańczy, gdy coś gra. Tytuł (i rozpoznawanie kapel metalowych) pokazuje się dla odtwarzaczy, które go rozgłaszają. W Spotify włącz: Ustawienia → „Stan transmisji urządzenia” (Device Broadcast Status)."))
        }
        if (Build.VERSION.SDK_INT >= 29 && Extras.hasStepSensor(this)) {
            root.addView(button(check(Extras.stepsAllowed(this)) + "Aktywność fizyczna (kroki)") {
                requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), REQ_STEPS)
            })
        }
        root.addView(button(check(Extras.usageAllowed(this)) + "Dostęp do danych o użyciu (czas przed ekranem)") {
            try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (_: Throwable) { openAppInfo() }
        })
        if (Build.VERSION.SDK_INT >= 33) {
            root.addView(button("Zezwól na powiadomienia (dla trybu niezawodnego)") {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
            })
        }

    }

    // ---------- pomocnicze widoki ----------

    private fun lp(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { setMargins(0, dp(top), 0, dp(bottom)) }

    private fun title(t: String) = TextView(this).apply {
        text = t; textSize = 26f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
    }

    private fun header(t: String) = TextView(this).apply {
        text = t; textSize = 16f; setTextColor(Ui.ACCENT); typeface = Typeface.DEFAULT_BOLD
        layoutParams = lp(top = 22, bottom = 4)
    }

    private fun note(t: String) = ui.explain(t, dim).apply {
        layoutParams = lp(top = 4, bottom = 4)
    }

    private fun button(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        textSize = 15f; setTextColor(Ui.FG); minHeight = dp(48); stateListAnimator = null
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = ui.touchBg(Ui.CARD2, 14)
        layoutParams = lp(top = 6)
        setOnClickListener { onClick() }
    }

    /**
     * Xiaomi zgłasza budzik „punktami kontrolnymi” (−60 / −15 min) i nie zawsze da się zgadnąć, który to.
     * Jedno dotknięcie właściwej godziny naprawia ją od razu i uczy aplikację na kolejne dni.
     */
    private fun alarmCheck(): View? {
        val (shown, options) = try { NextAlarm.xiaomiChoices(this) } catch (_: Throwable) { null } ?: return null
        if (shown <= 0L) return null
        val f = java.text.SimpleDateFormat("HH:mm", java.util.Locale("pl", "PL"))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(2), 0, dp(8)) }
        box.addView(TextView(this).apply {
            text = "Na widgecie: budzik ${f.format(java.util.Date(shown))}. Zła godzina? Dotknij prawdziwej:"
            setTextColor(dim); textSize = 13f
        })
        box.addView(ui.chipRow(*options.distinct().map { t ->
            ui.chip(f.format(java.util.Date(t)), t == shown) {
                NextAlarm.xiaomiConfirm(this, t)
                Updater.updateAll(this)
                Toaster.show(this, "Zapamiętane: ${f.format(java.util.Date(t))}")
                recreate()
            }
        }.toTypedArray()))
        return box
    }

    private fun switchRow(t: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val s = Switch(this)
        s.text = t
        s.setTextColor(Color.WHITE)
        s.textSize = 15f
        s.isChecked = value
        s.minHeight = dp(48)
        s.setPadding(0, dp(8), 0, dp(8))
        s.setOnCheckedChangeListener { _, checked -> onChange(checked); changed() }
        return s
    }

    private fun seekRow(t: String, min: Int, max: Int, value: Int, label: (Int) -> String, onChange: (Int) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(4)) }
        val tv = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f; text = "$t: ${label(value)}" }
        val sb = SeekBar(this).apply {
            this.max = max - min
            progress = value - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = progress + min
                    tv.text = "$t: ${label(v)}"
                    if (fromUser) { onChange(v); changed() }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        box.addView(tv)
        box.addView(sb)
        return box
    }

    private fun colorRow(t: String, color: Int, onPick: (Int) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val tv = TextView(this).apply { text = t; setTextColor(Color.WHITE); textSize = 15f }
        row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = View(this)
        fun paint(col: Int) {
            sw.background = GradientDrawable().apply {
                setColor(col or 0xFF000000.toInt())
                setStroke(dp(2), Color.WHITE)
                cornerRadius = dp(6).toFloat()
            }
        }
        paint(color)
        sw.setOnClickListener {
            pickColor(t, color) { newColor ->
                onPick(newColor)
                paint(newColor)
                changed()
            }
        }
        row.addView(sw, LinearLayout.LayoutParams(dp(64), dp(36)))
        return row
    }

    private fun pickColor(title: String, initial: Int, onPick: (Int) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
        var cur = initial or 0xFF000000.toInt()
        var updating = false
        val swatch = View(this)
        swatch.setBackgroundColor(cur)
        box.addView(swatch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))

        val hex = EditText(this).apply {
            setText(String.format("#%06X", cur and 0xFFFFFF))
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(Color.WHITE)
        }
        val sr = SeekBar(this).apply { max = 255; progress = Color.red(cur) }
        val sg = SeekBar(this).apply { max = 255; progress = Color.green(cur) }
        val sb = SeekBar(this).apply { max = 255; progress = Color.blue(cur) }

        fun setColor(col: Int, fromHex: Boolean) {
            cur = col or 0xFF000000.toInt()
            updating = true
            swatch.setBackgroundColor(cur)
            if (!fromHex) hex.setText(String.format("#%06X", cur and 0xFFFFFF))
            sr.progress = Color.red(cur); sg.progress = Color.green(cur); sb.progress = Color.blue(cur)
            updating = false
        }

        val l = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (updating || !fromUser) return
                setColor(Color.rgb(sr.progress, sg.progress, sb.progress), false)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        }
        sr.setOnSeekBarChangeListener(l); sg.setOnSeekBarChangeListener(l); sb.setOnSeekBarChangeListener(l)

        hex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (updating) return
                val t = s?.toString()?.trim() ?: return
                if (t.length == 7 && t.startsWith("#")) {
                    try { setColor(Color.parseColor(t), true) } catch (_: IllegalArgumentException) {}
                }
            }
        })

        box.addView(hex)
        box.addView(smallLabel("R")); box.addView(sr)
        box.addView(smallLabel("G")); box.addView(sg)
        box.addView(smallLabel("B")); box.addView(sb)

        val presets = listOf(
            "#FFFFFF", "#FFE6F7", "#FF8FD0", "#FF3D8B", "#B79CFF", "#9B5CFF", "#59BDF0",
            "#00F0D0", "#9BBC0F", "#FFD84D", "#FF8A3D", "#5A2A45", "#1B1426", "#000000",
        )
        val prow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (hx in presets) {
            val v = View(this)
            v.setBackgroundColor(Color.parseColor(hx))
            v.setOnClickListener { setColor(Color.parseColor(hx), false) }
            prow.addView(v, LinearLayout.LayoutParams(0, dp(28), 1f).apply { setMargins(dp(1), dp(8), dp(1), 0) })
        }
        box.addView(prow)

        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("OK") { _, _ -> onPick(cur) }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun smallLabel(t: String) = TextView(this).apply { text = t; setTextColor(dim); textSize = 12f }

    // ---------- logika ----------

    private val previewWidthDp: Int
        get() {
            val m = resources.displayMetrics
            return ((m.widthPixels / m.density) - 32f - 20f).toInt().coerceIn(200, 420)
        }

    private fun previewSizeDp(): Pair<Int, Int> {
        val w = previewWidthDp
        val k = kind ?: return w to PREVIEW_H
        val (pw, ph) = Preview.sizeDp(this, k, editId, w)
        // mały kafelek pokazujemy większy, ale z tymi samymi proporcjami
        return if (pw < 160) (160 to ph * 160 / pw.coerceAtLeast(1)) else pw to ph
    }

    // ---------- podgląd na żywo: ten sam widok, który dostaje ekran główny ----------

    private var liveHost: FrameLayout? = null
    private var liveInfo: TextView? = null
    /** wysokość podglądu w rzędach ekranu głównego; 0 = jak na ekranie */
    private var liveRows = 0
    private val liveRender = Runnable { renderLive() }

    private fun livePreviewPart(root: LinearLayout) {
        val frame = FrameLayout(this)
        frame.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#2F4B7C"), Color.parseColor("#A0587A"))).apply {
            cornerRadius = dp(12).toFloat()
        }
        val host = FrameLayout(this).apply { clipChildren = true }
        liveHost = host
        frame.addView(host, FrameLayout.LayoutParams(dp(previewWidthDp), dp(PREVIEW_H)).apply {
            setMargins(dp(8), dp(8), dp(8), dp(8))
            gravity = Gravity.CENTER_HORIZONTAL
        })
        root.addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val info = TextView(this).apply { setTextColor(dim); textSize = 12f }
        liveInfo = info
        bar.addView(info, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sizes = listOf(0 to "Jak na ekranie", 2 to "2 rzędy", 3 to "3 rzędy", 4 to "4 rzędy", 5 to "5 rzędów")
        bar.addView(TextView(this).apply {
            setTextColor(pink); textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(10), dp(4), dp(10))
            text = "Rozmiar ▾"
            setOnClickListener {
                AlertDialog.Builder(this@SettingsActivity).setTitle("Wysokość w podglądzie")
                    .setItems(sizes.map { it.second }.toTypedArray()) { _, i -> liveRows = sizes[i].first; renderLive() }.show()
            }
        })
        root.addView(bar)
        host.post { renderLive() }
    }

    /** Rozmiar podglądu w dp (szerokość, wysokość) i opis. */
    private fun liveSize(k: WidgetKind): Triple<Int, Int, String> {
        val (w0, h0) = if (editId > 0) Updater.sizeFor(this, AppWidgetManager.getInstance(this), editId, k) else k.defW to k.defH
        val w = if (w0 > 0) w0 else k.defW
        if (liveRows <= 0) return Triple(w, if (h0 > 0) h0 else k.defH, "Tak jak na ekranie głównym")
        // wysokość rzędu w przybliżeniu jak u typowego launchera (4 kolumny)
        val row = (w / 4f * 1.05f).toInt()
        return Triple(w, row * liveRows, "Przybliżony podgląd: $liveRows rzędy wysokości")
    }

    private fun renderLive() {
        val host = liveHost ?: return
        val k = kind ?: return
        val (w, h, label) = liveSize(k)
        val snap = DataSource.snapshot(this)
        val rv = try {
            Updater.previewing = true
            Updater.views(this, editId, k, cfg, snap, w, h)
        } catch (_: Throwable) {
            null
        } finally {
            Updater.previewing = false
        }
        val v: View? = try { rv?.apply(this, host) } catch (_: Throwable) { null }
        host.removeAllViews()
        val maxW = previewWidthDp
        val maxH = resources.displayMetrics.heightPixels / resources.displayMetrics.density * 0.42f
        val sc = min(1f, min(maxW.toFloat() / w.coerceAtLeast(1), maxH / h.coerceAtLeast(1)))
        if (v == null) {
            // awaryjnie: dawny podgląd z obrazka
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
            val out = Preview.render(this, cfg, k, editId, dp(w), dp(h), resources.displayMetrics.density)
            iv.setImageBitmap(out.compose(0))
            host.addView(iv, FrameLayout.LayoutParams(dp((w * sc).toInt()), dp((h * sc).toInt())))
        } else {
            // podgląd nie reaguje na dotyk (żeby nie otwierał budzików itp.)
            val inner = object : FrameLayout(this) {
                override fun onInterceptTouchEvent(ev: android.view.MotionEvent?) = true
                override fun onTouchEvent(ev: android.view.MotionEvent?): Boolean {
                    if (ev?.action == android.view.MotionEvent.ACTION_UP) Toast.makeText(this@SettingsActivity, "To podgląd widgetu. Zmiany robisz poniżej.", Toast.LENGTH_SHORT).show()
                    return true
                }
            }
            inner.addView(v, FrameLayout.LayoutParams(dp(w), dp(h)))
            inner.pivotX = 0f; inner.pivotY = 0f
            inner.scaleX = sc; inner.scaleY = sc
            host.addView(inner, FrameLayout.LayoutParams(dp(w), dp(h)))
        }
        host.layoutParams = (host.layoutParams as FrameLayout.LayoutParams).apply {
            width = (dp(w) * sc).toInt()
            height = (dp(h) * sc).toInt()
        }
        liveInfo?.text = "$label · ${w}×${h} dp"
    }

    private fun refreshPreview() {
        if (liveHost != null) {
            handler.removeCallbacks(liveRender)
            handler.postDelayed(liveRender, 90)
        }
        val iv = preview ?: return
        val d = resources.displayMetrics.density
        val (pw, ph) = previewSizeDp()
        val out = Preview.render(this, cfg, kind, editId, (pw * d).toInt(), (ph * d).toInt(), d)
        lastDrawn = out
        iv.setImageBitmap(out.compose(frameIdx))
        iv.contentDescription = "podgląd"
    }

    private fun check(ok: Boolean) = if (ok) "✓ " else ""

    /** Ekran główny aplikacji: lista dodanych widgetów i jak dodać kolejne. */
    private fun homeSection(root: LinearLayout) {
        val list = Updater.all(this)
        if (list.isEmpty()) root.addView(note("Nie dodano jeszcze żadnego widgetu."))
        for ((id, k) in list) {
            root.addView(button("Edytuj: ${k.title} (#$id) — ${Themes.byId(Config.load(this, id).themeId).name}") {
                startActivity(Actions.settingsIntent(this, id))
            })
        }
        root.addView(note(
            "Dodawanie: przytrzymaj puste miejsce na ekranie głównym → Widżety → Pixel Widget. Do wyboru: Zegar, Panel z Mochi " +
                "(duży, na cały ekran), Mochi (2×2) i Pogoda. Panel najlepiej wygląda na osobnym ekranie w rozmiarze 4×5 lub 4×6."
        ))
        root.addView(note(
            "Ekran po lewej z wiadomościami i reklamami (Xiaomi) wyłączysz tak: przytrzymaj puste miejsce na ekranie głównym → " +
                "Ustawienia (albo „Ustawienia ekranu głównego”) → wyłącz „Ekran po lewej” / „Kanał Google” / „App Vault”. " +
                "Potem przesuń pierwszą stronę w prawo, dodaj nową stronę z lewej i połóż na niej Panel z Mochi."
        ))

    }

    /** Ustawienia, które ma tylko dany rodzaj widgetu. */
    private fun kindSections(root: LinearLayout) {
        when (kind) {
            WidgetKind.CLOCK, WidgetKind.CLOCK_MOCHI, null -> {
                root.addView(actionRow("Dotknięcie zegara", cfg.tapClock) { cfg.tapClock = it })
                root.addView(actionRow("Dotknięcie temperatury (prawa górna część)", cfg.tapWeather) { cfg.tapWeather = it })
                root.addView(actionRow("Dotknięcie reszty strony z pogodą", cfg.tapOther) { cfg.tapOther = it })
                root.addView(note("Wygodnie dla kciuka: ustaw na obu stronach „Aplikacja zegara”, wtedy budziki otworzysz z dowolnego miejsca widgetu."))
            }
            WidgetKind.MOCHI -> {
                root.addView(header("Mochi"))
                mochiStyleRow(root)
                root.addView(actionRow("Dotknięcie Mochi", cfg.tapOther) { cfg.tapOther = it })
                root.addView(note("Miska w prawym dolnym rogu = karmienie. Mochi reaguje na porę dnia, pogodę, baterię, muzykę, wydarzenia i święta."))
                root.addView(button("Nakarm Mochi") { MochiState.feed(this); changed() })
            }
            WidgetKind.WEATHER -> {
                root.addView(header("Dotyk"))
                root.addView(actionRow("Dotknięcie widgetu", cfg.tapWeather) { cfg.tapWeather = it })
            }
            else -> blockSections(root)
        }
    }

    /** Ustawienia widgetów z klocków: układ, styl kart, kafelki, Mochi, kalendarze, zadania. */
    private fun blockSections(root: LinearLayout) {
        val k = kind ?: return
        val blocks = Layouts.load(this, editId, k)
        val types = blocks.map { it.type }.toSet()
        val ed = Editors(this, editId) { changed(); build() }
        root.addView(header("Układ"))
        root.addView(button("Edytuj układ (przeciągaj klocki)") {
            startActivity(Intent(this, LayoutEditorActivity::class.java).putExtra(LayoutEditorActivity.EXTRA_ID, editId))
        })
        root.addView(button("Wczytaj gotowy układ…") { ed.pickPreset(k) })
        root.addView(note("Klocki: " + blocks.joinToString(", ") { it.type.title }))
        root.addView(header("Wygląd kart"))
        ed.cardStyle(root, cfg)
        root.addView(header("Dotyk"))
        if (BlockType.CLOCK in types) root.addView(actionRow("Dotknięcie zegara", cfg.tapClock) { cfg.tapClock = it })
        root.addView(actionRow("Dotknięcie pogody", cfg.tapWeather) { cfg.tapWeather = it })
        if (BlockType.TILES in types) ed.tilesSection(root)
        if (BlockType.MOCHI in types) { mochiStyleRow(root); ed.mochiSection(root) }
        if (BlockType.AGENDA in types || BlockType.WEEK in types) ed.calendarSection(root)
        if (BlockType.TASKS in types || BlockType.NOTES in types) ed.tasksSection(root)
        if (BlockType.BATTERY in types) ed.bluetoothSection(root)
    }

    /** Zegar z Mochi: gdzie Mochi, ile miejsca, jaki dymek, co robi dotknięcie. */
    /** Układ zegara: gotowe układy jednym dotknięciem i położenie każdej części osobno. */
    private fun layoutPart(root: LinearLayout, mochi: Boolean) {
        fun pick(t: String, opts: List<Pair<String, String>>, cur: String, set: (String) -> Unit) =
            button("$t: " + (opts.firstOrNull { it.first == cur }?.second ?: cur)) {
                AlertDialog.Builder(this).setTitle(t).setItems(opts.map { it.second }.toTypedArray()) { _, i -> set(opts[i].first); changed(); build() }.show()
            }
        if (mochi) {
            root.addView(note("Gotowe układy — dotknij, a podgląd u góry od razu się zmieni:"))
            for (p in ClockMochi.PRESETS) {
                root.addView(button(p.name) { p.apply(cfg); changed(); build() })
            }
            root.addView(header("Albo ustaw każdą część osobno"))
            root.addView(pick("Mochi i dymek", ClockMochi.POSITIONS, cfg.mochiPos) { cfg.mochiPos = it })
            root.addView(seekRow("Miejsce na Mochi i dymek", 18, 55, cfg.mochiSize, { "${it}% widgetu" }) { cfg.mochiSize = it })
        }
        // zwykły zegar ma strefy dotyku na lewej i prawej połowie, więc tylko „obok”
        val wxPos = listOf("right" to "Z prawej strony zegara", "left" to "Z lewej strony zegara") +
            (if (mochi) listOf("below" to "Pod zegarem", "above" to "Nad zegarem") else emptyList())
        if (!mochi) cfg.stack = ""
        val curWx = if (cfg.stack.isNotEmpty()) cfg.stack else if (cfg.clockRight) "left" else "right"
        root.addView(pick("Pogoda", wxPos, curWx) { v ->
            when (v) {
                "right" -> { cfg.stack = ""; cfg.clockRight = false }
                "left" -> { cfg.stack = ""; cfg.clockRight = true }
                else -> cfg.stack = v
            }
        })
        root.addView(pick("Zegar w pionie", ClockMochi.ALIGNS, cfg.clockAlign) { cfg.clockAlign = it })
        root.addView(seekRow("Rozmiar zegara", 60, 130, cfg.clockScale, { "${it}%" }) { cfg.clockScale = it })
        root.addView(note("Pogoda pod albo nad zegarem działa na wysokim widgecie (od ok. 4×3); na płaskim zostaje obok zegara, żeby godzina nie była malutka. " +
            "Więcej elementów (bateria, budzik, wydarzenie, wschód słońca) włączysz w „Co pokazywać”. Wysokość podglądu zmienisz przyciskiem „Rozmiar ▾” pod nim."))
    }

    private fun clockMochiPart(root: LinearLayout) {
        fun pick(t: String, opts: List<Pair<String, String>>, cur: String, set: (String) -> Unit) =
            button("$t: " + (opts.firstOrNull { it.first == cur }?.second ?: cur)) {
                AlertDialog.Builder(this).setTitle(t).setItems(opts.map { it.second }.toTypedArray()) { _, i -> set(opts[i].first); changed(); build() }.show()
            }
        root.addView(pick("Dymek", ClockMochi.BUBBLES, cfg.bubbleStyle) { cfg.bubbleStyle = it })
        root.addView(seekRow("Wielkość tekstu w dymku", 70, 160, cfg.uiScale, { "${it}%" }) { cfg.uiScale = it })
        root.addView(actionRow("Dotknięcie Mochi", cfg.tapMochi) { cfg.tapMochi = it })
        root.addView(pick("Dotknięcie dymka", listOf("open" to "pełna treść, źródło i historia", "next" to "następny temat", "link" to "od razu oryginalny artykuł / wiadomość"), cfg.tapBubble) { cfg.tapBubble = it })
        root.addView(switchRow("Mochi spaceruje po widgecie", MochiWalk.enabled(this)) { MochiWalk.setEnabled(this, it) })
        root.addView(switchRow("Mochi reaguje na ruch telefonu (przechyl, potrząśnij, odwróć)", MochiPhysics.enabled(this)) { MochiPhysics.setEnabled(this, it) })
        root.addView(note("Dotknij dymka, żeby przeczytać całość ze źródłem (znaczek › w rogu dymka). Na wyższym widgecie (np. 4×3) w dymku mieści się więcej tekstu."))
    }

    private fun mochiStyleRow(root: LinearLayout) {
        val opts = listOf("theme" to "Wygląd Mochi: wg motywu", "sweet" to "Wygląd Mochi: słodki", "goth" to "Wygląd Mochi: gotycki (skrzydełka, kieł)")
        val sp = Spinner(this)
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, opts.map { it.second }).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val cur = opts.indexOfFirst { it.first == cfg.mochiStyle }.coerceAtLeast(0)
        sp.setSelection(cur)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (opts[pos].first != cfg.mochiStyle) { cfg.mochiStyle = opts[pos].first; changed() }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        root.addView(sp)
    }

    /** Wiersz wyboru akcji dotknięcia (lista + dowolna aplikacja). */
    private fun actionRow(t: String, value: String, onPick: (String) -> Unit): View =
        button("$t: ${Actions.label(this, value)}") {
            val labels = Actions.CHOICES.map { it.second } + "Inna aplikacja…"
            AlertDialog.Builder(this).setTitle(t).setItems(labels.toTypedArray()) { _, i ->
                if (i < Actions.CHOICES.size) { onPick(Actions.CHOICES[i].first); changed(); build() }
                else pickApp(t) { pkg -> onPick("app:$pkg"); changed(); build() }
            }.show()
        }

    /** Lista zainstalowanych aplikacji do wyboru. */
    private fun pickApp(title: String, onPick: (String) -> Unit) {
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        AlertDialog.Builder(this).setTitle(title).setItems(apps.map { it.second }.toTypedArray()) { _, i -> onPick(apps[i].first) }.show()
    }

    private fun pickShortcut(i: Int) {
        val fixed = listOf("torch", "default:camera", "default:dialer", "default:sms", "default:maps", "default:calc", "default:settings", "")
        val labels = fixed.map { Shortcuts.label(this, it) } + "Inna aplikacja…"
        AlertDialog.Builder(this).setTitle("Skrót ${i + 1}").setItems(labels.toTypedArray()) { _, which ->
            fun set(spec: String) {
                val l = Shortcuts.list(cfg).toMutableList()
                l[i] = spec
                cfg.shortcuts = l.joinToString("|")
                changed()
                build()
            }
            if (which < fixed.size) set(fixed[which]) else pickApp("Skrót ${i + 1}") { set("app:$it") }
        }.show()
    }

    /** Wykrywa lokalizację (pyta o zgodę, jeśli trzeba), potem odświeża pogodę. */
    private fun detectLocation(userAsked: Boolean, label: TextView?) {
        if (!Locator.allowed(this)) {
            if (userAsked) requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
            return
        }
        val c = cfg
        Thread {
            val changedLoc = Locator.update(applicationContext, c, userAsked)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                label?.text = "Teraz: ${c.city}"
                if (changedLoc) {
                    c.save(this, editId)
                    fetchWeather(userAsked)
                } else if (userAsked) {
                    Toast.makeText(this, "Lokalizacja: ${c.city}", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun changed() {
        cfg.save(this, editId)
        refreshPreview()
        handler.removeCallbacks(widgetUpdate)
        handler.postDelayed(widgetUpdate, 350)
    }

    private fun fetchWeather(toast: Boolean) {
        val snapshotCfg = cfg
        Thread {
            val w = WeatherRepo.fetch(applicationContext, snapshotCfg)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                refreshPreview()
                Updater.updateAll(this)
                if (toast) Toast.makeText(this, if (w != null) "Pogoda odświeżona" else "Nie udało się pobrać pogody (sprawdź internet)", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun searchCity(q: String, label: TextView) {
        if (q.length < 2) { Toast.makeText(this, "Wpisz co najmniej 2 litery", Toast.LENGTH_SHORT).show(); return }
        Thread {
            try {
                val res = WeatherRepo.search(q)
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (res.isEmpty()) {
                        Toast.makeText(this, "Nie znaleziono miejscowości", Toast.LENGTH_SHORT).show()
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("Wybierz miejscowość")
                            .setItems(res.map { it.label }.toTypedArray()) { _, i ->
                                val pl = res[i]
                                cfg.city = pl.name; cfg.lat = pl.lat; cfg.lon = pl.lon; cfg.autoLocation = false
                                label.text = "Teraz: ${cfg.city}"
                                changed()
                                fetchWeather(true)
                            }
                            .show()
                    }
                }
            } catch (_: Throwable) {
                runOnUiThread { Toast.makeText(this, "Błąd wyszukiwania (sprawdź internet)", Toast.LENGTH_SHORT).show() }
            }
        }.start()
    }

    private fun pickFont() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(i, REQ_FONT)
        } catch (_: Throwable) {
            Toast.makeText(this, "Nie można otworzyć wyboru plików", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == TaskRepo.REQ_AUTH) {
            val ok = resultCode == RESULT_OK && TaskRepo.onAuthResult(this, data)
            Toast.makeText(this, if (ok) "Połączono z Google" else "Nie udało się połączyć: ${TaskRepo.lastError(this)}", Toast.LENGTH_LONG).show()
            handler.post { build() }
            return
        }
        if (requestCode == REQ_EXPORT || requestCode == REQ_IMPORT) { onSyncResult(requestCode, resultCode, data); return }
        if (requestCode != REQ_FONT) { return }
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) { handler.post { build() }; return }
        try {
            var name = "czcionka"
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) name = c.getString(idx)
            }
            val out = File(filesDir, "font_${System.currentTimeMillis()}.ttf")
            contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
            Typeface.createFromFile(out) // sprawdza, czy plik jest poprawną czcionką
            if (cfg.customFontPath.isNotEmpty() && cfg.customFontPath != out.absolutePath) File(cfg.customFontPath).delete()
            cfg.fontId = "custom"
            cfg.customFontPath = out.absolutePath
            cfg.customFontName = name
            changed()
            Toast.makeText(this, "Wczytano czcionkę: $name", Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(this, "To nie wygląda na poprawny plik czcionki (.ttf / .otf)", Toast.LENGTH_LONG).show()
        }
        handler.post { build() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        DataSource.resetEventCache()
        val ok = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (requestCode == REQ_NOTIF && ok && cfg.keepAlive) Updater.startService(this)
        if (requestCode == REQ_LOC && ok) { cfg.autoLocation = true; detectLocation(true, null) }
        if (requestCode == REQ_BGLOC && ok) { Locator.startPassive(this); build() }
        if (requestCode == REQ_BT && ok) BtBattery.register(applicationContext)
        if (requestCode == REQ_STEPS && ok && cfg.keepAlive) { stopService(Intent(this, KeepAliveService::class.java)); Updater.startService(this) }
        changed()
        handler.post { build() }
    }

    private fun openAppInfo() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun openBattery() {
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                Toast.makeText(this, "Optymalizacja baterii jest już wyłączona. Na Xiaomi sprawdź jeszcze tryb „Bez ograniczeń”.", Toast.LENGTH_LONG).show()
                openBatterySaverXiaomi()
            } else {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        } catch (_: Throwable) {
            openAppInfo()
        }
    }

    private fun openBatterySaverXiaomi() {
        val tries = listOf(
            Intent().setComponent(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"))
                .putExtra("package_name", packageName).putExtra("package_label", getString(R.string.app_name)),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
        )
        for (i in tries) {
            try { startActivity(i); return } catch (_: Throwable) {}
        }
    }

    private fun openAutostart() {
        val tries = listOf(
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent().setComponent(ComponentName("com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity")),
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
        )
        for (i in tries) {
            try { startActivity(i); return } catch (_: Throwable) {}
        }
    }

    // ---------- narzędzia ----------

    private var toolIcons: Pair<String, Map<String, android.graphics.Bitmap>>? = null

    private fun toolIcon(t: Tools.Tool, size: Int): android.graphics.Bitmap {
        val th = Themes.byId(cfg.themeId)
        val cache = toolIcons?.takeIf { it.first == th.id + size }?.second
            ?: Tools.ALL.associate { it.id to Tools.icon(this, it.id, th, size, false) }.also { toolIcons = (th.id + size) to it }
        return cache[t.id] ?: Tools.icon(this, t.id, th, size, false)
    }

    /** Siatka narzędzi na ekranie głównym: dotknięcie otwiera, przytrzymanie — ustawienia i skróty. */
    private fun toolsGrid(top: LinearLayout) {
        top.addView(ui.header("Narzędzia"))
        val cols = 4
        val size = dp(50)
        var row: LinearLayout? = null
        val tools = Tools.ALL.filter { it.hub }
        for ((i, t) in tools.withIndex()) {
            if (i % cols == 0) { row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }; top.addView(row, ui.lp(if (i == 0) 4 else 2)) }
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(2), dp(8), dp(2), dp(6))
                background = ui.touchBg(Color.TRANSPARENT, 14)
                contentDescription = t.name + if (t.ready) "" else ", wkrótce"
                setOnClickListener { ui.tick(it); openTool(t) }
                setOnLongClickListener { ui.tick(it); toolMenu(t); true }
            }
            val iv = ImageView(this).apply { setImageBitmap(toolIcon(t, size)); if (!t.ready) alpha = 0.45f }
            cell.addView(iv, LinearLayout.LayoutParams(size, size))
            cell.addView(TextView(this).apply {
                text = t.name; textSize = 12f; setTextColor(if (t.ready) Ui.FG else Ui.DIM); gravity = Gravity.CENTER; maxLines = 2
                setPadding(0, dp(4), 0, 0)
            })
            if (!t.ready) cell.addView(TextView(this).apply { text = "wkrótce"; textSize = 10f; setTextColor(Ui.ACCENT); gravity = Gravity.CENTER })
            else if (t.beta) cell.addView(TextView(this).apply { text = "eksperymentalne"; textSize = 9.5f; setTextColor(Ui.ACCENT); gravity = Gravity.CENTER; maxLines = 1 })
            row!!.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val rem = tools.size % cols
        if (rem != 0) repeat(cols - rem) { row!!.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
        top.addView(ui.hint("Przytrzymaj ikonę: ustawienia narzędzia, ikona na ekranie głównym.", Ui.DIM, 12f), ui.lp(2))
    }

    private fun goPage(p: String) { page = p; query = ""; build(); scroll.post { scroll.scrollTo(0, 0) } }

    private fun openTool(t: Tools.Tool) {
        if (!t.ready) { goPage("tool:${t.id}"); return }
        val i = Tools.intent(this, t.id)
        // narzędzia, które są podstroną ustawień, otwieramy tutaj (bez nowego okna)
        if (i.component?.className == SettingsActivity::class.java.name) { goPage(i.getStringExtra("open") ?: return); return }
        try { startActivity(i.apply { flags = 0 }) } catch (_: Throwable) { Toaster.show(this, "Nie udało się otworzyć") }
    }

    private fun toolMenu(t: Tools.Tool) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        fun opt(label: String, f: () -> Unit) { opts.add(Pair(label, f)) }
        if (t.ready) opt("Otwórz") { openTool(t) } else opt("Co to będzie?") { goPage("tool:${t.id}") }
        val si = Tools.settingsIntent(this, t.id)
        if (t.ready && si != null && Tools.intent(this, t.id).component?.className != SettingsActivity::class.java.name)
            opt("Ustawienia") {
                if (si.component?.className == SettingsActivity::class.java.name) goPage(si.getStringExtra("open") ?: return@opt)
                else try { startActivity(si) } catch (_: Throwable) {}
            }
        opt("Ikona z podpisem na ekranie głównym (polecane)") { addToolWidget(t, true) }
        opt("Ikona bez podpisu") { addToolWidget(t, false) }
        opt("Skrót systemowy na ekranie głównym") { addToolShortcut(t) }
        if (t.ready) {
            val fav = t.id in Tools.favorites(this)
            opt(if (fav) "Usuń z menu ikony aplikacji" else "Dodaj do menu ikony aplikacji (przytrzymanie ikony)") {
                val on = Tools.toggleFavorite(this, t.id)
                Toaster.show(this, if (on) "Przytrzymaj ikonę aplikacji — „${t.name}” jest w menu" else "Usunięto z menu ikony")
            }
        }
        AlertDialog.Builder(this).setTitle(t.name)
            .setItems(opts.map { it.first }.toTypedArray()) { _, w -> opts[w].second() }
            .show()
    }

    private fun addToolWidget(t: Tools.Tool, label: Boolean = true) {
        if (Tools.pinWidget(this, t.id, label)) {
            Toaster.show(this, "Potwierdź dodanie — ikona pojawi się na ekranie głównym")
        } else {
            AlertDialog.Builder(this).setTitle("Dodaj ręcznie")
                .setMessage("Ten ekran główny nie pozwala dodać widgetu z aplikacji. Przytrzymaj puste miejsce na ekranie → Widgety → Pixel Widget → „Kafelek”, a potem w jego ustawieniach wybierz akcję „Narzędzie: ${t.name}”.")
                .setPositiveButton("OK", null).show()
        }
    }

    private fun addToolShortcut(t: Tools.Tool) {
        val ok = Tools.pinShortcut(this, t.id)
        val xiaomi = Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.equals("Redmi", true) || Build.BRAND.equals("POCO", true)
        if (ok && !xiaomi) { Toaster.show(this, "Potwierdź dodanie skrótu"); return }
        AlertDialog.Builder(this).setTitle(if (ok) "Skrót wysłany" else "Skrót niedostępny")
            .setMessage(
                (if (ok) "Jeśli skrót nie pojawił się na ekranie głównym, " else "") +
                    "na Xiaomi włącz: Uprawnienia aplikacji → Inne uprawnienia → „Skróty na ekranie głównym”. " +
                    "Prostsza i ładniejsza opcja to „Ikona na ekranie głównym” — działa wszędzie i wygląda jak ikona motywu."
            )
            .setPositiveButton("Otwórz uprawnienia") { _, _ ->
                for (i in AppGuard.miuiPermissionIntents(this)) { try { startActivity(i); break } catch (_: Throwable) {} }
            }
            .setNeutralButton("Ikona-widget") { _, _ -> addToolWidget(t) }
            .setNegativeButton("Zamknij", null).show()
    }

    /** Strona narzędzia w przygotowaniu: co będzie umiało. */
    private fun buildToolPage(top: LinearLayout, t: Tools.Tool) {
        pageBar(top, t.name) { page = null; build(); scroll.post { scroll.scrollTo(0, 0) } }
        val head = ui.hbox()
        head.addView(ImageView(this).apply { setImageBitmap(toolIcon(t, dp(56))) }, LinearLayout.LayoutParams(dp(56), dp(56)))
        head.addView(ui.title(t.name).apply { setPadding(dp(14), 0, 0, 0) }, ui.weight())
        top.addView(head, ui.lp(8))
        top.addView(ui.text(t.desc, 16f, Ui.FG), ui.lp(12))
        val plan = when (t.id) {
            "screenrec" -> "Etap 2. Dźwięk: tylko telefon, telefon + mikrofon, tylko mikrofon albo bez dźwięku. Jakość, liczba klatek, odliczanie, pływający pasek z pauzą i stopem (sam się nie nagrywa)."
            "callrec" -> "Etap 3. Rozmowy telefoniczne i z komunikatorów, obie strony. Automatycznie, „pytaj przy rozmowie” albo reguły dla kontaktów. Pauza, znaczniki, nagrywanie w tle, dwie ścieżki (Ty / rozmówca), autotest telefonu. Domyślnie M4A."
            "recorder" -> "Etap 4. Notatki głosowe z pauzą i znacznikami, transkrypcja po polsku na telefonie (bez internetu), wyszukiwanie po treści — także w nagranych rozmowach."
            "net" -> "Etap 4. Adres IP i Wi‑Fi, ping, skan portów, sprawdzenie DNS, Wake‑on‑LAN dla komputerów w pracy."
            else -> ""
        }
        if (plan.isNotEmpty()) {
            val c = ui.card(14)
            c.addView(ui.text("W przygotowaniu", 15f, Ui.ACCENT, true))
            c.addView(ui.text(plan, 14f, Ui.DIM), ui.lp(6))
            top.addView(c, ui.lp(4))
        }
        top.addView(ui.hint("Ikonę narzędzia możesz już dodać na ekran główny — zacznie działać, gdy narzędzie będzie gotowe."), ui.lp(12))
        top.addView(ui.button("Ikona na ekranie głównym") { addToolWidget(t) }, ui.lp(8))
    }

    // ---------- kopia i synchronizacja ----------

    private fun importDialog(j: org.json.JSONObject) {
        val s = SyncStore.summary(j) ?: run { Toaster.show(this, "To nie jest plik ustawień Pixel Widget"); return }
        val gs = SyncStore.GROUPS.filter { it.first in s.groups }
        if (gs.isEmpty()) { Toaster.show(this, "Plik nie zawiera ustawień"); return }
        val checked = BooleanArray(gs.size) { gs[it].first != "guard" }
        AlertDialog.Builder(this).setTitle("Wczytać z „${s.device}”?")
            .setMultiChoiceItems(gs.map { it.second }.toTypedArray(), checked) { _, w, on -> checked[w] = on }
            .setPositiveButton("Wczytaj") { _, _ ->
                val sel = gs.filterIndexed { i, _ -> checked[i] }.map { it.first }.toSet()
                val n = SyncStore.import(this, j, sel)
                cfg = Config.load(this, editId)
                Toaster.show(this, "Wczytano ustawień: $n z „${s.device}”")
                page = null; build()
            }
            .setNegativeButton("Anuluj", null).show()
    }

    private fun syncPart(root: LinearLayout) {
        root.addView(ui.explain(
            "Zapisz wszystkie ustawienia do jednego pliku: motywy, wygląd widgetów, przystanki, trasy, ustawienia narzędzi. " +
                "Na nowym telefonie zainstaluj aplikację i wczytaj ten plik — wybierzesz, które grupy przenieść. " +
                "Stan urządzenia (pamięć podręczna, liczniki) nie trafia do pliku."
        ))
        root.addView(ui.header("Co zapisywać"))
        val chips = SyncStore.GROUPS.map { (g, label) -> ui.chip(label, SyncStore.groupOn(this, g)) { SyncStore.setGroup(this, g, !SyncStore.groupOn(this, g)); build() } }
        for (ch in chips) root.addView(ch, ui.lp(4, ViewGroup.LayoutParams.WRAP_CONTENT))
        val r = ui.hbox()
        r.addView(ui.button("⬆ Eksportuj", true) {
            try {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, SyncStore.fileName(this)), REQ_EXPORT)
            } catch (_: Throwable) {}
        }, ui.weight())
        r.addView(ui.button("⬇ Wczytaj plik") {
            try {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT)
            } catch (_: Throwable) {}
        }, ui.weight(1f, 8))
        root.addView(r, ui.lp(12))
    }

    private fun onSyncResult(req: Int, res: Int, data: Intent?) {
        val uri = data?.data
        if (res != RESULT_OK || uri == null) return
        when (req) {
            REQ_EXPORT -> Toaster.show(this, if (SyncStore.writeUri(this, uri)) "Wyeksportowano ustawienia" else "Nie udało się zapisać pliku")
            REQ_IMPORT -> {
                val j = SyncStore.readUri(this, uri)
                if (j == null) Toaster.show(this, "Nie mogę odczytać pliku") else importDialog(j)
            }
        }
    }

    // ---------- ikona aplikacji i tapeta ----------

    private var wallTheme: String? = null
    private var wallOpts: AppStyle.WallOpts? = null

    private fun stylePart(root: LinearLayout) {
        root.addView(ui.header("Ikona aplikacji"))
        root.addView(ui.hint("Ikona Pixel Widget w kolorach wybranego motywu. Uwaga: po zmianie launcher może przenieść ikonę na koniec ekranu głównego."))
        val cur = AppStyle.currentIcon(this)
        val ids = listOf("") + Themes.all.map { it.id }
        val grid = ui.vbox()
        var row: LinearLayout? = null
        val sz = dp(48)
        for ((i, id) in ids.withIndex()) {
            if (i % 4 == 0) { row = ui.hbox(); grid.addView(row, ui.lp(6)) }
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(8), dp(4), dp(6))
                background = if (id == cur) ui.rounded(Ui.CARD2, 14, Ui.ACCENT) else ui.touchBg(Color.TRANSPARENT, 14)
                setOnClickListener {
                    if (id == cur) return@setOnClickListener
                    AlertDialog.Builder(this@SettingsActivity).setTitle("Zmienić ikonę aplikacji?")
                        .setMessage("Launcher na chwilę usunie starą ikonę i doda nową (czasem na końcu ekranu głównego). Widgety i ustawienia zostają.")
                        .setPositiveButton("Zmień") { _, _ -> AppStyle.setIcon(this@SettingsActivity, id); Toaster.show(this@SettingsActivity, "Ikona zmieniona"); handler.postDelayed({ build() }, 400) }
                        .setNegativeButton("Anuluj", null).show()
                }
            }
            cell.addView(ImageView(this).apply { AppStyle.iconPreview(this@SettingsActivity, id, sz)?.let { setImageBitmap(it) } }, LinearLayout.LayoutParams(sz, sz))
            cell.addView(TextView(this).apply {
                text = if (id.isEmpty()) "Domyślna" else Themes.byId(id).name.substringBefore(" (")
                textSize = 11f; setTextColor(if (id == cur) Ui.FG else Ui.DIM); gravity = Gravity.CENTER; maxLines = 2
            })
            row!!.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val rem = ids.size % 4
        if (rem != 0) repeat(4 - rem) { row!!.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
        root.addView(grid)

        root.addView(ui.header("Tapeta w stylu motywu"))
        val th = Themes.byId(wallTheme ?: cfg.themeId)
        var wo = wallOpts ?: AppStyle.wallOpts(this).also { wallOpts = it }
        val dm = resources.displayMetrics
        val pw = dp(150)
        val ph = (pw * dm.heightPixels.toFloat() / dm.widthPixels).toInt()
        val prev = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            background = ui.rounded(Ui.CARD, 12, Ui.LINE)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(12).toFloat()) }
            }
        }
        // podgląd na żywo: renderowanie w tle, ostatnia zmiana wygrywa
        var gen = 0
        fun redraw() {
            val my = ++gen
            val o = wo
            Thread {
                val bmp = try { AppStyle.wallpaper(th, dm.widthPixels / 3, dm.heightPixels / 3, o) } catch (_: Throwable) { null }
                runOnUiThread { if (my == gen && bmp != null) prev.setImageBitmap(bmp) }
            }.start()
        }
        fun change(f: (AppStyle.WallOpts) -> AppStyle.WallOpts) { wo = f(wo); wallOpts = wo; AppStyle.saveWallOpts(this, wo); redraw() }
        redraw()
        val pr = ui.hbox()
        pr.addView(prev, LinearLayout.LayoutParams(pw, ph))
        val side = ui.vbox().apply { setPadding(dp(12), 0, 0, 0) }
        side.addView(ui.text(th.name, 15f, Ui.FG, true))
        side.addView(ui.hint("Podgląd zmienia się na żywo. Domyślnie spokojnie: ciemniej, mało ozdób, tylko u góry — pod ikonami i dokiem pusto."), ui.lp(4))
        side.addView(ui.button("🎲 Losuj układ") { change { it.copy(seed = it.seed + 1) } }, ui.lp(8))
        side.addView(ui.button("↺ Domyślne") { wo = AppStyle.WallOpts(); wallOpts = wo; AppStyle.saveWallOpts(this, wo); build() }, ui.lp(6))
        pr.addView(side, ui.weight())
        root.addView(pr, ui.lp(6))
        val themes = Themes.all.map { t -> ui.chip(t.name.substringBefore(" ("), t.id == th.id, false) { wallTheme = t.id; build() } }
        val sc = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipBox = ui.hbox()
        for (ch in themes) chipBox.addView(ch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
        sc.addView(chipBox)
        root.addView(sc, ui.lp(8))
        root.addView(ui.hint("Gdzie ozdoby"), ui.lp(10))
        val zones = AppStyle.WallOpts.ZONES
        root.addView(ui.segmented(zones.map { it.second }, zones.indexOfFirst { it.first == wo.zone }.coerceAtLeast(0)) { i -> change { it.copy(zone = zones[i].first) } }, ui.lp(4))
        fun slider(label: String, value: Float, min: Float, max: Float, fmt: (Float) -> String, set: (AppStyle.WallOpts, Float) -> AppStyle.WallOpts) {
            val t = ui.hint("$label: ${fmt(value)}")
            root.addView(t, ui.lp(8))
            root.addView(SeekBar(this).apply {
                this.max = 100
                progress = (((value - min) / (max - min)) * 100).toInt().coerceIn(0, 100)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        val v = min + (max - min) * p / 100f
                        t.text = "$label: ${fmt(v)}"
                        change { set(it, v) }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }, ui.lp(2))
        }
        val pct = { v: Float -> "${(v * 100).toInt()}%" }
        slider("Przyciemnienie", wo.dim, 0f, 0.9f, pct) { o, v -> o.copy(dim = v) }
        slider("Nasycenie kolorów", wo.sat, 0f, 1.6f, pct) { o, v -> o.copy(sat = v) }
        slider("Ilość ozdób", wo.density, 0f, 1f, pct) { o, v -> o.copy(density = v) }
        slider("Wielkość ozdób", wo.size, 0.5f, 2f, { "×%.1f".format(it) }) { o, v -> o.copy(size = v) }
        slider("Widoczność ozdób", wo.opacity, 0.05f, 1f, pct) { o, v -> o.copy(opacity = v) }
        root.addView(Switch(this).apply {
            text = "Miękkie poświaty (motywy nowoczesne)"; isChecked = wo.glow; setTextColor(Ui.FG)
            setOnCheckedChangeListener { _, on -> change { it.copy(glow = on) } }
        }, ui.lp(8))
        val br = ui.hbox()
        fun setW(which: Int, label: String) {
            Toaster.show(this, "Ustawiam tapetę…")
            val o = wo
            Thread { val ok = AppStyle.setWallpaper(this, th, which, o); runOnUiThread { Toaster.show(this, if (ok) "Tapeta ustawiona: $label" else "Nie udało się ustawić tapety") } }.start()
        }
        br.addView(ui.button("Ekran główny") { setW(android.app.WallpaperManager.FLAG_SYSTEM, "ekran główny") }.apply { textSize = 13f }, ui.weight())
        br.addView(ui.button("Blokada") { setW(android.app.WallpaperManager.FLAG_LOCK, "ekran blokady") }.apply { textSize = 13f }, ui.weight(1f, 6))
        br.addView(ui.button("Oba", true) { setW(android.app.WallpaperManager.FLAG_SYSTEM or android.app.WallpaperManager.FLAG_LOCK, "oba ekrany") }.apply { textSize = 13f }, ui.weight(1f, 6))
        root.addView(br, ui.lp(10))

        root.addView(ui.header("Skróty narzędzi"))
        root.addView(ui.hint("Ikony narzędzi (na ekranie i w menu ikony aplikacji) zawsze mają styl motywu z „Wygląd nowych widgetów”. Ikony-widgety przejmują motyw swojego kafelka."))
        root.addView(ui.button("Odśwież ikony skrótów") { Thread { Tools.publishDynamic(applicationContext) }.start(); Toaster.show(this, "Odświeżono") }, ui.lp(8))
        root.addView(ui.hint("Ikon wszystkich aplikacji w systemie nie zmienię: HyperOS nie pozwala zmienić launchera ani wgrać paczki ikon spoza sklepu Motywy Xiaomi."), ui.lp(8))
    }

    companion object {
        private const val PREVIEW_H = 130
        private const val REQ_FONT = 101
        private const val REQ_CAL = 102
        private const val REQ_NOTIF = 103
        private const val REQ_LOC = 104
        private const val REQ_STEPS = 105
        const val REQ_BT = 106
        private const val REQ_BGLOC = 110
        private const val REQ_EXPORT = 108
        private const val REQ_IMPORT = 109
        const val EXTRA_EDIT_ID = "com.pixelwidget.EDIT_ID"
        const val EXTRA_ASK = "com.pixelwidget.ASK"
    }
}
