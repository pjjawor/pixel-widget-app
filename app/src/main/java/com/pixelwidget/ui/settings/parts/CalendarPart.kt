package com.pixelwidget.ui.settings.parts

import android.Manifest
import android.app.AlertDialog
import android.widget.LinearLayout
import com.pixelwidget.data.DataSource
import com.pixelwidget.data.calendar.Calendars

/** Które kalendarze pokazywać. */
class CalendarPart(host: SettingsHost) : SettingsPart(host) {
    fun calendarSection(root: LinearLayout) {
        if (host.kind?.blocks == true) root.addView(header("Kalendarze"))
        if (!Calendars.allowed(a)) {
            root.addView(button("Zezwól na odczyt kalendarza") { ask(Manifest.permission.READ_CALENDAR, 101) })
            return
        }
        val cals = Calendars.list(a)
        val sel = Calendars.selected(a)
        val google = cals.count { it.provider == "Google" }
        val ms = cals.count { it.provider == "Microsoft" }
        root.addView(note("Wykryte: Google $google, Microsoft $ms. " + if (sel.isEmpty()) "Pokazywane: wszystkie widoczne." else "Pokazywane: ${sel.size} wybrane."))
        root.addView(button("Wybierz kalendarze (Google / Microsoft)…") {
            val labels = cals.map { "${it.provider}: ${it.name}" + if (it.account != it.name) " (${it.account})" else "" }.toTypedArray()
            val checked = BooleanArray(cals.size) { i -> if (sel.isEmpty()) cals[i].visible else cals[i].id in sel }
            AlertDialog.Builder(a).setTitle("Kalendarze na widgetach").setMultiChoiceItems(labels, checked) { _, i, c -> checked[i] = c }
                .setPositiveButton("Zapisz") { _, _ ->
                    Calendars.setSelected(a, cals.filterIndexed { i, _ -> checked[i] }.map { it.id }.toSet())
                    DataSource.resetEventCache()
                    apply()
                }.setNeutralButton("Tylko Google") { _, _ ->
                    Calendars.setSelected(a, cals.filter { it.provider == "Google" }.map { it.id }.toSet()); DataSource.resetEventCache(); apply()
                }.setNegativeButton("Tylko Microsoft") { _, _ ->
                    Calendars.setSelected(a, cals.filter { it.provider == "Microsoft" }.map { it.id }.toSet()); DataSource.resetEventCache(); apply()
                }.show()
        })
        if (ms == 0) root.addView(note("Kalendarz Microsoft/Outlook: w aplikacji Outlook → Ustawienia → konto → Kalendarz → włącz „Synchronizuj kalendarze”. Wtedy pojawi się tutaj."))
    }
}
