package com.pixelwidget.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.widget.RemoteViews
import com.pixelwidget.R
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.domain.mochi.MochiScene
import com.pixelwidget.widget.render.MochiFrames

/** Podmiana klatek Mochi między pełnymi odświeżeniami (fizyka, animacja). */
object MochiTicker {
    /** Widgety, w których jest Mochi: do szybkiego odświeżania samych klatek (fizyka). */
    class MochiTarget(val layoutId: Int, val cfg: Config, val w: Int, val h: Int, val density: Float, val snap: Snapshot, val scene: MochiScene, val hud: Boolean = true)

    val mochiTargets = java.util.concurrent.ConcurrentHashMap<Int, MochiTarget>()

    fun hasMochi(ctx: Context): Boolean = Widgets.ids(ctx, WidgetKind.MOCHI).isNotEmpty() || Widgets.ids(ctx, WidgetKind.CLOCK_MOCHI).isNotEmpty() ||
        Widgets.all(ctx).any { (id, k) -> k.blocks && Layouts.load(ctx, id, k).any { it.type == BlockType.MOCHI } }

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
}
