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
        val sv = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(18), ui.dp(16), ui.dp(28)) }
        sv.addView(root)
        setContentView(sv)
        build()
        if (intent.getBooleanExtra("quick", false)) scan()
    }

    private fun build() {
        root.removeAllViews()
        val head = ui.hbox()
        head.addView(ImageView(this).apply { setImageBitmap(Tools.icon(this@ScannerActivity, "scanner", Tools.theme(this@ScannerActivity), ui.dp(44), false)) }, LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)))
        head.addView(ui.title("Skaner sprzętu").apply { setPadding(ui.dp(12), 0, 0, 0) }, ui.weight())
        root.addView(head)
        val r = ui.hbox()
        r.addView(ui.button("📷  Skanuj kod", true) { scan() }, ui.weight(1.4f))
        r.addView(ui.button("+ Ręcznie") { edit(newAsset("")) }, ui.weight(1f, 8))
        root.addView(r, ui.lp(14))
        root.addView(Switch(this).apply {
            text = "Inwentaryzacja: po zapisaniu od razu skanuj następny"; isChecked = Assets.batch(this@ScannerActivity); setTextColor(Ui.FG); textSize = 15f
            setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(4))
            setOnCheckedChangeListener { _, v -> Assets.setBatch(this@ScannerActivity, v) }
        }, ui.lp(6))
        val all = Assets.all(this)
        root.addView(ui.header("Sprzęt (${all.size})"))
        val search = EditText(this).apply {
            hint = "Szukaj: kod, numer, nazwa, sala…"; setText(query); setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 15f; setSingleLine()
            background = ui.rounded(Ui.CARD, 12); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s.toString(); fill() }
            })
        }
        root.addView(search, ui.lp(4))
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

    private fun onCode(code: String, bc: Barcode) {
        if (code.isBlank()) return
        val existing = Assets.byCode(this, code)
        if (existing != null) { Toaster.show(this, "Znaleziono w spisie"); edit(existing); return }
        // QR z adresem / tekstem: zapytaj, czy to sprzęt
        if (bc.valueType == Barcode.TYPE_URL || bc.valueType == Barcode.TYPE_WIFI || bc.valueType == Barcode.TYPE_CONTACT_INFO) {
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
