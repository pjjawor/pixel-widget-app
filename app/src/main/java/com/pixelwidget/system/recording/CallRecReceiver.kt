package com.pixelwidget.system.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Przyciski z powiadomień. */
class CallRecReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        CallRec.handle(ctx, i.action ?: return)
    }
}
