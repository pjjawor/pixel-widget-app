package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.ssh.SshStore
import com.pixelwidget.nav.Screen
import com.pixelwidget.ui.kit.AppPicker
import com.pixelwidget.widget.render.Icons
import com.pixelwidget.widget.tiles.Tile
import com.pixelwidget.widget.tiles.Tiles
import com.pixelwidget.widget.tiles.Tools

/** Kafelki skrótów: ikona, akcja, podpis, kolor. */
class TilesPart(host: SettingsHost) : SettingsPart(host) {
    fun tilesSection(root: LinearLayout) {
        if (host.kind?.blocks == true) root.addView(header("Kafelki skrótów"))
        root.addView(note("Każdy kafelek: ikona (pixel art, Material albo ikona aplikacji), co otwiera (aplikacja, strona, numer, ustawienia, Mochi…), podpis i kolor. Kolejność = kolejność na widgecie."))
        val tiles = Tiles.load(a, host.widgetId)
        val cfg = Config.load(a, host.widgetId)
        for ((i, t) in tiles.withIndex()) {
            val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val iv = ImageView(a)
            iv.setImageBitmap(Icons.render(a, t.icon, dp(32), if (t.color != 0) Color.WHITE else cfg.accentColor, 0xFF1A1420.toInt(), true,
                if (t.icon == "app") Tiles.appIcon(a, t.action) else null, cfg))
            iv.background = GradientDrawable().apply { setColor(if (t.color != 0) t.color else 0x33FFFFFF); cornerRadius = dp(6).toFloat() }
            row.addView(iv, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(8) })
            row.addView(button("${i + 1}. ${t.label.ifBlank { "(bez podpisu)" }} → ${Tiles.describe(a, t.action)}") { editTile(tiles, i) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            root.addView(row)
        }
        root.addView(button("+ Dodaj kafelek") {
            tiles.add(Tile("mi:star", "none", "Nowy"))
            Tiles.save(a, host.widgetId, tiles)
            editTile(tiles, tiles.size - 1)
        })
    }

    private val SWATCHES = intArrayOf(0, 0xFFFF5FA2.toInt(), 0xFFB45AFF.toInt(), 0xFF5B8CFF.toInt(), 0xFF2FBF71.toInt(),
        0xFFFFC043.toInt(), 0xFFFF6B4A.toInt(), 0xFF2A2140.toInt(), 0xFF111111.toInt(), 0xFFF4EFFF.toInt())

    fun editTile(tiles: MutableList<Tile>, index: Int) {
        val t = tiles[index]
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val preview = ImageView(a)
        val cfg = Config.load(a, host.widgetId)
        fun refresh() {
            preview.setImageBitmap(Icons.render(a, t.icon, dp(48), if (t.color != 0) Color.WHITE else cfg.accentColor, 0xFF1A1420.toInt(), true,
                if (t.icon == "app") Tiles.appIcon(a, t.action) else null, cfg))
            preview.background = GradientDrawable().apply { setColor(if (t.color != 0) t.color else 0x33FFFFFF); cornerRadius = dp(10).toFloat() }
        }
        refresh()
        box.addView(preview, LinearLayout.LayoutParams(dp(64), dp(64)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(8) })
        val actBtn = button("Co otwiera: " + Tiles.describe(a, t.action)) {}
        actBtn.setOnClickListener { pickAction(t) { actBtn.text = "Co otwiera: " + Tiles.describe(a, t.action); if (t.label.isBlank()) t.label = Tiles.describe(a, t.action).take(14); refresh() } }
        box.addView(actBtn)
        box.addView(button("Ikona…") { pickIcon(t) { refresh() } })
        val label = EditText(a).apply { setText(t.label); hint = "Podpis"; setSingleLine() }
        label.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) { t.label = e.toString() }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        box.addView(label)
        box.addView(switchRow("Pokazuj podpis", t.showLabel) { t.showLabel = it })
        box.addView(note("Kolor kafelka"))
        val colors = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        for (c in SWATCHES) {
            colors.addView(View(a).apply {
                background = GradientDrawable().apply {
                    setColor(if (c == 0) 0x22FFFFFF else c); cornerRadius = dp(6).toFloat(); setStroke(dp(1), Color.WHITE)
                }
                setOnClickListener { t.color = c; refresh() }
            }, LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(5) })
        }
        box.addView(colors)
        val moves = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        var dlg: AlertDialog? = null
        moves.addView(button("◀") { if (index > 0) { tiles.add(index - 1, tiles.removeAt(index)); Tiles.save(a, host.widgetId, tiles); dlg?.dismiss(); apply() } }, LinearLayout.LayoutParams(0, -2, 1f))
        moves.addView(button("▶") { if (index < tiles.size - 1) { tiles.add(index + 1, tiles.removeAt(index)); Tiles.save(a, host.widgetId, tiles); dlg?.dismiss(); apply() } }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        moves.addView(button("Usuń") { tiles.removeAt(index); Tiles.save(a, host.widgetId, tiles); dlg?.dismiss(); apply() }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        box.addView(moves)
        dlg = AlertDialog.Builder(a).setTitle("Kafelek ${index + 1}").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("Zapisz") { _, _ -> Tiles.save(a, host.widgetId, tiles); apply() }
            .setNegativeButton("Anuluj", null).show()
    }

    private fun pickAction(t: Tile, done: () -> Unit) {
        val types = Tiles.ACTION_TYPES
        AlertDialog.Builder(a).setTitle("Co ma otwierać?").setItems(types.map { it.second }.toTypedArray()) { _, i ->
            when (val ty = types[i].first) {
                "app" -> AppPicker.show(a, "Aplikacja") { pkg, name -> t.action = "app:$pkg"; t.icon = "app"; t.label = name.take(14); done() }
                "url" -> input("Adres strony", "https://…", t.action.substringAfter("url:", ""), ) { v -> t.action = "url:$v"; if (t.icon == "app") t.icon = "mi:public"; done() }
                "tel" -> input("Numer telefonu", "+48 …", t.action.substringAfter("tel:", "")) { v -> t.action = "tel:$v"; if (t.icon == "app") t.icon = "mi:call"; done() }
                "sms" -> input("Numer do SMS", "+48 …", t.action.substringAfter("sms:", "")) { v -> t.action = "sms:$v"; if (t.icon == "app") t.icon = "mi:sms"; done() }
                "maps" -> input("Miejsce / adres", "np. Dom, ul. …", t.action.substringAfter("maps:", "")) { v -> t.action = "maps:$v"; if (t.icon == "app") t.icon = "mi:navigation"; done() }
                "uri" -> input("Link lub intent", "spotify:playlist:… albo https://…", t.action.substringAfter("uri:", "")) { v -> t.action = "uri:$v"; done() }
                "settings" -> AlertDialog.Builder(a).setTitle("Ustawienia").setItems(Tiles.SETTINGS.map { it.second }.toTypedArray()) { _, j ->
                    t.action = "settings:" + Tiles.SETTINGS[j].first
                    t.icon = when (Tiles.SETTINGS[j].first) { "wifi" -> "mi:wifi"; "bluetooth" -> "mi:bluetooth"; "display" -> "mi:brightness_6"; "sound" -> "mi:volume_up"; "battery" -> "mi:battery_full"; "location" -> "mi:location_on"; else -> "mi:settings" }
                    t.label = Tiles.SETTINGS[j].second; done()
                }.show()
                "torch" -> { t.action = "torch"; t.icon = "mi:flashlight_on"; t.label = "Latarka"; done() }
                "mochi:room" -> { t.action = ty; t.icon = "mochi"; t.label = "Mochi"; done() }
                "mochi:feed" -> { t.action = ty; t.icon = "mi:restaurant"; t.label = "Nakarm"; done() }
                "note:new" -> { t.action = ty; t.icon = "mi:sticky_note_2"; t.label = "Notatka"; done() }
                "task:new" -> { t.action = ty; t.icon = "mi:add_task"; t.label = "Zadanie"; done() }
                "default:camera" -> { t.action = ty; t.icon = "mi:photo_camera"; t.label = "Aparat"; done() }
                "ssh", "sshrun" -> {
                    val ps = SshStore.profiles(a)
                    if (ps.isEmpty()) { toast("Najpierw dodaj serwer w narzędziu Klient SSH"); a.startActivity(Screen.SSH.intent(a)); return@setItems }
                    AlertDialog.Builder(a).setTitle("Który serwer?").setItems(ps.map { it.title }.toTypedArray()) { _, j ->
                        val p = ps[j]
                        if (ty == "ssh") { t.action = "ssh:${p.id}"; t.icon = "mi:terminal"; t.label = p.title.take(14); done() }
                        else { val sn = SshStore.snippetsFor(a, p.id)
                            AlertDialog.Builder(a).setTitle("Która komenda?").setItems(sn.map { it.name }.toTypedArray()) { _, k -> t.action = "sshrun:${p.id}|${sn[k].id}"; t.icon = "mi:bolt"; t.label = sn[k].name.take(14); done() }.show() }
                    }.show()
                }
                // narzędzia aplikacji (wcześniej wybór narzędzia ustawiał „Nic”)
                else -> if (ty.startsWith("tool:")) { val tool = Tools.byId(ty.removePrefix("tool:")); t.action = ty; t.icon = if (tool?.id == "mochi") "mochi" else "mi:" + (tool?.glyph ?: "apps"); t.label = (tool?.name ?: "").take(14); done() }
                    else { t.action = "none"; done() }
            }
        }.show()
    }

    /** Wybór ikony: grupy + wyszukiwarka po angielskiej nazwie Material Icons (ponad 2000). */
    private fun pickIcon(t: Tile, done: () -> Unit) {
        val cfg = Config.load(a, host.widgetId)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(4), dp(12), dp(4)) }
        val search = EditText(a).apply { hint = "Szukaj (po angielsku, np. dog, coffee, game)"; setSingleLine() }
        box.addView(search)
        val grid = GridLayout(a).apply { columnCount = 6 }
        val scroll = ScrollView(a).apply { addView(grid) }
        box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380)))
        var dlg: AlertDialog? = null
        fun cell(spec: String) {
            val iv = ImageView(a)
            iv.setImageBitmap(Icons.render(a, spec, dp(30), cfg.accentColor, 0xFF1A1420.toInt(), true, if (spec == "app") Tiles.appIcon(a, t.action) else null, cfg))
            iv.setPadding(dp(6), dp(6), dp(6), dp(6))
            iv.setOnClickListener { t.icon = spec; done(); dlg?.dismiss() }
            grid.addView(iv, GridLayout.LayoutParams().apply { width = dp(46); height = dp(46) })
        }
        fun fill(q: String) {
            grid.removeAllViews()
            if (q.isBlank()) {
                cell("app")
                for ((_, list) in Icons.GROUPS) for (sp in list) cell(sp)
            } else {
                Icons.codepoints(a).keys.filter { it.contains(q.trim().lowercase()) }.sorted().take(120).forEach { cell("mi:$it") }
            }
        }
        fill("")
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) { fill(e.toString()) }
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        })
        dlg = AlertDialog.Builder(a).setTitle("Ikona").setView(box).setNegativeButton("Zamknij", null).show()
    }
}
