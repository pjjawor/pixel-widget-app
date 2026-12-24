package com.pixelwidget.ui.transit

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.pixelwidget.core.Format
import com.pixelwidget.core.GeoFix
import com.pixelwidget.core.Toaster
import com.pixelwidget.data.transit.DepartureBoard
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.Places
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.TransitNet
import com.pixelwidget.ui.kit.Ui
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Odjazdy w pobliżu i z moich przystanków. */
class DeparturesView(host: TransitActivity) : TransitPart(host) {
    /** Odjazdy w pobliżu: każda linia i kierunek raz, z najbliższym odjazdem, na który zdążysz dojść. */
    fun nearbySection() {
        val head = ui.hbox().apply { gravity = Gravity.BOTTOM }
        head.addView(ui.header("W pobliżu"), ui.weight())
        val net = Timetable.networkInMemory()
        if (net != null && fix != null) head.addView(ui.link("Przystanki ›", Ui.DIM) { host.go("stops") })
        if (GeoFix.allowed(a)) head.addView(ui.link(if (locating) "Szukam…" else "↻", Ui.ACCENT) { if (!locating) host.locate(true) }.apply { if (!locating) textSize = 20f; contentDescription = "Odśwież pozycję" })
        root.addView(head, ui.lp(6))
        nearAnchor = head
        val c = ui.card(10)
        val model = depModel
        if (model == null || model.key != host.depKey() || System.currentTimeMillis() - model.at > 10_000L) host.computeDep()
        val rows = model?.nearRows
        when {
            !GeoFix.allowed(a) -> {
                c.addView(ui.hint("Pokażę linie odjeżdżające z najbliższych przystanków — z czasem dojścia. Pozycja jest sprawdzana tylko na tym ekranie."))
                c.addView(ui.button("Pokaż odjazdy w pobliżu", true) { host.askLocation() }, ui.lp(10))
            }
            net == null -> c.addView(noNetHint())
            fix == null -> c.addView(ui.hint(if (locating) "Ustalam Twoją pozycję…" else locError ?: "Brak pozycji — dotknij ↻."))
            rows == null -> c.addView(ui.hint("Szukam odjazdów…"))
            rows.isEmpty() -> c.addView(ui.hint("W promieniu 800 m nic nie odjeżdża w ciągu 1,5 godziny."))
            else -> {
                val now = System.currentTimeMillis()
                val shown = if (nearAll) rows else rows.take(8)
                for ((i, r) in shown.withIndex()) {
                    if (i > 0) c.addView(ui.divider())
                    c.addView(lineRowView(net, r, now, showStop = true))
                }
                if (rows.size > 8) c.addView(ui.link(if (nearAll) "▴ Mniej" else "▾ Wszystkie linie (${rows.size})", Ui.DIM) { nearAll = !nearAll; host.build() }
                    .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
                val f = fix!!
                val age = (now - f.time) / 60_000L
                c.addView(ui.hint("Czas dojścia wg Twojego tempa (${"%.1f".format(opts.paceKmh).replace('.', ',')} km/h). Pomijam odjazdy, na które nie zdążysz. Pozycja ±${f.accuracy.roundToInt()} m" + (if (age >= 1) ", sprzed $age min." else "."), Ui.DIM, 12f))
            }
        }
        root.addView(c)
    }

    /**
     * Wiersz linii: znaczek, kierunek, skąd (i ile dojścia), po prawej duże „za ile” i kolejne odjazdy.
     * Dotknięcie — ten kurs z pojazdem na żywo.
     */
    private fun lineRowView(net: TransitNet, r: DepartureBoard.LineRow, now: Long, showStop: Boolean): View {
        val d = r.main
        val ok = r.first >= 0
        val row = ui.hbox().apply {
            minimumHeight = host.dp(60); setPadding(host.dp(2), host.dp(8), host.dp(2), host.dp(8)); background = ui.touchBg(Color.TRANSPARENT, 10)
            setOnClickListener { parts.rideView.openRide(net, d) }
            contentDescription = "Linia ${r.line} w kierunku ${r.head}"
        }
        row.addView(ui.lineBadge(r.line, r.color, r.tram, 16f))
        val mid = ui.vbox().apply { setPadding(host.dp(12), 0, host.dp(8), 0) }
        mid.addView(ui.text(r.head, 16f, if (d.canceled) Ui.DIM else Ui.FG, true, 1))
        val sub = ArrayList<String>()
        if (showStop) sub += "🚶 ${r.walkMin} min · " + r.stop
        net.stopCode[d.stop].takeIf { it.isNotEmpty() && !showStop }?.let { sub += "słupek $it" }
        if (d.canceled) sub += "odwołany"
        if (!ok) sub += "nie zdążysz dojść"
        if (sub.isNotEmpty()) mid.addView(ui.text(sub.joinToString(" · "), 13f, if (!ok) Ui.ORANGE else Ui.DIM, lines = 1))
        row.addView(mid, ui.weight())
        val right = ui.vbox().apply { gravity = Gravity.END }
        right.addView(ui.text(host.waitText(d.time, now), 20f, if (!ok) Ui.DIM else if (d.live) Ui.GREEN else Ui.FG, true).apply {
            gravity = Gravity.END; host.countdown(this, d.time)
        })
        val next = r.deps.drop((if (ok) r.first else 0) + 1).take(2)
        val small = ArrayList<String>()
        delayShort(d)?.let { small += it }
        if (next.isNotEmpty()) {
            val mins = next.map { ((it.time - now) / 60_000L).toInt() }
            small += "potem " + if (mins.all { it < 60 }) mins.joinToString(", ") + " min" else next.joinToString(", ") { n -> shortWait(n.time, now) }
        }
        if (small.isNotEmpty()) right.addView(ui.text(small.joinToString(" · "), 12f, if (d.live && (d.delay ?: 0) >= 90) Ui.ORANGE else Ui.DIM, lines = 1).apply {
            gravity = Gravity.END; maxWidth = host.dp(150)
        })
        row.addView(right)
        return row
    }

    /** „+3 min” / „o czasie” dla danych na żywo (null — rozkład). */
    private fun delayShort(d: Planner.NetDep): String? {
        if (!d.live || d.delay == null) return null
        val m = Math.round(d.delay / 60f)
        return when { Math.abs(d.delay) < 45 -> "o czasie"; m > 0 -> "+$m min"; else -> "$m min" }
    }

    /** Krótko: „7” (minuty) w ciągu godziny, dalej godzina. */
    private fun shortWait(t: Long, now: Long): String {
        val m = ((t - now) / 60_000L).toInt()
        return if (m < 60) "${maxOf(0, m)} min" else Format.hm(t)
    }

    /** Moje przystanki: te same wiersze linii, bez dojścia. */
    fun myStopsSection() {
        val gs = MyStops.all(a)
        val model = depModel
        val head = ui.hbox().apply { gravity = Gravity.BOTTOM }
        head.addView(ui.header("Moje przystanki"), ui.weight())
        head.addView(ui.link("+ Dodaj", Ui.ACCENT) { host.go("add") })
        root.addView(head, ui.lp(6))
        if (gs.isEmpty()) {
            root.addView(ui.card().apply { addView(ui.hint("Dodaj przystanki, z których jeździsz najczęściej — odjazdy zobaczysz tutaj i w widgecie Odjazdy.")) })
            return
        }
        val net = Timetable.networkInMemory()
        val now = System.currentTimeMillis()
        for ((gi, g) in gs.withIndex()) {
            val c = ui.card(10)
            val h = ui.hbox()
            h.addView(ui.text(g.name, 17f, Ui.ACCENT, true, 1).apply {
                minHeight = host.dp(40); gravity = Gravity.CENTER_VERTICAL
                setOnClickListener {
                    val ids = net?.let { n -> g.stopIds.map { n.stopIndex(it) }.filter { it >= 0 } } ?: emptyList()
                    if (ids.isNotEmpty()) parts.stopView.openStop(g.name, ids) else Toaster.show(a, "Rozkład jeszcze się wczytuje…")
                }
            }, ui.weight())
            h.addView(ui.link("Rozkład", Ui.DIM) {
                val ids = net?.let { n -> g.stopIds.map { n.stopIndex(it) }.filter { it >= 0 } } ?: emptyList()
                if (ids.isNotEmpty()) parts.stopView.openStop(g.name, ids) else Toaster.show(a, "Rozkład jeszcze się wczytuje…")
            })
            h.addView(ui.link("⋮", Ui.DIM) { parts.stopEditor.editGroup(gi) }.apply { textSize = 20f; contentDescription = "Edytuj przystanek" })
            c.addView(h)
            val rows = model?.mine?.firstOrNull { it.first.name == g.name }?.second
            val old = model?.groups?.firstOrNull { it.first.name == g.name }?.second
            when {
                model == null -> c.addView(ui.hint("Wczytuję odjazdy…"))
                net != null && rows != null -> {
                    if (rows.isEmpty()) c.addView(ui.hint("Brak odjazdów w najbliższych 2,5 godzinach."))
                    for ((i, r) in rows.withIndex()) { if (i > 0) c.addView(ui.divider()); c.addView(lineRowView(net, r, now, showStop = false)) }
                }
                old != null -> {
                    if (old.isEmpty()) c.addView(ui.hint(if (!model.hasIndex) "Brak indeksu rozkładu — pobierz rozkład." else "Brak odjazdów w najbliższych 2 godzinach."))
                    for (d in old) c.addView(parts.stopView.depRow(d, now, model.subs[d] ?: ""))
                }
                else -> c.addView(ui.hint("Wczytuję odjazdy…"))
            }
            root.addView(c, ui.lp(8))
        }
    }

    /** Przystanki w pobliżu (do rozkładów): nazwa, dojście, linie. */
    fun buildStops() {
        root.addView(ui.link("‹ Wróć") { host.go("plan") }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        root.addView(ui.title("Przystanki w pobliżu"))
        val net = Timetable.networkInMemory() ?: run { root.addView(noNetHint()); return }
        val near = depModel?.near
        if (near == null) { host.computeDep(); root.addView(ui.hint("Szukam…")); return }
        root.addView(ui.hint("Dotknij przystanku — odjazdy wszystkich linii i pełny rozkład."), ui.lp(2))
        val c = ui.card(8)
        if (near.isEmpty()) c.addView(ui.hint("W promieniu 800 m nie ma przystanków ZTM."))
        for ((i, g) in near.withIndex()) {
            if (i > 0) c.addView(ui.divider())
            val r = ui.hbox().apply {
                minimumHeight = host.dp(64); setPadding(host.dp(4), host.dp(8), host.dp(4), host.dp(8)); background = ui.touchBg(Color.TRANSPARENT, 10)
                setOnClickListener { parts.stopView.openStop(g.name, g.ids) }
            }
            val walk = ceil(Planner.walkSec(g.m, opts.walkSpeed) / 60.0).toInt().coerceAtLeast(1)
            val mid = ui.vbox()
            mid.addView(ui.text(g.name, 16f, Ui.FG, true, 1))
            mid.addView(ui.text("🚶 $walk min · ${Format.km(g.m)}", 13f, Ui.DIM))
            val badges = ui.hbox().apply { setPadding(0, host.dp(4), 0, 0) }
            for (ld in Planner.linesAt(net, g.ids).distinctBy { it.line }.take(9)) badges.addView(ui.lineBadge(ld.line, ld.color, ld.tram, 12f), LinearLayout.LayoutParams(-2, -2).apply { rightMargin = host.dp(4) })
            mid.addView(badges)
            r.addView(mid, ui.weight())
            r.addView(ui.link("⋯", Ui.DIM) { stopActions(g.name, g.ids) }.apply { textSize = 22f; contentDescription = "Więcej opcji" })
            c.addView(r)
        }
        root.addView(c, ui.lp(10))
    }

    fun noNetHint(): View {
        val b = ui.vbox()
        when {
            !Timetable.isDownloaded(a) -> {
                b.addView(ui.hint("Potrzebny jest rozkład ZTM (pobierany raz, ok. 11 MB; potem działa bez internetu)."))
                b.addView(ui.button("Pobierz rozkład", true) { MyStops.usePlanner(a); parts.stopEditor.downloadStatic { host.loadNet(); host.build() } }, ui.lp(8))
            }
            netLoading || Timetable.hasNetwork(a) -> b.addView(ui.hint("Wczytuję rozkład…"))
            else -> {
                b.addView(ui.hint("Raz trzeba przygotować sieć połączeń z pobranego rozkładu (ok. pół minuty)."))
                b.addView(ui.button("Przygotuj teraz", true) { MyStops.usePlanner(a); parts.stopEditor.rebuildIndex { host.loadNet(); host.build() } }, ui.lp(8))
            }
        }
        return b
    }

    private fun stopActions(name: String, ids: List<Int>) {
        val net = Timetable.networkInMemory() ?: return
        val lat = ids.map { net.lat[it] }.average(); val lon = ids.map { net.lon[it] }.average()
        val pl = Places.Place(Places.STOP, name, "przystanek", lat, lon)
        AlertDialog.Builder(a).setTitle(name).setItems(arrayOf("Trasa stąd", "Trasa tutaj", "Dodaj do moich przystanków", "Pokaż na mapie", "Rozkład przystanku")) { _, w ->
            when (w) {
                4 -> parts.stopView.openStop(name, ids)
                0 -> { from = pl; result = null; host.go("plan"); host.maybeSearch() }
                1 -> { to = pl; if (from.same(pl)) from = Places.Place.my(); result = null; host.go("plan"); host.maybeSearch() }
                2 -> parts.stopEditor.pickPlatforms(name, Timetable.stops(a).values.filter { it.name == name }.sortedBy { it.code })
                3 -> parts.placePicker.openUri("geo:$lat,$lon?q=$lat,$lon(${Uri.encode(name)})")
            }
        }.show()
    }
}
