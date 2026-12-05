package com.pixelwidget

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.TimePicker
import java.util.Calendar
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Komunikacja ZTM Poznań: odjazdy (przystanki w pobliżu z GPS + moje przystanki) i wyszukiwarka połączeń
 * (offline na rozkładzie; z internetem — opóźnienia i pozycje pojazdów na żywo).
 */
class TransitActivity : Activity() {

    companion object {
        const val EXTRA_TRIP = "trip"
        const val EXTRA_STOP = "stop"
        const val EXTRA_ADD = "add"
        /** "plan" — od razu wyszukiwarka połączeń; "dep" — odjazdy. */
        const val EXTRA_TAB = "tab"
        /** Od razu ustal pozycję i pokaż przystanki w pobliżu (przycisk w widgecie). */
        const val EXTRA_NEARBY = "nearby"
        /** od razu trasa do miejsca zapisanego jako „Dom” */
        const val EXTRA_HOME = "home"
        /** Kurs z „w pobliżu” (widget, znacznik ›): indeks kursu w sieci, pozycja przystanku, odjazd wg rozkładu (ms). */
        const val EXTRA_RIDE_TRIP = "rideTrip"
        const val EXTRA_RIDE_POS = "ridePos"
        const val EXTRA_RIDE_SCHED = "rideSched"
        private const val REQ_LOC = 41
    }

    private lateinit var ui: Ui
    private lateinit var scroll: ScrollView
    private lateinit var root: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private var visible = false
    /** dep | plan | pick | journey | ride | track | add */
    private var mode = "dep"

    // śledzenie kursu z moich przystanków
    private var trackTrip: String? = null
    private var trackStop: String? = null
    // pozycja
    private var fix: GeoFix.Fix? = null
    private var locating = false
    private var locError: String? = null
    private var afterFix: (() -> Unit)? = null
    // wyszukiwarka
    private var from: Places.Place = Places.Place.my()
    private var to: Places.Place? = null
    private lateinit var opts: Planner.Opts
    private var result: Planner.Result? = null
    private var resultError: String? = null
    private var searching = false
    private var searchGen = 0
    private var journeyIdx = -1
    private var pickTarget = "to"
    private val expanded = HashSet<Int>()
    // przejazd z „w pobliżu”
    private var rideTrip = -1
    private var ridePos = -1
    private var rideBack = "dep"
    /** Chwila (ms) „północy” doby kursu: czas na pozycji k = rideBase + depAt(k) s. */
    private var rideBase = 0L
    private var netLoading = false

    private fun dp(v: Int) = ui.dp(v)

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
                Ztm.refreshLive(this, 0L)
                runOnUiThread {
                    sw.isRefreshing = false
                    when (mode) { "plan" -> { result = null; maybeSearch(); computeDep() }; "dep" -> computeDep(); else -> build() }
                }
            }.start()
        }
        setContentView(sw)
        opts = Planner.loadOpts(this)
        trackTrip = intent.getStringExtra(EXTRA_TRIP)
        trackStop = intent.getStringExtra(EXTRA_STOP)
        // domyślnie od razu „Skąd → Dokąd” z ostatnią trasą (jak Transit/Citymapper); odjazdy to druga zakładka
        val rt = intent.getIntExtra(EXTRA_RIDE_TRIP, -1)
        mode = when {
            trackTrip != null -> "track"
            rt >= 0 -> "rideIntent"
            intent.getBooleanExtra(EXTRA_ADD, false) -> "add"
            intent.getStringExtra(EXTRA_TAB) == "dep" || intent.getBooleanExtra(EXTRA_NEARBY, false) -> "dep"
            else -> "plan"
        }
        fix = GeoFix.quick(this)
        if (mode == "rideIntent") {
            // kurs z widgetu: sieć musi być wczytana, żeby policzyć czasy na przystankach
            mode = "dep"
            val pos = intent.getIntExtra(EXTRA_RIDE_POS, 0)
            val sched = intent.getLongExtra(EXTRA_RIDE_SCHED, 0L)
            Thread {
                val net = Ztm.net(this)
                runOnUiThread {
                    if (net != null && rt < net.tripCount && !isFinishing) {
                        rideTrip = rt; ridePos = pos; rideBase = sched - net.depAt(rt, pos) * 1000L; rideBack = "dep"; go("ride")
                    }
                }
            }.start()
        }
        loadNet()
        if (mode == "plan") restoreRoute(intent.getBooleanExtra(EXTRA_HOME, false))
        build()
        if (mode == "plan" && to != null) maybeSearch()
        else if (mode == "plan" && GeoFix.allowed(this)) locate(force = fix == null)
        if (mode == "dep" && GeoFix.allowed(this)) locate(force = intent.getBooleanExtra(EXTRA_NEARBY, false) || fix == null)
        else if (mode == "dep" && intent.getBooleanExtra(EXTRA_NEARBY, false)) askLocation()
    }

    /** Widget wysyła zawsze świeży ekran, ale gdyby system dostarczył intencję do istniejącego — zacznij od nowa. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        tick()
        h.post(secTick)
    }

    override fun onPause() {
        super.onPause()
        visible = false
        h.removeCallbacksAndMessages(null)
    }

    @Deprecated("API 33+ też obsługuje")
    override fun onBackPressed() {
        when (mode) {
            "pick", "journey" -> { mode = "plan"; hideKeyboard(); build() }
            "stop" -> { mode = stopBack; build() }
            "table" -> { mode = "stop"; build() }
            "ride" -> { mode = rideBack; build() }
            "track", "add" -> { if (Ztm.groups(this).isNotEmpty() || mode == "track") { mode = "dep"; build() } else @Suppress("DEPRECATION") super.onBackPressed() }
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
    private fun loadNet() {
        if (Ztm.netCached() != null || netLoading || !Ztm.hasNet(this)) return
        netLoading = true
        Thread {
            Ztm.net(this)
            runOnUiThread { netLoading = false; if (mode != "pick") build() }
        }.start()
    }

    /** Co 10 s dane na żywo (opóźnienia i pozycje pojazdów); ZTM odświeża je mniej więcej tak samo często. */
    private fun tick() {
        if (!visible) return
        if (mode != "pick" && mode != "add") {
            Thread {
                Ztm.refreshLive(this, 8_000L)
                runOnUiThread {
                    if (!visible) return@runOnUiThread
                    // odjazdy: liczymy w tle i podmieniamy gotowy ekran (bez zacięć)
                    if (mode == "dep" || mode == "plan") computeDep()
                    else if (mode != "pick" && mode != "add" && mode != "table") build()
                }
            }.start()
        }
        h.postDelayed({ tick() }, 10_000L)
    }

    // ---------- odliczanie co sekundę ----------

    /** Napisy „za ile” do odświeżania co sekundę: widok → chwila odjazdu. */
    private val waits = ArrayList<Pair<TextView, Long>>()
    private val secTick = object : Runnable {
        override fun run() {
            if (!visible) return
            val now = System.currentTimeMillis()
            for ((tv, t) in waits) {
                val s = waitText(t, now)
                if (tv.text.toString() != s) tv.text = s
            }
            h.postDelayed(this, 1000L)
        }
    }

    // ---------- odjazdy: dane liczone w tle ----------

    private class NearGroup(val name: String, val ids: List<Int>, val m: Double, val deps: List<Planner.NetDep>, val subs: List<String>)
    private class DepModel(
        val key: String,
        val at: Long,
        val groups: List<Pair<Ztm.Group, List<Ztm.Departure>>>,
        val subs: Map<Ztm.Departure, String>,
        val near: List<NearGroup>?,
        val hasIndex: Boolean,
    )

    private var depModel: DepModel? = null
    private var depComputing = false
    private var depAgain = false

    /** Co wpływa na listę odjazdów: przystanki, pozycja, wczytana sieć i świeżość danych na żywo. */
    private fun depKey(): String =
        Ztm.groups(this).joinToString("|") { it.toJson().toString() } + "#" + (fix?.time ?: 0L) + "#" + (Ztm.netCached() != null) + "#" + Ztm.rtStamp()

    private fun computeDep() {
        if (depComputing) { depAgain = true; return }
        depComputing = true
        val f = fix
        val key = depKey()
        Thread {
            val m = try { makeDepModel(f, key) } catch (_: Throwable) { null }
            runOnUiThread {
                depComputing = false
                if (m != null) depModel = m
                if (visible && (mode == "dep" || mode == "plan" || mode == "stop")) build()
                if (depAgain) { depAgain = false; computeDep() }
            }
        }.start()
    }

    private fun makeDepModel(f: GeoFix.Fix?, key: String): DepModel {
        val now = System.currentTimeMillis()
        val subs = HashMap<Ztm.Departure, String>()
        val groups = Ztm.groups(this).map { g ->
            val deps = Ztm.departures(this, g, now, 8)
            for (d in deps) {
                val sub = ArrayList<String>()
                Ztm.approach(this, d)?.let { (n, m) -> sub += if (n == 0) "na przystanku" else "$n przyst. · ${km(m)}" }
                if (d.canceled) sub += "kurs odwołany"
                sub += hm(d.sched) + " wg rozkładu"
                subs[d] = sub.joinToString(" · ")
            }
            g to deps
        }
        val net = Ztm.netCached()
        val near = if (net != null && f != null) Planner.nearbyStops(net, f.lat, f.lon, 800.0, 4).map { (name, ids, m) ->
            val deps = Planner.departures(net, ids, now, 4, 1)
            NearGroup(name, ids, m, deps, deps.map { d -> netSub(net, d) })
        } else null
        return DepModel(key, now, groups, subs, near, Ztm.index(this) != null)
    }

    private fun netSub(net: TransitNet, d: Planner.NetDep): String {
        val sub = ArrayList<String>()
        if (d.canceled) sub += "kurs odwołany"
        Planner.approach(net, d.trip, d.pos)?.let { (n, m) -> sub += if (n == 0) "pojazd na przystanku" else "pojazd $n przyst. stąd · ${km(m)}" }
        net.stopCode[d.stop].takeIf { it.isNotEmpty() }?.let { sub += "słupek $it" }
        return sub.joinToString(" · ")
    }

    private fun build() {
        val y = scroll.scrollY
        root.removeAllViews()
        waits.clear()
        when (mode) {
            "track" -> buildTrack()
            "add" -> buildAdd()
            "plan" -> buildPlan()
            "pick" -> buildPick()
            "journey" -> buildJourney()
            "ride" -> buildRide()
            "stop" -> buildStop()
            "table" -> buildTable()
            else -> buildDep()
        }
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun go(m: String) { mode = m; build(); scroll.post { scroll.scrollTo(0, 0) } }

    // ---------- nagłówek z zakładkami ----------

    private fun header() {
        val top = ui.hbox()
        top.addView(ui.title("Komunikacja"), ui.weight())
        top.addView(ui.link("🗺 Mapa", Ui.ACCENT) { startActivity(VehicleMapActivity.intent(this)) }.apply { setPadding(dp(8), dp(8), dp(12), dp(8)) })
        val age = Ztm.rtAge()
        top.addView(ui.text(if (age in 0..90_000L) "● na żywo" else "○ rozkład", 13f, if (age in 0..90_000L) Ui.GREEN else Ui.DIM, true))
        root.addView(top)
        root.addView(ui.segmented(listOf("Trasa", "Przystanki i odjazdy"), if (mode == "plan") 0 else 1) { i ->
            go(if (i == 0) "plan" else "dep")
            if (mode == "plan") maybeSearch() else if (fix == null && GeoFix.allowed(this)) locate(false)
        }, ui.lp(12))
    }

    // ---------- odjazdy ----------

    private fun buildDep() {
        header()
        val model = depModel
        // przelicz w tle, gdy coś się zmieniło albo dane mają ponad 10 s; do tego czasu pokazujemy ostatnie
        if (model == null || model.key != depKey() || System.currentTimeMillis() - model.at > 10_000L) computeDep()
        nearbyCard(model)
        val now = System.currentTimeMillis()
        val groups = model?.groups ?: Ztm.groups(this).map { it to emptyList() }
        if (groups.isNotEmpty()) root.addView(ui.header("Moje przystanki"))
        for ((gi, gd) in groups.withIndex()) {
            val (g, deps) = gd
            val c = ui.card()
            val head = ui.hbox()
            head.addView(ui.text(g.name + if (g.lines.isNotEmpty()) "  ·  linie ${g.lines.joinToString(", ")}" else "", 17f, Ui.ACCENT, true, 2).apply {
                setOnClickListener {
                    val net = Ztm.netCached()
                    val ids = net?.let { n -> g.stopIds.map { n.stopIndex(it) }.filter { it >= 0 } } ?: emptyList()
                    if (ids.isNotEmpty()) openStop(g.name, ids) else Toaster.show(this@TransitActivity, "Rozkład jeszcze się wczytuje…")
                }
            }, ui.weight())
            head.addView(ui.link("🗺 Mapa", Ui.ACCENT) { openMap(g) })
            head.addView(ui.link("Edytuj", Ui.DIM) { editGroup(gi) })
            c.addView(head)
            when {
                model == null -> c.addView(ui.hint("Wczytuję odjazdy…"))
                deps.isEmpty() -> c.addView(ui.hint(if (!model.hasIndex) "Brak indeksu rozkładu — pobierz rozkład." else "Brak odjazdów w najbliższych 2 godzinach."))
            }
            for (d in deps) c.addView(depRow(d, now, model?.subs?.get(d) ?: ""))
            root.addView(c, ui.lp(8))
        }
        root.addView(ui.button("+ Dodaj przystanek do moich", groups.isEmpty() && fix == null) { go("add") }, ui.lp(14))
        if (!Ztm.hasStatic(this)) {
            root.addView(ui.hint("Rozkład nie jest jeszcze pobrany — bez niego nie pokażę odjazdów ani połączeń."))
            root.addView(ui.button("Pobierz rozkład ZTM (ok. 11 MB)", true) { downloadStatic { build() } }, ui.lp(8))
        }
        root.addView(ui.hint("${Ztm.staticInfo(this)}. Rozkład odświeża się sam co kilka dni."), ui.lp(16))
        root.addView(ui.link("Odśwież rozkład teraz", Ui.DIM) { downloadStatic { build() } }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(ui.hint("Dane: ${Ztm.SOURCE}. Czasy „na żywo” uwzględniają aktualne opóźnienia.", Ui.DIM, 12f))
    }

    private fun nearbyCard(model: DepModel?, compact: Boolean = false) {
        val c = ui.card()
        val head = ui.hbox()
        if (!compact) head.addView(ui.text("W pobliżu", 18f, Ui.FG, true), ui.weight()) else head.addView(View(this), ui.weight())
        if (GeoFix.allowed(this)) head.addView(ui.link(if (locating) "Szukam…" else "↻ Odśwież") { if (!locating) locate(true) })
        c.addView(head)
        val net = Ztm.netCached()
        when {
            !GeoFix.allowed(this) -> {
                c.addView(ui.hint("Pokażę najbliższe przystanki i odjazdy z nich na podstawie dokładnej pozycji (GPS). Pozycja jest sprawdzana tylko, gdy ten ekran jest otwarty."))
                c.addView(ui.button("Pokaż przystanki w pobliżu", true) { askLocation() }, ui.lp(10))
            }
            net == null -> c.addView(noNetHint())
            fix == null -> c.addView(ui.hint(if (locating) "Ustalam Twoją pozycję…" else locError ?: "Brak pozycji — dotknij „Odśwież”."))
            model?.near == null -> c.addView(ui.hint("Szukam odjazdów w pobliżu…"))
            else -> {
                val f = fix!!
                val now = System.currentTimeMillis()
                val groups = model?.near ?: emptyList()
                if (groups.isEmpty()) c.addView(ui.hint("W promieniu 800 m nie ma przystanków ZTM."))
                val shownGroups = if (compact) groups.filter { it.deps.isNotEmpty() }.ifEmpty { groups.take(1) } else groups
                for ((gi, g) in shownGroups.withIndex()) {
                    val name = g.name; val ids = g.ids; val m = g.m
                    if (gi > 0) c.addView(ui.divider(), ui.lp(6))
                    val r = ui.hbox().apply {
                        minimumHeight = dp(48); background = ui.touchBg(Color.TRANSPARENT, 10)
                        setOnClickListener { openStop(name, ids) }
                        setOnLongClickListener { stopActions(name, ids); true }
                    }
                    val walkMin = ceil(Planner.walkSec(m, opts.walkSpeed) / 60.0).toInt().coerceAtLeast(1)
                    val tv = ui.vbox()
                    tv.addView(ui.text(name, 16f, Ui.ACCENT, true, 1))
                    tv.addView(ui.text("🚶 $walkMin min · ${km(m)}", 13f, Ui.DIM))
                    r.addView(tv, ui.weight())
                    r.addView(ui.text("⋯", 22f, Ui.DIM).apply { setPadding(dp(12), 0, dp(4), 0) })
                    c.addView(r)
                    if (g.deps.isEmpty()) c.addView(ui.hint("Brak odjazdów w najbliższych 90 min."))
                    for ((di, d) in g.deps.withIndex()) c.addView(netDepRow(net, d, now, g.subs.getOrNull(di)))
                }
                val age = (now - f.time) / 60_000L
                c.addView(ui.hint("Pozycja ±${f.accuracy.roundToInt()} m" + (if (age >= 1) ", sprzed $age min" else "") + ". Dotknij przystanku — rozkład; przytrzymaj — więcej opcji.", Ui.DIM, 12f))
            }
        }
        root.addView(c, ui.lp(12))
    }

    private fun noNetHint(): View {
        val b = ui.vbox()
        when {
            !Ztm.hasStatic(this) -> {
                b.addView(ui.hint("Potrzebny jest rozkład ZTM (pobierany raz, ok. 11 MB; potem działa bez internetu)."))
                b.addView(ui.button("Pobierz rozkład", true) { Ztm.markPlanner(this); downloadStatic { loadNet(); build() } }, ui.lp(8))
            }
            netLoading || Ztm.hasNet(this) -> b.addView(ui.hint("Wczytuję rozkład…"))
            else -> {
                b.addView(ui.hint("Raz trzeba przygotować sieć połączeń z pobranego rozkładu (ok. pół minuty)."))
                b.addView(ui.button("Przygotuj teraz", true) { Ztm.markPlanner(this); rebuildIndex { loadNet(); build() } }, ui.lp(8))
            }
        }
        return b
    }

    private fun stopActions(name: String, ids: List<Int>) {
        val net = Ztm.netCached() ?: return
        val lat = ids.map { net.lat[it] }.average(); val lon = ids.map { net.lon[it] }.average()
        val pl = Places.Place(Places.STOP, name, "przystanek", lat, lon)
        AlertDialog.Builder(this).setTitle(name).setItems(arrayOf("Trasa stąd", "Trasa tutaj", "Dodaj do moich przystanków", "Pokaż na mapie", "Rozkład przystanku")) { _, w ->
            when (w) {
                4 -> openStop(name, ids)
                0 -> { from = pl; result = null; go("plan"); maybeSearch() }
                1 -> { to = pl; if (from.same(pl)) from = Places.Place.my(); result = null; go("plan"); maybeSearch() }
                2 -> pickPlatforms(name, Ztm.stops(this).values.filter { it.name == name }.sortedBy { it.code })
                3 -> openUri("geo:$lat,$lon?q=$lat,$lon(${Uri.encode(name)})")
            }
        }.show()
    }

    // ---------- rozkład przystanku ----------

    private var stopName = ""
    private var stopIds: List<Int> = emptyList()
    private var stopBack = "dep"
    private var tableLine: Planner.LineDir? = null
    private var tableDay = 0
    private var idleOpen = false

    private fun openStop(name: String, ids: List<Int>) {
        stopName = name; stopIds = ids; idleOpen = false
        if (mode != "stop" && mode != "table") stopBack = mode
        go("stop")
    }

    /** Linie z przystanku pogrupowane według kierunku, z najbliższymi odjazdami; dotyk = rozkład całego dnia. */
    private fun buildStop() {
        root.addView(ui.link("‹ Wróć") { mode = stopBack; build() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(ui.title(stopName))
        val net = Ztm.netCached() ?: run { root.addView(noNetHint()); return }
        val codes = stopIds.mapNotNull { net.stopCode[it].takeIf { c -> c.isNotEmpty() } }
        root.addView(ui.hint((if (codes.isNotEmpty()) "Słupki: ${codes.joinToString(", ")} · " else "") + "dotknij linii, aby zobaczyć cały rozkład"), ui.lp(2))
        val now = System.currentTimeMillis()
        val deps = Planner.departures(net, stopIds, now, limit = 400, perPattern = 3, horizonMin = 180)
        val byKey = deps.groupBy { Planner.lineOf(net, it.pat) + "|" + net.patHead[it.pat] }
        val all = Planner.linesAt(net, stopIds)
            .sortedBy { byKey[it.line + "|" + it.head]?.firstOrNull()?.time ?: Long.MAX_VALUE }
        // linie bez odjazdów w ciągu 3 h zwinięte na dole (w nocy to większość — nie zaśmiecają listy)
        val active = all.filter { byKey[it.line + "|" + it.head]?.isNotEmpty() == true }
        val idle = all - active.toSet()
        val lines = if (idleOpen) active + idle else active
        val c = ui.card(8)
        if (all.isEmpty()) c.addView(ui.hint("Z tego przystanku nic nie odjeżdża (pętla końcowa?)."))
        else if (active.isEmpty()) c.addView(ui.hint("W ciągu 3 godzin nic stąd nie odjeżdża. Rozkład każdej linii zobaczysz poniżej."))
        for ((i, ld) in lines.withIndex()) {
            if (i > 0) c.addView(ui.divider())
            val row = ui.hbox().apply {
                minimumHeight = dp(56); setPadding(dp(4), dp(6), dp(4), dp(6)); background = ui.touchBg(Color.TRANSPARENT, 10)
                setOnClickListener { tableLine = ld; tableDay = 0; go("table") }
            }
            row.addView(ui.lineBadge(ld.line, ld.color, ld.tram))
            val mid = ui.vbox().apply { setPadding(dp(12), 0, dp(8), 0) }
            mid.addView(ui.text("→ ${ld.head}", 16f, Ui.FG, true, 1))
            val next = byKey[ld.line + "|" + ld.head].orEmpty().take(3)
            mid.addView(ui.text(if (next.isEmpty()) "brak odjazdów w ciągu 3 godzin" else next.joinToString("   ") { hm(it.time) + if (it.live) "•" else "" }, 13f, Ui.DIM, lines = 1))
            row.addView(mid, ui.weight())
            next.firstOrNull()?.let { d ->
                row.addView(ui.text(waitText(d.time, now), 17f, if (d.live) Ui.GREEN else Ui.FG, true).apply { waits += this to d.time })
            }
            c.addView(row)
        }
        if (idle.isNotEmpty()) c.addView(ui.link((if (idleOpen) "▴ Ukryj" else "▾ Pozostałe linie") + " (${idle.size}) — teraz nie kursują", Ui.DIM) { idleOpen = !idleOpen; build() }
            .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(6))
        root.addView(c, ui.lp(12))
        root.addView(ui.hint("• = czas na żywo z opóźnieniem", Ui.DIM, 12f), ui.lp(6))
    }

    /** Klasyczna tablica: godziny × minuty dla jednej linii i kierunku, z zaznaczonym najbliższym kursem. */
    private fun buildTable() {
        val ld = tableLine ?: run { mode = "stop"; buildStop(); return }
        root.addView(ui.link("‹ $stopName") { mode = "stop"; build() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        val head = ui.hbox()
        head.addView(ui.lineBadge(ld.line, ld.color, ld.tram, 20f))
        head.addView(ui.text("→ ${ld.head}", 20f, Ui.FG, true, 2).apply { setPadding(dp(12), 0, 0, 0) }, ui.weight())
        root.addView(head, ui.lp(6))
        root.addView(ui.hint("z przystanku $stopName"))
        val days = listOf("Dziś", "Jutro", "Pojutrze")
        root.addView(ui.segmented(days, tableDay) { tableDay = it; build() }, ui.lp(10))
        val net = Ztm.netCached() ?: run { root.addView(noNetHint()); return }
        val (realDate, nowSec) = Ztm.dayAndSec(System.currentTimeMillis())
        val date = Ztm.plannerDate(net, Geo.ymdShift(realDate, tableDay))
        val secs = Planner.dayTimetable(net, stopIds, ld.line, ld.head, date)
        if (secs.isEmpty()) { root.addView(ui.hint("Tego dnia ta linia nie kursuje w tym kierunku."), ui.lp(12)); return }
        val nextSec = if (tableDay == 0) secs.firstOrNull { it >= nowSec } else null
        val c = ui.card(10)
        val byHour = secs.groupBy { (it / 3600) }
        var nextRow: View? = null
        for ((h, list) in byHour.toSortedMap()) {
            val row = ui.hbox().apply { setPadding(0, dp(5), 0, dp(5)); gravity = Gravity.TOP }
            val past = tableDay == 0 && (h + 1) * 3600 <= nowSec
            row.addView(ui.text("%02d".format(h % 24), 18f, if (past) Ui.DIM else Ui.ACCENT, true).apply { minWidth = dp(40) })
            val mins = android.text.SpannableStringBuilder()
            for ((i, sec) in list.withIndex()) {
                if (i > 0) mins.append("   ")
                val st = mins.length
                mins.append("%02d".format((sec % 3600) / 60))
                when {
                    sec == nextSec -> {
                        mins.setSpan(android.text.style.ForegroundColorSpan(Ui.GREEN), st, mins.length, 0)
                        mins.setSpan(android.text.style.StyleSpan(Typeface.BOLD), st, mins.length, 0)
                        mins.setSpan(android.text.style.UnderlineSpan(), st, mins.length, 0)
                    }
                    tableDay == 0 && sec < nowSec -> mins.setSpan(android.text.style.ForegroundColorSpan(Ui.DIM), st, mins.length, 0)
                }
            }
            row.addView(ui.text(mins, 17f, Ui.FG), ui.weight())
            if (nextSec != null && nextSec / 3600 == h) nextRow = row
            c.addView(row)
        }
        root.addView(c, ui.lp(12))
        if (nextSec != null) {
            val nextMs = Ztm.msOf(realDate, nextSec)
            root.addView(ui.hint("Najbliższy: ${hm(nextMs)} (zielony). Godziny po 23 to kursy nocne.", Ui.DIM, 12f), ui.lp(6))
            nextRow?.let { r -> scroll.post { scroll.smoothScrollTo(0, maxOf(0, r.top + c.top - dp(120))) } }
        }
    }

    /** „za ile”: poniżej minuty co do sekundy, potem w minutach, a po godzinie — godzina odjazdu. */
    /** Mapa na żywo z liniami i słupkami jednego z moich przystanków. */
    private fun openMap(g: Ztm.Group) {
        val lines = g.lines.ifEmpty {
            val st = Ztm.stops(this)
            g.stopIds.flatMap { id -> st[id]?.lines?.split(',', ' ')?.map { it.trim() } ?: emptyList() }.filter { it.isNotEmpty() }.distinct()
        }
        startActivity(VehicleMapActivity.intent(this, lines = lines, stops = g.stopIds))
    }

    private fun waitText(time: Long, now: Long): String {
        val s = ((time - now) / 1000L).toInt()
        return when {
            s <= 15 -> "teraz"
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min"
            else -> hm(time)
        }
    }

    private fun delayText(delay: Int?, live: Boolean): Pair<String, Int> {
        if (!live || delay == null) return "rozkład" to Ui.DIM
        val m = Math.round(delay / 60f)
        return when {
            Math.abs(delay) < 45 -> "● o czasie" to Ui.GREEN
            m > 0 -> "● +$m min" to Ui.ORANGE
            else -> "● $m min" to Ui.GREEN
        }
    }

    private fun netDepRow(net: TransitNet, d: Planner.NetDep, now: Long, pre: String? = null): View {
        val row = ui.hbox().apply {
            setPadding(0, dp(7), 0, dp(7)); minimumHeight = dp(48); background = ui.touchBg(Color.TRANSPARENT, 10)
            setOnClickListener { rideTrip = d.trip; ridePos = d.pos; rideBase = d.sched - net.depAt(d.trip, d.pos) * 1000L; rideBack = mode; go("ride") }
        }
        row.addView(ui.lineBadge(Planner.lineOf(net, d.pat), Planner.colorOf(net, d.pat), Planner.isTram(net, d.pat)))
        val mid = ui.vbox().apply { setPadding(dp(10), 0, dp(6), 0) }
        mid.addView(ui.text("→ " + net.patHead[d.pat], 15f, if (d.canceled) Ui.DIM else Ui.FG, lines = 1))
        val sub = pre ?: netSub(net, d)
        if (sub.isNotEmpty()) mid.addView(ui.text(sub, 12f, Ui.DIM, lines = 1))
        row.addView(mid, ui.weight())
        val right = ui.vbox().apply { gravity = Gravity.END }
        right.addView(ui.text(waitText(d.time, now), 17f, if (d.live) Ui.GREEN else Ui.FG, true).apply { gravity = Gravity.END; waits += this to d.time })
        val (dt, dc) = delayText(d.delay, d.live)
        right.addView(ui.text(dt, 12f, dc).apply { gravity = Gravity.END })
        row.addView(right)
        return row
    }

    private fun depRow(d: Ztm.Departure, now: Long, pre: String): View {
        val row = ui.hbox().apply {
            setPadding(0, dp(8), 0, dp(8)); minimumHeight = dp(48); background = ui.touchBg(Color.TRANSPARENT, 10)
            setOnClickListener { trackTrip = d.trip.id; trackStop = d.stopId; go("track") }
        }
        row.addView(ui.lineBadge(d.trip.line, Ztm.lineColor(d.trip), Ztm.isTram(d.trip)))
        val mid = ui.vbox().apply { setPadding(dp(10), 0, dp(6), 0) }
        mid.addView(ui.text(d.trip.head, 16f, if (d.canceled) Ui.DIM else Ui.FG, lines = 1))
        mid.addView(ui.text(pre.ifEmpty { hm(d.sched) + " wg rozkładu" }, 12f, Ui.DIM, lines = 1))
        row.addView(mid, ui.weight())
        val right = ui.vbox().apply { gravity = Gravity.END }
        right.addView(ui.text(waitText(d.time, now), 18f, if (d.live) Ui.GREEN else Ui.FG, true).apply { gravity = Gravity.END; waits += this to d.time })
        val (dt, dc) = delayText(d.delay, d.live)
        right.addView(ui.text(dt, 12f, dc).apply { gravity = Gravity.END })
        row.addView(right)
        return row
    }

    private fun km(m: Double) = if (m < 1000) "${(m / 10).roundToInt() * 10} m" else String.format("%.1f km", m / 1000).replace('.', ',')
    private fun hm(ms: Long) = android.text.format.DateFormat.format("HH:mm", ms).toString()

    // ---------- pozycja ----------

    private fun askLocation() {
        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQ_LOC)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_LOC) return
        if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) locate(true)
        else { locError = "Bez zgody na lokalizację wybierz przystanek ręcznie."; afterFix = null; build() }
    }

    /** Ustala pozycję w tle; [then] — po zakończeniu (także nieudanym). */
    private fun locate(force: Boolean, then: (() -> Unit)? = null) {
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

    private fun coords(pl: Places.Place): Pair<Double, Double>? = if (pl.isMy) fix?.let { it.lat to it.lon } else pl.lat to pl.lon

    // ---------- wyszukiwarka ----------

    private fun buildPlan() {
        header()
        // skąd / dokąd + zamiana
        val c = ui.card(10)
        val box = ui.hbox()
        val col = ui.vbox()
        col.addView(placeRow("Skąd", from, "🔵") { openPick("from") })
        col.addView(ui.divider())
        col.addView(placeRow("Dokąd", to, "📍") { openPick("to") })
        box.addView(col, ui.weight())
        box.addView(ui.link("⇅", Ui.ACCENT) {
            val t = to ?: return@link
            to = from; from = t; result = null; build(); maybeSearch()
        }.apply { textSize = 24f; contentDescription = "Zamień start i cel" })
        c.addView(box)
        root.addView(c, ui.lp(12))

        val target = to
        if (target == null) { quickPicks(); return }

        // kiedy + jeden przycisk „Opcje” ze skrótem ustawień; szczegóły dopiero po rozwinięciu
        root.addView(ui.chipRow(
            ui.chip(timeLabel(), opts.timeMs > 0L, check = false) { pickTime() },
            ui.chip((if (optsOpen) "▴ " else "▾ ") + "Opcje: " + optsSummary(), optsOpen || optsSummary() != "domyślne", check = false) { optsOpen = !optsOpen; build() },
        ), ui.lp(10))
        if (optsOpen) root.addView(ui.chipRow(
            ui.chip("🚋 Tramwaje", opts.trams) { if (opts.trams && !opts.buses) Toaster.show(this, "Zostaw co najmniej jeden środek transportu") else { opts.trams = !opts.trams; optsChanged() } },
            ui.chip("🚌 Autobusy", opts.buses) { if (opts.buses && !opts.trams) Toaster.show(this, "Zostaw co najmniej jeden środek transportu") else { opts.buses = !opts.buses; optsChanged() } },
        ), ui.lp(6))
        if (optsOpen) root.addView(ui.chipRow(
            ui.chip(transfersLabel(), opts.maxTransfers != 2, check = false) { pickTransfers() },
            ui.chip("🚶 Dojście do ${if (opts.maxWalkM >= 1000) "%.1f km".format(opts.maxWalkM / 1000.0).replace(".0", "").replace('.', ',') else "${opts.maxWalkM} m"}", opts.maxWalkM != 700, check = false) { pickWalk() },
        ))
        if (optsOpen) root.addView(ui.chipRow(
            ui.chip("🚶 Tempo ${"%.1f".format(opts.paceKmh).replace('.', ',')} km/h", opts.paceKmh != 4.3, check = false) { pickPace() },
            ui.chip("🚪 Na wyjście ${opts.exitMin} min", opts.exitMin != 3, check = false) { pickExit() },
        ), ui.lp(6))
        if (optsOpen) root.addView(ui.chipRow(
            ui.chip("„Wyjdź o” pod połączeniem", opts.showLeave) { opts.showLeave = !opts.showLeave; Planner.saveOpts(this, opts); build() },
            ui.chip("Czas czekania na przesiadkę", opts.showWait) { opts.showWait = !opts.showWait; Planner.saveOpts(this, opts); build() },
        ), ui.lp(6))
        if (optsOpen) root.addView(ui.segmented(listOf("Najszybsze", "Optymalne", "Mało przesiadek"), opts.profile) { opts.profile = it; optsChanged() }, ui.lp(6))
        if (optsOpen) root.addView(ui.hint(when (opts.profile) {
            0 -> "Najkrótszy czas podróży, nawet z ciasną przesiadką (zapas 1 min) i szybszym marszem."
            1 -> "Krótka podróż z bezpiecznym zapasem na przesiadkę (2 min)."
            else -> "Najmniej przesiadek, z wygodnym zapasem (4 min) — wolę dłużej, ale prościej."
        }, Ui.DIM, 12f))

        val r = result
        when {
            searching -> root.addView(ui.hint("Szukam połączeń…", Ui.FG, 15f), ui.lp(14))
            resultError != null -> root.addView(errorCard(resultError!!), ui.lp(12))
            r != null && r.journeys.isEmpty() -> {
                val e = ui.card()
                e.addView(ui.text("Brak połączeń z tymi ustawieniami", 16f, Ui.FG, true))
                e.addView(ui.hint("Spróbuj poluzować filtry:"))
                val fixes = ArrayList<View>()
                if (!opts.trams || !opts.buses) fixes += ui.chip("Tramwaje i autobusy", false) { opts.trams = true; opts.buses = true; optsChanged() }
                if (opts.maxTransfers < 3) fixes += ui.chip("Więcej przesiadek", false) { opts.maxTransfers = opts.maxTransfers + 1; optsChanged() }
                if (opts.maxWalkM < 1500) fixes += ui.chip("Dłuższe dojście", false) { opts.maxWalkM = if (opts.maxWalkM < 1000) 1000 else 1500; optsChanged() }
                if (fixes.isNotEmpty()) e.addView(ui.chipRow(*fixes.toTypedArray()), ui.lp(6))
                root.addView(e, ui.lp(12))
            }
            r != null -> {
                if (r.substituted) root.addView(ui.hint("Rozkład nie obejmuje tego dnia — pokazuję kursy z tego samego dnia tygodnia.", Ui.ORANGE), ui.lp(8))
                val now = System.currentTimeMillis()
                for ((i, j) in r.journeys.withIndex()) root.addView(journeyCard(r, j, i, now), ui.lp(if (i == 0) 12 else 8))
                if (!opts.arriveBy) root.addView(ui.link("Później ›") {
                    val last = r.journeys.maxOfOrNull { r.ms(it.firstRideDep) } ?: return@link
                    opts.timeMs = last + 60_000L; optsChanged(save = false)
                })
            }
        }
        root.addView(ui.link("Otwórz w Google Maps ›", Ui.DIM) { openGoogleMaps(target) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, ui.lp(10))
        planNearby()
    }

    private var optsOpen = false

    /** Skrót ustawień wyszukiwania do przycisku „Opcje”. */
    private fun optsSummary(): String {
        val p = ArrayList<String>()
        if (!opts.trams) p += "autobusy" else if (!opts.buses) p += "tramwaje"
        if (opts.maxTransfers != 2) p += when (opts.maxTransfers) { 0 -> "bez przesiadek"; 1 -> "1 przesiadka"; else -> "dowolne przesiadki" }
        if (opts.maxWalkM != 700) p += "dojście ${opts.maxWalkM} m"
        if (opts.profile != 1) p += if (opts.profile == 0) "najszybsze" else "mało przesiadek"
        return p.joinToString(" · ").ifEmpty { "domyślne" }
    }

    /** Pod wyszukiwarką: odjazdy w pobliżu (jak ekran główny Transit). */
    private fun planNearby() {
        if (!GeoFix.allowed(this) || Ztm.netCached() == null) return
        val model = depModel
        if (model == null || model.key != depKey() || System.currentTimeMillis() - model.at > 10_000L) computeDep()
        root.addView(ui.header("W pobliżu"), ui.lp(8))
        nearbyCard(model, compact = true)
    }

    private fun placeRow(label: String, pl: Places.Place?, icon: String, onClick: () -> Unit): View {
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

    /** Bez celu: ulubione, ostatnie trasy i miejsca — jedno dotknięcie. */
    private fun quickPicks() {
        val favs = Places.favorites(this)
        val home = favs.firstOrNull { it.label.equals("Dom", true) }
        val work = favs.firstOrNull { it.label.equals("Praca", true) }
        root.addView(ui.header("Szybki wybór"))
        root.addView(ui.chipRow(
            ui.chip("🏠 Dom", false) { if (home != null) setTo(home) else { pickTarget = "to"; Toaster.show(this, "Wyszukaj miejsce i przytrzymaj je, aby zapisać jako Dom"); go("pick") } },
            ui.chip("💼 Praca", false) { if (work != null) setTo(work) else { pickTarget = "to"; Toaster.show(this, "Wyszukaj miejsce i przytrzymaj je, aby zapisać jako Pracę"); go("pick") } },
            *favs.filter { it !== home && it !== work }.take(6).map { f -> ui.chip("⭐ ${f.title}", false) { setTo(f) } }.toTypedArray(),
        ))
        val routes = Places.recentRoutes(this)
        if (routes.isNotEmpty()) {
            root.addView(ui.header("Ostatnie trasy"))
            val c = ui.card(8)
            for ((a, b) in routes) c.addView(ui.row("↻", "${a.title} → ${b.title}", null, null, { from = a; setTo(b) }))
            root.addView(c)
        }
        root.addView(ui.hint("Wpisz przystanek, adres albo miejsce (np. „Stary Browar”). Ulubione zapiszesz, przytrzymując wynik wyszukiwania.", Ui.DIM, 12f), ui.lp(12))
    }

    private fun setTo(pl: Places.Place) { to = pl; result = null; go("plan"); maybeSearch() }

    private fun timeLabel(): String {
        if (opts.timeMs <= 0L) return "🕒 Teraz"
        val c = Calendar.getInstance().apply { timeInMillis = opts.timeMs }
        val today = Calendar.getInstance()
        val dd = (c.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR) + 365) % 365
        val day = when (dd) { 0 -> ""; 1 -> "jutro "; 2 -> "pojutrze "; else -> android.text.format.DateFormat.format("d.MM ", opts.timeMs).toString() }
        return (if (opts.arriveBy) "🏁 Przyjazd " else "🕒 Odjazd ") + day + hm(opts.timeMs)
    }

    private fun transfersLabel() = when (opts.maxTransfers) { 0 -> "🔁 Bez przesiadek"; 1 -> "🔁 Maks. 1 przesiadka"; 2 -> "🔁 Maks. 2 przesiadki"; else -> "🔁 Dowolnie przesiadek" }

    private fun optsChanged(save: Boolean = true) {
        if (save) Planner.saveOpts(this, opts)
        result = null
        build()
        maybeSearch()
    }

    private fun pickTransfers() {
        val vals = intArrayOf(0, 1, 2, 4)
        AlertDialog.Builder(this).setTitle("Przesiadki")
            .setSingleChoiceItems(arrayOf("Bez przesiadek (tylko bezpośrednie)", "Najwyżej 1", "Najwyżej 2", "Dowolnie (do 4)"), vals.indexOf(opts.maxTransfers).coerceAtLeast(0)) { d, i ->
                opts.maxTransfers = vals[i]; d.dismiss(); optsChanged()
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun pickPace() {
        val vals = doubleArrayOf(3.6, 4.0, 4.3, 4.8, 5.4)
        AlertDialog.Builder(this).setTitle("Twoje tempo marszu")
            .setSingleChoiceItems(arrayOf("Spokojne — 3,6 km/h (z dzieckiem, z bagażem)", "Wolniejsze — 4,0 km/h", "Zwykłe — 4,3 km/h (domyślne)", "Żwawe — 4,8 km/h", "Szybkie — 5,4 km/h"),
                vals.indexOfFirst { Math.abs(it - opts.paceKmh) < 0.05 }.let { if (it < 0) 2 else it }) { d, i ->
                opts.paceKmh = vals[i]; d.dismiss(); Planner.saveOpts(this, opts); build()
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun pickExit() {
        val vals = intArrayOf(0, 1, 2, 3, 5, 7, 10, 15)
        AlertDialog.Builder(this).setTitle("Ile potrzebujesz na wyjście?")
            .setSingleChoiceItems(vals.map { if (it == 0) "Nic — wychodzę od razu" else "$it min" }.toTypedArray(), vals.indexOf(opts.exitMin).coerceAtLeast(0)) { d, i ->
                opts.exitMin = vals[i]; d.dismiss(); Planner.saveOpts(this, opts); build()
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun pickWalk() {
        val vals = intArrayOf(400, 700, 1000, 1500)
        AlertDialog.Builder(this).setTitle("Dojście do przystanku (najwyżej)")
            .setSingleChoiceItems(arrayOf("400 m (ok. 5 min)", "700 m (ok. 9 min)", "1 km (ok. 13 min)", "1,5 km (ok. 20 min)"), vals.indexOf(opts.maxWalkM).coerceAtLeast(1)) { d, i ->
                opts.maxWalkM = vals[i]; d.dismiss(); optsChanged()
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun pickTime() {
        val box = ui.vbox(16)
        var arrive = opts.arriveBy
        var day = 0
        val base = Calendar.getInstance().apply { if (opts.timeMs > 0) timeInMillis = opts.timeMs }
        if (opts.timeMs > 0) {
            val today = Calendar.getInstance()
            day = ((base.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR) + 365) % 365).coerceIn(0, 2)
        }
        val segA = LinearLayout(this); val segD = LinearLayout(this)
        fun renderA() { segA.removeAllViews(); segA.addView(ui.segmented(listOf("Odjazd o", "Przyjazd do"), if (arrive) 1 else 0) { arrive = it == 1; renderA() }, LinearLayout.LayoutParams(-1, -2)) }
        fun renderD() { segD.removeAllViews(); segD.addView(ui.segmented(listOf("Dziś", "Jutro", "Pojutrze"), day) { day = it; renderD() }, LinearLayout.LayoutParams(-1, -2)) }
        renderA(); renderD()
        box.addView(segA, ui.lp())
        val tp = TimePicker(this).apply {
            setIs24HourView(true)
            hour = base.get(Calendar.HOUR_OF_DAY); minute = base.get(Calendar.MINUTE)
        }
        box.addView(tp, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        box.addView(segD, ui.lp(8))
        val sv = ScrollView(this).apply { addView(box) }
        AlertDialog.Builder(this).setTitle("Kiedy?").setView(sv)
            .setPositiveButton("Szukaj") { _, _ ->
                val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, day); set(Calendar.HOUR_OF_DAY, tp.hour); set(Calendar.MINUTE, tp.minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
                opts.timeMs = c.timeInMillis; opts.arriveBy = arrive
                optsChanged(save = false)
            }
            .setNeutralButton("Teraz") { _, _ -> opts.timeMs = 0L; opts.arriveBy = false; optsChanged(save = false) }
            .setNegativeButton("Anuluj", null).show()
    }

    private fun maybeSearch(afterLocate: Boolean = false) {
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
        val (fla, flo) = coords(from) ?: return
        val (tla, tlo) = coords(target) ?: return
        val gen = ++searchGen
        searching = true; resultError = null
        build()
        val o = Planner.Opts(opts.trams, opts.buses, opts.maxTransfers, opts.profile, opts.maxWalkM, opts.arriveBy, opts.timeMs,
            opts.paceKmh, opts.exitMin, opts.showLeave, opts.showWait)
        val a = from; val b = target
        Thread {
            Ztm.net(this)
            val r = try { Planner.search(this, a, fla, flo, b, tla, tlo, o) } catch (t: Throwable) { Planner.Result(emptyList(), null, 0, "", t.message ?: "błąd") }
            runOnUiThread {
                if (gen != searchGen) return@runOnUiThread
                searching = false
                if (r.error != null) { resultError = r.error; result = null } else { result = r; resultError = null; leaveOpen.clear(); fetchWalks(r) }
                if (r.journeys.isNotEmpty()) { Places.addRecent(this, b); Places.addRecent(this, a); Places.addRecentRoute(this, a, b) }
                if (mode == "plan") build()
            }
            Ztm.refreshLive(this, 20_000L)
            runOnUiThread { if (gen == searchGen && visible && mode == "plan") build() }
        }.start()
    }

    private fun errorCard(e: String): View {
        val c = ui.card()
        when (e) {
            "nostatic", "nonet" -> { c.addView(ui.text("Wyszukiwarka potrzebuje rozkładu", 16f, Ui.FG, true)); c.addView(noNetHint()) }
            "nofix" -> {
                c.addView(ui.text("Nie znam Twojej pozycji", 16f, Ui.FG, true))
                c.addView(ui.hint(locError ?: "Włącz lokalizację albo wybierz przystanek startowy."))
                c.addView(ui.chipRow(
                    ui.chip("📍 Spróbuj ponownie", false) { fix = null; maybeSearch() },
                    ui.chip("Wybierz start", false) { openPick("from") },
                ), ui.lp(6))
            }
            "far" -> { c.addView(ui.text("Za daleko od przystanków ZTM", 16f, Ui.FG, true)); c.addView(ui.hint("Start albo cel leży ponad 2,5 km od najbliższego przystanku. Spróbuj Google Maps.")) }
            else -> { c.addView(ui.text("Coś poszło nie tak", 16f, Ui.FG, true)); c.addView(ui.hint(e)) }
        }
        return c
    }

    private fun stopLabel(net: TransitNet, s: Int) = net.stopName[s]

    /** Krótki pasek przebiegu podróży: 🚶4 › [12] › [162] › 🚶2 */
    private fun legStrip(net: TransitNet, j: Journey): View {
        val row = ui.hbox().apply { setPadding(0, dp(6), 0, dp(2)) }
        var first = true
        fun sep() { if (!first) row.addView(ui.text("›", 14f, Ui.DIM).apply { setPadding(dp(5), 0, dp(5), 0) }); first = false }
        for (l in j.legs) when (l) {
            is Leg.Walk -> {
                val m = ((l.arr - l.dep) / 60.0).roundToInt()
                if (m < 1 && j.legs.size > 1) continue
                sep(); row.addView(ui.text("🚶$m", 14f, Ui.DIM))
            }
            is Leg.Ride -> { sep(); row.addView(ui.lineBadge(Planner.lineOf(net, l.pat), Planner.colorOf(net, l.pat), Planner.isTram(net, l.pat), 13f)) }
        }
        return row
    }

    /** Kiedy wyjść: odjazd pierwszego pojazdu (na żywo) − marsz po prawdziwej trasie − zapas na wyjście. */
    private class Leave(val at: Long, val walkSec: Int, val routeM: Double?, val straightM: Double, val board: Long, val stop: Int, val exact: Boolean)

    private fun leaveInfo(r: Planner.Result, j: Journey): Leave? {
        val net = r.net ?: return null
        val first = j.rides.firstOrNull() ?: return null
        val stop = net.patStop(first.pat, first.board)
        val live = Ztm.livePrediction(net, first.trip, first.board, r.ms(first.dep))
        val board = live.first
        if (from.kind == Places.STOP) return Leave(board, 0, null, 0.0, board, stop, true)
        val (fla, flo) = coords(from) ?: return null
        val straight = Geo.dist(fla, flo, net.lat[stop], net.lon[stop])
        val route = WalkRoute.cached(this, fla, flo, net.lat[stop], net.lon[stop])
        val walk = if (route != null) WalkRoute.sec(route, opts.walkSpeed) else Planner.walkSec(straight, opts.walkSpeed)
        return Leave(board - walk * 1000L - opts.exitMin * 60_000L, walk, route, straight, board, stop, route != null)
    }

    /** Prawdziwe trasy piesze do przystanków startowych (w tle; po pobraniu odświeża wyniki). */
    private fun fetchWalks(r: Planner.Result) {
        val net = r.net ?: return
        if (from.kind == Places.STOP) return
        val (fla, flo) = coords(from) ?: return
        val stops = r.journeys.mapNotNull { j -> j.rides.firstOrNull()?.let { net.patStop(it.pat, it.board) } }.distinct()
        Thread {
            var any = false
            for (st in stops) {
                if (WalkRoute.cached(this, fla, flo, net.lat[st], net.lon[st]) != null) continue
                if (WalkRoute.meters(this, fla, flo, net.lat[st], net.lon[st]) != null) any = true
            }
            if (any) runOnUiThread { if (result === r && visible && (mode == "plan" || mode == "journey")) build() }
        }.start()
    }

    private val leaveOpen = HashSet<Int>()

    private fun journeyCard(r: Planner.Result, j: Journey, idx: Int, now: Long): View {
        val net = r.net!!
        val c = ui.card().apply {
            background = ui.touchBg(Ui.CARD, 16)
            setOnClickListener { journeyIdx = idx; expanded.clear(); go("journey") }
        }
        val rides = j.rides
        // 1) godziny wg rozkładu: „07:42–07:58  08:03–08:20” (każdy pojazd: odjazd–przyjazd)
        val top = ui.hbox()
        val times = if (rides.isEmpty()) "Pieszo ${hm(r.ms(j.dep))}–${hm(r.ms(j.arr))}"
            else rides.joinToString("   ") { "${hm(r.ms(it.dep))}–${hm(r.ms(it.arr))}" }
        top.addView(ui.text(times, if (rides.size > 2) 16f else 18f, Ui.FG, true, 2), ui.weight())
        val dur = ((j.arr - j.dep) / 60.0).roundToInt()
        top.addView(ui.text("$dur min", 14f, Ui.DIM))
        c.addView(top)
        // 2) linie (dotknij = pojazd na mapie na żywo) + opcjonalnie czekanie na przesiadkę
        if (rides.isNotEmpty()) {
            val strip = ui.hbox().apply { setPadding(0, dp(6), 0, dp(2)) }
            for ((i, l) in rides.withIndex()) {
                if (i > 0) {
                    val prev = rides[i - 1]
                    val waitMin = ((l.dep - prev.arr) / 60.0).roundToInt()
                    strip.addView(ui.text(if (opts.showWait && waitMin > 0) "  ⋯ $waitMin min ⋯  " else "  ›  ", 13f, Ui.DIM))
                }
                strip.addView(ui.lineBadge(Planner.lineOf(net, l.pat), Planner.colorOf(net, l.pat), Planner.isTram(net, l.pat), 14f).apply {
                    setOnClickListener { openLegMap(net, r, l) }
                    contentDescription = "Linia ${Planner.lineOf(net, l.pat)} — pokaż pojazd na mapie"
                })
            }
            val first = rides.first()
            val live = Ztm.livePrediction(net, first.trip, first.board, r.ms(first.dep))
            if (live.second != null) {
                val (dt, dc) = delayText(live.second, true)
                strip.addView(View(this), ui.weight())
                strip.addView(ui.text(dt, 12f, dc))
            }
            c.addView(strip)
            c.addView(ui.text("z: ${stopLabel(net, net.patStop(first.pat, first.board))}" + if (j.transfers > 0) " · ${trLabel(j.transfers)}" else "", 13f, Ui.DIM, lines = 1))
        }
        if (rides.isNotEmpty() && Ztm.liveCanceled(net, rides.first().trip)) c.addView(ui.text("⚠ kurs odwołany", 13f, Ui.RED, true))
        riskText(r, j)?.let { c.addView(ui.text(it, 13f, Ui.ORANGE, true), ui.lp(2)) }
        // 3) „Wyjdź o …” — przytrzymaj: kroki po kolei
        if (opts.showLeave && rides.isNotEmpty()) {
            val lv = leaveInfo(r, j)
            if (lv != null) {
                val lm = ((lv.at - now) / 60_000.0).let { Math.floor(it).toInt() }
                val atStop = from.kind == Places.STOP
                val main = when {
                    lv.board < now - 60_000L -> "Ten kurs już odjechał"
                    atStop -> "Odjazd ${hm(lv.board)} · " + (if (lm <= 0) "teraz" else "za $lm min")
                    lm < -1 -> "Wyjdź o ${hm(lv.at)} — już nie zdążysz spokojnie"
                    lm <= 0 -> "Wyjdź teraz (${hm(lv.at)})"
                    else -> "Wyjdź o ${hm(lv.at)} · za $lm min"
                }
                val open = idx in leaveOpen
                val note = ui.vbox().apply {
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    background = ui.touchBg(Ui.CARD2, 12)
                    setOnClickListener { journeyIdx = idx; expanded.clear(); go("journey") }
                    setOnLongClickListener { ui.tick(it); if (!leaveOpen.remove(idx)) leaveOpen += idx; build(); true }
                }
                val nr = ui.hbox()
                nr.addView(ui.text("🚪 $main", 15f, if (lm < -1 && !atStop) Ui.ORANGE else Ui.ACCENT, true, 2), ui.weight())
                nr.addView(ui.text(if (open) "▴" else "(przytrzymaj)", 11f, Ui.DIM))
                note.addView(nr)
                if (!atStop) note.addView(ui.text(
                    "${opts.exitMin} min na wyjście + ${Math.ceil(lv.walkSec / 60.0).toInt()} min marszu" +
                        (if (lv.routeM != null) " (${km(lv.routeM)} chodnikami)" else " (ok. ${km(lv.straightM * 1.35)})"), 12f, Ui.DIM))
                if (open) note.addView(steps(r, j, lv), ui.lp(6))
                c.addView(note, ui.lp(8))
            }
        }
        return c
    }

    private fun trLabel(n: Int) = when (n) { 0 -> "bez przesiadek"; 1 -> "1 przesiadka"; in 2..4 -> "$n przesiadki"; else -> "$n przesiadek" }

    /** Kroki po kolei: wyjście, marsz, odjazd, przesiadki, przyjazd, dojście do celu. */
    private fun steps(r: Planner.Result, j: Journey, lv: Leave): View {
        val net = r.net!!
        val box = ui.vbox()
        fun step(t: Long?, txt: String, col: Int = Ui.FG) {
            val row = ui.hbox().apply { setPadding(0, dp(3), 0, dp(3)) }
            row.addView(ui.text(t?.let { hm(it) } ?: "", 13f, Ui.DIM, true).apply { minWidth = dp(46) })
            row.addView(ui.text(txt, 13f, col, lines = 3), ui.weight())
            box.addView(row)
        }
        if (from.kind != Places.STOP) {
            step(lv.at, "Zbierz się i wyjdź (${opts.exitMin} min)")
            step(lv.at + opts.exitMin * 60_000L, "Idź na przystanek ${net.stopName[lv.stop]} — ${Math.ceil(lv.walkSec / 60.0).toInt()} min")
        }
        val rides = j.rides
        for ((i, l) in rides.withIndex()) {
            val bs = net.patStop(l.pat, l.board); val al = net.patStop(l.pat, l.alight)
            val code = net.stopCode[bs].takeIf { it.isNotEmpty() }?.let { " (słupek $it)" } ?: ""
            step(r.ms(l.dep), "Odjazd ${Planner.lineOf(net, l.pat)} → ${net.patHead[l.pat]} z ${net.stopName[bs]}$code", Ui.ACCENT)
            step(r.ms(l.arr), "Wysiądź: ${net.stopName[al]} (${l.alight - l.board} przyst.)")
            val next = rides.getOrNull(i + 1)
            if (next != null) {
                val ns = net.patStop(next.pat, next.board)
                val walk = j.legs.filterIsInstance<Leg.Walk>().firstOrNull { it.dep >= l.arr && it.arr <= next.dep }
                val wMin = walk?.let { ((it.arr - it.dep) / 60.0).roundToInt() } ?: 0
                val wait = ((next.dep - l.arr) / 60.0).roundToInt() - wMin
                step(null, (if (ns != al && net.stopName[ns] != net.stopName[al]) "Przejdź na ${net.stopName[ns]} ($wMin min)" else if (ns != al) "Przejdź na słupek ${net.stopCode[ns]}" else "Zostań na przystanku") +
                    if (wait > 0) " · czekasz ok. $wait min" else "", Ui.DIM)
            }
        }
        val lastWalk = j.legs.lastOrNull() as? Leg.Walk
        if (lastWalk != null && lastWalk.arr - lastWalk.dep >= 30) step(r.ms(lastWalk.dep), "Dojdź do celu — ${((lastWalk.arr - lastWalk.dep) / 60.0).roundToInt()} min")
        step(r.ms(j.arr), "Na miejscu: ${to?.title ?: "cel"}", Ui.GREEN)
        return box
    }

    /** Pojazd danego odcinka na mapie na żywo, z etykietą (opóźnienie, za ile będzie na przystanku wsiadania). */
    private fun openLegMap(net: TransitNet, r: Planner.Result, l: Leg.Ride) {
        val stop = net.patStop(l.pat, l.board)
        val tripId = net.tripId[l.trip]
        if (Ztm.liveVehicle(net, l.trip) == null) Toaster.show(this, "Pojazd jeszcze nie nadaje pozycji — pokażę go, gdy ruszy")
        startActivity(VehicleMapActivity.forLeg(this, tripId, net.stopId[stop], l.board, r.ms(l.dep), net.stopName[stop]))
    }

    private fun riskText(r: Planner.Result, j: Journey): String? {
        val net = r.net ?: return null
        val legs = j.legs
        for (i in legs.indices) {
            val a = legs[i] as? Leg.Ride ?: continue
            var walk = 0; var k = i + 1
            while (k < legs.size && legs[k] is Leg.Walk) { walk += legs[k].arr - legs[k].dep; k++ }
            val b = legs.getOrNull(k) as? Leg.Ride ?: continue
            if (Planner.transferRisk(net, r, a, walk, b, opts.minTransferSec)) return "⚠ Przesiadka na ${Planner.lineOf(net, b.pat)} zagrożona (opóźnienie)"
        }
        return null
    }

    // ---------- szczegóły połączenia ----------

    private fun buildJourney() {
        val r = result
        val j = r?.journeys?.getOrNull(journeyIdx)
        val net = r?.net
        root.addView(ui.link("‹ Wyniki") { go("plan") }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        if (r == null || j == null || net == null) { root.addView(ui.hint("Brak połączenia — wyszukaj ponownie.")); return }
        val dur = ((j.arr - j.dep) / 60.0).roundToInt()
        root.addView(ui.title("${hm(r.ms(j.dep))} → ${hm(r.ms(j.arr))}"))
        root.addView(ui.text("$dur min · ${from.title} → ${to?.title ?: ""}", 14f, Ui.DIM, lines = 2))
        riskText(r, j)?.let { root.addView(ui.text(it, 14f, Ui.ORANGE, true), ui.lp(6)) }
        // kiedy wyjść + kroki (to samo, co po przytrzymaniu notki w wynikach)
        leaveInfo(r, j)?.let { lv ->
            if (j.rides.isNotEmpty()) {
                val lc = ui.card(12)
                lc.addView(ui.text(if (from.kind == Places.STOP) "🚏 Bądź na przystanku przed ${hm(lv.board)}" else "🚪 Wyjdź o ${hm(lv.at)}", 17f, Ui.ACCENT, true))
                lc.addView(steps(r, j, lv), ui.lp(6))
                root.addView(lc, ui.lp(10))
            }
        }
        val c = ui.card()
        for ((li, l) in j.legs.withIndex()) {
            when (l) {
                is Leg.Walk -> {
                    val min = ((l.arr - l.dep) / 60.0).roundToInt().coerceAtLeast(1)
                    val (titleT, sub) = when {
                        l.fromStop < 0 && l.toStop < 0 -> "🚶 Idź pieszo do celu" to "$min min"
                        l.fromStop < 0 -> "🚶 Idź na przystanek ${net.stopName[l.toStop]}" to "$min min" + walkDist(net, l)
                        l.toStop < 0 -> "🏁 Dojdź do celu" to "$min min" + walkDist(net, l)
                        net.stopName[l.fromStop] == net.stopName[l.toStop] -> "🚶 Przejdź na słupek ${net.stopCode[l.toStop]}" to "$min min · ten sam przystanek"
                        else -> "🚶 Przejdź na przystanek ${net.stopName[l.toStop]}" to "$min min" + walkDist(net, l)
                    }
                    if (l.arr - l.dep < 30 && !(l.fromStop < 0 && l.toStop < 0)) continue
                    c.addView(timeline(hm(r.ms(l.dep)), null, ui.vbox().apply {
                        addView(ui.text(titleT, 15f, Ui.FG, lines = 2)); addView(ui.text(sub, 13f, Ui.DIM))
                    }))
                }
                is Leg.Ride -> c.addView(rideBlock(net, r, l, li))
            }
        }
        // przyjazd: z opóźnieniem ostatniego pojazdu, gdy znane
        val lastRide = j.rides.lastOrNull()
        val arrive = if (lastRide != null) {
            val la = Ztm.livePrediction(net, lastRide.trip, lastRide.alight, r.ms(lastRide.arr))
            if (la.second != null) la.first + (j.arr - lastRide.arr) * 1000L else r.ms(j.arr)
        } else r.ms(j.arr)
        c.addView(timeline(hm(arrive), null, ui.text("🏁 Na miejscu: ${to?.title ?: "cel"}", 15f, Ui.ACCENT, true, 2)))
        root.addView(c, ui.lp(12))
        to?.let { t -> root.addView(ui.button("Otwórz w Google Maps", false) { openGoogleMaps(t) }, ui.lp(12)) }
        root.addView(ui.hint("Odświeża się co 15 s. ${if (Ztm.vehiclesAge() >= 0) "Pozycje pojazdów sprzed ${Ztm.vehiclesAge() / 1000} s. " else ""}Dane: ${Ztm.SOURCE}.", Ui.DIM, 12f))
    }

    private fun walkDist(net: TransitNet, l: Leg.Walk): String {
        val a = if (l.fromStop >= 0) net.lat[l.fromStop] to net.lon[l.fromStop] else coords(from)
        val b = if (l.toStop >= 0) net.lat[l.toStop] to net.lon[l.toStop] else to?.let { coords(it) }
        if (a == null || b == null) return ""
        return " · ok. " + km(Geo.dist(a.first, a.second, b.first, b.second) * 1.25)
    }

    private fun timeline(time: String, bar: Int?, content: View): View {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, dp(8)) }
        row.addView(ui.text(time, 15f, Ui.FG, true).apply { minWidth = dp(52) })
        row.addView(View(this).apply { setBackgroundColor(bar ?: Ui.LINE) }, LinearLayout.LayoutParams(dp(if (bar != null) 4 else 2), ViewGroup.LayoutParams.MATCH_PARENT).apply { rightMargin = dp(10); leftMargin = dp(if (bar != null) 0 else 1) })
        row.addView(content, ui.weight())
        return row
    }

    private fun rideBlock(net: TransitNet, r: Planner.Result, l: Leg.Ride, li: Int): View {
        val color = Planner.colorOf(net, l.pat)
        val boardStop = net.patStop(l.pat, l.board); val alightStop = net.patStop(l.pat, l.alight)
        val live = Ztm.livePrediction(net, l.trip, l.board, r.ms(l.dep))
        val liveArr = Ztm.livePrediction(net, l.trip, l.alight, r.ms(l.arr))
        val box = ui.vbox()
        val head = ui.hbox()
        head.addView(ui.lineBadge(Planner.lineOf(net, l.pat), color, Planner.isTram(net, l.pat)))
        head.addView(ui.text("  → ${net.patHead[l.pat]}", 16f, Ui.FG, true, 2), ui.weight())
        box.addView(head)
        val n = l.alight - l.board
        val min = ((l.arr - l.dep) / 60.0).roundToInt()
        val code = net.stopCode[boardStop].takeIf { it.isNotEmpty() }?.let { " (słupek $it)" } ?: ""
        box.addView(ui.text("Wsiądź: ${net.stopName[boardStop]}$code", 14f, Ui.FG, lines = 2), ui.lp(4))
        val (dt, dc) = delayText(live.second, live.second != null)
        val liveLine = ArrayList<String>()
        if (live.second != null) liveLine += "$dt · odjazd ${hm(live.first)}"
        Planner.approach(net, l.trip, l.board)?.let { (k, m) -> liveLine += if (k == 0) "pojazd na przystanku" else "pojazd $k przyst. wcześniej (${km(m)})" }
        if (Ztm.liveCanceled(net, l.trip)) box.addView(ui.text("⚠ kurs odwołany", 14f, Ui.RED, true))
        if (liveLine.isNotEmpty()) box.addView(ui.text(liveLine.joinToString(" · "), 13f, dc))
        else box.addView(ui.text("wg rozkładu", 13f, Ui.DIM))
        box.addView(ui.link(if (li in expanded) "▾ $n przyst. · $min min" else "▸ $n przyst. · $min min", Ui.DIM) {
            if (!expanded.remove(li)) expanded += li; build()
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(0, 0, dp(10), 0) })
        if (li in expanded) {
            val delay = (live.second ?: 0) * 1000L
            for (k in l.board + 1 until l.alight) {
                val s = net.patStop(l.pat, k)
                val t = r.ms(net.depAt(l.trip, k) + l.dayOff) + delay
                box.addView(ui.text("${hm(t)}  ${net.stopName[s]}", 13f, Ui.DIM, lines = 1).apply { setPadding(dp(6), dp(2), 0, dp(2)) })
            }
        }
        val arrT = if (liveArr.second != null) liveArr.first else r.ms(l.arr)
        box.addView(ui.text("Wysiądź: ${net.stopName[alightStop]} · ${hm(arrT)}", 14f, Ui.FG, true, 2))
        box.addView(ui.link(if (Ztm.liveVehicle(net, l.trip) != null) "🗺 Pojazd na mapie na żywo ›" else "🗺 Mapa (pojazd pojawi się, gdy ruszy) ›", Ui.ACCENT) {
            openLegMap(net, r, l)
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; setPadding(0, 0, dp(10), 0) })
        return timeline(hm(if (live.second != null) live.first else r.ms(l.dep)), color, box)
    }

    // ---------- przejazd (z „w pobliżu”) ----------

    private fun buildRide() {
        val net = Ztm.netCached()
        root.addView(ui.link("‹ Wróć") { mode = rideBack; build() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        if (net == null || rideTrip < 0) { root.addView(ui.hint("Brak danych kursu.")); return }
        val pat = Ztm.patOfTrip(net, rideTrip)
        val len = net.patLen(pat)
        val now = System.currentTimeMillis()
        val ms = { k: Int -> rideBase + net.depAt(rideTrip, k) * 1000L }
        val live = Ztm.livePrediction(net, rideTrip, ridePos, ms(ridePos))
        val head = ui.hbox().apply { setPadding(0, dp(8), 0, dp(6)) }
        head.addView(ui.lineBadge(Planner.lineOf(net, pat), Planner.colorOf(net, pat), Planner.isTram(net, pat)))
        head.addView(ui.text("  → ${net.patHead[pat]}", 20f, Ui.FG, true, 2), ui.weight())
        root.addView(head)
        val myStop = net.patStop(pat, ridePos)
        val (dt, dc) = delayText(live.second, live.second != null)
        root.addView(ui.text("${net.stopName[myStop]}: ${waitText(live.first, now)}  ($dt)", 17f, if (live.second != null) Ui.GREEN else Ui.FG))
        val v = Ztm.liveVehicle(net, rideTrip)
        val appr = Planner.approach(net, rideTrip, ridePos)
        root.addView(ui.hint(when {
            v == null -> "Pojazd jeszcze nie nadaje pozycji (zwykle zaczyna tuż przed startem kursu)."
            appr == null -> "Pojazd ${v.label.ifEmpty { v.id }} minął już ten przystanek."
            appr.first == 0 -> "Pojazd ${v.label.ifEmpty { v.id }} jest na przystanku albo tuż przed nim."
            else -> "Pojazd ${v.label.ifEmpty { v.id }}: ${appr.first} przyst. przed Tobą, ok. ${km(appr.second)}" + (if (v.speed > 0.5f) " · ${(v.speed * 3.6f).roundToInt()} km/h" else "")
        }, Ui.FG, 15f))
        if (v != null) root.addView(ui.button("Pokaż pojazd na mapie", true) {
            startActivity(VehicleMapActivity.intent(this, trip = v.tripId))
        }, ui.lp(10))
        var vIdx = -1
        if (v != null) for (i in 0 until len) if (net.patSeq[net.patStopOff[pat] + i] >= v.stopSeq) { vIdx = i; break }
        val fromI = maxOf(0, minOf(if (vIdx >= 0) vIdx - 2 else ridePos - 3, ridePos - 1))
        val c = ui.card()
        val delay = (live.second ?: 0) * 1000L
        for (k in fromI until len) {
            val isV = k == vIdx; val isMe = k == ridePos
            val row = ui.hbox().apply { setPadding(0, dp(6), 0, dp(6)) }
            row.addView(ui.text(when { isV && v?.status == 1 -> "🚋"; isV -> "▼"; vIdx >= 0 && k < vIdx -> "·"; else -> "○" }, 16f, if (isV) Ui.ACCENT else Ui.DIM).apply { gravity = Gravity.CENTER; minWidth = dp(28) })
            row.addView(ui.text(net.stopName[net.patStop(pat, k)] + if (isMe) "  ← tutaj" else "", if (isMe) 16f else 15f, if (isMe) Ui.ACCENT else if (vIdx >= 0 && k < vIdx) Ui.DIM else Ui.FG, isMe, 1), ui.weight())
            row.addView(ui.text(hm(ms(k) + if (vIdx < 0 || k >= vIdx) delay else 0L), 14f, Ui.DIM))
            c.addView(row)
        }
        root.addView(c, ui.lp(12))
        root.addView(ui.hint("Odświeża się co 15 s. Dane: ${Ztm.SOURCE}.", Ui.DIM, 12f))
    }

    // ---------- wybór miejsca ----------

    private fun openPick(target: String) { pickTarget = target; go("pick") }

    private fun buildPick() {
        root.addView(ui.link("‹ Wróć") { hideKeyboard(); go("plan") }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(ui.title(if (pickTarget == "from") "Skąd jedziesz?" else "Dokąd jedziesz?"))
        val results = ui.vbox()
        val et = EditText(this).apply {
            hint = "Przystanek, adres albo miejsce"
            setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 17f; isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = ui.rounded(Ui.CARD, 14, Ui.LINE)
            setPadding(dp(14), dp(13), dp(14), dp(13))
        }
        var addrJob: Runnable? = null
        fun render(q: String) {
            results.removeAllViews()
            if (q.isBlank()) {
                results.addView(ui.row("📍", "Moja lokalizacja", if (GeoFix.allowed(this)) "dokładna pozycja z GPS" else "wymaga zgody na lokalizację", null, { choose(Places.Place.my()) }))
                val favs = Places.favorites(this)
                if (favs.isNotEmpty()) {
                    results.addView(ui.header("Ulubione"))
                    for (f in favs) results.addView(placeResult(f, favIcon(f), true))
                }
                val rec = Places.recents(this).filter { r -> favs.none { it.same(r) } }
                if (rec.isNotEmpty()) {
                    results.addView(ui.header("Ostatnio"))
                    for (p in rec) results.addView(placeResult(p, if (p.kind == Places.STOP) "🚏" else "🕘", false))
                }
                results.addView(ui.hint("Przytrzymaj wynik, aby zapisać go jako 🏠 Dom, 💼 Pracę albo ⭐ ulubione.", Ui.DIM, 12f), ui.lp(10))
                return
            }
            val st = Places.stops(this, q)
            if (st.isNotEmpty()) {
                results.addView(ui.header("Przystanki"))
                for (p in st) results.addView(placeResult(p, "🚏", false))
            }
            if (q.trim().length >= 3) {
                results.addView(ui.header("Adresy i miejsca"))
                val slot = ui.vbox()
                slot.addView(ui.hint("Szukam…"))
                results.addView(slot)
                addrJob?.let { h.removeCallbacks(it) }
                val job = Runnable {
                    val near = fix ?: GeoFix.last
                    Thread {
                        val list = Places.addresses(q, near?.lat ?: 52.4064, near?.lon ?: 16.9252)
                        runOnUiThread {
                            if (et.text.toString() != q || mode != "pick") return@runOnUiThread
                            slot.removeAllViews()
                            if (list.isEmpty()) slot.addView(ui.hint(if (st.isEmpty()) "Nic nie znalazłem. Sprawdź pisownię albo internet (adresy wymagają internetu)." else "Brak adresów (albo brak internetu)."))
                            for (p in list) slot.addView(placeResult(p, "📌", false))
                            slot.addView(ui.hint("Adresy: © OpenStreetMap (Photon)", Ui.DIM, 11f))
                        }
                    }.start()
                }
                addrJob = job
                h.postDelayed(job, 450L)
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
        et.postDelayed({ (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT) }, 150L)
    }

    private fun favIcon(f: Places.Place) = when { f.label.equals("Dom", true) -> "🏠"; f.label.equals("Praca", true) -> "💼"; else -> "⭐" }

    private fun placeResult(p: Places.Place, icon: String, fav: Boolean): View =
        ui.row(icon, p.title, if (p.label.isNotEmpty()) p.name + (if (p.sub.isNotEmpty()) " · ${p.sub}" else "") else p.sub, null, { choose(p) }, { favDialog(p, fav) })

    private fun favDialog(p: Places.Place, isFav: Boolean) {
        val items = if (isFav) arrayOf("Usuń z ulubionych") else arrayOf("🏠 Zapisz jako Dom", "💼 Zapisz jako Pracę", "⭐ Dodaj do ulubionych")
        AlertDialog.Builder(this).setTitle(p.title).setItems(items) { _, w ->
            if (isFav) Places.removeFavorite(this, p)
            else Places.addFavorite(this, p.withLabel(""), when (w) { 0 -> "Dom"; 1 -> "Praca"; else -> "" })
            Toaster.show(this, if (isFav) "Usunięto" else "Zapisano")
            build()
        }.setNegativeButton("Anuluj", null).show()
    }

    private fun choose(p: Places.Place) {
        hideKeyboard()
        if (p.isMy && !GeoFix.allowed(this)) askLocation()
        if (pickTarget == "from") {
            from = p
            if (to?.same(p) == true) to = null
        } else {
            to = p
            if (from.same(p)) from = Places.Place.my()
        }
        Places.addRecent(this, p)
        result = null
        go("plan")
        maybeSearch()
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(root.windowToken, 0)
    }

    private fun openGoogleMaps(target: Places.Place) {
        val t = if (target.isMy) fix?.let { Places.Place(Places.ADDR, "Moja lokalizacja", "", it.lat, it.lon) } ?: return else target
        val f = if (from.isMy) null else from
        openUri(Places.googleMapsUrl(f, t))
    }

    private fun openUri(u: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (_: Throwable) { Toaster.show(this, "Brak aplikacji do otwarcia mapy") }
    }

    // ---------- śledzenie pojazdu (moje przystanki) ----------

    private fun buildTrack() {
        val tripId = trackTrip ?: run { mode = "dep"; buildDep(); return }
        val now = System.currentTimeMillis()
        val g = Ztm.groups(this).firstOrNull { trackStop in it.stopIds }
        val dep = g?.let { Ztm.departures(this, it, now, 40, 180) }?.firstOrNull { it.trip.id == tripId }
            ?: Ztm.index(this)?.trips?.firstOrNull { it.id == tripId }?.let { t ->
                val i = t.stops.indexOf(trackStop ?: "").coerceAtLeast(0)
                Ztm.Departure(t, t.stops[i], i, 0L, 0L, null, false, Ztm.vehicle(t.id), false)
            }
        root.addView(ui.link("‹ Wróć do odjazdów") { mode = "dep"; trackTrip = null; build() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        if (dep == null) { root.addView(ui.hint("Ten kurs już odjechał albo nie ma go w rozkładzie.")); return }
        val t = dep.trip
        val head = ui.hbox().apply { setPadding(0, dp(8), 0, dp(6)) }
        head.addView(ui.lineBadge(t.line, Ztm.lineColor(t), Ztm.isTram(t)))
        head.addView(ui.text("  → ${t.head}", 20f, Ui.FG, true, 2), ui.weight())
        root.addView(head)
        val st = Ztm.stops(this)
        val myName = st[dep.stopId]?.name ?: ""
        val v = dep.vehicle ?: Ztm.vehicle(t.id)
        if (dep.time > 0) {
            val dl = Ztm.fmtDelay(dep)
            root.addView(ui.text("Na przystanku $myName: ${Ztm.fmtWait(dep, now)}" + (if (dl != null) "  ($dl min)" else if (dep.live) "  (o czasie)" else "  (wg rozkładu)"), 17f, if (dep.live) Ui.GREEN else Ui.FG))
        }
        val appr = Ztm.approach(this, dep)
        root.addView(ui.hint(when {
            v == null -> "Pojazd jeszcze nie nadaje pozycji (zwykle zaczyna przed startem kursu)."
            appr == null -> "Pojazd ${v.label.ifEmpty { v.id }} minął już Twój przystanek."
            appr.first == 0 -> "Pojazd ${v.label.ifEmpty { v.id }} jest na Twoim przystanku albo tuż przed nim."
            else -> "Pojazd ${v.label.ifEmpty { v.id }}: ${appr.first} przyst. przed Tobą, ok. ${km(appr.second)}" + (if (v.speed > 0.5f) " · ${(v.speed * 3.6f).roundToInt()} km/h" else "")
        }, Ui.FG, 15f))
        if (v != null) root.addView(ui.button("Pokaż pojazd na mapie", true) {
            startActivity(VehicleMapActivity.intent(this, trip = v.tripId, stops = listOf(dep.stopId)))
        }, ui.lp(10))
        val vIdx = if (v != null) t.seqs.indexOfFirst { it >= v.stopSeq }.let { if (it < 0) t.stops.indexOf(v.stopId) else it } else -1
        val fromI = maxOf(0, minOf(if (vIdx >= 0) vIdx - 2 else dep.stopIdx - 4, dep.stopIdx - 1))
        val toI = minOf(t.stops.size - 1, dep.stopIdx + 2)
        val c = ui.card()
        val delayS = dep.delay ?: 0
        val dayStart = if (dep.sched > 0) dep.sched - t.times[dep.stopIdx] * 1000L else 0L
        for (k in fromI..toI) {
            val row = ui.hbox().apply { setPadding(0, dp(6), 0, dp(6)) }
            val isV = k == vIdx; val isMe = k == dep.stopIdx
            row.addView(ui.text(when { isV && v?.status == 1 -> "🚋"; isV -> "▼"; k < vIdx -> "·"; else -> "○" }, 16f, if (isV) Ui.ACCENT else Ui.DIM).apply { gravity = Gravity.CENTER; minWidth = dp(28) })
            row.addView(ui.text((st[t.stops[k]]?.name ?: t.stops[k]) + if (isMe) "  ← Twój przystanek" else "", if (isMe) 16f else 15f, if (isMe) Ui.ACCENT else if (k < vIdx) Ui.DIM else Ui.FG, isMe, 1), ui.weight())
            if (dayStart > 0) row.addView(ui.text(hm(dayStart + t.times[k] * 1000L + (if (k >= vIdx) delayS * 1000L else 0L)), 14f, Ui.DIM))
            c.addView(row)
        }
        root.addView(c, ui.lp(12))
        root.addView(ui.hint("Odświeża się co 15 s. ${if (Ztm.vehiclesAge() >= 0) "Pozycja sprzed ${Ztm.vehiclesAge() / 1000} s. " else ""}Dane: ${Ztm.SOURCE}.", Ui.DIM, 12f))
    }

    // ---------- dodawanie przystanku do moich ----------

    private fun buildAdd() {
        root.addView(ui.link("‹ Wróć") { go("dep") }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(ui.title("Dodaj przystanek"))
        root.addView(ui.hint("Moje przystanki pokazują odjazdy na ekranie i w widgecie Odjazdy."))
        if (!Ztm.hasStatic(this)) {
            root.addView(ui.hint("Żeby wyszukiwać przystanki, aplikacja musi raz pobrać rozkład ZTM (ok. 11 MB). Potem odświeża go sama co kilka dni."))
            root.addView(ui.button("Pobierz rozkład ZTM", true) { downloadStatic { build() } }, ui.lp(8))
            return
        }
        val results = ui.vbox()
        val et = EditText(this).apply {
            hint = "Nazwa przystanku, np. Rondo Kaponiera"
            setTextColor(Ui.FG); setHintTextColor(Ui.DIM); textSize = 17f; isSingleLine = true
            background = ui.rounded(Ui.CARD, 14, Ui.LINE)
            setPadding(dp(14), dp(13), dp(14), dp(13))
        }
        fun show(list: List<Pair<String, List<Ztm.Stop>>>) {
            results.removeAllViews()
            for ((name, platforms) in list) {
                val lines = platforms.flatMap { it.lines.split(", ") }.filter { it.isNotBlank() }.distinct().sortedWith(Ztm.lineOrder)
                results.addView(ui.row("🚏", name, "linie: ${lines.joinToString(", ")}", null, { pickPlatforms(name, platforms) }))
            }
        }
        et.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { show(Ztm.search(this@TransitActivity, s?.toString() ?: "")) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        root.addView(et, ui.lp(10))
        root.addView(ui.button("📍 Najbliższe przystanki (GPS)", false) {
            val f = fix
            if (f != null && System.currentTimeMillis() - f.time < 5 * 60_000L) show(Ztm.nearby(this, f.lat, f.lon))
            else locate(true) { fix?.let { show(Ztm.nearby(this, it.lat, it.lon)) } ?: Toaster.show(this, locError ?: "Brak pozycji") }
        }, ui.lp(8))
        root.addView(results, ui.lp(6))
    }

    private fun pickPlatforms(name: String, platforms: List<Ztm.Stop>) {
        if (platforms.isEmpty()) return
        val labels = platforms.map { s -> "${s.code}: kier. ${s.dirs.ifEmpty { "?" }}\nlinie ${s.lines}" }.toTypedArray()
        val checked = BooleanArray(platforms.size) { true }
        AlertDialog.Builder(this).setTitle("$name — które kierunki?")
            .setMultiChoiceItems(labels, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Dalej") { _, _ ->
                val chosen = platforms.filterIndexed { i, _ -> checked[i] }
                if (chosen.isEmpty()) return@setPositiveButton
                val lines = chosen.flatMap { it.lines.split(", ") }.filter { it.isNotBlank() }.distinct().sortedWith(Ztm.lineOrder)
                val lc = BooleanArray(lines.size) { true }
                AlertDialog.Builder(this).setTitle("Które linie pokazywać?")
                    .setMultiChoiceItems(lines.toTypedArray(), lc) { _, i, on -> lc[i] = on }
                    .setPositiveButton("Zapisz") { _, _ ->
                        val sel = lines.filterIndexed { i, _ -> lc[i] }
                        val g = Ztm.Group(name, chosen.map { it.id }, if (sel.size == lines.size) emptyList() else sel)
                        Ztm.saveGroups(this, Ztm.groups(this).filterNot { it.name == name } + g)
                        rebuildIndex { mode = "dep"; build() }
                    }.setNegativeButton("Anuluj", null).show()
            }.setNegativeButton("Anuluj", null).show()
    }

    private fun editGroup(i: Int) {
        val gs = Ztm.groups(this).toMutableList()
        val g = gs.getOrNull(i) ?: return
        AlertDialog.Builder(this).setTitle(g.name).setItems(arrayOf("Przesuń wyżej", "Zmień kierunki i linie", "Usuń")) { _, w ->
            when (w) {
                0 -> if (i > 0) { gs.removeAt(i); gs.add(i - 1, g); Ztm.saveGroups(this, gs); build() }
                1 -> pickPlatforms(g.name, Ztm.stops(this).values.filter { it.name == g.name }.sortedBy { it.code })
                2 -> { gs.removeAt(i); Ztm.saveGroups(this, gs); rebuildIndex { build() } }
            }
        }.show()
    }

    private fun progressDialog(): AlertDialog = AlertDialog.Builder(this).setTitle("Rozkład ZTM").setMessage("Chwila…").setCancelable(false).show()

    private fun downloadStatic(done: () -> Unit) {
        val dlg = progressDialog()
        Thread {
            val err = Ztm.downloadStatic(this) { m -> runOnUiThread { try { dlg.setMessage(m) } catch (_: Throwable) {} } }
            runOnUiThread {
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (err != null) AlertDialog.Builder(this).setTitle("Nie udało się").setMessage(err).setPositiveButton("OK", null).show()
                Updater.updateAll(this)
                loadNet()
                done()
            }
        }.start()
    }

    private fun rebuildIndex(done: () -> Unit) {
        val dlg = progressDialog()
        Thread {
            val err = Ztm.rebuild(this) { m -> runOnUiThread { try { dlg.setMessage(m) } catch (_: Throwable) {} } }
            Ztm.fetchRt(this, true)
            runOnUiThread {
                try { dlg.dismiss() } catch (_: Throwable) {}
                if (err != null) AlertDialog.Builder(this).setTitle("Nie udało się").setMessage(err).setPositiveButton("OK", null).show()
                Updater.updateAll(this)
                loadNet()
                done()
            }
        }.start()
    }
}
