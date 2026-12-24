package com.pixelwidget.ui.weather

import android.app.AlertDialog
import android.widget.ScrollView
import com.pixelwidget.data.settings.WxUi
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.ui.kit.arrangeList

/** Które karty i kafelki pokazywać, w jakiej kolejności, wielkość tekstu. */
class CustomizeDialog(host: WeatherActivity) : WeatherPart(host) {
    /** Co pokazywać na ekranie, w jakiej kolejności, wielkość tekstu. */
    fun customize() {
        val ui = Ui(a)
        val box = ui.vbox(16)
        box.addView(ui.checkbox("Większy tekst", WxUi.scale(a) > 1f) { WxUi.setBig(a, it) })
        box.addView(ui.header("Karty na ekranie (strzałki zmieniają kolejność)"))
        box.addView(ui.arrangeList(WxUi.cards))
        box.addView(ui.header("Kafelki w „Warunki teraz”"))
        for ((id, name) in WxUi.TILES) box.addView(ui.checkbox(name, WxUi.tileOn(a, id)) { WxUi.setTileOn(a, id, it) })
        AlertDialog.Builder(a).setTitle("Dostosuj pogodę").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Gotowe") { _, _ -> host.build() }
            .setNeutralButton("Inne miejsca") { _, _ -> host.build(); parts.placeCards.placesDialog() }
            .setOnCancelListener { host.build() }.show()
    }
}
