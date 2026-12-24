package com.pixelwidget.ui.transit

import android.app.Activity

/** Wspólna podstawa części ekranu: dostęp do stanu, kontrolek i pozostałych części. */
abstract class TransitPart(protected val host: TransitActivity) {
    protected val a: Activity get() = host
    protected val st get() = host.st
    protected val parts get() = host.parts
    protected val ui get() = host.ui
    protected val root get() = host.root
    protected var nearAnchor by host::nearAnchor
    protected var visible by st::visible
    protected var mode by st::mode
    protected var trackTrip by st::trackTrip
    protected var trackStop by st::trackStop
    protected var fix by st::fix
    protected var locating by st::locating
    protected var locError by st::locError
    protected var afterFix by st::afterFix
    protected var from by st::from
    protected var to by st::to
    protected var opts by st::opts
    protected var result by st::result
    protected var resultError by st::resultError
    protected var searching by st::searching
    protected var searchGen by st::searchGen
    protected var journeyIdx by st::journeyIdx
    protected var pickTarget by st::pickTarget
    protected val expanded get() = st.expanded
    protected var rideTrip by st::rideTrip
    protected var ridePos by st::ridePos
    protected var rideBack by st::rideBack
    protected var rideBase by st::rideBase
    protected var netLoading by st::netLoading
    protected var depModel by st::depModel
    protected var jumpNearby by st::jumpNearby
    protected var nearAll by st::nearAll
    protected var stopName by st::stopName
    protected var stopIds by st::stopIds
    protected var stopBack by st::stopBack
    protected var tableLine by st::tableLine
    protected var tableDay by st::tableDay
    protected var idleOpen by st::idleOpen
}

/** Wszystkie widoki ekranu. */
class TransitParts(host: TransitActivity) {
    val tripSearchView = TripSearchView(host)
    val tripOptions = TripOptions(host)
    val departuresView = DeparturesView(host)
    val stopView = StopView(host)
    val journeyView = JourneyView(host)
    val rideView = RideView(host)
    val placePicker = PlacePicker(host)
    val stopEditor = StopEditor(host)
}
