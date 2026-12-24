package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.graphics.Color
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.pixelwidget.data.device.BatteryMood
import com.pixelwidget.data.settings.TalkPrefs
import com.pixelwidget.domain.mochi.MochiState
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.nav.Screen
import com.pixelwidget.ui.kit.WardrobeDialog
import com.pixelwidget.widget.WidgetTicker
import com.pixelwidget.widget.render.MochiPhysics

/** Mochi: reakcje, bateria, o czym mówi. */
class MochiPart(host: SettingsHost) : SettingsPart(host) {
    fun talkSection(root: LinearLayout) {
        if (host.kind?.blocks == true) root.addView(header("Mochi mówi"))
        root.addView(switchRow("Mochi mówi w dymku", TalkPrefs.on(a)) { TalkPrefs.setOn(a, it); apply() })
        val evs = listOf(1, 2, 3, 5, 10, 15, 30)
        root.addView(button("Nowy temat co: ${TalkPrefs.every(a)} min") {
            AlertDialog.Builder(a).setTitle("Jak często zmieniać temat")
                .setItems(evs.map { "$it min" }.toTypedArray()) { _, i -> TalkPrefs.setEvery(a, evs[i]); apply() }.show()
        })
        root.addView(note("O czym Mochi mówi (pilne sprawy, jak deszcz za chwilę czy wydarzenie za 5 min, mają pierwszeństwo):"))
        for ((id, label) in TalkPrefs.CATS) root.addView(switchRow(label, TalkPrefs.cat(a, id)) { TalkPrefs.setCat(a, id, it); apply() })
        NewsPart(host).newsSources(root)
        root.addView(button("Sprawdź połączenia i pobierz teraz") { NewsPart(host).checkConnections() })
        root.addView(button("Następny temat Mochi") { MochiTalk.next(a); apply() })
        root.addView(note("Wiadomości z internetu odświeżają się same: ciekawostki co 2 h, „tego dnia” i imieniny raz dziennie, nagłówki co 45 min, kursy NBP co 3 h. Dotknięcie dymka na widgecie = następny temat."))
    }

    fun mochiSection(root: LinearLayout) {
        val st = MochiState.load(a)
        root.addView(header("Mochi"))
        root.addView(note("${st.name}: poziom ${st.level} · pogłaskany ${st.pets}× · nakarmiony ${st.feeds}× · głód ${st.hunger.toInt()}% · ${st.streak} dni z rzędu"))
        root.addView(switchRow("Mochi reaguje na ruch telefonu (przechyl, potrząśnij, odwróć)", MochiPhysics.enabled(a)) {
            MochiPhysics.setEnabled(a, it)
            WidgetTicker.ensureRunning(a)
        })
        root.addView(note("Działa przy włączonym ekranie i trybie niezawodnym. Czujnik ruchu zużywa odrobinę baterii."))
        batterySection(root)
        root.addView(button("Pokój Mochi (zabawa: rzucanie, piłka, głaskanie)") { a.startActivity(Screen.MOCHI_ROOM.intent(a)) })
        root.addView(button("Garderoba i imię…") { WardrobeDialog(a) { apply() }.show() })
        root.addView(button("Nakarm") { MochiState.feed(a); apply() })
    }

    /** Niska bateria: próg i krok reakcji Mochi. */
    private fun batterySection(root: LinearLayout) {
        BatteryMood.load(a)
        var warn = BatteryMood.warn
        var step = BatteryMood.step
        val title = TextView(a).apply { textSize = 15f; setTextColor(Color.WHITE); setPadding(0, dp(14), 0, dp(2)) }
        val info = note("")
        fun refresh() {
            title.text = if (warn <= 0) "Ostrzeganie o baterii: wyłączone" else "Mochi panikuje od $warn% baterii · co $step%"
            info.text = if (warn <= 0) "Przesuń suwak, by włączyć." else {
                val steps = (warn downTo 1 step step).take(6).joinToString(", ") { "$it%" }
                "Nowe ostrzeżenie przy: $steps… Im niżej, tym mocniej. Przy niskiej baterii Mochi nie spaceruje, żeby oszczędzać prąd."
            }
        }
        fun bar(max: Int, v: Int, set: (Int) -> Unit) = SeekBar(a).apply {
            this.max = max; progress = v
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { if (u) { set(p); refresh() } }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { BatteryMood.save(a, warn, step); apply() }
            })
        }
        root.addView(title)
        root.addView(TextView(a).apply { text = "Próg (0 = wyłączone)"; textSize = 13f; setTextColor(Color.parseColor("#B8A9CC")) })
        root.addView(bar(50, warn) { warn = it })
        root.addView(TextView(a).apply { text = "Reaguj co ile procent"; textSize = 13f; setTextColor(Color.parseColor("#B8A9CC")) })
        root.addView(bar(9, step - 1) { step = it + 1 })
        val styles = listOf(
            "calm" to "Spokojnie — smutna minka i dymek, bez biegania",
            "normal" to "Normalnie — krótka panika przy każdym kroku i po włączeniu ekranu, potem spokój",
            "crazy" to "Szaleńczo — panika bez przerwy",
        )
        root.addView(button("Reakcja: " + styles.first { it.first == BatteryMood.style }.second.substringBefore(" —")) {
            AlertDialog.Builder(a).setTitle("Jak Mochi reaguje na niską baterię").setItems(styles.map { it.second }.toTypedArray()) { _, i ->
                BatteryMood.saveStyle(a, styles[i].first); apply()
            }.show()
        })
        root.addView(info)
        refresh()
    }

    fun styleAndCare(root: LinearLayout) { root.addView(mochiStyleRow()); mochiSection(root) }
}
