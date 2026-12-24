package com.pixelwidget.ui.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.data.settings.Block
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.nav.Extra
import com.pixelwidget.widget.Preview
import com.pixelwidget.widget.Updater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Edytor układu widgetu na siatce 8 × 16 (grubsze linie = duże pola 4 × 8).
 * Klocek idzie za palcem, a obrys pokazuje, gdzie wyląduje (zielony = pasuje, czerwony = zajęte).
 * Narożniki zmieniają rozmiar; pasek na dole: cofnij, ponów, powiel, zamień, usuń i dosuwanie strzałkami.
 */
class LayoutEditorActivity : Activity() {
    private var widgetId = 0
    private lateinit var kind: WidgetKind
    private lateinit var cfg: Config
    private val blocks = ArrayList<Block>()
    private lateinit var editor: EditorView
    private lateinit var info: TextView
    private lateinit var selBar: LinearLayout
    private val undo = ArrayList<String>()
    private val redo = ArrayList<String>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val pink = Color.parseColor("#FF8FB8")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent.getIntExtra(Extra.LAYOUT_ID, 0)
        kind = if (widgetId > 0) Widgets.kindOf(this, widgetId) else WidgetKind.PANEL
        cfg = Config.load(this, widgetId)
        blocks.addAll(Layouts.load(this, widgetId, kind).map { it.copy() })
        window.statusBarColor = Color.parseColor("#17121F")
        window.navigationBarColor = Color.parseColor("#17121F")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(14), dp(12), dp(10))
            setBackgroundColor(Color.parseColor("#17121F"))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply { text = "Układ: ${kind.title}"; textSize = 20f; setTextColor(Color.WHITE) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(chip("↶") { undoStep() })
        head.addView(chip("↷") { redoStep() })
        root.addView(head)
        info = TextView(this).apply { textSize = 13f; setTextColor(Color.parseColor("#B8A9CC")); setPadding(0, dp(4), 0, dp(6)) }
        root.addView(info)
        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tools.addView(chip("+ Dodaj klocek", true) { addBlock() }, weight())
        tools.addView(chip("Gotowe układy") { presets() }, weight().apply { leftMargin = dp(6); rightMargin = dp(6) })
        tools.addView(chip("Wyczyść") { snapshot(); blocks.clear(); editor.selected = null; editor.rerender() }, weight())
        root.addView(tools)
        editor = EditorView(this)
        root.addView(editor, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8); bottomMargin = dp(8) })

        // pasek zaznaczonego klocka
        selBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val sc = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(selBar) }
        selBar.addView(chip("←") { nudge(-1, 0) })
        selBar.addView(chip("→") { nudge(1, 0) })
        selBar.addView(chip("↑") { nudge(0, -1) })
        selBar.addView(chip("↓") { nudge(0, 1) })
        selBar.addView(chip("Powiel") { duplicate() })
        selBar.addView(chip("Zamień") { replaceType() })
        selBar.addView(chip("Na całą szerokość") { fullWidth() })
        selBar.addView(chip("Usuń") { editor.selected?.let { snapshot(); blocks.remove(it); editor.selected = null; editor.rerender() } })
        root.addView(sc)

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, dp(8), 0, 0) }
        bottom.addView(chip("Anuluj") { finish() })
        bottom.addView(chip("Zapisz", true) {
            Layouts.save(this, widgetId, blocks)
            Updater.updateAll(this)
            finish()
        })
        root.addView(bottom)
        setContentView(root)
        updateBar()
    }

    private fun weight() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun chip(t: String, primary: Boolean = false, f: () -> Unit) = TextView(this).apply {
        text = t
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.parseColor("#2A1430") else Color.WHITE)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply { setColor(if (primary) pink else Color.parseColor("#33284A")); cornerRadius = dp(12).toFloat() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) }
        setOnClickListener { f() }
    }

    // ---------- historia ----------
    private fun snapshot() {
        undo.add(Layouts.encode(blocks))
        if (undo.size > 60) undo.removeAt(0)
        redo.clear()
    }

    private fun restore(s: String) {
        blocks.clear()
        Layouts.decode(s)?.let { blocks.addAll(it) }
        editor.selected = null
        editor.rerender()
    }

    private fun undoStep() {
        val s = undo.removeLastOrNull() ?: return
        redo.add(Layouts.encode(blocks))
        restore(s)
    }

    private fun redoStep() {
        val s = redo.removeLastOrNull() ?: return
        undo.add(Layouts.encode(blocks))
        restore(s)
    }

    // ---------- akcje ----------
    private fun freeFits(b: Block, x: Int, y: Int, w: Int, h: Int): Boolean {
        if (x < 0 || y < 0 || x + w > Layouts.COLS || y + h > Layouts.ROWS || w < 1 || h < 1) return false
        val cand = Block(b.type, x, y, w, h)
        return blocks.none { it !== b && it.overlaps(cand) }
    }

    private fun nudge(dx: Int, dy: Int) {
        val s = editor.selected ?: return
        if (freeFits(s, s.x + dx, s.y + dy, s.w, s.h)) { snapshot(); s.x += dx; s.y += dy; editor.rerender() }
        else info.text = "Tam jest inny klocek albo krawędź."
    }

    private fun duplicate() {
        val s = editor.selected ?: return
        if (blocks.count { it.type == s.type } >= s.type.maxCount) { info.text = "Tego klocka może być najwyżej ${s.type.maxCount}."; return }
        val spot = Layouts.findSpot(blocks, s.w, s.h) ?: run { info.text = "Brak miejsca na kopię."; return }
        snapshot()
        val b = Block(s.type, spot.first, spot.second, s.w, s.h)
        blocks.add(b); editor.selected = b; editor.rerender()
    }

    private fun replaceType() {
        val s = editor.selected ?: return
        val avail = BlockType.values().filter { t -> t == s.type || blocks.count { it.type == t } < t.maxCount }
        AlertDialog.Builder(this).setTitle("Zamień na").setItems(avail.map { it.title }.toTypedArray()) { _, i ->
            snapshot(); s.type = avail[i]; editor.rerender()
        }.show()
    }

    private fun fullWidth() {
        val s = editor.selected ?: return
        if (freeFits(s, 0, s.y, Layouts.COLS, s.h)) { snapshot(); s.x = 0; s.w = Layouts.COLS; editor.rerender() }
        else info.text = "Obok są inne klocki — przesuń je albo usuń."
    }

    private fun addBlock() {
        val avail = BlockType.values().filter { t -> blocks.count { it.type == t } < t.maxCount }
        AlertDialog.Builder(this).setTitle("Dodaj klocek").setItems(avail.map { it.title }.toTypedArray()) { _, i ->
            val t = avail[i]
            val mw = Layouts.minW(t); val mh = Layouts.minH(t)
            val tries = listOf(max(mw, 4) to max(mh, 4), max(mw, 4) to mh, mw to max(mh, 4), mw to mh)
            for ((w, h) in tries) {
                val spot = Layouts.findSpot(blocks, w, h) ?: continue
                snapshot()
                val b = Block(t, spot.first, spot.second, w, h)
                blocks.add(b)
                editor.selected = b
                editor.rerender()
                return@setItems
            }
            info.text = "Brak miejsca: zmniejsz albo usuń inny klocek."
        }.show()
    }

    private fun presets() {
        AlertDialog.Builder(this).setTitle("Gotowe układy").setItems(Layouts.PRESETS.map { it.title }.toTypedArray()) { _, i ->
            snapshot()
            blocks.clear()
            blocks.addAll(Layouts.PRESETS[i].blocks.map { it.copy() })
            editor.selected = null
            editor.rerender()
        }.show()
    }

    private fun updateBar() {
        val s = editor.selected
        for (i in 0 until selBar.childCount) selBar.getChildAt(i).alpha = if (s != null) 1f else 0.35f
        info.text = if (s == null) "Dotknij klocka, by go zaznaczyć. Przeciągnij, by przenieść; narożniki zmieniają rozmiar."
        else "${s.type.title}: ${s.w}×${s.h} kratek (pole ${s.x + 1}, ${s.y + 1})"
    }

    /** Widok edytora: podgląd + siatka + uchwyty. */
    inner class EditorView(ctx: Context) : View(ctx) {
        var selected: Block? = null
        private var bmp: Bitmap? = null
        private val area = RectF()
        private val d = resources.displayMetrics.density
        private val fine = Paint().apply { color = 0x26FFFFFF; strokeWidth = 1f; style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(3f * d, 4f * d), 0f) }
        private val coarse = Paint().apply { color = 0x55FFFFFF; strokeWidth = 1.2f * d; style = Paint.Style.STROKE }
        private val sel = Paint().apply { color = 0xFFFF5FA2.toInt(); strokeWidth = 3f * d; style = Paint.Style.STROKE; isAntiAlias = true }
        private val outline = Paint().apply { color = 0x88FFFFFF.toInt(); strokeWidth = 1.5f * d; style = Paint.Style.STROKE; isAntiAlias = true }
        private val ghostOk = Paint().apply { color = 0xFF50E3A4.toInt(); strokeWidth = 2.5f * d; style = Paint.Style.STROKE; isAntiAlias = true; pathEffect = DashPathEffect(floatArrayOf(8f * d, 5f * d), 0f) }
        private val ghostBad = Paint(ghostOk).apply { color = 0xFFFF6B7A.toInt() }
        private val lift = Paint().apply { color = 0x55FF5FA2; style = Paint.Style.FILL }
        private val label = Paint().apply { color = Color.WHITE; textSize = 12f * d; isAntiAlias = true; setShadowLayer(4f, 0f, 1f, Color.BLACK) }
        private val handle = Paint().apply { color = 0xFFFF5FA2.toInt(); isAntiAlias = true }
        private val handleIn = Paint().apply { color = Color.WHITE; isAntiAlias = true }

        // przeciąganie
        private var mode = 0 // 0 nic, 1 przesuwanie, 2 rozmiar
        private var corner = 0 // 0 TL, 1 TR, 2 BL, 3 BR
        private var downX = 0f
        private var downY = 0f
        private var dragDx = 0f
        private var dragDy = 0f
        private var start: Block? = null
        private var ghost: Block? = null
        private var ghostOkNow = true

        fun rerender() {
            if (width == 0) return
            val (wDp, hDp) = Preview.sizeDp(context, kind, widgetId, 2000)
            val ratio = hDp.toFloat() / wDp.coerceAtLeast(1)
            var w = width.toFloat() - 16f * d
            var h = w * ratio
            if (h > height - 16f * d) { h = height - 16f * d; w = h / ratio }
            area.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
            // podgląd w rzeczywistej gęstości widgetu (wDp × hDp), skalowany do okna
            val out = Preview.render(context, cfg, kind, widgetId, (wDp * d).toInt(), (hDp * d).toInt(), d, blocks)
            bmp = out.compose(0)
            updateBar()
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { rerender() }

        private fun cellW() = area.width() / Layouts.COLS
        private fun cellH() = area.height() / Layouts.ROWS
        private fun rectOf(x: Int, y: Int, w: Int, h: Int) = RectF(area.left + x * cellW(), area.top + y * cellH(), area.left + (x + w) * cellW(), area.top + (y + h) * cellH())
        private fun rectOf(b: Block) = rectOf(b.x, b.y, b.w, b.h)

        override fun onDraw(c: Canvas) {
            c.drawColor(Color.parseColor("#26365A"))
            bmp?.let { c.drawBitmap(it, null, area, Paint().apply { isFilterBitmap = true }) }
            for (i in 1 until Layouts.COLS) c.drawLine(area.left + i * cellW(), area.top, area.left + i * cellW(), area.bottom, if (i % Layouts.FINE == 0) coarse else fine)
            for (i in 1 until Layouts.ROWS) c.drawLine(area.left, area.top + i * cellH(), area.right, area.top + i * cellH(), if (i % Layouts.FINE == 0) coarse else fine)
            for (b in blocks) {
                val r = rectOf(b)
                if (b === selected && mode != 0) continue
                c.drawRect(r, if (b === selected) sel else outline)
                c.drawText(b.type.title.substringBefore(' ').substringBefore('('), r.left + 6f * d, r.top + label.textSize + 4f * d, label)
            }
            val s = selected ?: return
            if (mode != 0) {
                // klocek pod palcem + obrys miejsca, w które wskoczy
                val st = start ?: s
                val r = if (mode == 1) rectOf(st).apply { offset(dragDx, dragDy) } else rectOf(s)
                c.drawRect(r, lift)
                c.drawRect(r, sel)
                ghost?.let { g -> c.drawRect(rectOf(g), if (ghostOkNow) ghostOk else ghostBad) }
                return
            }
            val r = rectOf(s)
            val hr = 9f * d
            for ((px, py) in listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)) {
                c.drawCircle(px, py, hr, handle)
                c.drawCircle(px, py, hr * 0.45f, handleIn)
            }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x; downY = e.y; dragDx = 0f; dragDy = 0f
                    val s = selected
                    if (s != null) {
                        val r = rectOf(s)
                        val hit = 26f * d
                        val corners = listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)
                        val ci = corners.indexOfFirst { (px, py) -> abs(e.x - px) < hit && abs(e.y - py) < hit }
                        if (ci >= 0) { mode = 2; corner = ci; start = s.copy(); ghost = s.copy(); ghostOkNow = true; return true }
                    }
                    val cx = ((e.x - area.left) / cellW()).toInt()
                    val cy = ((e.y - area.top) / cellH()).toInt()
                    val hitB = blocks.lastOrNull { it.contains(cx, cy) }
                    selected = hitB
                    if (hitB != null) { mode = 1; start = hitB.copy(); ghost = hitB.copy(); ghostOkNow = true } else mode = 0
                    updateBar()
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val s = selected ?: return true
                    val st = start ?: return true
                    dragDx = e.x - downX; dragDy = e.y - downY
                    if (mode == 1) {
                        val nx = (st.x + dragDx / cellW()).roundToInt().coerceIn(0, Layouts.COLS - st.w)
                        val ny = (st.y + dragDy / cellH()).roundToInt().coerceIn(0, Layouts.ROWS - st.h)
                        ghost = Block(st.type, nx, ny, st.w, st.h)
                        ghostOkNow = freeFits(s, nx, ny, st.w, st.h)
                    } else if (mode == 2) {
                        val dx = (dragDx / cellW()).roundToInt(); val dy = (dragDy / cellH()).roundToInt()
                        var x0 = st.x; var y0 = st.y; var x1 = st.x + st.w; var y1 = st.y + st.h
                        when (corner) {
                            0 -> { x0 += dx; y0 += dy }
                            1 -> { x1 += dx; y0 += dy }
                            2 -> { x0 += dx; y1 += dy }
                            else -> { x1 += dx; y1 += dy }
                        }
                        x0 = x0.coerceIn(0, Layouts.COLS - 1); x1 = x1.coerceIn(x0 + 1, Layouts.COLS)
                        y0 = y0.coerceIn(0, Layouts.ROWS - 1); y1 = y1.coerceIn(y0 + 1, Layouts.ROWS)
                        val nw = max(Layouts.minW(st.type).coerceAtMost(Layouts.COLS), x1 - x0)
                        val nh = max(Layouts.minH(st.type).coerceAtMost(Layouts.ROWS), y1 - y0)
                        val g = Block(st.type, min(x0, Layouts.COLS - nw), min(y0, Layouts.ROWS - nh), nw, nh)
                        ghost = g
                        ghostOkNow = freeFits(s, g.x, g.y, g.w, g.h)
                        s.x = g.x; s.y = g.y; s.w = g.w; s.h = g.h
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val s = selected
                    val st = start
                    val g = ghost
                    if (s != null && st != null && g != null && mode != 0) {
                        val moved = g.x != st.x || g.y != st.y || g.w != st.w || g.h != st.h
                        if (moved && ghostOkNow) {
                            // zapis stanu sprzed zmiany (do „cofnij”)
                            s.x = st.x; s.y = st.y; s.w = st.w; s.h = st.h
                            snapshot()
                            s.x = g.x; s.y = g.y; s.w = g.w; s.h = g.h
                        } else {
                            s.x = st.x; s.y = st.y; s.w = st.w; s.h = st.h
                            if (moved) info.text = "Tam jest inny klocek — klocek wrócił na miejsce."
                        }
                    }
                    val wasDrag = mode != 0
                    mode = 0; start = null; ghost = null
                    if (wasDrag) rerender() else invalidate()
                    return true
                }
            }
            return true
        }
    }

    companion object {
    }
}
