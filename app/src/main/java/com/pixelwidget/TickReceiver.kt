package com.pixelwidget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Alarm co minutę: odśwież widget i ustaw kolejny alarm. */
class TickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // pierwsze uruchomienie po aktualizacji aplikacji: przeładuj wszystkie widgety
        try { if (Updater.reloadIfUpdated(context)) { Updater.scheduleTick(context); return } } catch (_: Throwable) {}
        try { AppGuard.tick(context) } catch (_: Throwable) {}
        // arkusz: zaległe zmiany co minutę (gdy wróci internet), nowości z arkusza co 10 min
        try { SheetSync.periodic(context) } catch (_: Throwable) {}
        if (!Updater.hasWidgets(context)) {
            if (AppGuard.enabled(context)) Updater.scheduleTick(context)
            return
        }
        Updater.updateAll(context)
        Updater.scheduleTick(context)
        if (Config.load(context).keepAlive || AppGuard.enabled(context)) Updater.startService(context)
    }
}
