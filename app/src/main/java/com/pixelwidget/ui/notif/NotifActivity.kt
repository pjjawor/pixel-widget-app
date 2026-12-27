package com.pixelwidget.ui.notif

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.notif.NotifRule
import com.pixelwidget.data.notif.NotifStore
import com.pixelwidget.system.notif.NotifAlert
import com.pixelwidget.system.notif.NotifParser
import com.pixelwidget.system.notif.NotifRunner
import com.pixelwidget.ui.kit.Form
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.tiles.Tools

/** Reguły powiadomień: lista reguł, edytor, historia, opcje. */
class NotifActivity : Activity() {
    internal lateinit var ui: Ui
    internal lateinit var form: Form
    internal lateinit var root: LinearLayout
    private lateinit var sv: ScrollView
    private var tab = 0
    /** otwarty edytor (null = zakładki) */
    internal var editor: RuleEditor? = null
    private val history by lazy { HistoryPart(this) }
    private val options by lazy { OptionsPart(this) }
    private val main = Handler(Looper.getMainLooper())
    private var picked: ((String) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this); form = Form(this)
        try { window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG } catch (_: Throwable) {}
        sv = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(28)); isFocusableInTouchMode = true }
        sv.addView(root); setContentView(sv)
        tab = (savedInstanceState?.getInt("tab") ?: intent.getIntExtra("tab", 0)).coerceIn(0, 2)
        // szkic reguły przetrwa zamknięcie ekranu w tle (np. gdy system odzyskuje pamięć w czasie wyboru dźwięku)
        savedInstanceState?.getString("draft")?.let { s -> NotifRule.list(s).firstOrNull()?.let { editor = RuleEditor(this, it, savedInstanceState.getBoolean("isNew")) } }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out); out.putInt("tab", tab)
        editor?.let { out.putString("draft", NotifRule.json(listOf(it.r))); out.putBoolean("isNew", it.isNew) }
    }

    override fun onResume() { super.onResume(); if (NotificationAccess.allowed(this) && NotificationAccess.instance == null) rebind(); build(true) }
    override fun onPause() { super.onPause(); NotifAlert.stop() }
    override fun onDestroy() { main.removeCallbacksAndMessages(null); super.onDestroy() }

    internal fun later(ms: Long, f: () -> Unit) { main.postDelayed({ if (!isDestroyed) f() }, ms) }
    internal fun label(pkg: String) = NotifParser.label(this, pkg)
    internal fun toast(t: String) = Toaster.show(this, t)
    internal fun open(i: Intent): Boolean = try { startActivity(i); true } catch (_: Throwable) { false }

    /** Rysuje ekran od nowa; [keepScroll] — zostaje w tym samym miejscu (zmiana jednej opcji). */
    internal fun build(keepScroll: Boolean = false) {
        val y = sv.scrollY
        root.removeAllViews()
        editor?.let { it.build(root) } ?: run {
            val head = ui.hbox()
            head.addView(ImageView(this).apply { setImageBitmap(Tools.icon(this@NotifActivity, "notif", Tools.theme(this@NotifActivity), ui.dp(44), false)) }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
            head.addView(ui.title("Reguły powiadomień").apply { textSize = 22f; setPadding(ui.dp(12), 0, 0, 0) }, ui.weight())
            root.addView(head)
            status()
            root.addView(ui.segmented(listOf("Reguły", "Historia", "Opcje"), tab) { tab = it; build() }, ui.lp(12))
            when (tab) { 0 -> rules(); 1 -> history.build(root); else -> options.build(root) }
        }
        sv.post { sv.scrollTo(0, if (keepScroll) y else 0) }
    }

    internal fun edit(r: NotifRule, isNew: Boolean) { editor = RuleEditor(this, r, isNew); build() }
    internal fun closeEditor(toTab: Int = tab) { editor = null; tab = toTab; NotifAlert.stop(); build() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val e = editor
        @Suppress("DEPRECATION")
        when {
            e == null -> super.onBackPressed()
            !e.changed -> closeEditor()
            else -> AlertDialog.Builder(this).setTitle("Odrzucić zmiany?").setPositiveButton("Odrzuć") { _, _ -> closeEditor() }.setNegativeButton("Wróć do reguły", null).show()
        }
    }

    // ---------- stan ----------

    private fun rebind() { try { NotificationListenerService.requestRebind(NotificationAccess.component(this)) } catch (_: Throwable) {} }

    private fun status() {
        fun box(text: String, sub: String?, color: Int, button: String? = null, onClick: () -> Unit = {}) {
            val c = ui.card(12)
            c.addView(ui.text(text, 16f, color, true))
            if (sub != null) c.addView(ui.hint(sub).apply { setPadding(0, ui.dp(4), 0, ui.dp(4)) })
            if (button != null) c.addView(ui.button(button, true, onClick), ui.lp(8).apply { bottomMargin = ui.dp(6) })
            root.addView(c, ui.lp(12))
        }
        val on = NotifStore.opts(this).on
        when {
            !NotificationAccess.declared(this) -> box("Potrzebna wersja pełna", "Ta wersja aplikacji nie ma dostępu do powiadomień. Pobierz plik PixelWidget-pelna.apk i zainstaluj na wierzch — ustawienia i widgety zostaną. Na czas instalacji wyłącz skanowanie w Play Protect (opis na stronie).", Ui.ORANGE, "Otwórz stronę z wersją pełną") {
                if (!open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/pjjawor/pixel-widget-app/releases/tag/latest")))) toast("Brak przeglądarki")
            }
            !NotificationAccess.allowed(this) -> box("Brakuje dostępu do powiadomień", "Znajdź na liście „Pixel Widget” i włącz. Jeśli przełącznik jest szary: Informacje o aplikacji → ⋮ → „Zezwól na ustawienia z ograniczeniami”.", Ui.ORANGE, "Włącz dostęp") { openAccess() }
            !on -> box("Reguły są wyłączone", "Po włączeniu działają reguły i zapisuje się historia — tylko w tym telefonie.", Ui.FG, "Włącz reguły powiadomień") { switchOn(true) }
            NotificationAccess.instance == null -> box("Łączę z powiadomieniami…", "Jeśli to nie znika, wyłącz i włącz dostęp do powiadomień dla Pixel Widget.", Ui.ORANGE, "Sprawdź jeszcze raz") { rebind(); later(1500) { build() } }
            else -> {
                val n = NotifStore.rules(this).count { it.on }
                val left = NotifStore.reminders(this).size
                box("✓ Działa", "Włączone reguły: $n" + if (left > 0) " · czekające przypomnienia: $left" else "", Ui.GREEN)
            }
        }
    }

    private fun openAccess() {
        val detail = if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, NotificationAccess.component(this).flattenToString()) else null
        if (detail != null && open(detail)) return
        if (!open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    internal fun switchOn(on: Boolean) { NotifStore.saveOpts(this, NotifStore.opts(this).copy(on = on)); NotifRunner.switched(this, on); build() }

    // ---------- lista reguł ----------

    private fun rules() {
        val list = NotifStore.rules(this)
        root.addView(ui.button("＋ Nowa reguła", true) { newRule() }, ui.lp(12))
        if (list.isEmpty()) {
            root.addView(ui.hint("Najłatwiej zacząć od historii: dotknij powiadomienia i wybierz „Utwórz regułę”. Aplikacja i osoba wpiszą się same."), ui.lp(8))
            return
        }
        if (list.size > 1) root.addView(ui.hint("Działa pierwsza pasująca reguła od góry. Ważniejsze przesuń wyżej."), ui.lp(6))
        for ((i, r) in list.withIndex()) {
            val c = ui.card(12)
            val top = ui.hbox()
            val text = ui.vbox().apply { setPadding(0, 0, ui.dp(8), 0) }
            text.addView(ui.text(r.title(::label), 16f, if (r.on) Ui.FG else Ui.DIM, true, lines = 2))
            text.addView(ui.text(r.conditions(::label), 13f, Ui.DIM, lines = 3))
            text.addView(ui.text("→ " + r.actions(), 14f, if (r.on) Ui.ACCENT else Ui.DIM, lines = 3), ui.lp(4))
            top.addView(text, ui.weight())
            top.addView(android.widget.Switch(this).apply {
                isChecked = r.on; minHeight = ui.dp(48); minWidth = ui.dp(52); contentDescription = "Włączona: " + r.title(::label)
                setOnCheckedChangeListener { _, v -> NotifStore.rule(this@NotifActivity, r.id)?.let { NotifStore.save(this@NotifActivity, it.copy(on = v)) }; build(true) }
            })
            c.addView(top)
            val row = ui.hbox()
            row.addView(ui.link("Edytuj") { edit(r, false) })
            row.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f))
            fun arrow(sign: String, by: Int, what: String) = row.addView(ui.link(sign, if (i + by in list.indices) Ui.ACCENT else Ui.LINE) { if (i + by in list.indices) { NotifStore.move(this, r.id, by); build(true) } }.apply { textSize = 18f; contentDescription = "$what: " + r.title(::label) })
            if (list.size > 1) { arrow("↑", -1, "Wyżej"); arrow("↓", 1, "Niżej") }
            c.addView(row)
            c.background = ui.touchBg(Ui.CARD, 16); c.setOnClickListener { edit(r, false) }
            root.addView(c, ui.lp(10))
        }
    }

    private fun newRule() {
        val t = listOf(
            "Własny dźwięk dla osoby" to NotifRule(alert = NotifRule.OWN),
            "Ukryj reklamy" to NotifRule(name = "Reklamy", words = "promocja, rabat, wyprzedaż, zniżka, kod rabatowy", hide = true),
            "Przypominaj, aż przeczytam" to NotifRule(alert = NotifRule.OWN, remindMin = 5, remindMax = 5),
            "Czytaj na słuchawkach" to NotifRule(speak = "headphones"),
            "Odpowiedz, że nie mogę rozmawiać" to NotifRule(name = "Zajęty", reply = "Teraz nie mogę, odezwę się później."),
            "Cicho w nocy" to NotifRule(name = "Noc", from = 22 * 60, to = 7 * 60, alert = NotifRule.SILENT),
            "Pusta reguła" to NotifRule(),
        )
        AlertDialog.Builder(this).setTitle("Nowa reguła").setItems(t.map { it.first }.toTypedArray()) { _, i -> edit(t[i].second.copy(id = NotifRule().id), true) }.show()
    }

    // ---------- wybór dźwięku ----------

    internal fun pickSound(current: String, done: (String) -> Unit) {
        picked = done
        val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION).putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Dźwięk powiadomienia")
            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true).putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, when (current) { "" -> DEFAULT; NotifRule.NO_SOUND -> null; else -> Uri.parse(current) })
        @Suppress("DEPRECATION")
        try { startActivityForResult(i, 81) } catch (_: Throwable) { toast("Telefon nie ma okna wyboru dźwięku") }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(code, result, data)
        if (code != 81 || result != RESULT_OK) return
        @Suppress("DEPRECATION") val u = data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        val s = when (u) { null -> NotifRule.NO_SOUND; DEFAULT -> ""; else -> u.toString() }
        // po odtworzeniu ekranu (system zamknął go w tle) dźwięk trafia do szkicu w edytorze
        picked?.invoke(s) ?: editor?.let { it.r = it.r.copy(sound = s) }
        picked = null
    }

    private companion object { val DEFAULT: Uri = Settings.System.DEFAULT_NOTIFICATION_URI }
}
