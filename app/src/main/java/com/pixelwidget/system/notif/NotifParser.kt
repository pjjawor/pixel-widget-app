package com.pixelwidget.system.notif

import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import com.pixelwidget.data.notif.NotifEvent

/** Zamienia powiadomienie Androida na [NotifEvent]. */
object NotifParser {
    /** [e] = null: to nie jest nowa wiadomość od kogoś (własna wiadomość w rozmowie, puste). [print] — odcisk treści, do wykrycia powtórek. */
    class Parsed(val e: NotifEvent?, val print: String, val messaging: Boolean)

    /** Powiadomienia, które nie są wiadomościami: muzyka, postęp, nawigacja, stałe usługi, nagłówki grup. */
    fun ignored(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification ?: return true
        val x = n.extras ?: return true
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return true
        if (n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0) return true
        if (x.containsKey(Notification.EXTRA_MEDIA_SESSION) || x.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 || x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) return true
        return n.category in setOf(Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SERVICE, "navigation", Notification.CATEGORY_CALL)
    }

    @Suppress("DEPRECATION")
    private fun bundles(x: Bundle, name: String): List<Bundle> = try { x.getParcelableArray(name)?.filterIsInstance<Bundle>() ?: emptyList() } catch (_: Throwable) { emptyList() }

    @Suppress("DEPRECATION")
    private fun person(b: Bundle, name: String): Person? = if (Build.VERSION.SDK_INT < 28) null else try { b.getParcelable(name) as? Person } catch (_: Throwable) { null }

    fun parse(ctx: Context, sbn: StatusBarNotification, ranking: Ranking?): Parsed {
        val n = sbn.notification; val x = n.extras
        fun s(k: String) = x.getCharSequence(k)?.toString()?.trim() ?: ""
        val title = s(Notification.EXTRA_TITLE).ifEmpty { s(Notification.EXTRA_TITLE_BIG) }
        val msgs = bundles(x, Notification.EXTRA_MESSAGES)
        val chat = s(Notification.EXTRA_CONVERSATION_TITLE)
        var text = s(Notification.EXTRA_BIG_TEXT).ifEmpty { s(Notification.EXTRA_TEXT) }
            .ifEmpty { x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()?.toString()?.trim() ?: "" }
        var sender = ""; var own = false; var stamp = 0L
        if (msgs.isNotEmpty()) {
            val last = msgs.withIndex().maxWithOrNull(compareBy({ it.value.getLong("time") }, { it.index }))!!.value
            fun who(b: Bundle) = person(b, "sender_person")?.name?.toString()?.trim() ?: b.getCharSequence("sender")?.toString()?.trim() ?: ""
            val me = person(x, "android.messagingUser")
            val myName = me?.name?.toString()?.trim() ?: s(Notification.EXTRA_SELF_DISPLAY_NAME)
            sender = who(last); stamp = last.getLong("time")
            last.getCharSequence("text")?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { text = it }
            // własna wiadomość: brak nadawcy (tak każe Android) albo ta sama osoba co użytkownik
            val p = person(last, "sender_person")
            own = if (sender.isEmpty()) msgs.any { who(it).isNotEmpty() } else (p?.key != null && p.key == me?.key) || (p?.key == null && myName.isNotEmpty() && sender == myName)
        }
        val group = x.getBoolean("android.isGroupConversation", false) || (msgs.isNotEmpty() && chat.isNotEmpty() && Build.VERSION.SDK_INT < 28)
        val print = "$title|$sender|$text|$stamp"
        if (own || (title.isEmpty() && text.isEmpty())) return Parsed(null, print, msgs.isNotEmpty())
        val ch = if (ranking != null) ranking.channel else null
        val loud = ranking != null && ranking.importance >= NotificationManager.IMPORTANCE_DEFAULT && (ch == null || ch.sound != null)
        return Parsed(NotifEvent(sbn.key, sbn.packageName, label(ctx, sbn.packageName), title, text, sender, chat, group, sbn.postTime.takeIf { it > 0 } ?: System.currentTimeMillis(),
            sbn.isClearable, replyAction(n) != null, loud), print, msgs.isNotEmpty())
    }

    /** Przycisk „Odpowiedz” z polem tekstowym (także ten przeznaczony dla zegarka). */
    fun replyAction(n: Notification): Pair<Notification.Action, RemoteInput>? {
        val all = (n.actions?.toList() ?: emptyList()) + try { Notification.WearableExtender(n).actions } catch (_: Throwable) { emptyList() }
        for (a in all) { val i = a?.remoteInputs?.firstOrNull { it.allowFreeFormInput } ?: continue; if (a.actionIntent != null) return a to i }
        return null
    }

    private val labels = HashMap<String, String>()
    fun label(ctx: Context, pkg: String): String = synchronized(labels) { labels.getOrPut(pkg) { try { ctx.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } } catch (_: Throwable) { return pkg } } }
}
