package com.pixelwidget.ui.transit

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.pixelwidget.core.Format
import com.pixelwidget.core.GeoFix
import com.pixelwidget.core.Http
import com.pixelwidget.data.transit.DepartureBoard
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Places
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.nav.Extra
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.Updater

/**
 * Komunikacja ZTM Poznań: odjazdy (przystanki w pobliżu z GPS + moje przystanki) i wyszukiwarka połączeń
 * (offline na rozkładzie; z internetem — opóźnienia i pozycje pojazdów na żywo).
 */
class TransitActivity : Activity() {
    val st = TransitState()
    val parts by lazy { TransitParts(this) }
    private var shown by st::shown
    private var mode by st::mode
    private var trackTrip by st::trackTrip
    private var trackStop by st::trackStop
    private var fix by st::fix
    private var locating by st::locating
    private var locError by st::locError
    private var afterFix by st::afterFix
    private var from by st::from
    private var to by st::to
    private var opts by st::opts
    private var result by st::result
    private var resultError by st::resultError
    private var searching by st::searching
    private var searchGen by st::searchGen
    private var rideTrip by st::rideTrip
    private var ridePos by st::ridePos
    private var rideBack by st::rideBack
    private var rideBase by st::rideBase
    private var netLoading by st::netLoading
    private var depModel by st::depModel
    private var jumpNearby by st::jumpNearby
    private var stopBack by st::stopBack

    companion object {
        private const val REQ_LOC = 41
    }

    lateinit var ui: Ui
    lateinit var scroll: ScrollView
    lateinit var root: LinearLayout
    val h = Handler(Looper.getMainLooper())

    fun dp(v: Int) = ui.dp(v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        scroll = ScrollView(this).apply { setBackgroundColor(Ui.BG); isFillViewport = true }
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(18), dp(16), dp(28)) }
        scroll.addView(root)
        // przeciągnięcie w dół: świeże dane na żywo (i ponowne wyszukanie trasy)
        val sw = androidx.swiperefreshlayout.widget.SwipeRefreshLayout(this).apply {
            setColorSchemeColors(Ui.ACCENT); setProgressBackgroundColorSchemeColor(Ui.CARD)
            addView(scroll)
        }
        sw.setOnRefreshListener {
            Thread {
                LiveData.refresh(this, 0L)
                runOnUiThread {
                    sw.isRefreshing = false
                    when (mode) { "plan" -> { if (to != null) { result = null; maybeSearch() }; computeDep() }; "stops" -> computeDep(); else -> build() }
                }
            }.start()
        }
        setContentView(sw)
        opts = Planner.loadOpts(this)
        trackTrip = intent.getStringExtra(Extra.TRIP)
        trackStop = intent.getStringExtra(Extra.STOP)
        // domyślnie od razu „Skąd → Dokąd” z ostatnią trasą (jak Transit/Citymapper); odjazdy to druga zakładka
        val rt = intent.getIntExtra(Extra.RIDE_TRIP, -1)
        mode = when {
            trackTrip != null -> "track"
            rt >= 0 -> "rideIntent"
            intent.getBooleanExtra(Extra.ADD_STOP, false) -> "add"
            else -> "plan"
        }
        jumpNearby = intent.getStringExtra(Extra.TRANSIT_TAB) == "dep" || intent.getBooleanExtra(Extra.NEARBY, false)
        fix = GeoFix.quick(this)
        if (mode == "track") {
            // kurs z moich przystanków (widget): ten sam widok przejazdu co dla „w pobliżu”, gdy sieć się wczyta
            val tid = trackTrip!!; val sid = trackStop
            Thread {
                val net = Timetable.network(this)
                val ride = net?.let { parts.rideView.rideFromIds(it, tid, sid) }
                runOnUiThread {
                    if (ride != null && mode == "track" && !isFinishing) { rideTrip = ride.first; ridePos = ride.second; rideBase = ride.third; rideBack = "plan"; go("ride") }
                }
            }.start()
        }
        if (mode == "rideIntent") {
            // kurs z widgetu: sieć musi być wczytana, żeby policzyć czasy na przystankach
            mode = "plan"
            val pos = intent.getIntExtra(Extra.RIDE_POS, 0)
            val sched = intent.getLongExtra(Extra.RIDE_SCHED, 0L)
            Thread {
                val net = Timetable.network(this)
                runOnUiThread {
                    if (net != null && rt < net.tripCount && !isFinishing) {
                        rideTrip = rt; ridePos = pos; rideBase = sched - net.depAt(rt, pos) * 1000L; rideBack = "plan"; go("ride")
                    }
                }
            }.start()
        }
        loadNet()
        if (mode == "plan") restoreRoute(intent.getBooleanExtra(Extra.GO_HOME, false))
        build()
        if (mode == "plan" && to != null) maybeSearch()
        // odjazdy w pobliżu potrzebują świeżej pozycji (przycisk 📍 w widgecie — zawsze nowa)
        if (GeoFix.allowed(this)) locate(force = jumpNearby || fix == null || System.currentTimeMillis() - fix!!.time > 3 * 60_000L)
        else if (jumpNearby) askLocation()
    }

    /** Widget wysyła zawsze świeży ekran, ale gdyby system dostarczył intencję do istniejącego — zacznij od nowa. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    override fun onResume() {
        super.onResume()
        shown = true
        tick()
        h.post(secTick)
    }

    override fun onPause() {
        super.onPause()
        shown = false
        h.removeCallbacksAndMessages(null)
    }

    @Deprecated("API 33+ też obsługuje")
    override fun onBackPressed() {
        when (mode) {
            "pick", "journey", "stops" -> { mode = "plan"; parts.placePicker.hideKeyboard(); build() }
            "stop" -> { mode = stopBack; build() }
            "table" -> { mode = "stop"; build() }
            "ride" -> { mode = rideBack; build() }
            "track", "add" -> { mode = "plan"; build() }
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    /** Ostatnia trasa (albo „Do domu”): skąd = Twoja pozycja, gdy ostatnio też tak było. */
    private fun restoreRoute(home: Boolean) {
        if (home) {
            Places.favorites(this).firstOrNull { it.label.equals("Dom", true) }?.let { from = Places.Place.my(); to = it; return }
        }
        Places.recentRoutes(this).firstOrNull()?.let { (a, b) -> from = a; to = b }
    }

    /** Wczytanie sieci (kilka MB) w tle — potem przebudowa ekranu. */
    fun loadNet() {
        if (Timetable.networkInMemory() != null || netLoading || !Timetable.hasNetwork(this)) return
        netLoading = true
        Thread {
            Timetable.network(this)
            runOnUiThread { netLoading = false; if (mode != "pick") build() }
        }.start()
    }

    /** Co 10 s dane na żywo (opóźnienia i pozycje pojazdów); ZTM odświeża je mniej więcej tak samo często. */
    private fun tick() {
        if (!shown) return
        if (mode != "pick" && mode != "add") {
            Thread {
                LiveData.refresh(this, 8_000L)
                runOnUiThread {
                    if (!shown) return@runOnUiThread
                    // odjazdy: liczymy w tle i podmieniamy gotowy ekran (bez zacięć)
                    if (mode == "plan" || mode == "stops") computeDep()
                    else if (mode != "pick" && mode != "add" && mode != "table") build()
                }
            }.start()
        }
        h.postDelayed({ tick() }, 10_000L)
    }

    // ---------- odliczanie co sekundę ----------

    /** Napisy „za ile” do odświeżania co sekundę: widok → chwila odjazdu. */
    val waits = ArrayList<Pair<TextView, (Long) -> String>>()
    fun countdown(tv: TextView, time: Long) { waits += tv to { n -> waitText(time, n) } }
    private val secTick = object : Runnable {
        override fun run() {
            if (!shown) return
            val now = System.currentTimeMillis()
            for ((tv, f) in waits) {
                val s = f(now)
                if (tv.text.toString() != s) tv.text = s
            }
            h.postDelayed(this, 1000L)
        }
    }

    // ---------- odjazdy: dane liczone w tle ----------

    private var depComputing = false
    private var depAgain = false

    /** Co wpływa na listę odjazdów: przystanki, pozycja, wczytana sieć i świeżość danych na żywo. */
    fun depKey(): String =
        MyStops.all(this).joinToString("|") { it.toJson().toString() } + "#" + (fix?.time ?: 0L) + "#" + (Timetable.networkInMemory() != null) + "#" + LiveData.stamp()

    fun computeDep() {
        if (depComputing) { depAgain = true; return }
        depComputing = true
        val f = fix
        val key = depKey()
        Thread {
            val m = try { DepartureBoard.load(this, f, opts.walkSpeed, key) } catch (_: Throwable) { null }
            runOnUiThread {
                depComputing = false
                if (m != null) depModel = m
                if (shown && (mode == "plan" || mode == "stops" || mode == "stop")) build()
                if (depAgain) { depAgain = false; computeDep() }
            }
        }.start()
    }

    fun build() {
        val y = scroll.scrollY
        root.removeAllViews()
        waits.clear()
        nearAnchor = null
        when (mode) {
            "track" -> parts.rideView.buildTrack()
            "add" -> parts.stopEditor.buildAdd()
            "pick" -> parts.placePicker.buildPick()
            "journey" -> parts.journeyView.buildJourney()
            "ride" -> parts.rideView.buildRide()
            "stop" -> parts.stopView.buildStop()
            "stops" -> parts.departuresView.buildStops()
            "table" -> parts.stopView.buildTable()
            else -> buildHome()
        }
        val anchor = nearAnchor
        if (jumpNearby && anchor != null && depModel?.nearRows != null) {
            jumpNearby = false
            scroll.post { scroll.smoothScrollTo(0, maxOf(0, anchor.top - dp(8))) }
        } else scroll.post { scroll.scrollTo(0, y) }
    }

    fun go(m: String) { mode = m; build(); scroll.post { scroll.scrollTo(0, 0) } }

    // ---------- ekran główny: dokąd + odjazdy w pobliżu + moje przystanki ----------

    var nearAnchor: View? = null

    private fun topBar() {
        val top = ui.hbox()
        top.addView(ui.title("Komunikacja"), ui.weight())
        val age = LiveData.age()
        val live = age in 0..90_000L
        top.addView(ui.text(if (live) "● na żywo" else "○ rozkład", 13f, if (live) Ui.GREEN else Ui.DIM, true).apply { setPadding(0, 0, dp(4), 0) })
        top.addView(ui.link("🗺", Ui.ACCENT) { startActivity(VehicleMapActivity.intent(this)) }.apply { textSize = 20f; contentDescription = "Mapa pojazdów na żywo" })
        root.addView(top)
    }

    fun buildHome() {
        topBar()
        parts.tripSearchView.searchCard()
        val target = to
        if (target == null) parts.tripSearchView.quickPicks()
        else {
            root.addView(ui.chipRow(
                ui.chip(parts.tripOptions.timeLabel(), opts.timeMs > 0L, check = false) { parts.tripOptions.pickTime() },
                ui.chip("⚙ " + parts.tripOptions.optsSummary(), parts.tripOptions.optsSummary() != "Opcje", check = false) { parts.tripOptions.optionsDialog() },
                ui.chip("✕ Wyczyść", false, check = false) { to = null; result = null; resultError = null; searching = false; searchGen++; build() },
            ), ui.lp(8))
            parts.tripSearchView.results(target)
        }
        parts.departuresView.nearbySection()
        parts.departuresView.myStopsSection()
        footer()
    }

    private fun footer() {
        if (!Timetable.isDownloaded(this)) {
            // przycisk pobierania jest wyżej, w „W pobliżu”
            root.addView(ui.hint("Bez rozkładu nie pokażę odjazdów ani połączeń."), ui.lp(14))
            return
        }
        val f = ui.hbox()
        f.addView(ui.hint("${Timetable.info(this)} · ${Ztm.SOURCE}", Ui.DIM, 11f), ui.weight())
        f.addView(ui.link("Odśwież", Ui.DIM) { parts.stopEditor.downloadStatic { build() } })
        root.addView(f, ui.lp(16))
    }

    // ---------- rozkład przystanku ----------

    fun waitText(time: Long, now: Long): String {
        val s = ((time - now) / 1000L).toInt()
        return when {
            s <= 15 -> "teraz"
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min"
            else -> Format.hm(time)
        }
    }

    // ---------- pozycja ----------

    fun askLocation() {
        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_LOC) return
        if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) locate(true)
        else { locError = "Bez zgody na lokalizację wybierz przystanek ręcznie."; afterFix = null; build() }
    }

    /** Ustala pozycję w tle; [then] — po zakończeniu (także nieudanym). */
    fun locate(force: Boolean, then: (() -> Unit)? = null) {
        if (then != null) afterFix = then
        if (!GeoFix.allowed(this)) { askLocation(); return }
        if (!force) GeoFix.quick(this)?.let { fix = it; build(); afterFix?.also { afterFix = null }?.invoke(); return }
        if (locating) return
        locating = true; locError = null
        if (mode != "pick") build()
        Thread {
            val f = GeoFix.fresh(this)
            runOnUiThread {
                locating = false
                if (f != null) { fix = f; Updater.updateAll(applicationContext) }
                else locError = if (GeoFix.gpsOff(this)) "Lokalizacja w telefonie jest wyłączona — włącz ją w szybkich ustawieniach." else "Nie udało się ustalić pozycji. Spróbuj na zewnątrz albo przy oknie."
                if (mode != "pick") build()
                afterFix?.also { afterFix = null }?.invoke()
            }
        }.start()
    }

    // ---------- wyszukiwarka ----------

    fun optsChanged(save: Boolean = true) {
        if (save) Planner.saveOpts(this, opts)
        result = null
        build()
        maybeSearch()
    }

    fun maybeSearch(afterLocate: Boolean = false) {
        val target = to ?: return
        if (mode != "plan" && mode != "journey") return
        if ((from.isMy || target.isMy) && (fix == null || System.currentTimeMillis() - fix!!.time > 3 * 60_000L)) {
            if (!afterLocate) {
                if (!GeoFix.allowed(this)) { resultError = "nofix"; build(); askLocation(); afterFix = { maybeSearch(true) }; return }
                searching = true; resultError = null; build()
                locate(force = fix == null || GeoFix.quick(this) == null) { maybeSearch(true) }
                return
            }
            if (fix == null) { searching = false; resultError = "nofix"; build(); return }
        }
        val (fla, flo) = parts.placePicker.coords(from) ?: return
        val (tla, tlo) = parts.placePicker.coords(target) ?: return
        val gen = ++searchGen
        searching = true; resultError = null
        build()
        val o = Planner.Opts(opts.trams, opts.buses, opts.maxTransfers, opts.profile, opts.maxWalkM, opts.arriveBy, opts.timeMs,
            opts.paceKmh, opts.exitMin, opts.showLeave, opts.showWait)
        val a = from; val b = target
        Thread {
            Timetable.network(this)
            val r = try { Planner.search(this, a, fla, flo, b, tla, tlo, o) } catch (t: Throwable) { Planner.Result(emptyList(), null, 0, "", Http.explain(t)) }
            runOnUiThread {
                if (gen != searchGen) return@runOnUiThread
                searching = false
                if (r.error != null) { resultError = r.error; result = null } else { result = r; resultError = null; parts.journeyView.fetchWalks(r) }
                if (r.journeys.isNotEmpty()) { Places.addRecent(this, b); Places.addRecent(this, a); Places.addRecentRoute(this, a, b) }
                if (mode == "plan") build()
            }
            LiveData.refresh(this, 20_000L)
            runOnUiThread { if (gen == searchGen && shown && mode == "plan") build() }
        }.start()
    }

    // ---------- szczegóły połączenia ----------

    // ---------- przejazd (z „w pobliżu”) ----------

    // ---------- wybór miejsca ----------

    // ---------- śledzenie pojazdu (moje przystanki) ----------

    // ---------- dodawanie przystanku do moich ----------

}
