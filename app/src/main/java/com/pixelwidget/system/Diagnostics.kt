package com.pixelwidget.system

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import com.pixelwidget.core.Format
import com.pixelwidget.data.calendar.NextAlarm
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.device.PhoneStats
import com.pixelwidget.data.device.ProcState
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.widget.GuardWidget
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Raport diagnostyczny do skopiowania (strażnik, widgety, błędy rysowania). */
object Diagnostics {
    private val fmt = SimpleDateFormat("d.MM HH:mm:ss", Format.PL)

    fun report(ctx: Context): String {
        val sb = StringBuilder()
        val pi = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0) } catch (_: Throwable) { null }
        sb.append("Pixel Widget — raport ${fmt.format(Date())}\n")
        sb.append("wersja: ${if (NotificationAccess.declared(ctx)) "pełna" else "lżejsza"}, zainstalowana ${pi?.lastUpdateTime?.let { fmt.format(Date(it)) }}\n")
        sb.append("telefon: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n\n")

        sb.append("== Strażnik ==\n")
        sb.append("włączony: ${AppGuard.enabled(ctx)}, tryb: ${AppGuard.mode(ctx)}, po odblokowaniu: ${AppGuard.unlockFallback(ctx)}, odświeżanie nieznanych: ${AppGuard.refreshUnknown(ctx)}\n")
        sb.append("nakładka: ${AppGuard.canStartFromBackground(ctx)}, Xiaomi okna w tle: ${AppGuard.miuiAllowed(ctx, AppGuard.MIUI_BG_START)}, " +
            "Xiaomi ekran blokady: ${AppGuard.miuiAllowed(ctx, AppGuard.MIUI_LOCKSCREEN)}\n")
        sb.append("dane o użyciu: ${PhoneStats.usageAllowed(ctx)}, dostęp do powiadomień: ${if (NotificationAccess.declared(ctx)) NotificationAccess.allowed(ctx).toString() + ", połączony: " + (NotificationAccess.instance != null) else "—"}\n")
        sb.append("usługa w tle działa: ${KeepAliveService.running}\n")
        sb.append("Bluetooth (akcesoria): uprawnienie ${BtBattery.allowed(ctx)}, ${BtBattery.devices(ctx).joinToString("; ") { "${it.name} [${it.kind}] ${if (it.level >= 0) "${it.level}%" else "bateria nieznana"}" }.ifEmpty { "brak połączonych" }}\n")
        for (pkg in AppGuard.watched(ctx)) {
            sb.append("\n• ${AppGuard.label(ctx, pkg)} ($pkg)\n")
            val ai = try { ctx.packageManager.getApplicationInfo(pkg, 0) } catch (_: Throwable) { null }
            if (ai == null) { sb.append("  nie zainstalowana / niewidoczna\n"); continue }
            val st = AppGuard.status(ctx, pkg)
            sb.append("  stan: ${st.st} — ${st.why}\n")
            sb.append("  stan procesu: ${ProcState.state(ctx, pkg)?.let { "$it (${ProcState.describe(it)})" } ?: "?"} · metoda: ${ProcState.method}\n")
            sb.append("  zatrzymana (flaga): ${(ai.flags and ApplicationInfo.FLAG_STOPPED) != 0}, włączona: ${ai.enabled}, ekran startowy: ${ctx.packageManager.getLaunchIntentForPackage(pkg) != null}\n")
            val l = NotificationAccess.instance
            if (l != null) {
                val n = try { l.activeNotifications?.filter { it.packageName == pkg }?.map { (if (it.isOngoing) "stałe" else "zwykłe") + ":" + (it.notification.channelId ?: "") } } catch (_: Throwable) { null }
                sb.append("  powiadomienia teraz: ${n ?: "?"}\n")
            }
            if (PhoneStats.usageAllowed(ctx)) try {
                val um = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
                val now = System.currentTimeMillis()
                val ev = um.queryEvents(now - 6 * 3600_000L, now)
                val e = UsageEvents.Event()
                val list = ArrayList<String>()
                while (ev.hasNextEvent()) {
                    ev.getNextEvent(e)
                    if (e.packageName == pkg) list += SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(e.timeStamp)) + " " + eventName(e.eventType)
                }
                sb.append("  zdarzenia (6 h): ${list.takeLast(12).joinToString("; ").ifEmpty { "brak" }}\n")
            } catch (t: Throwable) { sb.append("  zdarzenia: błąd $t\n") }
        }
        sb.append("\nDziennik strażnika:\n")
        AppGuard.log(ctx).take(25).forEach { sb.append("  $it\n") }

        sb.append("\n== Widgety ==\n")
        for ((id, kind) in Widgets.all(ctx)) {
            val err = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).getString("render_err_$id", null)
            sb.append("#$id ${kind.name}${if (err != null) " — BŁĄD: $err" else " — OK"}\n")
        }
        sb.append("strażnik (widget): ${GuardWidget.ids(ctx).size}\n")
        try { NextAlarm.get(ctx) } catch (_: Throwable) {}
        sb.append("budzik: ${NextAlarm.lastInfo}\n")
        ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).getString("alarmIgnored", null)?.let {
            sb.append("pominięty „budzik” innej aplikacji: $it\n")
        }
        return sb.toString()
    }

    private fun eventName(t: Int): String = when (t) {
        1 -> "na wierzchu"
        2 -> "w tle"
        23 -> "zatrzymana"
        19 -> "usługa START"
        20 -> "usługa STOP"
        26 -> "wyłączenie tel."
        27 -> "start tel."
        5 -> "konfiguracja"
        7 -> "interakcja"
        11 -> "kubełek"
        12 -> "powiadomienie"
        else -> "typ $t"
    }

    fun copy(ctx: Context, text: String) {
        try {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Pixel Widget — raport", text))
        } catch (_: Throwable) {}
    }
}
