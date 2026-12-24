package com.pixelwidget.widget.render

import android.content.Context
import android.graphics.Typeface
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Themes
import java.io.File

class FontSpec(
    val id: String,
    val name: String,
    /** nazwa pliku w res/font (bez rozszerzenia) albo null dla czcionki systemowej */
    val asset: String?,
    val family: String?,
    /** Siatka pikseli czcionki (rozmiary są zaokrąglane do jej wielokrotności); 0 = bez zaokrąglania */
    val grid: Int,
)

object Fonts {
    val all: List<FontSpec> = listOf(
        FontSpec("pixelify", "Pixelify Sans (pixel, miękki)", "pixelify", null, 10),
        FontSpec("pressstart2p", "Press Start 2P (klasyczny 8-bit)", "pressstart2p", null, 8),
        FontSpec("vt323", "VT323 (terminal)", "vt323", null, 0),
        FontSpec("jersey10", "Jersey 10 (sportowy pixel)", "jersey10", null, 0),
        FontSpec("jacquard12", "Jacquard 12 (pixelowy gotyk)", "jacquard12", null, 21),
        FontSpec("pirataone", "Pirata One (gotycka)", "pirataone", null, 0),
        FontSpec("mochipixel", "Mochi Pixel (z Twojego panelu Display)", "mochipixel", null, 0),
        FontSpec("sys_light", "Systemowa cienka", null, "sans-serif-light", 0),
        FontSpec("sys_medium", "Systemowa średnia", null, "sans-serif-medium", 0),
        FontSpec("sys_condensed", "Systemowa wąska", null, "sans-serif-condensed", 0),
        FontSpec("sys_mono", "Systemowa monospace", null, "monospace", 0),
        FontSpec("sys_serif", "Systemowa szeryfowa", null, "serif", 0),
    )

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Typeface>()

    private fun loadRes(ctx: Context, name: String): Typeface {
        val id = ctx.resources.getIdentifier(name, "font", ctx.packageName)
        return (if (id != 0) ctx.resources.getFont(id) else null) ?: Typeface.DEFAULT
    }

    /** Nazwa układu widgetu z natywnym zegarem w danej czcionce (null = własny plik, brak natywnego zegara). */
    fun clockLayoutName(cfg: Config): String? {
        if (cfg.fontId == "custom") return null
        val id = effectiveId(cfg)
        if (drawnClock(cfg)) return null
        return if (id == "pixelify") "widget_layout" else "widget_clock_$id"
    }

    /**
     * Czy godzinę rysujemy w obrazku zamiast systemowego zegara. Launcher Xiaomi/POCO podmienia czcionkę
     * w systemowym zegarze na swoją, więc czcionki pixel i gotyckie działają tylko w obrazku.
     */
    fun drawnClock(cfg: Config): Boolean = cfg.clockMode == "drawn" || cfg.fontId == "custom"

    /** „auto” (dawna wartość) = systemowy zegar: dokładna godzina jest najważniejsza. */
    val CLOCK_MODES = listOf(
        "auto" to "Systemowy zegar — zawsze dokładny (zalecane)",
        "drawn" to "W wybranej czcionce (może się spóźnić)",
    )

    fun spec(id: String): FontSpec = all.firstOrNull { it.id == id } ?: all[0]

    /** Id czcionki faktycznie użytej: wybrana, albo domyślna motywu. */
    fun effectiveId(cfg: Config): String =
        if (cfg.fontId == "theme") Themes.byId(cfg.themeId).fontId else cfg.fontId

    fun typeface(ctx: Context, cfg: Config): Typeface {
        if (cfg.fontId == "custom" && cfg.customFontPath.isNotEmpty()) {
            val key = "custom:" + cfg.customFontPath
            cache[key]?.let { return it }
            try {
                val tf = Typeface.createFromFile(File(cfg.customFontPath))
                cache[key] = tf
                return tf
            } catch (_: Throwable) {
                // wpadnij na czcionkę motywu
            }
        }
        val s = spec(if (cfg.fontId == "custom") Themes.byId(cfg.themeId).fontId else effectiveId(cfg))
        return cache.getOrPut(s.id) {
            try {
                if (s.asset != null) loadRes(ctx, s.asset)
                else Typeface.create(s.family ?: "sans-serif", Typeface.NORMAL)
            } catch (_: Throwable) {
                Typeface.DEFAULT
            }
        }
    }

    /** Czcionki "ozdobne" są nieczytelne przy małych napisach: wtedy daty, chipy itd. dostają czytelniejszą. */
    private val display = setOf("jacquard12", "pirataone", "vt323")

    fun usesSeparateSmall(cfg: Config): Boolean =
        cfg.fontId != "custom" && effectiveId(cfg) in display

    fun smallTypeface(ctx: Context, cfg: Config): Typeface {
        if (!usesSeparateSmall(cfg)) return typeface(ctx, cfg)
        val s = spec("pixelify")
        return cache.getOrPut(s.id) {
            try {
                if (s.asset != null) loadRes(ctx, s.asset)
                else Typeface.create(s.family ?: "sans-serif", Typeface.NORMAL)
            } catch (_: Throwable) {
                Typeface.DEFAULT
            }
        }
    }

    /** Siatka czcionki używanej do małych napisów (gdy podmieniona na Pixelify: 10). */
    fun gridSmall(cfg: Config): Int = if (usesSeparateSmall(cfg)) spec("pixelify").grid else grid(cfg)

    fun grid(cfg: Config): Int =
        if (cfg.fontId == "custom") 0 else spec(effectiveId(cfg)).grid
}
