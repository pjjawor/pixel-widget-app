package com.pixelwidget.ui.settings.parts

import android.Manifest
import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.core.Text
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.notif.NotifStore
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.data.tasks.SheetSync
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.system.AppGuard
import com.pixelwidget.system.AppStyle
import com.pixelwidget.system.AppUpdate
import com.pixelwidget.system.recording.CallEngine
import com.pixelwidget.system.recording.CallRecPrefs
import com.pixelwidget.system.recording.ScreenRecPrefs
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.tiles.Tools

/** Przegląd ustawień: wyszukiwarka, narzędzia, grupy z bieżącymi wartościami. */
class SettingsHub(host: SettingsHost, private val parts: SettingsParts) : SettingsPart(host) {
    fun has(id: String) = entries().any { it.id == id }
    fun clearSearch() { query = "" }

    /** Rysuje przegląd albo podstronę [page]. */
    fun build(top: LinearLayout, page: String?) { val e = entries().firstOrNull { it.id == page }; if (e == null) buildHub(top) else buildPage(top, e) }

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

    private fun appLabel(pkg: String): String? = try {
        a.packageManager.getApplicationLabel(a.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { null }

    private fun callRecValue(): String {
        val mode = CallRecPrefs.MODES.firstOrNull { it.first == CallRecPrefs.mode(a) }?.second ?: ""
        val n = CallRecPrefs.always(a).size
        return when {
            !CallEngine.paired(a) -> "nieskonfigurowane"
            else -> mode + (if (n > 0) " · osoby: $n" else "")
        }
    }

    // Kolejność grup: najczęściej zmieniane u góry, system i kopia na dole (wytyczne Androida).
    private fun entries(): List<Entry> = listOf(
        Entry("widgets", "Widgety", "📱", "Widgety na ekranie", "edytuj dodaj ekran główny panel zegar twoje widgety",
            { val n = Widgets.all(a).size; if (n == 0) "brak na ekranie głównym" else "$n na ekranie głównym" }) { parts.widget.homeSection(it) },
        Entry("clock", "Widgety", "⏰", "Dotknięcie zegara", "budzik alarm aplikacja zegara",
            { "otwiera: " + if (cfg.clockApp.isEmpty()) "zegar systemowy" else appLabel(cfg.clockApp) ?: cfg.clockApp }) { parts.system.clockAppPart(it) },
        Entry("refresh", "Widgety", "⟳", "Odśwież wszystkie widgety", "przeładuj napraw błąd nie działa",
            { "gdy któryś widget się nie aktualizuje" }, open = {
                val n = Updater.reloadAll(a)
                val errs = Widgets.all(a).count { (id, _) -> a.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).contains("render_err_$id") }
                toast(if (n == 0) "Nie ma jeszcze widgetów na ekranie głównym" else "Odświeżono widgety: $n" + if (errs > 0) " (błędy: $errs — raport w „Strażnik aplikacji”)" else "")
            }),

        Entry("look", "Wygląd", "🎨", "Wygląd nowych widgetów", "motyw kolory czcionka font styl",
            { Themes.byId(cfg.themeId).name }) {
            it.addView(ui.explain("Tak będą wyglądać nowo dodane widgety. Każdy widget ustawisz potem osobno (trybik w rogu widgetu albo „Widgety na ekranie”)."))
            parts.preview.previewPart(it); parts.appearance.all(it)
        },
        Entry("style", "Wygląd", "🖼", "Ikona aplikacji i tapeta", "ikona motyw tapeta wallpaper launcher skróty",
            { val c = AppStyle.currentIcon(a); (if (c.isEmpty()) "ikona domyślna" else "ikona: " + Themes.byId(c).name.substringBefore(" (")) }) { parts.style.stylePart(it) },

        Entry("location", "Dane w widgetach", "🌤", "Lokalizacja i pogoda", "miasto gps pogoda wschód zachód",
            { if (cfg.autoLocation) "automatycznie · ${cfg.city}" else cfg.city }) { parts.location.locationPart(it) },
        Entry("calendar", "Dane w widgetach", "📅", "Kalendarze", "google microsoft outlook wydarzenia plan dnia",
            { if (granted(Manifest.permission.READ_CALENDAR)) "dostęp włączony" else "brak dostępu" }) { parts.calendar.calendarSection(it) },
        Entry("transit", "Dane w widgetach", "🚏", "Komunikacja miejska ZTM", "odjazdy przystanki tramwaj autobus trasa połączenia rozkład poznań",
            { val g = MyStops.all(a).size; (if (g > 0) "przystanki: $g · " else "") + (if (Timetable.hasNetwork(a)) "wyszukiwarka gotowa" else if (Timetable.isDownloaded(a)) "rozkład pobrany" else "rozkład niepobrany") }) { parts.news.poznanSection(it) },
        Entry("news", "Dane w widgetach", "📰", "Wiadomości", "rss nagłówki źródło tematy ukryj poznań lokalne",
            { NewsRepository.newsSummary(a) + " · " + arrayOf("1 linia", "2 linie", "3 linie")[NewsRepository.wLines(a) - 1] }) { parts.news.newsSection(it) },
        Entry("bt", "Dane w widgetach", "🎧", "Baterie Bluetooth", "słuchawki zegarek bateria",
            { null }) { parts.bluetooth.bluetoothSection(it) },

        Entry("notif_s", "Narzędzia", "🔔", "Reguły powiadomień", "dźwięk whatsapp wycisz ukryj reklamy historia przypomnienie odpowiedź czytanie buzzkill",
            { val o = NotifStore.opts(a); val n = NotifStore.rules(a).count { it.on }; if (!o.on) "wyłączone" else "włączone · reguły: $n" }, open = parts.tools.toolSettings("notif")),
        Entry("callrec_s", "Narzędzia", "📞", "Nagrywanie rozmów", "rozmowy telefon whatsapp messenger osoby lista wifi restart transkrypcja",
            { "eksperymentalne · " + callRecValue() }, open = parts.tools.toolSettings("callrec")),
        Entry("screenrec_s", "Narzędzia", "🎬", "Nagrywanie ekranu", "dźwięk mikrofon jakość rozdzielczość skróty powiadomienie wideorozmowa",
            { "eksperymentalne · " + (ScreenRecPrefs.AUDIO.firstOrNull { it.first == ScreenRecPrefs.audio(a) }?.second ?: "") }, open = parts.tools.toolSettings("screenrec")),
        Entry("recorder_s", "Narzędzia", "🎙", "Dyktafon", "notatki głosowe transkrypcja tekst",
            { "eksperymentalne · notatki głosowe, zamiana na tekst" }, open = parts.tools.toolSettings("recorder")),
        Entry("tasks", "Narzędzia", "✅", "Zadania i notatki", "google tasks keep lista arkusz synchronizacja sheets",
            { if (SheetSync.enabled(a)) "synchronizacja z Arkuszem włączona" else "tylko na telefonie" }) { parts.tasks.tasksSection(it) },
        Entry("mochi", "Narzędzia", "🐱", "Mochi", "szafa karmienie maskotka mówi dymek wiadomości ciekawostki",
            { "szafa, karmienie, o czym mówi" }) { root ->
            parts.mochi.mochiSection(root)
            root.addView(ui.header("Mochi mówi")); parts.mochi.talkSection(root)
        },
        Entry("talk", "Narzędzia", "💬", "Mochi mówi", "dymek wiadomości ciekawostki internet",
            { null }, listed = false) { parts.mochi.talkSection(it) },

        Entry("background", "Telefon", "🔋", "Działanie w tle", "xiaomi autostart bateria usługa niezawodny powiadomienie",
            { if (cfg.keepAlive) "tryb niezawodny" else "standardowe" }) { parts.system.backgroundPart(it) },
        Entry("perms", "Telefon", "🔐", "Uprawnienia", "zgody lokalizacja kalendarz powiadomienia kroki",
            { val m = parts.system.missingPermissions(); if (m == 0) "wszystkie przyznane" else "brakuje: $m" }) { parts.system.permissionsPart(it) },
        Entry("guard", "Telefon", "🛡", "Strażnik aplikacji", "sync zegarek uruchamianie aplikacji w tle moduły",
            { if (AppGuard.enabled(a)) "włączony" else "wyłączony" }) { parts.guard.guardSection(it) },

        Entry("sync", "Kopia i aktualizacja", "💾", "Kopia ustawień", "kopia zapasowa eksport import plik nowy telefon przenieś",
            { "eksport i import do pliku" }) { parts.backup.syncPart(it) },
        Entry("update", "Kopia i aktualizacja", "⬆", "Aktualizacja", "update wersja github nowa pobierz zainstaluj",
            { if (AppUpdate.knownNewer(a)) "jest nowa wersja!" else "wersja " + AppUpdate.shortSha(AppUpdate.currentSha(a)) }) { parts.update.updatePart(it) },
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
        Deep("Historia powiadomień", "notif_s", "skasowane usunięte wiadomości"), Deep("Własny dźwięk dla osoby", "notif_s", "kontakt dzwonek"),
        Deep("Lista osób do nagrywania", "callrec_s", "kontakty numery wybrane"), Deep("Wi‑Fi po restarcie", "callrec_s", "debugowanie połączenie"),
        Deep("Tryb nagrywania rozmów", "callrec_s", "pytaj automatycznie"), Deep("Diagnostyka nagrywania", "callrec_s", "test"),
        Deep("Skróty w powiadomieniu", "screenrec_s", "pauza stop"), Deep("Dźwięk nagrania ekranu", "screenrec_s", "mikrofon wideorozmowa"),
        Deep("Automatyczna transkrypcja", "recorder_s", "zamiana na tekst"),
        Deep("Eksport ustawień do pliku", "sync"), Deep("Wczytaj ustawienia z pliku", "sync", "import"),
    )

    private fun openEntry(e: Entry) {
        if (e.open != null) { query = ""; e.open.invoke() } else host.openPage(e.id)
    }

    private fun norm(t: String) = Text.plain(t).replace(Regex("[-‐‑]"), "")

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
        val et = EditText(a).apply {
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
        if (AppUpdate.knownNewer(a)) alert("⬆ Jest nowa wersja aplikacji", "Dotknij, żeby pobrać i zainstalować") { host.openPage("update") }
        else parts.update.checkUpdateQuietly()
        val miss = parts.system.missingPermissions()
        if (miss > 0) alert("🔐 Brakuje uprawnień: $miss", "Część widgetów może nie mieć danych — dotknij, żeby przyznać") { host.openPage("perms") }

        val body = ui.vbox()
        top.addView(body)
        fun render() {
            body.removeAllViews()
            val q = norm(query.trim())
            val all = entries()
            if (q.isEmpty()) {
                parts.tools.toolsGrid(body)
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
                    c.addView(ui.row("", t.name, t.desc, "›", { query = ""; parts.tools.openTool(t) }, { parts.tools.toolMenu(t) }))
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
        bar.addView(TextView(a).apply {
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
        pageBar(top, e.title) { host.openPage(null) }
        val body = ui.vbox().apply { setPadding(dp(4), 0, 0, 0) }
        e.fill(body)
        top.addView(body, ui.lp(4))
    }
}
