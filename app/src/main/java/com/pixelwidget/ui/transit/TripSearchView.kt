package com.pixelwidget.ui.transit

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.transit.Places
import com.pixelwidget.ui.kit.Ui
import kotlin.math.roundToInt

/** Pole „Skąd → Dokąd”, szybkie cele i wyniki wyszukiwania. */
class TripSearchView(host: TransitActivity) : TransitPart(host) {
    /** Skąd / dokąd. Bez celu — jeden duży przycisk „Dokąd jedziesz?” (jak „Get me somewhere” w Citymapper). */
    fun searchCard() {
        val c = ui.card(10)
        if (to == null) {
            val pill = ui.hbox().apply {
                minimumHeight = host.dp(56); setPadding(host.dp(14), host.dp(10), host.dp(14), host.dp(10))
                background = ui.touchBg(Ui.CARD2, 14)
                setOnClickListener { parts.placePicker.openPick("to") }
            }
            pill.addView(ui.text("🔍", 18f))
            pill.addView(ui.text("Dokąd jedziesz?", 18f, Ui.FG, true).apply { setPadding(host.dp(12), 0, 0, 0) }, ui.weight())
            c.addView(pill)
            val fromTxt = if (from.isMy) "Start: Twoja pozycja" + (fix?.let { " (±${it.accuracy.roundToInt()} m)" } ?: if (locating) " — ustalam…" else "") else "Start: ${from.title}"
            c.addView(ui.link("$fromTxt  · zmień", Ui.DIM) { parts.placePicker.openPick("from") }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL; textSize = 13f; typeface = Typeface.DEFAULT; minHeight = host.dp(40) })
        } else {
            val box = ui.hbox()
            val col = ui.vbox()
            col.addView(parts.placePicker.placeRow("Skąd", from, "🔵") { parts.placePicker.openPick("from") })
            col.addView(ui.divider())
            col.addView(parts.placePicker.placeRow("Dokąd", to, "📍") { parts.placePicker.openPick("to") })
            box.addView(col, ui.weight())
            box.addView(ui.link("⇅", Ui.ACCENT) {
                val t = to ?: return@link
                to = from; from = t; result = null; host.build(); host.maybeSearch()
            }.apply { textSize = 24f; contentDescription = "Zamień start i cel" })
            c.addView(box)
        }
        root.addView(c, ui.lp(12))
    }

    /** Bez celu: Dom, Praca, ulubione i ostatnie cele — jedno dotknięcie. */
    fun quickPicks() {
        val favs = Places.favorites(a)
        val home = favs.firstOrNull { it.label.equals("Dom", true) }
        val work = favs.firstOrNull { it.label.equals("Praca", true) }
        val chips = ArrayList<View>()
        chips += ui.chip("🏠 Dom", false, check = false) { if (home != null) setTo(home) else { pickTarget = "to"; Toaster.show(a, "Wyszukaj adres domu i dotknij ☆ przy wyniku"); host.go("pick") } }
        chips += ui.chip("💼 Praca", false, check = false) { if (work != null) setTo(work) else { pickTarget = "to"; Toaster.show(a, "Wyszukaj adres pracy i dotknij ☆ przy wyniku"); host.go("pick") } }
        for (f in favs.filter { it !== home && it !== work }.take(6)) chips += ui.chip("⭐ ${f.title}", false, check = false) { setTo(f) }
        val seen = HashSet<String>()
        for ((a, b) in Places.recentRoutes(a)) {
            if (favs.any { it.same(b) } || !seen.add(b.title)) continue
            chips += ui.chip("🕘 ${b.title}", false, check = false) { from = a; setTo(b) }
            if (seen.size >= 5) break
        }
        root.addView(ui.chipRow(*chips.toTypedArray()), ui.lp(2))
    }

    private fun setTo(pl: Places.Place) { to = pl; result = null; host.go("plan"); host.maybeSearch() }

    /** Wyniki wyszukiwania pod polem „Dokąd”. */
    fun results(target: Places.Place) {
        val r = result
        when {
            searching -> root.addView(ui.card().apply { addView(ui.text("Szukam połączeń…", 16f, Ui.FG)) }, ui.lp(10))
            resultError != null -> root.addView(errorCard(resultError!!), ui.lp(10))
            r != null && r.journeys.isEmpty() -> {
                val e = ui.card()
                e.addView(ui.text("Brak połączeń z tymi ustawieniami", 16f, Ui.FG, true))
                val fixes = ArrayList<View>()
                if (!opts.trams || !opts.buses) fixes += ui.chip("Tramwaje i autobusy", false) { opts.trams = true; opts.buses = true; host.optsChanged() }
                if (opts.maxTransfers < 3) fixes += ui.chip("Więcej przesiadek", false) { opts.maxTransfers = opts.maxTransfers + 1; host.optsChanged() }
                if (opts.maxWalkM < 1500) fixes += ui.chip("Dłuższe dojście", false) { opts.maxWalkM = if (opts.maxWalkM < 1000) 1000 else 1500; host.optsChanged() }
                if (fixes.isNotEmpty()) { e.addView(ui.hint("Spróbuj poluzować filtry:")); e.addView(ui.chipRow(*fixes.toTypedArray()), ui.lp(6)) }
                root.addView(e, ui.lp(10))
            }
            r != null -> {
                if (r.substituted) root.addView(ui.hint("Rozkład nie obejmuje tego dnia — pokazuję kursy z podobnego dnia.", Ui.ORANGE), ui.lp(6))
                val now = System.currentTimeMillis()
                for ((i, j) in r.journeys.withIndex()) root.addView(parts.journeyView.journeyCard(r, j, i, now), ui.lp(if (i == 0) 10 else 8))
                val more = ui.hbox()
                if (!opts.arriveBy) more.addView(ui.link("Później ›") {
                    val last = r.journeys.maxOfOrNull { r.ms(it.firstRideDep) } ?: return@link
                    opts.timeMs = last + 60_000L; host.optsChanged(save = false)
                })
                more.addView(View(a), ui.weight())
                more.addView(ui.link("Google Maps ›", Ui.DIM) { parts.placePicker.openGoogleMaps(target) })
                root.addView(more, ui.lp(2))
            }
        }
    }

    private fun errorCard(e: String): View {
        val c = ui.card()
        when (e) {
            "nostatic", "nonet" -> { c.addView(ui.text("Wyszukiwarka potrzebuje rozkładu", 16f, Ui.FG, true)); c.addView(parts.departuresView.noNetHint()) }
            "nofix" -> {
                c.addView(ui.text("Nie znam Twojej pozycji", 16f, Ui.FG, true))
                c.addView(ui.hint(locError ?: "Włącz lokalizację albo wybierz przystanek startowy."))
                c.addView(ui.chipRow(
                    ui.chip("📍 Spróbuj ponownie", false) { fix = null; host.maybeSearch() },
                    ui.chip("Wybierz start", false) { parts.placePicker.openPick("from") },
                ), ui.lp(6))
            }
            "far" -> { c.addView(ui.text("Za daleko od przystanków ZTM", 16f, Ui.FG, true)); c.addView(ui.hint("Start albo cel leży ponad 2,5 km od najbliższego przystanku. Spróbuj Google Maps.")) }
            else -> { c.addView(ui.text("Coś poszło nie tak", 16f, Ui.FG, true)); c.addView(ui.hint(e)) }
        }
        return c
    }
}
