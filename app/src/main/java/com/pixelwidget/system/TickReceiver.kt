package com.pixelwidget.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.data.tasks.SheetSync
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.WidgetTicker

/** Alarm co minutę: odśwież widget i ustaw kolejny alarm. */
class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // pierwsze uruchomienie po aktualizacji aplikacji: przeładuj wszystkie widgety
        try { if (Updater.reloadIfUpdated(context)) { WidgetTicker.scheduleTick(context); return } } catch (_: Throwable) {}
        try { AppGuard.tick(context) } catch (_: Throwable) {}
        // arkusz: zaległe zmiany co minutę (gdy wróci internet), nowości z arkusza co 10 min
        try { SheetSync.periodic(context) } catch (_: Throwable) {}
        if (!Widgets.any(context)) {
            if (AppGuard.enabled(context)) WidgetTicker.scheduleTick(context)
            return
        }
        Updater.updateAll(context)
        WidgetTicker.scheduleTick(context)
        if (Config.load(context).keepAlive || AppGuard.enabled(context)) WidgetTicker.startService(context)
    }
}
