package com.pixelwidget.core

import java.text.Normalizer.Form.NFKD
import java.text.Normalizer.normalize

/** Porównywanie i wyszukiwanie tekstu. */
object Text {
    private val MARKS = Regex("\\p{M}+")

    /** Małe litery bez polskich (i innych) znaków: „Żółć” → „zolc”. */
    fun plain(s: String): String = normalize(s.lowercase(), NFKD).replace(MARKS, "").replace('ł', 'l')
}
