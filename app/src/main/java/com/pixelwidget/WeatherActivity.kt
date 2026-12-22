package com.pixelwidget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Szczegółowa pogoda (otwierana dotknięciem pogody na widgecie) — układ „najważniejsze na wierzchu”:
 *  1. karta główna: duża temperatura, opis, odczuwalna, max/min, trzy szybkie wskaźniki (opady, wiatr, wilgotność),
 *  2. alerty jako kolorowe „chipy” (deszcz za chwilę, burza, wiatr, mróz, upał, UV, smog),
 *  3. zakładki: „Przegląd” (opady 2 h, 24 godziny w kartach, 10 dni z paskami zakresu, kafelki szczegółów, wykres 48 h),
 *     „Dni” (16 dni, rozwijane szczegóły), „Miesiąc” (kalendarz z trendem),
 *  4. źródła danych.
 */
class WeatherActivity : Activity() {
    private lateinit var cfg: Config
    private var detail: WxDetail? = null
    private var tab = 0
    private lateinit var root: LinearLayout
    private val pl = Locale("pl", "PL")

    private val BG = Color.parseColor("#0D111C")
    private val CARD = Color.parseColor("#171D2B")
    private val CARD2 = Color.parseColor("#1F2738")
    private val LINE = Color.parseColor("#2A3346")
    private val TXT = Color.parseColor("#F2F5FC")
    private val MUTED = Color.parseColor("#95A0B8")
    private val RAIN = Color.parseColor("#4FA9FF")
    private var ACC = Color.parseColor("#7FB8FF")

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun dpi(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun t(v: Double) = "${(if (cfg.fahrenheit) v * 9 / 5 + 32 else v).roundToInt()}°"
    private fun hm(ms: Long) = SimpleDateFormat(if (cfg.use24h) "H:mm" else "h:mm a", pl).format(Date(ms))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config.load(this)
        ACC = cfg.accentColor.let { if (lum(it) < 0.4f) Color.parseColor("#7FB8FF") else it }
        tab = (intent?.getIntExtra(EXTRA_TAB, 0) ?: 0).coerceIn(0, 2)
        try { window.statusBarColor = BG; window.navigationBarColor = BG } catch (_: Throwable) {}
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16), dpi(12), dpi(16), dpi(28)) }
        val sv = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; addView(root) }
        // przeciągnięcie w dół = świeża prognoza
        swipe = androidx.swiperefreshlayout.widget.SwipeRefreshLayout(this).apply {
            setColorSchemeColors(ACC); setProgressBackgroundColorSchemeColor(CARD)
            addView(sv)
            setOnRefreshListener { refresh() }
        }
        setContentView(swipe)
        detail = WeatherDetailRepo.load(this)
        build()
        // przy każdym otwarciu: czy jesteśmy jeszcze w tym samym miejscu? (w trasie widget mógł zostać przy starym mieście)
        if (cfg.autoLocation && Locator.allowed(this)) refresh(location = true, quiet = WeatherDetailRepo.fresh(this))
        else if (!WeatherDetailRepo.fresh(this)) refresh(location = false)
    }

    /**
     * Odświeża prognozę; [location] = najpierw ustala bieżącą pozycję (gdy lokalizacja jest automatyczna).
     * [quiet] = dane są świeże — pobieramy prognozę tylko wtedy, gdy zmieniło się miejsce.
     */
    private fun refresh(location: Boolean = true, quiet: Boolean = false) {
        val app = applicationContext
        val auto = cfg.autoLocation && Locator.allowed(this)
        status(if (location && auto) "Sprawdzam, gdzie jesteś…" else "Pobieranie prognozy…")
        Thread {
            var moved = false
            if (location && auto) {
                val c = Config.load(app)
                moved = try { Locator.update(app, c, true) } catch (_: Throwable) { false }
                if (moved) runOnUiThread { if (!isFinishing) { cfg = Config.load(this); status("Nowe miejsce: ${cfg.city} — pobieram prognozę…") } }
            }
            if (quiet && !moved) {
                runOnUiThread { if (!isFinishing) { swipe?.isRefreshing = false; statusView?.visibility = View.GONE } }
                return@Thread
            }
            val err = try { WeatherDetailRepo.fetch(app) } catch (e: Throwable) { e.message }
            // widgety: ta sama (nowa) lokalizacja
            if (moved) { try { WeatherRepo.fetch(app, Config.load(app)) } catch (_: Throwable) {}; Updater.updateAll(app) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                cfg = Config.load(this)
                WeatherDetailRepo.load(this)?.let { detail = it }
                swipe?.isRefreshing = false
                build()
                if (err != null) status(if (detail == null) "Brak połączenia: $err" else "Pokazuję zapisaną prognozę (brak połączenia)")
            }
        }.start()
    }

    // ---------- lokalizacja ----------

    /** Wybór miejsca: moja lokalizacja (automatycznie, także w trasie) albo wpisana miejscowość. */
    private fun locationDialog() {
        val auto = cfg.autoLocation && Locator.allowed(this)
        val opts = ArrayList<Pair<String, () -> Unit>>()
        fun opt(l: String, f: () -> Unit) { opts.add(Pair(l, f)) }
        opt(if (auto) "📍 Sprawdź teraz, gdzie jestem" else "📍 Używaj mojej lokalizacji (automatycznie)") { useMyLocation() }
        if (auto && !Locator.backgroundAllowed(this)) opt("🚗 Aktualizuj też w tle (w trasie)") { askBackground() }
        opt("🔍 Wpisz miejscowość…") { cityDialog() }
        android.app.AlertDialog.Builder(this)
            .setTitle(if (cfg.autoLocation) "Lokalizacja: automatyczna" else "Lokalizacja ustawiona ręcznie")
            .setItems(opts.map { it.first }.toTypedArray()) { _, w -> opts[w].second() }
            .show()
    }

    private fun useMyLocation() {
        if (!Locator.allowed(this)) {
            requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION), REQ_LOC)
            return
        }
        val c = Config.load(this)
        c.autoLocation = true
        c.saveGlobal(this)
        cfg = c
        refresh(location = true)
    }

    private fun askBackground() {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        android.app.AlertDialog.Builder(this)
            .setTitle("Pogoda tam, gdzie jesteś")
            .setMessage("Żeby widgety same zmieniały miejsce w trasie, Android musi pozwolić na lokalizację w tle. Na następnym ekranie wybierz „Zezwalaj zawsze”. Aplikacja tylko słucha pozycji, o które i tak prosi telefon — bez dodatkowego zużycia baterii.")
            .setPositiveButton("Dalej") { _, _ -> requestPermissions(arrayOf(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION), REQ_BG) }
            .setNegativeButton("Nie teraz", null).show()
    }

    private fun cityDialog() = pickCity("Miejscowość") { p ->
        val c = Config.load(this)
        c.city = p.name; c.lat = p.lat; c.lon = p.lon; c.autoLocation = false
        c.saveGlobal(this)
        cfg = c
        val app = applicationContext
        Thread { try { WeatherRepo.fetch(app, Config.load(app)) } catch (_: Throwable) {}; Updater.updateAll(app) }.start()
        refresh(location = false)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.any { it == android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (requestCode == REQ_LOC && ok) { useMyLocation(); if (!Locator.backgroundAllowed(this)) askBackground() }
        if (requestCode == REQ_BG && ok) { Locator.startPassive(this); status("Lokalizacja w tle włączona — widgety same zmienią miejsce w trasie") }
    }

    private var statusView: TextView? = null
    private var swipe: androidx.swiperefreshlayout.widget.SwipeRefreshLayout? = null
    private fun status(s: String) { statusView?.text = s; statusView?.visibility = View.VISIBLE }

    private fun lum(c: Int) = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f

    private fun tv(s: String, size: Float, color: Int = TXT, bold: Boolean = false, light: Boolean = false) = TextView(this).apply {
        text = s; textSize = if (size < 40f) size * WxUi.scale(this@WeatherActivity) else size; setTextColor(color)
        typeface = Typeface.create(if (light) "sans-serif-light" else if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
    }

    /** Ikona Material (z czcionki w assets) jako TextView. */
    private fun glyph(name: String, size: Float, color: Int) = TextView(this).apply {
        text = Icons.glyph(this@WeatherActivity, name) ?: ""
        typeface = Icons.typeface(this@WeatherActivity)
        textSize = size; setTextColor(color); includeFontPadding = false
        gravity = Gravity.CENTER
    }

    private fun rounded(color: Int, r: Float) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r) }

    private fun card(pad: Int = 16): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpi(pad), dpi(14), dpi(pad), dpi(14))
        background = rounded(CARD, 22f)
    }

    private fun lp(top: Int = 12) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(top) }

    /** Nagłówek karty: ikona + tytuł (+ opcjonalny link po prawej). */
    private fun header(icon: String, title: String, action: String? = null, onAction: (() -> Unit)? = null): View {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, dpi(10)) }
        r.addView(glyph(icon, 15f, MUTED), LinearLayout.LayoutParams(dpi(20), dpi(20)))
        r.addView(tv(title.uppercase(pl), 12f, MUTED, bold = true).apply { letterSpacing = 0.07f; setPadding(dpi(6), 0, 0, 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (action != null) r.addView(tv(action, 13f, ACC, bold = true).apply { setOnClickListener { onAction?.invoke() } })
        return r
    }

    private fun label(s: String) = tv(s.uppercase(pl), 12f, MUTED, bold = true).apply { letterSpacing = 0.07f; setPadding(0, 0, 0, dpi(8)) }

    private fun divider() = View(this).apply { setBackgroundColor(LINE) }

    // ================= budowa ekranu =================

    private fun build() {
        root.removeAllViews()
        val d = detail
        val now = System.currentTimeMillis()
        // pasek: miejsce + czas aktualizacji + odśwież
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(2), 0, 0, dpi(10)) }
        bar.addView(glyph("place", 20f, ACC), LinearLayout.LayoutParams(dpi(24), dpi(24)))
        val tcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(6), 0, 0, 0) }
        tcol.addView(tv((d?.city?.ifBlank { null } ?: cfg.city) + "  ▾", 18f, TXT, bold = true))
        val mode = when {
            !cfg.autoLocation -> "ustawiona ręcznie · dotknij, by zmienić"
            !Locator.allowed(this) -> "brak zgody na lokalizację · dotknij"
            else -> "moja lokalizacja"
        }
        tcol.addView(tv(mode + (if (d != null) " · " + ago(d.fetchedAt, now) else ""), 12.5f, if (!cfg.autoLocation || !Locator.allowed(this)) ACC else MUTED))
        // dotknięcie nazwy miejsca: moja lokalizacja / wpisz miejscowość
        tcol.setOnClickListener { locationDialog() }
        tcol.background = android.util.TypedValue().let { tvv -> theme.resolveAttribute(android.R.attr.selectableItemBackground, tvv, true); getDrawable(tvv.resourceId) }
        bar.addView(tcol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(glyph("refresh", 22f, TXT).apply {
            background = rounded(CARD, 20f)
            contentDescription = "Odśwież"
            setOnClickListener { refresh() }
        }, LinearLayout.LayoutParams(dpi(48), dpi(48)))
        bar.addView(glyph("tune", 22f, TXT).apply { background = rounded(CARD, 20f); contentDescription = "Dostosuj ekran"; setOnClickListener { customize() } }, LinearLayout.LayoutParams(dpi(48), dpi(48)).apply { leftMargin = dpi(8) })
        root.addView(bar)
        statusView = tv("", 12.5f, MUTED).apply { visibility = View.GONE; setPadding(dpi(2), 0, 0, dpi(8)) }
        root.addView(statusView)
        if (d == null || d.hours.isEmpty()) {
            root.addView(tv("Brak danych. Sprawdź internet i dotknij ↻.", 15f, MUTED), lp(24))
            sources()
            return
        }
        hero(d, now)
        for (id in WxUi.order(this)) if (WxUi.on(this, id)) when (id) {
            "alerts" -> alerts(d, now); "advice" -> adviceCard(); "places" -> placesCard(); "rain" -> rainCard(d, now); "hours" -> hoursCard(d, now)
            "days" -> daysCard(d, now); "tiles" -> { root.addView(tv("WARUNKI TERAZ", 12f, MUTED, bold = true).apply { letterSpacing = 0.07f; setPadding(dpi(6), dpi(20), 0, 0) }); tiles(d, now) }
            "chart" -> chartCard(d, now); "month" -> month(d, now)
        }
        root.addView(tv("Dostosuj ekran pogody", 14f, ACC, bold = true).apply { gravity = Gravity.CENTER; minHeight = dpi(48); setOnClickListener { customize() } }, lp(8))
        sources()
        // karty wjeżdżają kolejno przy pierwszym otwarciu
        if (!animatedIn) {
            animatedIn = true
            for (i in 0 until root.childCount) {
                val v = root.getChildAt(i)
                v.alpha = 0f; v.translationY = dp(22f)
                v.animate().alpha(1f).translationY(0f).setStartDelay(40L * min(i, 10)).setDuration(340L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
            }
        }
        // widget może otworzyć ekran od razu na dniach (1) albo na miesiącu (2)
        val target = when (tab) { 1 -> daysView; 2 -> monthView; else -> null }
        tab = 0
        if (target != null) (root.parent as? ScrollView)?.post { (root.parent as? ScrollView)?.scrollTo(0, max(0, target.top - dpi(12))) }
    }

    private var animatedIn = false
    /** „W skrócie”: proste zdania z prognozy, wszystkie widoczne naraz (bez czekania, aż się przewiną). */
    private fun adviceCard() {
        val w = WeatherRepo.cached(this) ?: return
        val facts = ArrayList<WeatherFacts.Fact>()
        val h = w.hourly.take(8); val lo = (h.map { it.tempC } + w.tempC).min() + (w.feelsC - w.tempC)
        facts += WeatherFacts.Fact("", Today.wear(lo, h.any { WeatherCodes.kind(it.code) == WeatherCodes.Kind.RAIN || it.pop >= 55 }, h.any { WeatherCodes.kind(it.code) == WeatherCodes.Kind.SNOW }, w.windKmh))
        Today.bestWalk(w.hourly, Calendar.getInstance().get(Calendar.HOUR_OF_DAY))?.let { (hr, sl) -> facts += WeatherFacts.Fact("", "Najlepsza pora na wyjście: ok. $hr:00, ${t(sl.tempC)}") }
        val all = WeatherFacts.build(w, cfg.fahrenheit)
        val list = all.filter { it.urgent } + facts + all.filterNot { it.urgent }
        val c = card(16); c.addView(header("lightbulb", "W skrócie"))
        val rows = list.mapIndexed { i, f ->
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, dpi(5), 0, dpi(5)); visibility = if (i < 4) View.VISIBLE else View.GONE
                addView(View(this@WeatherActivity).apply { background = rounded(if (f.urgent) ACC else MUTED, 3f) }, LinearLayout.LayoutParams(dpi(6), dpi(6)).apply { topMargin = dpi(9); rightMargin = dpi(12) })
                addView(tv(f.text, 16f, if (f.urgent) ACC else TXT, bold = f.urgent).apply { setLineSpacing(0f, 1.1f) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }.also { c.addView(it) }
        }
        if (rows.size > 4) c.addView(tv("Pokaż więcej (${rows.size - 4})", 14f, ACC, bold = true).apply { minHeight = dpi(44); gravity = Gravity.CENTER_VERTICAL; setOnClickListener { rows.forEach { it.visibility = View.VISIBLE }; visibility = View.GONE } })
        root.addView(c, lp())
    }

    /** Pogoda w innych miejscach (rodzina, działka, wyjazd) — jeden wiersz na miejsce. */
    private fun placesCard() {
        val ps = WxUi.places(this); if (ps.isEmpty()) return
        val c = card(16); c.addView(header("travel_explore", "Inne miejsca", "Zmień") { placesDialog() })
        for ((i, p) in ps.withIndex()) {
            if (i > 0) c.addView(divider(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1))
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dpi(54) }
            r.addView(tv(p.name, 16f, TXT, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (p.at > 0) {
                r.addView(ArtView(this, p.code, p.isDay), LinearLayout.LayoutParams(dpi(34), dpi(34)))
                r.addView(tv(t(p.temp), 20f, TXT, bold = true).apply { gravity = Gravity.END; minWidth = dpi(52) })
                r.addView(tv("${t(p.min)}…${t(p.max)}" + if (p.pop >= 30) "\n☂ ${p.pop}%" else "", 13f, MUTED).apply { gravity = Gravity.END; minWidth = dpi(76) })
            } else r.addView(tv("pobieram…", 14f, MUTED))
            c.addView(r)
        }
        root.addView(c, lp())
        if (ps.any { System.currentTimeMillis() - it.at > 20 * 60_000L } && !placesBusy) { placesBusy = true; val app = applicationContext; Thread { val ok = try { WxUi.fetchPlaces(app); true } catch (_: Throwable) { false }; runOnUiThread { if (!isFinishing) { if (ok) build(); placesBusy = !ok } } }.start() }
    }
    private var placesBusy = false

    private fun placesDialog() {
        val ps = WxUi.places(this)
        android.app.AlertDialog.Builder(this).setTitle("Inne miejsca").apply { if (ps.isEmpty()) setMessage("Dodaj miasta, których pogodę chcesz widzieć obok swojej.") else setItems(ps.map { "${it.name}  ✕" }.toTypedArray()) { _, i -> WxUi.setPlaces(this@WeatherActivity, ps.filterIndexed { k, _ -> k != i }); build() } }
            .setPositiveButton("+ Dodaj") { _, _ -> pickCity("Dodaj miejsce") { p -> WxUi.setPlaces(this, (WxUi.places(this).filterNot { it.name == p.name } + WxUi.Place(p.name, p.lat, p.lon)).take(8)); WxUi.setOn(this, "places", true); placesBusy = false; build() } }.setNegativeButton("Zamknij", null).show()
    }

    /** Wyszukiwanie miejscowości i wybór z listy. */
    private fun pickCity(title: String, done: (WeatherRepo.Place) -> Unit) {
        val input = android.widget.EditText(this).apply { hint = "np. Gniezno"; setSingleLine() }
        val box = LinearLayout(this).apply { setPadding(dpi(20), dpi(8), dpi(20), 0); addView(input, LinearLayout.LayoutParams(-1, -2)) }
        android.app.AlertDialog.Builder(this).setTitle(title).setView(box).setPositiveButton("Szukaj") { _, _ ->
            val q = input.text.toString().trim(); if (q.length < 2) return@setPositiveButton
            Thread {
                val res = try { WeatherRepo.search(q) } catch (_: Throwable) { null }
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (res == null) status("Brak połączenia — nie mogę wyszukać") else if (res.isEmpty()) status("Nie znaleziono: $q")
                    else android.app.AlertDialog.Builder(this).setTitle("Wybierz miejscowość").setItems(res.map { it.label }.toTypedArray()) { _, i -> done(res[i]) }.show()
                }
            }.start()
        }.setNegativeButton("Anuluj", null).show()
    }

    /** Co pokazywać na ekranie, w jakiej kolejności, wielkość tekstu. */
    private fun customize() {
        val sv = ScrollView(this); val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16), dpi(8), dpi(12), dpi(8)) }; sv.addView(box)
        fun fill() {
            box.removeAllViews()
            box.addView(android.widget.Switch(this).apply { text = "Większy tekst"; textSize = 16f; isChecked = WxUi.scale(this@WeatherActivity) > 1f; minHeight = dpi(52); setOnCheckedChangeListener { _, v -> WxUi.setBig(this@WeatherActivity, v) } })
            box.addView(tv("Karty na ekranie (strzałki zmieniają kolejność)", 13f, MUTED).apply { setPadding(0, dpi(8), 0, dpi(4)) })
            val ord = WxUi.order(this).toMutableList()
            for ((i, id) in ord.withIndex()) {
                val name = WxUi.SECTIONS.first { it.first == id }.second; val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(android.widget.CheckBox(this).apply { text = name; textSize = 16f; isChecked = WxUi.on(this@WeatherActivity, id); minHeight = dpi(48); setOnCheckedChangeListener { _, v -> WxUi.setOn(this@WeatherActivity, id, v) } }, LinearLayout.LayoutParams(0, -2, 1f))
                for ((sym, dd) in listOf("↑" to -1, "↓" to 1)) r.addView(tv(sym, 18f, if (i + dd in ord.indices) ACC else LINE, bold = true).apply { gravity = Gravity.CENTER; contentDescription = (if (dd < 0) "Wyżej: " else "Niżej: ") + name; setOnClickListener { if (i + dd in ord.indices) { ord.add(i + dd, ord.removeAt(i)); WxUi.setOrder(this@WeatherActivity, ord); fill() } } }, LinearLayout.LayoutParams(dpi(44), dpi(48)))
                box.addView(r)
            }
            box.addView(tv("Kafelki w „Warunki teraz”", 13f, MUTED).apply { setPadding(0, dpi(10), 0, dpi(4)) })
            for ((id, name) in WxUi.TILES) box.addView(android.widget.CheckBox(this).apply { text = name; textSize = 16f; isChecked = WxUi.on(this@WeatherActivity, "t_$id"); minHeight = dpi(44); setOnCheckedChangeListener { _, v -> WxUi.setOn(this@WeatherActivity, "t_$id", v) } })
        }
        fill()
        android.app.AlertDialog.Builder(this).setTitle("Dostosuj pogodę").setView(sv).setPositiveButton("Gotowe") { _, _ -> build() }.setNeutralButton("Inne miejsca") { _, _ -> build(); placesDialog() }.setOnCancelListener { build() }.show()
    }

    private fun ago(t: Long, now: Long): String {
        val m = ((now - t) / 60_000L).toInt()
        return when {
            m < 1 -> "przed chwilą"
            m < 60 -> "$m min temu"
            m < 24 * 60 -> "o " + SimpleDateFormat("HH:mm", pl).format(Date(t))
            else -> SimpleDateFormat("d MMM, HH:mm", pl).format(Date(t))
        }
    }

    private fun currentOf(d: WxDetail, now: Long) = d.current ?: d.hours.lastOrNull { it.t <= now } ?: d.hours.first()

    /** Gradient tła karty głównej zależny od pogody i pory dnia. */
    private fun heroColors(code: Int, day: Boolean): IntArray = when (WeatherCodes.kind(code)) {
        WeatherCodes.Kind.CLEAR -> if (day) intArrayOf(0xFF2F7DE1.toInt(), 0xFF5CB8F0.toInt()) else intArrayOf(0xFF151C3E.toInt(), 0xFF2D3A73.toInt())
        WeatherCodes.Kind.PARTLY -> if (day) intArrayOf(0xFF3A74C4.toInt(), 0xFF7AA7D6.toInt()) else intArrayOf(0xFF1A2142.toInt(), 0xFF3A4570.toInt())
        WeatherCodes.Kind.CLOUD -> if (day) intArrayOf(0xFF4C5C7A.toInt(), 0xFF76849E.toInt()) else intArrayOf(0xFF252C3D.toInt(), 0xFF434C62.toInt())
        WeatherCodes.Kind.FOG -> intArrayOf(0xFF4F586C.toInt(), 0xFF7D8598.toInt())
        WeatherCodes.Kind.RAIN -> intArrayOf(0xFF27466B.toInt(), 0xFF3F6690.toInt())
        WeatherCodes.Kind.SNOW -> intArrayOf(0xFF587599.toInt(), 0xFF8EA6C4.toInt())
        WeatherCodes.Kind.STORM -> intArrayOf(0xFF2E2752.toInt(), 0xFF4D4377.toInt())
        else -> intArrayOf(0xFF2F4A6E.toInt(), 0xFF5A7598.toInt())
    }

    private fun hero(d: WxDetail, now: Long) {
        val c = currentOf(d, now)
        val today = d.days.firstOrNull()
        val frame = android.widget.FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, heroColors(c.code, c.isDay)).apply { cornerRadius = dp(28f) }
            clipToOutline = true
        }
        frame.addView(SkyView(this, c.code, c.isDay).apply { cornerRadius = dp(28f) }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(20), dpi(18), dpi(16), dpi(16))
        }
        frame.addView(box, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tv(t(c.temp), 76f, Color.WHITE, light = true).apply { includeFontPadding = false; setShadowLayer(dp(6f), 0f, dp(1f), 0x33000000) })
        col.addView(tv(WeatherDetailRepo.describeFull(c.code), 20f, Color.WHITE, bold = true).apply { setPadding(0, dpi(2), 0, 0) })
        col.addView(tv("Odczuwalna\u00A0${t(c.feels)}", 15f, 0xE6FFFFFF.toInt()).apply { setPadding(0, dpi(4), 0, 0) })
        if (today != null) col.addView(tv("Maks.\u00A0${t(today.max)}  ·  Min.\u00A0${t(today.min)}", 15f, 0xE6FFFFFF.toInt()).apply { setPadding(0, dpi(2), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(ArtView(this, c.code, c.isDay), LinearLayout.LayoutParams(dpi(118), dpi(118)))
        box.addView(row)
        // szybkie wskaźniki
        val quick = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dpi(4), dpi(10), dpi(4), dpi(10))
            background = rounded(0x26000000, 18f)
        }
        val next12 = d.hours.filter { it.t >= now - 3600_000L && it.t < now + 12 * 3600_000L }
        val popMax = next12.maxOfOrNull { it.pop } ?: -1
        val mm = next12.sumOf { it.precip }
        fun q(icon: String, value: String, cap: String, valueColor: Int = Color.WHITE) {
            val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            v.addView(glyph(icon, 20f, 0xE6FFFFFF.toInt()), LinearLayout.LayoutParams(dpi(24), dpi(24)))
            v.addView(tv(value, 16f, valueColor, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dpi(4), 0, 0) })
            v.addView(tv(cap, 11.5f, 0xCCFFFFFF.toInt()).apply { gravity = Gravity.CENTER })
            quick.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        q("umbrella", if (popMax >= 0) "$popMax%" else String.format(pl, "%.1f mm", mm), if (popMax >= 0 && mm >= 0.1) String.format(pl, "%.1f mm", mm) else "szansa opadów")
        q("air", "${c.wind.roundToInt()} km/h", "wiatr ${WeatherDetailRepo.windDir(c.dir)}")
        q("water_drop", "${c.hum}%", "wilgotność")
        val air = d.airNow(now)
        if (air != null && air.aqi >= 0) q("masks", "${air.aqi}", "powietrze " + WeatherRepo.airLabel(air.aqi).lowercase(pl), WeatherRepo.airColor(air.aqi))
        else q("wb_sunny", "${c.uv.roundToInt()}", "UV · " + WeatherDetailRepo.uvLabel(c.uv))
        box.addView(quick, lp(14))
        root.addView(frame)
    }

    // ================= alerty =================

    private class Alert(val icon: String, val text: String, val color: Int)

    private fun buildAlerts(d: WxDetail, now: Long): List<Alert> {
        val out = ArrayList<Alert>()
        val next = d.rain15.filter { it.first >= now - 15 * 60_000L }.take(9)
        val first = next.indexOfFirst { it.second >= 0.05 }
        if (first >= 0) {
            val stop = next.drop(first).indexOfFirst { it.second < 0.05 }.let { if (it < 0) -1 else it + first }
            out += Alert("umbrella", when {
                first == 0 && stop > 0 -> "Pada — przestanie ok. ${hm(next[stop].first)}"
                first == 0 -> "Pada przez najbliższe 2 godziny"
                else -> "Deszcz od ok. ${hm(next[first].first)}"
            }, RAIN)
        } else {
            val wet = d.hours.firstOrNull { it.t > now && it.t < now + 12 * 3600_000L && (it.pop >= 50 || it.precip >= 0.3) && WeatherCodes.kind(it.code) != WeatherCodes.Kind.STORM }
            if (wet != null) out += Alert(if (WeatherCodes.kind(wet.code) == WeatherCodes.Kind.SNOW) "ac_unit" else "umbrella",
                (if (WeatherCodes.kind(wet.code) == WeatherCodes.Kind.SNOW) "Śnieg" else "Opady") + " od ok. ${hm(wet.t)}" + (if (wet.pop >= 0) " (${wet.pop}%)" else ""), RAIN)
        }
        val day = d.hours.filter { it.t > now - 3600_000L && it.t < now + 24 * 3600_000L }
        day.firstOrNull { it.code >= 95 }?.let { out += Alert("thunderstorm", "Możliwa burza ok. ${hm(it.t)}", 0xFFB58CFF.toInt()) }
        day.maxByOrNull { it.gust }?.let { if (it.gust >= 55) out += Alert("air", "Silny wiatr — porywy do ${it.gust.roundToInt()} km/h ok. ${hm(it.t)}", 0xFFFFB347.toInt()) }
        day.minByOrNull { it.temp }?.let { if (it.temp <= 0.5 && (currentOf(d, now).temp > 0.5 || it.temp <= -5)) out += Alert("ac_unit", (if (it.temp <= -5) "Silny mróz" else "Przymrozek") + " do ${t(it.temp)} ok. ${hm(it.t)}", 0xFF8FD3FF.toInt()) }
        day.maxByOrNull { it.temp }?.let { if (it.temp >= 30) out += Alert("thermostat", "Upał do ${t(it.temp)} ok. ${hm(it.t)}", 0xFFFF6B6B.toInt()) }
        day.filter { it.isDay }.maxByOrNull { it.uv }?.let { if (it.uv >= 6) out += Alert("wb_sunny", "Wysokie UV (${it.uv.roundToInt()}) ok. ${hm(it.t)} — krem z filtrem", 0xFFFFC23D.toInt()) }
        day.firstOrNull { it.vis in 0.0..999.0 && it.t >= now - 3600_000L }?.let { out += Alert("visibility", "Mgła, widoczność ${it.vis.roundToInt()} m ok. ${hm(it.t)}", 0xFFC9D2E1.toInt()) }
        d.airNow(now)?.let { if (it.aqi >= 60) out += Alert("masks", "Jakość powietrza: ${WeatherRepo.airLabel(it.aqi).lowercase(pl)} (${it.aqi})", 0xFFFF9F6B.toInt()) }
        return out
    }

    private fun alerts(d: WxDetail, now: Long) {
        val list = buildAlerts(d, now)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (a in list) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dpi(12), dpi(10), dpi(14), dpi(10))
                background = rounded((a.color and 0x00FFFFFF) or 0x24000000, 16f)
            }
            r.addView(glyph(a.icon, 18f, a.color), LinearLayout.LayoutParams(dpi(22), dpi(22)))
            r.addView(tv(a.text, 14.5f, TXT, bold = true).apply { setPadding(dpi(10), 0, 0, 0) })
            box.addView(r, lp(8))
        }
        if (list.isNotEmpty()) root.addView(box, lp(4))
    }

    // ================= sekcje (jeden przewijany ekran, bez zakładek) =================

    private var daysView: View? = null
    private var monthView: View? = null

    /** Para ikona + podpis + wartość (w panelach szczegółów godziny i dnia). */
    private fun kv(icon: String, label: String, value: String): View {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dpi(6), dpi(6), dpi(6)) }
        r.addView(glyph(icon, 17f, ACC), LinearLayout.LayoutParams(dpi(24), dpi(24)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(8), 0, 0, 0) }
        col.addView(tv(label, 11.5f, MUTED))
        col.addView(tv(value, 14.5f, TXT, bold = true))
        r.addView(col)
        return r
    }

    private fun kvGrid(items: List<View>): View {
        val g = GridLayout(this).apply { columnCount = 2 }
        for (v in items) g.addView(v, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply { width = 0 })
        return g
    }

    private fun mm(v: Double) = String.format(pl, "%.1f mm", v)

    private fun hourPanel(h: WxHour): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(12), dpi(10), dpi(12), dpi(8)); background = rounded(CARD2, 16f) }
        box.addView(tv(SimpleDateFormat("EEEE, HH:mm", pl).format(Date(h.t)).replaceFirstChar { it.uppercase() } + " · " + WeatherDetailRepo.describeFull(h.code), 14f, TXT, bold = true))
        box.addView(kvGrid(listOf(
            kv("thermostat", "Temperatura", t(h.temp)),
            kv("accessibility", "Odczuwalna", t(h.feels)),
            kv("umbrella", "Opady", (if (h.pop >= 0) "${h.pop}% · " else "") + mm(h.precip)),
            kv("water_drop", "Wilgotność", "${h.hum}%"),
            kv("air", "Wiatr", "${h.wind.roundToInt()} km/h ${WeatherDetailRepo.windDir(h.dir)}"),
            kv("storm", "Porywy", "${h.gust.roundToInt()} km/h"),
            kv("cloud", "Zachmurzenie", "${h.cloud}%"),
            kv("wb_sunny", "Indeks UV", "${h.uv.roundToInt()} · ${WeatherDetailRepo.uvLabel(h.uv)}"),
        )), lp(4))
        return box
    }

    private fun dayPanel(d: WxDetail, i: Int, day: WxDay, now: Long): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(12), dpi(10), dpi(12), dpi(10)); background = rounded(CARD2, 16f) }
        val sum = WeatherDetailRepo.summary(d, i, now, cfg.fahrenheit)
        box.addView(tv(sum.ifBlank { WeatherDetailRepo.describeFull(day.code) }, 14f, TXT).apply { setLineSpacing(0f, 1.15f) })
        // godziny tego dnia co 3 h (jeśli prognoza godzinowa sięga tak daleko)
        val hrs = d.hours.filter { it.t >= day.t && it.t < day.t + 86400_000L && SimpleDateFormat("H", pl).format(Date(it.t)).toInt() % 3 == 0 }
        if (hrs.size >= 4) {
            val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (h in hrs) strip.addView(HourCell(this, h, false, null, null), LinearLayout.LayoutParams(dpi(56), dpi(122)))
            box.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }, lp(8))
        }
        val items = arrayListOf(
            kv("thermostat", "Temperatura", "↑ ${t(day.max)}  ↓ ${t(day.min)}"),
            kv("accessibility", "Odczuwalna", "${t(day.feelsMin)} … ${t(day.feelsMax)}"),
            kv("umbrella", "Opady", mm(day.precip) + if (day.pop >= 0) " · ${day.pop}%" else ""),
            kv("schedule", "Czas opadów", if (day.precipHours > 0) "ok. ${day.precipHours.roundToInt()} h" else "brak"),
            kv("air", "Wiatr maks.", "${day.windMax.roundToInt()} km/h ${WeatherDetailRepo.windDir(day.dir)}"),
            kv("storm", "Porywy maks.", "${day.gustMax.roundToInt()} km/h"),
            kv("wb_sunny", "UV max", "${day.uvMax.roundToInt()} · ${WeatherDetailRepo.uvLabel(day.uvMax)}"),
            kv("light_mode", "Godziny słońca", String.format(pl, "%.1f h", day.sunshine / 3600.0)),
        )
        if (day.sunrise > 0) {
            items += kv("wb_twilight", "Wschód", hm(day.sunrise))
            items += kv("nights_stay", "Zachód", hm(day.sunset))
        }
        box.addView(kvGrid(items), lp(6))
        return box
    }

    private fun rainCard(d: WxDetail, now: Long) {
        // 1. opady w najbliższych 2 godzinach — tylko gdy faktycznie coś spadnie
        val next = d.rain15.filter { it.first >= now - 15 * 60_000L }.take(9)
        if (next.any { it.second >= 0.05 }) {
            val c = card()
            c.addView(header("umbrella", "Opady w ciągu 2 godzin"))
            c.addView(NowcastView(this, next), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(92)))
            root.addView(c, lp())
        }

    }

    private fun hoursCard(d: WxDetail, now: Long) {
        // najbliższe godziny: karty godzin, panel wybranej godziny
        val hc = card(12)
        hc.addView(header("schedule", "Najbliższe godziny").apply { setPadding(dpi(4), 0, 0, dpi(6)) })
        val strip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val start = d.hours.indexOfLast { it.t <= now }.coerceAtLeast(0)
        val hrs = d.hours.drop(start).take(25)
        val events = ArrayList<Pair<Long, Boolean>>()   // wschód/zachód słońca w zakresie
        for (day in d.days.take(3)) if (day.sunrise > 0) { events += day.sunrise to true; events += day.sunset to false }
        val panelHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cells = ArrayList<HourCell>()
        fun select(cell: HourCell, h: WxHour) {
            val close = cell.picked   // drugie dotknięcie zwija szczegóły
            cells.forEach { it.picked = it === cell && !close; it.invalidate() }
            panelHolder.removeAllViews()
            panelHolder.addView(if (close) tv("Dotknij godziny, aby zobaczyć szczegóły.", 13f, MUTED).apply { setPadding(dpi(6), dpi(4), 0, dpi(2)) } else hourPanel(h))
        }
        for ((i, h) in hrs.withIndex()) {
            val cell = HourCell(this, h, i == 0, null, null)
            cell.setOnClickListener { select(cell, h) }
            cells += cell
            strip.addView(cell, LinearLayout.LayoutParams(dpi(60), dpi(126)))
            val end = hrs.getOrNull(i + 1)?.t ?: break
            for (e in events) if (e.first > max(h.t, now) && e.first < end)
                strip.addView(HourCell(this, h, false, e.first, e.second), LinearLayout.LayoutParams(dpi(60), dpi(126)))
        }
        hc.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
        hc.addView(panelHolder, lp(6))
        panelHolder.addView(tv("Dotknij godziny, aby zobaczyć szczegóły.", 13f, MUTED).apply { setPadding(dpi(6), dpi(4), 0, dpi(2)) })
        root.addView(hc, lp())

    }

    private fun daysCard(d: WxDetail, now: Long) {
        // prognoza dni: 10 widocznych, reszta po rozwinięciu; dotknięcie dnia rozwija szczegóły w miejscu
        val days = d.days
        if (days.isNotEmpty()) {
            val k = card()
            k.addView(header("calendar_month", "Prognoza ${days.size} dni"))
            val lo = days.minOf { it.min }
            val hi = days.maxOf { it.max }
            val cur = d.current?.temp
            val more = ArrayList<View>()
            for ((i, day) in days.withIndex()) {
                val rows = ArrayList<View>()
                if (i > 0) rows += divider()
                val row = RangeRowView(this, day, lo, hi, if (i == 0) cur else null, WeatherDetailRepo.dayLabel(day.t, now))
                val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
                row.setOnClickListener {
                    if (holder.childCount == 0) holder.addView(dayPanel(d, i, day, now), lp(2).apply { bottomMargin = dpi(8) })
                    holder.visibility = if (holder.visibility == View.GONE) View.VISIBLE else View.GONE
                }
                rows += row; rows += holder
                for (v in rows) {
                    val lpv = when (v) {
                        is RangeRowView -> LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(54))
                        holder -> lp(0)
                        else -> LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
                    }
                    k.addView(v, lpv)
                    if (i >= 10) { v.visibility = View.GONE; if (v !== holder) more += v }
                }
            }
            if (more.isNotEmpty()) {
                val btn = tv("Pokaż kolejne ${days.size - 10} dni", 14f, ACC, bold = true).apply {
                    gravity = Gravity.CENTER; setPadding(0, dpi(12), 0, dpi(4))
                }
                btn.setOnClickListener {
                    val show = more[0].visibility == View.GONE
                    more.forEach { it.visibility = if (show) View.VISIBLE else View.GONE }
                    btn.text = if (show) "Zwiń" else "Pokaż kolejne ${days.size - 10} dni"
                }
                k.addView(btn)
            }
            k.addView(tv("Dotknij dnia, aby zobaczyć szczegóły.", 12f, MUTED).apply { setPadding(0, dpi(6), 0, 0) })
            root.addView(k, lp())
            daysView = k
        }

    }

    private fun chartCard(d: WxDetail, now: Long) {
        // wykres 48 h
        val dayStart = d.days.firstOrNull()?.t ?: d.hours.first().t
        val hours = d.hours.filter { it.t >= dayStart && it.t < dayStart + 48 * 3600_000L }
        if (hours.size > 2) {
            val mc = card(12)
            mc.addView(header("show_chart", "Wykres 48 godzin").apply { setPadding(dpi(4), 0, 0, dpi(10)) })
            val mv = MeteogramView(this, hours, now)
            mc.addView(mv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(290)))
            val info = tv("", 13.5f, MUTED)
            mv.onSelect = { h -> info.text = hourInfo(h) }
            mc.addView(info.apply { setPadding(dpi(4), dpi(8), dpi(4), 0) })
            root.addView(mc, lp())
            mv.scrollToX(mv.xOf(now) - dpi(40))
            mv.select(hours.indexOfLast { it.t <= now }.coerceAtLeast(0))
        }
    }

    private fun hourInfo(h: WxHour): String =
        SimpleDateFormat("EEEE HH:mm", pl).format(Date(h.t)) + " — " + WeatherDetailRepo.describeFull(h.code) +
            "\n${t(h.temp)} (odczuwalna ${t(h.feels)}) · opady ${if (h.pop >= 0) "${h.pop}% · " else ""}" + mm(h.precip) +
            "\nwiatr ${h.wind.roundToInt()} km/h ${WeatherDetailRepo.windDir(h.dir)}, porywy ${h.gust.roundToInt()} · wilg. ${h.hum}% · UV ${h.uv.roundToInt()}"

    /** Duża wartość z mniejszą jednostką, np. „18 km/h”. */
    private fun big(v: String, unit: String = ""): CharSequence {
        val s = android.text.SpannableString(v + if (unit.isNotEmpty()) " $unit" else "")
        if (unit.isNotEmpty()) {
            s.setSpan(android.text.style.RelativeSizeSpan(0.55f), v.length, s.length, 0)
            s.setSpan(android.text.style.ForegroundColorSpan(MUTED), v.length, s.length, 0)
        }
        return s
    }

    private fun tiles(d: WxDetail, now: Long) {
        val c = currentOf(d, now)
        val today = d.days.firstOrNull()
        val dayStart = today?.t ?: d.hours.first().t
        val grid = GridLayout(this).apply { columnCount = 2 }
        fun tile(icon: String, title: String, value: CharSequence, sub: String, extra: View? = null, extraH: Int = 46, textual: Boolean = false) {
            if (!WxUi.on(this, "t_" + WxUi.tileId(title))) return
            val k = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dpi(14), dpi(12), dpi(14), dpi(14))
                background = rounded(CARD, 22f)
                minimumHeight = dpi(156)
            }
            k.addView(header(icon, title).apply { setPadding(0, 0, 0, dpi(6)) })
            k.addView(TextView(this).apply {
                text = value; textSize = if (textual) 19f else 28f; setTextColor(TXT); includeFontPadding = false
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            })
            if (sub.isNotEmpty()) k.addView(tv(sub, 13f, MUTED).apply { setPadding(0, dpi(5), 0, 0); setLineSpacing(0f, 1.1f) })
            // wykres zawsze przy dolnej krawędzi — kafelki w rzędzie są wtedy równe
            k.addView(View(this), LinearLayout.LayoutParams(0, 0, 1f))
            if (extra != null) k.addView(extra, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(extraH)).apply { topMargin = dpi(8) })
            grid.addView(k, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; setMargins(dpi(5), dpi(5), dpi(5), dpi(5))
            })
        }
        tile("air", "Wiatr", big("${c.wind.roundToInt()}", "km/h"),
            "porywy ${c.gust.roundToInt()} km/h\n${WeatherDetailRepo.windDirPl(c.dir)} · ${WeatherDetailRepo.beaufortLabel(c.wind)}",
            CompassView(this, c.dir), 54)
        tile("water_drop", "Wilgotność", big("${c.hum}", "%"), "punkt rosy ${t(c.dew)}",
            ScaleView(this, c.hum / 100.0, intArrayOf(0xFFFFC66B.toInt(), 0xFF7FE3D0.toInt(), 0xFF4FA9FF.toInt())), 18)
        val uvMaxH = d.hours.filter { it.t >= dayStart && it.t < dayStart + 86400000L }.maxByOrNull { it.uv }
        tile("wb_sunny", "Indeks UV", big("${c.uv.roundToInt()}"),
            WeatherDetailRepo.uvLabel(c.uv) + if (uvMaxH != null && uvMaxH.uv >= 1) " · max ${uvMaxH.uv.roundToInt()} o ${hm(uvMaxH.t)}" else "",
            ScaleView(this, c.uv / 11.0, intArrayOf(0xFF50E3A4.toInt(), 0xFFFFD84D.toInt(), 0xFFFF9F43.toInt(), 0xFFFF4D5E.toInt(), 0xFFB35CFF.toInt())), 18)
        if (today != null) {
            tile("umbrella", "Opady dziś", big(String.format(pl, "%.1f", today.precip), "mm"),
                listOfNotNull(if (today.pop >= 0) "szansa ${today.pop}%" else null, if (today.precipHours > 0) "ok. ${today.precipHours.roundToInt()} h" else null)
                    .joinToString(" · ").ifEmpty { "bez opadów" })
        }
        val later = d.hours.firstOrNull { it.t >= now + 3 * 3600_000L }
        val trend = if (later == null) "" else when {
            later.pressure - c.pressure > 1 -> "rośnie ↗ w ciągu 3 h"
            c.pressure - later.pressure > 1 -> "spada ↘ w ciągu 3 h"
            else -> "stabilne"
        }
        tile("speed", "Ciśnienie", big("${c.pressure.roundToInt()}", "hPa"), trend)
        if (today != null && today.sunrise > 0) {
            val len = today.daylight / 3600.0
            val tomorrow = d.days.getOrNull(1)
            val (title, at, other) = when {
                now < today.sunrise -> Triple("Wschód", today.sunrise, "zachód ${hm(today.sunset)}")
                now < today.sunset -> Triple("Zachód", today.sunset, "wschód był o ${hm(today.sunrise)}")
                tomorrow != null && tomorrow.sunrise > 0 -> Triple("Wschód", tomorrow.sunrise, "jutro · zachód ${hm(tomorrow.sunset)}")
                else -> Triple("Zachód", today.sunset, "wschód ${hm(today.sunrise)}")
            }
            tile("wb_twilight", title, big(hm(at)),
                other + String.format(pl, "\ndzień %d h %02d min", len.toInt(), ((len % 1) * 60).roundToInt()),
                SunArcView(this, today.sunrise, today.sunset, now), 46)
        }
        tile("visibility", "Widoczność", if (c.vis >= 1000) big("${(c.vis / 1000).roundToInt()}", "km") else big("${c.vis.roundToInt()}", "m"),
            when { c.vis >= 20000 -> "doskonała"; c.vis >= 10000 -> "dobra"; c.vis >= 4000 -> "umiarkowana"; c.vis >= 1000 -> "słaba"; else -> "mgła" } +
                " · zachmurzenie ${c.cloud}%")
        val air = d.airNow(now)
        if (air != null && air.aqi >= 0) {
            tile("masks", "Powietrze", big("${air.aqi}", "AQI"),
                WeatherRepo.airLabel(air.aqi).lowercase(pl) + "\nPM2,5 ${air.pm25.roundToInt()} · PM10 ${air.pm10.roundToInt()} µg/m³",
                ScaleView(this, air.aqi / 100.0, intArrayOf(0xFF50E3A4.toInt(), 0xFF9BE15D.toInt(), 0xFFFFD84D.toInt(), 0xFFFF9F43.toInt(), 0xFFFF4D5E.toInt(), 0xFFB35CFF.toInt())), 18)
            val pol = air.pollen.entries.sortedByDescending { it.value }
            val active = pol.filter { WeatherDetailRepo.pollenLevel(it.key, it.value) > 0 }
            val lv = arrayOf("brak", "niskie", "średnie", "wysokie")
            val topLv = active.maxOfOrNull { WeatherDetailRepo.pollenLevel(it.key, it.value) } ?: 0
            tile("grass", "Pyłki", if (active.isEmpty()) "Brak" else lv[topLv].replaceFirstChar { it.uppercase() },
                if (active.isEmpty()) (if (pol.isEmpty()) "brak danych" else "nic nie pyli") else
                    active.take(3).joinToString("\n") { (WeatherDetailRepo.POLLEN_PL[it.key] ?: it.key) + ": " + lv[WeatherDetailRepo.pollenLevel(it.key, it.value)] },
                textual = true)
        }
        val ph = WeatherDetailRepo.moonPhase(now)
        tile("dark_mode", "Księżyc", WeatherDetailRepo.moonName(ph), "oświetlenie ${WeatherDetailRepo.moonLight(ph)}%", MoonView(this, ph), 46, textual = true)
        root.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dpi(4); leftMargin = -dpi(5); rightMargin = -dpi(5)
        })
    }

    // ================= Miesiąc =================

    private fun month(d: WxDetail, now: Long) {
        val k = card(10)
        k.addView(header("calendar_month", "Najbliższe tygodnie").apply { setPadding(dpi(6), 0, 0, dpi(10)) })
        val fc = d.days
        val trend = d.trend.filter { tr -> fc.none { abs(it.t - tr.t) < 12 * 3600_000L } && tr.t > (fc.lastOrNull()?.t ?: 0L) }
        val all = fc.map { it.max to it.min } + trend.map { it.max to it.min }
        if (all.isNotEmpty()) {
            val avg = all.map { (it.first + it.second) / 2 }.average()
            val wetDays = fc.count { it.precip >= 1.0 } + trend.count { it.precip >= 1.0 }
            val warm = (fc.map { it.t to it.max } + trend.map { it.t to it.max }).maxByOrNull { it.second }
            val stats = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dpi(6)) }
            fun st(v: String, cap: String) {
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dpi(8), 0, dpi(8)); background = rounded(CARD2, 14f) }
                col.addView(tv(v, 18f, TXT, bold = true).apply { gravity = Gravity.CENTER })
                col.addView(tv(cap, 11.5f, MUTED).apply { gravity = Gravity.CENTER })
                stats.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dpi(3), 0, dpi(3), 0) })
            }
            st(t(avg), "średnio")
            st("$wetDays", "dni z opadami")
            warm?.let { st(t(it.second), "najcieplej " + SimpleDateFormat("d.MM", pl).format(Date(it.first))) }
            k.addView(stats)
        }
        val pick = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        k.addView(MonthView(this, fc, trend, now).also { mv ->
            mv.onPick = { day, tr ->
                pick.removeAllViews()
                if (day != null) {
                    val i = fc.indexOf(day)
                    pick.addView(tv(SimpleDateFormat("EEEE, d MMMM", pl).format(Date(day.t)).replaceFirstChar { it.uppercase() }, 15f, TXT, bold = true).apply { setPadding(dpi(6), 0, 0, dpi(6)) })
                    pick.addView(dayPanel(d, max(0, i), day, now))
                } else if (tr != null) {
                    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(12), dpi(10), dpi(12), dpi(10)); background = rounded(CARD2, 16f) }
                    box.addView(tv(SimpleDateFormat("EEEE, d MMMM", pl).format(Date(tr.t)).replaceFirstChar { it.uppercase() } + " · trend", 14f, TXT, bold = true))
                    box.addView(kvGrid(listOf(
                        kv("thermostat", "Temperatura", "ok. ↑ ${t(tr.max)}  ↓ ${t(tr.min)}"),
                        kv("umbrella", "Opady", "ok. " + mm(tr.precip)),
                    )), lp(4))
                    box.addView(tv("Prognoza długoterminowa (średnia ECMWF) — pokazuje tendencję, nie dokładną pogodę.", 12f, MUTED).apply { setPadding(0, dpi(6), 0, 0) })
                    pick.addView(box)
                }
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dpi(8) })
        k.addView(pick, lp(8))
        k.addView(tv("Dotknij dnia. Pełne kafelki: prognoza dzienna (do 16 dni). „~”: trend długoterminowy (mniejsza pewność). Niebieska kropka: opady ≥ 1 mm.", 12f, MUTED).apply { setPadding(dpi(6), dpi(8), dpi(6), 0) })
        root.addView(k, lp())
        monthView = k
    }

    // ================= źródło =================

    private fun sources() {
        val k = card()
        k.addView(header("info", "Źródło danych"))
        k.addView(tv(
            "Prognoza: Open-Meteo.com — modele służb meteorologicznych (DWD ICON, ECMWF IFS, NOAA GFS, Météo-France i inne), " +
                "dla każdego miejsca wybierany najlepszy model. Opady co 15 minut z modeli wysokiej rozdzielczości.\n" +
                "Powietrze i pyłki: Copernicus CAMS. Trend miesięczny: ECMWF (średnia ensemblu).\n" +
                "Licencja CC BY 4.0 · ${detail?.city ?: cfg.city} (${String.format(Locale.US, "%.3f, %.3f", cfg.lat, cfg.lon)})",
            12.5f, MUTED,
        ).apply { setLineSpacing(0f, 1.1f) })
        val links = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dpi(10), 0, 0) }
        fun link(s: String, url: String) = links.addView(tv(s, 13f, ACC, bold = true).apply {
            setPadding(0, 0, dpi(18), 0)
            setOnClickListener { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Throwable) {} }
        })
        link("open-meteo.com", "https://open-meteo.com")
        link("Copernicus", "https://atmosphere.copernicus.eu")
        link("ECMWF", "https://www.ecmwf.int")
        k.addView(links)
        root.addView(k, lp(20))
    }

    // ================= widoki rysowane =================

    inner class ArtView(ctx: Context, private val code: Int, private val day: Boolean) : View(ctx) {
        override fun onDraw(c: Canvas) {
            val s = min(width, height).toFloat()
            WeatherArt.draw(c, code, day, (width - s) / 2, (height - s) / 2, s)
        }
    }

    /** Karta godziny: godzina, ikona, temperatura, szansa opadów; albo wschód/zachód słońca. */
    inner class HourCell(ctx: Context, private val h: WxHour, private val now: Boolean, private val sunT: Long?, private val rise: Boolean?) : View(ctx) {
        var picked = false
        private val p = Paint().apply { isAntiAlias = true }
        private val tp = Paint().apply { isAntiAlias = true; textAlign = Paint.Align.CENTER }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val cx = w / 2
            if (picked) {
                p.style = Paint.Style.FILL; p.color = CARD2
                c.drawRoundRect(RectF(dp(3f), 0f, w - dp(3f), height.toFloat()), dp(18f), dp(18f), p)
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f); p.color = (ACC and 0x00FFFFFF) or 0x99000000.toInt()
                c.drawRoundRect(RectF(dp(3.75f), dp(0.75f), w - dp(3.75f), height - dp(0.75f)), dp(17f), dp(17f), p)
                p.style = Paint.Style.FILL
            }
            tp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            tp.textSize = dp(13f); tp.color = if (now) TXT else MUTED
            val label = when {
                sunT != null -> hm(sunT)
                now -> "Teraz"
                else -> SimpleDateFormat(if (cfg.use24h) "HH" else "h a", pl).format(Date(h.t))
            }
            c.drawText(label, cx, dp(20f), tp)
            val s = dp(36f)
            if (sunT != null) {
                tp.typeface = Icons.typeface(context); tp.textSize = dp(30f); tp.color = 0xFFFFC23D.toInt()
                c.drawText(Icons.glyph(context, if (rise == true) "wb_twilight" else "nights_stay") ?: "", cx, dp(32f) + s * 0.8f, tp)
                tp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                tp.textSize = dp(13f); tp.color = TXT
                c.drawText(if (rise == true) "wschód" else "zachód", cx, dp(96f), tp)
                return
            }
            WeatherArt.draw(c, h.code, h.isDay, cx - s / 2, dp(30f), s)
            tp.textSize = dp(18f); tp.color = TXT
            c.drawText(t(h.temp), cx, dp(94f), tp)
            if (h.pop >= 20 || (h.pop < 0 && h.precip >= 0.1)) {
                tp.textSize = dp(12.5f); tp.color = RAIN
                c.drawText(if (h.pop >= 0) "${h.pop}%" else String.format(pl, "%.1f", h.precip), cx, dp(116f), tp)
            }
        }
    }

    private fun kindOf(code: Int) = WeatherCodes.kind(code)

    /** Oś czasu: ikony, linia temperatury, słupki opadów z prawdopodobieństwem, wiatr. */
    inner class MeteogramView(ctx: Context, private val hours: List<WxHour>, private val now: Long) : View(ctx) {
        private val hw = dp(46f)
        var onSelect: ((WxHour) -> Unit)? = null
        private var sel = -1
        private val p = Paint().apply { isAntiAlias = true }
        private val tp = Paint().apply { isAntiAlias = true; color = TXT; textAlign = Paint.Align.CENTER }
        private var downX = 0f
        private var downY = 0f
        private var lastX = 0f
        private var off = 0f
        private var pendingOff = -1f
        private var dragging = false

        fun fullWidth() = (hw * hours.size).roundToInt() + dpi(8)
        private fun clampOff(v: Float) = v.coerceIn(0f, max(0f, fullWidth() - width.toFloat()))
        fun scrollToX(x: Int) { if (width == 0) pendingOff = x.toFloat() else { off = clampOff(x.toFloat()); invalidate() } }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { if (pendingOff >= 0) { off = clampOff(pendingOff); pendingOff = -1f } }
        fun xOf(t: Long): Int {
            if (hours.isEmpty()) return 0
            val i = (t - hours.first().t) / 3600_000.0
            return (i * hw + hw / 2).roundToInt()
        }
        fun select(i: Int) { if (i in hours.indices) { sel = i; onSelect?.invoke(hours[i]); invalidate() } }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; lastX = e.x; dragging = false; return true }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && abs(e.x - downX) > dp(8f) && abs(e.x - downX) > abs(e.y - downY)) {
                        dragging = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) { off = clampOff(off - (e.x - lastX)); lastX = e.x; invalidate() }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging && abs(e.x - downX) < dp(10f)) select(((e.x + off) / hw).toInt())
                    dragging = false
                    return true
                }
            }
            return true
        }

        override fun onDraw(c: Canvas) {
            if (hours.isEmpty()) return
            c.save()
            c.clipRect(0f, 0f, width.toFloat(), height.toFloat())
            c.translate(-off, 0f)
            drawContent(c)
            c.restore()
            // wskazówka przewijania
            if (off + width < fullWidth() - dp(4f)) { tp.color = MUTED; tp.textSize = dp(16f); c.drawText("›", width - dp(8f), height / 2f, tp) }
            if (off > dp(4f)) { tp.color = MUTED; tp.textSize = dp(16f); c.drawText("‹", dp(8f), height / 2f, tp) }
        }

        private fun drawContent(c: Canvas) {
            val H = height.toFloat()
            val yLabel = dp(14f)
            val yIcon = dp(22f)
            val icon = dp(26f)
            val tTop = dp(68f)
            val tBot = dp(150f)
            val pTop = dp(168f)
            val pBot = dp(230f)
            val yWind = dp(258f)
            val tmin = hours.minOf { it.temp }
            val tmax = hours.maxOf { it.temp }
            val span = max(4.0, tmax - tmin)
            fun ty(v: Double) = (tBot - (v - tmin) / span * (tBot - tTop)).toFloat()
            fun cx(i: Int) = i * hw + hw / 2
            // przeszłość przygaszona
            val nowX = xOf(now).toFloat()
            p.color = 0x22000000
            c.drawRect(0f, 0f, nowX, H, p)
            // wybrana godzina
            if (sel >= 0) { p.color = 0x22FFFFFF; c.drawRoundRect(RectF(sel * hw + dp(2f), 0f, (sel + 1) * hw - dp(2f), H), dp(10f), dp(10f), p) }
            // północ
            for ((i, h) in hours.withIndex()) {
                val cal = Calendar.getInstance().apply { timeInMillis = h.t }
                if (cal.get(Calendar.HOUR_OF_DAY) == 0 && i > 0) {
                    p.color = 0x55FFFFFF; p.strokeWidth = dp(1f)
                    c.drawLine(i * hw, 0f, i * hw, H, p)
                    tp.textSize = dp(11f); tp.color = ACC; tp.textAlign = Paint.Align.LEFT
                    c.drawText(SimpleDateFormat("EEEE d.MM", pl).format(Date(h.t)), i * hw + dp(4f), yWind + dp(24f), tp)
                    tp.textAlign = Paint.Align.CENTER
                }
            }
            // linia temperatury z wypełnieniem
            val path = Path()
            val fill = Path()
            for (i in hours.indices) {
                val x = cx(i); val y = ty(hours[i].temp)
                if (i == 0) { path.moveTo(x, y); fill.moveTo(x, tBot + dp(6f)); fill.lineTo(x, y) }
                else {
                    val px = cx(i - 1); val py = ty(hours[i - 1].temp)
                    path.cubicTo((px + x) / 2, py, (px + x) / 2, y, x, y)
                    fill.cubicTo((px + x) / 2, py, (px + x) / 2, y, x, y)
                }
            }
            fill.lineTo(cx(hours.size - 1), tBot + dp(6f)); fill.close()
            p.style = Paint.Style.FILL
            p.color = Color.WHITE
            p.shader = LinearGradient(0f, tTop, 0f, tBot + dp(6f), (ACC and 0x00FFFFFF) or 0x55000000, (ACC and 0x00FFFFFF), Shader.TileMode.CLAMP)
            c.drawPath(fill, p)
            p.shader = null
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(2.5f); p.color = ACC
            c.drawPath(path, p)
            p.style = Paint.Style.FILL
            // etykiety, ikony, punkty
            val maxP = max(2.0, hours.maxOf { it.precip })
            for ((i, h) in hours.withIndex()) {
                val x = cx(i)
                tp.color = if (h.t < now - 3600_000L) MUTED else TXT
                tp.textSize = dp(11.5f)
                c.drawText(SimpleDateFormat("HH", pl).format(Date(h.t)), x, yLabel, tp)
                WeatherArt.draw(c, h.code, h.isDay, x - icon / 2, yIcon, icon)
                p.color = ACC
                c.drawCircle(x, ty(h.temp), dp(2.5f), p)
                tp.color = TXT; tp.textSize = dp(12.5f)
                c.drawText(t(h.temp), x, ty(h.temp) - dp(8f), tp)
                // opady
                val bh = (h.precip / maxP * (pBot - pTop)).toFloat()
                if (h.precip >= 0.05) { p.color = RAIN; c.drawRoundRect(RectF(x - hw * 0.28f, pBot - max(dp(3f), bh), x + hw * 0.28f, pBot), dp(3f), dp(3f), p) }
                else { p.color = 0x33FFFFFF; c.drawRect(x - hw * 0.28f, pBot - dp(1.5f), x + hw * 0.28f, pBot, p) }
                tp.textSize = dp(10.5f)
                if (h.pop >= 10) { tp.color = RAIN; c.drawText("${h.pop}%", x, pBot + dp(13f), tp) }
                if (h.precip >= 0.1) { tp.color = MUTED; c.drawText(String.format(pl, "%.1f", h.precip), x, pBot - max(dp(3f), bh) - dp(3f), tp) }
                // wiatr
                tp.color = MUTED; tp.textSize = dp(11f)
                c.drawText("${h.wind.roundToInt()}", x - dp(6f), yWind, tp)
                drawArrow(c, x + dp(10f), yWind - dp(4f), dp(6f), h.dir)
            }
            // teraz
            p.color = ACC; p.strokeWidth = dp(1.5f)
            c.drawLine(nowX, dp(56f), nowX, pBot, p)
            tp.textSize = dp(10.5f); tp.color = ACC; tp.textAlign = Paint.Align.LEFT
            c.drawText("teraz", nowX + dp(3f), dp(64f), tp)
            tp.textAlign = Paint.Align.CENTER
            tp.color = MUTED; tp.textAlign = Paint.Align.LEFT; tp.textSize = dp(10f)
            c.drawText("km/h", dp(2f), yWind + dp(13f), tp)
            tp.textAlign = Paint.Align.CENTER
        }

        private fun drawArrow(c: Canvas, x: Float, y: Float, r: Float, dir: Int) {
            // strzałka w stronę, w którą wieje (kierunek meteorologiczny = skąd wieje)
            val a = Math.toRadians((dir + 180).toDouble())
            val dx = sin(a).toFloat() * r
            val dy = -cos(a).toFloat() * r
            p.color = MUTED; p.strokeWidth = dp(1.6f)
            c.drawLine(x - dx, y - dy, x + dx, y + dy, p)
            c.drawCircle(x + dx, y + dy, dp(1.8f), p)
        }
    }

    inner class NowcastView(ctx: Context, private val v: List<Pair<Long, Double>>) : View(ctx) {
        private val p = Paint().apply { isAntiAlias = true }
        private val tp = Paint().apply { isAntiAlias = true; color = MUTED; textAlign = Paint.Align.CENTER; textSize = dp(11f) }
        override fun onDraw(c: Canvas) {
            if (v.isEmpty()) return
            val n = v.size
            val bw = width.toFloat() / n
            val top = dp(4f)
            val bot = height - dp(18f)
            val mx = max(1.0, v.maxOf { it.second })
            for ((i, e) in v.withIndex()) {
                val h = (e.second / mx * (bot - top)).toFloat()
                p.color = if (e.second >= 0.05) RAIN else 0x33FFFFFF
                c.drawRoundRect(RectF(i * bw + bw * 0.15f, bot - max(dp(2f), h), (i + 1) * bw - bw * 0.15f, bot), dp(3f), dp(3f), p)
                if (i % 4 == 0) c.drawText(if (i == 0) "teraz" else hm(e.first), i * bw + bw / 2, height - dp(3f), tp)
            }
        }
    }

    inner class CompassView(ctx: Context, private val dir: Int) : View(ctx) {
        private val p = Paint().apply { isAntiAlias = true }
        private val tp = Paint().apply { isAntiAlias = true; color = MUTED; textAlign = Paint.Align.CENTER; textSize = dp(9f) }
        override fun onDraw(c: Canvas) {
            val r = min(width, height) / 2f - dp(4f)
            val cx = width / 2f
            val cy = height / 2f
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.2f); p.color = 0x55FFFFFF
            c.drawCircle(cx, cy, r, p)
            c.drawText("N", cx, cy - r + dp(9f), tp)
            val a = Math.toRadians((dir + 180).toDouble())
            p.style = Paint.Style.FILL; p.color = ACC
            val tip = Path()
            val dx = sin(a).toFloat(); val dy = -cos(a).toFloat()
            tip.moveTo(cx + dx * r * 0.8f, cy + dy * r * 0.8f)
            tip.lineTo(cx - dy * r * 0.25f - dx * r * 0.5f, cy + dx * r * 0.25f - dy * r * 0.5f)
            tip.lineTo(cx + dy * r * 0.25f - dx * r * 0.5f, cy - dx * r * 0.25f - dy * r * 0.5f)
            tip.close()
            c.drawPath(tip, p)
        }
    }

    inner class ScaleView(ctx: Context, private val frac: Double, private val colors: IntArray) : View(ctx) {
        private val p = Paint().apply { isAntiAlias = true }
        override fun onDraw(c: Canvas) {
            val y = height / 2f
            val h = dp(6f)
            p.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, colors, null, Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(0f, y - h / 2, width.toFloat(), y + h / 2), h, h, p)
            p.shader = null
            val x = (frac.coerceIn(0.0, 1.0) * (width - dp(8f)) + dp(4f)).toFloat()
            p.color = Color.WHITE
            c.drawCircle(x, y, dp(6f), p)
            p.color = BG
            c.drawCircle(x, y, dp(3f), p)
        }
    }

    inner class SunArcView(ctx: Context, private val rise: Long, private val set: Long, private val now: Long) : View(ctx) {
        private val p = Paint().apply { isAntiAlias = true }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val r = RectF(dp(6f), dp(6f), w - dp(6f), h * 2 - dp(6f))
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.5f); p.color = 0x55FFFFFF
            c.drawArc(r, 180f, 180f, false, p)
            p.color = 0x33FFFFFF
            c.drawLine(0f, h - dp(2f), w, h - dp(2f), p)
            val f = ((now - rise).toDouble() / max(1L, set - rise)).coerceIn(0.0, 1.0)
            val ang = Math.PI * (1 - f)
            val x = (r.centerX() + cos(ang) * r.width() / 2).toFloat()
            val y = (r.centerY() - sin(ang) * r.height() / 2).toFloat()
            p.style = Paint.Style.FILL
            p.color = if (now in rise..set) Color.parseColor("#FFD84D") else 0x66FFFFFF
            c.drawCircle(x, y, dp(6f), p)
        }
    }

    inner class MoonView(ctx: Context, private val phase: Double) : View(ctx) {
        private val p = Paint().apply { isAntiAlias = true }
        override fun onDraw(c: Canvas) {
            val r = min(width, height) / 2f - dp(4f)
            val cx = width / 2f
            val cy = height / 2f
            p.color = 0xFF2E2840.toInt()
            c.drawCircle(cx, cy, r, p)
            // oświetlona część: elipsa terminatora
            p.color = 0xFFF2E9C9.toInt()
            val k = cos(2 * Math.PI * phase).toFloat()   // 1 nów … -1 pełnia
            val waxing = phase < 0.5
            val path = Path()
            path.addArc(RectF(cx - r, cy - r, cx + r, cy + r), -90f, if (waxing) 180f else -180f)
            val ex = r * abs(k)
            val ov = RectF(cx - ex, cy - r, cx + ex, cy + r)
            path.arcTo(ov, 90f, if ((waxing && k > 0) || (!waxing && k < 0)) -180f else 180f)
            path.close()
            c.drawPath(path, p)
        }
    }

    /** Wiersz tygodnia: dzień, ikona, szansa opadów, min, pasek zakresu (wspólna skala), max. */
    inner class RangeRowView(ctx: Context, private val d: WxDay, private val lo: Double, private val hi: Double, private val cur: Double?, private val name: String) : View(ctx) {
        private val p = Paint().apply { isAntiAlias = true }
        private val tp = Paint().apply { isAntiAlias = true; textSize = dp(15f) }
        private fun tempColor(v: Double): Int = when {
            v < -5 -> 0xFF7AA7FF.toInt(); v < 3 -> 0xFF8FD3FF.toInt(); v < 10 -> 0xFF7FE3D0.toInt()
            v < 18 -> 0xFFB6E36A.toInt(); v < 25 -> 0xFFFFD84D.toInt(); v < 30 -> 0xFFFF9F43.toInt(); else -> 0xFFFF4D5E.toInt()
        }
        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            val cy = h / 2
            tp.color = TXT; tp.textAlign = Paint.Align.LEFT
            tp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            tp.textSize = dp(14f)
            c.drawText(name, 0f, cy + dp(5f), tp)
            val ix = width * 0.27f
            val icon = dp(32f)
            WeatherArt.draw(c, d.code, true, ix, cy - icon / 2, icon)
            tp.typeface = Typeface.DEFAULT
            if (d.pop >= 30) { tp.color = RAIN; tp.textSize = dp(11.5f); c.drawText("${d.pop}%", ix + icon + dp(3f), cy + dp(4f), tp) }
            tp.textSize = dp(15f)
            val bx0 = width * 0.58f
            val bx1 = width - dp(40f)
            tp.color = MUTED; tp.textAlign = Paint.Align.RIGHT
            c.drawText(t(d.min), bx0 - dp(6f), cy + dp(5f), tp)
            tp.color = TXT; tp.textAlign = Paint.Align.RIGHT
            c.drawText(t(d.max), width.toFloat(), cy + dp(5f), tp)
            val bh = dp(5f)
            p.color = 0x22FFFFFF
            c.drawRoundRect(RectF(bx0, cy - bh / 2, bx1, cy + bh / 2), bh, bh, p)
            val span = max(1.0, hi - lo)
            val a = (bx0 + (d.min - lo) / span * (bx1 - bx0)).toFloat()
            val b = (bx0 + (d.max - lo) / span * (bx1 - bx0)).toFloat()
            p.color = Color.WHITE
            p.shader = LinearGradient(a, 0f, max(a + 1, b), 0f, tempColor(d.min), tempColor(d.max), Shader.TileMode.CLAMP)
            c.drawRoundRect(RectF(a, cy - bh / 2, max(a + bh, b), cy + bh / 2), bh, bh, p)
            p.shader = null
            if (cur != null) {
                val x = (bx0 + (cur - lo) / span * (bx1 - bx0)).toFloat()
                p.color = Color.WHITE; c.drawCircle(x, cy, dp(4.5f), p)
                p.color = BG; c.drawCircle(x, cy, dp(2f), p)
            }
        }
    }

    /** Kalendarz na ~6 tygodni: prognoza dzienna i trend długoterminowy. */
    inner class MonthView(ctx: Context, private val fc: List<WxDay>, private val trend: List<WxTrend>, private val now: Long) : View(ctx) {
        var onPick: ((WxDay?, WxTrend?) -> Unit)? = null
        private val p = Paint().apply { isAntiAlias = true }
        private val tp = Paint().apply { isAntiAlias = true; textAlign = Paint.Align.CENTER }
        private val start: Long
        private val weeks: Int
        init {
            val c = Calendar.getInstance().apply {
                timeInMillis = now; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                while (get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) add(Calendar.DAY_OF_YEAR, -1)
            }
            start = c.timeInMillis
            val last = max(fc.lastOrNull()?.t ?: now, trend.lastOrNull()?.t ?: now)
            weeks = ((last - start) / (7 * 86400000L) + 1).toInt().coerceIn(3, 7)
        }
        private fun cellH() = dp(70f)
        override fun onMeasure(wm: Int, hm: Int) {
            setMeasuredDimension(MeasureSpec.getSize(wm), (dp(22f) + cellH() * weeks).roundToInt())
        }
        private fun dayAt(t: Long): Pair<WxDay?, WxTrend?> {
            val d = fc.firstOrNull { abs(it.t - t) < 12 * 3600_000L }
            if (d != null) return d to null
            return null to trend.firstOrNull { abs(it.t - t) < 12 * 3600_000L }
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.action == MotionEvent.ACTION_UP) {
                val col = (e.x / (width / 7f)).toInt().coerceIn(0, 6)
                val row = ((e.y - dp(22f)) / cellH()).toInt()
                if (row >= 0) {
                    val cal = Calendar.getInstance().apply { timeInMillis = start; add(Calendar.DAY_OF_YEAR, row * 7 + col) }
                    val (d, tr) = dayAt(cal.timeInMillis)
                    onPick?.invoke(d, tr)
                }
            }
            return true
        }
        override fun onDraw(c: Canvas) {
            val cw = width / 7f
            tp.textSize = dp(11f); tp.color = MUTED
            for ((i, n) in listOf("pn", "wt", "śr", "cz", "pt", "sb", "nd").withIndex()) c.drawText(n, cw * i + cw / 2, dp(14f), tp)
            val today = Calendar.getInstance().apply { timeInMillis = now }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
            val cal = Calendar.getInstance().apply { timeInMillis = start }
            for (r in 0 until weeks) for (col in 0 until 7) {
                val x = cw * col
                val y = dp(22f) + cellH() * r
                val key = cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
                val (d, tr) = dayAt(cal.timeInMillis)
                val rect = RectF(x + dp(2f), y + dp(2f), x + cw - dp(2f), y + cellH() - dp(2f))
                p.color = when { key == today -> (ACC and 0x00FFFFFF) or 0x55000000; d != null -> 0x14FFFFFF; tr != null -> 0x08FFFFFF; else -> 0 }
                if (p.color != 0) c.drawRoundRect(rect, dp(8f), dp(8f), p)
                tp.textSize = dp(11f)
                tp.color = if (cal.timeInMillis < now - 86400000L) 0x55FFFFFF else MUTED
                c.drawText(cal.get(Calendar.DAY_OF_MONTH).toString() + if (cal.get(Calendar.DAY_OF_MONTH) == 1) "." + (cal.get(Calendar.MONTH) + 1) else "", x + cw / 2, y + dp(14f), tp)
                if (d != null) {
                    val s = dp(22f)
                    WeatherArt.draw(c, d.code, true, x + (cw - s) / 2, y + dp(18f), s)
                    tp.color = TXT; tp.textSize = dp(11.5f)
                    c.drawText(t(d.max), x + cw / 2, y + dp(52f), tp)
                    tp.color = MUTED; tp.textSize = dp(10.5f)
                    c.drawText(t(d.min), x + cw / 2, y + dp(64f), tp)
                    if (d.precip >= 1) { p.color = RAIN; c.drawCircle(x + cw - dp(9f), y + dp(10f), dp(3f), p) }
                } else if (tr != null) {
                    tp.color = 0xCCF4EFFF.toInt(); tp.textSize = dp(11.5f)
                    c.drawText("~" + t(tr.max), x + cw / 2, y + dp(40f), tp)
                    tp.color = MUTED; tp.textSize = dp(10.5f)
                    c.drawText("~" + t(tr.min), x + cw / 2, y + dp(54f), tp)
                    if (tr.precip >= 1) { p.color = (RAIN and 0x00FFFFFF) or 0x99000000.toInt(); c.drawCircle(x + cw - dp(9f), y + dp(10f), dp(3f), p) }
                }
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
        }
    }

    companion object {
        const val EXTRA_TAB = "com.pixelwidget.WX_TAB"
        private const val REQ_LOC = 31
        private const val REQ_BG = 32
    }
}
