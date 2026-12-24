package com.pixelwidget.system.recording

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context

/** Rozpoznawanie rozmów w komunikatorach po powiadomieniach i trybie dźwięku. */
object VoipCalls {
    /** Ostatnie powiadomienie połączenia z komunikatora: (pakiet, nazwa rozmówcy, kiedy). */
    @Volatile internal var lastPeer: Triple<String, String, Long>? = null

    /** Z MediaListener: powiadomienie kategorii „połączenie” z komunikatora (WhatsApp/Messenger pokazują w nim nazwę rozmówcy). */
    fun voipNotification(ctx: Context, pkg: String, title: String?) {
        if (title.isNullOrBlank() || pkg !in VOIP_APPS) return
        lastPeer = Triple(pkg, title.trim(), System.currentTimeMillis())
        val c = CallRec.call ?: return
        if (c.kind == "voip" && c.pkg == pkg && c.peer == null) {
            c.peer = title.trim()
            CallRec.statusChanged(ctx)
            val e = if (CallRec.session == null && CallEngine.paired(ctx)) listed(ctx, c) else null
            if (e != null) { if (CallRecPrefs.entryMode(e) == "auto") { CallNotifications.cancel(ctx, CallNotifications.NID_ASK); CallRec.start(ctx) } else CallNotifications.askNotif(ctx, c, e) }
        }
    }

    /** Wpis z listy wybranych osób pasujący do rozmowy (numer albo nazwa z kontaktów / komunikatora) albo null. */
    fun listed(ctx: Context, c: CallRec.Call): String? {
        val list = CallRecPrefs.always(ctx)
        if (list.isEmpty()) return null
        val num = c.number?.let { CallRecPrefs.digits9(it) }?.takeIf { it.length >= 6 }
        val names = listOfNotNull(c.peer, c.number?.let { CallRec.contactName(ctx, it) }).map { it.lowercase() }
        return list.firstOrNull { e ->
            val name = CallRecPrefs.entryName(e).trim().lowercase()
            val n = CallRecPrefs.digits9(CallRecPrefs.entryNumber(e))
            (num != null && n.length >= 6 && n == num) || (name.isNotEmpty() && names.any { it == name || it.startsWith("$name ") || name.startsWith("$it ") })
        }
    }

    /** Komunikatory, w których „tryb rozmowy” oznacza naprawdę rozmowę (nie dyktowanie, nie notatkę głosową). */
    internal val VOIP_APPS = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "com.facebook.orca", "com.facebook.mlite", "org.telegram.messenger", "org.thoughtcrime.securesms",
        "com.viber.voip", "com.skype.raider", "com.microsoft.teams", "com.google.android.apps.tachyon", "com.google.android.apps.meetings",
        "us.zoom.videomeetings", "com.discord", "com.instagram.android", "com.facebook.katana", "com.snapchat.android", "jp.naver.line.android",
        "com.slack", "com.cisco.webex.meetings", "com.wire",
    )

    internal val BROWSERS = setOf("com.android.chrome", "com.chrome.beta", "org.mozilla.firefox", "com.microsoft.emmx", "com.brave.browser",
        "com.opera.browser", "com.sec.android.app.sbrowser", "com.mi.globalbrowser", "com.vivaldi.browser")

    internal fun foregroundApp(ctx: Context): String? = try {
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val ev = usm.queryEvents(now - 60_000, now)
        var last: String? = null
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) last = e.packageName }
        last
    } catch (_: Throwable) { null }

    fun appName(ctx: Context, pkg: String?): String = when (pkg) {
        null -> "Komunikator"
        "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
        "com.facebook.orca", "com.facebook.mlite" -> "Messenger"
        "org.telegram.messenger" -> "Telegram"
        "org.thoughtcrime.securesms" -> "Signal"
        "com.viber.voip" -> "Viber"
        "com.skype.raider" -> "Skype"
        "com.microsoft.teams" -> "Teams"
        "com.google.android.apps.tachyon", "com.google.android.apps.meetings" -> "Meet"
        "us.zoom.videomeetings" -> "Zoom"
        "com.discord" -> "Discord"
        else -> try { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() } catch (_: Throwable) { "Komunikator" }
    }
}
