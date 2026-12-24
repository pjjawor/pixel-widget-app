package com.pixelwidget.data.settings

import android.graphics.Color

enum class Mascot { NONE, GHOST, CAT, BAT }

enum class Deco { NONE, HEARTS_BATS, CLOUDS_STARS, SKULLS_BATS, STARS, FLOWERS, PIXELS }

class ThemeSpec(
    val id: String,
    val name: String,
    val pixel: Boolean,
    val fontId: String,
    val text: Int,
    val accent: Int,
    val accent2: Int,
    val bg: Int,
    val bgAlpha: Int,
    val shadow: Boolean,
    val deco: Deco,
    val mascot: Mascot,
    /** wielkość jednego piksela logicznego w dp (mniejsza = drobniejsza siatka) */
    val pixelDp: Float = 2f,
)

object Themes {
    private fun c(hex: String) = Color.parseColor(hex)

    val all: List<ThemeSpec> = listOf(
        ThemeSpec(
            "goth_sweet", "Goth Sweet (pastelowy goth, pixel)", true, "pixelify",
            c("#FFE6F7"), c("#FF8FD0"), c("#B79CFF"), c("#1B1426"), 82,
            false, Deco.HEARTS_BATS, Mascot.GHOST
        ),
        ThemeSpec(
            "kawaii_pixel", "Kawaii Pixel (słodki, pastelowy)", true, "pixelify",
            c("#6B3FA0"), c("#FF7EB6"), c("#59BDF0"), c("#FFF1F8"), 78,
            false, Deco.CLOUDS_STARS, Mascot.CAT
        ),
        ThemeSpec(
            "dark_goth_kawaii", "Dark Goth Kawaii (pixel)", true, "jacquard12",
            c("#EADBFF"), c("#FF3D8B"), c("#9B5CFF"), c("#0C0712"), 88,
            false, Deco.SKULLS_BATS, Mascot.BAT
        ),
        ThemeSpec(
            "sakura", "Sakura Pixel (kwiaty wiśni)", true, "pixelify",
            c("#5A2A45"), c("#F36FA3"), c("#F7B6CF"), c("#FFE9F1"), 72,
            false, Deco.FLOWERS, Mascot.CAT
        ),
        ThemeSpec(
            "pixel_retro", "Pixel Retro (Game Boy)", true, "pressstart2p",
            c("#9BBC0F"), c("#8BAC0F"), c("#6E9A12"), c("#0F380F"), 92,
            false, Deco.PIXELS, Mascot.NONE, 1.5f
        ),
        ThemeSpec(
            "pixel_neon", "Pixel Neon (cyber)", true, "vt323",
            c("#E8FFFB"), c("#00F0D0"), c("#FF2E97"), c("#0A0A23"), 85,
            false, Deco.STARS, Mascot.GHOST
        ),
        ThemeSpec(
            "mochi", "Mochi (jak panel Display)", true, "mochipixel",
            c("#F4EFFF"), c("#FF8FB8"), c("#D9C8FF"), c("#241A33"), 86,
            false, Deco.HEARTS_BATS, Mascot.CAT
        ),
        ThemeSpec(
            "modern", "Nowoczesny (szkło)", false, "sys_light",
            c("#FFFFFF"), c("#8AB4FF"), c("#C6B8FF"), c("#FFFFFF"), 14,
            true, Deco.NONE, Mascot.NONE
        ),
        ThemeSpec(
            "basic", "Podstawowy (sam tekst)", false, "sys_medium",
            c("#FFFFFF"), c("#FFFFFF"), c("#DDDDDD"), c("#000000"), 0,
            true, Deco.NONE, Mascot.NONE
        ),
        ThemeSpec(
            "material_you", "Material You (kolory z tapety)", false, "sys_medium",
            c("#F3EDF7"), c("#D0BCFF"), c("#CCC2DC"), c("#1D1B20"), 88,
            false, Deco.NONE, Mascot.NONE
        ),
    )

    /** Material You: kolory z tapety (Android 12+). */
    fun dynamic(ctx: android.content.Context, cfg: Config) {
        if (cfg.themeId != "material_you" || android.os.Build.VERSION.SDK_INT < 31) return
        val r = ctx.resources
        try {
            cfg.bgColor = r.getColor(android.R.color.system_neutral1_900, null)
            cfg.textColor = r.getColor(android.R.color.system_neutral1_50, null)
            cfg.accentColor = r.getColor(android.R.color.system_accent1_200, null)
            cfg.accent2Color = r.getColor(android.R.color.system_accent3_200, null)
        } catch (_: Throwable) {
        }
    }

    fun byId(id: String): ThemeSpec = all.firstOrNull { it.id == id } ?: all[0]
}
