package com.pixelwidget.data.calendar

class Ev(
    val title: String, val begin: Long, val allDay: Boolean,
    val end: Long = begin + 3600_000L, val color: Int = 0, val id: Long = 0L, val location: String = "", val calId: Long = 0L,
)
