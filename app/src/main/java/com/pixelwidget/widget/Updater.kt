package com.pixelwidget.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.pixelwidget.R
import com.pixelwidget.core.WidgetRefresh
import com.pixelwidget.data.DataSource
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.domain.Today
import com.pixelwidget.domain.mochi.MochiBrain
import com.pixelwidget.domain.mochi.MochiScene
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.nav.Nav
import com.pixelwidget.system.AppGuard
import com.pixelwidget.system.KeepAliveService
import com.pixelwidget.system.TickReceiver
import com.pixelwidget.widget.render.BlockRenderer
import com.pixelwidget.widget.render.CellFn
import com.pixelwidget.widget.render.ClockMochi
import com.pixelwidget.widget.render.ClockPlacement
import com.pixelwidget.widget.render.Drawn
import com.pixelwidget.widget.render.Fonts
import com.pixelwidget.widget.render.MochiFrames
import com.pixelwidget.widget.render.MochiPhysics
import com.pixelwidget.widget.render.MochiWalk
import com.pixelwidget.widget.render.PanelRenderer
import com.pixelwidget.widget.render.Rendered
import com.pixelwidget.widget.render.Renderer
import com.pixelwidget.widget.render.WeatherFx
import kotlin.math.max
import kotlin.math.roundToInt

/** Rysuje widgety i pilnuje, żeby odświeżanie nie zgasło (alarm co minutę, WorkManager, usługa). */
object Updater {
    const val ACTION_TICK = "com.pixelwidget.TICK"
    /** true podczas budowania podglądu w ustawieniach: bez efektów ubocznych (fizyka Mochi, historia dymka) */
    private val previewTL = ThreadLocal<Boolean>()
    var previewing: Boolean
        get() = previewTL.get() == true
        set(v) = previewTL.set(v)
    const val ACTION_REFRESH = "com.pixelwidget.REFRESH"

    fun sizeFor(ctx: Context, mgr: AppWidgetManager, id: Int, kind: WidgetKind = WidgetKind.CLOCK): Pair<Int, Int> {
        val o = mgr.getAppWidgetOptions(id)
        val land = ctx.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        var wDp = if (land) o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0) else o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        var hDp = if (land) o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) else o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        var src = "min/max"
        // Android 12+: ekran główny podaje dokładne rozmiary (pionowo i poziomo) — bez nich obraz bywa rozciągany,
        // przez co jest nieostry, a natywna godzina nie trafia w swoje miejsce
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                @Suppress("DEPRECATION")
                val sizes = o.getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                val ok = sizes?.filter { it.width > 10f && it.height > 10f }
                if (!ok.isNullOrEmpty()) {
                    val pick = if (land) ok.minByOrNull { it.height / it.width } else ok.maxByOrNull { it.height / it.width }
                    if (pick != null) { wDp = pick.width.roundToInt(); hDp = pick.height.roundToInt(); src = "dokładny" }
                }
            } catch (_: Throwable) {
            }
        }
        if (wDp <= 0) wDp = kind.defW
        if (hDp <= 0) hDp = kind.defH
        try { ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit().putString("size_$id", "$wDp × $hDp dp ($src)").apply() } catch (_: Throwable) {}
        return Pair(wDp, hDp)
    }

    /** Część limitu pamięci obrazów na jeden wariant (przy kilku rozmiarach naraz każdy dostaje mniej). */
    // osobno dla każdego wątku: widgety rysują się w tle, podgląd w ustawieniach na wątku UI
    private val pxBudgetTL = ThreadLocal<Float>()
    private var pxBudget: Float
        get() = pxBudgetTL.get() ?: 1f
        set(v) = pxBudgetTL.set(v)

    /** Rodzaje, które co chwilę podmieniają fragmenty widgetu (Mochi): muszą mieć jeden układ. */
    private fun partial(kind: WidgetKind) = kind == WidgetKind.MOCHI || kind == WidgetKind.CLOCK_MOCHI

    /**
     * Rozmiary, w jakich ekran główny faktycznie pokazuje widget (Android 12+: zwykle pion i poziom,
     * po zmianie rozmiaru — nowe). Każdy dostaje własny, dokładnie dopasowany widok — obraz nie jest
     * rozciągany do innego pola, więc tekst się nie zniekształca ani nie ucina.
     */
    private fun exactSizes(mgr: AppWidgetManager, id: Int): List<android.util.SizeF> {
        if (Build.VERSION.SDK_INT < 31) return emptyList()
        return try {
            @Suppress("DEPRECATION")
            mgr.getAppWidgetOptions(id).getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                ?.filter { it.width > 10f && it.height > 10f }
                ?.distinctBy { it.width.roundToInt() * 10000 + it.height.roundToInt() }
                ?.take(4) ?: emptyList()
        } catch (_: Throwable) { emptyList() }
    }

    /** Widok widgetu: na Androidzie 12+ osobny wariant dla każdego rozmiaru (oprócz widgetów z ruchomą Mochi). */
    fun viewsAllSizes(ctx: Context, mgr: AppWidgetManager, id: Int, kind: WidgetKind, cfg: Config, snap: Snapshot, wDp: Int, hDp: Int): RemoteViews {
        val sizes = if (partial(kind)) emptyList() else exactSizes(mgr, id)
        if (Build.VERSION.SDK_INT < 31 || sizes.size < 2) return views(ctx, id, kind, cfg, snap, wDp, hDp)
        pxBudget = (1.2f / sizes.size).coerceAtMost(1f)
        try {
            val map = LinkedHashMap<android.util.SizeF, RemoteViews>()
            for (sz in sizes) {
                map[sz] = views(ctx, id, kind, cfg, snap, sz.width.roundToInt(), sz.height.roundToInt())
                // klocek z Mochi w panelu: ruch wymaga jednego układu — wróć do pojedynczego widoku
                if (mochiTargets.containsKey(id)) { pxBudget = 1f; return views(ctx, id, kind, cfg, snap, wDp, hDp) }
            }
            return RemoteViews(map)
        } finally { pxBudget = 1f }
    }

    /** limit pikseli bitmapy tła (pamięć przekazywana do launchera) */
    private fun maxPx(kind: WidgetKind) = when (kind) {
        WidgetKind.PANEL, WidgetKind.DAY, WidgetKind.WEEK, WidgetKind.TASKS -> 1_600_000
        WidgetKind.MOCHI -> 500_000
        WidgetKind.CLOCK_MOCHI, WidgetKind.CLOCK -> 1_800_000
        else -> 1_100_000
    }

    // rysowanie widgetów w osobnym wątku: wątek UI (dotyk widgetu, ekran aplikacji) nigdy na nie nie czeka
    private val worker by lazy { android.os.HandlerThread("widgets", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() } }
    private val wh by lazy { android.os.Handler(worker.looper) }
    private val pending = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var firstId = 0

    /**
     * Odświeża wszystkie widgety — w tle. Kolejne prośby, zanim zacznie się rysowanie, łączą się w jedną
     * (i tak rysujemy najświeższy stan). [first] = widget, który dotknięto: rysowany jako pierwszy.
     */
    fun updateAll(ctx: Context, first: Int = 0) {
        val app = ctx.applicationContext
        if (first != 0) firstId = first
        if (android.os.Looper.myLooper() == wh.looper) { updateAllNow(app); return }
        if (!pending.compareAndSet(false, true)) return
        wh.post {
            pending.set(false)
            try { updateAllNow(app) } catch (_: Throwable) {}
        }
    }

    private fun updateAllNow(app: Context) {
        val mgr = AppWidgetManager.getInstance(app)
        val f = firstId
        firstId = 0
        val list = Widgets.all(app).sortedBy { if (it.first == f) 0 else 1 }
        if (list.isEmpty()) return
        val snap = DataSource.snapshot(app)
        try { MochiTalk.observe(app, snap) } catch (_: Throwable) {}
        // odjazdy ZTM: świeże opóźnienia co minutę (tylko przy włączonym ekranie), potem przerysowanie
        try {
            val pm = app.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (pm.isInteractive && hasDepartures(app)) LiveData.refreshAsync(app, 50_000L, vehicles = true) { android.os.Handler(android.os.Looper.getMainLooper()).post { updateAll(app) } }
        } catch (_: Throwable) {}
        // Mochi reaguje na ruch i chodzi, gdy tylko aplikacja działa (nie tylko w trybie niezawodnym)
        try { if (hasMochi(app)) { MochiPhysics.start(app); MochiWalk.schedule(app) } } catch (_: Throwable) {}
        val gp = app.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        for ((id, kind) in list) {
            val (wDp, hDp) = try { sizeFor(app, mgr, id, kind) } catch (_: Throwable) { kind.defW to kind.defH }
            try {
                mochiTargets.remove(id)
                mgr.updateAppWidget(id, viewsAllSizes(app, mgr, id, kind, Config.load(app, id), snap, wDp, hDp))
                if (gp.contains("render_err_$id")) gp.edit().remove("render_err_$id").apply()
            } catch (t: Throwable) {
                // Błąd rysowania z ustawieniami tego widgetu: zapisz przyczynę (raport diagnostyczny) i narysuj go
                // z ustawieniami domyślnymi — widget nigdy nie może zostać „zamrożony” w starej wersji.
                // Zapisane ustawienia zostają nietknięte (po poprawce wrócą same).
                gp.edit().putString("render_err_$id", t.javaClass.simpleName + ": " + (t.message ?: "") + " @ " +
                    t.stackTrace.take(3).joinToString(" < ") { it.fileName + ":" + it.lineNumber }).apply()
                try {
                    val c = Config.load(app); Config.defaultsFor(c, kind)
                    Layouts.safeMode = true
                    mgr.updateAppWidget(id, viewsAllSizes(app, mgr, id, kind, c, snap, wDp, hDp))
                } catch (_: Throwable) {
                } finally { Layouts.safeMode = false }
            }
        }
    }

    /**
     * Po aktualizacji aplikacji (inna data instalacji niż zapamiętana): przeładuj wszystko — alarmy, usługę,
     * zadania w tle i wszystkie widgety. Wołane z alarmu, odbiornika systemu i przy otwarciu ustawień.
     */
    fun reloadIfUpdated(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val at = try { app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime } catch (_: Throwable) { return false }
        val p = app.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        if (p.getLong("installedAt", 0L) == at) return false
        p.edit().putLong("installedAt", at).apply()
        reloadAll(app)
        return true
    }

    /** Pełne przeładowanie wszystkich widgetów (także z ustawień: „Odśwież wszystkie widgety”). */
    fun reloadAll(ctx: Context): Int {
        val app = ctx.applicationContext
        DataSource.resetEventCache()
        try { WidgetRefresh.schedule(app); WidgetRefresh.fetch(app) } catch (_: Throwable) {}
        scheduleTick(app)
        if (Config.load(app).keepAlive || AppGuard.enabled(app)) startService(app)
        updateAll(app)
        try { GuardWidget.refresh(app) } catch (_: Throwable) {}
        return Widgets.all(app).size + GuardWidget.ids(app).size
    }

    /** Rysuje widget [id] rodzaju [kind] o rozmiarze w dp i składa RemoteViews. */
    fun views(ctx: Context, id: Int, kind: WidgetKind, cfg: Config, snap: Snapshot, wDp: Int, hDp: Int): RemoteViews {
        val density = ctx.resources.displayMetrics.density
        var wPx = (wDp * density).toInt()
        var hPx = (hDp * density).toInt()
        var k = 1f
        val maxPx = (maxPx(kind) * pxBudget).toLong()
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

    private fun flags() = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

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

    /** Widgety, w których jest Mochi: do szybkiego odświeżania samych klatek (fizyka). */
    class MochiTarget(val layoutId: Int, val cfg: Config, val w: Int, val h: Int, val density: Float, val snap: Snapshot, val scene: MochiScene, val hud: Boolean = true)
    val mochiTargets = java.util.concurrent.ConcurrentHashMap<Int, MochiTarget>()

    fun hasMochi(ctx: Context): Boolean = Widgets.ids(ctx, WidgetKind.MOCHI).isNotEmpty() || Widgets.ids(ctx, WidgetKind.CLOCK_MOCHI).isNotEmpty() ||
        Widgets.all(ctx).any { (id, k) -> k.blocks && Layouts.load(ctx, id, k).any { it.type == BlockType.MOCHI } }

    /** Czy któryś widget korzysta z wiadomości z internetu (Mochi albo klocki z wiadomościami). */
    fun needsNet(ctx: Context): Boolean = hasMochi(ctx) ||
        Widgets.blockTypes(ctx).any { it in setOf(BlockType.TALK, BlockType.NEWS, BlockType.RATES, BlockType.LOCAL_NEWS, BlockType.DEPARTURES) || it == BlockType.TODAY && Today.usesNet(ctx) }


    /** Czy któryś widget pokazuje odjazdy ZTM (wtedy co minutę pobieramy dane na żywo przy włączonym ekranie). */
    fun hasDepartures(ctx: Context): Boolean =
        Widgets.all(ctx).any { (id, k) -> k.blocks && Layouts.load(ctx, id, k).any { it.type == BlockType.DEPARTURES } }

    /** Nowe klatki Mochi bez przerysowania reszty widgetu (ruch telefonu). */
    fun mochiTick(ctx: Context) {
        val app = ctx.applicationContext
        val mgr = AppWidgetManager.getInstance(app)
        for ((id, t) in mochiTargets) {
            try {
                val frames = MochiFrames.render(app, t.cfg, t.snap, t.scene, t.w, t.h, t.density, t.hud)
                if (frames.isEmpty()) continue
                val rv = RemoteViews(app.packageName, t.layoutId)
                val ids = intArrayOf(R.id.mochi_f0, R.id.mochi_f1, R.id.mochi_f2, R.id.mochi_f3)
                for ((i, vid) in ids.withIndex()) rv.setImageViewBitmap(vid, frames[i % frames.size])
                mgr.partiallyUpdateAppWidget(id, rv)
            } catch (_: Throwable) {
            }
        }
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
            if (id > 0 && !previewing && o.scene != null) mochiTargets[id] = MochiTarget(layoutId, cfg, mr.width().roundToInt(), mr.height().roundToInt(), density, snap, o.scene)
        } else {
            rv.setViewVisibility(R.id.mochi_box, View.GONE)
            if (!previewing) mochiTargets.remove(id)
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
            if (id > 0 && !previewing && o.scene != null) mochiTargets[id] = MochiTarget(layoutId, cfg, mr.width().roundToInt(), mr.height().roundToInt(), density, snap, o.scene, hud = false)
        } else {
            rv.setViewVisibility(R.id.mochi_box, View.GONE)
            if (!previewing) mochiTargets.remove(id)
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
        if (id > 0 && !previewing) mochiTargets[id] = MochiTarget(R.layout.widget_mochi, cfg, wPx, hPx, density, snap, MochiBrain.decideFull(ctx, cfg, snap).first)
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

    // ---------- harmonogram ----------

    private fun tickIntent(ctx: Context): PendingIntent {
        val i = Intent(ctx, TickReceiver::class.java).setAction(ACTION_TICK)
        return PendingIntent.getBroadcast(ctx, 10, i, flags())
    }

    /** Alarm na początek kolejnej minuty. */
    fun scheduleTick(ctx: Context) {
        val app = ctx.applicationContext
        val am = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val now = System.currentTimeMillis()
        val next = (now / 60000L + 1L) * 60000L + 200L
        val pi = tickIntent(app)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
        } catch (_: Throwable) {
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi) } catch (_: Throwable) {}
        }
    }

    fun cancelTick(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(tickIntent(ctx))
    }

    /**
     * Pilnuje wszystkich mechanizmów naraz: wywoływać przy starcie telefonu,
     * dodaniu widgetu, zmianie ustawień i w każdym zdarzeniu systemowym.
     */
    fun ensureRunning(ctx: Context) {
        val app = ctx.applicationContext
        if (!Widgets.any(app) && AppGuard.enabled(app)) {
            scheduleTick(app)
            startService(app)
            return
        }
        if (!Widgets.any(app)) {
            cancelTick(app)
            WidgetRefresh.cancel(app)
            app.stopService(Intent(app, KeepAliveService::class.java))
            return
        }
        val cfg = Config.load(app)
        WidgetRefresh.schedule(app)
        PhoneStats.watchTorch(app)
        scheduleTick(app)
        if (cfg.keepAlive || AppGuard.enabled(app)) startService(app) else app.stopService(Intent(app, KeepAliveService::class.java))
        updateAll(app)
    }

    fun startService(ctx: Context) {
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, KeepAliveService::class.java))
        } catch (_: Throwable) {
            // start z tła może być zablokowany przez system; zadziała przy następnym zdarzeniu
        }
    }
}
