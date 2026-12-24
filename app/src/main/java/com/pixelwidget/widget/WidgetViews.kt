package com.pixelwidget.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.RectF
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.pixelwidget.R
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.domain.mochi.MochiBrain
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.nav.Nav
import com.pixelwidget.widget.render.BlockRenderer
import com.pixelwidget.widget.render.CellFn
import com.pixelwidget.widget.render.ClockMochi
import com.pixelwidget.widget.render.ClockPlacement
import com.pixelwidget.widget.render.Drawn
import com.pixelwidget.widget.render.Fonts
import com.pixelwidget.widget.render.PanelRenderer
import com.pixelwidget.widget.render.Rendered
import com.pixelwidget.widget.render.Renderer
import com.pixelwidget.widget.render.WeatherFx
import kotlin.math.max
import kotlin.math.roundToInt

/** Buduje RemoteViews każdego rodzaju widgetu: bitmapa, natywny zegar, animacje, strefy dotyku. */
object WidgetViews {
    /** true podczas budowania podglądu w ustawieniach: bez efektów ubocznych (fizyka Mochi, historia dymka) */
    private val previewTL = ThreadLocal<Boolean>()

    var previewing: Boolean
        get() = previewTL.get() == true
        set(v) = previewTL.set(v)

    /** Widok widgetu: na Androidzie 12+ osobny wariant dla każdego rozmiaru (oprócz widgetów z ruchomą Mochi). */
    fun viewsAllSizes(ctx: Context, mgr: AppWidgetManager, id: Int, kind: WidgetKind, cfg: Config, snap: Snapshot, wDp: Int, hDp: Int): RemoteViews {
        val sizes = if (Updater.partial(kind)) emptyList() else WidgetSizes.exactSizes(mgr, id)
        if (Build.VERSION.SDK_INT < 31 || sizes.size < 2) return views(ctx, id, kind, cfg, snap, wDp, hDp)
        WidgetSizes.pxBudget = (1.2f / sizes.size).coerceAtMost(1f)
        try {
            val map = LinkedHashMap<android.util.SizeF, RemoteViews>()
            for (sz in sizes) {
                map[sz] = views(ctx, id, kind, cfg, snap, sz.width.roundToInt(), sz.height.roundToInt())
                // klocek z Mochi w panelu: ruch wymaga jednego układu — wróć do pojedynczego widoku
                if (MochiTicker.mochiTargets.containsKey(id)) { WidgetSizes.pxBudget = 1f; return views(ctx, id, kind, cfg, snap, wDp, hDp) }
            }
            return RemoteViews(map)
        } finally { WidgetSizes.pxBudget = 1f }
    }

    /** Rysuje widget [id] rodzaju [kind] o rozmiarze w dp i składa RemoteViews. */
    fun views(ctx: Context, id: Int, kind: WidgetKind, cfg: Config, snap: Snapshot, wDp: Int, hDp: Int): RemoteViews {
        val density = ctx.resources.displayMetrics.density
        var wPx = (wDp * density).toInt()
        var hPx = (hDp * density).toInt()
        var k = 1f
        val maxPx = (WidgetSizes.maxPx(kind) * WidgetSizes.pxBudget).toLong()
        if (wPx.toLong() * hPx > maxPx) {
            k = Math.sqrt(maxPx.toDouble() / (wPx.toDouble() * hPx)).toFloat()
            wPx = (wPx * k).toInt()
            hPx = (hPx * k).toInt()
        }
        val native = Fonts.clockLayoutName(cfg) != null
        // animowana ikona pogody: renderery „oddają” główną ikonę do klatek zamiast rysować ją w tle
        val fxOn = kind != WidgetKind.MOCHI && WeatherFx.enabled(ctx, cfg)
        if (fxOn) WeatherFx.start()
        val rv = try {
            when (kind) {
                WidgetKind.CLOCK -> {
                    val r = Renderer.renderFull(ctx, cfg, snap, wPx, hPx, density * k, native)
                    buildViews(ctx, cfg, Rendered(r.bitmap, r.clock?.scaled(1f / k)), id)
                }
                WidgetKind.CLOCK_MOCHI -> clockMochiViews(ctx, id, cfg, snap, wPx, hPx, density * k, native, 1f / k)
                WidgetKind.MOCHI -> mochiViews(ctx, id, cfg, PanelRenderer.mochi(ctx, cfg, snap, wPx, hPx, density * k), snap, wPx, hPx, density * k)
                WidgetKind.WEATHER -> weatherViews(ctx, id, cfg, PanelRenderer.weather(ctx, cfg, snap, wPx, hPx, density * k))
                else -> blockViews(ctx, id, kind, cfg, snap, wPx, hPx, density * k, native, 1f / k)
            }
        } finally {
            if (fxOn) fxSpot.set(WeatherFx.finish())
        }
        val spot = fxSpot.get()
        fxSpot.set(null)
        if (kind != WidgetKind.MOCHI) applyFx(rv, spot, cfg, 1f / k)
        return rv
    }

    private val fxSpot = ThreadLocal<WeatherFx.Spot?>()

    /** Klatki animowanej ikony pogody w nakładce fx_box (albo jej ukrycie). */
    private fun applyFx(rv: RemoteViews, spot: WeatherFx.Spot?, cfg: Config, inv: Float) {
        if (spot == null || Build.VERSION.SDK_INT < 31) {
            try { rv.setViewVisibility(R.id.fx_box, View.GONE) } catch (_: Throwable) {}
            return
        }
        val (frames, interval) = WeatherFx.frames(spot, cfg.animations == "subtle")
        val r = spot.rect
        rv.setViewVisibility(R.id.fx_box, View.VISIBLE)
        rv.setViewLayoutWidth(R.id.fx_box, r.width() * inv, TypedValue.COMPLEX_UNIT_PX)
        rv.setViewLayoutHeight(R.id.fx_box, r.height() * inv, TypedValue.COMPLEX_UNIT_PX)
        rv.setViewLayoutMargin(R.id.fx_box, RemoteViews.MARGIN_LEFT, r.left * inv, TypedValue.COMPLEX_UNIT_PX)
        rv.setViewLayoutMargin(R.id.fx_box, RemoteViews.MARGIN_TOP, r.top * inv, TypedValue.COMPLEX_UNIT_PX)
        val ids = intArrayOf(R.id.fx_f0, R.id.fx_f1, R.id.fx_f2, R.id.fx_f3, R.id.fx_f4, R.id.fx_f5)
        for ((i, vid) in ids.withIndex()) rv.setImageViewBitmap(vid, frames[i % frames.size])
        rv.setInt(R.id.fx_flip, "setFlipInterval", interval)
    }

    internal fun flags() = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun layout(ctx: Context, name: String, fallback: Int): Int {
        val id = ctx.resources.getIdentifier(name, "layout", ctx.packageName)
        return if (id != 0) id else fallback
    }

    /** Ustawia natywne TextClock według położenia wyliczonego przy rysowaniu. */
    private fun applyClock(rv: RemoteViews, c: ClockPlacement?) {
        if (c == null) {
            rv.setViewVisibility(R.id.clock_time, View.GONE)
            rv.setViewVisibility(R.id.clock_date, View.GONE)
            return
        }
        rv.setViewVisibility(R.id.clock_time, View.VISIBLE)
        rv.setTextViewTextSize(R.id.clock_time, TypedValue.COMPLEX_UNIT_PX, c.timeSizePx)
        rv.setTextColor(R.id.clock_time, c.timeColor)
        rv.setCharSequence(R.id.clock_time, "setFormat24Hour", c.timeFormat)
        rv.setCharSequence(R.id.clock_time, "setFormat12Hour", c.timeFormat)
        rv.setViewPadding(R.id.clock_time, c.timeLeft.coerceAtLeast(0), c.timeTop.coerceAtLeast(0), 0, 0)
        if (c.dateVisible) {
            rv.setViewVisibility(R.id.clock_date, View.VISIBLE)
            rv.setTextViewTextSize(R.id.clock_date, TypedValue.COMPLEX_UNIT_PX, c.dateSizePx)
            rv.setTextColor(R.id.clock_date, c.dateColor)
            rv.setCharSequence(R.id.clock_date, "setFormat24Hour", c.dateFormat)
            rv.setCharSequence(R.id.clock_date, "setFormat12Hour", c.dateFormat)
            rv.setViewPadding(R.id.clock_date, c.dateLeft.coerceAtLeast(0), c.dateTop.coerceAtLeast(0), 0, 0)
        } else {
            rv.setViewVisibility(R.id.clock_date, View.GONE)
        }
    }

    private fun click(rv: RemoteViews, viewId: Int, pi: PendingIntent?) {
        if (pi != null) rv.setOnClickPendingIntent(viewId, pi)
    }

    /**
     * Widget zegara. Godzina i data to natywne TextClock: odświeża je launcher co minutę, więc chodzą także
     * wtedy, gdy system ubije proces aplikacji. Reszta (pogoda, bateria, ozdoby) jest w bitmapie.
     */
    fun buildViews(ctx: Context, cfg: Config, r: Rendered, widgetId: Int = 0): RemoteViews {
        val name = if (r.clock != null) Fonts.clockLayoutName(cfg) else null
        val rv = RemoteViews(ctx.packageName, if (name != null) layout(ctx, name, R.layout.widget_layout) else R.layout.widget_layout)
        rv.setImageViewBitmap(R.id.img, r.bitmap)
        applyClock(rv, if (name != null) r.clock else null)
        val swap = cfg.clockRight
        rv.setViewVisibility(R.id.zones_a, if (swap) View.GONE else View.VISIBLE)
        rv.setViewVisibility(R.id.zones_b, if (swap) View.VISIBLE else View.GONE)
        if (!swap) {
            click(rv, R.id.zone_l_a, Actions.pending(ctx, cfg.tapClock, widgetId, 1))
            click(rv, R.id.zone_r_a, Actions.pending(ctx, cfg.tapOther, widgetId, 2))
        } else {
            click(rv, R.id.zone_l_b, Actions.pending(ctx, cfg.tapOther, widgetId, 2))
            click(rv, R.id.zone_r_b, Actions.pending(ctx, cfg.tapClock, widgetId, 1))
        }
        // prawa górna ćwiartka (temperatura) → szczegóły pogody
        val wxOn = cfg.showWeather && cfg.tapWeather != TapAction.NONE
        rv.setViewVisibility(R.id.wx_a, if (wxOn && !swap) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.wx_b, if (wxOn && swap) View.VISIBLE else View.GONE)
        if (wxOn) click(rv, if (swap) R.id.zone_wx_b else R.id.zone_wx_a, Actions.pending(ctx, cfg.tapWeather, widgetId, 4))
        click(rv, R.id.zone_gear, Actions.activity(ctx, Nav.widgetSettings(ctx, widgetId), widgetId, 3))
        return rv
    }

    private fun setFrames(rv: RemoteViews, d: Drawn) {
        val ids = intArrayOf(R.id.mochi_f0, R.id.mochi_f1, R.id.mochi_f2, R.id.mochi_f3)
        if (d.frames.isEmpty()) {
            rv.setViewVisibility(R.id.mochi_flip, View.GONE)
            return
        }
        rv.setViewVisibility(R.id.mochi_flip, View.VISIBLE)
        for ((i, vid) in ids.withIndex()) rv.setImageViewBitmap(vid, d.frames[i % d.frames.size])
        if (d.intervalMs > 0) rv.setInt(R.id.mochi_flip, "setFlipInterval", d.intervalMs)
    }

    /** Widget złożony z klocków (panel, plan dnia, tydzień, zadania, baterie, muzyka, kafelki). */
    private fun blockViews(ctx: Context, id: Int, kind: WidgetKind, cfg: Config, snap: Snapshot, wPx: Int, hPx: Int, density: Float, native: Boolean, inv: Float): RemoteViews {
        val blocks = Layouts.load(ctx, id, kind)
        val dyn = Build.VERSION.SDK_INT >= 31
        val o = BlockRenderer.render(ctx, cfg, snap, blocks, id, wPx, hPx, density, native, !dyn)
        val name = Fonts.clockLayoutName(cfg)
        val lname = when (name) {
            null, "widget_layout" -> "widget_grid"
            else -> "widget_grid_" + name.removePrefix("widget_clock_")
        }
        val layoutId = layout(ctx, lname, R.layout.widget_grid)
        val rv = RemoteViews(ctx.packageName, layoutId)
        rv.setImageViewBitmap(R.id.img, o.bitmap)
        applyClock(rv, if (name != null) o.clock?.scaled(inv) else null)
        val mr = o.mochiRect
        if (dyn && mr != null && o.frames.isNotEmpty()) {
            rv.setViewVisibility(R.id.mochi_box, View.VISIBLE)
            rv.setViewLayoutWidth(R.id.mochi_box, mr.width() * inv, TypedValue.COMPLEX_UNIT_PX)
            rv.setViewLayoutHeight(R.id.mochi_box, mr.height() * inv, TypedValue.COMPLEX_UNIT_PX)
            rv.setViewLayoutMargin(R.id.mochi_box, RemoteViews.MARGIN_LEFT, mr.left * inv, TypedValue.COMPLEX_UNIT_PX)
            rv.setViewLayoutMargin(R.id.mochi_box, RemoteViews.MARGIN_TOP, mr.top * inv, TypedValue.COMPLEX_UNIT_PX)
            setFrames(rv, Drawn(o.bitmap, null, o.frames, o.intervalMs))
            if (id > 0 && !previewing && o.scene != null) MochiTicker.mochiTargets[id] = MochiTicker.MochiTarget(layoutId, cfg, mr.width().roundToInt(), mr.height().roundToInt(), density, snap, o.scene)
        } else {
            rv.setViewVisibility(R.id.mochi_box, View.GONE)
            if (!previewing) MochiTicker.mochiTargets.remove(id)
        }
        // Android 12+: strefy dokładnie na klockach; zawsze też zgrubna siatka 4×8 jako zapas
        applyZones(ctx, rv, id, o.zones, inv)
        val F = Layouts.FINE
        for (r in 0 until COARSE_R) for (c in 0 until COARSE_C) {
            val fr = r * F + F / 2; val fc = c * F + F / 2
            val f = o.cells[fr * Layouts.COLS + fc] ?: o.cells[(r * F) * Layouts.COLS + c * F] ?: continue
            val vid = ctx.resources.getIdentifier("cell_${r}_$c", "id", ctx.packageName)
            if (vid != 0) click(rv, vid, f(ctx, id, 32 + r * COARSE_C + c))
        }
        rv.setViewVisibility(R.id.zone_gear, if (cfg.showGear) View.VISIBLE else View.GONE)
        click(rv, R.id.zone_gear, Actions.activity(ctx, Nav.widgetSettings(ctx, id), id, 30))
        return rv
    }

    private const val COARSE_C = 4

    private const val COARSE_R = 8

    /**
     * Ustawia pulę stref dotyku z_0…z_63 na podanych prostokątach (piksele bitmapy × [inv] = piksele widoku).
     * Późniejsze strefy leżą wyżej (wygrywają przy nakładaniu). Tylko Android 12+.
     */
    private fun applyZones(ctx: Context, rv: RemoteViews, id: Int, zones: List<Pair<RectF, CellFn>>, inv: Float) {
        if (Build.VERSION.SDK_INT < 31) return
        for (i in 0 until 64) {
            val vid = ctx.resources.getIdentifier("z_$i", "id", ctx.packageName)
            if (vid == 0) return
            val z = zones.getOrNull(i)
            if (z == null) { rv.setViewVisibility(vid, View.GONE); continue }
            val r = z.first
            rv.setViewVisibility(vid, View.VISIBLE)
            rv.setViewLayoutWidth(vid, max(1f, r.width() * inv), TypedValue.COMPLEX_UNIT_PX)
            rv.setViewLayoutHeight(vid, max(1f, r.height() * inv), TypedValue.COMPLEX_UNIT_PX)
            rv.setViewLayoutMargin(vid, RemoteViews.MARGIN_LEFT, r.left * inv, TypedValue.COMPLEX_UNIT_PX)
            rv.setViewLayoutMargin(vid, RemoteViews.MARGIN_TOP, r.top * inv, TypedValue.COMPLEX_UNIT_PX)
            click(rv, vid, z.second(ctx, id, 200 + i))
        }
    }

    private fun gridLayout(ctx: Context, cfg: Config): Int {
        val name = Fonts.clockLayoutName(cfg)
        val lname = when (name) {
            null, "widget_layout" -> "widget_grid"
            else -> "widget_grid_" + name.removePrefix("widget_clock_")
        }
        return layout(ctx, lname, R.layout.widget_grid)
    }

    /** Zegar z Mochi: tło z zegarem i pogodą, natywna godzina, animowana Mochi i dymek; dotyk przez siatkę 8×4. */
    private fun clockMochiViews(ctx: Context, id: Int, cfg: Config, snap: Snapshot, wPx: Int, hPx: Int, density: Float, native: Boolean, inv: Float): RemoteViews {
        val dyn = Build.VERSION.SDK_INT >= 31
        val o = ClockMochi.render(ctx, cfg, snap, wPx, hPx, density, native, dyn)
        val layoutId = gridLayout(ctx, cfg)
        val rv = RemoteViews(ctx.packageName, layoutId)
        rv.setImageViewBitmap(R.id.img, o.bitmap)
        applyClock(rv, if (native) o.clock?.scaled(inv) else null)
        val mr = o.mochiRect
        if (dyn && mr != null && o.frames.isNotEmpty()) {
            rv.setViewVisibility(R.id.mochi_box, View.VISIBLE)
            rv.setViewLayoutWidth(R.id.mochi_box, mr.width() * inv, TypedValue.COMPLEX_UNIT_PX)
            rv.setViewLayoutHeight(R.id.mochi_box, mr.height() * inv, TypedValue.COMPLEX_UNIT_PX)
            rv.setViewLayoutMargin(R.id.mochi_box, RemoteViews.MARGIN_LEFT, mr.left * inv, TypedValue.COMPLEX_UNIT_PX)
            rv.setViewLayoutMargin(R.id.mochi_box, RemoteViews.MARGIN_TOP, mr.top * inv, TypedValue.COMPLEX_UNIT_PX)
            setFrames(rv, Drawn(o.bitmap, null, o.frames, o.intervalMs))
            if (id > 0 && !previewing && o.scene != null) MochiTicker.mochiTargets[id] = MochiTicker.MochiTarget(layoutId, cfg, mr.width().roundToInt(), mr.height().roundToInt(), density, snap, o.scene, hud = false)
        } else {
            rv.setViewVisibility(R.id.mochi_box, View.GONE)
            if (!previewing) MochiTicker.mochiTargets.remove(id)
        }
        if (id > 0 && !previewing) o.talk?.let { MochiTalk.remember(ctx, it) }
        // Android 12+: dokładne strefy (pierwsza na liście = najważniejsza, więc ląduje najwyżej)
        applyZones(ctx, rv, id, o.zones.take(64).reversed(), inv)
        // zapas: zgrubna siatka 4×8 — kratka → pierwsza strefa, w której leży jej środek
        val cw = wPx.toFloat() / COARSE_C
        val ch = hPx.toFloat() / COARSE_R
        for (r in 0 until COARSE_R) for (c in 0 until COARSE_C) {
            val x = (c + 0.5f) * cw
            val y = (r + 0.5f) * ch
            val f = o.zones.firstOrNull { it.first.contains(x, y) }?.second ?: continue
            val vid = ctx.resources.getIdentifier("cell_${r}_$c", "id", ctx.packageName)
            if (vid != 0) click(rv, vid, f(ctx, id, 32 + r * COARSE_C + c))
        }
        rv.setViewVisibility(R.id.zone_gear, if (cfg.showGear) View.VISIBLE else View.GONE)
        click(rv, R.id.zone_gear, Actions.activity(ctx, Nav.widgetSettings(ctx, id), id, 30))
        return rv
    }

    private fun mochiViews(ctx: Context, id: Int, cfg: Config, d: Drawn, snap: Snapshot, wPx: Int, hPx: Int, density: Float): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_mochi)
        if (id > 0 && !previewing) MochiTicker.mochiTargets[id] = MochiTicker.MochiTarget(R.layout.widget_mochi, cfg, wPx, hPx, density, snap, MochiBrain.decideFull(ctx, cfg, snap).first)
        rv.setImageViewBitmap(R.id.img, d.bitmap)
        setFrames(rv, d)
        click(rv, R.id.zone_mochi, Actions.pending(ctx, cfg.tapOther, id, 2))
        click(rv, R.id.zone_feed, Actions.broadcast(ctx, "feed", id, 3))
        click(rv, R.id.zone_gear, Actions.activity(ctx, Nav.widgetSettings(ctx, id), id, 30))
        return rv
    }

    private fun weatherViews(ctx: Context, id: Int, cfg: Config, d: Drawn): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_weather)
        rv.setImageViewBitmap(R.id.img, d.bitmap)
        click(rv, R.id.zone_all, Actions.pending(ctx, cfg.tapWeather, id, 2))
        click(rv, R.id.zone_gear, Actions.activity(ctx, Nav.widgetSettings(ctx, id), id, 30))
        return rv
    }
}
