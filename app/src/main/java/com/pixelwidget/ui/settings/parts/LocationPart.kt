package com.pixelwidget.ui.settings.parts

import android.Manifest
import android.app.AlertDialog
import android.graphics.Color
import android.os.Build
import android.text.InputType
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.data.weather.Locator
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.ui.kit.Ui

/** Miejscowość i pogoda. */
class LocationPart(host: SettingsHost) : SettingsPart(host) {
    fun locationPart(root: LinearLayout) {
        // pogoda
        val cityLabel = TextView(a).apply {
            text = "Teraz: ${cfg.city}"
            setTextColor(Color.WHITE)
            textSize = 15f
        }
        root.addView(cityLabel, lp(top = 4))
        root.addView(switchRow("Wykrywaj lokalizację automatycznie", cfg.autoLocation) {
            cfg.autoLocation = it
            if (it) detectLocation(true, cityLabel)
        })
        root.addView(button("Wykryj lokalizację teraz") { cfg.autoLocation = true; detectLocation(true, cityLabel) })
        if (cfg.autoLocation && Locator.allowed(a) && !Locator.backgroundAllowed(a) && Build.VERSION.SDK_INT >= 29)
            root.addView(button("🚗 Aktualizuj też w tle (w trasie)") {
                AlertDialog.Builder(a).setTitle("Lokalizacja w tle")
                    .setMessage("Żeby widgety same zmieniały miejsce, gdy jedziesz, wybierz na następnym ekranie „Zezwalaj zawsze”. Aplikacja tylko słucha pozycji, o które i tak prosi telefon — bez dodatkowego zużycia baterii.")
                    .setPositiveButton("Dalej") { _, _ -> ask(Manifest.permission.ACCESS_BACKGROUND_LOCATION, SettingsHost.REQ_BGLOC) }
                    .setNegativeButton("Nie teraz", null).show()
            })
        else if (cfg.autoLocation && Locator.backgroundAllowed(a)) root.addView(note("✓ Lokalizacja aktualizuje się też w tle — w trasie widgety same zmieniają miejsce."))
        root.addView(note("Przybliżona lokalizacja (sieć) wystarcza do pogody. Gdy wpiszesz miejscowość ręcznie, automatyczne wykrywanie się wyłączy (włączysz je z powrotem przełącznikiem albo na ekranie pogody)."))
        val searchRow = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        val cityInput = EditText(a).apply {
            hint = "Wpisz miejscowość"
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(Color.WHITE)
            setHintTextColor(Ui.DIM)
        }
        searchRow.addView(cityInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchRow.addView(ui.button("Szukaj") { searchCity(cityInput.text.toString().trim(), cityLabel) })
        root.addView(searchRow)
        root.addView(button("Odśwież pogodę teraz") { fetchWeather(true) })

    }

    /** Wykrywa lokalizację (pyta o zgodę, jeśli trzeba), potem odświeża pogodę. */
    fun detectLocation(userAsked: Boolean, label: TextView?) {
        if (!Locator.allowed(a)) {
            if (userAsked) ask(Manifest.permission.ACCESS_COARSE_LOCATION, SettingsHost.REQ_LOC)
            return
        }
        val c = cfg
        Thread {
            val changedLoc = Locator.update(a.applicationContext, c, userAsked)
            a.runOnUiThread {
                if (a.isFinishing) return@runOnUiThread
                label?.text = "Teraz: ${c.city}"
                if (changedLoc) {
                    c.save(a, host.widgetId)
                    fetchWeather(userAsked)
                } else if (userAsked) {
                    toast("Lokalizacja: ${c.city}")
                }
            }
        }.start()
    }

    fun fetchWeather(toast: Boolean) {
        val snapshotCfg = cfg
        Thread {
            val w = WeatherRepo.fetch(a.applicationContext, snapshotCfg)
            a.runOnUiThread {
                if (a.isFinishing) return@runOnUiThread
                host.changed()
                if (toast) toast(if (w != null) "Pogoda odświeżona" else "Nie udało się pobrać pogody (sprawdź internet)")
            }
        }.start()
    }

    private fun searchCity(q: String, label: TextView) {
        if (q.length < 2) { toast("Wpisz co najmniej 2 litery"); return }
        Thread {
            try {
                val res = WeatherRepo.search(q)
                a.runOnUiThread {
                    if (a.isFinishing) return@runOnUiThread
                    if (res.isEmpty()) {
                        toast("Nie znaleziono miejscowości")
                    } else {
                        AlertDialog.Builder(a)
                            .setTitle("Wybierz miejscowość")
                            .setItems(res.map { it.label }.toTypedArray()) { _, i ->
                                val pl = res[i]
                                cfg.city = pl.name; cfg.lat = pl.lat; cfg.lon = pl.lon; cfg.autoLocation = false
                                label.text = "Teraz: ${cfg.city}"
                                host.changed()
                                fetchWeather(true)
                            }
                            .show()
                    }
                }
            } catch (_: Throwable) {
                a.runOnUiThread { toast("Błąd wyszukiwania (sprawdź internet)") }
            }
        }.start()
    }
}
