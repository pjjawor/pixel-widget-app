package com.pixelwidget

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** Sekcje i okna ustawień dla klocków, kafelków, Mochi, kalendarzy, zadań i Bluetooth. */
class Editors(private val a: Activity, private val widgetId: Int, private val changed: () -> Unit) {
    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    /** false = sekcja jest już w zwijanym nagłówku ekranu ustawień, własny tytuł niepotrzebny */
    var headers = true

    private fun header(t: String): View = if (!headers) View(a) else TextView(a).apply {
        text = t; textSize = 17f; setTextColor(Color.parseColor("#FF8FB8")); setPadding(0, dp(18), 0, dp(6))
    }

    private fun note(t: String) = ui.explain(t, Color.parseColor("#B8A9CC")).apply {
        setPadding(0, dp(2), 0, dp(6))
    }

    private val ui by lazy { Ui(a) }

    private companion object {
        /** rozwinięte „Zaawansowane” strażnika (pamiętane przy przebudowie ekranu) */
        var guardAdvOpen = false
    }

    private fun button(t: String, f: () -> Unit) = Button(a).apply {
        text = t; isAllCaps = false; setOnClickListener { f() }
        textSize = 15f; setTextColor(Ui.FG); minHeight = dp(48); stateListAnimator = null
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = ui.touchBg(Ui.CARD2, 14)
        layoutParams = android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
    }

    private fun switchRow(t: String, v: Boolean, f: (Boolean) -> Unit) = Switch(a).apply {
        text = t; isChecked = v; setTextColor(Color.WHITE); textSize = 15f; minHeight = dp(48); setPadding(0, dp(6), 0, dp(6))
        setOnCheckedChangeListener { _, c -> f(c) }
    }

    // ---------- Strażnik aplikacji ----------
    fun guardSection(root: LinearLayout) {
        root.addView(header("Strażnik aplikacji"))
        root.addView(note("Pilnuje, żeby wybrane aplikacje (np. Sync, aplikacja zegarka OnePlus) działały w tle. Gdy system je ubije albo po restarcie telefonu, uruchamia je ponownie."))
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun refresh() {
            body.removeAllViews()
            guardBody(body) { refresh() }
        }
        root.addView(switchRow("Pilnuj wybranych aplikacji", AppGuard.enabled(a)) { AppGuard.setEnabled(a, it); refresh() })
        root.addView(body)
        refresh()
    }

    private fun guardBody(root: LinearLayout, again: () -> Unit) {
        val on = AppGuard.enabled(a)
        fun sub(t: String) = TextView(a).apply { text = t; textSize = 15f; setTextColor(Color.WHITE); setPadding(0, dp(16), 0, dp(4)) }
        fun open(vararg intents: Intent) { for (i in intents) try { a.startActivity(i); return } catch (_: Throwable) {} }

        // --- gotowość: co jeszcze blokuje działanie ---
        val miuiBg = AppGuard.miuiAllowed(a, AppGuard.MIUI_BG_START)
        val miuiLock = AppGuard.miuiAllowed(a, AppGuard.MIUI_LOCKSCREEN)
        class Perm(val ok: Boolean?, val title: String, val why: String, val action: () -> Unit)
        val perms = ArrayList<Perm>()
        perms += Perm(AppGuard.canStartFromBackground(a), "Wyświetlanie nad innymi aplikacjami", "bez tego Android nie pozwala uruchamiać aplikacji z tła") {
            open(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:" + a.packageName)))
        }
        if (AppGuard.isXiaomi()) {
            perms += Perm(miuiBg, "Xiaomi: Wyświetlanie wyskakujących okien w tle", "Xiaomi blokuje bez tego każde uruchomienie z tła (po cichu)") { open(*AppGuard.miuiPermissionIntents(a).toTypedArray()) }
            perms += Perm(miuiLock, "Xiaomi: Wyświetlanie na ekranie blokady", "potrzebne, żeby uruchamiać przy zgaszonym ekranie") { open(*AppGuard.miuiPermissionIntents(a).toTypedArray()) }
            perms += Perm(null, "Xiaomi: Autostart dla Pixel Widget", "żeby strażnik sam wstawał po restarcie i nie był ubijany") { open(*AppGuard.miuiAutostartIntents().toTypedArray()) }
        }
        perms += Perm(Extras.usageAllowed(a), "Dostęp do danych o użyciu", "wykrywa ubite aplikacje i sprawdza, czy uruchomienie się udało") {
            open(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }
        if (MediaListener.declared(a)) perms += Perm(MediaListener.allowed(a), "Dostęp do powiadomień", "najszybciej zauważa ubicie (znika stałe powiadomienie)") {
            open(Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        val missing = perms.count { it.ok == false }
        root.addView(TextView(a).apply {
            text = when {
                !on -> "Strażnik wyłączony"
                missing == 0 -> "✓ Gotowe — strażnik pilnuje aplikacji"
                else -> "⚠ Brakuje uprawnień: $missing — bez nich uruchamianie w tle może nie działać"
            }
            textSize = 14.5f
            setTextColor(Color.parseColor(if (!on) "#B8A9CC" else if (missing == 0) "#6EE7A0" else "#FFD36E"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply { setColor(Color.parseColor("#2A2140")); cornerRadius = dp(12).toFloat() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // --- jak strażnik widzi aplikacje ---
        val list0 = AppGuard.watched(a)
        if (list0.isNotEmpty()) {
            val ps = ProcState.state(a, list0[0])
            root.addView(note(if (ps != null) "Wykrywanie: stan procesu z systemu (pewne)."
                else "Wykrywanie: ten telefon nie udostępnia stanu procesów (${ProcState.method}). Strażnik wykryje wymuszone zatrzymanie i restart telefonu, a pozostałe aplikacje odświeża co ${AppGuard.refreshMin(a)} min przy zgaszonym ekranie."))
        }

        // --- pilnowane aplikacje ---
        val list = AppGuard.watched(a)
        root.addView(sub(if (list.isEmpty()) "Nie wybrano jeszcze aplikacji" else "Pilnowane aplikacje"))
        for (pkg in list) {
            val st = AppGuard.status(a, pkg)
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(8), dp(6), dp(8))
                background = GradientDrawable().apply { setColor(Color.parseColor("#2A2140")); cornerRadius = dp(12).toFloat() }
            }
            val icon = ImageView(a).apply { try { setImageDrawable(a.packageManager.getApplicationIcon(pkg)) } catch (_: Throwable) {} }
            row.addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)))
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0) }
            col.addView(TextView(a).apply { text = AppGuard.label(a, pkg); textSize = 15f; setTextColor(Color.WHITE) })
            val (word, c) = when (st.st) {
                AppGuard.St.RUNNING -> "Działa" to "#6EE7A0"
                AppGuard.St.STOPPED -> "Nie działa" to "#FF7A8A"
                AppGuard.St.UNKNOWN -> "Nie wiadomo" to "#FFD36E"
            }
            col.addView(TextView(a).apply { text = "● $word · ${st.why}"; textSize = 12.5f; setTextColor(Color.parseColor(c)) })
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(a).apply {
                text = "▶"; textSize = 18f; setTextColor(Color.parseColor("#FF8FB8")); setPadding(dp(10), dp(6), dp(10), dp(6))
                contentDescription = "Uruchom"
                setOnClickListener { AppGuard.launch(a, listOf(pkg), back = false) }
            })
            row.addView(TextView(a).apply {
                text = "✕"; textSize = 18f; setTextColor(Color.parseColor("#B8A9CC")); setPadding(dp(10), dp(6), dp(10), dp(6))
                contentDescription = "Przestań pilnować"
                setOnClickListener { AppGuard.setWatched(a, AppGuard.watched(a) - pkg); again() }
            })
            root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        root.addView(button("Dodaj aplikację…") {
            val apps = AppGuard.launcherApps(a).filter { it.first !in AppGuard.watched(a) }
            val names = apps.map { (if (AppGuard.suggested(it.first, it.second)) "★ " else "") + it.second }.toTypedArray()
            AlertDialog.Builder(a).setTitle("Którą aplikację pilnować?").setItems(names) { _, i ->
                AppGuard.setWatched(a, AppGuard.watched(a) + apps[i].first); again()
            }.setNegativeButton("Anuluj", null).show()
        })
        if (list.isNotEmpty()) root.addView(button("Sprawdź teraz i uruchom, co nie działa") {
            if (!on) { Toast.makeText(a, "Najpierw włącz strażnika.", Toast.LENGTH_SHORT).show(); return@button }
            val dead = AppGuard.check(a, "manual")
            Toast.makeText(a, if (dead.isEmpty()) "Wszystko działa ♥" else "Uruchamiam: " + dead.joinToString(", ") { AppGuard.label(a, it) }, Toast.LENGTH_LONG).show()
            root.postDelayed({ again() }, 4000)
        })

        // --- moduły Pixel Widget: własne usługi aplikacji (w tle, sprawdzane razem z aplikacjami) ---
        root.addView(sub("Moduły Pixel Widget"))
        root.addView(switchRow("Pilnuj też modułów aplikacji (naprawiaj same)", AppGuard.modulesOn(a)) { AppGuard.setModulesOn(a, it) })
        val modBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        root.addView(modBox)
        modBox.addView(note("Sprawdzam…"))
        Thread {
            val mods = try { AppGuard.modules(a) } catch (_: Throwable) { emptyList() }
            a.runOnUiThread {
                modBox.removeAllViews()
                for (m in mods) {
                    val row = LinearLayout(a).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(8), dp(6), dp(8))
                        background = GradientDrawable().apply { setColor(Color.parseColor("#2A2140")); cornerRadius = dp(12).toFloat() }
                    }
                    val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
                    col.addView(TextView(a).apply { text = m.name; textSize = 15f; setTextColor(Color.WHITE) })
                    val (word, c) = when (m.ok) { true -> "Działa" to "#6EE7A0"; false -> "Nie działa" to "#FF7A8A"; null -> "—" to "#B8A9CC" }
                    col.addView(TextView(a).apply { text = (if (m.ok != null) "● $word · " else "") + m.why; textSize = 12.5f; setTextColor(Color.parseColor(c)) })
                    row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (m.ok == false && m.fix != null) row.addView(TextView(a).apply {
                        text = "↻"; textSize = 20f; setTextColor(Color.parseColor("#FF8FB8")); setPadding(dp(12), dp(6), dp(12), dp(6))
                        contentDescription = "Napraw"
                        setOnClickListener { Thread { try { m.fix.invoke(a.applicationContext) } catch (_: Throwable) {}; a.runOnUiThread { root.postDelayed({ again() }, 1500) } }.start() }
                    })
                    modBox.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
                }
            }
        }.start()

        // --- zachowanie ---
        root.addView(sub("Kiedy uruchamiać"))
        val modes = listOf("auto" to "Sam, przy zgaszonym ekranie", "notify" to "Tylko powiadomienie z przyciskiem „Uruchom”")
        root.addView(button("Tryb: " + modes.first { it.first == AppGuard.mode(a) }.second) {
            AlertDialog.Builder(a).setTitle("Co robić, gdy aplikacja nie działa").setItems(modes.map { it.second }.toTypedArray()) { _, i -> AppGuard.setMode(a, modes[i].first); again() }.show()
        })
        root.addView(switchRow("Zamknięta przez pomyłkę? Na ekranie głównym uruchom od razu", AppGuard.homeNow(a)) { AppGuard.setHomeNow(a, it) })
        root.addView(note("Gdy przesuniesz Sync albo aplikację zegarka z ostatnich aplikacji i wrócisz na ekran główny, strażnik zauważy to w ciągu minuty, uruchomi ją i wróci na ekran główny (mignie na chwilę). W innej aplikacji nic nie przerywa — uruchomi przy zgaszeniu ekranu."))
        // rzadziej zmieniane — schowane pod „Zaawansowane”
        val adv = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = if (guardAdvOpen) View.VISIBLE else View.GONE }
        root.addView(ui.link((if (guardAdvOpen) "▴" else "▾") + " Zaawansowane") { guardAdvOpen = !guardAdvOpen; again() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(adv)
        adv.addView(switchRow("Jeśli w tle się nie uda — uruchom po odblokowaniu", AppGuard.unlockFallback(a)) { AppGuard.setUnlockFallback(a, it) })
        adv.addView(switchRow("Gdy stanu nie widać — odświeżaj przy zgaszonym ekranie", AppGuard.refreshUnknown(a)) { AppGuard.setRefreshUnknown(a, it) })
        adv.addView(switchRow("Odświeżaj zawsze, nawet gdy system mówi, że działa", AppGuard.refreshAlways(a)) { AppGuard.setRefreshAlways(a, it) })
        adv.addView(note("Na Xiaomi aplikacja potrafi wyglądać na działającą (usługa w tle), a mimo to nie synchronizować. Ta opcja co jakiś czas uruchamia ją ponownie przy zgaszonym ekranie — niewidocznie, wraca na ekran główny."))
        val periods = listOf(10, 15, 30, 60)
        adv.addView(button("Odświeżaj co ${AppGuard.refreshMin(a)} min") {
            AlertDialog.Builder(a).setTitle("Jak często odświeżać aplikacje o nieznanym stanie")
                .setItems(periods.map { "co $it min" }.toTypedArray()) { _, i -> AppGuard.setRefreshMin(a, periods[i]); again() }.show()
        })
        adv.addView(note("Strażnik nie przerywa używania telefonu: uruchamia przy zgaszonym ekranie (także po restarcie — przy pierwszym zgaszeniu). " +
            "Jeśli system to zablokuje, zrobi to zaraz po odblokowaniu: aplikacja mignie na ułamek sekundy i wrócisz tam, gdzie byłeś."))

        // --- uprawnienia ---
        root.addView(sub("Uprawnienia"))
        for (pm in perms) {
            val mark = when (pm.ok) { true -> "✓"; false -> "✗"; null -> "›" }
            root.addView(button("$mark  ${pm.title}") { pm.action() })
            root.addView(note(pm.why).apply { setPadding(dp(4), 0, 0, dp(4)) })
        }
        root.addView(note("Dla każdej pilnowanej aplikacji ustaw też w systemie: Autostart — włączony, Bateria — „Bez ograniczeń”. Wtedy rzadziej będzie w ogóle ubijana."))
        for (pkg in list) root.addView(button("Ustawienia systemowe: " + AppGuard.label(a, pkg)) {
            open(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg")))
        })

        // --- widget na ekranie głównym ---
        root.addView(sub("Ikona na ekranie głównym"))
        root.addView(note("Widget „Strażnik aplikacji”: zielony — wszystko działa, żółty — część nie działa, czerwony — nic nie działa. Dotknięcie uruchamia to, co nie działa."))
        root.addView(button("Dodaj widget strażnika na ekran główny") {
            val mgr = android.appwidget.AppWidgetManager.getInstance(a)
            val cn = android.content.ComponentName(a, GuardWidgetProvider::class.java)
            val ok = try { Build.VERSION.SDK_INT >= 26 && mgr.isRequestPinAppWidgetSupported && mgr.requestPinAppWidget(cn, null, null) } catch (_: Throwable) { false }
            if (!ok) Toast.makeText(a, "Dodaj ręcznie: przytrzymaj ekran główny → Widgety → Pixel Widget → „Strażnik aplikacji”.", Toast.LENGTH_LONG).show()
        })

        // --- raport ---
        root.addView(button("Raport diagnostyczny (kopiuj)") {
            val r = Diagnostics.report(a)
            Diagnostics.copy(a, r)
            AlertDialog.Builder(a).setTitle("Raport skopiowany do schowka")
                .setMessage(r.take(3500) + if (r.length > 3500) "\n…" else "")
                .setPositiveButton("OK", null).show()
        })

        // --- dziennik ---
        val log = AppGuard.log(a)
        if (log.isNotEmpty()) {
            root.addView(sub("Dziennik strażnika"))
            root.addView(note(log.take(20).joinToString("\n")).apply { setTextIsSelectable(true) })
            root.addView(button("Wyczyść dziennik") { AppGuard.clearLog(a); again() })
        }
    }

    // ---------- Poznań ----------
    fun poznanSection(root: LinearLayout) {
        root.addView(header("Poznań"))
        val gs = Ztm.groups(a)
        root.addView(note(if (gs.isEmpty()) "Odjazdy ZTM na żywo: nie wybrano jeszcze przystanków." else "Twoje przystanki: " + gs.joinToString(", ") { it.name } + ". " + Ztm.staticInfo(a) + "."))
        root.addView(button(if (gs.isEmpty()) "Wybierz przystanki ZTM" else "Odjazdy na żywo i przystanki") {
            a.startActivity(android.content.Intent(a, TransitActivity::class.java))
        })
        root.addView(button("🧭 Wyszukiwarka połączeń") {
            a.startActivity(android.content.Intent(a, TransitActivity::class.java).putExtra(TransitActivity.EXTRA_TAB, "plan"))
        })
        root.addView(switchRow("Widget Odjazdy: najbliższy przystanek na górze", Ztm.widgetNearby(a)) { Ztm.setWidgetNearby(a, it); changed() })
        root.addView(note("Według ostatniej dokładnej pozycji (z ekranu Komunikacja albo ikony 📍 w widgecie). Pozycja nie jest śledzona w tle — dotknij 📍, gdy zmienisz miejsce."))
        root.addView(note("Na panelu dodaj klocek „Odjazdy ZTM na żywo” (Układ → Dodaj klocek) albo wybierz gotowy układ „Poznań: odjazdy i wiadomości”."))
        root.addView(header("Wiadomości z Poznania i okolic"))
        for ((id, name, _) in NetFacts.LOCAL_SOURCES) {
            val st = NetFacts.localStatus(a, id)
            root.addView(switchRow(name + (if (st.isNotEmpty()) "  ($st)" else ""), NetFacts.localOn(a, id)) { NetFacts.setLocalOn(a, id, it); changed() })
        }
        root.addView(button("Własny kanał RSS: " + NetFacts.localCustom(a).ifEmpty { "brak" }) {
            input("Adres kanału RSS (np. Twojej gminy)", "https://…", NetFacts.localCustom(a)) { NetFacts.setLocalCustom(a, it.trim()); changed() }
        })
        val f = NetFacts.localFilter(a)
        root.addView(button("Tylko o: " + (if (f.isEmpty()) "wszystko" else f.joinToString(", "))) {
            input("Pokazuj tylko wiadomości zawierające (po przecinku, np. Jeżyce, Grunwald, Swarzędz). Puste = wszystkie.", "Jeżyce, Wilda", f.joinToString(", ")) { NetFacts.setLocalFilter(a, it); changed() }
        })
        root.addView(button("Pobierz wiadomości teraz") { checkConnections() })
    }

    // ---------- Mochi mówi ----------
    fun talkSection(root: LinearLayout) {
        root.addView(header("Mochi mówi"))
        root.addView(switchRow("Mochi mówi w dymku", MochiTalk.on(a)) { MochiTalk.setOn(a, it); changed() })
        val evs = listOf(1, 2, 3, 5, 10, 15, 30)
        root.addView(button("Nowy temat co: ${MochiTalk.every(a)} min") {
            AlertDialog.Builder(a).setTitle("Jak często zmieniać temat")
                .setItems(evs.map { "$it min" }.toTypedArray()) { _, i -> MochiTalk.setEvery(a, evs[i]); changed() }.show()
        })
        root.addView(note("O czym Mochi mówi (pilne sprawy, jak deszcz za chwilę czy wydarzenie za 5 min, mają pierwszeństwo):"))
        for ((id, label) in MochiTalk.CATS) root.addView(switchRow(label, MochiTalk.cat(a, id)) { MochiTalk.setCat(a, id, it); changed() })
        newsSources(root)
        root.addView(button("Sprawdź połączenia i pobierz teraz") { checkConnections() })
        root.addView(button("Następny temat Mochi") { MochiTalk.next(a); changed() })
        root.addView(note("Wiadomości z internetu odświeżają się same: ciekawostki co 2 h, „tego dnia” i imieniny raz dziennie, nagłówki co 45 min, kursy NBP co 3 h. Dotknięcie dymka na widgecie = następny temat."))
    }

    /** Źródła wiadomości z kraju: można włączyć kilka naraz. */
    private fun newsSources(root: LinearLayout) {
        root.addView(button("Źródła: " + NetFacts.newsSummary(a)) {
            val src = NetFacts.NEWS_SOURCES; val on = BooleanArray(src.size) { NetFacts.newsOn(a, src[it].first) }
            val names = src.map { it.second + NetFacts.newsStatus(a, it.first).let { s -> if (s.startsWith("✗")) "  (nie odpowiada)" else "" } }.toTypedArray()
            AlertDialog.Builder(a).setTitle("Skąd brać nagłówki").setMultiChoiceItems(names, on) { _, i, v -> on[i] = v }
                .setPositiveButton("Zapisz") { _, _ ->
                    for (i in src.indices) NetFacts.setNewsOn(a, src[i].first, on[i])
                    val app = a.applicationContext; Thread { try { NetFacts.refreshNews(app, false) } catch (_: Throwable) {}; Updater.updateAll(app) }.start()
                    val c = src.indexOfFirst { it.first == "custom" }
                    if (on[c]) input("Adres kanału RSS", "https://…/rss.xml", NetFacts.customRss(a)) { url -> NetFacts.setCustomRss(a, url); changed() } else changed()
                }.setNegativeButton("Anuluj", null).show()
        })
    }

    /** Widget wiadomości: źródło, ile linii, źródło i czas pod nagłówkiem, ukrywane tematy. */
    fun newsSection(root: LinearLayout) {
        root.addView(header("Widget wiadomości"))
        root.addView(note("Dotyczy klocków „Wiadomości z internetu” i „Wiadomości z Poznania”. Nagłówki pobierają się same, także gdy „Mochi mówi” jest wyłączone."))
        newsSources(root)
        val ln = NetFacts.wLines(a)
        root.addView(button("Długość nagłówka: " + arrayOf("1 linia", "2 linie", "3 linie")[ln - 1]) {
            AlertDialog.Builder(a).setTitle("Ile linii na nagłówek").setSingleChoiceItems(arrayOf("1 linia (więcej nagłówków)", "2 linie", "3 linie (pełniejsze)"), ln - 1) { d, i ->
                NetFacts.setWLines(a, i + 1); d.dismiss(); changed()
            }.show()
        })
        root.addView(switchRow("Pod nagłówkiem: źródło i kiedy", NetFacts.wMeta(a)) { NetFacts.setWMeta(a, it); changed() })
        val mute = NetFacts.wMute(a)
        root.addView(button("Ukryj tematy: " + (if (mute.isEmpty()) "żadne" else mute.joinToString(", "))) {
            input("Ukryj nagłówki zawierające (po przecinku, np. sport, plotki). Puste = pokazuj wszystko.", "sport, celebryci", mute.joinToString(", ")) { NetFacts.setWMute(a, it); changed() }
        })
        val modes = listOf("reader" to "Czytnik (bez reklam)", "web" to "Strona w aplikacji", "browser" to "Przeglądarka")
        root.addView(button("Po dotknięciu: " + modes.first { it.first == NewsStore.openMode(a) }.second) {
            AlertDialog.Builder(a).setTitle("Jak otwierać wiadomości").setSingleChoiceItems(modes.map { it.second }.toTypedArray(), modes.indexOfFirst { it.first == NewsStore.openMode(a) }) { d, i -> NewsStore.setOpenMode(a, modes[i].first); d.dismiss(); changed() }.show()
        })
        root.addView(button("Otwórz Wiadomości") { a.startActivity(NewsActivity.intent(a)) })
        root.addView(button("Pobierz teraz") { checkConnections() })
    }

    /** Pobiera wszystko na żywo i pokazuje, co działa (✓) a co nie (✗ z powodem). */
    fun checkConnections() {
        val dlg = AlertDialog.Builder(a).setTitle("Sprawdzam połączenia…").setMessage("Chwila, łączę się z serwerami…").setPositiveButton("OK", null).show()
        Thread {
            val lines = ArrayList<String>()
            val cfg = Config.load(a)
            try {
                val w = WeatherRepo.fetch(a, cfg)
                lines += if (w != null) "✓ Pogoda widgetu: ${w.tempC.toInt()}°, ${WeatherCodes.describe(w.code)}" else "✗ Pogoda widgetu: brak odpowiedzi"
            } catch (t: Throwable) { lines += "✗ Pogoda widgetu: ${t.message}" }
            try {
                val err = WeatherDetailRepo.fetch(a)
                lines += if (err == null) "✓ Szczegóły pogody (Open-Meteo)" else "✗ Szczegóły pogody: $err"
            } catch (t: Throwable) { lines += "✗ Szczegóły pogody: ${t.message}" }
            try {
                for (r in NetFacts.refresh(a, true)) lines += (if (r.ok) "✓ " else "✗ ") + r.name + ": " + r.info.take(90)
            } catch (t: Throwable) { lines += "✗ Wiadomości: ${t.message}" }
            if (Ztm.groups(a).isNotEmpty() || Ztm.hasStatic(a)) {
                val err = Ztm.fetchRt(a, true)
                lines += if (err == null) "✓ ZTM na żywo: ${Ztm.rtAge() / 1000} s temu" else "✗ ZTM na żywo: $err"
            }
            if (lines.size <= 2) lines += "(kategorie internetowe są wyłączone)"
            a.runOnUiThread {
                try {
                    dlg.setTitle("Wynik")
                    dlg.setMessage(lines.joinToString("\n\n"))
                } catch (_: Throwable) {}
                changed()
            }
        }.start()
    }

    // ---------- układ ----------
    fun pickPreset(kind: WidgetKind) {
        val ps = Layouts.PRESETS
        AlertDialog.Builder(a).setTitle("Gotowy układ")
            .setItems(ps.map { it.title + "  (" + it.blocks.joinToString(", ") { b -> b.type.title.substringBefore(' ') } + ")" }.toTypedArray()) { _, i ->
                Layouts.save(a, widgetId, ps[i].blocks.map { it.copy() })
                changed()
            }.show()
    }

    fun cardStyle(root: LinearLayout, cfg: Config) {
        val opts = listOf("auto" to "wg motywu", "glass" to "szkło", "solid" to "pełne", "outline" to "obrys", "none" to "bez kart")
        root.addView(button("Karty: " + (opts.firstOrNull { it.first == cfg.cardStyle }?.second ?: cfg.cardStyle)) {
            AlertDialog.Builder(a).setTitle("Styl kart").setItems(opts.map { it.second }.toTypedArray()) { _, i ->
                cfg.cardStyle = opts[i].first; changed()
            }.show()
        })
        root.addView(note("Zaokrąglenie rogów (motywy gładkie)"))
        root.addView(SeekBar(a).apply {
            max = 3; progress = cfg.radius
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { if (u) cfg.radius = p }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { changed() }
            })
        })
    }

    // ---------- kafelki ----------
    fun tilesSection(root: LinearLayout) {
        root.addView(header("Kafelki skrótów"))
        root.addView(note("Każdy kafelek: ikona (pixel art, Material albo ikona aplikacji), co otwiera (aplikacja, strona, numer, ustawienia, Mochi…), podpis i kolor. Kolejność = kolejność na widgecie."))
        val tiles = Tiles.load(a, widgetId)
        val cfg = Config.load(a, widgetId)
        for ((i, t) in tiles.withIndex()) {
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val iv = ImageView(a)
            iv.setImageBitmap(Icons.render(a, t.icon, dp(32), if (t.color != 0) Color.WHITE else cfg.accentColor, 0xFF1A1420.toInt(), true,
                if (t.icon == "app") Tiles.appIcon(a, t.action) else null, cfg))
            iv.background = GradientDrawable().apply { setColor(if (t.color != 0) t.color else 0x33FFFFFF); cornerRadius = dp(6).toFloat() }
            row.addView(iv, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(8) })
            row.addView(button("${i + 1}. ${t.label.ifBlank { "(bez podpisu)" }} → ${Tiles.describe(a, t.action)}") { editTile(tiles, i) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            root.addView(row)
        }
        root.addView(button("+ Dodaj kafelek") {
            tiles.add(Tile("mi:star", "none", "Nowy"))
            Tiles.save(a, widgetId, tiles)
            editTile(tiles, tiles.size - 1)
        })
    }

    private val SWATCHES = intArrayOf(0, 0xFFFF5FA2.toInt(), 0xFFB45AFF.toInt(), 0xFF5B8CFF.toInt(), 0xFF2FBF71.toInt(),
        0xFFFFC043.toInt(), 0xFFFF6B4A.toInt(), 0xFF2A2140.toInt(), 0xFF111111.toInt(), 0xFFF4EFFF.toInt())

    fun editTile(tiles: MutableList<Tile>, index: Int) {
        val t = tiles[index]
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val preview = ImageView(a)
        val cfg = Config.load(a, widgetId)
        fun refresh() {
            preview.setImageBitmap(Icons.render(a, t.icon, dp(48), if (t.color != 0) Color.WHITE else cfg.accentColor, 0xFF1A1420.toInt(), true,
                if (t.icon == "app") Tiles.appIcon(a, t.action) else null, cfg))
            preview.background = GradientDrawable().apply { setColor(if (t.color != 0) t.color else 0x33FFFFFF); cornerRadius = dp(10).toFloat() }
        }
        refresh()
        box.addView(preview, LinearLayout.LayoutParams(dp(64), dp(64)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(8) })
        val actBtn = button("Co otwiera: " + Tiles.describe(a, t.action)) {}
        actBtn.setOnClickListener { pickAction(t) { actBtn.text = "Co otwiera: " + Tiles.describe(a, t.action); if (t.label.isBlank()) t.label = Tiles.describe(a, t.action).take(14); refresh() } }
        box.addView(actBtn)
        box.addView(button("Ikona…") { pickIcon(t) { refresh() } })
        val label = EditText(a).apply { setText(t.label); hint = "Podpis"; setSingleLine() }
        label.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) { t.label = e.toString() }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        box.addView(label)
        box.addView(switchRow("Pokazuj podpis", t.showLabel) { t.showLabel = it })
        box.addView(note("Kolor kafelka"))
        val colors = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        for (c in SWATCHES) {
            colors.addView(View(a).apply {
                background = GradientDrawable().apply {
                    setColor(if (c == 0) 0x22FFFFFF else c); cornerRadius = dp(6).toFloat(); setStroke(dp(1), Color.WHITE)
                }
                setOnClickListener { t.color = c; refresh() }
            }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(5) })
        }
        box.addView(colors)
        val moves = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        var dlg: AlertDialog? = null
        moves.addView(button("◀") { if (index > 0) { tiles.add(index - 1, tiles.removeAt(index)); Tiles.save(a, widgetId, tiles); dlg?.dismiss(); changed() } }, LinearLayout.LayoutParams(0, -2, 1f))
        moves.addView(button("▶") { if (index < tiles.size - 1) { tiles.add(index + 1, tiles.removeAt(index)); Tiles.save(a, widgetId, tiles); dlg?.dismiss(); changed() } }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        moves.addView(button("Usuń") { tiles.removeAt(index); Tiles.save(a, widgetId, tiles); dlg?.dismiss(); changed() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        box.addView(moves)
        dlg = AlertDialog.Builder(a).setTitle("Kafelek ${index + 1}").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Zapisz") { _, _ -> Tiles.save(a, widgetId, tiles); changed() }
            .setNegativeButton("Anuluj", null).show()
    }

    private fun input(title: String, hint: String, value: String, done: (String) -> Unit) {
        val e = EditText(a).apply { this.hint = hint; setText(value); setSingleLine() }
        AlertDialog.Builder(a).setTitle(title).setView(e).setPositiveButton("OK") { _, _ -> done(e.text.toString().trim()) }.setNegativeButton("Anuluj", null).show()
    }

    fun pickApp(title: String, onPick: (String, String) -> Unit) {
        val pm = a.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }.sortedBy { it.second.lowercase() }
        AlertDialog.Builder(a).setTitle(title).setItems(apps.map { it.second }.toTypedArray()) { _, i -> onPick(apps[i].first, apps[i].second) }.show()
    }

    private fun pickAction(t: Tile, done: () -> Unit) {
        val types = Tiles.ACTION_TYPES
        AlertDialog.Builder(a).setTitle("Co ma otwierać?").setItems(types.map { it.second }.toTypedArray()) { _, i ->
            when (val ty = types[i].first) {
                "app" -> pickApp("Aplikacja") { pkg, name -> t.action = "app:$pkg"; t.icon = "app"; t.label = name.take(14); done() }
                "url" -> input("Adres strony", "https://…", t.action.substringAfter("url:", ""), ) { v -> t.action = "url:$v"; if (t.icon == "app") t.icon = "mi:public"; done() }
                "tel" -> input("Numer telefonu", "+48 …", t.action.substringAfter("tel:", "")) { v -> t.action = "tel:$v"; if (t.icon == "app") t.icon = "mi:call"; done() }
                "sms" -> input("Numer do SMS", "+48 …", t.action.substringAfter("sms:", "")) { v -> t.action = "sms:$v"; if (t.icon == "app") t.icon = "mi:sms"; done() }
                "maps" -> input("Miejsce / adres", "np. Dom, ul. …", t.action.substringAfter("maps:", "")) { v -> t.action = "maps:$v"; if (t.icon == "app") t.icon = "mi:navigation"; done() }
                "uri" -> input("Link lub intent", "spotify:playlist:… albo https://…", t.action.substringAfter("uri:", "")) { v -> t.action = "uri:$v"; done() }
                "settings" -> AlertDialog.Builder(a).setTitle("Ustawienia").setItems(Tiles.SETTINGS.map { it.second }.toTypedArray()) { _, j ->
                    t.action = "settings:" + Tiles.SETTINGS[j].first
                    t.icon = when (Tiles.SETTINGS[j].first) { "wifi" -> "mi:wifi"; "bluetooth" -> "mi:bluetooth"; "display" -> "mi:brightness_6"; "sound" -> "mi:volume_up"; "battery" -> "mi:battery_full"; "location" -> "mi:location_on"; else -> "mi:settings" }
                    t.label = Tiles.SETTINGS[j].second; done()
                }.show()
                "torch" -> { t.action = "torch"; t.icon = "mi:flashlight_on"; t.label = "Latarka"; done() }
                "mochi:room" -> { t.action = ty; t.icon = "mochi"; t.label = "Mochi"; done() }
                "mochi:feed" -> { t.action = ty; t.icon = "mi:restaurant"; t.label = "Nakarm"; done() }
                "note:new" -> { t.action = ty; t.icon = "mi:sticky_note_2"; t.label = "Notatka"; done() }
                "task:new" -> { t.action = ty; t.icon = "mi:add_task"; t.label = "Zadanie"; done() }
                "default:camera" -> { t.action = ty; t.icon = "mi:photo_camera"; t.label = "Aparat"; done() }
                "ssh", "sshrun" -> {
                    val ps = SshStore.profiles(a)
                    if (ps.isEmpty()) { Toaster.show(a, "Najpierw dodaj serwer w narzędziu Klient SSH"); a.startActivity(Intent(a, SshActivity::class.java)); return@setItems }
                    AlertDialog.Builder(a).setTitle("Który serwer?").setItems(ps.map { it.title }.toTypedArray()) { _, j ->
                        val p = ps[j]
                        if (ty == "ssh") { t.action = "ssh:${p.id}"; t.icon = "mi:terminal"; t.label = p.title.take(14); done() }
                        else { val sn = SshStore.snippetsFor(a, p.id)
                            AlertDialog.Builder(a).setTitle("Która komenda?").setItems(sn.map { it.name }.toTypedArray()) { _, k -> t.action = "sshrun:${p.id}|${sn[k].id}"; t.icon = "mi:bolt"; t.label = sn[k].name.take(14); done() }.show() }
                    }.show()
                }
                // narzędzia aplikacji (wcześniej wybór narzędzia ustawiał „Nic”)
                else -> if (ty.startsWith("tool:")) { val tool = Tools.byId(ty.removePrefix("tool:")); t.action = ty; t.icon = if (tool?.id == "mochi") "mochi" else "mi:" + (tool?.glyph ?: "apps"); t.label = (tool?.name ?: "").take(14); done() }
                    else { t.action = "none"; done() }
            }
        }.show()
    }

    /** Wybór ikony: grupy + wyszukiwarka po angielskiej nazwie Material Icons (ponad 2000). */
    private fun pickIcon(t: Tile, done: () -> Unit) {
        val cfg = Config.load(a, widgetId)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(4), dp(12), dp(4)) }
        val search = EditText(a).apply { hint = "Szukaj (po angielsku, np. dog, coffee, game)"; setSingleLine() }
        box.addView(search)
        val grid = GridLayout(a).apply { columnCount = 6 }
        val scroll = ScrollView(a).apply { addView(grid) }
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380)))
        var dlg: AlertDialog? = null
        fun cell(spec: String) {
            val iv = ImageView(a)
            iv.setImageBitmap(Icons.render(a, spec, dp(30), cfg.accentColor, 0xFF1A1420.toInt(), true, if (spec == "app") Tiles.appIcon(a, t.action) else null, cfg))
            iv.setPadding(dp(6), dp(6), dp(6), dp(6))
            iv.setOnClickListener { t.icon = spec; done(); dlg?.dismiss() }
            grid.addView(iv, GridLayout.LayoutParams().apply { width = dp(46); height = dp(46) })
        }
        fun fill(q: String) {
            grid.removeAllViews()
            if (q.isBlank()) {
                cell("app")
                for ((_, list) in Icons.GROUPS) for (sp in list) cell(sp)
            } else {
                Icons.codepoints(a).keys.filter { it.contains(q.trim().lowercase()) }.sorted().take(120).forEach { cell("mi:$it") }
            }
        }
        fill("")
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) { fill(e.toString()) }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        dlg = AlertDialog.Builder(a).setTitle("Ikona").setView(box).setNegativeButton("Zamknij", null).show()
    }

    // ---------- Mochi ----------
    fun mochiSection(root: LinearLayout) {
        val st = MochiState.load(a)
        root.addView(header("Mochi"))
        root.addView(note("${st.name}: poziom ${st.level} · pogłaskany ${st.pets}× · nakarmiony ${st.feeds}× · głód ${st.hunger.toInt()}% · ${st.streak} dni z rzędu"))
        root.addView(switchRow("Mochi reaguje na ruch telefonu (przechyl, potrząśnij, odwróć)", MochiPhysics.enabled(a)) {
            MochiPhysics.setEnabled(a, it)
            Updater.ensureRunning(a)
        })
        root.addView(note("Działa przy włączonym ekranie i trybie niezawodnym. Czujnik ruchu zużywa odrobinę baterii."))
        batterySection(root)
        root.addView(button("Pokój Mochi (zabawa: rzucanie, piłka, głaskanie)") { a.startActivity(Intent(a, MochiRoomActivity::class.java)) })
        root.addView(button("Garderoba i imię…") { wardrobe() })
        root.addView(button("Nakarm") { MochiState.feed(a); changed() })
    }

    /** Niska bateria: próg i krok reakcji Mochi. */
    private fun batterySection(root: LinearLayout) {
        BatteryMood.load(a)
        var warn = BatteryMood.warn
        var step = BatteryMood.step
        val title = TextView(a).apply { textSize = 15f; setTextColor(Color.WHITE); setPadding(0, dp(14), 0, dp(2)) }
        val info = note("")
        fun refresh() {
            title.text = if (warn <= 0) "Ostrzeganie o baterii: wyłączone" else "Mochi panikuje od $warn% baterii · co $step%"
            info.text = if (warn <= 0) "Przesuń suwak, by włączyć." else {
                val steps = (warn downTo 1 step step).take(6).joinToString(", ") { "$it%" }
                "Nowe ostrzeżenie przy: $steps… Im niżej, tym mocniej. Przy niskiej baterii Mochi nie spaceruje, żeby oszczędzać prąd."
            }
        }
        fun bar(max: Int, v: Int, set: (Int) -> Unit) = SeekBar(a).apply {
            this.max = max; progress = v
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { if (u) { set(p); refresh() } }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { BatteryMood.save(a, warn, step); changed() }
            })
        }
        root.addView(title)
        root.addView(TextView(a).apply { text = "Próg (0 = wyłączone)"; textSize = 13f; setTextColor(Color.parseColor("#B8A9CC")) })
        root.addView(bar(50, warn) { warn = it })
        root.addView(TextView(a).apply { text = "Reaguj co ile procent"; textSize = 13f; setTextColor(Color.parseColor("#B8A9CC")) })
        root.addView(bar(9, step - 1) { step = it + 1 })
        val styles = listOf(
            "calm" to "Spokojnie — smutna minka i dymek, bez biegania",
            "normal" to "Normalnie — krótka panika przy każdym kroku i po włączeniu ekranu, potem spokój",
            "crazy" to "Szaleńczo — panika bez przerwy",
        )
        root.addView(button("Reakcja: " + styles.first { it.first == BatteryMood.style }.second.substringBefore(" —")) {
            AlertDialog.Builder(a).setTitle("Jak Mochi reaguje na niską baterię").setItems(styles.map { it.second }.toTypedArray()) { _, i ->
                BatteryMood.saveStyle(a, styles[i].first); changed()
            }.show()
        })
        root.addView(info)
        refresh()
    }

    fun wardrobe() {
        val st = MochiState.load(a)
        var fur = st.fur
        var hat = st.hat
        var eye = st.eyewear
        var bow = st.bow
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val name = EditText(a).apply { setText(st.name); hint = "Imię"; setSingleLine() }
        box.addView(name)
        fun choice(title: String, opts: List<Pair<String, String>>, cur: () -> String, set: (String) -> Unit): Button {
            val b = Button(a).apply { isAllCaps = false }
            fun lbl() { b.text = "$title: " + (opts.firstOrNull { it.first == cur() }?.second ?: cur()) }
            lbl()
            b.setOnClickListener {
                AlertDialog.Builder(a).setTitle(title).setItems(opts.map { it.second }.toTypedArray()) { _, i -> set(opts[i].first); lbl() }.show()
            }
            return b
        }
        box.addView(choice("Futerko", MochiState.FURS, { fur }) { fur = it })
        box.addView(choice("Czapka", MochiState.HATS, { hat }) { hat = it })
        box.addView(choice("Okulary", MochiState.EYEWEAR, { eye }) { eye = it })
        box.addView(choice("Kokardka", listOf("auto" to "od poziomu 3", "on" to "zawsze", "off" to "nigdy"), { bow }) { bow = it })
        val scarf = CheckBox(a).apply { text = "Szalik zawsze"; isChecked = st.scarf; setTextColor(Color.WHITE) }
        box.addView(scarf)
        AlertDialog.Builder(a).setTitle("Garderoba Mochi").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Zapisz") { _, _ ->
                MochiState.wardrobe(a, name.text.toString().trim(), fur, hat, eye, scarf.isChecked, bow)
                changed()
            }.setNegativeButton("Anuluj", null).show()
    }

    // ---------- kalendarze ----------
    fun calendarSection(root: LinearLayout) {
        root.addView(header("Kalendarze"))
        if (!Calendars.allowed(a)) {
            root.addView(button("Zezwól na odczyt kalendarza") { a.requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), 101) })
            return
        }
        val cals = Calendars.list(a)
        val sel = Calendars.selected(a)
        val google = cals.count { it.provider == "Google" }
        val ms = cals.count { it.provider == "Microsoft" }
        root.addView(note("Wykryte: Google $google, Microsoft $ms. " + if (sel.isEmpty()) "Pokazywane: wszystkie widoczne." else "Pokazywane: ${sel.size} wybrane."))
        root.addView(button("Wybierz kalendarze (Google / Microsoft)…") {
            val labels = cals.map { "${it.provider}: ${it.name}" + if (it.account != it.name) " (${it.account})" else "" }.toTypedArray()
            val checked = BooleanArray(cals.size) { i -> if (sel.isEmpty()) cals[i].visible else cals[i].id in sel }
            AlertDialog.Builder(a).setTitle("Kalendarze na widgetach").setMultiChoiceItems(labels, checked) { _, i, c -> checked[i] = c }
                .setPositiveButton("Zapisz") { _, _ ->
                    Calendars.setSelected(a, cals.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet())
                    DataSource.resetEventCache()
                    changed()
                }.setNeutralButton("Tylko Google") { _, _ ->
                    Calendars.setSelected(a, cals.filter { it.provider == "Google" }.map { it.id }.toSet()); DataSource.resetEventCache(); changed()
                }.setNegativeButton("Tylko Microsoft") { _, _ ->
                    Calendars.setSelected(a, cals.filter { it.provider == "Microsoft" }.map { it.id }.toSet()); DataSource.resetEventCache(); changed()
                }.show()
        })
        if (ms == 0) root.addView(note("Kalendarz Microsoft/Outlook: w aplikacji Outlook → Ustawienia → konto → Kalendarz → włącz „Synchronizuj kalendarze”. Wtedy pojawi się tutaj."))
    }

    // ---------- zadania i notatki ----------
    fun tasksSection(root: LinearLayout) {
        root.addView(header("Zadania i notatki"))
        root.addView(switchRow("Zadania z Google Tasks (inaczej: lista w telefonie)", TaskRepo.googleTasks(a)) {
            TaskRepo.setGoogleTasks(a, it); Thread { TaskRepo.sync(a.applicationContext); Updater.updateAll(a.applicationContext) }.start(); changed()
        })
        root.addView(switchRow("Notatki: zapisuj w Google Keep", TaskRepo.notesKeep(a)) { TaskRepo.setNotesKeep(a, it); changed() })
        root.addView(switchRow("Notatki: synchronizuj przez Google Tasks (lista „Notatki”)", TaskRepo.notesGoogle(a)) {
            TaskRepo.setNotesGoogle(a, it); Thread { TaskRepo.sync(a.applicationContext); Updater.updateAll(a.applicationContext) }.start(); changed()
        })
        root.addView(note("Keep nie udostępnia notatek innym aplikacjom (dla kont prywatnych), więc widget je tam zapisuje, ale pokazuje notatki z telefonu lub z Google Tasks."))
        if (TaskRepo.usesGoogle(a)) {
            if (TaskRepo.signedIn(a)) {
                root.addView(note("Połączono z Google." + TaskRepo.lastError(a).let { if (it.isNotEmpty()) " Ostatni błąd: $it" else "" }))
                root.addView(button("Synchronizuj teraz") {
                    Thread { TaskRepo.sync(a.applicationContext); Updater.updateAll(a.applicationContext); a.runOnUiThread { changed() } }.start()
                })
                root.addView(button("Odłącz konto Google") { TaskRepo.signOut(a); changed() })
            } else {
                root.addView(button("Połącz z Google (Tasks)") {
                    TaskRepo.signIn(a) { ok, msg ->
                        Toast.makeText(a, if (ok) "Połączono z Google" else "Nie udało się: $msg", Toast.LENGTH_LONG).show()
                        changed()
                    }
                })
                if (TaskRepo.lastError(a).isNotEmpty()) root.addView(note("Błąd: ${TaskRepo.lastError(a)}"))
                root.addView(note(
                    "Jednorazowa konfiguracja (aplikacja nie jest w Sklepie Play, więc potrzebuje własnego identyfikatora Google):\n" +
                        "1. console.cloud.google.com → nowy projekt.\n" +
                        "2. Interfejsy API → włącz „Google Tasks API”.\n" +
                        "3. Ekran zgody OAuth → Zewnętrzny → dodaj swój adres Gmail jako użytkownika testowego.\n" +
                        "4. Dane logowania → Utwórz identyfikator klienta OAuth → Android: pakiet com.pixelwidget, " +
                        "SHA-1 88:DC:19:44:FA:84:1B:67:18:2E:A2:E0:28:EE:62:E1:12:89:82:98.\n" +
                        "5. Wróć tutaj i dotknij „Połącz z Google”."
                ))
            }
        }
        root.addView(button("Edytuj zadania") { a.startActivity(Intent(a, TodoActivity::class.java)) })
        root.addView(button("Nowa notatka") { a.startActivity(Intent(a, NoteActivity::class.java)) })
        sheetSection(root)
    }

    /** Arkusz Google (Apps Script): notatki i zadania z telefonu w arkuszu i z powrotem, także bez internetu. */
    private fun sheetSection(root: LinearLayout) {
        root.addView(header("Arkusz Google (notatki i zadania)"))
        val on = SheetSync.enabled(a)
        if (on) {
            val last = SheetSync.lastSync(a)
            val pend = SheetSync.pendingCount(a)
            val err = SheetSync.lastError(a)
            root.addView(note(
                (if (last > 0) "✓ Ostatnia synchronizacja: " + android.text.format.DateFormat.format("d.MM HH:mm", last) else "Jeszcze nie zsynchronizowano") +
                    (if (pend > 0) " · w kolejce: $pend zmian (wyślę, gdy będzie internet)" else " · wszystko wysłane") +
                    (if (err != null) "\n⚠ $err" else "")))
            root.addView(button("Synchronizuj teraz") {
                Toast.makeText(a, "Synchronizuję…", Toast.LENGTH_SHORT).show()
                Thread {
                    val e = SheetSync.syncNow(a.applicationContext)
                    a.runOnUiThread { Toast.makeText(a, e ?: "Gotowe — arkusz i telefon są zgodne", Toast.LENGTH_LONG).show(); changed() }
                }.start()
            })
            root.addView(button("Skopiuj skrypt jeszcze raz") { copyScript() })
            root.addView(button("Odłącz arkusz") {
                AlertDialog.Builder(a).setTitle("Odłączyć arkusz?").setMessage("Notatki i zadania zostaną w telefonie i w arkuszu, ale przestaną się synchronizować.")
                    .setPositiveButton("Odłącz") { _, _ -> SheetSync.setUrl(a, ""); changed() }.setNegativeButton("Anuluj", null).show()
            })
        } else {
            root.addView(note("Notatki i zadania z telefonu trafią do Twojego arkusza (karty „Zadania” i „Notatki”) i wrócą z niego — także zmiany wpisane w arkuszu. " +
                "Bez internetu wszystko działa normalnie, a zmiany wyślą się później. Szybkie zmiany na kilku urządzeniach nie nadpisują się nawzajem."))
            root.addView(note("1. Utwórz pusty arkusz w Dysku Google.\n2. Rozszerzenia → Apps Script → wklej skrypt (przycisk niżej) → Zapisz.\n" +
                "3. Wdróż → Nowe wdrożenie → Aplikacja internetowa; „Wykonuj jako: Ja”, „Kto ma dostęp: Każdy” → Wdróż → zezwól.\n4. Skopiuj adres aplikacji internetowej i wklej go tutaj."))
            root.addView(button("1) Skopiuj skrypt (z Twoim kluczem)") { copyScript() })
            root.addView(button("2) Wklej adres wdrożenia…") {
                val e = android.widget.EditText(a).apply { hint = "https://script.google.com/macros/s/…/exec"; setSingleLine() }
                val clip = (a.getSystemService(android.content.ClipboardManager::class.java))?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                if (clip.startsWith("https://script.google.com/")) e.setText(clip)
                AlertDialog.Builder(a).setTitle("Adres aplikacji internetowej").setView(LinearLayout(a).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) })
                    .setPositiveButton("Połącz") { _, _ ->
                        val u = e.text.toString().trim()
                        if (!u.startsWith("https://script.google.com/")) { Toast.makeText(a, "To nie wygląda na adres Apps Script (…/exec)", Toast.LENGTH_LONG).show(); return@setPositiveButton }
                        Toast.makeText(a, "Sprawdzam adres…", Toast.LENGTH_SHORT).show()
                        Thread {
                            val err = SheetSync.test(a.applicationContext, u)
                            if (err == null) { SheetSync.setUrl(a.applicationContext, u); SheetSync.syncNow(a.applicationContext) }
                            a.runOnUiThread { Toast.makeText(a, err ?: "Połączono z arkuszem ✓", Toast.LENGTH_LONG).show(); changed() }
                        }.start()
                    }.setNegativeButton("Anuluj", null).show()
            })
        }
    }

    private fun copyScript() {
        val s = SheetSync.script(a)
        a.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("Apps Script", s))
        Toast.makeText(a, "Skrypt skopiowany — wklej go w Apps Script", Toast.LENGTH_LONG).show()
    }

    // ---------- Bluetooth ----------
    fun bluetoothSection(root: LinearLayout) {
        root.addView(header("Baterie Bluetooth"))
        if (!BtBattery.allowed(a)) {
            root.addView(button("Zezwól na „Urządzenia w pobliżu” (słuchawki, zegarek)") {
                if (Build.VERSION.SDK_INT >= 31) a.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), SettingsActivity.REQ_BT)
            })
        } else {
            val d = BtBattery.devices(a)
            root.addView(note(if (d.isEmpty()) "Brak połączonych urządzeń Bluetooth." else d.joinToString("\n") { "${it.name}: " + if (it.level >= 0) "${it.level}%" else "bateria nieznana" }))
        }
        root.addView(note("Słuchawki zwykle podają baterię. Zegarki zależnie od modelu (Wear OS tak; opaski Xiaomi/Amazfit przez swoje aplikacje zwykle nie)."))
    }
}
