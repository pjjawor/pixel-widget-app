package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.graphics.Color
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.nav.Screen
import com.pixelwidget.system.AppGuard
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.tiles.Tools

/** Siatka narzędzi i menu pojedynczego narzędzia. */
class ToolsPart(host: SettingsHost) : SettingsPart(host) {
    /** Ustawienia narzędzia otwierane przy samym narzędziu (kontekstowo), z przeglądu — jednym dotknięciem. */
    fun toolSettings(id: String): () -> Unit = {
        Tools.settingsIntent(a, id)?.let { i -> try { a.startActivity(i) } catch (_: Throwable) { toast("Nie udało się otworzyć") } }
    }

    private var toolIcons: Pair<String, Map<String, android.graphics.Bitmap>>? = null

    private fun toolIcon(t: Tools.Tool, size: Int): android.graphics.Bitmap {
        val th = Themes.byId(cfg.themeId)
        val cache = toolIcons?.takeIf { it.first == th.id + size }?.second
            ?: Tools.ALL.associate { it.id to Tools.icon(a, it.id, th, size, false) }.also { toolIcons = (th.id + size) to it }
        return cache[t.id] ?: Tools.icon(a, t.id, th, size, false)
    }

    /** Siatka narzędzi na ekranie głównym: dotknięcie otwiera, przytrzymanie — ustawienia i skróty. */
    fun toolsGrid(top: LinearLayout) {
        top.addView(ui.header("Narzędzia"))
        val cols = 4
        val size = dp(50)
        var row: LinearLayout? = null
        val tools = Tools.ALL.filter { it.hub }
        for ((i, t) in tools.withIndex()) {
            if (i % cols == 0) { row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }; top.addView(row, ui.lp(if (i == 0) 4 else 2)) }
            val cell = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(2), dp(8), dp(2), dp(6))
                background = ui.touchBg(Color.TRANSPARENT, 14)
                contentDescription = t.name
                setOnClickListener { ui.tick(it); openTool(t) }
                setOnLongClickListener { ui.tick(it); toolMenu(t); true }
            }
            val iv = ImageView(a).apply { setImageBitmap(toolIcon(t, size)) }
            cell.addView(iv, LinearLayout.LayoutParams(size, size))
            cell.addView(TextView(a).apply {
                text = t.name; textSize = 12f; setTextColor(Ui.FG); gravity = Gravity.CENTER; maxLines = 2
                setPadding(0, dp(4), 0, 0)
            })
            if (t.beta) cell.addView(TextView(a).apply { text = "eksperymentalne"; textSize = 9.5f; setTextColor(Ui.ACCENT); gravity = Gravity.CENTER; maxLines = 1 })
            row!!.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val rem = tools.size % cols
        if (rem != 0) repeat(cols - rem) { row!!.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f)) }
        top.addView(ui.hint("Przytrzymaj ikonę: ustawienia narzędzia, ikona na ekranie głównym.", Ui.DIM, 12f), ui.lp(2))
    }

    fun openTool(t: Tools.Tool) {
        val i = Tools.intent(a, t.id)
        // narzędzia, które są podstroną ustawień, otwieramy tutaj (bez nowego okna)
        if (i.component?.className == Screen.SETTINGS.className) { host.openPage(i.getStringExtra("open") ?: return); return }
        try { a.startActivity(i.apply { flags = 0 }) } catch (_: Throwable) { toast("Nie udało się otworzyć") }
    }

    fun toolMenu(t: Tools.Tool) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        fun opt(label: String, f: () -> Unit) { opts.add(Pair(label, f)) }
        opt("Otwórz") { openTool(t) }
        val si = Tools.settingsIntent(a, t.id)
        if (si != null && Tools.intent(a, t.id).component?.className != Screen.SETTINGS.className)
            opt("Ustawienia") {
                if (si.component?.className == Screen.SETTINGS.className) host.openPage(si.getStringExtra("open") ?: return@opt)
                else try { a.startActivity(si) } catch (_: Throwable) {}
            }
        opt("Ikona z podpisem na ekranie głównym (polecane)") { addToolWidget(t, true) }
        opt("Ikona bez podpisu") { addToolWidget(t, false) }
        opt("Skrót systemowy na ekranie głównym") { addToolShortcut(t) }
        opt(if (t.id in Tools.favorites(a)) "Usuń z menu ikony aplikacji" else "Dodaj do menu ikony aplikacji (przytrzymanie ikony)") {
            val on = Tools.toggleFavorite(a, t.id)
            toast(if (on) "Przytrzymaj ikonę aplikacji — „${t.name}” jest w menu" else "Usunięto z menu ikony")
        }
        AlertDialog.Builder(a).setTitle(t.name)
            .setItems(opts.map { it.first }.toTypedArray()) { _, w -> opts[w].second() }
            .show()
    }

    private fun addToolWidget(t: Tools.Tool, label: Boolean = true) {
        if (Tools.pinWidget(a, t.id, label)) {
            toast("Potwierdź dodanie — ikona pojawi się na ekranie głównym")
        } else {
            AlertDialog.Builder(a).setTitle("Dodaj ręcznie")
                .setMessage("Ten ekran główny nie pozwala dodać widgetu z aplikacji. Przytrzymaj puste miejsce na ekranie → Widgety → Pixel Widget → „Kafelek”, a potem w jego ustawieniach wybierz akcję „Narzędzie: ${t.name}”.")
                .setPositiveButton("OK", null).show()
        }
    }

    private fun addToolShortcut(t: Tools.Tool) {
        val ok = Tools.pinShortcut(a, t.id)
        val xiaomi = Build.MANUFACTURER.equals("Xiaomi", true) || Build.BRAND.equals("Redmi", true) || Build.BRAND.equals("POCO", true)
        if (ok && !xiaomi) { toast("Potwierdź dodanie skrótu"); return }
        AlertDialog.Builder(a).setTitle(if (ok) "Skrót wysłany" else "Skrót niedostępny")
            .setMessage(
                (if (ok) "Jeśli skrót nie pojawił się na ekranie głównym, " else "") +
                    "na Xiaomi włącz: Uprawnienia aplikacji → Inne uprawnienia → „Skróty na ekranie głównym”. " +
                    "Prostsza i ładniejsza opcja to „Ikona na ekranie głównym” — działa wszędzie i wygląda jak ikona motywu."
            )
            .setPositiveButton("Otwórz uprawnienia") { _, _ ->
                for (i in AppGuard.miuiPermissionIntents(a)) { try { a.startActivity(i); break } catch (_: Throwable) {} }
            }
            .setNeutralButton("Ikona-widget") { _, _ -> addToolWidget(t) }
            .setNegativeButton("Zamknij", null).show()
    }
}
