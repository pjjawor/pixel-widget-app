package com.pixelwidget.data

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.pixelwidget.data.calendar.Calendars
import com.pixelwidget.data.calendar.Ev
import com.pixelwidget.data.calendar.NextAlarm
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.device.Music
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.weather.WeatherRepo

object DataSource {
    private var evCacheAt = 0L
    private var evTitle: String? = null
    private var evTime = 0L
    private var evList: List<Ev> = emptyList()

    fun snapshot(ctx: Context): Snapshot {
        val now = System.currentTimeMillis()

        // bateria (sticky broadcast, bez rejestracji odbiornika)
        var level = -1
        var charging = false
        try {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                if (l >= 0 && s > 0) level = (l * 100) / s
                val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            }
        } catch (_: Throwable) {
        }

        // następny budzik — tylko z aplikacji zegara/budzika (system podaje też „alarmy” kalendarza,
        // aplikacji synchronizujących dane itp., stąd dziwne godziny na widgecie)
        val alarmAt = NextAlarm.get(ctx)

        // wydarzenia z kalendarza na 7 dni (cache 5 min)
        val calOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        if (now - evCacheAt > 5 * 60 * 1000L) {
            evCacheAt = now
            evTitle = null
            evTime = 0L
            val list = Calendars.query(ctx, now - 12L * 3600 * 1000, now + 14L * 24 * 3600 * 1000, 40)
            for (e in list) if (!e.allDay && e.begin < now + 24L * 3600 * 1000 && e.end > now) { evTitle = e.title; evTime = e.begin; break }
            evList = list
        }

        val extras = PhoneStats.read(ctx)
        val media = NotificationAccess.current(ctx) ?: Music.current(ctx)
        return Snapshot(
            nowMs = now,
            battery = level,
            charging = charging,
            alarmAt = alarmAt,
            eventTitle = evTitle,
            eventAt = evTime,
            weather = WeatherRepo.cached(ctx),
            events = evList,
            media = media,
            steps = extras.steps,
            screenMin = PhoneStats.screenMinutes(ctx),
            notifCount = NotificationAccess.notifCount,
            torchOn = PhoneStats.torchOn,
            calendarAllowed = calOk,
            mediaAllowed = NotificationAccess.allowed(ctx),
            mediaDeclared = NotificationAccess.declared(ctx),
            bt = BtBattery.devices(ctx),
        )
    }

    fun resetEventCache() { evCacheAt = 0L }
}
