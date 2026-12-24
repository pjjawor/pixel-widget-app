package com.pixelwidget.core.terminal

/** Klawisze specjalne → sekwencje xterm (z Ctrl/Alt/Shift). */
object TermKeys {
    fun mod(shift: Boolean, alt: Boolean, ctrl: Boolean) = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)

    fun seq(key: String, appCursor: Boolean, shift: Boolean = false, alt: Boolean = false, ctrl: Boolean = false): String? {
        val m = mod(shift, alt, ctrl)
        fun cur(c: Char) = if (m > 1) "\u001b[1;$m$c" else if (appCursor) "\u001bO$c" else "\u001b[$c"
        fun til(n: Int) = if (m > 1) "\u001b[$n;$m~" else "\u001b[$n~"
        return when (key) {
            "UP" -> cur('A'); "DOWN" -> cur('B'); "RIGHT" -> cur('C'); "LEFT" -> cur('D')
            "HOME" -> cur('H'); "END" -> cur('F')
            "INS" -> til(2); "DEL" -> til(3); "PGUP" -> til(5); "PGDN" -> til(6)
            "ESC" -> "\u001b"
            "TAB" -> if (shift) "\u001b[Z" else "\t"
            "ENTER" -> if (alt) "\u001b\r" else "\r"
            "BKSP" -> (if (alt) "\u001b" else "") + if (ctrl) "\b" else "\u007f"
            "F1", "F2", "F3", "F4" -> { val c = "PQRS"[key[1] - '1']; if (m > 1) "\u001b[1;$m$c" else "\u001bO$c" }
            "F5" -> til(15); "F6" -> til(17); "F7" -> til(18); "F8" -> til(19); "F9" -> til(20); "F10" -> til(21); "F11" -> til(23); "F12" -> til(24)
            else -> null
        }
    }

    /** Zwykły tekst z Ctrl/Alt: Ctrl+C → 0x03 itd. */
    fun text(s: String, alt: Boolean, ctrl: Boolean): String {
        val t = if (ctrl && s.length == 1) when (val c = s[0].lowercaseChar()) {
            in 'a'..'z' -> (c - 'a' + 1).toChar().toString()
            ' ', '2', '@' -> "\u0000"
            '[', '3' -> "\u001b"; '\\', '4' -> "\u001c"; ']', '5' -> "\u001d"; '6', '^' -> "\u001e"; '/', '7', '_', '-' -> "\u001f"; '8', '?' -> "\u007f"
            else -> s
        } else s
        return if (alt) "\u001b$t" else t
    }

    /** Wklejanie: Enter jako CR, przy trybie „bracketed paste” w znacznikach (bez możliwości wyjścia z nich). */
    fun paste(s: String, bracketed: Boolean): String {
        val t = s.replace("\r\n", "\n").replace('\n', '\r')
        return if (bracketed) "\u001b[200~" + t.replace("\u001b", "") + "\u001b[201~" else t
    }
}
