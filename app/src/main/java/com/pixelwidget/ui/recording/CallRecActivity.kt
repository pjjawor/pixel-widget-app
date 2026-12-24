package com.pixelwidget.ui.recording

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.pixelwidget.core.AudioFile
import com.pixelwidget.core.Format
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.recording.Transcriber
import com.pixelwidget.data.settings.Config
import com.pixelwidget.system.recording.CallEngine
import com.pixelwidget.system.recording.CallRec
import com.pixelwidget.system.recording.CallRecPrefs
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.tiles.Tools
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Narzędzie „Nagrywanie rozmów”: konfiguracja trybu pełnego, reguły, autotest i nagrania. */
class CallRecActivity : Activity() {
    private val REQ_PICK = 61

    private lateinit var ui: Ui
    private lateinit var root: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private var engineOk: Boolean? = null
    private var busy: String? = null
    private var testResult: String? = null
    private var wizardOpen = false
    private var optsOpen = false
    private val listener: () -> Unit = { if (!isFinishing) build() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        try { window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG } catch (_: Throwable) {}
        val sv = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(28)) }
        sv.addView(root)
        setContentView(sv)
        optsOpen = intent.getBooleanExtra("settings", false)
        wizardOpen = !CallEngine.paired(this)
        build()
    }

    @Deprecated("startActivityForResult — wystarcza")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.query(uri, arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = (c.getString(0) ?: "").replace('|', ' ').trim(); val num = c.getString(1) ?: ""
                    CallRecPrefs.set(this, "always", CallRecPrefs.always(this) + CallRecPrefs.entry(name, num, "auto"))
                    Toaster.show(this, "Rozmowy z: $name będą zawsze nagrywane")
                    build()
                }
            }
        } catch (_: Throwable) { Toaster.show(this, "Nie udało się odczytać kontaktu") }
    }

    override fun onResume() {
        super.onResume()
        CallRec.addListener(listener)
        checkEngine()
        h.post(tick)
    }

    override fun onPause() {
        super.onPause()
        CallRec.removeListener(listener)
        h.removeCallbacks(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (CallRec.session != null) build()
            h.postDelayed(this, 1000)
        }
    }

    private fun checkEngine() {
        Thread {
            val ok = CallEngine.running(this) && CallEngine.alive(this)
            runOnUiThread { engineOk = ok; if (!isFinishing) build() }
        }.start()
    }

    private fun bg(label: String, work: () -> String?) {
        busy = label
        build()
        Thread {
            val msg = try { work() } catch (t: Throwable) { t.message }
            runOnUiThread { busy = null; if (msg != null) testResult = msg; checkEngine() }
        }.start()
    }

    private fun build() {
        root.removeAllViews()
        val head = ui.hbox()
        head.addView(ImageView(this).apply { setImageBitmap(Tools.icon(this@CallRecActivity, "callrec", Tools.theme(this@CallRecActivity), ui.dp(44), false)) },
            LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
        head.addView(ui.title("Nagrywanie rozmów").apply { setPadding(ui.dp(12), 0, 0, 0) }, ui.weight())
        root.addView(head)
        root.addView(ui.hint("🧪 Funkcja eksperymentalna — w fazie testów, może jeszcze nie działać niezawodnie.", Ui.ACCENT, 13f), ui.lp(6))

        // --- bieżąca rozmowa / nagranie ---
        val s = CallRec.session
        val c = CallRec.call
        if (s != null || c != null) {
            val card = ui.card(16)
            if (s != null) {
                card.addView(ui.text(if (s.paused) "❚❚ Wstrzymane" else "● Nagrywam", 16f, if (s.paused) Ui.DIM else 0xFFFF6B70.toInt(), true))
                card.addView(ui.text(Format.duration(s.recordedMs), 40f, Ui.FG, true).apply { typeface = android.graphics.Typeface.MONOSPACE }, ui.lp(2))
                card.addView(ui.hint(s.call.app + (s.call.number?.let { " · " + (CallRec.contactName(this, it) ?: it) } ?: "") +
                    (if (s.marks.isNotEmpty()) " · znaczniki: ${s.marks.size}" else "")))
                card.addView(levels(s), ui.lp(8))
                val r = ui.hbox()
                r.addView(ui.button(if (s.paused) "▶ Wznów" else "❚❚ Pauza", s.paused) { CallRec.handle(this, if (s.paused) CallRec.ACTION_RESUME else CallRec.ACTION_PAUSE); build() }, ui.weight())
                r.addView(ui.button("🔖") { CallRec.handle(this, CallRec.ACTION_MARK); build() }, LinearLayout.LayoutParams(ui.dp(64), -2).apply { leftMargin = ui.dp(8) })
                r.addView(ui.button("■ Zakończ") { CallRec.handle(this, CallRec.ACTION_STOP); build() }, ui.weight(1f, 8))
                card.addView(r, ui.lp(12))
            } else if (c != null) {
                card.addView(ui.text("Trwa rozmowa: " + c.app, 16f, Ui.FG, true))
                card.addView(ui.button("● Nagrywaj tę rozmowę", true) { CallRec.start(this); build() }, ui.lp(10))
                card.addView(ui.button("🧪 Autotest (w trakcie rozmowy — najdokładniejszy)") { bg("Testuję źródła dźwięku…") { CallRec.selfTest(this) } }, ui.lp(8))
            }
            root.addView(card, ui.lp(14))
        }
        CallRec.lastNote?.let { root.addView(ui.hint("⚠ $it", 0xFFFFC043.toInt()), ui.lp(8)) }

        // --- silnik ---
        root.addView(ui.header("Stan nagrywania"))
        val ec = ui.card(14)
        val paired = CallEngine.paired(this)
        val status = when {
            busy != null -> "⏳ $busy"
            engineOk == true && CallEngine.initState?.startsWith("err") == true -> "⚠ Połączono, ale nie mogę przygotować dźwięku — dotknij „Diagnostyka” i wyślij mi wynik"
            engineOk == true -> "✓ Działa — nagrywam obie strony rozmowy (do restartu telefonu, Wi‑Fi już niepotrzebne)"
            !paired -> "Nie skonfigurowano"
            engineOk == null -> "Sprawdzam…"
            else -> "Nie działa — zwykle po restarcie telefonu"
        }
        ec.addView(ui.text(status, 16f, if (engineOk == true) 0xFF6BD68A.toInt() else Ui.FG, true))
        if (paired && engineOk == false && busy == null) {
            ec.addView(ui.hint((if (CallEngine.canWriteSecure(this)) "Po restarcie wystarczy raz połączyć się z dowolnym Wi‑Fi (może być bez internetu, np. hotspot z drugiego telefonu) — uruchomię się sam. "
                else "Włącz debugowanie bezprzewodowe (potrzebne dowolne Wi‑Fi) i dotknij „Połącz”. ") +
                "Potem Wi‑Fi możesz wyłączyć — nagrywanie działa do następnego restartu."), ui.lp(4))
            ec.addView(ui.button("🔌 Połącz", true) { bg("Łączę…") { if (CallEngine.ensure(this)) "✓ Połączono" else "✗ " + (CallEngine.lastError ?: "Nie udało się") + "\n\nDotknij „Diagnostyka”, żeby zobaczyć, który krok nie działa." } }, ui.lp(8))
        }
        // jedna akcja główna, pozostałe jako lżejsze przyciski obok siebie
        if (paired && busy == null) {
            val r = ui.hbox()
            if (engineOk == false) r.addView(ui.link("⌨ Połącz ręcznie", Ui.FG) { manualConnect() }.apply { background = ui.touchBg(Ui.CARD2, 14) }, ui.weight())
            r.addView(ui.link("🔧 Diagnostyka", Ui.FG) { bg("Sprawdzam po kolei…") { CallEngine.diagnose(this) } }.apply { background = ui.touchBg(Ui.CARD2, 14) }, ui.weight(1f, if (engineOk == false) 8 else 0))
            ec.addView(r, ui.lp(8))
        }
        if (engineOk == true && busy == null) {
            ec.addView(ui.button("🧪 Autotest") { bg("Testuję źródła dźwięku…") { CallRec.selfTest(this) } }, ui.lp(8))
        }
        testResult?.let { ec.addView(ui.text(it, 14f, Ui.DIM), ui.lp(8)) }
        if (paired) ec.addView(ui.link(if (wizardOpen) "▴ Ukryj instrukcję" else "▾ Instrukcja parowania (jeszcze raz)", Ui.ACCENT) { wizardOpen = !wizardOpen; build() }
            .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(6))
        root.addView(ec, ui.lp(6))
        if (wizardOpen) wizard()

        // --- reguły ---
        root.addView(ui.header("Kiedy nagrywać"))
        val mode = CallRecPrefs.mode(this)
        root.addView(ui.segmented(CallRecPrefs.MODES.map { it.second }, CallRecPrefs.MODES.indexOfFirst { it.first == mode }) {
            CallRecPrefs.set(this, "mode", CallRecPrefs.MODES[it].first); ensureBackground(); build()
        }, ui.lp(6))
        root.addView(ui.hint(when (mode) {
            "auto" -> "Każda rozmowa z zaznaczonych źródeł nagrywa się sama."
            "ask" -> "Przy każdej rozmowie powiadomienie „Nagrać rozmowę?” z przyciskiem — i pływający przycisk „Nagraj”."
            else -> "Żadnych pytań przy zwykłych rozmowach. Nagrywam tylko osoby z listy niżej — same albo po jednym pytaniu, jak ustawisz przy osobie. Nagranie kończy się samo razem z rozmową."
        }), ui.lp(4))
        peopleCard()
        val src = ui.card(6)
        src.addView(sw("Rozmowy telefoniczne", CallRecPrefs.phone(this)) { CallRecPrefs.set(this, "src_phone", it) })
        src.addView(sw("WhatsApp", CallRecPrefs.whatsapp(this)) { CallRecPrefs.set(this, "src_whatsapp", it) })
        src.addView(sw("Messenger", CallRecPrefs.messenger(this)) { CallRecPrefs.set(this, "src_messenger", it) })
        src.addView(sw("Inne komunikatory (Telegram, Signal, Meet, Teams…)", CallRecPrefs.otherVoip(this)) { CallRecPrefs.set(this, "src_other", it) })
        src.addView(sw("Rozmowy w przeglądarce (Meet, Messenger w Chrome) — uwaga: także dyktowanie głosem", CallRecPrefs.browsers(this)) { CallRecPrefs.set(this, "src_browser", it) })
        root.addView(src, ui.lp(8))

        // --- ustawienia ---
        root.addView(ui.link((if (optsOpen) "▴ " else "▾ ") + "Ustawienia: " + AudioFile.FORMATS.first { it.first == CallRecPrefs.format(this) }.second.substringBefore(" (") +
            (if (CallRecPrefs.split(this)) " · osobne kanały" else "") +
            CallRecPrefs.KEEP.firstOrNull { it.first == CallRecPrefs.keepDays(this) && it.first > 0 }?.let { " · usuwaj po ${it.second}" }.orEmpty(), Ui.ACCENT) { optsOpen = !optsOpen; build() }
            .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(12))
        if (optsOpen) options()

        recordings()
    }

    private fun levels(s: CallRec.Session): LinearLayout {
        val box = ui.vbox()
        fun bar(label: String, v: Int) {
            val r = ui.hbox()
            r.addView(ui.text(label, 12f, Ui.DIM), LinearLayout.LayoutParams(ui.dp(84), -2))
            val w = (v.coerceIn(0, 12000) / 12000f)
            val track = LinearLayout(this).apply { background = ui.rounded(Ui.CARD2, 4) }
            track.addView(android.view.View(this).apply { background = ui.rounded(Ui.ACCENT, 4) }, LinearLayout.LayoutParams(0, ui.dp(6), w.coerceAtLeast(0.01f)))
            track.addView(android.view.View(this), LinearLayout.LayoutParams(0, ui.dp(6), (1f - w).coerceAtLeast(0.01f)))
            r.addView(track, ui.weight())
            box.addView(r, ui.lp(3))
        }
        bar("Ty / rozmowa", s.levelL)
        if (s.call.kind == "voip" || CallRecPrefs.gsmStrategy(this) == "updown") bar("Rozmówca", s.levelR)
        return box
    }

    /** Wybrane osoby: każda z trybem „nagrywaj sam” albo „zapytaj”. Działa w każdym trybie (także „Tylko wybrane osoby”). */
    private fun peopleCard() {
        val always = CallRecPrefs.always(this)
        val c = ui.card(12)
        c.addView(ui.text("📌 Wybrane osoby" + if (always.isNotEmpty()) " (${always.size})" else "", 16f, Ui.FG, true))
        c.addView(ui.hint("Dotknij osoby, żeby przełączyć: ⏺ nagrywaj sam / ❓ zapytaj (powiadomienie „osoba z Twojej listy — nagrać?”). Telefon — po numerze; WhatsApp/Messenger — po nazwie z powiadomienia połączenia."), ui.lp(2))
        for (e in always.sortedBy { CallRecPrefs.entryName(it).lowercase() }) {
            val name = CallRecPrefs.entryName(e); val num = CallRecPrefs.entryNumber(e); val mode = CallRecPrefs.entryMode(e)
            c.addView(ui.row(if (mode == "auto") "⏺" else "❓", name.ifEmpty { num },
                listOfNotNull(num.takeIf { name.isNotEmpty() && it.isNotEmpty() }, if (mode == "auto") "nagrywam sam" else "zapytam").joinToString(" · "), "⇄",
                {
                    CallRecPrefs.set(this, "always", always - e + CallRecPrefs.entry(name, num, if (mode == "auto") "ask" else "auto")); build()
                },
                {
                    AlertDialog.Builder(this).setTitle("Usunąć z listy?").setMessage(name.ifEmpty { num })
                        .setPositiveButton("Usuń") { _, _ -> CallRecPrefs.set(this, "always", always - e); build() }.setNegativeButton("Anuluj", null).show()
                }))
        }
        if (always.isNotEmpty()) c.addView(ui.hint("Przytrzymaj osobę, żeby ją usunąć."), ui.lp(2))
        val ab = ui.hbox()
        ab.addView(ui.button("👤 Z kontaktów", true) {
            try { startActivityForResult(Intent(Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI), REQ_PICK) }
            catch (_: Throwable) { Toaster.show(this, "Brak aplikacji kontaktów") }
        }, ui.weight())
        ab.addView(ui.button("+ Numer lub nazwa") {
            val n = EditText(this).apply { hint = "Nazwa (jak w kontaktach / WhatsAppie)" }
            val e = EditText(this).apply { hint = "Numer (opcjonalnie)"; inputType = android.text.InputType.TYPE_CLASS_PHONE }
            val ask = Switch(this).apply { text = "Zapytaj zamiast nagrywać od razu"; isChecked = false }
            AlertDialog.Builder(this).setTitle("Wybrana osoba")
                .setView(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0); addView(n, LinearLayout.LayoutParams(-1, -2)); addView(e, LinearLayout.LayoutParams(-1, -2)); addView(ask, LinearLayout.LayoutParams(-1, -2)) })
                .setPositiveButton("Dodaj") { _, _ ->
                    val nm = n.text.toString().trim(); val v = e.text.toString().trim()
                    if (nm.isNotEmpty() || v.isNotEmpty()) { CallRecPrefs.set(this, "always", always + CallRecPrefs.entry(nm, v, if (ask.isChecked) "ask" else "auto")); build() }
                }.setNegativeButton("Anuluj", null).show()
        }, ui.weight(1f, 8))
        c.addView(ab, ui.lp(8))
        if (always.isNotEmpty() && NotificationAccess.declared(this) && !NotificationAccess.allowed(this)) c.addView(ui.button("🔔 Włącz dostęp do powiadomień (nazwy w komunikatorach)") {
            try { startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) } catch (_: Throwable) {}
        }, ui.lp(6))
        // po restarcie: Wi‑Fi
        c.addView(ui.divider(), ui.lp(10))
        c.addView(ui.hint("Po restarcie telefonu aplikacja uruchomi nagrywanie sama, gdy telefon połączy się z dowolnym Wi‑Fi — bez dodatkowych powiadomień."), ui.lp(2))
        c.addView(sw("Potem wyłącz Wi‑Fi z powrotem (jeśli było wyłączone)", CallRecPrefs.wifiOffAfter(this)) { CallRecPrefs.set(this, "wifiOffAfter", it) })
        c.addView(ui.hint("Android nie pozwala aplikacjom samodzielnie włączać Wi‑Fi — dostaniesz powiadomienie z jednym przyciskiem."), ui.lp(2))
        root.addView(c, ui.lp(10))
    }

    /** Gdy automatyczne wykrywanie portu nie działa: „Debugowanie bezprzewodowe” → „Adres IP i port”. */
    private fun manualConnect() {
        val e = EditText(this).apply { hint = "np. 192.168.1.23:41567"; inputType = android.text.InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(this).setTitle("Adres IP i port")
            .setMessage("Opcje programisty → Debugowanie bezprzewodowe → „Adres IP i port” (u góry ekranu). Przepisz go tutaj.")
            .setView(LinearLayout(this).apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton("Połącz") { _, _ ->
                val t = e.text.toString().trim()
                val host = t.substringBeforeLast(':').ifEmpty { "127.0.0.1" }
                val port = t.substringAfterLast(':').toIntOrNull()
                if (port == null) { Toaster.show(this, "Wpisz adres w formie IP:port"); return@setPositiveButton }
                bg("Łączę z $host:$port…") {
                    if (CallEngine.connectManual(this, host, port) && CallEngine.startDaemon(this)) "✓ Połączono i uruchomiono" else "✗ " + (CallEngine.lastError ?: "Nie udało się")
                }
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun sw(t: String, v: Boolean, f: (Boolean) -> Unit) = Switch(this).apply {
        text = t; isChecked = v; setTextColor(Ui.FG); textSize = 15f
        setPadding(ui.dp(8), ui.dp(10), ui.dp(8), ui.dp(10))
        setOnCheckedChangeListener { _, ch -> f(ch) }
    }

    /** Nagrywanie działa w tle tylko z usługą w tle (i stanem telefonu). */
    private fun ensureBackground() {
        val cfg = Config.load(this)
        if (!cfg.keepAlive) { cfg.keepAlive = true; cfg.saveGlobal(this) }
        try { Updater.ensureRunning(this) } catch (_: Throwable) {}
        val need = ArrayList<String>()
        if (checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) need += android.Manifest.permission.READ_PHONE_STATE
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need += android.Manifest.permission.POST_NOTIFICATIONS
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 51)
    }

    private fun step(n: Int, title: String, text: String, done: Boolean = false, action: Pair<String, () -> Unit>? = null) {
        val c = ui.card(14)
        val r = ui.hbox()
        r.addView(TextView(this).apply {
            this.text = if (done) "✓" else "$n"; textSize = 15f; gravity = Gravity.CENTER
            setTextColor(if (done) 0xFF0E1A12.toInt() else Ui.ON_ACCENT)
            background = ui.rounded(if (done) 0xFF6BD68A.toInt() else Ui.ACCENT, 14)
        }, LinearLayout.LayoutParams(ui.dp(28), ui.dp(28)))
        r.addView(ui.text(title, 16f, Ui.FG, true).apply { setPadding(ui.dp(10), 0, 0, 0) }, ui.weight())
        c.addView(r)
        c.addView(ui.text(text, 14f, Ui.DIM), ui.lp(6))
        if (action != null) c.addView(ui.button(action.first) { action.second() }, ui.lp(8))
        root.addView(c, ui.lp(6))
    }

    private fun devOn() = try { Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1 } catch (_: Throwable) { false }

    private fun wizard() {
        val xiaomi = Build.MANUFACTURER.equals("Xiaomi", true)
        root.addView(ui.explain(
            "Jednorazowa konfiguracja (ok. 2 minuty). Telefon pozwala nagrywać dźwięk rozmowy tylko narzędziom systemowym — " +
                "aplikacja uruchamia więc mały proces pomocniczy przez debugowanie bezprzewodowe (bez komputera, bez roota). " +
                "Po restarcie telefonu łączy się sama, gdy jesteś w sieci Wi‑Fi."
        ), ui.lp(8))
        step(1, "Włącz opcje programisty", if (xiaomi) "Ustawienia → O telefonie → dotknij 7 razy „Wersja systemu HyperOS”." else "Ustawienia → Informacje o telefonie → dotknij 7 razy „Numer kompilacji”.",
            devOn(), "Otwórz „O telefonie”" to { try { startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) } catch (_: Throwable) {} })
        if (xiaomi) step(2, "Xiaomi: dodatkowy przełącznik",
            "Opcje programisty → włącz „Debugowanie USB” oraz „Debugowanie USB (ustawienia zabezpieczeń)”. Ten drugi wymaga konta Xiaomi i karty SIM — bez niego aplikacja nie uruchomi procesu pomocniczego.",
            false, "Otwórz opcje programisty" to { openDev() })
        step(if (xiaomi) 3 else 2, "Włącz debugowanie bezprzewodowe",
            "Opcje programisty → „Debugowanie bezprzewodowe” → Włącz (telefon musi być w sieci Wi‑Fi). Potem dotknij „Paruj urządzenie za pomocą kodu parowania”.",
            false, "Otwórz opcje programisty" to { openDev() })
        step(if (xiaomi) 4 else 3, "Wpisz kod w powiadomieniu",
            "Najpierw dotknij przycisku poniżej, potem wróć do okna parowania. Pojawi się powiadomienie „Wpisz kod parowania” — wpisz w nim 6 cyfr z ekranu (nie wychodząc z ustawień).",
            CallEngine.paired(this), "Czekaj na kod parowania" to {
                ensureBackground()
                CallEngine.startPairing(this)
                Toaster.show(this, "Teraz otwórz parowanie w ustawieniach — powiadomienie poprosi o kod")
                openDev()
            })
        step(if (xiaomi) 5 else 4, "Autotest", "Zadzwoń np. na pocztę głosową, otwórz to narzędzie i dotknij „Autotest” — sprawdzę, czy słychać obie strony, i dobiorę najlepsze ustawienie dla Twojego telefonu.",
            CallRecPrefs.gsmStrategy(this) != "call" || getSharedPreferences("pixelwidget_callrec", MODE_PRIVATE).contains("tested"))
        root.addView(ui.hint("Uprawnienia, które aplikacja nada sobie przez debugowanie: odczyt stanu telefonu (wykrycie rozmowy), zapis ustawień systemowych (żeby po restarcie sama włączyła debugowanie bezprzewodowe). Wyłączenie opcji programisty wyłącza tryb pełny."), ui.lp(6))
    }

    private fun openDev() {
        try { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) } catch (_: Throwable) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Throwable) {}
        }
    }

    private fun options() {
        val c = ui.card(14)
        c.addView(ui.text("Format pliku", 14f, Ui.DIM))
        c.addView(ui.segmented(AudioFile.FORMATS.map { it.second.substringBefore(" (") }, AudioFile.FORMATS.indexOfFirst { it.first == CallRecPrefs.format(this) }) {
            CallRecPrefs.set(this, "format", AudioFile.FORMATS[it].first); build()
        }, ui.lp(6))
        c.addView(ui.hint("M4A otwiera się wszędzie (także na Macu i iPhonie). Opus — najmniejsze pliki. WAV — bez kompresji, do obróbki."), ui.lp(4))
        c.addView(sw("Osobne kanały: Ty (lewy) / rozmówca (prawy)", CallRecPrefs.split(this)) { CallRecPrefs.set(this, "split", it) }, ui.lp(8))
        c.addView(sw("Po rozmowie zamień na tekst (w tle; przy osobnych kanałach — z podziałem Ty / rozmówca)", CallRecPrefs.autoText(this)) { CallRecPrefs.set(this, "autoText", it) })
        c.addView(sw("Pływający przycisk podczas rozmowy (dotknij: nagraj/pauza, przytrzymaj: zakończ)", CallRecPrefs.bubble(this)) {
            CallRecPrefs.set(this, "bubble", it)
            if (it && !Settings.canDrawOverlays(this)) try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) } catch (_: Throwable) {}
        })
        c.addView(ui.text("Usuwaj stare nagrania", 14f, Ui.DIM), ui.lp(10))
        c.addView(ui.segmented(CallRecPrefs.KEEP.map { it.second }, CallRecPrefs.KEEP.indexOfFirst { it.first == CallRecPrefs.keepDays(this) }.coerceAtLeast(0)) {
            CallRecPrefs.set(this, "keep", CallRecPrefs.KEEP[it].first); build()
        }, ui.lp(6))
        val hasContacts = checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val hasLog = checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts || !hasLog) c.addView(ui.button("👤 Nazwy kontaktów w nazwach plików") {
            requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS, android.Manifest.permission.READ_CALL_LOG), 52)
        }, ui.lp(10))
        val skip = CallRecPrefs.skipContacts(this)
        c.addView(ui.text("Nie nagrywaj numerów" + if (skip.isNotEmpty()) " (${skip.size})" else "", 14f, Ui.DIM), ui.lp(10))
        for (n in skip) c.addView(ui.row("", n, null, "✕", { CallRecPrefs.set(this, "skip", skip - n); build() }))
        c.addView(ui.button("+ Dodaj numer") {
            val e = EditText(this).apply { hint = "np. 600 100 200"; inputType = android.text.InputType.TYPE_CLASS_PHONE }
            AlertDialog.Builder(this).setTitle("Nie nagrywaj rozmów z numerem").setView(LinearLayout(this).apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) })
                .setPositiveButton("Dodaj") { _, _ -> val v = e.text.toString().trim(); if (v.isNotEmpty()) { CallRecPrefs.set(this, "skip", skip + v); build() } }
                .setNegativeButton("Anuluj", null).show()
        }, ui.lp(6))
        root.addView(c, ui.lp(6))
    }

    private fun recordings() {
        root.addView(ui.header("Nagrania"))
        val box = ui.vbox()
        root.addView(box)
        Thread {
            val items = AudioFile.list(this, CallRec.FOLDER)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (items.isEmpty()) { box.addView(ui.hint("Jeszcze nic nie nagrano. Pliki trafiają do: Nagrania/PixelWidget/Rozmowy.")); return@runOnUiThread }
                val c = ui.card(6)
                val df = SimpleDateFormat("d MMM, HH:mm", Locale("pl"))
                for ((i, it) in items.withIndex()) {
                    if (i > 0) c.addView(ui.divider())
                    val meta = CallRecPrefs.meta(this, it.name)
                    val marks = meta?.optJSONArray("marks")?.let { a -> (0 until a.length()).map { k -> a.optLong(k) } }.orEmpty()
                    val sub = df.format(Date(it.date)) + (if (it.durMs > 0) " · " + Format.duration(it.durMs) else "") + " · %.1f MB".format(it.size / 1_048_576.0) +
                        (if (marks.isNotEmpty()) " · 🔖 " + marks.joinToString(", ") { s -> "%d:%02d".format(s / 60, s % 60) } else "") +
                        (meta?.optString("note")?.takeIf { n -> n.isNotEmpty() }?.let { n -> "\n⚠ $n" } ?: "") +
                        RecordingsUi.meta(it.name, Transcriber.get(this, it.name))
                    c.addView(ui.row(if (meta?.optString("kind") == "voip") "💬" else "📞", it.name.substringBeforeLast('.'), sub, "▶", { play(it) }, { itemMenu(it) }))
                }
                box.addView(c)
                box.addView(ui.hint("Przytrzymaj nagranie: zamień na tekst, udostępnij albo usuń. Szukanie we wszystkich tekstach: Dyktafon → 🔍."), ui.lp(4))
            }
        }.start()
    }

    private fun play(it: AudioFile.Item) {
        val mime = when { it.name.endsWith(".ogg") -> "audio/ogg"; it.name.endsWith(".wav") -> "audio/wav"; else -> "audio/mp4" }
        try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (_: Throwable) { Toaster.show(this, "Brak odtwarzacza") }
    }

    private fun itemMenu(it: AudioFile.Item) {
        val tx = Transcriber.get(this, it.name)
        val items = arrayListOf("Odtwórz", "Udostępnij", "Usuń", if (tx == null) "Zamień na tekst" else "Zamień na tekst jeszcze raz")
        if (tx != null) items += "Pokaż tekst"
        AlertDialog.Builder(this).setTitle(it.name)
            .setItems(items.toTypedArray()) { _, w ->
                when (w) {
                    3 -> Thread {
                        val two = Transcriber.channels(this, it.uri) == 2
                        runOnUiThread { TranscribeUi.transcribe(this, it.uri, it.name, two) { build() } }
                    }.start()
                    4 -> if (tx != null) TranscribeUi.show(this, it.name, tx)
                    0 -> play(it)
                    1 -> try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/*").putExtra(Intent.EXTRA_STREAM, it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Udostępnij nagranie")) } catch (_: Throwable) {}
                    2 -> AlertDialog.Builder(this).setTitle("Usunąć nagranie?").setMessage(it.name)
                        .setPositiveButton("Usuń") { _, _ -> AudioFile.delete(this, it.uri); build() }.setNegativeButton("Anuluj", null).show()
                }
            }.show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        build()
    }
}
