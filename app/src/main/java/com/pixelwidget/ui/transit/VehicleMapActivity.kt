package com.pixelwidget.ui.transit

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.core.GeoFix
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.transit.GtfsRt
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.TransitNet
import com.pixelwidget.nav.Screen
import com.pixelwidget.ui.kit.Ui
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay

/**
 * Mapa ZTM na żywo: wszystkie tramwaje i autobusy (albo wybrane linie) z numerem linii i kierunkiem jazdy.
 * Pozycje pobierane co kilka sekund; pomiędzy odczytami pojazd płynnie przesuwa się do nowego miejsca.
 */
class VehicleMapActivity : Activity() {

    companion object {
        /** śledź ten kurs (trip_id z GTFS) */
        const val EXTRA_TRIP = "trip"
        /** pokaż tylko te linie (oddzielone przecinkami) */
        const val EXTRA_LINES = "lines"
        /** przystanki do zaznaczenia (stop_id oddzielone przecinkami) */
        const val EXTRA_STOPS = "stops"
        private const val PREFS = "pixelwidget_map"
        private const val FETCH_MS = 5_000L
        private const val ANIM_MS = 4_000L
        private const val FRAME_MS = 50L

        /** Mój przystanek na trasie śledzonego kursu: pozycja w kursie, odjazd wg rozkładu (ms), nazwa. */
        const val EXTRA_MY_POS = "myPos"
        const val EXTRA_MY_SCHED = "mySched"
        const val EXTRA_MY_NAME = "myName"
        /** Kurs z połączenia: etykieta nad pojazdem (opóźnienie, za ile będzie na moim przystanku). */
        fun forLeg(ctx: Context, trip: String, stopId: String, pos: Int, schedMs: Long, stopName: String): Intent =
            intent(ctx, trip = trip, stops = listOf(stopId)).putExtra(EXTRA_MY_POS, pos).putExtra(EXTRA_MY_SCHED, schedMs).putExtra(EXTRA_MY_NAME, stopName)

        fun intent(ctx: Context, trip: String? = null, lines: Collection<String> = emptyList(), stops: Collection<String> = emptyList()): Intent =
            Screen.VEHICLE_MAP.intent(ctx).apply {
                if (trip != null) putExtra(EXTRA_TRIP, trip)
                if (lines.isNotEmpty()) putExtra(EXTRA_LINES, lines.joinToString(","))
                if (stops.isNotEmpty()) putExtra(EXTRA_STOPS, stops.joinToString(","))
            }
    }

    private lateinit var ui: Ui
    private lateinit var map: MapView
    private lateinit var status: TextView
    private lateinit var info: LinearLayout
    private val h = Handler(Looper.getMainLooper())
    private var visible = false
    private var fetching = false

    /** filtr: all | tram | bus | lines */
    private var filter = "all"
    private var lines: Set<String> = emptySet()
    private var followTrip: String? = null
    private var selected: String? = null
    private var dark = false

    /** Stan jednego pojazdu na mapie (klucz: trip_id). */
    private class Veh(var marker: Marker, var fromLat: Double, var fromLon: Double, var toLat: Double, var toLon: Double, var start: Long, var iconKey: String) {
        var lat = toLat
        var lon = toLon
        var v: GtfsRt.Vehicle? = null
    }

    private val vehs = HashMap<String, Veh>()
    private val icons = HashMap<String, BitmapDrawable>()
    private var route: Polyline? = null
    private var routeTrip: String? = null
    private val stopMarkers = ArrayList<Marker>()
    private var me: Marker? = null

    // dane rozkładu do opisu pojazdów (wczytywane w tle)
    @Volatile private var net: TransitNet? = null
    private var myPos = -1
    private var mySched = 0L
    private var myName = ""
    private var tag: Marker? = null
    private var tagText = ""
    @Volatile private var tripIdx: HashMap<String, Int>? = null

    private fun dp(v: Int) = ui.dp(v)
    private fun p() = getSharedPreferences(PREFS, MODE_PRIVATE)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG
        // osmdroid: kafelki mapy w pamięci podręcznej aplikacji, przedstawiamy się nazwą pakietu (wymóg serwerów OSM)
        val cfg = Configuration.getInstance()
        cfg.userAgentValue = packageName
        cfg.osmdroidBasePath = File(cacheDir, "osmdroid")
        cfg.osmdroidTileCache = File(cacheDir, "osmdroid/tiles")

        followTrip = intent.getStringExtra(EXTRA_TRIP)
        selected = followTrip
        myPos = intent.getIntExtra(EXTRA_MY_POS, -1)
        mySched = intent.getLongExtra(EXTRA_MY_SCHED, 0L)
        myName = intent.getStringExtra(EXTRA_MY_NAME) ?: ""
        val extraLines = intent.getStringExtra(EXTRA_LINES)?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
        if (extraLines.isNotEmpty()) { filter = "lines"; lines = extraLines }
        else if (followTrip == null) {
            filter = p().getString("filter", "all") ?: "all"
            lines = p().getStringSet("lines", emptySet())?.toSet() ?: emptySet()
        }
        dark = p().getBoolean("dark", false)

        val root = FrameLayout(this)
        map = MapView(this)
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        map.isTilesScaledToDpi = true
        map.minZoomLevel = 10.0
        map.maxZoomLevel = 19.0
        applyDark()
        val start = GeoFix.quick(this, 30 * 60_000L, 500f)
        map.controller.setZoom(if (start != null) 15.0 else 13.0)
        map.controller.setCenter(if (start != null) GeoPoint(start.lat, start.lon) else GeoPoint(52.4064, 16.9252))
        root.addView(map, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // pasek u góry
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ui.rounded(Color.argb(230, 23, 18, 31), 16)
        }
        val row = ui.hbox()
        row.addView(ui.text("🗺 Na żywo", 18f, Ui.FG, true), ui.weight())
        row.addView(chip("Linie ▾") { pickFilter() })
        row.addView(chip("◎ Ja") { centerOnMe() })
        row.addView(chip(if (dark) "☀" else "☾") { dark = !dark; p().edit().putBoolean("dark", dark).apply(); applyDark(); (it as TextView).text = if (dark) "☀" else "☾" })
        top.addView(row)
        status = ui.text("Pobieram pozycje pojazdów…", 12f, Ui.DIM, lines = 1)
        top.addView(status)
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(10), dp(10), dp(10), 0); gravity = Gravity.TOP
        })

        // karta wybranego pojazdu u dołu
        info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = ui.rounded(Color.argb(240, 23, 18, 31), 16)
            visibility = android.view.View.GONE
        }
        root.addView(info, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(10), 0, dp(10), dp(14)); gravity = Gravity.BOTTOM
        })
        setContentView(root)

        markStops(intent.getStringExtra(EXTRA_STOPS)?.split(',')?.filter { it.isNotEmpty() } ?: emptyList())
        start?.let { showMe(it) }
        // rozkład (linie, kierunki, trasy) w tle — mapa działa od razu, opisy dochodzą po chwili
        Thread {
            val n = Timetable.network(applicationContext)
            if (n != null) {
                val m = HashMap<String, Int>(n.tripId.size * 2)
                n.tripId.forEachIndexed { i, id -> m[id] = i }
                net = n; tripIdx = m
            }
            runOnUiThread { if (!isFinishing) { icons.clear(); for (v in vehs.values) v.iconKey = ""; refreshMarkers(); updateInfo() } }
        }.start()
        // od razu to, co już mamy w pamięci
        if (LiveData.vehicles().isNotEmpty()) refreshMarkers()
    }

    private fun chip(label: String, onClick: (android.view.View) -> Unit) = TextView(this).apply {
        text = label; textSize = 14f; setTextColor(Ui.FG); typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(12), dp(8), dp(12), dp(8)); minHeight = dp(40); gravity = Gravity.CENTER
        background = ui.touchBg(Ui.CARD, 12)
        setOnClickListener { onClick(it) }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) }
    }

    private fun applyDark() {
        map.overlayManager.tilesOverlay.setColorFilter(if (dark) TilesOverlay.INVERT_COLORS else null)
        map.invalidate()
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
        visible = true
        fetchLoop()
        h.post(frame)
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
        visible = false
        h.removeCallbacksAndMessages(null)
    }

    // ---------- pobieranie ----------

    private val fetchTick = Runnable { fetchLoop() }

    private fun fetchLoop() {
        if (!visible) return
        if (!fetching) {
            fetching = true
            Thread {
                // opóźnienia rzadziej, pozycje co kilka sekund
                val err = if (LiveData.age() !in 0..20_000L) LiveData.refresh(applicationContext, 20_000L) else LiveData.fetchVehicles()
                runOnUiThread {
                    fetching = false
                    if (!visible) return@runOnUiThread
                    if (err != null && LiveData.vehicles().isEmpty()) status.text = "Brak połączenia z ZTM: $err"
                    else refreshMarkers()
                }
            }.start()
        }
        h.removeCallbacks(fetchTick)
        h.postDelayed(fetchTick, FETCH_MS)
    }

    // ---------- opis pojazdu ----------

    private class Desc(val line: String, val head: String, val color: Int, val tram: Boolean, val pat: Int)

    private fun desc(v: GtfsRt.Vehicle): Desc {
        val n = net
        val ti = tripIdx?.get(v.tripId)
        if (n != null && ti != null) {
            val pat = LiveData.patOfTrip(n, ti)
            return Desc(Planner.lineOf(n, pat), n.patHead[pat], Planner.colorOf(n, pat), Planner.isTram(n, pat), pat)
        }
        // bez rozkładu: numer linii z danych na żywo; w Poznaniu tramwaje mają numery do 99
        val line = v.routeId.ifEmpty { v.label }
        val tram = line.toIntOrNull()?.let { it < 100 } ?: false
        val color = when {
            tram -> 0xFFE0383E.toInt()
            line.startsWith("2") && line.length == 3 -> 0xFF2B2B4A.toInt()
            else -> 0xFF1F5FAF.toInt()
        }
        return Desc(line, "", color, tram, -1)
    }

    private fun shown(d: Desc, tripId: String): Boolean = tripId == followTrip || when (filter) {
        "tram" -> d.tram
        "bus" -> !d.tram
        "lines" -> lines.isEmpty() || d.line in lines
        else -> true
    }

    // ---------- znaczniki ----------

    private fun icon(d: Desc, bearing: Float, sel: Boolean): Pair<String, BitmapDrawable> {
        val dir = if (bearing.isNaN() || bearing < 0f) -1 else ((bearing / 22.5f).roundToInt() % 16)
        val key = "${d.line}|${d.color}|$dir|$sel|${d.tram}"
        icons[key]?.let { return key to it }
        val den = resources.displayMetrics.density
        val sz = ((if (sel) 46 else 38) * den).toInt()
        val b = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val cx = sz / 2f
        val r = sz * 0.34f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        // strzałka kierunku jazdy
        if (dir >= 0) {
            c.save()
            c.rotate(dir * 22.5f, cx, cx)
            val path = Path().apply {
                moveTo(cx, cx - r - sz * 0.15f)
                lineTo(cx - r * 0.55f, cx - r * 0.62f)
                lineTo(cx + r * 0.55f, cx - r * 0.62f)
                close()
            }
            p.color = d.color; p.style = Paint.Style.FILL
            c.drawPath(path, p)
            p.color = Color.WHITE; p.style = Paint.Style.STROKE; p.strokeWidth = den * 1.2f
            c.drawPath(path, p)
            c.restore()
        }
        // kółko (tramwaj: zaokrąglony kwadrat) z numerem
        p.style = Paint.Style.FILL; p.color = d.color
        if (d.tram) c.drawRoundRect(cx - r, cx - r, cx + r, cx + r, r * 0.35f, r * 0.35f, p) else c.drawCircle(cx, cx, r, p)
        p.style = Paint.Style.STROKE; p.color = if (sel) 0xFFFFD84D.toInt() else Color.WHITE; p.strokeWidth = den * (if (sel) 3f else 1.6f)
        if (d.tram) c.drawRoundRect(cx - r, cx - r, cx + r, cx + r, r * 0.35f, r * 0.35f, p) else c.drawCircle(cx, cx, r, p)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ui.onColor(d.color); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
            textSize = r * (if (d.line.length >= 3) 0.82f else 1.0f)
        }
        val fm = tp.fontMetrics
        c.drawText(d.line, cx, cx - (fm.ascent + fm.descent) / 2f, tp)
        val dr = BitmapDrawable(resources, b)
        icons[key] = dr
        return key to dr
    }

    /** Nowe pozycje: znaczniki ruszają płynnie z miejsca, w którym są, do nowego. */
    private fun refreshMarkers() {
        val now = System.currentTimeMillis()
        val all = LiveData.vehicles()
        val seen = HashSet<String>()
        var count = 0
        for (v in all) {
            val d = desc(v)
            if (!shown(d, v.tripId)) continue
            seen += v.tripId
            count++
            val sel = v.tripId == selected
            val (key, dr) = icon(d, v.bearing, sel)
            val old = vehs[v.tripId]
            if (old == null) {
                val m = Marker(map).apply {
                    position = GeoPoint(v.lat, v.lon)
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = dr
                    setInfoWindow(null)
                    setOnMarkerClickListener { _, _ -> select(v.tripId); true }
                }
                map.overlays.add(m)
                vehs[v.tripId] = Veh(m, v.lat, v.lon, v.lat, v.lon, now, key).also { it.v = v }
            } else {
                // jedzie dalej od miejsca, w którym jest teraz na ekranie
                if (abs(old.toLat - v.lat) > 1e-7 || abs(old.toLon - v.lon) > 1e-7) {
                    old.fromLat = old.lat; old.fromLon = old.lon
                    old.toLat = v.lat; old.toLon = v.lon
                    old.start = now
                }
                old.v = v
                if (old.iconKey != key) { old.marker.icon = dr; old.iconKey = key }
            }
        }
        // znikające pojazdy (zjazd do zajezdni, zmiana filtra)
        val gone = vehs.keys.filter { it !in seen }
        for (k in gone) { map.overlays.remove(vehs[k]!!.marker); vehs.remove(k) }
        // wybrany na wierzchu
        selected?.let { s -> vehs[s]?.marker?.let { map.overlays.remove(it); map.overlays.add(it) } }
        val age = LiveData.vehiclesAge()
        status.text = when {
            all.isEmpty() -> "Brak danych o pojazdach z ZTM"
            else -> "$count " + (if (filter == "all") "pojazdów" else "pojazdów (filtr: ${filterLabel()})") +
                (if (age in 0..120_000L) " · dane sprzed ${age / 1000} s" else "") + " · odświeżanie co ${FETCH_MS / 1000} s"
        }
        if (followTrip != null) vehs[followTrip!!]?.let { if (routeTrip != followTrip) showRoute(followTrip!!) }
        updateTag()
        updateInfo()
        map.invalidate()
    }

    /** Klatka animacji: przesuwa znaczniki między starą a nową pozycją. */
    private val frame = object : Runnable {
        override fun run() {
            if (!visible) return
            val now = System.currentTimeMillis()
            var moved = false
            for (s in vehs.values) {
                val t = ((now - s.start).toFloat() / ANIM_MS).coerceIn(0f, 1f)
                // łagodne ruszanie i hamowanie
                val e = t * t * (3f - 2f * t)
                val la = s.fromLat + (s.toLat - s.fromLat) * e
                val lo = s.fromLon + (s.toLon - s.fromLon) * e
                if (la != s.lat || lo != s.lon) {
                    s.lat = la; s.lon = lo
                    s.marker.position = GeoPoint(la, lo)
                    moved = true
                }
            }
            val f = followTrip?.let { vehs[it] }
            if (f != null && moved) map.controller.setCenter(GeoPoint(f.lat, f.lon))
            val tv = tagTrip()?.let { vehs[it] }
            if (tv != null && moved) tag?.position = GeoPoint(tv.lat, tv.lon)
            if (moved) map.invalidate()
            h.postDelayed(this, FRAME_MS)
        }
    }

    // ---------- etykieta nad pojazdem z połączenia ----------

    private fun tagTrip(): String? = if (myPos >= 0) intent.getStringExtra(EXTRA_TRIP) else null

    /** Tekst etykiety: „+2 min · na Rondzie Kaponiera za 4 min” (albo „minął Twój przystanek”). */
    private fun tagLabel(): String? {
        val trip = tagTrip() ?: return null
        val parts = ArrayList<String>()
        val dl = LiveData.tripDelay(trip)
        if (dl != null) { val m = (dl / 60f).roundToInt(); parts += when { abs(dl) < 45 -> "o czasie"; m > 0 -> "+$m min"; else -> "$m min" } }
        val n = net; val ti = tripIdx?.get(trip)
        if (n != null && ti != null && myPos >= 0 && mySched > 0L) {
            val passed = Planner.approach(n, ti, myPos) == null && LiveData.vehicleOf(n, ti) != null
            val eta = LiveData.prediction(n, ti, myPos, mySched).first
            val min = ((eta - System.currentTimeMillis()) / 60_000.0).roundToInt()
            val where = myName.ifEmpty { "Twoim przystanku" }
            parts += when {
                passed -> "minął $where"
                min <= 0 -> "na $where teraz"
                else -> "na $where za $min min"
            }
        }
        return parts.joinToString(" · ").ifEmpty { null }
    }

    private fun tagBitmap(text: String): BitmapDrawable {
        val den = resources.displayMetrics.density
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 13f * den; typeface = Typeface.DEFAULT_BOLD }
        val pad = 9 * den
        val tw = tp.measureText(text)
        val w = (tw + pad * 2).toInt()
        val bodyH = (tp.textSize + pad * 1.3f).toInt()
        val arrow = (7 * den).toInt()
        val gap = (18 * den).toInt()   // grot etykiety 18 dp nad środkiem pojazdu: środek bitmapy = środek pojazdu
        val b = Bitmap.createBitmap(w, (bodyH + arrow + gap) * 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 23, 18, 31) }
        c.drawRoundRect(0f, 0f, w.toFloat(), bodyH.toFloat(), bodyH / 2f, bodyH / 2f, p)
        val path = Path().apply { moveTo(w / 2f - arrow, bodyH.toFloat()); lineTo(w / 2f + arrow, bodyH.toFloat()); lineTo(w / 2f, (bodyH + arrow).toFloat()); close() }
        c.drawPath(path, p)
        p.style = Paint.Style.STROKE; p.color = 0xFFFFD84D.toInt(); p.strokeWidth = den * 1.5f
        c.drawRoundRect(den, den, w - den, bodyH - den, bodyH / 2f, bodyH / 2f, p)
        val fm = tp.fontMetrics
        c.drawText(text, pad, bodyH / 2f - (fm.ascent + fm.descent) / 2f, tp)
        return BitmapDrawable(resources, b)
    }

    private fun updateTag() {
        val trip = tagTrip() ?: return
        val v = vehs[trip]
        val txt = tagLabel()
        if (v == null || txt == null) { tag?.let { map.overlays.remove(it) }; tag = null; return }
        val m = tag ?: Marker(map).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)   // dolna połowa bitmapy jest pusta: etykieta stoi nad pojazdem
            setInfoWindow(null)
            setOnMarkerClickListener { _, _ -> select(trip); true }
        }.also { tag = it }
        if (txt != tagText) { m.icon = tagBitmap(txt); tagText = txt }
        m.position = GeoPoint(v.lat, v.lon)
        map.overlays.remove(m); map.overlays.add(m)
    }

    // ---------- wybrany pojazd ----------

    private fun select(trip: String?) {
        selected = trip
        if (followTrip != null && followTrip != trip) followTrip = null
        if (trip != null) showRoute(trip) else clearRoute()
        for (v in vehs.values) v.iconKey = ""
        refreshMarkers()
    }

    private fun updateInfo() {
        val s = selected?.let { vehs[it] }
        val v = s?.v
        info.removeAllViews()
        if (v == null) { info.visibility = android.view.View.GONE; return }
        info.visibility = android.view.View.VISIBLE
        val d = desc(v)
        val head = ui.hbox()
        head.addView(ui.lineBadge(d.line, d.color, d.tram))
        head.addView(ui.text(if (d.head.isNotEmpty()) "→ ${d.head}" else "linia ${d.line}", 17f, Ui.FG, true, 2).apply { setPadding(dp(10), 0, 0, 0) }, ui.weight())
        head.addView(ui.link("✕", Ui.DIM) { select(null) })
        info.addView(head)
        val parts = ArrayList<String>()
        LiveData.tripDelay(v.tripId)?.let { dl ->
            val m = (dl / 60f).roundToInt()
            parts += when { abs(dl) < 45 -> "o czasie"; m > 0 -> "opóźnienie +$m min"; else -> "przed czasem ${-m} min" }
        }
        if (v.speed > 0.5f) parts += "${(v.speed * 3.6f).roundToInt()} km/h"
        val n = net
        val stopName = n?.stopIndex(v.stopId)?.takeIf { it >= 0 }?.let { n.stopName[it] } ?: Timetable.stops(this)[v.stopId]?.name
        if (stopName != null) parts += (if (v.status == 1) "stoi: " else "następny: ") + stopName
        if (v.label.isNotEmpty()) parts += "wóz ${v.label}"
        info.addView(ui.text(parts.joinToString(" · "), 13f, Ui.DIM, lines = 2).apply { setPadding(0, dp(6), 0, dp(8)) })
        val btns = ui.hbox()
        val following = followTrip == v.tripId
        btns.addView(ui.button(if (following) "Przestań śledzić" else "📍 Śledź", !following) {
            followTrip = if (following) null else v.tripId
            if (followTrip != null) { map.controller.setZoom(max(map.zoomLevelDouble, 15.5)); map.controller.animateTo(GeoPoint(s.lat, s.lon)) }
            updateInfo()
        }, ui.weight())
        btns.addView(ui.button("Tylko linia ${d.line}") {
            filter = "lines"; lines = setOf(d.line); saveFilter(); refreshMarkers()
        }, ui.weight(1f, 8))
        info.addView(btns)
    }

    private fun clearRoute() {
        route?.let { map.overlays.remove(it) }
        route = null; routeTrip = null
    }

    /** Trasa kursu (przystanki po kolei) jako linia na mapie. */
    private fun showRoute(trip: String) {
        clearRoute()
        val n = net ?: return
        val ti = tripIdx?.get(trip) ?: return
        val pat = LiveData.patOfTrip(n, ti)
        val pts = (0 until n.patLen(pat)).map { i -> n.patStop(pat, i).let { s -> GeoPoint(n.lat[s], n.lon[s]) } }
        if (pts.size < 2) return
        val pl = Polyline(map).apply {
            setPoints(pts)
            outlinePaint.color = (Planner.colorOf(n, pat) and 0x00FFFFFF) or 0xCC000000.toInt()
            outlinePaint.strokeWidth = resources.displayMetrics.density * 5f
            outlinePaint.strokeCap = Paint.Cap.ROUND
            infoWindow = null
        }
        map.overlays.add(0, pl)
        route = pl; routeTrip = trip
    }

    private fun markStops(ids: List<String>) {
        for (m in stopMarkers) map.overlays.remove(m)
        stopMarkers.clear()
        if (ids.isEmpty()) return
        val st = Timetable.stops(this)
        val pts = ids.mapNotNull { st[it] }
        for (s in pts) {
            stopMarkers += Marker(map).apply {
                position = GeoPoint(s.lat, s.lon)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                title = s.name + (if (s.code.isNotEmpty()) " (${s.code})" else "")
                icon = stopIcon()
            }.also { map.overlays.add(it) }
        }
        if (pts.isNotEmpty()) {
            map.controller.setZoom(15.5)
            map.controller.setCenter(GeoPoint(pts.map { it.lat }.average(), pts.map { it.lon }.average()))
        }
    }

    private fun stopIcon(): BitmapDrawable {
        val den = resources.displayMetrics.density
        val w = (22 * den).toInt(); val hh = (30 * den).toInt()
        val b = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.ACCENT }
        c.drawRoundRect(0f, 0f, w.toFloat(), w.toFloat(), 6 * den, 6 * den, p)
        c.drawRect(w / 2f - den * 1.5f, w.toFloat(), w / 2f + den * 1.5f, hh.toFloat(), p)
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = w * 0.62f; typeface = Typeface.DEFAULT_BOLD }
        c.drawText("P", w / 2f, w * 0.72f, tp)
        return BitmapDrawable(resources, b)
    }

    // ---------- moja pozycja ----------

    private fun showMe(f: GeoFix.Fix) {
        me?.let { map.overlays.remove(it) }
        val den = resources.displayMetrics.density
        val sz = (20 * den).toInt()
        val b = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFF2F8CFF.toInt(); c.drawCircle(sz / 2f, sz / 2f, sz * 0.42f, p)
        p.style = Paint.Style.STROKE; p.color = Color.WHITE; p.strokeWidth = den * 2.5f; c.drawCircle(sz / 2f, sz / 2f, sz * 0.42f, p)
        me = Marker(map).apply {
            position = GeoPoint(f.lat, f.lon); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            icon = BitmapDrawable(resources, b); setInfoWindow(null)
        }.also { map.overlays.add(it) }
    }

    private fun centerOnMe() {
        if (!GeoFix.allowed(this)) {
            requestPermissions(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION), 7)
            return
        }
        GeoFix.quick(this, 5 * 60_000L, 300f)?.let { showMe(it); map.controller.animateTo(GeoPoint(it.lat, it.lon)); map.controller.setZoom(max(map.zoomLevelDouble, 15.5)) }
        status.text = "Ustalam pozycję…"
        Thread {
            val f = GeoFix.fresh(this)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (f != null) { showMe(f); map.controller.animateTo(GeoPoint(f.lat, f.lon)); map.invalidate() }
                else status.text = "Nie udało się ustalić pozycji"
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7 && GeoFix.allowed(this)) centerOnMe()
    }

    // ---------- filtr linii ----------

    private fun filterLabel(): String = when (filter) {
        "tram" -> "tramwaje"
        "bus" -> "autobusy"
        "lines" -> if (lines.isEmpty()) "wszystkie" else lines.sortedWith(compareBy({ it.toIntOrNull() ?: 9999 }, { it })).joinToString(", ")
        else -> "wszystkie"
    }

    private fun saveFilter() {
        p().edit().putString("filter", filter).putStringSet("lines", lines).apply()
    }

    private fun myLines(): Set<String> {
        val g = MyStops.all(this)
        val explicit = g.flatMap { it.lines }.toSet()
        if (explicit.isNotEmpty()) return explicit
        val st = Timetable.stops(this)
        return g.flatMap { gr -> gr.stopIds.flatMap { id -> st[id]?.lines?.split(',', ' ')?.map { it.trim() } ?: emptyList() } }.filter { it.isNotEmpty() }.toSet()
    }

    private fun pickFilter() {
        val opts = arrayOf("Wszystkie pojazdy", "Tylko tramwaje", "Tylko autobusy", "Linie z moich przystanków", "Wybierz linie…")
        AlertDialog.Builder(this).setTitle("Co pokazywać").setItems(opts) { _, i ->
            when (i) {
                0 -> { filter = "all"; lines = emptySet() }
                1 -> { filter = "tram"; lines = emptySet() }
                2 -> { filter = "bus"; lines = emptySet() }
                3 -> { filter = "lines"; lines = myLines() }
                4 -> { pickLines(); return@setItems }
            }
            followTrip = null
            saveFilter(); refreshMarkers()
        }.show()
    }

    private fun pickLines() {
        val n = net
        val all = (if (n != null) n.routeShort.toSet() else LiveData.vehicles().map { desc(it).line }.toSet())
            .filter { it.isNotEmpty() }
            .sortedWith(compareBy({ it.toIntOrNull() ?: 9999 }, { it }))
        val checked = BooleanArray(all.size) { all[it] in lines }
        AlertDialog.Builder(this).setTitle("Linie na mapie")
            .setMultiChoiceItems(all.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Pokaż") { _, _ ->
                lines = all.filterIndexed { i, _ -> checked[i] }.toSet()
                filter = if (lines.isEmpty()) "all" else "lines"
                followTrip = null
                saveFilter(); refreshMarkers()
            }
            .setNegativeButton("Anuluj", null).show()
    }
}
