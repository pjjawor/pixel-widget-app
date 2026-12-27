package com.pixelwidget.ui.notif

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import com.pixelwidget.core.Format
import com.pixelwidget.data.notif.NotifEngine
import com.pixelwidget.data.notif.NotifHistory
import com.pixelwidget.data.notif.NotifRule
import com.pixelwidget.data.notif.NotifStore
import com.pixelwidget.system.notif.NotifAlert
import com.pixelwidget.ui.kit.AppPicker
import com.pixelwidget.ui.kit.Ui

/** Edytor jednej reguły. Zmiany są w szkicu [r]; do działających reguł trafiają dopiero po „Zapisz”. */
internal class RuleEditor(private val a: NotifActivity, start: NotifRule, val isNew: Boolean) {
    var r: NotifRule = start
    private val original = start
    val changed: Boolean get() = r != original
    private val ui get() = a.ui
    private val form get() = a.form
    private lateinit var root: LinearLayout
    private lateinit var preview: LinearLayout
    private val recent by lazy { try { NotifHistory.get(a).search(limit = 200) } catch (_: Throwable) { emptyList() } }

    private fun set(n: NotifRule) { r = n; a.build(true) }

    fun build(to: LinearLayout) {
        root = to
        val bar = ui.hbox()
        @Suppress("DEPRECATION")
        bar.addView(ui.link("←", Ui.FG) { a.onBackPressed() }.apply { textSize = 24f; contentDescription = "Wstecz" }, LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)))
        bar.addView(ui.title(if (isNew) "Nowa reguła" else "Edycja reguły").apply { textSize = 22f; setPadding(ui.dp(6), 0, 0, 0) }, ui.weight())
        root.addView(bar)

        root.addView(ui.header("Kiedy"))
        apps()
        text("Osoba lub grupa", "np. Ania, Rodzina", r.person) { r = r.copy(person = it) }
        text("Zawiera słowo", "np. faktura, awaria", r.words) { r = r.copy(words = it) }
        text("Nie zawiera słowa", "np. reklama", r.notWords) { r = r.copy(notWords = it) }
        root.addView(ui.hint("Kilka osób lub słów oddziel przecinkami — wystarczy jedno. Wielkość liter i polskie znaki nie mają znaczenia. Puste pole nic nie ogranicza."), ui.lp(2))
        time()
        preview = ui.vbox(); root.addView(preview, ui.lp(10)); showPreview()

        root.addView(ui.header("Co zrobić"))
        root.addView(form.switchRow("Ukryj powiadomienie", r.hide) { set(r.copy(hide = it)) })
        if (r.hide) root.addView(ui.hint("Znika z paska od razu, ale zostaje w historii. Aplikacja może zdążyć zagrać swój dźwięk."))
        else { sound(); rest() }
        reply()

        root.addView(ui.header("Nazwa"))
        text(null, r.title(a::label), r.name) { r = r.copy(name = it) }
        root.addView(ui.button("Zapisz", true) { save() }, ui.lp(20))
        if (!isNew) root.addView(ui.button("Usuń regułę") {
            AlertDialog.Builder(a).setTitle("Usunąć regułę?").setMessage(original.title(a::label)).setPositiveButton("Usuń") { _, _ -> NotifStore.delete(a, r.id); a.closeEditor(0) }.setNegativeButton("Anuluj", null).show()
        }, ui.lp(8))
    }

    private fun save() {
        val clean = r.copy(name = r.name.trim(), person = r.person.trim(), words = r.words.trim(), notWords = r.notWords.trim(), reply = r.reply.trim())
        clean.problem()?.let { AlertDialog.Builder(a).setTitle("Popraw regułę").setMessage(it).setPositiveButton("OK", null).show(); return }
        NotifStore.save(a, clean); a.closeEditor(0)
        a.toast(if (clean.isException) "Zapisano wyjątek: pasujące powiadomienia zostają bez zmian" else if (NotifStore.opts(a).on) "Zapisano — reguła już działa" else "Zapisano. Włącz jeszcze reguły na górze ekranu")
    }

    private fun text(label: String?, hint: String, value: String, set: (String) -> Unit): EditText {
        if (label != null) root.addView(ui.text(label, 14f, Ui.DIM).apply { setPadding(ui.dp(4), ui.dp(10), 0, ui.dp(4)) })
        val f = ui.field(hint, value)
        f.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { set(s?.toString() ?: ""); if (::preview.isInitialized) showPreview() }
        })
        if (label != null) f.contentDescription = label
        root.addView(f, ui.lp())
        return f
    }

    // ---------- kiedy ----------

    private fun apps() {
        root.addView(ui.text("Aplikacje", 14f, Ui.DIM).apply { setPadding(ui.dp(4), ui.dp(2), 0, 0) })
        val chips = ArrayList<View>()
        if (r.apps.isEmpty()) chips += ui.chip("każda aplikacja", false) { addApp() }
        for (p in r.apps) chips += ui.chip(a.label(p) + "  ✕", true, check = false) { set(r.copy(apps = r.apps - p)) }.apply { contentDescription = "Usuń z reguły: " + a.label(p) }
        chips += ui.chip("＋ Dodaj", false) { addApp() }
        root.addView(ui.chipRow(*chips.toTypedArray()))
    }
    private fun addApp() = AppPicker.show(a, "Aplikacja") { p, _ -> set(r.copy(apps = (r.apps + p).distinct())) }

    private fun time() {
        root.addView(ui.text("Dni", 14f, Ui.DIM).apply { setPadding(ui.dp(4), ui.dp(12), 0, 0) })
        val shown = if (r.days == 0) NotifRule.ALL_DAYS else r.days
        val row = LinearLayout(a)
        for ((i, d) in NotifRule.DAYS.withIndex()) row.addView(ui.chip(d, shown shr i and 1 == 1, check = false) {
            val n = shown xor (1 shl i)
            if (n == 0) a.toast("Zostaw choć jeden dzień") else set(r.copy(days = if (n == NotifRule.ALL_DAYS) 0 else n))
        }.apply { setPadding(0, ui.dp(8), 0, ui.dp(8)); minHeight = ui.dp(48) }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) leftMargin = ui.dp(4) })
        root.addView(row, ui.lp(4))
        root.addView(form.switchRow("Tylko w wybranych godzinach", r.from >= 0) { set(if (it) r.copy(from = 8 * 60, to = 22 * 60) else r.copy(from = -1, to = -1)) }, ui.lp(4))
        if (r.from >= 0) {
            val h = ui.hbox()
            h.addView(ui.button("od ${Format.hm(r.from)}") { pick(r.from) { set(r.copy(from = it)) } }, ui.weight())
            h.addView(ui.button("do ${Format.hm(r.to)}") { pick(r.to) { set(r.copy(to = it)) } }, ui.weight(left = 8))
            root.addView(h)
            if (r.from > r.to) root.addView(ui.hint("Przez północ, do następnego dnia."))
        }
    }
    private fun pick(cur: Int, done: (Int) -> Unit) = TimePickerDialog(a, { _, h, m -> done(h * 60 + m) }, cur / 60, cur % 60, true).show()

    /** Na żywo: które z ostatnich powiadomień złapałaby reguła. */
    private fun showPreview() {
        preview.removeAllViews()
        if (recent.isEmpty()) return
        val hits = recent.filter { NotifEngine.matches(r, it.event(), it.at) }
        val c = ui.card(12)
        c.addView(ui.text(if (hits.isEmpty()) "Nie pasuje do żadnego z ostatnich powiadomień (${recent.size})" else "Pasuje do ${hits.size} z ostatnich ${recent.size} powiadomień", 14f, if (hits.isEmpty()) Ui.ORANGE else Ui.GREEN, true))
        for (x in hits.take(3)) c.addView(ui.text("${x.app}: ${x.title}" + if (x.text.isEmpty()) "" else " — ${x.text}", 13f, Ui.DIM, lines = 1).apply { setPadding(0, ui.dp(4), 0, 0) })
        preview.addView(c)
    }

    // ---------- co zrobić ----------

    private fun minutes(vararg m: Int, zero: String) = m.map { it.toString() to if (it == 0) zero else Format.minutes(it) }

    private fun sound() {
        val kinds = listOf(NotifRule.KEEP, NotifRule.OWN, NotifRule.SILENT)
        root.addView(ui.text("Dźwięk", 14f, Ui.DIM).apply { setPadding(ui.dp(4), ui.dp(8), 0, ui.dp(4)) })
        root.addView(ui.segmented(listOf("Bez zmian", "Własny", "Cicho"), kinds.indexOf(r.alert)) { set(r.copy(alert = kinds[it])) })
        val o = NotifStore.opts(a)
        val loud = r.apps.filter { it !in o.takeover }
        if (r.alert == NotifRule.OWN) {
            root.addView(form.button("Dźwięk: " + NotifAlert.soundName(a, r.sound)) { a.pickSound(r.sound) { s -> r = r.copy(sound = s) } })
            root.addView(form.choice("Wibracja", NotifAlert.VIBRATIONS, r.vib) { set(r.copy(vib = it)) })
            root.addView(form.button("▶ Wypróbuj") { if (r.sound != NotifRule.NO_SOUND) NotifAlert.sound(a, r.sound); NotifAlert.vibrate(a, r.vib) })
            root.addView(form.choice("Kolejne z rozmowy", BURST, r.burst.toString()) { set(r.copy(burst = it.toInt())) })
        }
        if (r.alert != NotifRule.KEEP && (loud.isNotEmpty() || r.apps.isEmpty())) {
            val c = ui.card(12)
            c.addView(ui.text(if (r.alert == NotifRule.OWN) "Żeby nie grały dwa dźwięki" else "Żeby naprawdę było cicho", 15f, Ui.ORANGE, true))
            c.addView(ui.hint("Aplikacja gra swój dźwięk sama, zanim zadziała reguła. Trzeba ją wyciszyć w systemie i pozwolić, żeby grał za nią Pixel Widget.").apply { setPadding(0, ui.dp(4), 0, ui.dp(4)) })
            if (loud.isEmpty()) c.addView(ui.link("Wybierz aplikację") { AppPicker.show(a, "Przejmij dźwięk") { p, _ -> Takeover.ask(a, p) } })
            for (p in loud) c.addView(ui.button("Przejmij dźwięk: " + a.label(p)) { Takeover.ask(a, p) }, ui.lp(6))
            root.addView(c, ui.lp(10))
        }
    }

    private fun rest() {
        root.addView(form.choice("Odłóż na później", minutes(0, 10, 30, 60, 120, 240, 480, zero = "nie"), r.snooze.toString()) { set(r.copy(snooze = it.toInt())) }, ui.lp(8))
        if (r.snooze > 0) root.addView(ui.hint("Powiadomienie zniknie i wróci po tym czasie."))
        root.addView(form.choice("Przypominaj, aż zniknie", minutes(0, 5, 10, 15, 30, 60, zero = "nie").map { (v, t) -> v to if (v == "0") t else "co $t" }, r.remindMin.toString()) { set(r.copy(remindMin = it.toInt())) })
        if (r.remindMin > 0) root.addView(form.choice("Najwyżej", listOf(1, 3, 5, 10, 20).map { it.toString() to if (it == 1) "1 raz" else "$it razy" }, r.remindMax.toString()) { set(r.copy(remindMax = it.toInt())) })
        root.addView(form.choice("Przeczytaj na głos", listOf("" to "nie", "headphones" to "tylko na słuchawkach", "always" to "zawsze"), r.speak) { set(r.copy(speak = it)) })
        if (r.speak.isNotEmpty()) root.addView(ui.hint(if (r.speak == "always") "Wiadomości usłyszą też inni wokół. Nie czyta, gdy telefon jest wyciszony." else "Głośnik Bluetooth telefon też traktuje jak słuchawki."))
    }

    private fun reply() {
        val more = ui.vbox().apply { visibility = if (r.reply.isBlank()) View.GONE else View.VISIBLE }
        text("Odpowiedz automatycznie", "np. Prowadzę, oddzwonię", r.reply) { r = r.copy(reply = it); more.visibility = if (it.isBlank()) View.GONE else View.VISIBLE }
        root.addView(more)
        more.addView(form.choice("Ta sama osoba", listOf(30, 60, 120, 480, 1440).map { it.toString() to "najwyżej raz na ${if (it == 1440) "dobę" else Format.minutes(it)}" }, r.replyEvery.toString()) { set(r.copy(replyEvery = it.toInt())) })
        more.addView(ui.hint("Wysyła się sama, w Twoim imieniu, przyciskiem „Odpowiedz” z powiadomienia. Nie odpowiada w grupach."))
    }

    companion object {
        val BURST = listOf(0 to "zawsze graj", 30 to "cicho przez 30 s", 60 to "cicho przez 1 min", 120 to "cicho przez 2 min", 300 to "cicho przez 5 min", 600 to "cicho przez 10 min").map { it.first.toString() to it.second }
    }
}
