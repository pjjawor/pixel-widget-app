package com.pixelwidget.widget.render

import android.graphics.Bitmap

/** Wynik rysowania widgetu: tło, natywny zegar i klatki Mochi. */
class Drawn(val bitmap: Bitmap, val clock: ClockPlacement?, val frames: List<Bitmap>, val intervalMs: Int)
