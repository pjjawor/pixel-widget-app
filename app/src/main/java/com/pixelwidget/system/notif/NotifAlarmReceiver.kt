package com.pixelwidget.system.notif

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Budzik przypomnień o nieprzeczytanych powiadomieniach. */
class NotifAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = NotifRunner.alarm(context.applicationContext)
}
