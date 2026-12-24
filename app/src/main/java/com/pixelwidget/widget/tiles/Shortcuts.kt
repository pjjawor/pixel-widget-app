package com.pixelwidget.widget.tiles

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import com.pixelwidget.data.settings.Config

/** Skróty do aplikacji w panelu (ikony w stylu pixel art). */
object Shortcuts {
    fun list(cfg: Config): List<String> {
        val l = cfg.shortcuts.split('|').toMutableList()
        while (l.size < 6) l.add("")
        return l.take(6)
    }

    fun intent(ctx: Context, spec: String): Intent? {
        val pm = ctx.packageManager
        val i: Intent? = when (spec) {
            "default:camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "default:dialer" -> Intent(Intent.ACTION_DIAL)
            "default:sms" -> Telephony.Sms.getDefaultSmsPackage(ctx)?.let { pm.getLaunchIntentForPackage(it) }
                ?: Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            "default:maps" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS)
            "default:calc" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            "default:settings" -> Intent(Settings.ACTION_SETTINGS)
            else -> if (spec.startsWith("app:")) pm.getLaunchIntentForPackage(spec.removePrefix("app:")) else null
        }
        if (i == null) return null
        return try { if (pm.resolveActivity(i, 0) != null) i else null } catch (_: Throwable) { null }
    }

    fun appLabel(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) {
        pkg
    }

    fun label(ctx: Context, spec: String): String = when (spec) {
        "torch" -> "Latarka"
        "" -> "(puste)"
        "default:camera" -> "Aparat"
        "default:dialer" -> "Telefon"
        "default:sms" -> "Wiadomości"
        "default:maps" -> "Mapy"
        "default:calc" -> "Kalkulator"
        "default:settings" -> "Ustawienia"
        else -> appLabel(ctx, spec.removePrefix("app:"))
    }

    fun icon(ctx: Context, spec: String): Drawable? {
        if (spec == "torch" || spec.isEmpty()) return null
        val pm = ctx.packageManager
        return try {
            if (spec.startsWith("app:")) pm.getApplicationIcon(spec.removePrefix("app:"))
            else intent(ctx, spec)?.let { pm.resolveActivity(it, 0)?.loadIcon(pm) }
        } catch (_: Throwable) {
            null
        }
    }

    /** Ikona aplikacji zmniejszona do [n]×[n] (potem powiększana bez wygładzania = pixel art). */
    fun pixelIcon(ctx: Context, spec: String, n: Int): Bitmap? {
        val d = icon(ctx, spec) ?: return null
        return try {
            val big = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 96, 96)
            d.draw(Canvas(big))
            Bitmap.createScaledBitmap(big, n, n, true)
        } catch (_: Throwable) {
            null
        }
    }
}
