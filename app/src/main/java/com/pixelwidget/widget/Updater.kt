package com.pixelwidget.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import com.pixelwidget.core.WidgetRefresh
import com.pixelwidget.data.DataSource
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.data.transit.LiveData
import com.pixelwidget.domain.Today
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.system.AppGuard
import com.pixelwidget.widget.render.MochiPhysics
import com.pixelwidget.widget.render.MochiWalk

/** Rysuje widgety i pilnuje, żeby odświeżanie nie zgasło (alarm co minutę, WorkManager, usługa). */
object Updater {
    const val ACTION_REFRESH = "com.pixelwidget.REFRESH"

    /** Rodzaje, które co chwilę podmieniają fragmenty widgetu (Mochi): muszą mieć jeden układ. */
    internal fun partial(kind: WidgetKind) = kind == WidgetKind.MOCHI || kind == WidgetKind.CLOCK_MOCHI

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
        try { if (MochiTicker.hasMochi(app)) { MochiPhysics.start(app); MochiWalk.schedule(app) } } catch (_: Throwable) {}
        val gp = app.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        for ((id, kind) in list) {
            val (wDp, hDp) = try { WidgetSizes.sizeFor(app, mgr, id, kind) } catch (_: Throwable) { kind.defW to kind.defH }
            try {
                MochiTicker.mochiTargets.remove(id)
                mgr.updateAppWidget(id, WidgetViews.viewsAllSizes(app, mgr, id, kind, Config.load(app, id), snap, wDp, hDp))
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
                    mgr.updateAppWidget(id, WidgetViews.viewsAllSizes(app, mgr, id, kind, c, snap, wDp, hDp))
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
        WidgetTicker.scheduleTick(app)
        if (Config.load(app).keepAlive || AppGuard.enabled(app)) WidgetTicker.startService(app)
        updateAll(app)
        try { GuardWidget.refresh(app) } catch (_: Throwable) {}
        return Widgets.all(app).size + GuardWidget.ids(app).size
    }

    /** Czy któryś widget korzysta z wiadomości z internetu (Mochi albo klocki z wiadomościami). */
    fun needsNet(ctx: Context): Boolean = MochiTicker.hasMochi(ctx) ||
        Widgets.blockTypes(ctx).any { it in setOf(BlockType.TALK, BlockType.NEWS, BlockType.RATES, BlockType.LOCAL_NEWS, BlockType.DEPARTURES) || it == BlockType.TODAY && Today.usesNet(ctx) }

    /** Czy któryś widget pokazuje odjazdy ZTM (wtedy co minutę pobieramy dane na żywo przy włączonym ekranie). */
    fun hasDepartures(ctx: Context): Boolean =
        Widgets.all(ctx).any { (id, k) -> k.blocks && Layouts.load(ctx, id, k).any { it.type == BlockType.DEPARTURES } }

    // ---------- harmonogram ----------

}
