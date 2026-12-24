package com.pixelwidget.ui.settings.parts

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.LinearLayout
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.widget.render.Fonts
import com.pixelwidget.widget.render.WeatherFx
import java.io.File

/** Motyw, czcionka i kolory. */
class AppearancePart(host: SettingsHost) : SettingsPart(host) {
    fun all(root: LinearLayout) { themePart(root); fontPart(root); colorsPart(root) }

    fun themePart(root: LinearLayout) {
        root.addView(choice("Animacja pogody", WeatherFx.MODES, cfg.animations, "Animacja ikony pogody") { cfg.animations = it; apply() })
        root.addView(note("Deszcz spada z chmurki, promienie słońca się obracają, piorun błyska. Wyłącza się sama w oszczędzaniu baterii i przy „Usuń animacje” w systemie. Android 12+."))
        root.addView(dropdown(Themes.all.map { it.name }, Themes.all.indexOfFirst { it.id == cfg.themeId }) { cfg.applyTheme(Themes.all[it]); host.changed(); root.post { host.rebuild() } })
        root.addView(note("Wybór motywu ustawia jego kolory, czcionkę i przezroczystość. Potem możesz wszystko zmienić poniżej."))
    }

    fun fontPart(root: LinearLayout) {
        val names = listOf("Czcionka motywu") + Fonts.all.map { it.name } + (if (cfg.customFontName.isNotEmpty()) "Własna: ${cfg.customFontName}" else "Własny plik (.ttf / .otf)…")
        val selected = when (cfg.fontId) { "theme" -> 0; "custom" -> names.size - 1; else -> Fonts.all.indexOfFirst { it.id == cfg.fontId } + 1 }
        root.addView(dropdown(names, selected) { i ->
            when {
                i == 0 -> { cfg.fontId = "theme"; host.changed() }
                i < names.size - 1 -> { cfg.fontId = Fonts.all[i - 1].id; host.changed() }
                cfg.customFontPath.isNotEmpty() && File(cfg.customFontPath).exists() -> { cfg.fontId = "custom"; host.changed() }
                else -> pickFont()
            }
        })
        root.addView(button("Wczytaj własną czcionkę z telefonu…") { pickFont() })
        root.addView(choice("Godzina", Fonts.CLOCK_MODES, cfg.clockMode, "Jak wyświetlać godzinę") { cfg.clockMode = it; apply() })
        root.addView(note(
            "Systemowy zegar to zegar Androida: zawsze pokazuje dokładną godzinę, nawet gdy telefon ubije aplikację. " +
                "Launcher Xiaomi/POCO wyświetla go jednak swoją czcionką. „W wybranej czcionce” rysuje godzinę jak resztę widgetu " +
                "i odświeża ją co minutę, więc gdy telefon uśpi aplikację, godzina może się spóźniać. Własna czcionka (.ttf) zawsze działa w ten sposób."
        ))
    }

    fun colorsPart(root: LinearLayout) {
        // kolory
        root.addView(colorRow("Tekst (zegar)", cfg.textColor) { cfg.textColor = it })
        root.addView(colorRow("Akcent (data, ramka)", cfg.accentColor) { cfg.accentColor = it })
        root.addView(colorRow("Drugi akcent", cfg.accent2Color) { cfg.accent2Color = it })
        root.addView(colorRow("Tło panelu", cfg.bgColor) { cfg.bgColor = it })
        root.addView(seekRow("Przezroczystość tła", 0, 100, cfg.bgAlpha, { "tło ${it}% kryjące (0 = całkiem przezroczyste)" }) { cfg.bgAlpha = it })
        if (host.kind != WidgetKind.CLOCK && host.kind != WidgetKind.CLOCK_MOCHI) root.addView(seekRow("Rozmiar zegara", 60, 130, cfg.clockScale, { "${it}%" }) { cfg.clockScale = it })
        if (host.kind != WidgetKind.CLOCK && host.kind != WidgetKind.CLOCK_MOCHI) root.addView(seekRow("Wielkość tekstu i elementów", 80, 180, cfg.uiScale, { "${it}% (większe = czytelniej, mniej się mieści)" }) { cfg.uiScale = it })
        root.addView(switchRow("Cień pod tekstem (czytelność na tapecie)", cfg.textShadow) { cfg.textShadow = it })

    }

    private fun pickFont() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            a.startActivityForResult(i, SettingsHost.REQ_FONT)
        } catch (_: Throwable) {
            toast("Nie można otworzyć wyboru plików")
        }
    }

    /** Kopiuje wybrany plik do aplikacji i ustawia go jako czcionkę. */
    fun onFontPicked(uri: Uri) {
        try {
            val name = a.contentResolver.query(uri, null, null, null, null)?.use { c -> val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME); if (i >= 0 && c.moveToFirst()) c.getString(i) else null } ?: "czcionka"
            val out = File(a.filesDir, "font_${System.currentTimeMillis()}.ttf")
            a.contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
            Typeface.createFromFile(out)   // sprawdza, czy plik jest poprawną czcionką
            if (cfg.customFontPath.isNotEmpty() && cfg.customFontPath != out.absolutePath) File(cfg.customFontPath).delete()
            cfg.fontId = "custom"; cfg.customFontPath = out.absolutePath; cfg.customFontName = name
            host.changed(); toast("Wczytano czcionkę: $name")
        } catch (_: Throwable) { toast("To nie wygląda na poprawny plik czcionki (.ttf / .otf)") }
    }
}
