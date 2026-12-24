package com.pixelwidget.ui.settings

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.DataSource
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.settings.WidgetMemory
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.data.weather.Locator
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Screen
import com.pixelwidget.system.KeepAliveService
import com.pixelwidget.ui.kit.Form
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.ui.settings.parts.SettingsHost
import com.pixelwidget.ui.settings.parts.SettingsParts
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.WidgetTicker
import com.pixelwidget.widget.tiles.Tools

/**
 * Ustawienia ogólne (przegląd i podstrony) albo ustawienia jednego widgetu z podglądem na żywo.
 * Ekran trzyma tylko stan i cykl życia; treść budują klasy z pakietu [com.pixelwidget.ui.settings.parts].
 */
class SettingsActivity : Activity(), SettingsHost {
    override val activity: Activity get() = this
    override lateinit var cfg: Config
    /** edytowany widget (0 = wygląd domyślny dla nowych widgetów) */
    override var widgetId = 0
        private set
    override var kind: WidgetKind? = null
        private set

    private val parts by lazy { SettingsParts(this) }
    private val form by lazy { Form(this, ::changed) }
    private val ui by lazy { Ui(this) }
    private lateinit var scroll: ScrollView
    /** otwarta podstrona ustawień ogólnych (null = przegląd) */
    override var page: String? = null
        private set
    private var resumedOnce = false
    private val handler = Handler(Looper.getMainLooper())
    private val widgetUpdate = Runnable { Updater.updateAll(this) }

    // ---------- cykl życia ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openWidget()
        // pierwsze otwarcie po aktualizacji aplikacji: przeładuj wszystkie widgety
        try { if (Updater.reloadIfUpdated(this)) Toaster.show(this, "Aplikacja zaktualizowana — widgety przeładowane") } catch (_: Throwable) {}
        when (intent?.getStringExtra(Extra.ASK)) {
            "calendar" -> requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), SettingsHost.REQ_CAL)
            "bluetooth" -> if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), SettingsHost.REQ_BT)
        }
        if (cfg.autoLocation && Locator.allowed(this)) parts.location.detectLocation(false, null)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        // skróty (ekran główny, menu ikony aplikacji): od razu właściwa podstrona
        intent?.getStringExtra(Extra.OPEN)?.let { if (parts.hub.has(it)) page = it }
        scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG) }
        setContentView(if (kind == null) scroll else withPinnedPreview())
        rebuild()
        parts.location.fetchWeather(false)
    }

    /** Ustala, czego dotyczy ekran: nowego widgetu, istniejącego czy ustawień ogólnych. */
    private fun openWidget() {
        val added = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0) ?: 0
        if (added > 0) setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, added))   // dodaj od razu; ustawienia zapisują się na bieżąco
        widgetId = if (added > 0) added else intent?.getIntExtra(Extra.EDIT_ID, 0) ?: 0
        if (widgetId > 0) {
            kind = Widgets.kindOf(this, widgetId)
            WidgetMemory.adopt(this, widgetId, kind)   // nowy widget przejmuje zapamiętane ustawienia swojego rodzaju
        }
        cfg = Config.load(this, widgetId)
    }

    /** Podgląd przyklejony u góry: widać go przy każdej zmianie, a ustawienia przewijają się pod nim. */
    private fun withPinnedPreview(): View {
        val pinned = ui.vbox().apply { setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(6)); setBackgroundColor(Ui.BG); elevation = ui.dp(4).toFloat() }
        parts.preview.livePreviewPart(pinned)
        return ui.vbox().apply { setBackgroundColor(Ui.BG); addView(pinned, ui.lp()); addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f)) }
    }

    override fun onResume() {
        super.onResume()
        if (resumedOnce) { cfg = Config.load(this, widgetId); rebuild(); parts.preview.refreshPreview() }
        resumedOnce = true
        parts.preview.start()
    }

    override fun onPause() {
        parts.preview.stop()
        cfg.save(this, widgetId)
        val app = applicationContext
        Thread { Tools.publishDynamic(app) }.start()
        handler.removeCallbacks(widgetUpdate)
        WidgetTicker.ensureRunning(this)
        super.onPause()
    }

    @Deprecated("Android 13+ też wywołuje")
    override fun onBackPressed() { if (kind == null && page != null) openPage(null) else @Suppress("DEPRECATION") super.onBackPressed() }

    // ---------- SettingsHost ----------

    override fun changed() {
        cfg.save(this, widgetId)
        parts.preview.refreshPreview()
        handler.removeCallbacks(widgetUpdate)
        handler.postDelayed(widgetUpdate, 350)
    }

    override fun openPage(id: String?) { page = id; parts.hub.clearSearch(); rebuild(); scroll.post { scroll.scrollTo(0, 0) } }

    override fun rebuild() {
        val y = scroll.scrollY
        val top = ui.vbox().apply { setPadding(ui.dp(16), ui.dp(20), ui.dp(16), ui.dp(32)) }
        scroll.removeAllViews()
        scroll.addView(top, ViewGroup.LayoutParams(-1, -2))
        val k = kind
        if (k == null) parts.hub.build(top, page) else widgetSettings(top, k)
        scroll.post { scroll.scrollTo(0, y) }
    }

    // ---------- ustawienia jednego widgetu ----------

    private fun widgetSettings(top: LinearLayout, k: WidgetKind) {
        top.addView(form.title("Pixel Widget"))
        val size = getSharedPreferences(Config.PREFS, MODE_PRIVATE).getString("size_$widgetId", null)
        top.addView(form.note("${k.title}: zmiany dotyczą tylko tego widgetu i zapisują się od razu." + (if (size != null) "\nRozmiar na ekranie: $size" else "")))
        val mochi = k == WidgetKind.CLOCK_MOCHI; val clock = mochi || k == WidgetKind.CLOCK
        val w = parts.widget
        if (clock) section(top, "Układ: gdzie jest zegar, pogoda" + (if (mochi) " i Mochi" else ""), true) { w.layoutPart(it, mochi) }
        section(top, "Wygląd: motyw, czcionka, kolory", !clock) { parts.appearance.all(it) }
        if (mochi) {
            section(top, "Co pokazywać", false) { parts.content.showPart(it) }
            section(top, "Mochi i dymek: wygląd i dotyk", false) { w.clockMochiPart(it) }
            section(top, "Dotyk zegara i pogody", false) { w.kindSections(it) }
            section(top, "Mochi mówi (o czym, jak często, internet)", false) { parts.mochi.talkSection(it) }
            section(top, "Szafa Mochi i karmienie", false) { parts.mochi.styleAndCare(it) }
        } else {
            section(top, if (clock) "Dotyk" else if (k.blocks) "Układ i zawartość" else "Zawartość i dotyk", k.blocks) { w.kindSections(it) }
            section(top, "Co pokazywać", false) { parts.content.showPart(it) }
        }
        top.addView(form.button("Ustawienia ogólne (lokalizacja, Mochi, kalendarze, zadania, uprawnienia)") { startActivity(Screen.SETTINGS.intent(this)) }, form.lp(top = 16))
        top.addView(form.button("Gotowe") { finish() }, form.lp(top = 12))
    }

    /** Rozwinięte sekcje (null = jeszcze nie rysowano; wtedy decyduje [section] open). */
    private val openSections = HashMap<String, Boolean>()

    /** Zwijana sekcja: nagłówek z ▸/▾, treść rysowana od razu (szybkie przełączanie). */
    private fun section(parent: LinearLayout, title: String, open: Boolean, fill: (LinearLayout) -> Unit) {
        val body = ui.vbox().apply { setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(8)) }
        val head = ui.text("", 17f, Ui.FG, true).apply {
            minHeight = ui.dp(56); gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(12)); background = ui.touchBg(Ui.CARD, 16)
        }
        fun update() { val o = openSections.getOrPut(title) { open }; head.text = (if (o) "▾  " else "▸  ") + title; body.visibility = if (o) View.VISIBLE else View.GONE }
        head.setOnClickListener { openSections[title] = openSections[title] != true; update() }
        parent.addView(head, form.lp(top = 10)); parent.addView(body)
        fill(body); update()
    }

    // ---------- odpowiedzi systemu ----------

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            TaskRepo.REQ_AUTH -> {
                val ok = resultCode == RESULT_OK && TaskRepo.onAuthResult(this, data)
                Toaster.show(this, if (ok) "Połączono z Google" else "Nie udało się połączyć: ${TaskRepo.lastError(this)}")
                handler.post { rebuild() }
            }
            SettingsHost.REQ_EXPORT, SettingsHost.REQ_IMPORT -> parts.backup.onSyncResult(requestCode, resultCode, data)
            SettingsHost.REQ_FONT -> { data?.data?.takeIf { resultCode == RESULT_OK }?.let { parts.appearance.onFontPicked(it) }; handler.post { rebuild() } }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        DataSource.resetEventCache()
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) when (requestCode) {
            SettingsHost.REQ_NOTIF -> if (cfg.keepAlive) WidgetTicker.startService(this)
            SettingsHost.REQ_LOC -> { cfg.autoLocation = true; parts.location.detectLocation(true, null) }
            SettingsHost.REQ_BGLOC -> Locator.startPassive(this)
            SettingsHost.REQ_BT -> BtBattery.register(applicationContext)
            SettingsHost.REQ_STEPS -> if (cfg.keepAlive) { stopService(Intent(this, KeepAliveService::class.java)); WidgetTicker.startService(this) }
        }
        changed()
        handler.post { rebuild() }
    }
}
