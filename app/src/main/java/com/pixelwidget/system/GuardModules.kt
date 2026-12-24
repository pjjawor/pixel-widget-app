package com.pixelwidget.system

import android.content.Context
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.system.recording.CallEngine
import com.pixelwidget.system.recording.CallRec
import com.pixelwidget.system.recording.DictService
import com.pixelwidget.system.recording.ScreenRecService
import com.pixelwidget.system.recording.WirelessDebugging
import com.pixelwidget.widget.WidgetTicker

/** Własne usługi Pixel Widget: czy działają i jak je naprawić. */
object GuardModules {
    /** Stan modułu: ok = true/false, null = nie dotyczy (wyłączony przez użytkownika). [fix] — naprawa (w tle). */
    class Module(val id: String, val name: String, val ok: Boolean?, val why: String, val fix: ((Context) -> Unit)?)

    fun modules(ctx: Context): List<Module> {
        val app = ctx.applicationContext
        val out = ArrayList<Module>()
        out += Module("service", "Usługa w tle (zegar, widgety)", KeepAliveService.running,
            if (KeepAliveService.running) "działa" else "zatrzymana przez system", { c -> WidgetTicker.startService(c) })
        out += Module("callwatch", "Wykrywanie rozmów", if (!CallEngine.paired(app)) null else CallRec.listening(),
            when { !CallEngine.paired(app) -> "nagrywanie rozmów nie jest skonfigurowane"; CallRec.listening() -> "nasłuchuje"; else -> "nie nasłuchuje" },
            { c -> CallRec.register(c) })
        if (CallEngine.paired(app)) {
            val alive = try { CallEngine.alive(app) } catch (_: Throwable) { false }
            val reconnect: (Context) -> Unit = { c -> CallEngine.ensure(c) }
            out += Module("callhelper", "Nagrywanie rozmów — proces pomocniczy", alive,
                if (alive) "połączony" else "rozłączony — otwórz „Nagrywanie rozmów” i dotknij „Połącz”",
                // debugowanie wyłączone = decyzja użytkownika, strażnik jej nie cofa
                reconnect.takeIf { WirelessDebugging.isOn(app) != false })
        }
        if (NotificationAccess.declared(app)) {
            val allowed = NotificationAccess.allowed(app)
            val conn = NotificationAccess.instance != null
            val rebind: (Context) -> Unit = { c -> try { android.service.notification.NotificationListenerService.requestRebind(NotificationAccess.component(c)) } catch (_: Throwable) {} }
            out += Module("notif", "Dostęp do powiadomień", if (!allowed) false else conn,
                when { !allowed -> "brak zgody — włącz w ustawieniach"; conn -> "połączony"; else -> "rozłączony przez system" },
                if (allowed) rebind else null)
        }
        val rec = listOfNotNull(
            if (ScreenRecService.state != ScreenRecService.State.IDLE) "ekran" else null,
            if (DictService.recording) "dyktafon" else null,
            if (CallRec.session != null) "rozmowa" else null,
        )
        out += Module("rec", "Nagrywanie", null, if (rec.isEmpty()) "nic się teraz nie nagrywa" else "trwa: " + rec.joinToString(", "), null)
        return out
    }

    /** Naprawia zepsute moduły (wołane przy każdym sprawdzeniu strażnika). */
    fun healModules(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            for (m in try { modules(app) } catch (_: Throwable) { emptyList() }) {
                if (m.ok == false && m.fix != null) {
                    val k = "modfix_${m.id}"
                    if (System.currentTimeMillis() - AppGuard.p(app).getLong(k, 0L) < 5 * 60_000L) continue
                    AppGuard.p(app).edit().putLong(k, System.currentTimeMillis()).apply()
                    GuardLog.note(app, "Moduł „${m.name}”: ${m.why} → naprawiam")
                    try { m.fix.invoke(app) } catch (_: Throwable) {}
                }
            }
        }.start()
    }
}
