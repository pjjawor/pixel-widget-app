package com.pixelwidget.widget.render

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.RectF
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.widget.Actions
import kotlin.math.max

/** Co robi dotknięcie jednej komórki siatki (32 strefy w układzie widgetu). */
typealias CellFn = (ctx: Context, widgetId: Int, slot: Int) -> PendingIntent?

/** Otwiera ekran albo aplikację. */
fun opens(intent: () -> Intent?): CellFn = { ctx, id, slot -> intent()?.let { Actions.activity(ctx, it, id, slot) } }

/** Wykonuje czynność bez otwierania ekranu (pogłaskanie, odhaczenie zadania, następny utwór…). */
fun sends(what: String, arg: String = ""): CellFn = { ctx, id, slot -> Actions.broadcast(ctx, what, id, slot, arg) }

/** Czynność wybrana przez użytkownika w ustawieniach widgetu. */
fun runs(action: String): CellFn = { ctx, id, slot -> Actions.pending(ctx, action, id, slot) }

/** Siatka dotyku na całej powierzchni widgetu; [cw], [ch] — wielkość kratki w jednostkach logicznych. */
class TouchGrid(val cw: Float, val ch: Float) {
    val cells = arrayOfNulls<CellFn>(Layouts.COLS * Layouts.ROWS)

    fun set(col: Int, row: Int, f: CellFn) {
        if (col in 0 until Layouts.COLS && row in 0 until Layouts.ROWS) cells[row * Layouts.COLS + col] = f
    }

    /**
     * Łączy sąsiednie kratki z tą samą akcją w prostokąty (piksele bitmapy) — strefy dotyku
     * ustawiane dokładnie na klockach (Android 12+).
     */
    fun zones(wPx: Int, hPx: Int, max: Int = 64): List<Pair<RectF, CellFn>> {
        val C = Layouts.COLS; val R = Layouts.ROWS
        val used = BooleanArray(C * R)
        val out = ArrayList<Pair<RectF, CellFn>>()
        val cw = wPx.toFloat() / C; val ch = hPx.toFloat() / R
        for (r in 0 until R) for (c in 0 until C) {
            val i = r * C + c
            val f = cells[i] ?: continue
            if (used[i]) continue
            var w = 1
            while (c + w < C && !used[r * C + c + w] && cells[r * C + c + w] === f) w++
            var h = 1
            fun rowOk(rr: Int) = (c until c + w).all { !used[rr * C + it] && cells[rr * C + it] === f }
            while (r + h < R && rowOk(r + h)) h++
            for (rr in r until r + h) for (cc in c until c + w) used[rr * C + cc] = true
            out += RectF(c * cw, r * ch, (c + w) * cw, (r + h) * ch) to f
        }
        // za dużo stref: łączymy najmniejsze z sąsiadami tej samej akcji nie da się — zostawiamy największe
        return if (out.size <= max) out else out.sortedByDescending { it.first.width() * it.first.height() }.take(max)
    }
}
