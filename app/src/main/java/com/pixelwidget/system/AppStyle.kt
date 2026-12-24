package com.pixelwidget.system

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Deco
import com.pixelwidget.data.settings.ThemeSpec
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.widget.render.Sprites
import kotlin.math.max
import kotlin.random.Random

/** Ikona aplikacji w stylu motywu (activity-alias) i tapeta pasująca do motywu. */
object AppStyle {
    /** "" = ikona domyślna, inaczej id motywu (alias .Icon_<id>). */
    fun currentIcon(ctx: Context): String {
        val pm = ctx.packageManager
        for (t in Themes.all) {
            val st = pm.getComponentEnabledSetting(ComponentName(ctx, "${ctx.packageName}.Icon_${t.id}"))
            if (st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return t.id
        }
        return ""
    }

    /** Zmienia ikonę aplikacji. Najpierw włącza nową, potem wyłącza resztę (zawsze jest jakaś ikona). */
    fun setIcon(ctx: Context, themeId: String) {
        val pm = ctx.packageManager
        val pkg = ctx.packageName
        val target = if (themeId.isEmpty()) "$pkg.IconDefault" else "$pkg.Icon_$themeId"
        pm.setComponentEnabledSetting(ComponentName(ctx, target), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        val others = listOf("$pkg.IconDefault") + Themes.all.map { "$pkg.Icon_${it.id}" }
        for (o in others) if (o != target) {
            // domyślna ikona ma w manifeście enabled=true — trzeba ją wyłączyć jawnie
            pm.setComponentEnabledSetting(ComponentName(ctx, o), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        }
    }

    /** Podgląd ikony wariantu (taka sama jak w launcherze, bez maski). */
    fun iconPreview(ctx: Context, themeId: String, n: Int): Bitmap? = try {
        val res = if (themeId.isEmpty()) "ic_launcher" else "ic_launcher_$themeId"
        val id = ctx.resources.getIdentifier(res, "mipmap", ctx.packageName)
        val d = ctx.getDrawable(id) ?: throw IllegalStateException()
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        d.setBounds(0, 0, n, n)
        // kółko jak na większości launcherów
        val path = android.graphics.Path().apply { addRoundRect(0f, 0f, n.toFloat(), n.toFloat(), n * 0.3f, n * 0.3f, android.graphics.Path.Direction.CW) }
        c.clipPath(path)
        d.draw(c)
        b
    } catch (_: Throwable) { null }

    // ---------- tapeta ----------

    private fun mix(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())

    private fun lum(c: Int) = (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0

    /**
     * Tapeta w stylu motywu: gradient z koloru tła ku akcentowi i rozsypane ozdoby motywu
     * (w pixel arcie — duże „piksele”). Wolny środek ekranu (ikony i widgety zostają czytelne).
     */
    /**
     * Ustawienia tapety. Domyślnie spokojnie: przyciemniona, lekko przygaszona, mało ozdób i tylko u góry
     * (pod ikonami i dokiem nic nie ma, więc ekran główny nie wygląda na zaśmiecony).
     */
    data class WallOpts(
        val dim: Float = 0.45f,        // 0 = bez zmian, 1 = prawie czarna
        val sat: Float = 0.7f,         // 0 = szarości, 1 = kolory motywu, 1.5 = mocniejsze
        val density: Float = 0.3f,     // ile ozdób (0..1)
        val size: Float = 0.8f,        // wielkość ozdób (0.5..2)
        val opacity: Float = 0.35f,    // krycie ozdób (0.05..1)
        val zone: String = "top",      // top / sides / scatter / none
        val glow: Boolean = true,      // miękkie poświaty (motywy nowoczesne)
        val seed: Int = 7,
    ) {
        companion object {
            val ZONES = listOf("top" to "Góra", "sides" to "Boki", "scatter" to "Rozproszone", "none" to "Bez ozdób")
        }
    }

    private fun wp(ctx: Context) = ctx.getSharedPreferences("pixelwidget_tools", Context.MODE_PRIVATE)
    fun wallOpts(ctx: Context): WallOpts {
        val p = wp(ctx); val d = WallOpts()
        return WallOpts(p.getFloat("wall_dim", d.dim), p.getFloat("wall_sat", d.sat), p.getFloat("wall_density", d.density),
            p.getFloat("wall_size", d.size), p.getFloat("wall_opacity", d.opacity), p.getString("wall_zone", d.zone) ?: d.zone,
            p.getBoolean("wall_glow", d.glow), p.getInt("wall_seed", d.seed))
    }
    fun saveWallOpts(ctx: Context, o: WallOpts) {
        wp(ctx).edit().putFloat("wall_dim", o.dim).putFloat("wall_sat", o.sat).putFloat("wall_density", o.density).putFloat("wall_size", o.size)
            .putFloat("wall_opacity", o.opacity).putString("wall_zone", o.zone).putBoolean("wall_glow", o.glow).putInt("wall_seed", o.seed).apply()
    }

    fun wallpaper(th: ThemeSpec, w: Int, h: Int, seed: Int = 7): Bitmap = wallpaper(th, w, h, WallOpts(seed = seed))

    fun wallpaper(th: ThemeSpec, w: Int, h: Int, o: WallOpts): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        var base = (th.bg and 0x00FFFFFF) or (0xFF shl 24)
        if (lum(base) > 0.8 && lum(th.text) > 0.8) base = Color.parseColor("#202534")   // motyw „szkło”: biały na białym
        val dark = lum(base) < 0.5
        val top = mix(base, th.accent2, if (dark) 0.22f else 0.30f)
        val bottom = mix(base, if (dark) Color.BLACK else Color.WHITE, 0.25f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(top, base, bottom), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        val sprites = when (th.deco) {
            Deco.HEARTS_BATS -> listOf(Sprites.HEART, Sprites.BAT, Sprites.STAR)
            Deco.CLOUDS_STARS -> listOf(Sprites.CLOUD, Sprites.STAR, Sprites.HEART)
            Deco.SKULLS_BATS -> listOf(Sprites.SKULL, Sprites.BAT, Sprites.CROSS)
            Deco.FLOWERS -> listOf(Sprites.FLOWER, Sprites.HEART)
            Deco.STARS -> listOf(Sprites.STAR)
            Deco.PIXELS, Deco.NONE -> emptyList()
        }
        val rnd = Random(o.seed)
        val unit = max(3, (w / 110f * o.size.coerceIn(0.4f, 2.5f)).toInt())   // jeden „piksel” ozdoby
        val sp = Paint().apply { isAntiAlias = false }
        val alpha = (o.opacity.coerceIn(0.05f, 1f) * 255).toInt()
        // gdzie wolno stawiać ozdoby (y, x) — środek i dół (ikony, dok) zostają czyste
        fun spot(sw: Int, sh: Int): Pair<Int, Int> = when (o.zone) {
            "sides" -> {
                val edge = (w * 0.12f).toInt().coerceAtLeast(sw + unit)
                val x = if (rnd.nextBoolean()) rnd.nextInt(max(1, edge - sw)) else w - edge + rnd.nextInt(max(1, edge - sw))
                x to rnd.nextInt(max(1, (h * 0.8f).toInt() - sh))
            }
            "scatter" -> rnd.nextInt(max(1, w - sw)) to rnd.nextInt(max(1, (h * 0.85f).toInt() - sh))
            else -> rnd.nextInt(max(1, w - sw)) to rnd.nextInt(max(1, (h * 0.2f).toInt() - sh / 2).coerceAtLeast(1))
        }
        if (o.zone != "none") {
            if (sprites.isEmpty() || !th.pixel) {
                // nowoczesne / bez ozdób: miękkie poświaty
                if (o.glow) for (i in 0 until 4) {
                    val r = w * (0.25f + rnd.nextFloat() * 0.3f)
                    val (x, y0) = spot(1, 1)
                    val col = if (i % 2 == 0) th.accent else th.accent2
                    val ga = (0x55 * o.opacity.coerceIn(0.05f, 1f) * 2f).toInt().coerceIn(8, 0x66)
                    p.shader = android.graphics.RadialGradient(x.toFloat(), y0.toFloat(), r, intArrayOf((col and 0x00FFFFFF) or (ga shl 24), col and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
                    c.drawCircle(x.toFloat(), y0.toFloat(), r, p)
                }
                p.shader = null
                if (th.deco == Deco.PIXELS || (th.pixel && sprites.isEmpty())) {
                    // siatka pikseli (Game Boy) — tylko w wybranej strefie
                    val g = unit * 3
                    p.color = (th.accent and 0x00FFFFFF) or ((alpha * 0.4f).toInt().coerceIn(6, 255) shl 24)
                    val yMax = when (o.zone) { "top" -> (h * 0.2f).toInt(); else -> (h * 0.85f).toInt() }
                    var y = 0
                    while (y < yMax) {
                        var x = (y / g % 2) * g
                        while (x < w) {
                            val inSide = o.zone != "sides" || x < w * 0.12f || x > w * 0.88f
                            if (inSide && rnd.nextFloat() < 0.3f + o.density) c.drawRect(x.toFloat(), y.toFloat(), (x + unit).toFloat(), (y + unit).toFloat(), p)
                            x += g * 2
                        }
                        y += g
                    }
                }
            } else {
                val pal = mapOf('a' to th.accent, 'b' to th.accent2, 't' to th.text, 'k' to base, 'w' to mix(th.text, Color.WHITE, 0.5f), 'y' to th.accent2, 'r' to th.accent)
                val n = (4 + o.density.coerceIn(0f, 1f) * 30).toInt()
                var placed = 0
                var tries = 0
                val boxes = ArrayList<android.graphics.RectF>()
                while (placed < n && tries < 500) {
                    tries++
                    val s = sprites[rnd.nextInt(sprites.size)]
                    val scale = unit * (if (rnd.nextFloat() < 0.2f) 2 else 1)
                    val sw = s.w * scale
                    val sh = s.h * scale
                    val (x, y) = spot(sw, sh)
                    val r = android.graphics.RectF(x - unit * 2f, y - unit * 2f, x + sw + unit * 2f, y + sh + unit * 2f)
                    if (boxes.any { android.graphics.RectF.intersects(it, r) }) continue
                    boxes.add(r)
                    val bmp = Bitmap.createBitmap(s.w, s.h, Bitmap.Config.ARGB_8888)
                    Sprites.draw(Canvas(bmp), s, 0, 0, pal, sp)
                    sp.alpha = (alpha * (0.6f + rnd.nextFloat() * 0.4f)).toInt()
                    c.drawBitmap(Bitmap.createScaledBitmap(bmp, sw, sh, false), x.toFloat(), y.toFloat(), sp)
                    sp.alpha = 255
                    placed++
                }
            }
        }
        // nasycenie i przyciemnienie na całości
        if (o.sat != 1f || o.dim > 0f) {
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val oc = Canvas(out)
            val cm = android.graphics.ColorMatrix().apply { setSaturation(o.sat.coerceIn(0f, 2f)) }
            val k = 1f - o.dim.coerceIn(0f, 0.95f) * 0.9f
            cm.postConcat(android.graphics.ColorMatrix().apply { setScale(k, k, k, 1f) })
            oc.drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(cm) })
            b.recycle()
            return out
        }
        return b
    }

    /** Ustawia tapetę: [which] = WallpaperManager.FLAG_SYSTEM / FLAG_LOCK / oba. */
    fun setWallpaper(ctx: Context, th: ThemeSpec, which: Int, o: WallOpts = wallOpts(ctx)): Boolean = try {
        val wm = WallpaperManager.getInstance(ctx)
        val dm = ctx.resources.displayMetrics
        val w = max(dm.widthPixels, wm.desiredMinimumWidth.coerceAtMost(dm.widthPixels * 2))
        val h = max(dm.heightPixels, wm.desiredMinimumHeight.coerceAtMost(dm.heightPixels * 2))
        wm.setBitmap(wallpaper(th, dm.widthPixels.coerceAtLeast(w / 2), max(dm.heightPixels, h / 2), o), null, true, which)
        true
    } catch (_: Throwable) { false }
}
