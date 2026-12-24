package com.pixelwidget.widget.render

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.settings.Block
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.domain.mochi.MochiBrain
import com.pixelwidget.domain.mochi.MochiScene
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Nav
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.render.blocks.BlockScope
import com.pixelwidget.widget.render.blocks.agenda
import com.pixelwidget.widget.render.blocks.battery
import com.pixelwidget.widget.render.blocks.clock
import com.pixelwidget.widget.render.blocks.dailyTap
import com.pixelwidget.widget.render.blocks.date
import com.pixelwidget.widget.render.blocks.days
import com.pixelwidget.widget.render.blocks.departures
import com.pixelwidget.widget.render.blocks.hourly
import com.pixelwidget.widget.render.blocks.mochi
import com.pixelwidget.widget.render.blocks.music
import com.pixelwidget.widget.render.blocks.news
import com.pixelwidget.widget.render.blocks.notes
import com.pixelwidget.widget.render.blocks.rain
import com.pixelwidget.widget.render.blocks.rates
import com.pixelwidget.widget.render.blocks.stats
import com.pixelwidget.widget.render.blocks.talk
import com.pixelwidget.widget.render.blocks.tasks
import com.pixelwidget.widget.render.blocks.tiles
import com.pixelwidget.widget.render.blocks.today
import com.pixelwidget.widget.render.blocks.weatherFacts
import com.pixelwidget.widget.render.blocks.weatherNow
import com.pixelwidget.widget.render.blocks.week
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class BlockOut(
    val bitmap: Bitmap,
    val clock: ClockPlacement?,
    /** prostokąt pokoju Mochi w pikselach bitmapy (null = brak Mochi) */
    val mochiRect: RectF?,
    val frames: List<Bitmap>,
    val intervalMs: Int,
    val cells: Array<CellFn?>,
    val scene: MochiScene?,
    /** dokładne strefy dotyku (piksele bitmapy) zbudowane z kratek siatki */
    val zones: List<Pair<RectF, CellFn>> = emptyList(),
    /** do testów: napisy przycięte do swojego klocka */
    val overflow: List<String> = emptyList(),
)

/** Rysuje widget złożony z klocków. Każdy klocek dostaje swój prostokąt i kratki dotyku; same klocki są w [blocks]. */
object BlockRenderer {
    /** To, co powstaje przy rysowaniu kolejnych klocków. */
    private class State(val nativeClock: Boolean, val hasRain: Boolean) {
        var clock: ClockPlacement? = null
        var clockDrawn = false
        var mochi: RectF? = null
        var tilesShown = 0
    }

    fun render(
        ctx: Context, cfg: Config, snap: Snapshot, blocks: List<Block>, widgetId: Int,
        wPx: Int, hPx: Int, density: Float, nativeClock: Boolean, mochiInBitmap: Boolean,
    ): BlockOut {
        val g = Px(ctx, cfg, wPx, hPx, density)
        g.background()
        // kratki dotyku dzielą całą powierzchnię; karty mają równe odstępy między sobą i od brzegu (z ramką motywu)
        val grid = TouchGrid(g.W / Layouts.COLS, g.H / Layouts.ROWS)
        val gap = max(if (g.pixel) 3f else 1f, g.dp(6f))
        val frame = if (cfg.bgAlpha <= 0) 0f else if (g.pixel) 1f else max(1f, g.dp(1f))
        val edge = gap + frame
        val colW = (g.W - 2 * edge + gap) / Layouts.COLS
        val rowH = (g.H - 2 * edge + gap) / Layouts.ROWS
        val state = State(nativeClock, blocks.any { it.type == BlockType.RAIN })
        for (b in blocks.sortedBy { it.y * 10 + it.x }) {
            val left = edge + b.x * colW
            val top = edge + b.y * rowH
            val card = RectF(left, top, left + b.w * colW - gap, top + b.h * rowH - gap)
            // margines wewnętrzny: stały (10 dp), mniejszy tylko w bardzo małych klockach, zawsze ponad ramką karty
            val pad = max(if (g.pixel) 3f else g.dp(5f), min(g.dp(10f), min(card.width(), card.height()) * 0.14f))
            val aloneOnBackground = blocks.size == 1 && cfg.bgAlpha > 0
            if (!aloneOnBackground && b.type != BlockType.CLOCK && b.type != BlockType.TILES) g.blockCard(card.left, card.top, card.width(), card.height())
            // wszystko, co klocek narysuje, zostaje w jego karcie
            g.beginBlock(b.type.name, card.left, card.top, card.width(), card.height())
            BlockScope(ctx, g, cfg, snap, widgetId, b, grid, card, pad).draw(state)
            g.endBlock()
        }
        if (cfg.showGear) g.gear()
        return withMochi(ctx, cfg, snap, density, mochiInBitmap, g.finish(), state, grid, g.overflow.toList(), wPx, hPx)
    }

    private fun BlockScope.draw(s: State) {
        when (b.type) {
            BlockType.CLOCK -> { val p = clock(s.nativeClock && !s.clockDrawn); if (!s.clockDrawn) { s.clock = p; s.clockDrawn = true } }
            BlockType.MOCHI -> s.mochi = mochi()
            BlockType.TALK -> talk()
            BlockType.DATE -> date()
            BlockType.WEATHER_NOW -> { weatherNow(rainElsewhere = s.hasRain); tapAll(runs(cfg.tapWeather)) }
            BlockType.HOURLY -> { hourly(); tapAll(runs(cfg.tapWeather)) }
            BlockType.DAYS -> { days(); tapAll(dailyTap()) }
            BlockType.RAIN -> { rain(); tapAll(runs(cfg.tapWeather)) }
            BlockType.WX_FACTS -> { weatherFacts(); tapAll(opens { Screen.WEATHER.intent(ctx) }) }
            BlockType.AGENDA -> agenda()
            BlockType.WEEK -> week()
            BlockType.TASKS -> tasks()
            BlockType.NOTES -> notes()
            BlockType.TODAY -> { today(); tapAll(opens { Screen.TODAY.intent(ctx) }) }
            BlockType.STATS -> { stats(); tapAll(opens { Intent(Intent.ACTION_POWER_USAGE_SUMMARY) }) }
            BlockType.BATTERY -> {
                battery()
                tapAll(opens {
                    if (BtBattery.allowed(ctx)) Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                    else Nav.widgetSettings(ctx, widgetId).putExtra(Extra.ASK, "bluetooth")
                })
            }
            BlockType.MUSIC -> music()
            BlockType.NEWS -> news(local = false)
            BlockType.LOCAL_NEWS -> news(local = true)
            BlockType.RATES -> { rates(); tapAll(opens { Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://nbp.pl/statystyka-i-sprawozdawczosc/kursy/")) }) }
            BlockType.DEPARTURES -> departures()
            // kolejne klocki kafelków pokazują kolejne kafelki z listy
            BlockType.TILES -> s.tilesShown += tiles(s.tilesShown)
        }
    }

    /** Dokłada klatki animacji Mochi; na starszym Androidzie ([inBitmap]) Mochi jest wtopiona w tło, bez animacji. */
    private fun withMochi(
        ctx: Context, cfg: Config, snap: Snapshot, density: Float, inBitmap: Boolean,
        bmp: Bitmap, s: State, grid: TouchGrid, overflow: List<String>, wPx: Int, hPx: Int,
    ): BlockOut {
        val rect = s.mochi
        val scene = if (rect != null && cfg.showMascot) MochiBrain.decideFull(ctx, cfg, snap).first else null
        var frames = if (rect != null && scene != null) MochiFrames.render(ctx, cfg, snap, scene, rect.width().roundToInt(), rect.height().roundToInt(), density, true) else emptyList()
        if (inBitmap && rect != null && frames.isNotEmpty()) {
            android.graphics.Canvas(bmp).drawBitmap(frames[0], null, rect, Paint().apply { isFilterBitmap = false })
            frames = emptyList()
        }
        return BlockOut(bmp, s.clock, rect, frames, scene?.intervalMs ?: 0, grid.cells, scene, grid.zones(wPx, hPx), overflow)
    }
}
