package com.pixelwidget.ui.weather

/** Wspólna podstawa części ekranu: dostęp do stanu, kontrolek i pozostałych części. */
abstract class WeatherPart(protected val host: WeatherActivity) : WeatherKit(host) {
    protected val st get() = host.st
    protected val parts get() = host.parts
    override var cfg by host::cfg
    protected val root get() = host.root
    protected var daysView by host::daysView
    protected var monthView by host::monthView
    protected var detail by st::detail
    protected var tab by st::tab
    protected var animatedIn by st::animatedIn
}

/** Wszystkie widoki ekranu. */
class WeatherParts(host: WeatherActivity) {
    val topBar = TopBar(host)
    val placeCards = PlaceCards(host)
    val summaryCards = SummaryCards(host)
    val hourCards = HourCards(host)
    val dayCards = DayCards(host)
    val tileCards = TileCards(host)
    val customizeDialog = CustomizeDialog(host)
}
