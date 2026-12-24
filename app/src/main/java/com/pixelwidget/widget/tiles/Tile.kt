package com.pixelwidget.widget.tiles

import org.json.JSONObject

/**
 * Kafelek skrótu: ikona + akcja + podpis + kolor. W pełni konfigurowalny.
 *
 * Akcje:
 *  app:<pakiet>      otwiera aplikację
 *  url:<adres>       otwiera stronę (albo link aplikacji, np. https://open.spotify.com/…)
 *  tel:<numer>       wybiera numer
 *  sms:<numer>       nowy SMS
 *  maps:<miejsce>    nawigacja / wyszukiwanie w mapach
 *  settings:<co>     ekran ustawień (wifi, bluetooth, display, sound, battery, location, apps, notifications)
 *  uri:<cokolwiek>   dowolny link/intent (spotify:playlist:…, intent:…)
 *  torch             latarka
 *  mochi:room|feed|pet   Mochi
 *  note:new, task:new    nowa notatka / zadanie
 *  default:camera|dialer|sms|maps|calc|settings
 */
class Tile(
    var icon: String = "mi:apps",
    var action: String = "",
    var label: String = "",
    /** 0 = kolor motywu */
    var color: Int = 0,
    var showLabel: Boolean = true,
) {
    fun json(): JSONObject = JSONObject().put("i", icon).put("a", action).put("l", label).put("c", color).put("s", showLabel)

    companion object {
        fun from(o: JSONObject) = Tile(o.optString("i", "mi:apps"), o.optString("a"), o.optString("l"), o.optInt("c", 0), o.optBoolean("s", true))
    }
}
