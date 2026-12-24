package com.pixelwidget.domain.mochi

import com.pixelwidget.core.Text
import com.pixelwidget.data.device.BandData

/** Rozpoznawanie kapel rock/metal (baza z mochi_bands.py). */
object Bands {
    private val map: Map<String, Pair<String, Boolean>> by lazy {
        val m = HashMap<String, Pair<String, Boolean>>()
        for (item in BandData.RAW.split(';')) {
            val s = item.trim()
            val eq = s.lastIndexOf('=')
            if (eq <= 0) continue
            val amb = s.startsWith("!")
            m[s.substring(if (amb) 1 else 0, eq)] = s.substring(eq + 1) to amb
        }
        m
    }

    fun norm(s: String): String {
        var t = s.lowercase().replace("ł", "l").replace("ø", "o").replace("ß", "ss").replace("æ", "ae")
            .replace("'", "").replace("’", "").replace(".", "").replace("!", "")
        t = Text.plain(t)
        return t.replace(Regex("[^a-z0-9]+"), " ").trim()
    }

    /** Gatunek (black, death, thrash, heavy, power, doom, folk, punk, glam, hard, rock, synth…) albo null. */
    fun genre(title: String, artist: String): String? {
        val a = norm(artist)
        map[a]?.let { return it.first }
        // wykonawca typu "Behemoth - Topic", "Mgła, Furia"
        for (part in a.split(" topic", " official", ",", " x ", " feat", " ft ").map { it.trim() }) {
            map[part]?.let { return it.first }
        }
        val t = norm(title)
        val dash = title.indexOf(" - ")
        if (dash > 0) map[norm(title.substring(0, dash))]?.let { return it.first }
        // nazwa gdzieś w tytule: tylko jednoznaczne, co najmniej 2 słowa albo 6 liter
        val words = t.split(' ')
        for (n in 3 downTo 1) {
            for (i in 0..words.size - n) {
                val key = words.subList(i, i + n).joinToString(" ")
                val hit = map[key] ?: continue
                if (!hit.second && (n > 1 || key.length >= 6)) return hit.first
            }
        }
        return null
    }
}
