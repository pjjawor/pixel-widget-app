package com.pixelwidget

/**
 * Emulator terminala zgodny z xterm (podzbiór wystarczający dla bash, vim, nano, htop, mc, tmux, less, top…).
 * Czysty Kotlin, bez Androida — testowany na JVM. Bajty z serwera → [feed]; ekran i historia → [row].
 *
 * Kolory: −1 = domyślny, 0..255 = paleta, bit 24 = RGB. Wszystkie wywołania pod wspólną blokadą [lock].
 */
class Term(cols: Int, rows: Int, private val maxHistory: Int = 5000) {
    companion object {
        const val BOLD = 1; const val DIM = 2; const val ITALIC = 4; const val UNDER = 8
        const val INVERSE = 16; const val STRIKE = 32; const val HIDDEN = 64
        const val DEF = -1
        const val RGB = 1 shl 24
        /** druga połówka szerokiego znaku */
        const val CONT = -1
        const val MAX_COLS = 500; const val MAX_ROWS = 300

        /** Szerokość znaku w komórkach: 0 (łączący), 1 albo 2 (CJK, emoji). */
        fun width(cp: Int): Int = when {
            cp < 0x300 -> 1
            cp in 0x300..0x36F || cp in 0x200B..0x200F || cp in 0x20D0..0x20FF || cp in 0xFE00..0xFE0F || cp == 0xFEFF || cp in 0x1F3FB..0x1F3FF -> 0
            cp in 0x1100..0x115F || cp in 0x2E80..0x303E || cp in 0x3041..0x33FF || cp in 0x3400..0x4DBF || cp in 0x4E00..0x9FFF ||
                cp in 0xA000..0xA4CF || cp in 0xAC00..0xD7A3 || cp in 0xF900..0xFAFF || cp in 0xFE30..0xFE6F || cp in 0xFF00..0xFF60 ||
                cp in 0xFFE0..0xFFE6 || cp in 0x1F300..0x1F64F || cp in 0x1F680..0x1F6FF || cp in 0x1F900..0x1F9FF || cp in 0x20000..0x3FFFD ||
                cp == 0x231A || cp == 0x231B || cp == 0x2705 || cp == 0x274C || cp == 0x2728 || cp == 0x26A1 || cp == 0x2B50 -> 2
            else -> 1
        }

        private val GRAPHICS = mapOf('`' to '◆', 'a' to '▒', 'f' to '°', 'g' to '±', 'j' to '┘', 'k' to '┐', 'l' to '┌', 'm' to '└', 'n' to '┼',
            'o' to '⎺', 'p' to '⎻', 'q' to '─', 'r' to '⎼', 's' to '⎽', 't' to '├', 'u' to '┤', 'v' to '┴', 'w' to '┬', 'x' to '│', 'y' to '≤', 'z' to '≥', '{' to 'π', '|' to '≠', '}' to '£', '~' to '·')
    }

    class Row(n: Int) {
        var ch = IntArray(n) { 32 }
        var fg = IntArray(n) { DEF }
        var bg = IntArray(n) { DEF }
        var at = ByteArray(n)
        /** wiersz przechodzi do następnego (zawinięcie, nie Enter) */
        var wrap = false
        val size get() = ch.size

        fun clear(from: Int, to: Int, bgc: Int) {
            for (i in from.coerceAtLeast(0) until to.coerceAtMost(size)) { ch[i] = 32; fg[i] = DEF; bg[i] = bgc; at[i] = 0 }
        }
        fun copyCell(src: Row, s: Int, d: Int) { ch[d] = src.ch[s]; fg[d] = src.fg[s]; bg[d] = src.bg[s]; at[d] = src.at[s] }
        fun resized(n: Int): Row { val r = Row(n); for (i in 0 until minOf(n, size)) r.copyCell(this, i, i); r.wrap = wrap; return r }
        /** długość bez pustych komórek na końcu */
        fun used(): Int { var n = size; while (n > 0 && ch[n - 1] == 32 && bg[n - 1] == DEF && at[n - 1].toInt() and (UNDER or INVERSE) == 0) n--; return n }
        fun text(from: Int = 0, to: Int = size): String {
            val sb = StringBuilder()
            for (i in from.coerceAtLeast(0) until to.coerceAtMost(size)) if (ch[i] != CONT) sb.appendCodePoint(ch[i])
            return sb.toString()
        }
    }

    val lock = Any()
    var cols = cols; private set
    var rows = rows; private set
    private var main = Array(rows) { Row(cols) }
    private var alt = Array(rows) { Row(cols) }
    private var scr = main
    val history = ArrayDeque<Row>()

    var cx = 0; private set
    var cy = 0; private set
    private var pendingWrap = false
    private var top = 0
    private var bottom = rows - 1
    private var fg = DEF; private var bg = DEF; private var attr = 0
    private var tabs = BooleanArray(MAX_COLS) { it % 8 == 0 }
    private var g0 = false; private var g1 = false; private var useG1 = false

    private class Saved(val x: Int, val y: Int, val fg: Int, val bg: Int, val attr: Int, val g0: Boolean, val g1: Boolean, val useG1: Boolean, val origin: Boolean, val wrap: Boolean)
    private var savedMain: Saved? = null
    private var savedAlt: Saved? = null

    // tryby widoczne na zewnątrz
    var appCursor = false; private set
    var appKeypad = false; private set
    var cursorVisible = true; private set
    /** 0/1/2 blok, 3/4 podkreślenie, 5/6 kreska */
    var cursorStyle = 0; private set
    var bracketedPaste = false; private set
    /** 0 = wył., 1000 kliknięcia, 1002 przeciąganie, 1003 ruch */
    var mouseMode = 0; private set
    var mouseSgr = false; private set
    private var autoWrap = true; private var origin = false; private var insert = false; private var newLineMode = false
    val isAlt get() = scr === alt

    var title = ""; private set
    /** rośnie z każdą zmianą — widok wie, kiedy rysować */
    @Volatile var version = 0L; private set
    /** ile wierszy przybyło w historii od początku (do trzymania pozycji przewinięcia) */
    @Volatile var scrolled = 0L; private set

    /** odpowiedzi do serwera (pozycja kursora itp.) */
    var reply: (ByteArray) -> Unit = {}
    var onBell: () -> Unit = {}
    var onTitle: (String) -> Unit = {}

    /** Wiersz ekranu (0..rows−1) albo historii (−1 = ostatni w historii). */
    fun row(i: Int): Row? = if (i >= 0) scr.getOrNull(i) else history.getOrNull(history.size + i)

    // ---------- UTF-8 ----------

    private var u8need = 0; private var u8 = 0; private var u8min = 0

    fun feed(b: ByteArray, off: Int = 0, len: Int = b.size) = synchronized(lock) {
        for (i in off until off + len) byte(b[i].toInt() and 0xff)
        version++
    }

    fun feed(s: String) = feed(s.toByteArray(Charsets.UTF_8))

    private fun byte(b: Int) {
        if (u8need > 0) {
            if (b and 0xC0 == 0x80) {
                u8 = (u8 shl 6) or (b and 0x3f)
                if (--u8need == 0) put(if (u8 < u8min || u8 > 0x10FFFF || u8 in 0xD800..0xDFFF) 0xFFFD else u8)
                return
            }
            u8need = 0; put(0xFFFD)
        }
        when {
            b < 0x80 -> put(b)
            b in 0xC2..0xDF -> { u8 = b and 0x1f; u8need = 1; u8min = 0x80 }
            b in 0xE0..0xEF -> { u8 = b and 0x0f; u8need = 2; u8min = 0x800 }
            b in 0xF0..0xF4 -> { u8 = b and 0x07; u8need = 3; u8min = 0x10000 }
            else -> put(0xFFFD)
        }
    }

    // ---------- automat stanów ----------

    private enum class St { GROUND, ESC, ESC_INT, CSI, OSC, OSC_ESC, STR, STR_ESC }
    private var st = St.GROUND
    private var inter = ' '
    private val params = IntArray(32); private var np = 0; private var hasDigit = false
    private var sub = 0           // bit i = parametr i oddzielony dwukropkiem
    private var priv = ' '
    private var csiInter = ' '
    private val osc = StringBuilder()

    private fun put(c: Int) {
        when (st) {
            St.OSC, St.OSC_ESC -> { oscChar(c); return }
            St.STR -> { if (c == 0x1b) st = St.STR_ESC else if (c == 0x07 || c == 0x18 || c == 0x1a) st = St.GROUND; return }
            St.STR_ESC -> { st = if (c == '\\'.code) St.GROUND else if (c == 0x1b) St.STR_ESC else St.STR; return }
            else -> {}
        }
        if (c < 0x20) { control(c); return }
        if (c == 0x7f) return
        when (st) {
            St.GROUND -> print(c)
            St.ESC -> esc(c.toChar())
            St.ESC_INT -> { escInt(inter, c.toChar()); st = St.GROUND }
            St.CSI -> csiChar(c)
            else -> {}
        }
    }

    private fun control(c: Int) {
        when (c) {
            0x07 -> onBell()
            0x08 -> { if (cx > 0) cx--; pendingWrap = false }
            0x09 -> { var x = cx + 1; while (x < cols - 1 && !tabs[x]) x++; cx = x.coerceAtMost(cols - 1); pendingWrap = false }
            0x0a, 0x0b, 0x0c -> { index(); if (newLineMode) cx = 0; pendingWrap = false }
            0x0d -> { cx = 0; pendingWrap = false }
            0x0e -> useG1 = true
            0x0f -> useG1 = false
            0x18, 0x1a -> st = St.GROUND
            0x1b -> { st = St.ESC }
        }
    }

    private fun print(c0: Int) {
        var c = c0
        if ((if (useG1) g1 else g0) && c < 0x7f) c = GRAPHICS[c.toChar()]?.code ?: c
        val w = width(c)
        if (w == 0) return          // znaki łączące: pomijamy (litery polskie są złożone)
        if (pendingWrap && autoWrap) { scr[cy].wrap = true; cx = 0; index(); pendingWrap = false }
        if (w == 2 && cx == cols - 1) { if (autoWrap) { scr[cy].wrap = true; cx = 0; index() } else return }
        val r = scr[cy]
        if (insert) for (x in cols - 1 downTo cx + w) r.copyCell(r, x - w, x)
        // nadpisanie połówki szerokiego znaku czyści drugą
        if (r.ch[cx] == CONT && cx > 0) r.ch[cx - 1] = 32
        if (cx + w < cols && r.ch[cx + w] == CONT) r.ch[cx + w] = 32
        r.ch[cx] = c; r.fg[cx] = fg; r.bg[cx] = bg; r.at[cx] = attr.toByte()
        if (w == 2 && cx + 1 < cols) { r.ch[cx + 1] = CONT; r.fg[cx + 1] = fg; r.bg[cx + 1] = bg; r.at[cx + 1] = attr.toByte() }
        last = c
        if (cx + w >= cols) { cx = cols - 1; pendingWrap = true } else cx += w
    }
    private var last = 32

    private fun index() { if (cy == bottom) scrollUp(1) else if (cy < rows - 1) cy++ }
    private fun reverseIndex() { if (cy == top) scrollDown(1) else if (cy > 0) cy-- }

    private fun scrollUp(n0: Int) {
        val n = n0.coerceIn(1, bottom - top + 1)
        repeat(n) {
            val out = scr[top]
            if (scr === main && top == 0) {
                history.addLast(out); scrolled++
                if (history.size > maxHistory) history.removeFirst()
            }
            for (y in top until bottom) scr[y] = scr[y + 1]
            scr[bottom] = Row(cols).also { if (bg != DEF) it.clear(0, cols, bg) }
        }
    }

    private fun scrollDown(n0: Int) {
        val n = n0.coerceIn(1, bottom - top + 1)
        repeat(n) {
            for (y in bottom downTo top + 1) scr[y] = scr[y - 1]
            scr[top] = Row(cols).also { if (bg != DEF) it.clear(0, cols, bg) }
        }
    }

    private fun esc(c: Char) {
        st = St.GROUND
        when (c) {
            '[' -> { st = St.CSI; np = 0; params.fill(0); hasDigit = false; priv = ' '; csiInter = ' '; sub = 0 }
            ']' -> { st = St.OSC; osc.setLength(0) }
            'P', 'X', '^', '_' -> st = St.STR
            '(', ')', '*', '+', '#', ' ', '%', '-', '.', '/' -> { inter = c; st = St.ESC_INT }
            '7' -> save()
            '8' -> restore()
            'D' -> index()
            'E' -> { cx = 0; index() }
            'H' -> tabs[cx] = true
            'M' -> reverseIndex()
            '=' -> appKeypad = true
            '>' -> appKeypad = false
            'c' -> reset()
        }
        if (c in "DEM") pendingWrap = false
    }

    private fun escInt(i: Char, c: Char) {
        when (i) {
            '(' -> g0 = c == '0'
            ')' -> g1 = c == '0'
            '#' -> if (c == '8') for (r in scr) for (x in 0 until cols) { r.ch[x] = 'E'.code; r.fg[x] = DEF; r.bg[x] = DEF; r.at[x] = 0 }
        }
    }

    private fun oscChar(c: Int) {
        if (st == St.OSC_ESC) {
            if (c == '\\'.code) { oscEnd(); st = St.GROUND } else { oscEnd(); st = St.ESC; put(c) }
            return
        }
        when (c) {
            0x07 -> { oscEnd(); st = St.GROUND }
            0x1b -> st = St.OSC_ESC
            0x18, 0x1a -> st = St.GROUND
            else -> if (osc.length < 4096) osc.appendCodePoint(c)
        }
    }

    private fun oscEnd() {
        val s = osc.toString()
        val k = s.substringBefore(';')
        val v = s.substringAfter(';', "")
        when (k) {
            "0", "2" -> { title = v.filter { it >= ' ' }.take(200); onTitle(title) }
            // pytania o kolor tła/tekstu (vim, less): odpowiadamy ciemnym tłem
            "10" -> if (v == "?") reply("\u001b]10;rgb:e6e6/e6e6/e6e6\u001b\\".toByteArray())
            "11" -> if (v == "?") reply("\u001b]11;rgb:1010/1010/1818\u001b\\".toByteArray())
        }
    }

    private fun csiChar(c: Int) {
        when (c) {
            in '0'.code..'9'.code -> { if (np < params.size) params[np] = (params[np] * 10 + (c - 48)).coerceAtMost(99999); hasDigit = true }
            ';'.code -> { if (np < params.size - 1) np++; hasDigit = false }
            ':'.code -> { if (np < params.size - 1) { np++; sub = sub or (1 shl np) }; hasDigit = false }
            in '<'.code..'?'.code -> priv = c.toChar()
            in 0x20..0x2f -> csiInter = c.toChar()
            in 0x40..0x7e -> { st = St.GROUND; csi(c.toChar(), np + 1) }
            else -> st = St.GROUND
        }
    }

    private fun p(i: Int, def: Int = 1) = if (i <= np && params[i] != 0) params[i] else def

    private fun csi(c: Char, n: Int) {
        if (csiInter == ' ' && c == 'q' && priv == ' ') { cursorStyle = params[0]; return }
        if (csiInter == '!' && c == 'p') { softReset(); return }
        if (csiInter == '$' && c == 'p') { reply("\u001b[?${params[0]};0\$y".toByteArray()); return }
        if (csiInter != ' ') return
        if (priv == '?') {
            when (c) {
                'h' -> for (i in 0 until n) mode(params[i], true)
                'l' -> for (i in 0 until n) mode(params[i], false)
                'J' -> eraseDisplay(params[0])
                'K' -> eraseLine(params[0])
                'n' -> if (params[0] == 6) reply("\u001b[?${cy + 1};${cx + 1}R".toByteArray())
            }
            return
        }
        if (priv == '>') { if (c == 'c') reply("\u001b[>41;354;0c".toByteArray()); return }
        if (priv != ' ') return
        if (c !in "mbSTnchl") pendingWrap = false
        when (c) {
            '@' -> { val k = p(0).coerceAtMost(cols - cx); val r = scr[cy]; for (x in cols - 1 downTo cx + k) r.copyCell(r, x - k, x); r.clear(cx, cx + k, bg) }
            'A' -> cy = (cy - p(0)).coerceAtLeast(if (cy >= top) top else 0)
            'B', 'e' -> cy = (cy + p(0)).coerceAtMost(if (cy <= bottom) bottom else rows - 1)
            'C', 'a' -> cx = (cx + p(0)).coerceAtMost(cols - 1)
            'D' -> cx = (cx - p(0)).coerceAtLeast(0)
            'E' -> { cx = 0; cy = (cy + p(0)).coerceAtMost(if (cy <= bottom) bottom else rows - 1) }
            'F' -> { cx = 0; cy = (cy - p(0)).coerceAtLeast(if (cy >= top) top else 0) }
            'G', '`' -> cx = (p(0) - 1).coerceIn(0, cols - 1)
            'H', 'f' -> goto(p(0) - 1, p(1) - 1)
            'I' -> repeat(p(0).coerceAtMost(cols)) { control(9) }
            'J' -> eraseDisplay(params[0])
            'K' -> eraseLine(params[0])
            'L' -> if (cy in top..bottom) { val t = top; top = cy; scrollDown(p(0)); top = t; cx = 0 }
            'M' -> if (cy in top..bottom) { val t = top; top = cy; deleteTop(p(0)); top = t; cx = 0 }
            'P' -> { val k = p(0).coerceAtMost(cols - cx); val r = scr[cy]; for (x in cx until cols - k) r.copyCell(r, x + k, x); r.clear(cols - k, cols, bg) }
            'S' -> scrollUp(p(0))
            'T' -> scrollDown(p(0))
            'X' -> scr[cy].clear(cx, cx + p(0), bg)
            'Z' -> repeat(p(0).coerceAtMost(cols)) { var x = cx - 1; while (x > 0 && !tabs[x]) x--; cx = x.coerceAtLeast(0) }
            'b' -> repeat(p(0).coerceAtMost(cols * rows)) { print(last) }
            'c' -> reply("\u001b[?62;22c".toByteArray())
            'd' -> cy = ((p(0) - 1) + if (origin) top else 0).coerceIn(0, rows - 1)
            'g' -> if (params[0] == 3) tabs.fill(false) else if (params[0] == 0) tabs[cx] = false
            'h' -> for (i in 0 until n) when (params[i]) { 4 -> insert = true; 20 -> newLineMode = true }
            'l' -> for (i in 0 until n) when (params[i]) { 4 -> insert = false; 20 -> newLineMode = false }
            'm' -> sgr(n)
            'n' -> when (params[0]) { 5 -> reply("\u001b[0n".toByteArray()); 6 -> reply("\u001b[${cy + 1 - (if (origin) top else 0)};${cx + 1}R".toByteArray()) }
            'r' -> { val t = p(0) - 1; val b = p(1, rows).coerceAtMost(rows) - 1; if (t in 0 until b) { top = t; bottom = b; goto(0, 0) } }
            's' -> save()
            'u' -> restore()
        }
    }

    /** CSI M: usunięte wiersze nie idą do historii. */
    private fun deleteTop(n: Int) {
        val k = n.coerceIn(1, bottom - top + 1)
        repeat(k) { for (y in top until bottom) scr[y] = scr[y + 1]; scr[bottom] = Row(cols).also { if (bg != DEF) it.clear(0, cols, bg) } }
    }

    private fun goto(y: Int, x: Int) {
        cy = if (origin) (y + top).coerceIn(top, bottom) else y.coerceIn(0, rows - 1)
        cx = x.coerceIn(0, cols - 1); pendingWrap = false
    }

    private fun eraseDisplay(m: Int) {
        when (m) {
            0 -> { scr[cy].clear(cx, cols, bg); scr[cy].wrap = false; for (y in cy + 1 until rows) { scr[y].clear(0, cols, bg); scr[y].wrap = false } }
            1 -> { for (y in 0 until cy) { scr[y].clear(0, cols, bg); scr[y].wrap = false }; scr[cy].clear(0, cx + 1, bg) }
            2 -> for (r in scr) { r.clear(0, cols, bg); r.wrap = false }
            3 -> history.clear()
        }
    }

    private fun eraseLine(m: Int) {
        val r = scr[cy]
        when (m) { 0 -> { r.clear(cx, cols, bg); r.wrap = false }; 1 -> r.clear(0, cx + 1, bg); 2 -> { r.clear(0, cols, bg); r.wrap = false } }
    }

    private fun mode(m: Int, on: Boolean) {
        when (m) {
            1 -> appCursor = on
            6 -> { origin = on; goto(0, 0) }
            7 -> autoWrap = on
            25 -> cursorVisible = on
            1000, 1002, 1003 -> mouseMode = if (on) m else 0
            1006 -> mouseSgr = on
            2004 -> bracketedPaste = on
            47, 1047 -> alternate(on, clear = m == 1047)
            1048 -> if (on) save() else restore()
            1049 -> if (on) { if (!isAlt) save(); alternate(true, true) } else if (isAlt) { alternate(false, false); restore() }
        }
    }

    private fun alternate(on: Boolean, clear: Boolean) {
        if (on == isAlt) return
        scr = if (on) alt else main
        if (on && clear) for (r in alt) { r.clear(0, cols, DEF); r.wrap = false }
        top = 0; bottom = rows - 1; pendingWrap = false
    }

    private fun save() { val s = Saved(cx, cy, fg, bg, attr, g0, g1, useG1, origin, pendingWrap); if (isAlt) savedAlt = s else savedMain = s }
    private fun restore() {
        val s = (if (isAlt) savedAlt else savedMain)
        if (s == null) { goto(0, 0); return }
        cx = s.x.coerceIn(0, cols - 1); cy = s.y.coerceIn(0, rows - 1); fg = s.fg; bg = s.bg; attr = s.attr; g0 = s.g0; g1 = s.g1; useG1 = s.useG1; origin = s.origin
        pendingWrap = s.wrap && cx == cols - 1
    }

    private fun softReset() {
        fg = DEF; bg = DEF; attr = 0; insert = false; origin = false; autoWrap = true; appCursor = false; appKeypad = false; cursorVisible = true
        top = 0; bottom = rows - 1; g0 = false; g1 = false; useG1 = false; pendingWrap = false
    }

    private fun reset() {
        softReset(); scr = main; mouseMode = 0; mouseSgr = false; bracketedPaste = false; newLineMode = false; cursorStyle = 0
        for (r in main) { r.clear(0, cols, DEF); r.wrap = false }
        for (r in alt) { r.clear(0, cols, DEF); r.wrap = false }
        cx = 0; cy = 0; tabs = BooleanArray(MAX_COLS) { it % 8 == 0 }; savedMain = null; savedAlt = null
    }

    private fun sgr(n: Int) {
        var i = 0
        while (i < n) {
            when (val v = params[i]) {
                0 -> { fg = DEF; bg = DEF; attr = 0 }
                1 -> attr = attr or BOLD
                2 -> attr = attr or DIM
                3 -> attr = attr or ITALIC
                4 -> { // 4:0 = bez podkreślenia, 4:3 = faliste
                    if (i + 1 < n && sub and (1 shl (i + 1)) != 0) { i++; attr = if (params[i] == 0) attr and UNDER.inv() else attr or UNDER } else attr = attr or UNDER
                }
                5, 6 -> {}
                7 -> attr = attr or INVERSE
                8 -> attr = attr or HIDDEN
                9 -> attr = attr or STRIKE
                21 -> attr = attr or UNDER
                22 -> attr = attr and (BOLD or DIM).inv()
                23 -> attr = attr and ITALIC.inv()
                24 -> attr = attr and UNDER.inv()
                27 -> attr = attr and INVERSE.inv()
                28 -> attr = attr and HIDDEN.inv()
                29 -> attr = attr and STRIKE.inv()
                in 30..37 -> fg = v - 30
                39 -> fg = DEF
                in 40..47 -> bg = v - 40
                49 -> bg = DEF
                in 90..97 -> fg = v - 90 + 8
                in 100..107 -> bg = v - 100 + 8
                38, 48, 58 -> {
                    val colon = i + 1 < n && sub and (1 shl (i + 1)) != 0
                    var col = DEF
                    if (i + 1 < n && params[i + 1] == 5) { col = params.getOrElse(i + 2) { 0 }.coerceIn(0, 255); i += 2 }
                    else if (i + 1 < n && params[i + 1] == 2) {
                        // 38:2::r:g:b ma dodatkowe puste pole
                        val extra = if (colon) { var k = i + 1; while (k + 1 < n && sub and (1 shl (k + 1)) != 0) k++; if (k - i >= 5) 1 else 0 } else 0
                        fun q(k: Int) = params.getOrElse(i + 2 + extra + k) { 0 }.coerceIn(0, 255)
                        col = RGB or (q(0) shl 16) or (q(1) shl 8) or q(2); i += 4 + extra
                    }
                    if (v == 38) fg = col else if (v == 48) bg = col
                }
            }
            i++
        }
    }

    // ---------- zmiana rozmiaru ----------

    /** Nowy rozmiar; zawinięte wiersze głównego ekranu i historii są układane od nowa. */
    fun resize(nc0: Int, nr0: Int) = synchronized(lock) {
        val nc = nc0.coerceIn(4, MAX_COLS); val nr = nr0.coerceIn(2, MAX_ROWS)
        if (nc == cols && nr == rows) return@synchronized
        val wasAlt = isAlt
        // główny ekran: wiersze logiczne z historii i ekranu
        val curX: Int; val curY: Int
        if (wasAlt) { curX = savedMain?.x ?: 0; curY = savedMain?.y ?: 0 } else { curX = cx; curY = cy }
        val all = ArrayList<Row>(history); val hs = all.size
        var lastUsed = rows - 1
        while (lastUsed > curY && main[lastUsed].used() == 0) lastUsed--
        for (y in 0..lastUsed) all += main[y]
        val curAbs = hs + curY
        val out = ArrayList<Row>()
        var ncx = 0; var ncy = 0
        if (nc == cols) { out += all; ncx = curX; ncy = curAbs } else {
            var i = 0
            while (i < all.size) {
                // zbierz wiersz logiczny
                var j = i; while (j < all.size - 1 && all[j].wrap) j++
                var total = 0
                for (k in i..j) total += if (k < j) all[k].size else maxOf(all[k].used(), if (curAbs == k) curX else 0)
                val joined = Row(maxOf(total, 1)); var o = 0; var curOff = -1
                for (k in i..j) {
                    if (k == curAbs) curOff = o + curX
                    val len = if (k < j) all[k].size else total - o
                    for (x in 0 until minOf(len, all[k].size)) joined.copyCell(all[k], x, o + x)
                    o += len
                }
                var x = 0
                val firstOut = out.size
                do {
                    val r = Row(nc); var len = minOf(nc, total - x)
                    if (x + len < total && joined.ch[x + len] == CONT) len--   // nie rozcinaj szerokiego znaku
                    for (q in 0 until len) r.copyCell(joined, x + q, q)
                    if (curOff >= x && (curOff > 0 || out.size == firstOut)) { ncy = out.size; ncx = (curOff - x).coerceAtMost(nc - 1) }
                    x += maxOf(len, 1)
                    r.wrap = x < total
                    out += r
                } while (x < total)
                i = j + 1
            }
        }
        // ostatnie nr wierszy to ekran, ale kursor musi być widoczny
        var start = maxOf(0, out.size - nr)
        if (ncy < start) start = ncy
        history.clear()
        for (k in maxOf(0, start - maxHistory) until start) history.addLast(out[k])
        val nm = Array(nr) { y -> out.getOrNull(start + y) ?: Row(nc) }
        val na = Array(nr) { y -> alt.getOrNull(y)?.resized(nc) ?: Row(nc) }
        main = nm; alt = na
        scr = if (wasAlt) alt else main
        cols = nc; rows = nr; top = 0; bottom = nr - 1; pendingWrap = false
        val my = (ncy - start).coerceIn(0, nr - 1); val mx = ncx.coerceIn(0, nc - 1)
        if (wasAlt) { savedMain = savedMain?.let { Saved(mx, my, it.fg, it.bg, it.attr, it.g0, it.g1, it.useG1, it.origin, false) }; cx = cx.coerceIn(0, nc - 1); cy = cy.coerceIn(0, nr - 1) }
        else { cx = mx; cy = my }
        version++
    }

    // ---------- tekst ----------

    /** Zaznaczony tekst: wiersze jak w [row] (ujemne = historia), zawinięcia sklejone. */
    fun text(y0: Int, x0: Int, y1: Int, x1: Int): String = synchronized(lock) {
        val sb = StringBuilder()
        for (y in y0..y1) {
            val r = row(y) ?: continue
            val a = if (y == y0) x0 else 0
            val b = if (y == y1) x1 + 1 else r.size
            val s = r.text(a, b)
            if (r.wrap && y < y1) sb.append(s) else { sb.append(s.trimEnd()); if (y < y1) sb.append('\n') }
        }
        sb.toString()
    }

    fun allText(): String = synchronized(lock) { text(-history.size, 0, rows - 1, cols - 1).trimEnd() }
    fun screenText(): String = synchronized(lock) { (0 until rows).joinToString("\n") { scr[it].text().trimEnd() }.trimEnd() }

    /** Czyści ekran i historię (przycisk „Wyczyść”). */
    fun wipe() = synchronized(lock) { history.clear(); version++ }
}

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
