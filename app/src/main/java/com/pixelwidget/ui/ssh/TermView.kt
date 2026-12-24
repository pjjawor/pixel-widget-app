package com.pixelwidget.ui.ssh

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.InputType
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.OverScroller
import com.pixelwidget.core.Colors
import com.pixelwidget.core.terminal.Term
import com.pixelwidget.core.terminal.TermKeys
import com.pixelwidget.data.ssh.TermScheme
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * Ekran terminala: rysuje [Term], przewija historię palcem, powiększa dwoma palcami, zaznacza tekst
 * przytrzymaniem i zbiera wpisywanie z klawiatury (ekranowej i fizycznej).
 */
class TermView(ctx: Context) : View(ctx) {
    var term: Term? = null
        set(v) { field = v; scroll = 0; clearSelection(); lastScrolled = v?.scrolled ?: 0L; relayout(); invalidate() }
    var scheme = TermScheme.ALL[0]; set(v) { field = v; invalidate() }
    var fontSp = 13f; set(v) { field = v.coerceIn(6f, 30f); measureFont(); relayout(); invalidate() }
    var blink = true

    /** tekst / klawisz do wysłania */
    var onText: (String) -> Unit = {}
    var onKey: (key: String, shift: Boolean, alt: Boolean, ctrl: Boolean) -> Unit = { _, _, _, _ -> }
    var onSize: (cols: Int, rows: Int) -> Unit = { _, _ -> }
    var onFont: (Float) -> Unit = {}
    var onSelection: (Boolean) -> Unit = {}
    var onRaw: (ByteArray) -> Unit = {}
    var onLink: (String) -> Unit = {}

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private val bgp = Paint()
    private val box = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cw = 10f; private var ch = 20f; private var base = 15f
    private val pad = 4 * resources.displayMetrics.density
    /** o ile wierszy przewinięto w górę (0 = na dole) */
    private var scroll = 0
    private var lastScrolled = 0L
    private var rest = 0f
    private val scroller = OverScroller(ctx)
    private var flingY = 0

    private val bold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    private val italic = Typeface.create(Typeface.MONOSPACE, Typeface.ITALIC)

    init {
        isFocusable = true; isFocusableInTouchMode = true
        contentDescription = "Terminal"
        measureFont()
    }

    private fun measureFont() {
        p.textSize = fontSp * resources.displayMetrics.scaledDensity
        p.typeface = Typeface.MONOSPACE
        cw = p.measureText("MMMMMMMMMM") / 10f
        val fm = p.fontMetrics
        ch = ceil(fm.descent - fm.ascent); base = -fm.ascent
    }

    private fun relayout() {
        if (width == 0 || height == 0) return
        val c = ((width - 2 * pad) / cw).toInt().coerceIn(4, Term.MAX_COLS)
        val r = ((height - 2 * pad) / ch).toInt().coerceIn(2, Term.MAX_ROWS)
        onSize(c, r)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { relayout() }

    /** Po nowych danych z serwera. */
    fun refresh() {
        val t = term ?: return
        // czytasz historię? widok stoi w miejscu mimo nowych linii
        val d = (t.scrolled - lastScrolled).toInt(); lastScrolled = t.scrolled
        if (scroll > 0 && d > 0) scroll = (scroll + d).coerceAtMost(synchronized(t.lock) { t.history.size })
        blinkOn = true
        invalidate()
    }

    fun toBottom() { scroll = 0; invalidate() }
    val scrolledBack get() = scroll > 0

    // ---------- kursor ----------

    private var blinkOn = true
    private val blinker = object : Runnable { override fun run() { blinkOn = !blinkOn; if (blink && isAttachedToWindow) { invalidate(); postDelayed(this, 530) } } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (blink) postDelayed(blinker, 530) }
    override fun onDetachedFromWindow() { removeCallbacks(blinker); super.onDetachedFromWindow() }

    // ---------- rysowanie ----------

    override fun onDraw(c: Canvas) {
        val t = term
        c.drawColor(scheme.bg)
        if (t == null) return
        synchronized(t.lock) {
            scroll = scroll.coerceIn(0, t.history.size)
            for (y in 0 until t.rows) { val r = t.row(y - scroll) ?: continue; drawRow(c, r, y, t) }
            val cy = t.cy + scroll
            if (t.cursorVisible && cy < t.rows) {
                val on = !blink || blinkOn || !isFocused
                if (on) drawCursor(c, t, cy)
            }
            if (scroll > 0) {
                val h = height.toFloat(); val tot = (t.history.size + t.rows).toFloat()
                val bh = max(24 * resources.displayMetrics.density, h * t.rows / tot); val by = (h - bh) * (1f - scroll / t.history.size.toFloat().coerceAtLeast(1f))
                bgp.color = (scheme.fg and 0xFFFFFF) or 0x66000000
                c.drawRect(width - 3 * resources.displayMetrics.density, by, width.toFloat(), by + bh, bgp)
            }
        }
        if (sel) { drawHandle(c, sx, sy, true); drawHandle(c, ex + 1, ey, false) }
    }

    private fun drawCursor(c: Canvas, t: Term, y: Int) {
        val x = pad + t.cx * cw; val top = pad + y * ch
        bgp.color = scheme.cursor
        when (t.cursorStyle) {
            3, 4 -> c.drawRect(x, top + ch - max(2f, ch * 0.12f), x + cw, top + ch, bgp)
            5, 6 -> c.drawRect(x, top, x + max(2f, cw * 0.15f), top + ch, bgp)
            else -> if (isFocused) {
                c.drawRect(x, top, x + cw, top + ch, bgp)
                val r = t.row(t.cy) ?: return
                val cp = r.ch.getOrElse(t.cx) { 32 }
                if (cp > 32) { p.color = scheme.bg; p.typeface = Typeface.MONOSPACE; glyph(c, cp, x, top, cw) }
            } else { box.style = Paint.Style.STROKE; box.strokeWidth = 2f; box.color = scheme.cursor; c.drawRect(x + 1, top + 1, x + cw - 1, top + ch - 1, box); box.style = Paint.Style.FILL }
        }
    }

    private val sb = StringBuilder()

    private fun drawRow(c: Canvas, r: Term.Row, y: Int, t: Term) {
        val top = pad + y * ch
        val abs = absOf(y, t)
        var x = 0; val n = minOf(r.size, t.cols)
        while (x < n) {
            val fg0 = r.fg[x]; val bg0 = r.bg[x]; val at = r.at[x].toInt(); val s0 = selected(x, abs)
            var e = x + 1
            while (e < n && r.fg[e] == fg0 && r.bg[e] == bg0 && r.at[e].toInt() == at && selected(e, abs) == s0) e++
            // pogrubienie rozjaśnia 8 podstawowych kolorów (jak w większości terminali)
            var fg = scheme.color(if (at and Term.BOLD != 0 && fg0 in 0..7) fg0 + 8 else fg0, scheme.fg)
            var bg = scheme.color(bg0, scheme.bg)
            if (at and Term.INVERSE != 0) { val q = fg; fg = bg; bg = q }
            if (at and Term.DIM != 0) fg = mix(fg, bg, 0.4f)
            if (s0) { bg = mix(scheme.cursor, scheme.bg, 0.45f); fg = Colors.onColor(bg) }
            if (bg != scheme.bg) { bgp.color = bg; c.drawRect(pad + x * cw, top, pad + e * cw + 0.5f, top + ch, bgp) }
            if (at and Term.HIDDEN == 0) {
                p.color = fg
                p.typeface = if (at and Term.BOLD != 0) bold else if (at and Term.ITALIC != 0) italic else Typeface.MONOSPACE
                runText(c, r, x, e, top)
                if (at and Term.UNDER != 0) { bgp.color = fg; c.drawRect(pad + x * cw, top + ch - max(1f, ch * 0.07f), pad + e * cw, top + ch, bgp) }
                if (at and Term.STRIKE != 0) { bgp.color = fg; c.drawRect(pad + x * cw, top + ch * 0.52f, pad + e * cw, top + ch * 0.52f + max(1f, ch * 0.06f), bgp) }
            }
            x = e
        }
    }

    /** Zwykły tekst rysujemy ciągiem, a znaki spoza podstawowej łaciny pojedynczo w swoich komórkach. */
    private fun runText(c: Canvas, r: Term.Row, a: Int, b: Int, top: Float) {
        var x = a
        while (x < b) {
            val cp = r.ch[x]
            if (cp == 32 || cp == Term.CONT) { x++; continue }
            if (cp < 0x250) {
                sb.setLength(0); val s = x
                while (x < b && r.ch[x] in 32..0x24F) { sb.append(r.ch[x].toChar()); x++ }
                c.drawText(sb, 0, sb.length, pad + s * cw, top + base, p)
            } else { glyph(c, cp, pad + x * cw, top, if (x + 1 < r.size && r.ch[x + 1] == Term.CONT) cw * 2 else cw); x++ }
        }
    }

    private fun glyph(c: Canvas, cp: Int, x: Float, top: Float, w: Float) {
        if (cp in 0x2500..0x259F && boxChar(c, cp, x, top, w)) return
        val s = String(Character.toChars(cp)); val m = p.measureText(s)
        if (m > w * 1.05f) { p.textScaleX = w / m; c.drawText(s, x, top + base, p); p.textScaleX = 1f } else c.drawText(s, x + (w - m) / 2, top + base, p)
    }

    /** Ramki i bloki rysowane kreskami: stykają się bez przerw (htop, mc, tmux). */
    private fun boxChar(c: Canvas, cp: Int, x: Float, y: Float, w: Float): Boolean {
        box.color = p.color; box.style = Paint.Style.FILL
        val h = ch
        when (cp) {
            0x2588 -> { c.drawRect(x, y, x + w + 0.5f, y + h, box); return true }
            0x2580 -> { c.drawRect(x, y, x + w + 0.5f, y + h / 2, box); return true }
            in 0x2581..0x2587 -> { c.drawRect(x, y + h * (0x2588 - cp) / 8f, x + w + 0.5f, y + h, box); return true }
            in 0x2589..0x258F -> { c.drawRect(x, y, x + w * (0x2590 - cp) / 8f, y + h, box); return true }
            0x2590 -> { c.drawRect(x + w / 2, y, x + w + 0.5f, y + h, box); return true }
            0x2591, 0x2592, 0x2593 -> { box.alpha = 64 * (cp - 0x2590); c.drawRect(x, y, x + w + 0.5f, y + h, box); box.alpha = 255; return true }
        }
        val d = DIRS[cp] ?: return false
        val th = max(1.5f, w * 0.12f) * if (d and 16 != 0) 1.9f else 1f
        val mx = x + w / 2; val my = y + h / 2
        if (d and 1 != 0) c.drawRect(mx - th / 2, y, mx + th / 2, my + th / 2, box)
        if (d and 2 != 0) c.drawRect(mx - th / 2, my - th / 2, x + w + 0.5f, my + th / 2, box)
        if (d and 4 != 0) c.drawRect(mx - th / 2, my - th / 2, mx + th / 2, y + h, box)
        if (d and 8 != 0) c.drawRect(x, my - th / 2, mx + th / 2, my + th / 2, box)
        return true
    }

    private fun mix(a: Int, b: Int, k: Float): Int {
        fun m(s: Int) = (((a shr s and 255) * (1 - k) + (b shr s and 255) * k).toInt()) shl s
        return (0xFF shl 24) or m(16) or m(8) or m(0)
    }

    // ---------- zaznaczanie ----------
    // wiersze w numeracji bezwzględnej (liczba przewiniętych linii + wiersz ekranu) — zaznaczenie nie ucieka przy nowych danych

    private var sel = false
    private var sx = 0; private var sy = 0L; private var ex = 0; private var ey = 0L
    private var drag = 0   // 1 = początek, 2 = koniec
    val hasSelection get() = sel

    private fun absOf(y: Int, t: Term) = t.scrolled + y - scroll
    private fun selected(x: Int, y: Long): Boolean = sel && (y > sy || (y == sy && x >= sx)) && (y < ey || (y == ey && x <= ex))

    fun clearSelection() { if (sel) { sel = false; onSelection(false); invalidate() } }
    fun selectAll() { val t = term ?: return; synchronized(t.lock) { sel = true; sx = 0; sy = t.scrolled - t.history.size; ex = t.cols - 1; ey = t.scrolled + t.rows - 1 }; onSelection(true); invalidate() }
    fun selectedText(): String { val t = term ?: return ""; return synchronized(t.lock) { t.text((sy - t.scrolled).toInt(), sx, (ey - t.scrolled).toInt(), ex) }.trimEnd() }

    private fun cell(px: Float, py: Float): Pair<Int, Int> { val t = term!!; return ((px - pad) / cw).toInt().coerceIn(0, t.cols - 1) to ((py - pad) / ch).toInt().coerceIn(0, t.rows - 1) }

    private fun wordAt(x: Int, y: Int) {
        val t = term ?: return
        synchronized(t.lock) {
            val r = t.row(y - scroll) ?: return
            fun w(i: Int) = r.ch[i].let { it > 32 && it.toChar() !in "\"'`()[]{}<>|;," }
            var a = x; var b = x
            if (w(x)) { while (a > 0 && w(a - 1)) a--; while (b < r.size - 1 && w(b + 1)) b++ }
            sel = true; sx = a; ex = b; sy = absOf(y, t); ey = sy
        }
    }

    private fun handlePos(x: Int, y: Long): Pair<Float, Float> { val t = term ?: return 0f to 0f; return (pad + x * cw) to (pad + (y - t.scrolled + scroll + 1) * ch) }
    private fun drawHandle(c: Canvas, x: Int, y: Long, start: Boolean) {
        val (hx, hy) = handlePos(x, y); val d = resources.displayMetrics.density
        box.style = Paint.Style.FILL; box.color = scheme.cursor
        c.drawCircle(hx + (if (start) -5 else 5) * d, hy + 6 * d, 8 * d, box)
        c.drawRect(RectF(hx - d, hy - ch, hx + d, hy + 3 * d), box)
    }

    // ---------- dotyk ----------

    private var scaling = false
    private val scale = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var acc = 1f
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { scaling = true; acc = 1f; return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            acc *= d.scaleFactor
            val n = (fontSp * acc * 2).toInt() / 2f
            if (abs(n - fontSp) >= 0.5f) { acc = fontSp * acc / n; fontSp = n }
            return true
        }
        override fun onScaleEnd(d: ScaleGestureDetector) { scaling = false; onFont(fontSp) }
    })

    private val gest = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); rest = 0f; return true }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val t = term ?: return true
            if (sel) { clearSelection(); return true }
            linkAt(e.x, e.y)?.let { onLink(it); return true }
            if (t.mouseMode != 0 && scroll == 0) { val (x, y) = cell(e.x, e.y); mouse(0, x, y, true); mouse(0, x, y, false) }
            showKeyboard(); return true
        }
        override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scaling || drag != 0) return true
            rest += dy; val n = (rest / ch).toInt(); if (n != 0) { rest -= n * ch; scrollLines(-n, b.x, b.y) }
            return true
        }
        override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean {
            val t = term ?: return true
            if (scaling || t.isAlt || t.mouseMode != 0) return true
            flingY = 0; scroller.fling(0, 0, 0, vy.toInt(), 0, 0, -100000, 100000); postInvalidateOnAnimation(); return true
        }
        override fun onLongPress(e: MotionEvent) {
            if (scaling || drag != 0) return
            val (x, y) = cell(e.x, e.y); wordAt(x, y); performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); drag = 2; onSelection(true); invalidate()
        }
    })

    /** Przewinięcie o [n] wierszy (dodatnie = w górę historii). W programach pełnoekranowych: kółko myszy albo strzałki. */
    fun scrollLines(n: Int, px: Float = 0f, py: Float = 0f) {
        val t = term ?: return
        if (t.mouseMode != 0) { val (x, y) = cell(px, py); repeat(abs(n).coerceAtMost(8)) { mouse(if (n > 0) 64 else 65, x, y, true) }; return }
        if (t.isAlt) { repeat(abs(n).coerceAtMost(12)) { onKey(if (n > 0) "UP" else "DOWN", false, false, false) }; return }
        scroll = (scroll + n).coerceIn(0, synchronized(t.lock) { t.history.size }); invalidate()
    }

    private fun mouse(btn: Int, x: Int, y: Int, down: Boolean) {
        val t = term ?: return
        if (t.mouseSgr) onRaw("\u001b[<$btn;${x + 1};${y + 1}${if (down) 'M' else 'm'}".toByteArray())
        else if (x < 223 && y < 223) onRaw(byteArrayOf(27, '['.code.toByte(), 'M'.code.toByte(), (32 + if (down) btn else 3).toByte(), (33 + x).toByte(), (33 + y).toByte()))
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val dy = scroller.currY - flingY; val n = (dy / ch).toInt()
            if (n != 0) { flingY += (n * ch).toInt(); scrollLines(n) }
            postInvalidateOnAnimation()
        }
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        scale.onTouchEvent(e)
        if (sel) when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val r = 26 * resources.displayMetrics.density
                val (ax, ay) = handlePos(sx, sy); val (bx, by) = handlePos(ex + 1, ey)
                val da = Math.hypot((e.x - ax).toDouble(), (e.y - ay).toDouble()); val db = Math.hypot((e.x - bx).toDouble(), (e.y - by).toDouble())
                if (minOf(da, db) < r) { drag = if (da < db) 1 else 2; return true }
            }
            MotionEvent.ACTION_MOVE -> if (drag != 0 && term != null) {
                val (x, y) = cell(e.x, e.y - if (e.downTime + 500 < e.eventTime) ch * 0.4f else 0f); val a = absOf(y, term!!)
                if (drag == 1) { sx = x; sy = a } else { ex = x; ey = a }
                if (sy > ey || (sy == ey && sx > ex)) { val tx = sx; val ty = sy; sx = ex; sy = ey; ex = tx; ey = ty; drag = 3 - drag }
                // przy krawędzi przewijaj dalej
                if (e.y < ch) scrollLines(1) else if (e.y > height - ch && scroll > 0) scrollLines(-1)
                invalidate(); return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (drag != 0) { drag = 0; val c = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }; gest.onTouchEvent(c); c.recycle(); return true }
        } else if (e.actionMasked == MotionEvent.ACTION_UP) drag = 0
        gest.onTouchEvent(e)
        return true
    }

    private fun linkAt(px: Float, py: Float): String? {
        val t = term ?: return null; val (x, y) = cell(px, py)
        return synchronized(t.lock) {
            // adres może być zawinięty na kilka wierszy
            var a = y - scroll; while (t.row(a - 1)?.wrap == true) a--
            var b = y - scroll; while (t.row(b)?.wrap == true && b < t.rows - 1) b++
            val s = StringBuilder(); var pos = -1
            for (k in a..b) { val r = t.row(k) ?: break; if (k == y - scroll) pos = s.length + x; for (i in 0 until r.size) s.append(if (r.ch[i] in 33..0xFFFF) r.ch[i].toChar() else ' ') }
            URL.findAll(s).firstOrNull { pos in it.range }?.value?.trimEnd('.', ',', ')', ';', ':')
        }
    }

    // ---------- klawiatura ----------

    fun showKeyboard() { requestFocus(); (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(this, 0) }
    fun hideKeyboard() { (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0) }

    override fun onCheckIsTextEditor() = true
    override fun onCreateInputConnection(o: EditorInfo): InputConnection {
        // jak pole hasła: klawiatura wysyła litery od razu, bez podpowiedzi i autokorekty
        o.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        o.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, true) {
            private fun flush() { val e = editable ?: return; if (e.isNotEmpty()) { val s = e.toString(); e.clear(); typed(s) } }
            override fun commitText(t: CharSequence, n: Int): Boolean { super.commitText(t, n); flush(); return true }
            override fun finishComposingText(): Boolean { super.finishComposingText(); flush(); return true }
            override fun deleteSurroundingText(a: Int, b: Int): Boolean {
                // najpierw niezatwierdzony tekst klawiatury, potem Backspace do serwera
                val e = editable; if (e != null && e.isNotEmpty()) return super.deleteSurroundingText(a, b)
                repeat(a.coerceIn(0, 200)) { onKey("BKSP", false, false, false) }; repeat(b.coerceIn(0, 200)) { onKey("DEL", false, false, false) }; return true
            }
            override fun performEditorAction(a: Int): Boolean { flush(); onKey("ENTER", false, false, false); return true }
        }
    }

    private fun typed(s: String) { toBottom(); val parts = s.split('\n'); for ((i, q) in parts.withIndex()) { if (i > 0) onKey("ENTER", false, false, false); if (q.isNotEmpty()) onText(q) } }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        val k = KEYS[code]
        if (k != null) { toBottom(); onKey(k, e.isShiftPressed, e.isAltPressed, e.isCtrlPressed); return true }
        if (e.isSystem) return super.onKeyDown(code, e)
        val ralt = e.metaState and KeyEvent.META_ALT_RIGHT_ON != 0
        // prawy Alt = polskie litery, lewy Alt = Meta
        val u = e.getUnicodeChar(if (e.isCtrlPressed || (e.isAltPressed && !ralt)) e.metaState and (KeyEvent.META_SHIFT_MASK or KeyEvent.META_CAPS_LOCK_ON) else e.metaState)
        if (u != 0 && u and android.view.KeyCharacterMap.COMBINING_ACCENT == 0) {
            toBottom(); val s = String(Character.toChars(u))
            if (e.isCtrlPressed || (e.isAltPressed && !ralt)) onRaw(TermKeys.text(s, e.isAltPressed && !ralt, e.isCtrlPressed).toByteArray()) else onText(s)
            return true
        }
        return super.onKeyDown(code, e)
    }

    @Deprecated("Wklejanie znaków z klawiatury fizycznej")
    override fun onKeyMultiple(code: Int, n: Int, e: KeyEvent): Boolean { if (code == KeyEvent.KEYCODE_UNKNOWN && e.characters != null) { typed(e.characters); return true }; @Suppress("DEPRECATION") return super.onKeyMultiple(code, n, e) }

    companion object {
        private val URL = Regex("(https?|ftp)://[^\\s\"'<>|\\\\^`{}]+")
        private val KEYS = mapOf(KeyEvent.KEYCODE_ENTER to "ENTER", KeyEvent.KEYCODE_NUMPAD_ENTER to "ENTER", KeyEvent.KEYCODE_DEL to "BKSP", KeyEvent.KEYCODE_FORWARD_DEL to "DEL", KeyEvent.KEYCODE_TAB to "TAB", KeyEvent.KEYCODE_ESCAPE to "ESC",
            KeyEvent.KEYCODE_DPAD_UP to "UP", KeyEvent.KEYCODE_DPAD_DOWN to "DOWN", KeyEvent.KEYCODE_DPAD_LEFT to "LEFT", KeyEvent.KEYCODE_DPAD_RIGHT to "RIGHT", KeyEvent.KEYCODE_MOVE_HOME to "HOME", KeyEvent.KEYCODE_MOVE_END to "END",
            KeyEvent.KEYCODE_PAGE_UP to "PGUP", KeyEvent.KEYCODE_PAGE_DOWN to "PGDN", KeyEvent.KEYCODE_INSERT to "INS") + (1..12).associate { (KeyEvent.KEYCODE_F1 + it - 1) to "F$it" }
        /** ramki: bity 1 góra, 2 prawo, 4 dół, 8 lewo, 16 gruba/podwójna */
        private val DIRS: Map<Int, Int> = HashMap<Int, Int>().apply {
            fun a(s: String, d: Int) = s.forEach { put(it.code, d) }
            a("─┄┈╌", 10); a("│┆┊╎", 5); a("┌╭", 6); a("┐╮", 12); a("└╰", 3); a("┘╯", 9); a("├", 7); a("┤", 13); a("┬", 14); a("┴", 11); a("┼", 15)
            a("━═┅┉", 26); a("┃║┇┋", 21); a("┏╔╒╓", 22); a("┓╗╕╖", 28); a("┗╚╘╙", 19); a("┛╝╛╜", 25); a("┣╠╞╟", 23); a("┫╣╡╢", 29); a("┳╦╤╥", 30); a("┻╩╧╨", 27); a("╋╬╪╫", 31)
            a("╵", 1); a("╶", 2); a("╷", 4); a("╴", 8)
        }
    }
}
