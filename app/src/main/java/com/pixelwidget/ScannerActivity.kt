package com.pixelwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.TextView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Karta sprzętu (jedna pozycja inwentarza). */
class Asset(
    var id: String, var code: String, var inv: String, var name: String, var room: String,
    var state: String, var notes: String, var photo: String, var at: Long,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("code", code).put("inv", inv).put("name", name).put("room", room)
        .put("state", state).put("notes", notes).put("photo", photo).put("at", at)

    companion object {
        val STATES = listOf("ok" to "Sprawny", "repair" to "Do naprawy", "dispose" to "Do likwidacji")
        fun from(o: JSONObject) = Asset(o.optString("id"), o.optString("code"), o.optString("inv"), o.optString("name"), o.optString("room"),
            o.optString("state", "ok"), o.optString("notes"), o.optString("photo"), o.optLong("at"))
    }
}

object Assets {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pixelwidget_assets", Context.MODE_PRIVATE)
    fun all(ctx: Context): MutableList<Asset> = try {
        JSONArray(p(ctx).getString("items", "[]")).let { a -> (0 until a.length()).map { Asset.from(a.getJSONObject(it)) }.toMutableList() }
    } catch (_: Throwable) { ArrayList() }
    fun save(ctx: Context, list: List<Asset>) = p(ctx).edit().putString("items", JSONArray(list.map { it.json() }).toString()).apply()
    fun upsert(ctx: Context, a: Asset) { val l = all(ctx); val i = l.indexOfFirst { it.id == a.id }; if (i >= 0) l[i] = a else l.add(0, a); save(ctx, l) }
    fun remove(ctx: Context, id: String) = save(ctx, all(ctx).filter { it.id != id })
    fun byCode(ctx: Context, code: String) = all(ctx).firstOrNull { it.code == code || (it.inv.isNotEmpty() && it.inv == code) }
    fun lastRoom(ctx: Context) = p(ctx).getString("room", "") ?: ""
    fun setLastRoom(ctx: Context, r: String) = p(ctx).edit().putString("room", r).apply()
    fun batch(ctx: Context) = p(ctx).getBoolean("batch", false)
    fun setBatch(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("batch", v).apply()

    /** CSV dla Excela (średniki, UTF-8 z BOM). */
    fun csv(list: List<Asset>): String {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val sb = StringBuilder("﻿Data;Kod;Nr inwentarzowy;Nazwa;Lokalizacja;Stan;Uwagi;Zdjęcie\r\n")
        for (a in list) sb.append(listOf(df.format(Date(a.at)), a.code, a.inv, a.name, a.room,
            Asset.STATES.firstOrNull { it.first == a.state }?.second ?: a.state, a.notes, a.photo).joinToString(";") { q(it) }).append("\r\n")
        return sb.toString()
    }
}

/** Narzędzie „Skaner sprzętu”: skanowanie kodów, karta sprzętu, inwentaryzacja, zdjęcia, eksport CSV. */
class ScannerActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var root: LinearLayout
    private var query = ""
    private var listBox: LinearLayout? = null
    private var photoFor: Asset? = null
    private var pendingPhoto: Uri? = null
    private var editDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        try { window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG } catch (_: Throwable) {}
        // ekran: przewijana treść u góry + stały pasek na dole, pod prawym kciukiem (pole kodu i duży przycisk skanowania)
        val outer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG) }
        val sv = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        scroll = sv
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(16)) }
        sv.addView(root)
        outer.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        outer.addView(dock(), LinearLayout.LayoutParams(-1, -2))
        // pasek zawsze nad klawiaturą i paskiem nawigacji
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN)
        outer.setOnApplyWindowInsetsListener { v, ins ->
            val bottom = if (android.os.Build.VERSION.SDK_INT >= 30)
                ins.getInsets(android.view.WindowInsets.Type.ime() or android.view.WindowInsets.Type.navigationBars()).bottom
            else @Suppress("DEPRECATION") ins.systemWindowInsetBottom
            v.setPadding(0, 0, 0, bottom); ins
        }
        setContentView(outer)
        build()
        if (intent.getBooleanExtra("quick", false)) scan()
        if (intent.getBooleanExtra("settings", false)) sheetSetup()
        // spis z arkusza: pobierz przy otwarciu, jeśli starszy niż 30 min (zaległe zmiany idą najpierw)
        if (Inventory.enabled(this) && System.currentTimeMillis() - Inventory.fetchedAt(this) > 30 * 60_000L) refreshSheet(quiet = true)
    }

    // ---------- spis z Arkusza Google ----------

    private var sheetBusy = false

    private fun refreshSheet(quiet: Boolean = false) {
        if (sheetBusy) return
        sheetBusy = true
        if (!quiet) Toaster.show(this, "Pobieram spis z arkusza…")
        Thread {
            val e = Inventory.fetch(applicationContext)
            runOnUiThread {
                sheetBusy = false
                if (isFinishing) return@runOnUiThread
                if (!quiet || e != null) Toaster.show(this, e ?: "Spis pobrany: ${Inventory.items(this).size} pozycji")
                build()
            }
        }.start()
    }

    private fun sheetPart() {
        if (!Inventory.enabled(this)) {
            root.addView(ui.link("📊 Połącz ze spisem w Arkuszu Google ›", Ui.ACCENT) { sheetSetup() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(10))
            return
        }
        val c = ui.card(12)
        val n = Inventory.items(this).size
        val at = Inventory.fetchedAt(this)
        val pend = Inventory.pending(this)
        val top = ui.hbox()
        top.addView(ui.text("📊 Spis z arkusza: $n poz.", 16f, Ui.FG, true), ui.weight())
        top.addView(ui.link(if (sheetBusy) "…" else "↻ Odśwież", Ui.ACCENT) { refreshSheet() })
        c.addView(top)
        c.addView(ui.hint((if (at > 0) "Pobrano " + android.text.format.DateFormat.format("d.MM HH:mm", at) else "Jeszcze nie pobrano") +
            (if (pend > 0) " · ⏳ $pend zmian czeka na wysłanie" else "") +
            (Inventory.lastError(this)?.let { "\n⚠ $it" } ?: "")))
        val cols = Inventory.columns(this)
        if (cols.isNotEmpty()) c.addView(ui.hint("Kolumny: " + listOf("barcode" to "kod", "pn" to "PN", "legacy" to "stary kod", "name" to "nazwa", "owner" to "osoba", "location" to "lokalizacja")
            .mapNotNull { (k, l) -> cols[k]?.let { "$l = „$it”" } }.joinToString(", "), Ui.DIM, 12f))
        c.addView(ui.link("Ustawienia arkusza ›", Ui.DIM) { sheetSetup() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(c, ui.lp(10))
    }

    private fun sheetSetup() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(6), ui.dp(20), 0) }
        box.addView(ui.hint("1. Otwórz arkusz ze spisem → Rozszerzenia → Apps Script → wklej skrypt (przycisk niżej) → Zapisz.\n" +
            "2. Wdróż → Nowe wdrożenie → Aplikacja internetowa; „Wykonuj jako: Ja”, „Kto ma dostęp: Każdy”.\n3. Wklej adres wdrożenia poniżej.\n" +
            "Kolumny rozpoznam po nagłówkach (Kod, PN, Stary kod/KRZ, Nazwa, Wartość, Właściciel, Lokalizacja, Uwagi, Status). Lista osób: karta „Pracownicy”."))
        box.addView(ui.button("📋 Skopiuj skrypt (z Twoim kluczem)") {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Apps Script", Inventory.script(this)))
            Toaster.show(this, "Skrypt skopiowany")
        }, ui.lp(8))
        val e = EditText(this).apply { hint = "https://script.google.com/macros/s/…/exec"; setText(Inventory.url(this@ScannerActivity)); setSingleLine(); setTextColor(Ui.FG); setHintTextColor(Ui.DIM) }
        box.addView(e, ui.lp(8))
        AlertDialog.Builder(this).setTitle("Spis z Arkusza Google").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Połącz") { _, _ ->
                val u = e.text.toString().trim()
                if (u.isEmpty()) { Inventory.setUrl(this, ""); build(); return@setPositiveButton }
                Toaster.show(this, "Sprawdzam adres…")
                Thread {
                    val err = Inventory.test(applicationContext, u)
                    if (err == null) Inventory.setUrl(applicationContext, u)
                    runOnUiThread { if (err != null) Toaster.show(this, err) else refreshSheet() }
                }.start()
            }
            .setNeutralButton("Odłącz") { _, _ -> Inventory.setUrl(this, ""); build() }
            .setNegativeButton("Anuluj", null).show()
    }

    // ---------- karta pozycji na ekranie (nie w okienku) ----------

    /** Pozycja ze spisu pokazana u góry ekranu (po zeskanowaniu / wpisaniu kodu / dotknięciu na liście). */
    private var current: Inventory.Item? = null
    /** Rozwinięte pole „Do kogo?” przy zmianie miejsca. */
    private var pickingTarget = false
    /** Lista pod kartą: spis (wyszukiwanie) / przeniesienia / likwidacja / osoby. */
    private var view = "spis"
    private val openPeople = HashSet<String>()
    private var scroll: ScrollView? = null

    private fun show(it: Inventory.Item) {
        current = Inventory.fresh(this, it); pickingTarget = false
        hideKeyboard(); build(); scroll?.post { scroll?.smoothScrollTo(0, 0) }
    }

    /** Szare pole tylko do odczytu: etykieta nad wartością. */
    private fun ro(grid: LinearLayout, label: String, value: String, wide: Boolean = false) {
        if (value.isBlank()) return
        val cell = ui.vbox().apply { setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6)); background = ui.rounded(Ui.CARD2, 10) }
        cell.addView(ui.text(label, 11.5f, Ui.DIM))
        cell.addView(ui.text(value, 15f, 0xFFB8B0C8.toInt(), lines = if (wide) 3 else 2))
        grid.addView(cell, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(6) })
    }

    private fun itemPanel(it0: Inventory.Item) {
        val it = Inventory.fresh(this, it0)
        current = it
        val c = ui.card(14)
        val top = ui.hbox().apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(ui.text(it.title, 19f, Ui.FG, true, 3), ui.weight())
        top.addView(TextView(this).apply {
            text = "✕"; textSize = 20f; setTextColor(Ui.DIM); setPadding(ui.dp(12), 0, ui.dp(4), 0); contentDescription = "Zamknij"
            setOnClickListener { current = null; build() }
        })
        c.addView(top)
        // dane ze spisu — stałe, szare
        val g1 = ui.hbox(); val left = ui.vbox(); val right = ui.vbox()
        ro(left, "Osoba", it.owner); ro(left, "Wartość", it.value); ro(left, "Lokalizacja", it.location)
        ro(right, "PN", it.pn); ro(right, "Kod kreskowy", it.barcode); ro(right, "Stary kod", it.legacy)
        g1.addView(left, ui.weight()); g1.addView(right, ui.weight(1f, 8))
        c.addView(g1)
        if (it.status.isNotBlank()) ro(c, "Status w spisie", it.status)
        // akcja: zmiana miejsca / likwidacja, z etapami
        c.addView(ui.text("Do zrobienia", 13f, Ui.DIM), ui.lp(14))
        when {
            it.moving -> actionBox(c, it, "🔀 Zmiana miejsca → ${it.target.ifBlank { "?" }}", Inventory.MOVE_STAGES)
            it.disposal -> actionBox(c, it, "🗑 Likwidacja", Inventory.DISPOSE_STAGES)
            else -> {
                val r = ui.hbox()
                r.addView(ui.button("🔀 Zmiana miejsca") { pickingTarget = !pickingTarget; build() }, ui.weight())
                r.addView(ui.button("🗑 Do likwidacji") {
                    Inventory.change(this, it, mapOf("action" to Inventory.DISPOSE, "stage" to Inventory.DISPOSE_STAGES[0]))
                    saved(); build()
                }, ui.weight(1f, 8))
                c.addView(r, ui.lp(6))
            }
        }
        if (pickingTarget) targetPicker(c, it)
        // uwagi — zawsze na wierzchu, zapis jednym dotknięciem
        c.addView(ui.text("Uwagi", 13f, Ui.DIM), ui.lp(14))
        val nr = ui.hbox().apply { gravity = Gravity.CENTER_VERTICAL }
        val note = EditText(this).apply {
            setText(it.notes); hint = "np. uszkodzony zasilacz, brak naklejki…"; setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 15f
            minLines = 1; maxLines = 4; background = ui.rounded(Ui.BG, 12, Ui.LINE); setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        }
        nr.addView(note, ui.weight())
        nr.addView(ui.button("Zapisz") {
            val v = note.text.toString().trim()
            if (v != it.notes) { Inventory.change(this, it, "notes", v); saved() }
            hideKeyboard(); build()
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(8) })
        c.addView(nr, ui.lp(4))
        if (it.changed.isNotBlank()) c.addView(ui.hint("Ostatnia zmiana etapu: ${it.changed}", Ui.DIM, 12f), ui.lp(8))
        root.addView(c, ui.lp(10))
    }

    /** Etapy jako kroki; przycisk następnego kroku; zmiana adresata; anulowanie. */
    private fun actionBox(c: LinearLayout, it: Inventory.Item, title: String, stages: List<String>) {
        val box = ui.vbox().apply { setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10)); background = ui.rounded(Ui.CARD2, 12) }
        box.addView(ui.text(title, 16f, if (it.done) 0xFF6BD68A.toInt() else Ui.ACCENT, true, 2))
        val steps = ui.hbox().apply { setPadding(0, ui.dp(8), 0, ui.dp(2)) }
        for ((i, st) in stages.withIndex()) {
            val on = i <= it.stageNo
            steps.addView(ui.text((if (i < it.stageNo || it.done) "✓ " else if (i == it.stageNo) "● " else "○ ") + st, 12.5f,
                if (on) Ui.FG else Ui.DIM, i == it.stageNo, 2), ui.weight())
        }
        box.addView(steps)
        if (it.disposal && it.protocol.isNotBlank()) box.addView(ui.hint("Nr protokołu: ${it.protocol}"), ui.lp(2))
        val next = stages.getOrNull(it.stageNo + 1)
        val r = ui.hbox()
        if (next != null) r.addView(ui.button(when (next) {
            "przeniesiono" -> "✓ Przeniesiono"; "dokumenty wysłane" -> "📨 Dokumenty wysłane"; "zlikwidowano" -> "✓ Zlikwidowano"; else -> next
        }, true) {
            if (next == "dokumenty wysłane") ask("Nr protokołu (opcjonalnie)", it.protocol, false) { v ->
                Inventory.change(this, it, mapOf("stage" to next, "protocol" to v)); saved(); build()
            } else { Inventory.change(this, it, "stage", next); saved(); build() }
        }, ui.weight())
        if (it.stageNo > 0) r.addView(ui.button("↩ Cofnij etap") { Inventory.change(this, it, "stage", stages[it.stageNo - 1]); saved(); build() }, ui.weight(if (next != null) 0.8f else 1f, 8))
        box.addView(r, ui.lp(8))
        val r2 = ui.hbox()
        if (it.moving && !it.done) r2.addView(ui.link("Zmień osobę", Ui.ACCENT) { pickingTarget = true; build() })
        r2.addView(View(this), ui.weight())
        r2.addView(ui.link("Anuluj " + (if (it.moving) "przeniesienie" else "likwidację"), Ui.DIM) {
            AlertDialog.Builder(this).setTitle("Anulować?").setMessage(it.title)
                .setPositiveButton("Anuluj ${if (it.moving) "przeniesienie" else "likwidację"}") { _, _ ->
                    Inventory.change(this, it, mapOf("action" to "", "stage" to "", "target" to "", "protocol" to "")); saved(); build()
                }.setNegativeButton("Nie", null).show()
        })
        box.addView(r2, ui.lp(4))
        c.addView(box, ui.lp(6))
    }

    /** „Do kogo?” na tym samym ekranie: pole + podpowiedzi z listy osób; zapis ustawia zmianę miejsca. */
    private fun targetPicker(c: LinearLayout, it: Inventory.Item) {
        val box = ui.vbox().apply { setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10)); background = ui.rounded(Ui.CARD2, 12) }
        box.addView(ui.text("Do kogo przenieść?", 15f, Ui.FG, true))
        val e = EditText(this).apply {
            hint = "Imię i nazwisko"; setText(it.target); setSingleLine(); setTextColor(Ui.FG); setHintTextColor(Ui.DIM)
            background = ui.rounded(Ui.BG, 12, Ui.LINE); setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        }
        box.addView(e, ui.lp(6))
        val sug = ui.vbox()
        box.addView(sug)
        val people = Inventory.people(this)
        fun apply(name: String) {
            if (name.isBlank()) { Toaster.show(this, "Wpisz osobę"); return }
            Inventory.change(this, it, mapOf("action" to Inventory.MOVE, "stage" to (if (it.moving) it.stage.ifBlank { Inventory.MOVE_STAGES[0] } else Inventory.MOVE_STAGES[0]), "target" to name.trim()))
            pickingTarget = false; hideKeyboard(); saved(); build()
        }
        fun fill(t: String) {
            sug.removeAllViews()
            val f = people.filter { p -> !p.equals(it.owner, true) && (t.isBlank() || p.lowercase().contains(t.trim().lowercase())) }.take(6)
            for (p in f) sug.addView(ui.row("👤", p, null, null, { apply(p) }))
            if (t.isNotBlank() && f.none { p -> p.equals(t.trim(), true) }) sug.addView(ui.row("➕", "„${t.trim()}”", "osoba spoza listy", null, { apply(t) }))
        }
        e.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { fill(s.toString()) }
        })
        e.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        e.setOnEditorActionListener { v, _, _ -> apply(v.text.toString()); true }
        fill(it.target)
        box.addView(ui.link("Anuluj", Ui.DIM) { pickingTarget = false; build() }.apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }, ui.lp(4))
        c.addView(box, ui.lp(8))
    }

    private fun saved() {
        Toaster.show(this, if (Inventory.pending(this) > 0) "Zapisano — wyślę do arkusza" else "Zapisano w arkuszu")
        // po chwili odśwież (wysyłka w tle mogła się już zakończyć)
        root.postDelayed({ if (!isFinishing) build() }, 2500)
    }

    private fun ask(title: String, value: String, multi: Boolean, ok: (String) -> Unit) {
        val e = EditText(this).apply { setText(value); setTextColor(Ui.FG); if (multi) { minLines = 3 } else setSingleLine() }
        AlertDialog.Builder(this).setTitle(title)
            .setView(LinearLayout(this).apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0); addView(e, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton("Zapisz") { _, _ -> ok(e.text.toString().trim()) }.setNegativeButton("Anuluj", null).show()
    }

    // ---------- listy: przeniesienia, likwidacja, osoby ----------

    private fun sheetRow(box: LinearLayout, it: Inventory.Item, sub: String) {
        box.addView(ui.row(if (it.disposal) "🗑" else if (it.moving) "🔀" else "📦", it.title, sub, "›", { show(it) }))
    }

    private fun matches(it: Inventory.Item, q: String): Boolean {
        if (q.isBlank()) return true
        val t = q.trim().lowercase(); val n = Inventory.norm(q)
        return listOf(it.name, it.owner, it.target, it.location, it.notes).any { f -> f.lowercase().contains(t) } ||
            (n.length >= 2 && listOf(it.pn, it.barcode, it.legacy).any { f -> Inventory.norm(f).contains(n) })
    }

    private fun stageList(box: LinearLayout, items: List<Inventory.Item>, stages: List<String>, sub: (Inventory.Item) -> String) {
        if (items.isEmpty()) { box.addView(ui.hint("Nic tu nie ma.")); return }
        for ((si, st) in stages.withIndex()) {
            val l = items.filter { it.stageNo == si }
            if (l.isEmpty()) continue
            val sum = l.sumOf { Inventory.amount(it.value) }
            box.addView(ui.hint("${st.replaceFirstChar { it.uppercase() }} (${l.size})" + if (sum > 0) " · " + "%,.2f zł".format(Locale("pl"), sum) else ""), ui.lp(10))
            val c = ui.card(6)
            for ((i, it) in l.withIndex()) { if (i > 0) c.addView(ui.divider()); sheetRow(c, it, sub(it)) }
            box.addView(c, ui.lp(4))
        }
    }

    private fun peopleList(box: LinearLayout, all: List<Inventory.Item>) {
        val names = (all.map { it.owner } + all.filter { it.moving && !it.done }.map { it.target }).map { it.trim() }.filter { it.isNotEmpty() }.distinct().sortedWith(compareBy(java.text.Collator.getInstance(Locale("pl"))) { it })
        val q = query.trim().lowercase()
        val c = ui.card(6)
        var n = 0
        for (p in names) {
            if (q.isNotEmpty() && !p.lowercase().contains(q)) continue
            val mine = all.filter { it.owner.equals(p, true) }
            val out = mine.filter { (it.moving || it.disposal) && !it.done }
            val incoming = all.filter { it.moving && !it.done && it.target.equals(p, true) }
            if (n++ > 0) c.addView(ui.divider())
            val open = p in openPeople
            c.addView(ui.row(if (open) "▾" else "👤", p,
                listOfNotNull("${mine.size} poz.", out.size.takeIf { it > 0 }?.let { "do zrobienia: $it" }, incoming.size.takeIf { it > 0 }?.let { "przyjdzie: $it" }).joinToString(" · "),
                null, { if (!openPeople.remove(p)) openPeople += p; fill() }))
            if (open) {
                for (it in mine) sheetRow(c, it, when {
                    it.moving -> (if (it.done) "✓ przeniesiono do " else "→ do przeniesienia: ") + it.target
                    it.disposal -> "🗑 " + it.stage.ifBlank { "do likwidacji" }
                    else -> listOf(it.pn, it.location).filter { s -> s.isNotBlank() }.joinToString(" · ")
                })
                for (it in incoming) sheetRow(c, it, "← przyjdzie od: ${it.owner}")
            }
        }
        if (n == 0) box.addView(ui.hint("Brak osób.")) else box.addView(c, ui.lp(4))
    }

    private fun build() {
        root.removeAllViews()
        val head = ui.hbox()
        head.addView(ImageView(this).apply { setImageBitmap(Tools.icon(this@ScannerActivity, "scanner", Tools.theme(this@ScannerActivity), ui.dp(44), false)) }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
        head.addView(ui.title("Skaner sprzętu").apply { setPadding(ui.dp(12), 0, 0, 0) }, ui.weight())
        root.addView(head)
        // zeskanowana / wybrana pozycja ze spisu — od razu na ekranie
        current?.let { itemPanel(it) }
        if (current == null) root.addView(ui.hint("Wpisz albo zeskanuj kod na dole ekranu (pod kciukiem) — karta pozycji pokaże się tutaj."), ui.lp(6))
        sheetPart()
        // listy: wyszukiwanie / przeniesienia / likwidacja / osoby
        val all = Assets.all(this)
        val sheet = if (Inventory.enabled(this)) Inventory.items(this) else emptyList()
        if (sheet.isNotEmpty()) {
            val nMove = sheet.count { it.moving && !it.done }
            val nDisp = sheet.count { it.disposal && !it.done }
            val views = listOf("spis" to "Szukaj", "przen" to "Przeniesienia" + if (nMove > 0) " $nMove" else "", "likw" to "Likwidacja" + if (nDisp > 0) " $nDisp" else "", "osoby" to "Osoby")
            root.addView(ui.segmented(views.map { it.second }, views.indexOfFirst { it.first == view }.coerceAtLeast(0)) { i -> view = views[i].first; build() }, ui.lp(14))
        } else {
            view = "spis"
            root.addView(ui.header("Sprzęt w telefonie (${all.size})"))
        }
        listBox = ui.vbox()
        root.addView(listBox, ui.lp(8))
        fill()
        val ex = ui.hbox()
        ex.addView(ui.button("⬆ Eksport CSV") {
            try {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv")
                    .putExtra(Intent.EXTRA_TITLE, "sprzet-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".csv"), 81)
            } catch (_: Throwable) {}
        }, ui.weight())
        ex.addView(ui.button("Udostępnij") {
            try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Assets.csv(Assets.all(this))), "Udostępnij listę")) } catch (_: Throwable) {}
        }, ui.weight(1f, 8))
        root.addView(ex, ui.lp(12))
        root.addView(ui.hint("CSV otwiera się w Excelu (średniki, polskie znaki). Zdjęcia: Obrazy/PixelWidget/Sprzęt."), ui.lp(4))
    }

    private fun fill() {
        val box = listBox ?: return
        box.removeAllViews()
        val q = query.trim().lowercase()
        if (view != "spis" && Inventory.enabled(this)) {
            val sheet = Inventory.items(this).filter { matches(it, query) }
            when (view) {
                "przen" -> stageList(box, sheet.filter { it.moving }, Inventory.MOVE_STAGES) { "${it.owner.ifBlank { "?" }} → ${it.target.ifBlank { "?" }}" + if (it.pn.isNotBlank()) " · PN ${it.pn}" else "" }
                "likw" -> stageList(box, sheet.filter { it.disposal }, Inventory.DISPOSE_STAGES) {
                    listOf(it.owner, it.value, it.protocol.takeIf { p -> p.isNotBlank() }?.let { p -> "prot. $p" }, it.pn.takeIf { p -> p.isNotBlank() }?.let { p -> "PN $p" }).filter { s -> !s.isNullOrBlank() }.joinToString(" · ")
                }
                "osoby" -> peopleList(box, Inventory.items(this))
            }
            return
        }
        // najpierw wyniki ze spisu w arkuszu
        if (q.isNotEmpty() && Inventory.enabled(this)) {
            val hits = Inventory.lookup(this, query).ifEmpty { Inventory.search(this, query, 40) }
            if (hits.isNotEmpty()) {
                val sc = ui.card(6)
                for ((i, it) in hits.withIndex()) {
                    if (i > 0) sc.addView(ui.divider())
                    sc.addView(ui.row(if (it.disposal) "🗑" else "📊", it.title,
                        listOf(it.pn.takeIf { s -> s.isNotBlank() }?.let { s -> "PN $s" }, it.owner.takeIf { s -> s.isNotBlank() }, it.location.takeIf { s -> s.isNotBlank() }).filterNotNull().joinToString(" · "),
                        "›", { show(it) }))
                }
                box.addView(ui.hint("W arkuszu (${hits.size})"))
                box.addView(sc, ui.lp(4))
                box.addView(ui.hint("W telefonie"), ui.lp(10))
            }
        }
        val list = Assets.all(this).filter { q.isEmpty() || listOf(it.code, it.inv, it.name, it.room, it.notes).any { f -> f.lowercase().contains(q) } }
        if (list.isEmpty()) { box.addView(ui.hint(if (q.isEmpty()) "Brak pozycji. Zeskanuj kod kreskowy lub QR z naklejki inwentarzowej." else "Nic nie pasuje.")); return }
        val c = ui.card(6)
        val df = SimpleDateFormat("d MMM", Locale("pl"))
        for ((i, a) in list.take(200).withIndex()) {
            if (i > 0) c.addView(ui.divider())
            val st = Asset.STATES.firstOrNull { it.first == a.state }?.second ?: ""
            val icon = when (a.state) { "repair" -> "🛠"; "dispose" -> "🗑"; else -> "📦" }
            c.addView(ui.row(icon, a.name.ifBlank { a.inv.ifBlank { a.code } },
                listOf(a.inv.takeIf { it.isNotBlank() }?.let { "nr $it" }, a.room.takeIf { it.isNotBlank() }, st, df.format(Date(a.at)), if (a.photo.isNotBlank()) "📷" else null).filterNotNull().joinToString(" · "),
                "›", { edit(a) }, { itemMenu(a) }))
        }
        box.addView(c)
    }

    private fun itemMenu(a: Asset) {
        AlertDialog.Builder(this).setTitle(a.name.ifBlank { a.code })
            .setItems(arrayOf("Edytuj", "Kopiuj kod", if (a.photo.isNotBlank()) "Pokaż zdjęcie" else "Zrób zdjęcie", "Usuń")) { _, w ->
                when (w) {
                    0 -> edit(a)
                    1 -> { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Kod", a.code)); Toaster.show(this, "Skopiowano") }
                    2 -> if (a.photo.isNotBlank()) showPhoto(a) else takePhoto(a)
                    3 -> AlertDialog.Builder(this).setTitle("Usunąć pozycję?").setPositiveButton("Usuń") { _, _ -> Assets.remove(this, a.id); build() }.setNegativeButton("Anuluj", null).show()
                }
            }.show()
    }

    private fun newAsset(code: String) = Asset(java.util.UUID.randomUUID().toString().take(12), code, "", "", Assets.lastRoom(this), "ok", "", "", System.currentTimeMillis())

    // ---------- skanowanie ----------

    private fun scan() {
        val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).enableAutoZoom().build()
        try {
            GmsBarcodeScanning.getClient(this, opts).startScan()
                .addOnSuccessListener { bc -> onCode(bc.rawValue ?: "", bc) }
                .addOnFailureListener { e -> Toaster.show(this, "Skaner niedostępny: ${e.message ?: "brak usług Google Play"} — dodaj ręcznie") }
        } catch (t: Throwable) {
            Toaster.show(this, "Skaner niedostępny — dodaj ręcznie")
        }
    }

    /**
     * Dolny pasek: jedno pole na wszystko (kod kreskowy, PN, stary kod typu KRZ-1235, nazwa) — pisanie od razu filtruje
     * listę, „Szukaj” na klawiaturze otwiera pozycję; po prawej duży przycisk skanowania (prawy kciuk), obok „+” i seria.
     */
    private var codeField: EditText? = null

    private fun dock(): View {
        val d = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Ui.CARD); cornerRadii = floatArrayOf(ui.dp(22).toFloat(), ui.dp(22).toFloat(), ui.dp(22).toFloat(), ui.dp(22).toFloat(), 0f, 0f, 0f, 0f)
            }
            elevation = ui.dp(8).toFloat()
        }
        // rząd 1: seria + „ręcznie” (po lewej, rzadziej używane)
        val top = ui.hbox()
        top.addView(Switch(this).apply {
            text = "Seria: po zapisie skanuj dalej"; isChecked = Assets.batch(this@ScannerActivity); setTextColor(Ui.DIM); textSize = 13f
            setOnCheckedChangeListener { _, v -> Assets.setBatch(this@ScannerActivity, v) }
        }, ui.weight())
        top.addView(ui.link("+ Bez kodu", Ui.ACCENT) { edit(newAsset("")) })
        d.addView(top)
        // rząd 2: pole kodu (szerokie) + duży przycisk skanowania po prawej
        val row = ui.hbox().apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, ui.dp(8), 0, 0) }
        val e = EditText(this).apply {
            hint = "Wpisz kod, PN albo stary kod…"; setText(query); setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 16f; setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            background = ui.rounded(Ui.BG, 16, Ui.LINE); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s.toString(); fill() }
            })
            setOnEditorActionListener { v, _, _ ->
                val t = v.text.toString().trim()
                if (t.isNotEmpty()) { hideKeyboard(); onTyped(t) }
                true
            }
        }
        codeField = e
        row.addView(e, ui.weight())
        val clear = TextView(this).apply {
            text = "✕"; textSize = 18f; setTextColor(Ui.DIM); gravity = Gravity.CENTER; contentDescription = "Wyczyść"
            setOnClickListener { e.setText(""); hideKeyboard() }
        }
        row.addView(clear, LinearLayout.LayoutParams(ui.dp(40), ui.dp(48)))
        val scanBtn = TextView(this).apply {
            // ikona z podpisem (sama ikona bywa niejasna)
            text = android.text.SpannableString("📷\nSkanuj").apply {
                setSpan(android.text.style.RelativeSizeSpan(0.45f), 3, length, 0)
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 3, length, 0)
            }
            textSize = 24f; gravity = Gravity.CENTER; contentDescription = "Skanuj kod"; setTextColor(Ui.ON_ACCENT); setLineSpacing(0f, 0.9f)
            background = android.graphics.drawable.GradientDrawable().apply { setColor(Ui.ACCENT); cornerRadius = ui.dp(32).toFloat() }
            elevation = ui.dp(4).toFloat()
            setOnClickListener { hideKeyboard(); scan() }
        }
        row.addView(scanBtn, LinearLayout.LayoutParams(ui.dp(68), ui.dp(68)).apply { leftMargin = ui.dp(4) })
        d.addView(row)
        return d
    }

    private fun hideKeyboard() {
        try { getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(codeField?.windowToken, 0) } catch (_: Throwable) {}
    }

    /** Kod wpisany ręcznie i zatwierdzony: jak zeskanowany (arkusz → telefon → nowa pozycja). */
    private fun onTyped(code: String) = onCode(code, null)

    private fun onCode(code: String, bc: Barcode?) {
        if (code.isBlank()) return
        if (Inventory.enabled(this)) {
            val hits = Inventory.lookup(this, code)
            when {
                hits.size == 1 -> { show(hits[0]); return }
                hits.size > 1 -> {
                    AlertDialog.Builder(this).setTitle("Kilka pozycji z kodem $code")
                        .setItems(hits.map { "${it.title} · ${it.pn.ifBlank { it.barcode }}" + if (it.owner.isNotBlank()) " · ${it.owner}" else "" }.toTypedArray()) { _, w -> show(hits[w]) }
                        .setNegativeButton("Anuluj", null).show()
                    return
                }
                Inventory.items(this).isNotEmpty() -> Toaster.show(this, "Kodu $code nie ma w arkuszu")
            }
        }
        val existing = Assets.byCode(this, code)
        if (existing != null) { Toaster.show(this, "Znaleziono w spisie"); edit(existing); return }
        // QR z adresem / tekstem: zapytaj, czy to sprzęt
        if (bc != null && (bc.valueType == Barcode.TYPE_URL || bc.valueType == Barcode.TYPE_WIFI || bc.valueType == Barcode.TYPE_CONTACT_INFO)) {
            AlertDialog.Builder(this).setTitle("Zeskanowano").setMessage(code)
                .setPositiveButton("Dodaj jako sprzęt") { _, _ -> edit(newAsset(code)) }
                .setNeutralButton(if (bc.valueType == Barcode.TYPE_URL) "Otwórz" else "Kopiuj") { _, _ ->
                    if (bc.valueType == Barcode.TYPE_URL) try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(bc.url?.url ?: code))) } catch (_: Throwable) {}
                    else { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Kod", code)); Toaster.show(this, "Skopiowano") }
                }
                .setNegativeButton("Zamknij", null).show()
            return
        }
        edit(newAsset(code).apply { if (code.matches(Regex("[A-Za-z0-9/._-]{3,40}"))) inv = code })
    }

    // ---------- karta sprzętu ----------

    private fun field(box: LinearLayout, label: String, value: String, multi: Boolean = false): EditText {
        box.addView(ui.text(label, 13f, Ui.DIM), ui.lp(8))
        val e = EditText(this).apply { setText(value); setTextColor(Ui.FG); textSize = 16f; if (!multi) setSingleLine() else { minLines = 2; maxLines = 5 } }
        box.addView(e)
        return e
    }

    private fun edit(a: Asset) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(4)) }
        val name = field(box, "Nazwa (np. Monitor Dell P2419H)", a.name)
        val inv = field(box, "Numer inwentarzowy", a.inv)
        val code = field(box, "Kod z naklejki", a.code)
        val room = field(box, "Lokalizacja / sala", a.room)
        box.addView(ui.text("Stan", 13f, Ui.DIM), ui.lp(8))
        var state = a.state
        val seg = LinearLayout(this)
        fun segView() { seg.removeAllViews(); seg.addView(ui.segmented(Asset.STATES.map { it.second }, Asset.STATES.indexOfFirst { it.first == state }.coerceAtLeast(0)) { state = Asset.STATES[it].first; segView() }, LinearLayout.LayoutParams(-1, -2)) }
        segView()
        box.addView(seg, ui.lp(4))
        val notes = field(box, "Uwagi (np. usterka, wyposażenie)", a.notes, true)
        box.addView(ui.link(if (a.photo.isNotBlank()) "📷 Zdjęcie dodane — pokaż" else "📷 Zrób zdjęcie", Ui.ACCENT) {
            collect(a, name, inv, code, room, state, notes); Assets.upsert(this, a)
            editDialog?.dismiss()
            if (a.photo.isNotBlank()) showPhoto(a) else takePhoto(a)
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(10))
        editDialog = AlertDialog.Builder(this).setTitle(if (Assets.all(this).any { it.id == a.id }) "Karta sprzętu" else "Nowa pozycja")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Zapisz") { _, _ ->
                collect(a, name, inv, code, room, state, notes)
                Assets.upsert(this, a)
                Assets.setLastRoom(this, a.room)
                build()
                if (Assets.batch(this)) scan()
            }
            .setNegativeButton("Anuluj", null).show()
    }

    private fun collect(a: Asset, name: EditText, inv: EditText, code: EditText, room: EditText, state: String, notes: EditText) {
        a.name = name.text.toString().trim(); a.inv = inv.text.toString().trim(); a.code = code.text.toString().trim()
        a.room = room.text.toString().trim(); a.state = state; a.notes = notes.text.toString().trim()
    }

    private fun takePhoto(a: Asset) {
        val cv = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Sprzęt " + (a.inv.ifBlank { a.code.ifBlank { a.id } }).replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PixelWidget/Sprzęt")
        }
        val u = try { contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv) } catch (_: Throwable) { null }
        if (u == null) { Toaster.show(this, "Nie mogę utworzyć pliku zdjęcia"); return }
        photoFor = a; pendingPhoto = u
        try { startActivityForResult(Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT, u).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION), 82) }
        catch (_: Throwable) { Toaster.show(this, "Brak aparatu"); try { contentResolver.delete(u, null, null) } catch (_: Throwable) {} }
    }

    private fun showPhoto(a: Asset) {
        try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(a.photo), "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: Throwable) {}
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 81 && resultCode == RESULT_OK) data?.data?.let { u ->
            val ok = try { contentResolver.openOutputStream(u, "wt")?.use { it.write(Assets.csv(Assets.all(this)).toByteArray()) } != null } catch (_: Throwable) { false }
            Toaster.show(this, if (ok) "Zapisano listę sprzętu" else "Nie udało się zapisać")
        }
        if (requestCode == 82) {
            val a = photoFor; val u = pendingPhoto
            photoFor = null; pendingPhoto = null
            if (a != null && u != null) {
                if (resultCode == RESULT_OK) { a.photo = u.toString(); Assets.upsert(this, a); build(); edit(a) }
                else try { contentResolver.delete(u, null, null) } catch (_: Throwable) {}
            }
        }
    }
}
