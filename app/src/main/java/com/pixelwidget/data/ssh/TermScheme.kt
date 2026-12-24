package com.pixelwidget.data.ssh

import com.pixelwidget.core.terminal.Term

/** Kolory terminala: tło, tekst, kursor i 16 kolorów podstawowych. */
class TermScheme(val id: String, val name: String, val bg: Int, val fg: Int, val cursor: Int, val ansi: IntArray) {
    companion object {
        private fun c(s: String) = s.split(' ').map { (0xFF000000 or it.toLong(16)).toInt() }.toIntArray()
        private fun s(id: String, name: String, base: String, ansi: String): TermScheme { val b = c(base); return TermScheme(id, name, b[0], b[1], b[2], c(ansi)) }
        val ALL = listOf(
            s("pixel", "Pixel (aplikacja)", "120E1A F4ECFF FF8FB8", "3A3049 FF6B8B 50E3A4 FFC857 7AA7FF D68CFF 5FD7E8 D9CFEA 7D6F99 FF94AB 86F2C3 FFDD8A A6C4FF E6B3FF 97ECF7 FFFFFF"),
            s("dark", "Ciemny", "101010 E6E6E6 FFFFFF", "2E2E2E E5534B 57AB5A DAAA3F 539BF5 B083F0 39C5CF CFCFCF 6E7681 FF938A 6BC46D F2CC60 6CB6FF DCBDFB 56D4DD FFFFFF"),
            s("matrix", "Matrix", "000A00 7CFF9B 00FF66", "0E2A14 FF6B6B 39FF6A D7FF5A 5AB8FF C08BFF 4FFFD0 B8FFC8 4F8A5C FF9C9C 8CFFA8 EBFF9C 9CD6FF DDBBFF A0FFE6 FFFFFF"),
            s("solar", "Solarized", "002B36 93A1A1 EEE8D5", "073642 DC322F 859900 B58900 268BD2 D33682 2AA198 EEE8D5 586E75 CB4B16 A3BE00 D9A520 5FAFE8 8C8FD6 5AC8BE FDF6E3"),
            s("amber", "Bursztyn (retro)", "160D00 FFB84D FFD48A", "3A2400 FF7A4D C9D24D FFD24D C99A5A E89A6B D9C08A FFD9A0 8A6A3A FFA07A E4EC80 FFE28A E0BC85 F7BE98 F0DDB4 FFF3DC"),
            s("light", "Jasny", "FAFAF7 24292F 0550AE", "24292F B3261E 116329 7D4E00 0550AE 6639BA 1B6F77 57606A 57606A A40E26 1A7F37 633C01 0969DA 8250DF 0A5D66 1F2328"),
        )
        fun byId(id: String) = ALL.firstOrNull { it.id == id } ?: ALL[0]
    }

    /** Składowa sześcianu 6×6×6 palety 256 kolorów. */
    private fun lv(x: Int): Int = if (x == 0) 0 else 55 + x * 40
    private fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    fun color(v: Int, def: Int): Int {
        if (v == Term.DEF) return def
        if (v and Term.RGB != 0) return (0xFF shl 24) or (v and 0xFFFFFF)
        if (v < 16) return ansi[v]
        if (v < 232) { val k = v - 16; return rgb(lv(k / 36), lv(k / 6 % 6), lv(k % 6)) }
        val g = 8 + (v - 232) * 10
        return rgb(g, g, g)
    }
}
