package com.pixelwidget.data.settings

/** Akcje, które można przypisać do dotknięcia fragmentu widgetu (zapisywane w ustawieniach). */
object TapAction {
    const val CLOCK = "clock"
    const val CALENDAR = "calendar"
    const val REFRESH = "refresh"
    const val SETTINGS = "settings"
    const val PET = "pet"
    const val WEATHER = "weather"
    const val NONE = "none"

    /** Akcje do wyboru w ustawieniach: (id, nazwa). Do tego dowolna aplikacja jako "app:<pakiet>". */
    val CHOICES = listOf(
        CLOCK to "Aplikacja zegara (budziki, stoper)",
        WEATHER to "Szczegóły pogody (dziś, jutro, tydzień, miesiąc)",
        CALENDAR to "Kalendarz",
        REFRESH to "Odśwież pogodę",
        PET to "Pogłaszcz Mochi",
        SETTINGS to "Ustawienia widgetu",
        NONE to "Nic",
    )
}
