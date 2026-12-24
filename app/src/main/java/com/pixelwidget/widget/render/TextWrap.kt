package com.pixelwidget.widget.render

import android.graphics.Paint

/** Zawijanie tekstu do wierszy (dymki Mochi, klocki z tekstem). */
object TextWrap {
    /** Wiersze mieszczące się w [maxW]; gdy tekst się nie zmieści, ostatni wiersz kończy się „…”. */
    fun wrap(tp: Paint, text: String, maxW: Float, maxLines: Int): List<String> = wrap({ tp.measureText(it) }, text, maxW, maxLines)

    fun wrap(measure: (String) -> Float, text: String, maxW: Float, maxLines: Int): List<String> {
        val tp = Measurer(measure)
        val tokens = ArrayList<String>()
        for (w in text.split(' ', '\n').filter { it.isNotEmpty() }) {
            var rest = w
            while (rest.length > 1 && tp.measureText(rest) > maxW) {
                var n = rest.length - 1
                while (n > 1 && tp.measureText(rest.substring(0, n)) > maxW) n--
                tokens += rest.substring(0, n)
                rest = rest.substring(n)
            }
            tokens += rest
        }
        val out = ArrayList<String>()
        var cur = ""
        var i = 0
        while (i < tokens.size && out.size < maxLines) {
            val cand = if (cur.isEmpty()) tokens[i] else cur + " " + tokens[i]
            if (cur.isEmpty() || tp.measureText(cand) <= maxW) { cur = cand; i++ }
            else { out += cur; cur = "" }
        }
        if (out.size < maxLines && cur.isNotEmpty()) { out += cur; cur = "" }
        if ((i < tokens.size || cur.isNotEmpty()) && out.isNotEmpty()) {
            var last = out.last()
            while (last.length > 1 && tp.measureText("$last…") > maxW) last = last.dropLast(1)
            out[out.size - 1] = last.trimEnd(' ', ',', '.', '—', '-', ':') + "…"
        }
        return out
    }
}

private class Measurer(val f: (String) -> Float) { fun measureText(s: String) = f(s) }
