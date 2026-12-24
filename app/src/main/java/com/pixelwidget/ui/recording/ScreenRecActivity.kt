package com.pixelwidget.ui.recording

import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import com.pixelwidget.core.Format
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.recording.Transcriber
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Screen
import com.pixelwidget.system.recording.CallEngine
import com.pixelwidget.system.recording.ScreenRecPrefs
import com.pixelwidget.system.recording.ScreenRecService
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.tiles.Tools
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Narzędzie „Nagrywanie ekranu”: duży przycisk, wybór dźwięku, ustawienia i lista nagrań. */
class ScreenRecActivity : Activity() {
    companion object {
        private const val REQ_PROJ = 41
        private const val REQ_MIC = 42
    }

    private lateinit var ui: Ui
    private lateinit var root: LinearLayout
    private lateinit var scroll: ScrollView
    private val h = Handler(Looper.getMainLooper())
    private var optsOpen = false
    private var timer: TextView? = null
    private val listener: () -> Unit = { h.post { if (!isFinishing) build() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        try { window.statusBarColor = Ui.BG; window.navigationBarColor = Ui.BG } catch (_: Throwable) {}
        scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(28)) }
        scroll.addView(root)
        setContentView(scroll)
        optsOpen = intent.getBooleanExtra(Extra.SETTINGS, false)
        build()
        if (intent.getBooleanExtra(Extra.QUICK, false) && ScreenRecService.state == ScreenRecService.State.IDLE) startFlow()
    }

    override fun onResume() {
        super.onResume()
        ScreenRecService.addListener(listener)
        build()
        h.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ScreenRecService.removeListener(listener)
        h.removeCallbacks(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            timer?.text = Format.duration(ScreenRecService.elapsedMs())
            h.postDelayed(this, 500)
        }
    }

    private fun build() {
        root.removeAllViews()
        timer = null
        val head = ui.hbox()
        head.addView(ImageView(this).apply { setImageBitmap(Tools.icon(this@ScreenRecActivity, "screenrec", Tools.theme(this@ScreenRecActivity), ui.dp(44), false)) },
            LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
        head.addView(ui.title("Nagrywanie ekranu").apply { setPadding(ui.dp(12), 0, 0, 0) }, ui.weight())
        root.addView(head)
        root.addView(ui.hint("🧪 Funkcja eksperymentalna — w fazie testów, może jeszcze nie działać niezawodnie.", Ui.ACCENT, 13f), ui.lp(6))

        val st = ScreenRecService.state
        val card = ui.card(18)
        card.gravity = Gravity.CENTER_HORIZONTAL
        if (st == ScreenRecService.State.IDLE) {
            val big = TextView(this).apply {
                text = "●"; textSize = 64f; setTextColor(Color.WHITE); includeFontPadding = false; gravity = Gravity.CENTER
                background = ui.touchBg(0xFFE5484D.toInt(), 60)
                contentDescription = "Nagrywaj"
                setOnClickListener { ui.tick(it); startFlow() }
            }
            card.addView(big, LinearLayout.LayoutParams(ui.dp(96), ui.dp(96)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            card.addView(ui.text("Nagrywaj", 18f, Ui.FG, true).apply { gravity = Gravity.CENTER }, ui.lp(10))
            val cd = ScreenRecPrefs.countdown(this)
            card.addView(ui.hint((if (cd > 0) "Odliczanie $cd s · " else "") + "sterowanie w powiadomieniu" +
                (if (ScreenRecPrefs.bubble(this) && Settings.canDrawOverlays(this)) " i w pływającym przycisku" else "")).apply { gravity = Gravity.CENTER }, ui.lp(2))
        } else {
            card.addView(ui.text(when (st) { ScreenRecService.State.COUNTDOWN -> "Za chwilę start…"; ScreenRecService.State.PAUSED -> "Wstrzymane"; else -> "● Nagrywam" }, 16f,
                if (st == ScreenRecService.State.RECORDING) 0xFFFF6B70.toInt() else Ui.DIM, true).apply { gravity = Gravity.CENTER })
            timer = ui.text(Format.duration(ScreenRecService.elapsedMs()), 44f, Ui.FG, true).apply { gravity = Gravity.CENTER; typeface = android.graphics.Typeface.MONOSPACE }
            card.addView(timer, ui.lp(4))
            val r = ui.hbox()
            if (st == ScreenRecService.State.RECORDING) r.addView(ui.button("❚❚  Pauza") { ScreenRecService.send(this, ScreenRecService.ACTION_PAUSE) }, ui.weight())
            if (st == ScreenRecService.State.PAUSED) r.addView(ui.button("▶  Wznów", true) { ScreenRecService.send(this, ScreenRecService.ACTION_RESUME) }, ui.weight())
            r.addView(ui.button(if (st == ScreenRecService.State.COUNTDOWN) "Anuluj" else "■  Zakończ i zapisz", st != ScreenRecService.State.PAUSED) {
                ScreenRecService.send(this, ScreenRecService.ACTION_STOP)
            }, ui.weight(1f, if (st == ScreenRecService.State.COUNTDOWN) 0 else 8))
            card.addView(r, ui.lp(14))
        }
        root.addView(card, ui.lp(14))
        ScreenRecService.lastError?.let { root.addView(ui.hint("⚠ $it", 0xFFFFC043.toInt()), ui.lp(8)) }

        // dźwięk — najważniejszy wybór, zawsze na wierzchu
        root.addView(ui.header("Dźwięk"))
        val mode = ScreenRecPrefs.audio(this)
        val ac = ui.card(6)
        for ((i, a) in ScreenRecPrefs.AUDIO.withIndex()) {
            if (i > 0) ac.addView(ui.divider())
            val sub = when (a.first) {
                "system_mic" -> "Filmy, gry, aplikacje i Twój głos. Echo z głośnika jest usuwane — najczyściej w słuchawkach"
                "system" -> "Tylko to, co gra w telefonie — bez mikrofonu, bez szumów z otoczenia"
                "all" -> if (CallEngine.paired(this)) "Twój głos, rozmówca (telefon, WhatsApp, Messenger, Meet) i dźwięki telefonu. Rozmówca — gdy od restartu telefon choć raz połączył się z Wi‑Fi"
                    else "Twój głos i dźwięki telefonu. Rozmówcę dodasz po jednorazowej konfiguracji „Nagrywania rozmów”"
                "mic" -> "Tylko Twój głos (i to, co słychać z głośnika)"
                else -> "Sam obraz"
            }
            ac.addView(ui.row(if (a.first == mode) "◉" else "○", a.second, sub, null, {
                ScreenRecPrefs.set(this, "audio", a.first)
                if (a.first != "none" && !ScreenRecService.micAllowed(this)) requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC)
                build()
            }))
        }
        root.addView(ac, ui.lp(6))
        if (ScreenRecPrefs.wantsPeer(mode)) {
            root.addView(ui.explain(if (CallEngine.paired(this))
                "Głos rozmówcy pobieram tak jak przy nagrywaniu rozmów (proces pomocniczy), więc słychać obie strony — także w aplikacjach, które blokują zwykłe nagrywanie. Gdy proces pomocniczy nie działa, nagram Twój głos i dźwięki telefonu (bez rozmówcy) — powiadomienie pokaże to znaczkiem ✗."
                else "Najpierw sparuj „Nagrywanie rozmów” (Narzędzia → Nagrywanie rozmów → kreator). Do tego czasu nagram zwykły dźwięk telefonu i mikrofon.", Ui.DIM), ui.lp(6))
            if (!CallEngine.paired(this)) root.addView(ui.button("Skonfiguruj nagrywanie rozmów ›") { startActivity(Screen.CALL_REC.intent(this)) }, ui.lp(6))
        } else if (ScreenRecPrefs.usesSystem(mode)) root.addView(ui.explain(
            "Dźwięk telefonu obejmuje filmy, muzykę, gry i większość aplikacji. Android nie pozwala zwykłym aplikacjom nagrać głosu rozmówcy " +
                "w WhatsAppie, Messengerze czy Meet ani dźwięku aplikacji, które blokują nagrywanie (np. niektóre serwisy z filmami). " +
                "Żeby nagrać też rozmówcę, wybierz „Wszystko”."
        ), ui.lp(6))

        // ustawienia
        root.addView(ui.link((if (optsOpen) "▴ " else "▾ ") + "Ustawienia: " + summary(), Ui.ACCENT) { optsOpen = !optsOpen; build() }
            .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(12))
        if (optsOpen) options()

        recordings()
    }

    private fun summary(): String {
        val res = ScreenRecPrefs.RES.first { it.first == ScreenRecPrefs.res(this) }.second
        val q = ScreenRecPrefs.QUALITY.first { it.first == ScreenRecPrefs.quality(this) }.second.lowercase()
        return "$res · ${ScreenRecPrefs.fps(this)} kl/s · $q"
    }

    private fun sw(t: String, v: Boolean, f: (Boolean) -> Unit) = Switch(this).apply {
        text = t; isChecked = v; setTextColor(Ui.FG); textSize = 15f
        setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10))
        setOnCheckedChangeListener { _, c -> f(c) }
    }

    private fun options() {
        val c = ui.card(14)
        c.addView(ui.text("Rozdzielczość", 14f, Ui.DIM))
        c.addView(ui.segmented(ScreenRecPrefs.RES.map { it.second }, ScreenRecPrefs.RES.indexOfFirst { it.first == ScreenRecPrefs.res(this) }) {
            ScreenRecPrefs.set(this, "res", ScreenRecPrefs.RES[it].first); build()
        }, ui.lp(6))
        c.addView(ui.text("Jakość", 14f, Ui.DIM), ui.lp(12))
        c.addView(ui.segmented(ScreenRecPrefs.QUALITY.map { it.second }, ScreenRecPrefs.QUALITY.indexOfFirst { it.first == ScreenRecPrefs.quality(this) }) {
            ScreenRecPrefs.set(this, "quality", ScreenRecPrefs.QUALITY[it].first); build()
        }, ui.lp(6))
        c.addView(ui.text("Płynność", 14f, Ui.DIM), ui.lp(12))
        val fpsOpts = listOf(30, 60)
        c.addView(ui.segmented(fpsOpts.map { "$it kl/s" }, fpsOpts.indexOf(ScreenRecPrefs.fps(this)).coerceAtLeast(0)) {
            ScreenRecPrefs.set(this, "fps", fpsOpts[it]); build()
        }, ui.lp(6))
        c.addView(ui.text("Odliczanie przed startem", 14f, Ui.DIM), ui.lp(12))
        val cdOpts = listOf(0, 3, 5)
        c.addView(ui.segmented(cdOpts.map { if (it == 0) "Brak" else "$it s" }, cdOpts.indexOf(ScreenRecPrefs.countdown(this)).coerceAtLeast(0)) {
            ScreenRecPrefs.set(this, "countdown", cdOpts[it]); build()
        }, ui.lp(6))
        c.addView(sw("Pływający przycisk (pauza i stop nad innymi aplikacjami)", ScreenRecPrefs.bubble(this)) {
            ScreenRecPrefs.set(this, "bubble", it)
            if (it && !Settings.canDrawOverlays(this)) try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Throwable) {}
        }, ui.lp(10))
        c.addView(sw("Zakończ po wyłączeniu ekranu", ScreenRecPrefs.stopOnScreenOff(this)) { ScreenRecPrefs.set(this, "screenOff", it) })
        c.addView(sw("Po nagraniu zamień mowę na tekst (w tle, wymaga Androida 13+)", ScreenRecPrefs.autoText(this)) { ScreenRecPrefs.set(this, "autoText", it) })
        c.addView(ui.hint("Pływający przycisk widać na nagraniu — przeciągnij go w róg albo steruj z powiadomienia. Szybki start: kafelek „Nagraj ekran” w szybkich ustawieniach."), ui.lp(6))
        root.addView(c, ui.lp(6))
    }

    // ---------- lista nagrań ----------

    private class Item(val uri: Uri, val name: String, val date: Long, val durMs: Long, val size: Long)

    private fun loadItems(): List<Item> {
        val out = ArrayList<Item>()
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE),
                    "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("Movies/PixelWidget%"), "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
                    while (c.moveToNext() && out.size < 30) {
                        out.add(Item(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)), c.getString(1) ?: "", c.getLong(2) * 1000, c.getLong(3), c.getLong(4)))
                    }
                }
            } catch (_: Throwable) {}
        } else {
            val dir = java.io.File(getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES), "PixelWidget")
            for (f in (dir.listFiles() ?: emptyArray()).sortedByDescending { it.lastModified() }.take(30))
                out.add(Item(Uri.fromFile(f), f.name, f.lastModified(), 0, f.length()))
        }
        return out
    }

    private fun recordings() {
        root.addView(ui.header("Nagrania"))
        val box = ui.vbox()
        root.addView(box)
        Thread {
            val items = loadItems()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (items.isEmpty()) { box.addView(ui.hint("Jeszcze nic nie nagrano. Filmy trafiają do galerii: Filmy/PixelWidget.")); return@runOnUiThread }
                val c = ui.card(6)
                val df = SimpleDateFormat("d MMM, HH:mm", Locale("pl"))
                for ((i, it) in items.withIndex()) {
                    if (i > 0) c.addView(ui.divider())
                    val sub = df.format(Date(it.date)) + (if (it.durMs > 0) " · " + Format.duration(it.durMs) else "") + " · " + Format.megabytes(it.size) +
                        RecordingsUi.meta(it.name, Transcriber.get(this, it.name))
                    c.addView(ui.row("🎬", it.name.removeSuffix(".mp4"), sub, "▶", { play(it.uri) }, { itemMenu(it) }))
                }
                box.addView(c)
                box.addView(ui.hint("Przytrzymaj nagranie: zamień mowę na tekst, udostępnij albo usuń."), ui.lp(4))
            }
        }.start()
    }

    private fun play(u: Uri) {
        try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        catch (_: Throwable) { Toaster.show(this, "Brak odtwarzacza wideo") }
    }

    private fun itemMenu(it: Item) {
        val tx = Transcriber.get(this, it.name)
        val items = arrayListOf("Odtwórz", "Udostępnij", "Usuń", if (tx == null) "Zamień mowę na tekst" else "Zamień na tekst jeszcze raz")
        if (tx != null) items += "Pokaż tekst"
        android.app.AlertDialog.Builder(this).setTitle(it.name)
            .setItems(items.toTypedArray()) { _, w ->
                when (w) {
                    3 -> TranscribeUi.transcribe(this, it.uri, it.name, false) { build() }
                    4 -> if (tx != null) TranscribeUi.show(this, it.name, tx)
                    0 -> play(it.uri)
                    1 -> try {
                        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Udostępnij nagranie"))
                    } catch (_: Throwable) {}
                    2 -> android.app.AlertDialog.Builder(this).setTitle("Usunąć nagranie?").setMessage(it.name)
                        .setPositiveButton("Usuń") { _, _ ->
                            try { if (it.uri.scheme == "file") java.io.File(it.uri.path!!).delete() else contentResolver.delete(it.uri, null, null) } catch (_: Throwable) {}
                            build()
                        }.setNegativeButton("Anuluj", null).show()
                }
            }.show()
    }

    // ---------- start ----------

    private fun startFlow() {
        ScreenRecService.lastError = null
        val mode = ScreenRecPrefs.audio(this)
        if (mode != "none" && !ScreenRecService.micAllowed(this)) {
            requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_PROJ)   // po odpowiedzi — dalej
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        try { startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJ) } catch (_: Throwable) { Toaster.show(this, "Ten telefon nie pozwala nagrywać ekranu") }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PROJ) {
            if (!ScreenRecService.micAllowed(this)) Toaster.show(this, "Bez zgody na mikrofon nagram sam obraz")
            val mpm = getSystemService(MediaProjectionManager::class.java)
            try { startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJ) } catch (_: Throwable) {}
        }
        build()
    }

    @Deprecated("Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJ) return
        if (resultCode != RESULT_OK || data == null) { Toaster.show(this, "Nagrywanie anulowane"); return }
        val i = Intent(this, ScreenRecService::class.java).setAction(ScreenRecService.ACTION_START)
            .putExtra(ScreenRecService.EXTRA_CODE, resultCode).putExtra(ScreenRecService.EXTRA_DATA, data)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
        } catch (t: Throwable) { Toaster.show(this, "Nie udało się zacząć: ${t.message}"); return }
        // ekran narzędzia schodzi z drogi — nagrywasz to, co chcesz pokazać
        if (intent.getBooleanExtra(Extra.QUICK, false)) finish() else moveTaskToBack(true)
    }
}
