package com.pixelwidget.ui.weather.views

import android.graphics.Color
import com.pixelwidget.data.settings.Config

/** Kolory ekranu pogody. */
object WxTheme {
    val BG = Color.parseColor("#0D111C")
    val CARD = Color.parseColor("#171D2B")
    val CARD2 = Color.parseColor("#1F2738")
    val LINE = Color.parseColor("#2A3346")
    val TXT = Color.parseColor("#F2F5FC")
    val MUTED = Color.parseColor("#95A0B8")
    val RAIN = Color.parseColor("#4FA9FF")

    /** Akcent motywu, o ile jest wystarczająco jasny na ciemnym tle. */
    fun accent(cfg: Config): Int {
        val c = cfg.accentColor; val light = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
        return if (light < 0.4f) Color.parseColor("#7FB8FF") else c
    }
}
