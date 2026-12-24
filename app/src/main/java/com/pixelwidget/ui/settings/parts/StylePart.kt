package com.pixelwidget.ui.settings.parts

import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.system.AppStyle
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.tiles.Tools
import kotlin.math.min

/** Ikona aplikacji i tapeta w stylu motywu. */
class StylePart(host: SettingsHost) : SettingsPart(host) {
    private var wallTheme: String? = null

    private var wallOpts: AppStyle.WallOpts? = null

    fun stylePart(root: LinearLayout) {
        root.addView(ui.header("Ikona aplikacji"))
        root.addView(ui.hint("Ikona Pixel Widget w kolorach wybranego motywu. Uwaga: po zmianie launcher może przenieść ikonę na koniec ekranu głównego."))
        val cur = AppStyle.currentIcon(a)
        val ids = listOf("") + Themes.all.map { it.id }
        val grid = ui.vbox()
        var row: LinearLayout? = null
        val sz = dp(48)
        for ((i, id) in ids.withIndex()) {
            if (i % 4 == 0) { row = ui.hbox(); grid.addView(row, ui.lp(6)) }
            val cell = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(8), dp(4), dp(6))
                background = if (id == cur) ui.rounded(Ui.CARD2, 14, Ui.ACCENT) else ui.touchBg(Color.TRANSPARENT, 14)
                setOnClickListener {
                    if (id == cur) return@setOnClickListener
                    AlertDialog.Builder(a).setTitle("Zmienić ikonę aplikacji?")
                        .setMessage("Launcher na chwilę usunie starą ikonę i doda nową (czasem na końcu ekranu głównego). Widgety i ustawienia zostają.")
                        .setPositiveButton("Zmień") { _, _ -> AppStyle.setIcon(a, id); toast("Ikona zmieniona"); handler.postDelayed({ host.rebuild() }, 400) }
                        .setNegativeButton("Anuluj", null).show()
                }
            }
            cell.addView(ImageView(a).apply { AppStyle.iconPreview(a, id, sz)?.let { setImageBitmap(it) } }, LinearLayout.LayoutParams(sz, sz))
            cell.addView(TextView(a).apply {
                text = if (id.isEmpty()) "Domyślna" else Themes.byId(id).name.substringBefore(" (")
                textSize = 11f; setTextColor(if (id == cur) Ui.FG else Ui.DIM); gravity = Gravity.CENTER; maxLines = 2
            })
            row!!.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val rem = ids.size % 4
        if (rem != 0) repeat(4 - rem) { row!!.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f)) }
        root.addView(grid)

        root.addView(ui.header("Tapeta w stylu motywu"))
        val th = Themes.byId(wallTheme ?: cfg.themeId)
        var wo = wallOpts ?: AppStyle.wallOpts(a).also { wallOpts = it }
        val dm = a.resources.displayMetrics
        val pw = dp(150)
        val ph = (pw * dm.heightPixels.toFloat() / dm.widthPixels).toInt()
        val prev = ImageView(a).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            background = ui.rounded(Ui.CARD, 12, Ui.LINE)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(12).toFloat()) }
            }
        }
        // podgląd na żywo: renderowanie w tle, ostatnia zmiana wygrywa
        var gen = 0
        fun redraw() {
            val my = ++gen
            val o = wo
            Thread {
                val bmp = try { AppStyle.wallpaper(th, dm.widthPixels / 3, dm.heightPixels / 3, o) } catch (_: Throwable) { null }
                a.runOnUiThread { if (my == gen && bmp != null) prev.setImageBitmap(bmp) }
            }.start()
        }
        fun change(f: (AppStyle.WallOpts) -> AppStyle.WallOpts) { wo = f(wo); wallOpts = wo; AppStyle.saveWallOpts(a, wo); redraw() }
        redraw()
        val pr = ui.hbox()
        pr.addView(prev, LinearLayout.LayoutParams(pw, ph))
        val side = ui.vbox().apply { setPadding(dp(12), 0, 0, 0) }
        side.addView(ui.text(th.name, 15f, Ui.FG, true))
        side.addView(ui.hint("Podgląd zmienia się na żywo. Domyślnie spokojnie: ciemniej, mało ozdób, tylko u góry — pod ikonami i dokiem pusto."), ui.lp(4))
        side.addView(ui.button("🎲 Losuj układ") { change { it.copy(seed = it.seed + 1) } }, ui.lp(8))
        side.addView(ui.button("↺ Domyślne") { wo = AppStyle.WallOpts(); wallOpts = wo; AppStyle.saveWallOpts(a, wo); host.rebuild() }, ui.lp(6))
        pr.addView(side, ui.weight())
        root.addView(pr, ui.lp(6))
        val themes = Themes.all.map { t -> ui.chip(t.name.substringBefore(" ("), t.id == th.id, false) { wallTheme = t.id; host.rebuild() } }
        val sc = android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false }
        val chipBox = ui.hbox()
        for (ch in themes) chipBox.addView(ch, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
        sc.addView(chipBox)
        root.addView(sc, ui.lp(8))
        root.addView(ui.hint("Gdzie ozdoby"), ui.lp(10))
        val zones = AppStyle.WallOpts.ZONES
        root.addView(ui.segmented(zones.map { it.second }, zones.indexOfFirst { it.first == wo.zone }.coerceAtLeast(0)) { i -> change { it.copy(zone = zones[i].first) } }, ui.lp(4))
        fun slider(label: String, value: Float, min: Float, max: Float, fmt: (Float) -> String, set: (AppStyle.WallOpts, Float) -> AppStyle.WallOpts) {
            val t = ui.hint("$label: ${fmt(value)}")
            root.addView(t, ui.lp(8))
            root.addView(SeekBar(a).apply {
                this.max = 100
                progress = (((value - min) / (max - min)) * 100).toInt().coerceIn(0, 100)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        val v = min + (max - min) * p / 100f
                        t.text = "$label: ${fmt(v)}"
                        change { set(it, v) }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }, ui.lp(2))
        }
        val pct = { v: Float -> "${(v * 100).toInt()}%" }
        slider("Przyciemnienie", wo.dim, 0f, 0.9f, pct) { o, v -> o.copy(dim = v) }
        slider("Nasycenie kolorów", wo.sat, 0f, 1.6f, pct) { o, v -> o.copy(sat = v) }
        slider("Ilość ozdób", wo.density, 0f, 1f, pct) { o, v -> o.copy(density = v) }
        slider("Wielkość ozdób", wo.size, 0.5f, 2f, { "×%.1f".format(it) }) { o, v -> o.copy(size = v) }
        slider("Widoczność ozdób", wo.opacity, 0.05f, 1f, pct) { o, v -> o.copy(opacity = v) }
        root.addView(Switch(a).apply {
            text = "Miękkie poświaty (motywy nowoczesne)"; isChecked = wo.glow; setTextColor(Ui.FG)
            setOnCheckedChangeListener { _, on -> change { it.copy(glow = on) } }
        }, ui.lp(8))
        val br = ui.hbox()
        fun setW(which: Int, label: String) {
            toast("Ustawiam tapetę…")
            val o = wo
            Thread { val ok = AppStyle.setWallpaper(a, th, which, o); a.runOnUiThread { toast(if (ok) "Tapeta ustawiona: $label" else "Nie udało się ustawić tapety") } }.start()
        }
        br.addView(ui.button("Ekran główny") { setW(android.app.WallpaperManager.FLAG_SYSTEM, "ekran główny") }.apply { textSize = 13f }, ui.weight())
        br.addView(ui.button("Blokada") { setW(android.app.WallpaperManager.FLAG_LOCK, "ekran blokady") }.apply { textSize = 13f }, ui.weight(1f, 6))
        br.addView(ui.button("Oba", true) { setW(android.app.WallpaperManager.FLAG_SYSTEM or android.app.WallpaperManager.FLAG_LOCK, "oba ekrany") }.apply { textSize = 13f }, ui.weight(1f, 6))
        root.addView(br, ui.lp(10))

        root.addView(ui.header("Skróty narzędzi"))
        root.addView(ui.hint("Ikony narzędzi (na ekranie i w menu ikony aplikacji) zawsze mają styl motywu z „Wygląd nowych widgetów”. Ikony-widgety przejmują motyw swojego kafelka."))
        root.addView(ui.button("Odśwież ikony skrótów") { Thread { Tools.publishDynamic(a.applicationContext) }.start(); toast("Odświeżono") }, ui.lp(8))
        root.addView(ui.hint("Ikon wszystkich aplikacji w systemie nie zmienię: HyperOS nie pozwala zmienić launchera ani wgrać paczki ikon spoza sklepu Motywy Xiaomi."), ui.lp(8))
    }
}
