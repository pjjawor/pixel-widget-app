package com.pixelwidget.core

/** Krótki komunikat na dole ekranu. */
object Toaster {
    fun show(ctx: android.content.Context, msg: String) {
        try { android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show() } catch (_: Throwable) {}
    }
}
