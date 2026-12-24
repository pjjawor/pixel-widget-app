package com.pixelwidget.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Powiadomienie usługi przesunięte przez użytkownika: zapamiętaj i nie pokazuj go ponownie. */
class NotifDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) { KeepAliveService.dismissed = true }
}
