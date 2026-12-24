package com.pixelwidget.ui.transit

import com.pixelwidget.core.GeoFix
import com.pixelwidget.data.transit.DepartureBoard
import com.pixelwidget.data.transit.Places
import com.pixelwidget.data.transit.Planner

/** Stan ekranu Komunikacji: co widać, skąd i dokąd, wyniki, wybrany przystanek i przejazd. */
class TransitState {
    var visible = false

    /** plan (ekran główny) | pick | journey | ride | stops | stop | table | track | add */
    var mode = "plan"

    // śledzenie kursu z moich przystanków
    var trackTrip: String? = null

    var trackStop: String? = null

    // pozycja
    var fix: GeoFix.Fix? = null

    var locating = false

    var locError: String? = null

    var afterFix: (() -> Unit)? = null

    // wyszukiwarka
    var from: Places.Place = Places.Place.my()

    var to: Places.Place? = null

    lateinit var opts: Planner.Opts

    var result: Planner.Result? = null

    var resultError: String? = null

    var searching = false

    var searchGen = 0

    var journeyIdx = -1

    var pickTarget = "to"

    val expanded = HashSet<Int>()

    // przejazd z „w pobliżu”
    var rideTrip = -1

    var ridePos = -1

    var rideBack = "plan"

    /** Chwila (ms) „północy” doby kursu: czas na pozycji k = rideBase + depAt(k) s. */
    var rideBase = 0L

    var netLoading = false

    var depModel: DepartureBoard? = null

    /** Po otwarciu z przycisku 📍 widgetu: przewiń do „W pobliżu”, gdy będą gotowe. */
    var jumpNearby = false

    var nearAll = false

    var stopName = ""

    var stopIds: List<Int> = emptyList()

    var stopBack = "plan"

    var tableLine: Planner.LineDir? = null

    var tableDay = 0

    var idleOpen = false
}
