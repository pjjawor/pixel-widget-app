package com.pixelwidget.ui.notif

import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import android.widget.LinearLayout
import com.pixelwidget.data.notif.NotifHistory
import com.pixelwidget.data.notif.NotifOpts
import com.pixelwidget.data.notif.NotifStore
import com.pixelwidget.system.notif.NotifAlert
import com.pixelwidget.ui.kit.AppPicker
import com.pixelwidget.ui.kit.Ui

/** Przejęcie dźwięku aplikacji: wyciszona w systemie, gra za nią Pixel Widget. */
internal object Takeover {
    fun ask(a: NotifActivity, pkg: String) {
        val name = a.label(pkg)
        AlertDialog.Builder(a).setTitle("Przejąć dźwięk: $name?")
            .setMessage("Otworzę ustawienia powiadomień aplikacji $name. Wyłącz tam tylko dźwięk i wibracje, a same powiadomienia zostaw włączone. Na niektórych telefonach dźwięk jest w kategoriach, np. „Wiadomości”.\n\n" +
                "Od tej pory gra Pixel Widget. Jeśli system go ubije, wiadomości z $name przyjdą po cichu — dlatego ustaw mu autostart i baterię „Bez ograniczeń”.")
            .setPositiveButton("Przejmij i otwórz") { _, _ ->
                val o = NotifStore.opts(a); NotifStore.saveOpts(a, o.copy(takeover = o.takeover + pkg)); a.build(true); system(a, pkg)
            }.setNegativeButton("Anuluj", null).show()
    }
    fun system(a: NotifActivity, pkg: String) {
        if (!a.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg))) a.toast("Nie udało się otworzyć ustawień aplikacji")
    }
}

internal class OptionsPart(private val a: NotifActivity) {
    private val ui get() = a.ui
    private val form get() = a.form
    private fun set(f: (NotifOpts) -> NotifOpts) { NotifStore.saveOpts(a, f(NotifStore.opts(a))); a.build(true) }

    fun build(root: LinearLayout) {
        val o = NotifStore.opts(a)
        root.addView(form.switchRow("Reguły powiadomień włączone", o.on) { a.switchOn(it) }, ui.lp(8))

        root.addView(ui.header("Przejęty dźwięk"))
        root.addView(ui.explain("Aplikacje z tej listy wyciszasz w systemie, a gra za nie Pixel Widget. Dopiero wtedy własny dźwięk zastępuje oryginalny, a seria wiadomości gra raz. Jeśli system ubije Pixel Widget, te aplikacje milczą."))
        if (o.takeover.isNotEmpty()) {
            val c = ui.card(8)
            for ((i, p) in o.takeover.sortedBy { a.label(it).lowercase() }.withIndex()) {
                if (i > 0) c.addView(ui.divider())
                c.addView(ui.row("", a.label(p), "dotknij: ustawienia w systemie", null, { Takeover.system(a, p) }).apply {
                    addView(ui.link("Usuń") {
                        set { it.copy(takeover = it.takeover - p) }
                        AlertDialog.Builder(a).setTitle("Włącz dźwięk w systemie").setMessage("Pixel Widget już nie gra za ${a.label(p)}. Włącz jej z powrotem dźwięk w ustawieniach systemu, inaczej będzie cicho.")
                            .setPositiveButton("Otwórz ustawienia") { _, _ -> Takeover.system(a, p) }.setNegativeButton("Później", null).show()
                    })
                })
            }
            root.addView(c, ui.lp(8))
        }
        root.addView(form.button("＋ Dodaj aplikację") { AppPicker.show(a, "Przejmij dźwięk") { p, _ -> Takeover.ask(a, p) } })
        if (o.takeover.isNotEmpty()) {
            root.addView(ui.text("Gdy nie pasuje żadna reguła", 14f, Ui.DIM).apply { setPadding(ui.dp(4), ui.dp(14), 0, 0) })
            root.addView(form.button("Dźwięk: " + NotifAlert.soundName(a, o.sound)) { a.pickSound(o.sound) { s -> NotifStore.saveOpts(a, NotifStore.opts(a).copy(sound = s)) } })
            root.addView(form.choice("Wibracja", NotifAlert.VIBRATIONS, o.vib) { v -> set { it.copy(vib = v) } })
            root.addView(form.choice("Kolejne z tej samej rozmowy", RuleEditor.BURST, o.burst.toString()) { v -> set { it.copy(burst = v.toInt()) } })
        }

        root.addView(ui.header("Historia"))
        root.addView(form.switchRow("Zapisuj historię powiadomień", o.history) { v -> set { it.copy(history = v) } })
        root.addView(ui.hint("Tylko w tym telefonie: nie trafia do kopii zapasowej ani do internetu. Mogą w niej być kody i prywatne rozmowy."))
        if (o.history) root.addView(form.choice("Trzymaj przez", listOf("1" to "1 dzień", "3" to "3 dni", "7" to "7 dni", "30" to "30 dni"), o.keepDays.toString()) { v ->
            Thread { try { NotifHistory.get(a).prune(v.toInt()) } catch (_: Throwable) {} }.start(); set { it.copy(keepDays = v.toInt()) }
        }, ui.lp(8))
        if (o.skip.isNotEmpty()) {
            root.addView(ui.text("Pomijane w historii (dotknij, żeby znów zapisywać)", 14f, Ui.DIM).apply { setPadding(ui.dp(4), ui.dp(12), 0, 0) })
            root.addView(ui.chipRow(*o.skip.sorted().map { p -> ui.chip(a.label(p) + "  ✕", false) { set { it.copy(skip = it.skip - p) } } }.toTypedArray()))
        }
        root.addView(form.button("Wyczyść historię") {
            AlertDialog.Builder(a).setTitle("Wyczyścić historię?").setMessage("Usunie wszystkie zapisane powiadomienia. Tego nie da się cofnąć.")
                .setPositiveButton("Wyczyść") { _, _ -> NotifHistory.get(a).clear(); a.toast("Historia wyczyszczona"); a.build(true) }.setNegativeButton("Anuluj", null).show()
        })
    }
}
