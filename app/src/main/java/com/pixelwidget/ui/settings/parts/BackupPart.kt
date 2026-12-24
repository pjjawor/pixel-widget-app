package com.pixelwidget.ui.settings.parts

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.view.ViewGroup
import android.widget.LinearLayout
import com.pixelwidget.data.settings.Config
import com.pixelwidget.system.SyncStore

/** Eksport i import ustawień do pliku. */
class BackupPart(host: SettingsHost) : SettingsPart(host) {
    private fun importDialog(j: org.json.JSONObject) {
        val s = SyncStore.summary(j) ?: run { toast("To nie jest plik ustawień Pixel Widget"); return }
        val gs = SyncStore.GROUPS.filter { it.first in s.groups }
        if (gs.isEmpty()) { toast("Plik nie zawiera ustawień"); return }
        val checked = BooleanArray(gs.size) { gs[it].first != "guard" }
        AlertDialog.Builder(a).setTitle("Wczytać z „${s.device}”?")
            .setMultiChoiceItems(gs.map { it.second }.toTypedArray(), checked) { _, w, on -> checked[w] = on }
            .setPositiveButton("Wczytaj") { _, _ ->
                val sel = gs.filterIndexed { i, _ -> checked[i] }.map { it.first }.toSet()
                val n = SyncStore.import(a, j, sel)
                cfg = Config.load(a, host.widgetId)
                toast("Wczytano ustawień: $n z „${s.device}”")
                host.openPage(null)
            }
            .setNegativeButton("Anuluj", null).show()
    }

    fun syncPart(root: LinearLayout) {
        root.addView(ui.explain(
            "Zapisz wszystkie ustawienia do jednego pliku: motywy, wygląd widgetów, przystanki, trasy, ustawienia narzędzi. " +
                "Na nowym telefonie zainstaluj aplikację i wczytaj ten plik — wybierzesz, które grupy przenieść. " +
                "Stan urządzenia (pamięć podręczna, liczniki) nie trafia do pliku."
        ))
        root.addView(ui.header("Co zapisywać"))
        val chips = SyncStore.GROUPS.map { (g, label) -> ui.chip(label, SyncStore.groupOn(a, g)) { SyncStore.setGroup(a, g, !SyncStore.groupOn(a, g)); host.rebuild() } }
        for (ch in chips) root.addView(ch, ui.lp(4, ViewGroup.LayoutParams.WRAP_CONTENT))
        val r = ui.hbox()
        r.addView(ui.button("⬆ Eksportuj", true) {
            try {
                a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                    .putExtra(Intent.EXTRA_TITLE, SyncStore.fileName(a)), SettingsHost.REQ_EXPORT)
            } catch (_: Throwable) {}
        }, ui.weight())
        r.addView(ui.button("⬇ Wczytaj plik") {
            try {
                a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), SettingsHost.REQ_IMPORT)
            } catch (_: Throwable) {}
        }, ui.weight(1f, 8))
        root.addView(r, ui.lp(12))
    }

    fun onSyncResult(req: Int, res: Int, data: Intent?) {
        val uri = data?.data
        if (res != Activity.RESULT_OK || uri == null) return
        when (req) {
            SettingsHost.REQ_EXPORT -> toast(if (SyncStore.writeUri(a, uri)) "Wyeksportowano ustawienia" else "Nie udało się zapisać pliku")
            SettingsHost.REQ_IMPORT -> {
                val j = SyncStore.readUri(a, uri)
                if (j == null) toast("Nie mogę odczytać pliku") else importDialog(j)
            }
        }
    }
}
