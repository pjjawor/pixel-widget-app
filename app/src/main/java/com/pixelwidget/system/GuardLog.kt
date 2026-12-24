package com.pixelwidget.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.pixelwidget.R
import com.pixelwidget.nav.Screen
import java.text.SimpleDateFormat
import java.util.Date
import org.json.JSONArray

/** Dziennik strażnika i powiadomienie o aplikacjach, które nie działają. */
object GuardLog {
    private const val CHANNEL = "guard_silent"

    private const val NOTIF_ID = 4711

    internal fun hm(t: Long) = SimpleDateFormat(if (t < System.currentTimeMillis() - 20 * 3600_000L) "d.MM HH:mm" else "HH:mm", AppGuard.pl).format(Date(t))

    /** Wpis w dzienniku; ten sam wpis nie powtarza się częściej niż co 10 min. */
    fun note(ctx: Context, line: String) {
        val pr = AppGuard.p(ctx)
        val now = System.currentTimeMillis()
        if (pr.getString("lastNote", "") == line && now - pr.getLong("lastNoteAt", 0L) < 10 * 60_000L) return
        val full = SimpleDateFormat("d.MM HH:mm:ss", AppGuard.pl).format(Date(now)) + " · " + line
        pr.edit().putString("lastNote", line).putLong("lastNoteAt", now)
            .putString("log", JSONArray((listOf(full) + log(ctx)).take(40)).toString()).apply()
    }

    fun log(ctx: Context): List<String> = try {
        val a = JSONArray(AppGuard.p(ctx).getString("log", "[]"))
        (0 until a.length()).map { a.getString(it) }
    } catch (_: Throwable) { emptyList() }

    fun clearLog(ctx: Context) = AppGuard.p(ctx).edit().putString("log", "[]").putString("lastNote", "").apply()

    internal fun notifyDead(ctx: Context, dead: List<String>) {
        val app = ctx.applicationContext
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Strażnik aplikacji", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        } catch (_: Throwable) {}
        val names = dead.joinToString(", ") { AppGuard.label(app, it) }
        // jedna aplikacja: dotknięcie otwiera ją bezpośrednio; kilka: nasze przezroczyste okno uruchamia wszystkie
        val tap = if (dead.size == 1) app.packageManager.getLaunchIntentForPackage(dead[0])?.let {
            PendingIntent.getActivity(app, 30, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        } else null
        val launchAll = tap ?: PendingIntent.getActivity(app, 31, Screen.GUARD_LAUNCH.intent(app).putExtra("pkgs", dead.toTypedArray()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = AppGuard.blockers(app)
        val text = when {
            GuardPrefs.mode(app) != "auto" -> "Dotknij, aby uruchomić"
            b.isNotEmpty() -> "Dotknij, aby uruchomić. Uruchamianie w tle blokuje: " + b.joinToString(", ")
            else -> "Uruchomię przy zgaszonym ekranie — albo dotknij teraz"
        }
        val nb = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (dead.size == 1) "$names nie działa" else "Nie działają: $names")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(launchAll)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, if (dead.size == 1) "Uruchom" else "Uruchom wszystkie", launchAll).build())
        if (b.isNotEmpty()) {
            val fix = PendingIntent.getActivity(app, 32, Screen.SETTINGS.intent(app).putExtra("open", "guard"),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nb.addAction(Notification.Action.Builder(null, "Napraw uprawnienia", fix).build())
        }
        try { nm.notify(NOTIF_ID, nb.build()) } catch (_: Throwable) {}
    }

    fun cancelNotif(ctx: Context) {
        try { (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID) } catch (_: Throwable) {}
    }
}
