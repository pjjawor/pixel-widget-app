package com.pixelwidget.widget.tiles

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.settings.WidgetMemory
import com.pixelwidget.widget.Updater

/** Po dodaniu ikony-widgetu: ustaw jego kafelek na wybrane narzędzie. */
class ToolPinReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        val tool = Tools.byId(i.getStringExtra("tool") ?: return) ?: return
        if (id <= 0) return
        // najpierw wzór rodzaju (żeby nie nadpisał naszego kafelka), potem nasz kafelek
        WidgetMemory.adopt(ctx, id, WidgetKind.TILE)
        Tiles.save(ctx, id, listOf(Tile(if (tool.id == "mochi") "mochi" else "mi:" + tool.glyph, "tool:" + tool.id, tool.name, showLabel = i.getBooleanExtra("label", true))))
        Updater.updateAll(ctx)
    }
}
