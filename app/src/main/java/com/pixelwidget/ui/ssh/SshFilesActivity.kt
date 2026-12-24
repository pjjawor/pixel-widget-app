package com.pixelwidget.ui.ssh

import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.jcraft.jsch.Session
import com.pixelwidget.core.Format
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.ssh.Ssh
import com.pixelwidget.data.ssh.SshFiles
import com.pixelwidget.data.ssh.SshManager
import com.pixelwidget.data.ssh.SshStore
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Nav
import com.pixelwidget.ui.kit.Ui
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Pliki na serwerze: przeglądanie, pobieranie do „Pobrane”, wysyłanie, podgląd i edycja małych plików tekstowych. */
class SshFilesActivity : SshBase() {
    companion object {
        const val REQ_UP = 903; private const val MAX_TEXT = 512 * 1024
        fun name(s: String): String? = s.trim().takeIf { it.isNotEmpty() && it != "." && it != ".." && '/' !in it }
    }

    private lateinit var sv: ScrollView
    private lateinit var root: LinearLayout
    private var pr: SshStore.Profile? = null
    private var own: Session? = null
    private var files: SshFiles? = null
    private var path = ""
    private var list: List<SshFiles.Entry> = emptyList()
    private var busy: String? = "Łączę…"
    private var error: String? = null
    private var hidden = false
    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var stop = false
    private var progress: ProgressBar? = null; private var progressText: TextView? = null
    private var editor: (() -> Unit)? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); val (s, r) = page(); sv = s; root = r; setContentView(sv)
        pr = SshManager.find(this, intent.getStringExtra("profile") ?: ""); hidden = SshStore.p(this).getBoolean("f_hidden", false)
        if (pr == null) { finish(); return }
        render(); whenUnlocked { go(null) }
    }

    override fun onDestroy() { super.onDestroy(); stop = true; val f = files; val s = own; Thread { f?.close(); try { s?.disconnect() } catch (_: Throwable) {} }.start(); io.shutdown() }

    @Deprecated("") override fun onBackPressed() {
        editor?.let { it(); return }
        if (busy == null && error == null && path != "/" && path.isNotEmpty() && path != start) go(SshFiles.parent(path)) else @Suppress("DEPRECATION") super.onBackPressed()
    }
    private var start = ""

    /** Kolejka operacji na jednym połączeniu; po zerwaniu łączy się ponownie. */
    private fun <T> job(label: String, work: (SshFiles) -> T, done: (Result<T>) -> Unit) {
        busy = label; render()
        try { io.execute {
            val r = runCatching {
                var f = files
                if (f == null || try { f.home(); false } catch (_: Throwable) { true }) {
                    f?.close(); val p = pr!!
                    val s = SshManager.sessions.firstOrNull { it.profile.id == p.id && it.live() != null }?.live() ?: own?.takeIf { it.isConnected } ?: Ssh.connect(applicationContext, p, SshManager.ask).also { own = it }
                    f = SshFiles(s); files = f
                }
                work(f)
            }
            runOnUiThread { if (!isDestroyed) { busy = null; done(r) } }
        } } catch (_: Throwable) {}
    }

    private fun go(to: String?) = job("Otwieram…", { f ->
        val p = to ?: pr!!.folder.ifBlank { null }?.let { if (it.startsWith("~")) f.home() + it.drop(1) else it }?.takeIf { f.exists(it) } ?: f.home()
        p to f.list(p)
    }) { r -> r.onSuccess { (p, l) -> val same = p == path; path = p; if (start.isEmpty()) start = p; list = l; error = null; render(); if (!same) sv.scrollTo(0, 0) }.onFailure { fail(it, to) } }

    private fun fail(t: Throwable, to: String? = null) {
        val m = nice(t)
        if (list.isEmpty() && path.isEmpty()) { error = m; render() } else { render(); AlertDialog.Builder(this).setTitle("Nie udało się").setMessage(m).setPositiveButton("OK", null).show() }
    }

    private fun nice(t: Throwable): String {
        val m = generateSequence(t) { it.cause }.joinToString(" ") { it.message ?: "" }
        return when { "Permission denied" in m || "SSH_FX_PERMISSION" in m -> "Brak uprawnień do tego pliku lub folderu."; "No such file" in m -> "Nie ma takiego pliku."; "Failure" == m.trim() -> "Serwer odmówił (np. folder nie jest pusty albo nazwa jest zajęta)."; "toobig" in m -> "Plik jest za duży do podglądu — pobierz go."; "subsystem" in m -> "Ten serwer nie obsługuje przesyłania plików (SFTP)."; else -> Ssh.explain(t, pr) }
    }

    private fun render() {
        editor = null; root.removeAllViews()
        val h = topBar(pr!!.title) { finish() }
        h.addView(ui.link("⋮", Ui.FG) { menu() }.apply { textSize = 22f; contentDescription = "Więcej" }); root.addView(h)
        if (path.isNotEmpty()) root.addView(crumbs())
        busy?.let { b ->
            val r = ui.hbox().apply { setPadding(ui.dp(4), ui.dp(8), 0, ui.dp(4)) }
            progressText = ui.text(b, 14f, Ui.DIM); r.addView(progressText, ui.weight()); if (progress != null) r.addView(ui.link("Przerwij") { stop = true })
            root.addView(r); progress?.let { (it.parent as? android.view.ViewGroup)?.removeView(it); root.addView(it, LinearLayout.LayoutParams(-1, ui.dp(8))) }
        }
        error?.let { e -> root.addView(ui.card(18).apply { addView(ui.text(e, 16f)); addView(ui.button("Spróbuj ponownie", true) { error = null; go(null) }, ui.lp(12).apply { bottomMargin = ui.dp(8) }) }, ui.lp(16)); return }
        if (path.isEmpty()) return
        val shown = list.filter { hidden || !it.name.startsWith(".") }
        val c = ui.card(6)
        if (path != "/") c.addView(ui.row("⤴", "Folder wyżej", null, null, { go(SshFiles.parent(path)) }))
        val df = SimpleDateFormat("d MMM yyyy, HH:mm", Locale("pl"))
        for (e in shown.take(500)) {
            if (c.childCount > 0) c.addView(ui.divider())
            val sub = (if (e.dir) "" else Format.bytes(e.size) + " · ") + df.format(Date(e.mtime)) + if (e.link) " · dowiązanie" else ""
            val full = SshFiles.join(path, e.name)
            val r = ui.row(if (e.dir) "📁" else icon(e.name), e.name, sub, null, { if (e.dir) go(full) else fileMenu(e) }, { fileMenu(e) })
            c.addView(r)
        }
        root.addView(c, ui.lp(8))
        val hid = list.size - shown.size
        root.addView(ui.hint(when { list.isEmpty() -> "Folder jest pusty."; shown.size > 500 -> "Pokazuję pierwsze 500 z ${shown.size}."; hid > 0 -> "Ukryte pliki: $hid (⋮ → Pokaż ukryte)."; else -> "Elementów: ${shown.size}" }))
        val b = ui.hbox(); b.addView(ui.button("↑ Wyślij plik", true) { upload() }, ui.weight()); b.addView(ui.button("+ Folder") { mkdir() }, ui.weight(1f, 8)); root.addView(b, ui.lp(14))
    }

    private fun icon(n: String) = when (n.substringAfterLast('.', "").lowercase()) { "jpg", "jpeg", "png", "gif", "webp", "heic" -> "🖼"; "mp4", "mkv", "avi", "mov" -> "🎬"; "mp3", "flac", "ogg", "wav", "m4a" -> "🎵"; "zip", "gz", "tar", "xz", "7z", "rar", "bz2" -> "🗜"; "sh", "py", "js", "php", "kt", "java", "c", "go", "rb" -> "📜"; else -> "📄" }

    /** Ścieżka jako klikalne części. */
    private fun crumbs(): View {
        val parts = path.split('/').filter { it.isNotEmpty() }; val v = ArrayList<View>()
        v += ui.chip("/", parts.isEmpty(), false) { go("/") }
        for ((i, p) in parts.withIndex()) v += ui.chip(p, i == parts.size - 1, false) { go("/" + parts.take(i + 1).joinToString("/")) }
        return ui.chipRow(*v.toTypedArray()).also { s -> s.post { (s as android.widget.HorizontalScrollView).fullScroll(View.FOCUS_RIGHT) } }
    }

    private fun menu() {
        if (path.isEmpty()) return
        val it = listOf<Pair<String, () -> Unit>>("Odśwież" to { go(path) }, (if (hidden) "Ukryj pliki z kropką" else "Pokaż ukryte") to { hidden = !hidden; SshStore.p(this).edit().putBoolean("f_hidden", hidden).apply(); render() },
            "Folder domowy" to { }, "Przejdź do ścieżki…" to { ask("Ścieżka", path) { p -> go(p) } }, "Kopiuj ścieżkę" to { copy(path) },
            "Otwieraj ten folder na start" to { pr?.let { p -> if (SshStore.profile(this, p.id) != null) { pr = p.copy(folder = path); SshStore.saveProfile(this, pr!!); Toaster.show(this, "Zapisano") } } },
            "Terminal w tym folderze" to { startActivity(Nav.sshTerminal(this, pr!!.id).putExtra(Extra.COMMAND, "cd ${Ssh.q(path)}\n")) })
        AlertDialog.Builder(this).setItems(it.map { x -> x.first }.toTypedArray()) { _, i -> if (i == 2) job("Otwieram…", { f -> f.home().let { h -> h to f.list(h) } }) { r -> r.onSuccess { (p, l) -> path = p; list = l; render() }.onFailure { t -> fail(t) } } else it[i].second() }.show()
    }

    private fun ask(title: String, v: String, go: (String) -> Unit) {
        val b = ui.vbox(20); val (view, e) = field(title, v); b.addView(view); e.setSelection(e.length())
        AlertDialog.Builder(this).setView(b).setPositiveButton("OK") { _, _ -> go(e.text.toString().trim()) }.setNegativeButton("Anuluj", null).show()
    }

    private fun fileMenu(e: SshFiles.Entry) {
        val full = SshFiles.join(path, e.name); val it = ArrayList<Pair<String, () -> Unit>>()
        if (e.dir) it += "Otwórz" to { go(full) }
        else { if (e.size <= MAX_TEXT) it += "Podgląd i edycja" to { open(e, full) }; it += "Pobierz do telefonu" to { download(e, full) } }
        it += "Zmień nazwę" to { ask("Nowa nazwa", e.name) { n -> val nn = name(n); if (nn == null) Toaster.show(this, "Nieprawidłowa nazwa") else if (list.any { x -> x.name == nn }) Toaster.show(this, "Taka nazwa już istnieje") else if (nn != e.name) job("Zmieniam nazwę…", { f -> f.rename(full, SshFiles.join(path, nn)) }) { r -> after(r) } } }
        it += "Kopiuj ścieżkę" to { copy(full) }
        it += "Usuń" to { AlertDialog.Builder(this).setTitle("Usunąć „${e.name}”?").setMessage(if (e.dir && !e.link) "Folder zniknie razem z całą zawartością. Tego nie da się cofnąć." else "Tego nie da się cofnąć.").setPositiveButton("Usuń") { _, _ -> job("Usuwam…", { f -> f.delete(full, e.dir && !e.link) }) { r -> after(r) } }.setNegativeButton("Anuluj", null).show() }
        AlertDialog.Builder(this).setTitle(e.name).setItems(it.map { x -> x.first }.toTypedArray()) { _, i -> it[i].second() }.show()
    }

    private fun after(r: Result<*>) { r.onSuccess { go(path) }.onFailure { fail(it) } }
    private fun mkdir() = ask("Nazwa folderu", "") { n -> val nn = name(n); if (nn == null) Toaster.show(this, "Nieprawidłowa nazwa") else job("Tworzę…", { f -> f.mkdir(SshFiles.join(path, nn)) }) { after(it) } }

    // ---------- podgląd i edycja ----------

    private fun open(e: SshFiles.Entry, full: String) = job("Otwieram…", { f -> f.read(full, MAX_TEXT) }) { r ->
        r.onSuccess { b -> if (b.any { it == 0.toByte() }) { render(); AlertDialog.Builder(this).setTitle(e.name).setMessage("To nie jest plik tekstowy.").setPositiveButton("Pobierz") { _, _ -> download(e, full) }.setNegativeButton("Zamknij", null).show() } else edit(e, full, String(b, Charsets.UTF_8), b) }.onFailure { fail(it) }
    }

    private fun edit(e: SshFiles.Entry, full: String, text0: String, raw: ByteArray) {
        var saved = text0; root.removeAllViews(); sv.scrollTo(0, 0)
        val utf = text0.toByteArray().contentEquals(raw)     // inne kodowanie niż UTF‑8: tylko podgląd, żeby nie uszkodzić pliku
        val et = android.widget.EditText(this).apply {
            setText(text0); textSize = 13f; typeface = android.graphics.Typeface.MONOSPACE; setTextColor(Ui.FG); gravity = Gravity.TOP; background = ui.rounded(Ui.CARD, 12); setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; isEnabled = utf; contentDescription = "Treść pliku"
        }
        val leave = { render() }
        val close = { if (et.text.toString() == saved) leave() else AlertDialog.Builder(this).setTitle("Odrzucić zmiany?").setPositiveButton("Odrzuć") { _, _ -> leave() }.setNegativeButton("Wróć do edycji", null).show() }
        val h = topBar(e.name) { close() }
        if (utf) h.addView(ui.link("Zapisz") {
            val t = et.text.toString(); Toaster.show(this, "Zapisuję…")
            io.execute { val r = runCatching { files!!.write(full, t.toByteArray()) }; runOnUiThread { if (!isDestroyed) r.onSuccess { saved = t; Toaster.show(this, "Zapisano na serwerze") }.onFailure { AlertDialog.Builder(this).setTitle("Nie zapisano").setMessage(nice(it)).setPositiveButton("OK", null).show() } } }
        }) else root.addView(ui.hint("Plik ma inne kodowanie niż UTF‑8 — tylko podgląd.", Ui.ORANGE))
        root.addView(h, 0); root.addView(et, ui.lp(8)); editor = { close() }
    }

    // ---------- pobieranie i wysyłanie ----------

    private fun tracked(label: String, total: Long): (Long, Long) -> Boolean {
        stop = false; var last = 0L
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; isIndeterminate = total <= 0; progressTintList = android.content.res.ColorStateList.valueOf(Ui.ACCENT) }
        return { d, t -> val now = System.currentTimeMillis(); if (now - last > 150) { last = now; runOnUiThread { if (t > 0) progress?.progress = (1000 * d / t).toInt(); progressText?.text = "$label ${Format.bytes(d)}" + if (t > 0) " z ${Format.bytes(t)}" else "" } }; !stop }
    }

    private fun download(e: SshFiles.Entry, full: String) {
        val pg = tracked("Pobieram", e.size)
        job("Pobieram ${e.name}…", { f -> save(e.name) { o -> f.download(full, o, e.size, pg) } }) { r ->
            progress = null; render()
            r.onSuccess { u -> if (u == null) Toaster.show(this, "Przerwano") else AlertDialog.Builder(this).setTitle("Pobrano").setMessage("${e.name}\nFolder: Pobrane").setPositiveButton("Otwórz") { _, _ ->
                try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, contentResolver.getType(u) ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: Throwable) { Toaster.show(this, "Brak aplikacji do tego pliku") } }.setNegativeButton("OK", null).show() }.onFailure { fail(it) }
        }
    }

    /** Zapis do „Pobrane”; przerwany albo nieudany plik znika. */
    private fun save(name: String, w: (java.io.OutputStream) -> Boolean): Uri? {
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        if (Build.VERSION.SDK_INT >= 29) {
            val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, mime); put(MediaStore.Downloads.IS_PENDING, 1) }) ?: throw java.io.IOException("Nie mogę zapisać w Pobrane")
            try { val ok = contentResolver.openOutputStream(u)!!.use(w); if (!ok) { contentResolver.delete(u, null, null); return null } } catch (t: Throwable) { contentResolver.delete(u, null, null); throw t }
            contentResolver.update(u, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null); return u
        }
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir; val f = java.io.File(dir, name)
        val ok = f.outputStream().use(w); if (!ok) { f.delete(); return null }
        return Uri.fromFile(f)
    }

    private fun upload() { try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), REQ_UP) } catch (_: Throwable) { Toaster.show(this, "Brak aplikacji do wyboru pliku") } }

    @Deprecated("") override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(req, res, data)
        if (req != REQ_UP || res != RESULT_OK || data == null) return
        val us = data.clipData?.let { c -> List(c.itemCount) { c.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        val names = us.map { u -> var n = "plik"; var s = -1L; try { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) { n = it.getString(0) ?: n; if (!it.isNull(1)) s = it.getLong(1) } } } catch (_: Throwable) {}; Triple(u, n.replace('/', '_'), s) }
        val clash = names.filter { n -> list.any { it.name == n.second } }
        fun send() {
            val pg = tracked("Wysyłam", if (names.size == 1) names[0].third else -1)
            job("Wysyłam…", { f -> var ok = true; for ((u, n, s) in names) { if (!ok) break
                // wysyłamy pod nazwą tymczasową, żeby przerwanie nie zostawiło połowy pliku
                val tmp = SshFiles.join(path, ".$n.pw-tmp"); val dst = SshFiles.join(path, n)
                try { ok = contentResolver.openInputStream(u)!!.use { f.upload(it, tmp, s, pg) } } catch (t: Throwable) { try { f.delete(tmp, false) } catch (_: Throwable) {}; throw t }
                if (ok) { if (f.exists(dst)) f.delete(dst, false); f.rename(tmp, dst) } else try { f.delete(tmp, false) } catch (_: Throwable) {} }; ok }) { r -> progress = null; r.onSuccess { Toaster.show(this, if (it) "Wysłano: ${names.size}" else "Przerwano") }; after(r) }
        }
        if (clash.isEmpty()) send() else AlertDialog.Builder(this).setTitle("Zastąpić?").setMessage("Na serwerze już jest: " + clash.joinToString { it.second }).setPositiveButton("Zastąp") { _, _ -> send() }.setNegativeButton("Anuluj", null).show()
    }
}
