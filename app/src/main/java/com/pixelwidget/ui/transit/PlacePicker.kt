package com.pixelwidget.ui.transit

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.core.GeoFix
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.transit.Places
import com.pixelwidget.ui.kit.Ui
import kotlin.math.roundToInt

/** Wybór miejsca: wyszukiwarka, ulubione, ostatnie. */
class PlacePicker(host: TransitActivity) : TransitPart(host) {
    fun coords(pl: Places.Place): Pair<Double, Double>? = if (pl.isMy) fix?.let { it.lat to it.lon } else pl.lat to pl.lon

    fun placeRow(label: String, pl: Places.Place?, icon: String, onClick: () -> Unit): View {
        val sub = when {
            pl == null -> label
            pl.isMy && fix != null -> {
                val age = ((System.currentTimeMillis() - fix!!.time) / 60_000L).toInt()
                "$label · ±${fix!!.accuracy.roundToInt()} m · " + when { age < 1 -> "przed chwilą"; age < 60 -> "$age min temu"; else -> "dawno — odśwież ↻" }
            }
            pl.isMy -> "$label · " + if (locating) "ustalam pozycję…" else "pozycja nieznana"
            pl.kind == Places.STOP && pl.label.isEmpty() -> "$label · przystanek"
            pl.sub.isNotEmpty() && pl.label.isNotEmpty() -> "$label · ${pl.name}"
            pl.sub.isNotEmpty() -> "$label · ${pl.sub}"
            else -> label
        }
        val icon2 = if (pl?.isMy == true) "📍" else icon
        return ui.row(icon2, pl?.title ?: "Wybierz cel…", sub, null, onClick).apply {
            if (pl == null) (getChildAt(1) as? LinearLayout)?.getChildAt(0)?.let { (it as TextView).setTextColor(Ui.DIM) }
        }
    }

    fun openPick(target: String) { pickTarget = target; host.go("pick") }

    fun buildPick() {
        root.addView(ui.link("‹ Wróć") { hideKeyboard(); host.go("plan") }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(ui.title(if (pickTarget == "from") "Skąd jedziesz?" else "Dokąd jedziesz?"))
        val results = ui.vbox()
        val et = EditText(a).apply {
            hint = "Przystanek, adres albo miejsce"
            setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 17f; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = ui.rounded(Ui.CARD, 14, Ui.LINE)
            setPadding(host.dp(14), host.dp(13), host.dp(14), host.dp(13))
        }
        var addrJob: Runnable? = null
        fun render(q: String) {
            results.removeAllViews()
            if (q.isBlank()) {
                results.addView(ui.row("📍", "Moja lokalizacja", if (GeoFix.allowed(a)) "dokładna pozycja z GPS" else "wymaga zgody na lokalizację", null, { choose(Places.Place.my()) }))
                val favs = Places.favorites(a)
                if (favs.isNotEmpty()) {
                    results.addView(ui.header("Ulubione"))
                    for (f in favs) results.addView(placeResult(f, favIcon(f), true))
                }
                val rec = Places.recents(a).filter { r -> favs.none { it.same(r) } }
                if (rec.isNotEmpty()) {
                    results.addView(ui.header("Ostatnio"))
                    for (p in rec) results.addView(placeResult(p, if (p.kind == Places.STOP) "🚏" else "🕘", false))
                }
                results.addView(ui.hint("☆ przy wyniku — zapisz jako 🏠 Dom, 💼 Pracę albo ⭐ ulubione.", Ui.DIM, 12f), ui.lp(10))
                return
            }
            val st = Places.stops(a, q)
            if (st.isNotEmpty()) {
                results.addView(ui.header("Przystanki"))
                for (p in st) results.addView(placeResult(p, "🚏", false))
            }
            if (q.trim().length >= 3) {
                results.addView(ui.header("Adresy i miejsca"))
                val slot = ui.vbox()
                slot.addView(ui.hint("Szukam…"))
                results.addView(slot)
                addrJob?.let { host.h.removeCallbacks(it) }
                val job = Runnable {
                    val near = fix ?: GeoFix.last
                    Thread {
                        val list = Places.addresses(q, near?.lat ?: 52.4064, near?.lon ?: 16.9252)
                        a.runOnUiThread {
                            if (et.text.toString() != q || mode != "pick") return@runOnUiThread
                            slot.removeAllViews()
                            if (list.isEmpty()) slot.addView(ui.hint(if (st.isEmpty()) "Nic nie znalazłem. Sprawdź pisownię albo internet (adresy wymagają internetu)." else "Brak adresów (albo brak internetu)."))
                            for (p in list) slot.addView(placeResult(p, "📌", false))
                            slot.addView(ui.hint("Adresy: © OpenStreetMap (Photon)", Ui.DIM, 11f))
                        }
                    }.start()
                }
                addrJob = job
                host.h.postDelayed(job, 450L)
            } else if (st.isEmpty()) results.addView(ui.hint("Wpisz co najmniej 3 litery, żeby szukać adresów."))
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { render(s?.toString() ?: "") }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        root.addView(et, ui.lp(10))
        root.addView(results, ui.lp(4))
        render("")
        et.requestFocus()
        et.postDelayed({ (a.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT) }, 150L)
    }

    private fun favIcon(f: Places.Place) = when { f.label.equals("Dom", true) -> "🏠"; f.label.equals("Praca", true) -> "💼"; else -> "⭐" }

    /** Wynik wyszukiwania miejsca; ☆/★ po prawej — zapis jako Dom, Praca albo ulubione (wcześniej tylko przytrzymanie). */
    private fun placeResult(p: Places.Place, icon: String, fav: Boolean): View =
        ui.row(icon, p.title, if (p.label.isNotEmpty()) p.name + (if (p.sub.isNotEmpty()) " · ${p.sub}" else "") else p.sub, null, { choose(p) }, { favDialog(p, fav) }).apply {
            addView(ui.link(if (fav) "★" else "☆", if (fav) Ui.ACCENT else Ui.DIM) { favDialog(p, fav) }.apply { textSize = 22f; contentDescription = if (fav) "Ulubione — zmień" else "Zapisz jako Dom, Pracę lub ulubione" })
        }

    private fun favDialog(p: Places.Place, isFav: Boolean) {
        val items = if (isFav) arrayOf("Usuń z ulubionych") else arrayOf("🏠 Zapisz jako Dom", "💼 Zapisz jako Pracę", "⭐ Dodaj do ulubionych")
        AlertDialog.Builder(a).setTitle(p.title).setItems(items) { _, w ->
            if (isFav) Places.removeFavorite(a, p)
            else Places.addFavorite(a, p.withLabel(""), when (w) { 0 -> "Dom"; 1 -> "Praca"; else -> "" })
            Toaster.show(a, if (isFav) "Usunięto" else "Zapisano")
            host.build()
        }.setNegativeButton("Anuluj", null).show()
    }

    private fun choose(p: Places.Place) {
        hideKeyboard()
        if (p.isMy && !GeoFix.allowed(a)) host.askLocation()
        if (pickTarget == "from") {
            from = p
            if (to?.same(p) == true) to = null
        } else {
            to = p
            if (from.same(p)) from = Places.Place.my()
        }
        Places.addRecent(a, p)
        result = null
        host.go("plan")
        host.maybeSearch()
    }

    fun hideKeyboard() {
        (a.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(root.windowToken, 0)
    }

    fun openGoogleMaps(target: Places.Place) {
        val t = if (target.isMy) fix?.let { Places.Place(Places.ADDR, "Moja lokalizacja", "", it.lat, it.lon) } ?: return else target
        val f = if (from.isMy) null else from
        openUri(Places.googleMapsUrl(f, t))
    }

    fun openUri(u: String) {
        try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (_: Throwable) { Toaster.show(a, "Brak aplikacji do otwarcia mapy") }
    }
}
