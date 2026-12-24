package com.pixelwidget.system.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import com.pixelwidget.R
import com.pixelwidget.core.AudioFile
import com.pixelwidget.nav.Screen

/** Powiadomienia nagrywania: pytanie, trwa nagrywanie, zapisano, przypomnienie o Wi-Fi. */
object CallNotifications {
    private const val CH = "callrec"

    internal const val NID = 7402

    internal const val NID_ASK = 7403

    private const val NID_DONE = 7404

    internal var wifiCb: android.net.ConnectivityManager.NetworkCallback? = null

    internal const val NID_WIFI = 7409

    /**
     * Po restarcie proces pomocniczy nie działa, a Android nie pozwala aplikacji samej włączyć Wi‑Fi.
     * Dlatego: powiadomienie z jednym przyciskiem (panel Wi‑Fi) — po połączeniu z dowolną siecią uruchomię się sam,
     * a potem (jeśli Wi‑Fi było wyłączone) wyłączę je z powrotem.
     */
    fun wifiReminder(ctx: Context) {
        // powiadomienie usunięte na prośbę użytkownika — stan nagrywania widać w jednym, stałym powiadomieniu aplikacji
        cancel(ctx, NID_WIFI)
        @Suppress("UNREACHABLE_CODE") if (true) return
        if (!CallRecPrefs.bootWifi(ctx) || !CallRec.needsEngine(ctx)) return
        // najwyżej raz na uruchomienie telefonu (aplikacja bywa restartowana przez system — wtedy bez powtórek)
        val boot = try { android.provider.Settings.Global.getInt(ctx.contentResolver, android.provider.Settings.Global.BOOT_COUNT) } catch (_: Throwable) { -1 }
        val prefs = ctx.getSharedPreferences("pixelwidget_callrec", Context.MODE_PRIVATE)
        if (boot >= 0 && prefs.getInt("wifiRemindedBoot", -2) == boot) return
        prefs.edit().putInt("wifiRemindedBoot", boot).apply()
        val wm = try { ctx.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java) } catch (_: Throwable) { null }
        val wifiOn = try { wm?.isWifiEnabled == true } catch (_: Throwable) { false }
        CallRecPrefs.set(ctx, "wifiWasOff", !wifiOn)
        channel(ctx)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val panel = if (Build.VERSION.SDK_INT >= 29) Intent(android.provider.Settings.Panel.ACTION_WIFI) else Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
        val pi = PendingIntent.getActivity(ctx, 7409, panel.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Nagrywanie rozmów czeka na Wi‑Fi")
            .setContentText(if (wifiOn) "Połącz się z dowolną siecią Wi‑Fi (może być bez internetu) — uruchomię się sam." else "Włącz na chwilę Wi‑Fi — uruchomię się sam" + if (CallRecPrefs.wifiOffAfter(ctx)) " i wyłączę je z powrotem." else ".")
            .setStyle(Notification.BigTextStyle().bigText("Po restarcie telefonu nagrywanie obu stron potrzebuje raz połączenia z dowolną siecią Wi‑Fi (np. domową, w pracy albo hotspotem z innego telefonu). Potem działa bez Wi‑Fi do następnego restartu."))
            .setContentIntent(pi)
            .addAction(Notification.Action.Builder(null, "Włącz Wi‑Fi", pi).build())
            .setOnlyAlertOnce(true)
            .build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(NID_WIFI, n) } catch (_: Throwable) {}
    }

    private fun channel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Nagrywanie rozmów", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) })
    }

    private fun pi(ctx: Context, action: String, rc: Int) = PendingIntent.getBroadcast(ctx, rc,
        Intent(ctx, CallRecReceiver::class.java).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun openPi(ctx: Context) = PendingIntent.getActivity(ctx, 0, Screen.CALL_REC.intent(ctx), PendingIntent.FLAG_IMMUTABLE)

    private fun who(ctx: Context, c: CallRec.Call) = c.number?.let { CallRec.contactName(ctx, it) ?: it } ?: c.peer?.let { "$it (${c.app})" } ?: c.app

    internal fun askNotif(ctx: Context, c: CallRec.Call, listedEntry: String? = null) {
        channel(ctx)
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (listedEntry != null) "📌 ${CallRecPrefs.entryName(listedEntry).ifBlank { who(ctx, c) }} — osoba z Twojej listy" else "Nagrać rozmowę?")
            .setContentText(if (listedEntry != null) "Nagrać tę rozmowę? (${if (c.kind == "phone") "telefon" else c.app})" else "${who(ctx, c)} · ${if (c.kind == "phone") "telefon" else c.app}")
            .setContentIntent(openPi(ctx))
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "● Nagrywaj", pi(ctx, CallRec.ACTION_START, 1)).build())
            .build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(NID_ASK, n) } catch (_: Throwable) {}
    }

    fun update(ctx: Context) {
        val s = CallRec.session ?: return
        channel(ctx)
        val b = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (s.paused) "❚❚ Nagrywanie wstrzymane" else "● Nagrywam rozmowę")
            .setContentText(who(ctx, s.call) + (if (s.marks.isNotEmpty()) " · znaczniki: ${s.marks.size}" else ""))
            .setContentIntent(openPi(ctx))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(!s.paused)
            .setWhen(System.currentTimeMillis() - s.recordedMs)
            .addAction(Notification.Action.Builder(null, if (s.paused) "▶ Wznów" else "❚❚ Pauza", pi(ctx, if (s.paused) CallRec.ACTION_RESUME else CallRec.ACTION_PAUSE, 2)).build())
            .addAction(Notification.Action.Builder(null, "🔖 Znacznik", pi(ctx, CallRec.ACTION_MARK, 3)).build())
            .addAction(Notification.Action.Builder(null, "■ Zakończ", pi(ctx, CallRec.ACTION_STOP, 4)).build())
        try { ctx.getSystemService(NotificationManager::class.java).notify(NID, b.build()) } catch (_: Throwable) {}
        CallRec.main.post { CallBubble.updateBubble() }
    }

    internal fun doneNotif(ctx: Context, s: CallRec.Session) {
        val f = s.file2 ?: return
        val u = f.uri ?: return
        channel(ctx)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(u, AudioFile.mime(f.format)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Rozmowa nagrana")
            .setContentText(f.displayName + (s.note?.let { " · $it" } ?: ""))
            .setContentIntent(openPi(ctx))
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Odtwórz", PendingIntent.getActivity(ctx, 21, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            .build()
        try { ctx.getSystemService(NotificationManager::class.java).notify(NID_DONE, n) } catch (_: Throwable) {}
    }

    internal fun cancel(ctx: Context, id: Int) { try { ctx.getSystemService(NotificationManager::class.java).cancel(id) } catch (_: Throwable) {} }
}
