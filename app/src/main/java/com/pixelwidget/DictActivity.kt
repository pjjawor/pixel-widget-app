package com.pixelwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Narzędzie „Dyktafon”: nagrywanie, pauza, znaczniki, transkrypcja po polsku i wyszukiwanie po treści. */
class DictActivity : Activity() {
    companion object { const val EXTRA_QUICK = "quick" }

    private lateinit var ui: Ui
    private lateinit var root: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private var timer: TextView? = null
    private var wave: WaveView? = null
    private var query = ""
    private var optsOpen = false
    private var listBox: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        try { window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG } catch (_: Throwable) {}
        val sv = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(28)) }
        sv.addView(root)
        setContentView(sv)
        optsOpen = intent.getBooleanExtra("settings", false)
        build()
        if (intent.getBooleanExtra(EXTRA_QUICK, false) && !DictService.recording) startRec()
    }

    override fun onResume() { super.onResume(); items = null; wasRecording = DictService.recording; build(); h.post(tick) }
    override fun onPause() { super.onPause(); h.removeCallbacks(tick) }

    private var wasRecording = false
    private val tick = object : Runnable {
        override fun run() {
            if (DictService.recording != wasRecording) {
                val justSaved = wasRecording && !DictService.recording
                wasRecording = DictService.recording
                items = null   // lista nagrań od nowa (nowy plik)
                build()
                if (justSaved) {
                    val s = DictService.lastSaved
                    Toaster.show(this@DictActivity, if (s != null && DictService.lastError == null) "Zapisano: ${s.substringBeforeLast('.')}" else "Nie zapisano: ${DictService.lastError ?: "błąd zapisu"}")
                }
            }
            timer?.text = fmt(DictService.elapsedMs)
            wave?.invalidate()
            h.postDelayed(this, 100)
        }
    }

    private fun fmt(ms: Long): String { val t = ms / 1000; return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60) }

    private fun startRec() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 61); return
        }
        DictService.send(this, DictService.ACTION_START)
        h.postDelayed({ build() }, 300)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 61 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startRec()
    }

    /** Wykres poziomu na żywo. */
    private inner class WaveView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ACCENT; strokeCap = Paint.Cap.ROUND }
        override fun onDraw(c: Canvas) {
            val vals = DictService.wave.toList()
            val n = 60
            val w = width.toFloat(); val hh = height.toFloat()
            val step = w / n
            p.strokeWidth = step * 0.55f
            val start = maxOf(0, vals.size - n)
            for (i in 0 until n) {
                val v = vals.getOrNull(start + i) ?: 0
                val a = (v / 12000f).coerceIn(0.03f, 1f) * hh * 0.45f
                val x = step * i + step / 2
                p.alpha = if (DictService.paused) 90 else 255
                c.drawLine(x, hh / 2 - a, x, hh / 2 + a, p)
            }
        }
    }

    private fun build() {
        root.removeAllViews()
        timer = null; wave = null
        val head = ui.hbox()
        head.addView(ImageView(this).apply { setImageBitmap(Tools.icon(this@DictActivity, "recorder", Tools.theme(this@DictActivity), ui.dp(44), false)) },
            LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
        head.addView(ui.title("Dyktafon").apply { setPadding(ui.dp(12), 0, 0, 0) }, ui.weight())
        root.addView(head)

        val card = ui.card(18)
        card.gravity = Gravity.CENTER_HORIZONTAL
        if (!DictService.recording) {
            val big = TextView(this).apply {
                text = "●"; textSize = 64f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; includeFontPadding = false
                background = ui.touchBg(0xFFE5484D.toInt(), 60)
                contentDescription = "Nagrywaj"
                setOnClickListener { ui.tick(it); startRec() }
            }
            card.addView(big, LinearLayout.LayoutParams(ui.dp(96), ui.dp(96)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            card.addView(ui.text("Nagraj notatkę", 18f, Ui.FG, true).apply { gravity = Gravity.CENTER }, ui.lp(10))
            card.addView(ui.hint("Nagrywa też przy wygaszonym ekranie. Szybko: kafelek „Dyktafon” w szybkich ustawieniach.").apply { gravity = Gravity.CENTER }, ui.lp(2))
        } else {
            card.addView(ui.text(if (DictService.paused) "❚❚ Wstrzymane" else "● Nagrywam", 16f, if (DictService.paused) Ui.DIM else 0xFFFF6B70.toInt(), true).apply { gravity = Gravity.CENTER })
            timer = ui.text(fmt(DictService.elapsedMs), 44f, Ui.FG, true).apply { gravity = Gravity.CENTER; typeface = android.graphics.Typeface.MONOSPACE }
            card.addView(timer, ui.lp(2))
            wave = WaveView(this)
            card.addView(wave, LinearLayout.LayoutParams(-1, ui.dp(56)).apply { topMargin = ui.dp(8) })
            if (DictService.marks.isNotEmpty()) card.addView(ui.hint("🔖 " + DictService.marks.joinToString("  ") { fmt(it) }).apply { gravity = Gravity.CENTER }, ui.lp(4))
            val r = ui.hbox()
            r.addView(ui.button(if (DictService.paused) "▶ Wznów" else "❚❚ Pauza", DictService.paused) {
                DictService.send(this, if (DictService.paused) DictService.ACTION_RESUME else DictService.ACTION_PAUSE); h.postDelayed({ build() }, 150)
            }, ui.weight())
            r.addView(ui.button("🔖 Znacznik") {
                DictService.send(this, DictService.ACTION_MARK); Toaster.show(this, "Znacznik w ${fmt(DictService.elapsedMs)}"); h.postDelayed({ build() }, 150)
            }, ui.weight(1f, 8))
            r.addView(ui.button("■ Zapisz", !DictService.paused) { DictService.send(this, DictService.ACTION_STOP); h.postDelayed({ build() }, 600) }, ui.weight(1f, 8))
            card.addView(r, ui.lp(12))
            card.addView(ui.hint("Znacznik zapamiętuje ważny moment nagrania — zobaczysz go przy pliku na liście.").apply { gravity = Gravity.CENTER }, ui.lp(6))
        }
        root.addView(card, ui.lp(14))
        DictService.lastError?.let { root.addView(ui.hint("⚠ $it", 0xFFFFC043.toInt()), ui.lp(6)) }

        root.addView(ui.link((if (optsOpen) "▴ " else "▾ ") + "Ustawienia: " + DictPrefs.QUALITY.first { it.first == DictPrefs.quality(this) }.second.lowercase() +
            " · " + AudioFile.FORMATS.first { it.first == DictPrefs.format(this) }.second.substringBefore(" ("), Ui.ACCENT) { optsOpen = !optsOpen; build() }
            .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(4))
        if (optsOpen) {
            val c = ui.card(14)
            c.addView(ui.text("Jakość", 14f, Ui.DIM))
            c.addView(ui.segmented(DictPrefs.QUALITY.map { it.second }, DictPrefs.QUALITY.indexOfFirst { it.first == DictPrefs.quality(this) }) { DictPrefs.set(this, "quality", DictPrefs.QUALITY[it].first); build() }, ui.lp(6))
            c.addView(ui.hint("„Mowa”: wyciszony szum, małe pliki, najlepsza do transkrypcji. „Wysoka”: pełne pasmo (muzyka, otoczenie)."), ui.lp(4))
            c.addView(ui.text("Format", 14f, Ui.DIM), ui.lp(10))
            c.addView(ui.segmented(AudioFile.FORMATS.map { it.second.substringBefore(" (") }, AudioFile.FORMATS.indexOfFirst { it.first == DictPrefs.format(this) }) { DictPrefs.set(this, "format", AudioFile.FORMATS[it].first); build() }, ui.lp(6))
            c.addView(Switch(this).apply {
                text = "Po zapisaniu od razu zamień na tekst"; isChecked = DictPrefs.autoTranscribe(this@DictActivity); setTextColor(Ui.FG); textSize = 15f
                setPadding(ui.dp(4), ui.dp(12), ui.dp(4), ui.dp(4))
                setOnCheckedChangeListener { _, v -> DictPrefs.set(this@DictActivity, "autoText", v) }
            }, ui.lp(6))
            c.addView(ui.hint(when {
                !Transcriber.supported(this) -> "Transkrypcja wymaga Androida 13+ i usługi rozpoznawania mowy (Google)."
                Transcriber.offline(this) -> "✓ Rozpoznawanie mowy na telefonie dostępne — transkrypcja działa bez internetu (jeśli pobrany jest polski pakiet)."
                else -> "Transkrypcja przez rozpoznawanie mowy Google. Bez internetu: Ustawienia Google → Rozpoznawanie mowy offline → polski."
            }), ui.lp(4))
            root.addView(c, ui.lp(6))
        }

        root.addView(ui.header("Notatki"))
        val search = EditText(this).apply {
            hint = "Szukaj w nazwach i treści…"; setText(query); setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 15f
            background = ui.rounded(Ui.CARD, 12); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)); setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s.toString(); fillList() }
            })
        }
        root.addView(search, ui.lp(4))
        listBox = ui.vbox()
        root.addView(listBox, ui.lp(8))
        fillList()
    }

    private var items: List<AudioFile.Item>? = null

    private fun fillList() {
        val box = listBox ?: return
        val loaded = items
        if (loaded == null) {
            Thread {
                val all = AudioFile.list(this, DictService.FOLDER) + AudioFile.list(this, CallRec.FOLDER)
                runOnUiThread { items = all.sortedByDescending { it.date }; fillList() }
            }.start()
            return
        }
        box.removeAllViews()
        val texts = Transcriber.all(this)
        val q = query.trim().lowercase()
        val shown = loaded.filter { q.isEmpty() || it.name.lowercase().contains(q) || texts[it.name]?.lowercase()?.contains(q) == true }
        if (shown.isEmpty()) { box.addView(ui.hint(if (loaded.isEmpty()) "Jeszcze nic nie nagrano. Pliki: Nagrania/PixelWidget/Dyktafon." else "Nic nie pasuje do „$query”.")); return }
        val c = ui.card(6)
        val df = SimpleDateFormat("d MMM, HH:mm", Locale("pl"))
        for ((i, it) in shown.take(60).withIndex()) {
            if (i > 0) c.addView(ui.divider())
            val tx = texts[it.name]
            val marks = DictPrefs.marks(this, it.name)
            val sub = df.format(Date(it.date)) + (if (it.durMs > 0) " · " + fmt(it.durMs) else "") +
                (if (marks.isNotEmpty()) " · 🔖 " + marks.joinToString(" ") { m -> fmt(m) } else "") + RecordingsUi.meta(it.name, tx)
            c.addView(ui.row(if (it.uri.toString().contains("Rozmowy") || it.name.contains("(")) "📞" else "🎙", it.name.substringBeforeLast('.'), sub, "▶", { play(it) }, { menu(it) }))
        }
        box.addView(c)
        box.addView(ui.hint("Przytrzymaj nagranie: zamień na tekst, kopiuj, udostępnij, usuń. Wyszukiwanie obejmuje też nagrane rozmowy."), ui.lp(4))
    }

    private fun play(it: AudioFile.Item) {
        val mime = when { it.name.endsWith(".ogg") -> "audio/ogg"; it.name.endsWith(".wav") -> "audio/wav"; else -> "audio/mp4" }
        try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(it.uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: Throwable) { Toaster.show(this, "Brak odtwarzacza") }
    }

    private fun menu(it: AudioFile.Item) {
        val tx = Transcriber.get(this, it.name)
        val opts = ArrayList<Pair<String, () -> Unit>>()
        fun o(l: String, f: () -> Unit) { opts.add(Pair(l, f)) }
        o("Odtwórz") { play(it) }
        if (tx != null) o("Pokaż tekst") { showText(it.name, tx) }
        o(if (tx == null) "Zamień na tekst" else "Zamień na tekst jeszcze raz") { transcribe(it) }
        o("Udostępnij nagranie") {
            try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("audio/*").putExtra(Intent.EXTRA_STREAM, it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Udostępnij")) } catch (_: Throwable) {}
        }
        o("Usuń") {
            AlertDialog.Builder(this).setTitle("Usunąć nagranie?").setMessage(it.name)
                .setPositiveButton("Usuń") { _, _ -> AudioFile.delete(this, it.uri); items = null; build() }.setNegativeButton("Anuluj", null).show()
        }
        AlertDialog.Builder(this).setTitle(it.name.substringBeforeLast('.')).setItems(opts.map { p -> p.first }.toTypedArray()) { _, w -> opts[w].second() }.show()
    }

    private fun showText(name: String, tx: String) {
        val tv = TextView(this).apply { text = tx; textSize = 16f; setTextIsSelectable(true); setPadding(ui.dp(22), ui.dp(12), ui.dp(22), ui.dp(4)) }
        AlertDialog.Builder(this).setTitle(name.substringBeforeLast('.')).setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Kopiuj") { _, _ ->
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Notatka", tx)); Toaster.show(this, "Skopiowano")
            }
            .setNeutralButton("Udostępnij") { _, _ -> try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, tx), "Udostępnij tekst")) } catch (_: Throwable) {} }
            .setNegativeButton("Zamknij", null).show()
    }

    private fun transcribe(it: AudioFile.Item) {
        if (!Transcriber.supported(this)) { Toaster.show(this, "Transkrypcja wymaga Androida 13+ i usługi rozpoznawania mowy"); return }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 62); return }
        val tv = TextView(this).apply { text = "Rozpoznaję mowę…"; textSize = 15f; setPadding(ui.dp(22), ui.dp(12), ui.dp(22), ui.dp(4)) }
        var job: Transcriber.Job? = null
        val dlg = AlertDialog.Builder(this).setTitle("Zamieniam na tekst").setView(ScrollView(this).apply { addView(tv) })
            .setNegativeButton("Przerwij") { _, _ -> job?.cancel?.invoke() }.setCancelable(false).show()
        job = Transcriber.run(this, it.uri, { partial -> runOnUiThread { tv.text = partial } }) { text, err ->
            runOnUiThread {
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (text != null) { Transcriber.set(this, it.name, text); showText(it.name, text); fillList() }
                else Toaster.show(this, err ?: "Nie udało się")
            }
        }
    }
}
