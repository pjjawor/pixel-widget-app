package com.pixelwidget.data

import com.pixelwidget.data.calendar.Ev
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.device.MediaInfo
import com.pixelwidget.data.weather.Weather

class Snapshot(
    val nowMs: Long,
    val battery: Int,            // -1 = nieznana
    val charging: Boolean,
    val alarmAt: Long,           // 0 = brak
    val eventTitle: String?,
    val eventAt: Long,
    val weather: Weather?,
    val events: List<Ev> = emptyList(),
    val media: MediaInfo? = null,
    val steps: Int = -1,
    val screenMin: Int = -1,
    val notifCount: Int = -1,
    val torchOn: Boolean = false,
    val calendarAllowed: Boolean = true,
    val mediaAllowed: Boolean = false,
    val mediaDeclared: Boolean = false,
    /** połączone akcesoria Bluetooth (słuchawki, zegarek…) z poziomem baterii, jeśli znany */
    val bt: List<BtBattery.Dev> = emptyList(),
)
