package com.pixelwidget.widget.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.pixelwidget.data.settings.Config
import com.pixelwidget.domain.mochi.Pose
import kotlin.math.max

/**
 * Ikony kafelków:
 *  - "mi:<nazwa>"  ikona Material Icons (ponad 2000, licencja Apache 2.0); w motywach pixel zamieniana na pixel art,
 *  - "px:<nazwa>"  ręcznie rysowany sprite (serce, czaszka, nietoperz, duszek, kot…),
 *  - "mochi"       Mochi we własnej osobie,
 *  - "app"         ikona aplikacji, którą otwiera kafelek (w motywach pixel spikselowana).
 */
object Icons {
    private var tf: Typeface? = null
    private var codes: Map<String, Int>? = null

    fun typeface(ctx: Context): Typeface =
        tf ?: Typeface.createFromAsset(ctx.assets, "icons/MaterialIcons-Regular.ttf").also { tf = it }

    fun codepoints(ctx: Context): Map<String, Int> = codes ?: run {
        val m = HashMap<String, Int>()
        try {
            ctx.assets.open("icons/codepoints.txt").bufferedReader().useLines { lines ->
                for (l in lines) {
                    val sp = l.indexOf(' ')
                    if (sp > 0) m[l.substring(0, sp)] = l.substring(sp + 1).trim().toInt(16)
                }
            }
        } catch (_: Throwable) {
        }
        codes = m
        m
    }

    fun glyph(ctx: Context, name: String): String? {
        val cp = codepoints(ctx)[name] ?: return null
        return String(Character.toChars(cp))
    }

    /** Pogrupowane propozycje w wyborze ikon (wyszukiwarka zna wszystkie). */
    val GROUPS: List<Pair<String, List<String>>> = listOf(
        "Pixel art" to listOf("px:heart", "px:star", "px:skull", "px:bat", "px:ghost", "px:cat", "px:cross", "px:flower", "px:cloud", "mochi"),
        "Komunikacja" to listOf("mi:call", "mi:chat", "mi:sms", "mi:mail", "mi:forum", "mi:alternate_email", "mi:contacts", "mi:videocam", "mi:groups", "mi:notifications"),
        "Media" to listOf("mi:music_note", "mi:headphones", "mi:play_circle", "mi:library_music", "mi:radio", "mi:podcasts", "mi:movie", "mi:live_tv", "mi:photo_camera", "mi:photo_library", "mi:mic"),
        "Codzienne" to listOf("mi:home", "mi:favorite", "mi:shopping_cart", "mi:local_cafe", "mi:restaurant", "mi:fitness_center", "mi:directions_run", "mi:spa", "mi:pets", "mi:local_florist", "mi:bedtime", "mi:medication"),
        "Praca i nauka" to listOf("mi:work", "mi:event", "mi:schedule", "mi:task_alt", "mi:sticky_note_2", "mi:edit", "mi:menu_book", "mi:school", "mi:code", "mi:terminal", "mi:calculate", "mi:folder"),
        "Podróże" to listOf("mi:map", "mi:navigation", "mi:directions_car", "mi:train", "mi:directions_bus", "mi:flight", "mi:local_taxi", "mi:pedal_bike", "mi:hotel", "mi:public"),
        "Pieniądze" to listOf("mi:payments", "mi:account_balance", "mi:credit_card", "mi:savings", "mi:receipt_long", "mi:redeem", "mi:sell"),
        "System" to listOf("mi:flashlight_on", "mi:wifi", "mi:bluetooth", "mi:settings", "mi:brightness_6", "mi:volume_up", "mi:battery_full", "mi:dark_mode", "mi:alarm", "mi:qr_code_scanner", "mi:search", "mi:lock"),
        "Gry i zabawa" to listOf("mi:sports_esports", "mi:casino", "mi:extension", "mi:auto_awesome", "mi:castle", "mi:local_fire_department", "mi:nightlight", "mi:wb_sunny", "mi:cruelty_free", "mi:emoji_nature", "mi:icecream", "mi:cake"),
    )

    private val PX: Map<String, Sprite> by lazy {
        mapOf(
            "heart" to Sprites.HEART, "star" to Sprites.STAR, "skull" to Sprites.SKULL, "bat" to Sprites.BAT,
            "ghost" to Sprites.GHOST.body, "cat" to Sprites.CAT.body, "cross" to Sprites.CROSS,
            "flower" to Sprites.FLOWER, "cloud" to Sprites.CLOUD,
        )
    }

    /**
     * Rysuje ikonę na bitmapie [n]×[n] pikseli. [pixel] = pixel art (próg + obrys), inaczej gładko.
     * [appIcon] = ikona aplikacji, gdy spec == "app".
     */
    fun render(ctx: Context, spec: String, n: Int, color: Int, outline: Int?, pixel: Boolean, appIcon: Bitmap? = null, mochiCfg: Config? = null): Bitmap? {
        val size = max(4, n)
        return when {
            spec == "app" -> appIcon?.let { scaleIcon(it, size, pixel) }
            spec == "mochi" -> mochiIcon(size, mochiCfg)
            spec.startsWith("px:") -> {
                val s = PX[spec.removePrefix("px:")] ?: return null
                spriteIcon(s, size, color, outline)
            }
            else -> {
                val g = glyph(ctx, spec.removePrefix("mi:")) ?: glyph(ctx, "apps") ?: return null
                glyphIcon(ctx, g, size, color, outline, pixel)
            }
        }
    }

    private fun scaleIcon(b: Bitmap, n: Int, pixel: Boolean): Bitmap =
        if (pixel) Bitmap.createScaledBitmap(b, n, n, true) else Bitmap.createScaledBitmap(b, n, n, true)

    private fun glyphIcon(ctx: Context, g: String, n: Int, color: Int, outline: Int?, pixel: Boolean): Bitmap {
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint().apply {
            typeface = typeface(ctx)
            isAntiAlias = true
            textAlign = Paint.Align.CENTER
            this.color = color
            textSize = n * (if (pixel && outline != null) 0.86f else 1f)
        }
        val fm = p.fontMetrics
        c.drawText(g, n / 2f, n / 2f - (fm.ascent + fm.descent) / 2f, p)
        if (!pixel) return b
        // pixel art: twarde krawędzie (próg alfa) + obrys
        val px = IntArray(n * n)
        b.getPixels(px, 0, n, 0, 0, n, n)
        val solid = BooleanArray(n * n) { Color.alpha(px[it]) > 100 }
        val out = IntArray(n * n)
        for (i in 0 until n * n) out[i] = if (solid[i]) color else 0
        if (outline != null) {
            for (y in 0 until n) for (x in 0 until n) {
                val i = y * n + x
                if (solid[i]) continue
                var near = false
                for ((dx, dy) in arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)) {
                    val xx = x + dx
                    val yy = y + dy
                    if (xx in 0 until n && yy in 0 until n && solid[yy * n + xx]) { near = true; break }
                }
                if (near) out[i] = outline
            }
        }
        b.setPixels(out, 0, n, 0, 0, n, n)
        return b
    }

    private fun spriteIcon(s: Sprite, n: Int, color: Int, outline: Int?): Bitmap {
        val small = Bitmap.createBitmap(s.w + 2, s.h + 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(small)
        val pal = HashMap<Char, Int>()
        for (row in s.rows) for (ch in row) if (ch != '.') pal[ch] = when (ch) {
            'w' -> 0xFFFFFFFF.toInt()
            'k', 'r', 'o', 'e' -> 0xFF1A1420.toInt()
            'p', 'c' -> 0xFFFF8FB8.toInt()
            else -> color
        }
        Sprites.draw(c, s, 1, 1, pal, Paint(), outline)
        return fitNearest(small, n)
    }

    private fun mochiIcon(n: Int, cfg: Config?): Bitmap {
        val small = Bitmap.createBitmap(26, 26, Bitmap.Config.ARGB_8888)
        val pose = Pose()
        pose.eyes = "happy"
        pose.goth = cfg?.goth() ?: false
        MochiArt.draw(Canvas(small), 13, 24, 0, pose, MochiArt.colors(cfg ?: Config()))
        return fitNearest(small, n)
    }

    /** Powiększenie bez wygładzania, wyśrodkowane w kwadracie n×n. */
    private fun fitNearest(src: Bitmap, n: Int): Bitmap {
        val k = max(1, n / max(src.width, src.height))
        val out = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val w = src.width * k
        val h = src.height * k
        val l = (n - w) / 2f
        val t = (n - h) / 2f
        Canvas(out).drawBitmap(src, null, android.graphics.RectF(l, t, l + w, t + h), Paint().apply { isFilterBitmap = false })
        return out
    }
}
