package com.pixelwidget.data.transit

import android.content.Context

/** Wspólny plik ustawień komunikacji. */
internal object ZtmPrefs {
    fun of(ctx: Context) = ctx.getSharedPreferences("pixelwidget_ztm", Context.MODE_PRIVATE)
}
