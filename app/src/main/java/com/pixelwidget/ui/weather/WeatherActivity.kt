package com.pixelwidget.ui.weather

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.pixelwidget.core.Http
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.WxUi
import com.pixelwidget.data.weather.Locator
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.data.weather.WxDetail
import com.pixelwidget.nav.Extra
import com.pixelwidget.ui.weather.views.WxTheme
import com.pixelwidget.ui.weather.views.WxTheme.BG
import com.pixelwidget.ui.weather.views.WxTheme.CARD
import com.pixelwidget.widget.Updater
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Szczegółowa pogoda (otwierana dotknięciem pogody na widgecie) — układ „najważniejsze na wierzchu”:
 *  1. karta główna: duża temperatura, opis, odczuwalna, max/min, trzy szybkie wskaźniki (opady, wiatr, wilgotność),
 *  2. alerty jako kolorowe „chipy” (deszcz za chwilę, burza, wiatr, mróz, upał, UV, smog),
 *  3. zakładki: „Przegląd” (opady 2 h, 24 godziny w kartach, 10 dni z paskami zakresu, kafelki szczegółów, wykres 48 h),
 *     „Dni” (16 dni, rozwijane szczegóły), „Miesiąc” (kalendarz z trendem),
 *  4. źródła danych.
 */
class WeatherActivity : Activity() {
    val st = WeatherState()
    val parts by lazy { WeatherParts(this) }
    private var detail by st::detail
    private var tab by st::tab
    private var animatedIn by st::animatedIn
    lateinit var cfg: Config
    lateinit var root: LinearLayout
    private lateinit var scroll: ScrollView
    /** Karty, do których można przewinąć po otwarciu z widgetu. */
    var daysView: View? = null
    var monthView: View? = null
    private var swipe: androidx.swiperefreshlayout.widget.SwipeRefreshLayout? = null
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config.load(this)
        tab = (intent?.getIntExtra(Extra.WEATHER_TAB, 0) ?: 0).coerceIn(0, 2)
        try { window.statusBarColor = BG; window.navigationBarColor = BG } catch (_: Throwable) {}
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dpi(16), dpi(12), dpi(16), dpi(28)) }
        scroll = ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; addView(root) }
        // przeciągnięcie w dół = świeża prognoza
        swipe = androidx.swiperefreshlayout.widget.SwipeRefreshLayout(this).apply {
            setColorSchemeColors(WxTheme.accent(cfg)); setProgressBackgroundColorSchemeColor(CARD)
            addView(scroll)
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
    fun refresh(location: Boolean = true, quiet: Boolean = false) {
        val app = applicationContext
        val auto = cfg.autoLocation && Locator.allowed(this)
        loading = true
        if (detail == null) build()
        status(if (location && auto) "Sprawdzam, gdzie jesteś…" else "Pobieranie prognozy…")
        Thread {
            var moved = false
            if (location && auto) {
                val c = Config.load(app)
                moved = try { Locator.update(app, c, true) } catch (_: Throwable) { false }
                if (moved) runOnUiThread { if (!isFinishing) { cfg = Config.load(this); status("Nowe miejsce: ${cfg.city} — pobieram prognozę…") } }
            }
            if (quiet && !moved) {
                runOnUiThread { if (!isFinishing) { loading = false; swipe?.isRefreshing = false; parts.topBar.hideStatus() } }
                return@Thread
            }
            val err = try { WeatherDetailRepo.fetch(app) } catch (e: Throwable) { Http.explain(e) }
            // widgety: ta sama (nowa) lokalizacja
            if (moved) { try { WeatherRepo.fetch(app, Config.load(app)) } catch (_: Throwable) {}; Updater.updateAll(app) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                loading = false
                cfg = Config.load(this)
                WeatherDetailRepo.load(this)?.let { detail = it }
                swipe?.isRefreshing = false
                build()
                if (err != null) status(if (detail == null) "Brak połączenia: $err" else "Pokazuję zapisaną prognozę (brak połączenia)")
            }
        }.start()
    }

    // ---------- lokalizacja ----------

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val ok = grantResults.any { it == android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (requestCode == REQ_LOC && ok) { parts.placeCards.useMyLocation(); if (!Locator.backgroundAllowed(this)) parts.placeCards.askBackground() }
        if (requestCode == REQ_BG && ok) { Locator.startPassive(this); status("Lokalizacja w tle włączona — widgety same zmienią miejsce w trasie") }
    }

    fun status(s: String) = parts.topBar.status(s)

    fun build() {
        root.removeAllViews()
        val d = detail
        val now = System.currentTimeMillis()
        parts.topBar.show(d, now)
        if (d == null || d.hours.isEmpty()) {
            parts.topBar.empty(loading)
            parts.summaryCards.sources()
            return
        }
        parts.summaryCards.hero(d, now)
        for (id in WxUi.cards.visible(this)) section(id, d, now)
        parts.topBar.customizeLink()
        parts.summaryCards.sources()
        if (!animatedIn) { animatedIn = true; slideIn() }
        // widget może otworzyć ekran od razu na dniach (1) albo na miesiącu (2)
        val target = when (tab) { 1 -> daysView; 2 -> monthView; else -> null }
        tab = 0
        if (target != null) scroll.post { scroll.scrollTo(0, max(0, target.top - dpi(12))) }
    }

    private fun section(id: String, d: WxDetail, now: Long) = when (id) {
        "alerts" -> parts.summaryCards.alerts(d, now)
        "advice" -> parts.summaryCards.adviceCard()
        "places" -> parts.placeCards.placesCard()
        "rain" -> parts.hourCards.rainCard(d, now)
        "hours" -> parts.hourCards.hoursCard(d, now)
        "days" -> parts.dayCards.daysCard(d, now)
        "tiles" -> parts.tileCards.tiles(d, now)
        "chart" -> parts.hourCards.chartCard(d, now)
        "month" -> parts.dayCards.month(d, now)
        else -> Unit
    }

    /** Karty wjeżdżają kolejno przy pierwszym otwarciu. */
    private fun slideIn() {
        for (i in 0 until root.childCount) root.getChildAt(i).let { v ->
            v.alpha = 0f; v.translationY = dpi(22).toFloat()
            v.animate().alpha(1f).translationY(0f).setStartDelay(40L * min(i, 10)).setDuration(340L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start()
        }
    }

    private fun dpi(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    companion object {
        const val REQ_LOC = 31
        const val REQ_BG = 32
    }
}
