package com.pixelwidget.ui.settings.parts

import android.app.Activity
import android.content.pm.PackageManager
import android.view.View
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.ui.kit.Form

/** To, czego części ustawień potrzebują od ekranu, na którym są. */
interface SettingsHost {
    val activity: Activity
    /** edytowane ustawienia (widgetu [widgetId] albo domyślne, gdy 0) */
    var cfg: Config
    val widgetId: Int
    val kind: WidgetKind?
    val page: String?
    /** zapisz [cfg], odśwież podgląd i widgety */
    fun changed()
    /** narysuj ekran od nowa */
    fun rebuild()
    /** podstrona ustawień ogólnych; null = przegląd */
    fun openPage(id: String?)

    companion object {
        const val REQ_FONT = 101; const val REQ_CAL = 102; const val REQ_NOTIF = 103; const val REQ_LOC = 104; const val REQ_STEPS = 105
        const val REQ_BT = 106; const val REQ_EXPORT = 108; const val REQ_IMPORT = 109; const val REQ_BGLOC = 110
    }
}

/** Część ekranu ustawień (jeden temat). */
abstract class SettingsPart(protected val host: SettingsHost) : Form(host.activity, host::changed) {
    protected var cfg: Config
        get() = host.cfg
        set(v) { host.cfg = v }

    /** Zapisz i narysuj ekran od nowa (zmiana, która wpływa na widoczne pozycje). */
    protected fun apply() { host.changed(); host.rebuild() }

    protected fun granted(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    protected fun ask(permission: String, request: Int) = a.requestPermissions(arrayOf(permission), request)

    /** Mochi: słodka, gotycka albo według motywu. */
    protected fun mochiStyleRow(): View {
        val opts = listOf("theme" to "Wygląd Mochi: wg motywu", "sweet" to "Wygląd Mochi: słodki", "goth" to "Wygląd Mochi: gotycki (skrzydełka, kieł)")
        return dropdown(opts.map { it.second }, opts.indexOfFirst { it.first == cfg.mochiStyle }) { cfg.mochiStyle = opts[it].first; host.changed() }
    }
}
