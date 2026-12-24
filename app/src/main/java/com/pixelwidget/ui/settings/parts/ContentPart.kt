package com.pixelwidget.ui.settings.parts

import android.Manifest
import android.os.Build
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.core.Format
import com.pixelwidget.data.calendar.NextAlarm
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.Updater

/** Co pokazuje widget zegara lub panel. */
class ContentPart(host: SettingsHost) : SettingsPart(host) {
    fun showPart(root: LinearLayout) {
        // elementy
        if (host.kind == null || host.kind == WidgetKind.CLOCK || host.kind == WidgetKind.CLOCK_MOCHI) {
        root.addView(switchRow("Zegar 24-godzinny", cfg.use24h) { cfg.use24h = it })
        root.addView(switchRow("Data", cfg.showDate) { cfg.showDate = it })
        root.addView(switchRow("Pełna data (dzień tygodnia i miesiąc)", cfg.dateFull) { cfg.dateFull = it })
        root.addView(switchRow("Pogoda", cfg.showWeather) { cfg.showWeather = it })
        root.addView(switchRow("Prognoza na kolejne godziny", cfg.showForecast) { cfg.showForecast = it })
        root.addView(switchRow("Temperatura w °F", cfg.fahrenheit) { cfg.fahrenheit = it })
        root.addView(switchRow("Bateria telefonu", cfg.showBattery) { cfg.showBattery = it })
        root.addView(switchRow("Baterie akcesoriów (słuchawki, zegarek) pod baterią telefonu", cfg.showBtBattery) { cfg.showBtBattery = it; if (it && !BtBattery.allowed(a) && Build.VERSION.SDK_INT >= 31) ask(Manifest.permission.BLUETOOTH_CONNECT, SettingsHost.REQ_BT) })
        if (cfg.showBtBattery && !BtBattery.allowed(a)) root.addView(button("Zezwól na „Urządzenia w pobliżu”, żeby widzieć słuchawki i zegarek") {
            if (Build.VERSION.SDK_INT >= 31) ask(Manifest.permission.BLUETOOTH_CONNECT, SettingsHost.REQ_BT)
        })
        root.addView(switchRow("Następny budzik", cfg.showAlarm) { cfg.showAlarm = it })
        if (cfg.showAlarm) alarmCheck()?.let { root.addView(it) }
        root.addView(switchRow("Następne wydarzenie z kalendarza", cfg.showEvent) { cfg.showEvent = it })
        root.addView(switchRow("Faza księżyca i wschód/zachód słońca", cfg.showSun) { cfg.showSun = it })
        root.addView(switchRow(if (host.kind == WidgetKind.CLOCK_MOCHI) "Mochi (animowana)" else "Maskotka (nastrój zależy od pory dnia i baterii)", cfg.showMascot) { cfg.showMascot = it })
        root.addView(switchRow("Ozdoby w rogach (motywy pixel)", cfg.showDeco) { cfg.showDeco = it })
        root.addView(switchRow("Trybik ustawień na widgecie", cfg.showGear) { cfg.showGear = it })
        root.addView(switchRow("Ostrzeżenie „deszcz za … min”", cfg.showRain) { cfg.showRain = it })
        root.addView(note("Maskotka i prognoza zmieszczą się razem tylko na większym widgecie. Rozciągnij widget, żeby zobaczyć wszystko."))
        } else {
            root.addView(header("Co pokazywać"))
            root.addView(switchRow("Zegar 24-godzinny", cfg.use24h) { cfg.use24h = it })
            root.addView(switchRow("Pełna data", cfg.dateFull) { cfg.dateFull = it })
            root.addView(switchRow("Ostrzeżenie „deszcz za … min”", cfg.showRain) { cfg.showRain = it })
            root.addView(switchRow("Jakość powietrza (AQI)", cfg.showAir) { cfg.showAir = it })
            root.addView(switchRow("Temperatura w °F", cfg.fahrenheit) { cfg.fahrenheit = it })
            if (host.kind == WidgetKind.PANEL) root.addView(switchRow("Mochi w panelu", cfg.showMascot) { cfg.showMascot = it })
            root.addView(switchRow("Trybik ustawień na widgecie", cfg.showGear) { cfg.showGear = it })
        }

    }

    /**
     * Xiaomi zgłasza budzik „punktami kontrolnymi” (−60 / −15 min) i nie zawsze da się zgadnąć, który to.
     * Jedno dotknięcie właściwej godziny naprawia ją od razu i uczy aplikację na kolejne dni.
     */
    private fun alarmCheck(): View? {
        val (shown, options) = try { NextAlarm.xiaomiChoices(a) } catch (_: Throwable) { null } ?: return null
        if (shown <= 0L) return null
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4), dp(2), 0, dp(8)) }
        box.addView(TextView(a).apply {
            text = "Na widgecie: budzik ${Format.hm(shown)}. Zła godzina? Dotknij prawdziwej:"
            setTextColor(Ui.DIM); textSize = 13f
        })
        box.addView(ui.chipRow(*options.distinct().map { t ->
            ui.chip(Format.hm(t), t == shown) {
                NextAlarm.xiaomiConfirm(a, t)
                Updater.updateAll(a)
                toast("Zapamiętane: ${Format.hm(t)}")
                a.recreate()
            }
        }.toTypedArray()))
        return box
    }
}
