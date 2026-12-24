package com.pixelwidget

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Screen
import com.pixelwidget.system.recording.DictService
import com.pixelwidget.system.recording.ScreenRecPrefs
import com.pixelwidget.system.recording.ScreenRecService

/** Kafelek „Dyktafon” w szybkich ustawieniach: start / zapis. */
class DictTileService : android.service.quicksettings.TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        t.state = if (DictService.recording) android.service.quicksettings.Tile.STATE_ACTIVE else android.service.quicksettings.Tile.STATE_INACTIVE
        t.label = if (DictService.recording) "Zapisz notatkę" else "Dyktafon"
        t.updateTile()
    }

    override fun onClick() {
        if (DictService.recording) { DictService.send(this, DictService.ACTION_STOP); return }
        // start mikrofonu wymaga aplikacji na pierwszym planie → przez ekran dyktafonu (od razu nagrywa)
        val i = Screen.DICT.intent(this).putExtra(Extra.QUICK, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}

/** Kafelek w szybkich ustawieniach: start (z prośbą o zgodę) albo zatrzymanie nagrywania. */
class ScreenRecTileService : TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        val on = ScreenRecService.state != ScreenRecService.State.IDLE
        t.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        t.label = if (on) "Zakończ nagrywanie" else "Nagraj ekran"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (on) "nagrywam" else ScreenRecPrefs.AUDIO.firstOrNull { it.first == ScreenRecPrefs.audio(this) }?.second
        t.updateTile()
    }

    override fun onClick() {
        if (ScreenRecService.state != ScreenRecService.State.IDLE) {
            ScreenRecService.send(this, ScreenRecService.ACTION_STOP)
            return
        }
        val i = Screen.SCREEN_REC.intent(this).putExtra(Extra.QUICK, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}
