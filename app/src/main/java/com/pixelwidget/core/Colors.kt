package com.pixelwidget.core

import android.graphics.Color

/** Liczenie na kolorach (bez interfejsu). */
object Colors {
    /** Biały albo ciemny tekst — ten z lepszym kontrastem do tła [bg]. */
    fun onColor(bg: Int): Int {
        fun ch(c: Int): Double { val v = c / 255.0; return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) }
        val l = 0.2126 * ch(Color.red(bg)) + 0.7152 * ch(Color.green(bg)) + 0.0722 * ch(Color.blue(bg))
        // kontrast z bielą: 1.05/(l+0.05); z prawie czarnym (#1A1A1A, l≈0.01): (l+0.05)/0.06
        return if (1.05 / (l + 0.05) >= (l + 0.05) / 0.06) Color.WHITE else Color.parseColor("#1A1A1A")
    }
}
