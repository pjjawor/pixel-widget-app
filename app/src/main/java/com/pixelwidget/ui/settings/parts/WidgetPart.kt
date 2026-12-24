package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.domain.mochi.MochiState
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Nav
import com.pixelwidget.nav.Screen
import com.pixelwidget.ui.kit.AppPicker
import com.pixelwidget.widget.Actions
import com.pixelwidget.widget.render.ClockMochi
import com.pixelwidget.widget.render.MochiPhysics
import com.pixelwidget.widget.render.MochiWalk

/** Ustawienia zależne od rodzaju edytowanego widgetu. */
class WidgetPart(host: SettingsHost) : SettingsPart(host) {
    /** Ekran główny aplikacji: lista dodanych widgetów i jak dodać kolejne. */
    fun homeSection(root: LinearLayout) {
        val list = Widgets.all(a)
        if (list.isEmpty()) root.addView(note("Nie dodano jeszcze żadnego widgetu."))
        for ((id, k) in list) {
            root.addView(button("Edytuj: ${k.title} (#$id) — ${Themes.byId(Config.load(a, id).themeId).name}") {
                a.startActivity(Nav.widgetSettings(a, id))
            })
        }
        root.addView(note(
            "Dodawanie: przytrzymaj puste miejsce na ekranie głównym → Widżety → Pixel Widget. Do wyboru: Zegar, Panel z Mochi " +
                "(duży, na cały ekran), Mochi (2×2) i Pogoda. Panel najlepiej wygląda na osobnym ekranie w rozmiarze 4×5 lub 4×6."
        ))
        root.addView(note(
            "Ekran po lewej z wiadomościami i reklamami (Xiaomi) wyłączysz tak: przytrzymaj puste miejsce na ekranie głównym → " +
                "Ustawienia (albo „Ustawienia ekranu głównego”) → wyłącz „Ekran po lewej” / „Kanał Google” / „App Vault”. " +
                "Potem przesuń pierwszą stronę w prawo, dodaj nową stronę z lewej i połóż na niej Panel z Mochi."
        ))

    }

    /** Ustawienia, które ma tylko dany rodzaj widgetu. */
    fun kindSections(root: LinearLayout) {
        when (host.kind) {
            WidgetKind.CLOCK, WidgetKind.CLOCK_MOCHI, null -> {
                root.addView(actionRow("Dotknięcie zegara", cfg.tapClock) { cfg.tapClock = it })
                root.addView(actionRow("Dotknięcie temperatury (prawa górna część)", cfg.tapWeather) { cfg.tapWeather = it })
                root.addView(actionRow("Dotknięcie reszty strony z pogodą", cfg.tapOther) { cfg.tapOther = it })
                root.addView(note("Wygodnie dla kciuka: ustaw na obu stronach „Aplikacja zegara”, wtedy budziki otworzysz z dowolnego miejsca widgetu."))
            }
            WidgetKind.MOCHI -> {
                root.addView(header("Mochi"))
                root.addView(mochiStyleRow())
                root.addView(actionRow("Dotknięcie Mochi", cfg.tapOther) { cfg.tapOther = it })
                root.addView(note("Miska w prawym dolnym rogu = karmienie. Mochi reaguje na porę dnia, pogodę, baterię, muzykę, wydarzenia i święta."))
                root.addView(button("Nakarm Mochi") { MochiState.feed(a); host.changed() })
            }
            WidgetKind.WEATHER -> {
                root.addView(header("Dotyk"))
                root.addView(actionRow("Dotknięcie widgetu", cfg.tapWeather) { cfg.tapWeather = it })
            }
            else -> blockSections(root)
        }
    }

    /** Ustawienia widgetów z klocków: układ, styl kart, kafelki, Mochi, kalendarze, zadania. */
    private fun blockSections(root: LinearLayout) {
        val k = host.kind ?: return
        val blocks = Layouts.load(a, host.widgetId, k)
        val types = blocks.map { it.type }.toSet()
        root.addView(header("Układ"))
        root.addView(button("Edytuj układ (przeciągaj klocki)") {
            a.startActivity(Screen.LAYOUT_EDITOR.intent(a).putExtra(Extra.LAYOUT_ID, host.widgetId))
        })
        root.addView(button("Wczytaj gotowy układ…") { pickPreset(k) })
        root.addView(note("Klocki: " + blocks.joinToString(", ") { it.type.title }))
        root.addView(header("Wygląd kart"))
        cardStyle(root)
        root.addView(header("Dotyk"))
        if (BlockType.CLOCK in types) root.addView(actionRow("Dotknięcie zegara", cfg.tapClock) { cfg.tapClock = it })
        root.addView(actionRow("Dotknięcie pogody", cfg.tapWeather) { cfg.tapWeather = it })
        if (BlockType.TILES in types) TilesPart(host).tilesSection(root)
        if (BlockType.MOCHI in types) MochiPart(host).styleAndCare(root)
        if (BlockType.AGENDA in types || BlockType.WEEK in types) CalendarPart(host).calendarSection(root)
        if (BlockType.TASKS in types || BlockType.NOTES in types) TasksPart(host).tasksSection(root)
        if (BlockType.BATTERY in types) BluetoothPart(host).bluetoothSection(root)
    }

    /** Zegar z Mochi: gdzie Mochi, ile miejsca, jaki dymek, co robi dotknięcie. */
    /** Układ zegara: gotowe układy jednym dotknięciem i położenie każdej części osobno. */
    fun layoutPart(root: LinearLayout, mochi: Boolean) {
        if (mochi) {
            root.addView(note("Gotowe układy — dotknij, a podgląd u góry od razu się zmieni:"))
            for (p in ClockMochi.PRESETS) {
                root.addView(button(p.name) { p.apply(cfg); host.changed(); host.rebuild() })
            }
            root.addView(header("Albo ustaw każdą część osobno"))
            root.addView(pick("Mochi i dymek", ClockMochi.POSITIONS, cfg.mochiPos) { cfg.mochiPos = it })
            root.addView(seekRow("Miejsce na Mochi i dymek", 18, 55, cfg.mochiSize, { "${it}% widgetu" }) { cfg.mochiSize = it })
        }
        // zwykły zegar ma strefy dotyku na lewej i prawej połowie, więc tylko „obok”
        val wxPos = listOf("right" to "Z prawej strony zegara", "left" to "Z lewej strony zegara") +
            (if (mochi) listOf("below" to "Pod zegarem", "above" to "Nad zegarem") else emptyList())
        if (!mochi) cfg.stack = ""
        val curWx = if (cfg.stack.isNotEmpty()) cfg.stack else if (cfg.clockRight) "left" else "right"
        root.addView(pick("Pogoda", wxPos, curWx) { v ->
            when (v) {
                "right" -> { cfg.stack = ""; cfg.clockRight = false }
                "left" -> { cfg.stack = ""; cfg.clockRight = true }
                else -> cfg.stack = v
            }
        })
        root.addView(pick("Zegar w pionie", ClockMochi.ALIGNS, cfg.clockAlign) { cfg.clockAlign = it })
        root.addView(seekRow("Rozmiar zegara", 60, 130, cfg.clockScale, { "${it}%" }) { cfg.clockScale = it })
        root.addView(note("Pogoda pod albo nad zegarem działa na wysokim widgecie (od ok. 4×3); na płaskim zostaje obok zegara, żeby godzina nie była malutka. " +
            "Więcej elementów (bateria, budzik, wydarzenie, wschód słońca) włączysz w „Co pokazywać”. Wysokość podglądu zmienisz przyciskiem „Rozmiar ▾” pod nim."))
    }

    fun clockMochiPart(root: LinearLayout) {
        root.addView(pick("Dymek", ClockMochi.BUBBLES, cfg.bubbleStyle) { cfg.bubbleStyle = it })
        root.addView(seekRow("Wielkość tekstu w dymku", 70, 160, cfg.uiScale, { "${it}%" }) { cfg.uiScale = it })
        root.addView(actionRow("Dotknięcie Mochi", cfg.tapMochi) { cfg.tapMochi = it })
        root.addView(pick("Dotknięcie dymka", listOf("open" to "pełna treść, źródło i historia", "next" to "następny temat", "link" to "od razu oryginalny artykuł / wiadomość"), cfg.tapBubble) { cfg.tapBubble = it })
        root.addView(switchRow("Mochi spaceruje po widgecie", MochiWalk.enabled(a)) { MochiWalk.setEnabled(a, it) })
        root.addView(switchRow("Mochi reaguje na ruch telefonu (przechyl, potrząśnij, odwróć)", MochiPhysics.enabled(a)) { MochiPhysics.setEnabled(a, it) })
        root.addView(note("Dotknij dymka, żeby przeczytać całość ze źródłem (znaczek › w rogu dymka). Na wyższym widgecie (np. 4×3) w dymku mieści się więcej tekstu."))
    }

    /** Wiersz wyboru akcji dotknięcia (lista + dowolna aplikacja). */
    private fun actionRow(t: String, value: String, onPick: (String) -> Unit): View =
        button("$t: ${Actions.label(a, value)}") {
            val labels = TapAction.CHOICES.map { it.second } + "Inna aplikacja…"
            AlertDialog.Builder(a).setTitle(t).setItems(labels.toTypedArray()) { _, i ->
                if (i < TapAction.CHOICES.size) { onPick(TapAction.CHOICES[i].first); host.changed(); host.rebuild() }
                else AppPicker.show(a, t) { pkg, _ -> onPick("app:$pkg"); host.changed(); host.rebuild() }
            }.show()
        }

    private fun pickPreset(kind: WidgetKind) {
        val ps = Layouts.PRESETS
        AlertDialog.Builder(a).setTitle("Gotowy układ")
            .setItems(ps.map { it.title + "  (" + it.blocks.joinToString(", ") { b -> b.type.title.substringBefore(' ') } + ")" }.toTypedArray()) { _, i ->
                Layouts.save(a, host.widgetId, ps[i].blocks.map { it.copy() })
                apply()
            }.show()
    }

    private fun cardStyle(root: LinearLayout) {
        val opts = listOf("auto" to "wg motywu", "glass" to "szkło", "solid" to "pełne", "outline" to "obrys", "none" to "bez kart")
        root.addView(button("Karty: " + (opts.firstOrNull { it.first == cfg.cardStyle }?.second ?: cfg.cardStyle)) {
            AlertDialog.Builder(a).setTitle("Styl kart").setItems(opts.map { it.second }.toTypedArray()) { _, i ->
                cfg.cardStyle = opts[i].first; apply()
            }.show()
        })
        root.addView(note("Zaokrąglenie rogów (motywy gładkie)"))
        root.addView(SeekBar(a).apply {
            max = 3; progress = cfg.radius
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { if (u) cfg.radius = p }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { apply() }
            })
        })
    }

    /** Wybór z listy; po zmianie ekran rysuje się od nowa (nowe opcje mogą się pojawić). */
    private fun pick(t: String, opts: List<Pair<String, String>>, cur: String, set: (String) -> Unit) = choice(t, opts, cur) { set(it); apply() }
}
