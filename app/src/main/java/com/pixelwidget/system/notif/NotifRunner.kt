package com.pixelwidget.system.notif

import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.StatusBarNotification
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.data.notif.NotifEngine
import com.pixelwidget.data.notif.NotifEvent
import com.pixelwidget.data.notif.NotifHistory
import com.pixelwidget.data.notif.NotifPlan
import com.pixelwidget.data.notif.NotifRule
import com.pixelwidget.data.notif.NotifStore
import com.pixelwidget.data.notif.PhoneState
import com.pixelwidget.system.GuardLog
import java.util.concurrent.Executors

/**
 * Reguły powiadomień w działaniu: dostaje każde powiadomienie z MediaListener, pyta [NotifEngine], co zrobić, i to robi.
 * Wszystko na głównym wątku; tylko zapis historii idzie w tło.
 */
object NotifRunner {
    /** Testy wysyłają powiadomienia z własnej aplikacji; normalnie są pomijane (zapętlenie). */
    @Volatile var includeOwn = false

    private class Seen(val print: String, var removedAt: Long = 0L)
    private val seen = object : LinkedHashMap<String, Seen>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Seen>?) = size > 400 }
    private val sounded = object : LinkedHashMap<String, Long>(32, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Long>?) = size > 200 }
    private val disk = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun ranking(s: NotificationListenerService, key: String): Ranking? = try { Ranking().takeIf { s.currentRanking?.getRanking(key, it) == true } } catch (_: Throwable) { null }

    /**
     * Dostęp do powiadomień działa (start telefonu, powrót po ubiciu). Powiadomień, które już są na pasku, nie odgrywamy;
     * te, które przyszły bez nas, trafiają do historii z adnotacją — widać wtedy, że telefon ubijał aplikację.
     */
    fun connected(s: NotificationListenerService) {
        val o = NotifStore.opts(s)
        if (!o.on) return
        val active = try { s.activeNotifications?.toList() } catch (_: Throwable) { null } ?: return
        val now = System.currentTimeMillis()
        val since = NotifStore.onSince(s)
        for (n in active) {
            if ((n.packageName == s.packageName && !includeOwn) || NotifParser.ignored(n)) continue
            val p = try { NotifParser.parse(s, n, null) } catch (_: Throwable) { continue }
            seen[n.key] = Seen(p.print)
            val e = p.e ?: continue
            if (o.history && e.pkg !in o.skip && e.at in since..now) disk.execute { try { NotifHistory.get(s).run { if (!has(e.key, e.at)) add(e, "", "przyszło, gdy Pixel Widget nie działał", o.keepDays) } } catch (_: Throwable) {} }
        }
        val keys = active.map { it.key }.toSet()
        NotifStore.setReminders(s, NotifStore.reminders(s).filter { it.key in keys })
        schedule(s)
    }

    fun posted(s: NotificationListenerService, sbn: StatusBarNotification) {
        val o = NotifStore.opts(s)
        if (!o.on || (sbn.packageName == s.packageName && !includeOwn) || NotifParser.ignored(sbn)) return
        val now = System.currentTimeMillis()
        val rank = ranking(s, sbn.key)
        val p = NotifParser.parse(s, sbn, rank)
        val back = NotifStore.takeSnoozed(s, sbn.key, now)
        val old = seen[sbn.key]
        seen[sbn.key] = Seen(p.print)
        if (!back && old != null) {
            // ta sama treść pokazana jeszcze raz (odświeżenie, zdjęcie nadawcy, zmiana przycisków)
            if (old.print == p.print && (old.removedAt == 0L || now - old.removedAt < 3_000)) return
            // cicha aktualizacja widocznego powiadomienia; w komunikatorach to jednak nowa wiadomość
            if (old.removedAt == 0L && !p.messaging && sbn.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) return
        }
        val e = p.e ?: return
        val dnd = s.currentInterruptionFilter.let { it != NotificationListenerService.INTERRUPTION_FILTER_ALL && it != NotificationListenerService.INTERRUPTION_FILTER_UNKNOWN } && rank?.matchesInterruptionFilter() != true
        val plan = NotifEngine.decide(NotifStore.rules(s), o, e, NotifAlert.phone(s, dnd), now, sounded[e.conversation] ?: 0L, NotifStore.lastReply(s, e.conversation), back)
        val failed = act(s, sbn, e, plan, now)
        val outcome = (plan.notes + failed).joinToString(" · ")
        val name = plan.rule?.title { NotifParser.label(s, it) } ?: ""
        val log = o.history && e.pkg !in o.skip
        if (log || plan.remindMin > 0) disk.execute {
            val row = if (log) try { NotifHistory.get(s).add(e, name, outcome, o.keepDays) } catch (_: Throwable) { -1L } else -1L
            if (plan.remindMin > 0) main.post { remind(s, sbn.key, plan, now, row) }
        }
    }

    /** Wykonuje plan; zwraca opisy tego, co się nie udało. */
    private fun act(s: NotificationListenerService, sbn: StatusBarNotification, e: NotifEvent, plan: NotifPlan, now: Long): List<String> {
        val failed = ArrayList<String>()
        fun step(what: String, f: () -> Unit) { try { f() } catch (t: Throwable) { failed += "nie udało się: $what (${t.javaClass.simpleName})" } }
        // odpowiedź przed ukryciem: po skasowaniu powiadomienia część aplikacji unieważnia przycisk
        plan.reply?.let { r -> step("odpowiedź") { NotifStore.replied(s, e.conversation, now); reply(s, sbn, r) } }
        if (plan.hide) step("ukrycie") { s.cancelNotification(sbn.key); main.postDelayed({ dropEmptySummary(s, sbn) }, 700) }
        if (plan.snoozeMin > 0) step("odłożenie") { val ms = plan.snoozeMin * 60_000L; NotifStore.snoozed(s, sbn.key, now + ms, now); s.snoozeNotification(sbn.key, ms) }
        if (plan.sound != null || plan.vib != null) sounded[e.conversation] = now
        plan.sound?.let { if (!NotifAlert.sound(s, it)) failed += "nie udało się zagrać dźwięku" }
        plan.vib?.let { NotifAlert.vibrate(s, it) }
        if (plan.speak) step("czytanie") { NotifAlert.speak(s, NotifEngine.spoken(e)) }
        return failed
    }

    private fun reply(ctx: Context, sbn: StatusBarNotification, text: String) {
        val (a, input) = NotifParser.replyAction(sbn.notification) ?: throw IllegalStateException()
        val i = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        RemoteInput.addResultsToIntent(a.remoteInputs, i, Bundle().apply { putCharSequence(input.resultKey, text) })
        a.actionIntent.send(ctx, 0, i)
    }

    /** Po ukryciu ostatniego powiadomienia z grupy zostaje pusty nagłówek („2 nowe wiadomości”) — też go usuń. */
    private fun dropEmptySummary(s: NotificationListenerService, gone: StatusBarNotification) {
        try {
            val same = s.activeNotifications?.filter { it.packageName == gone.packageName && it.groupKey == gone.groupKey } ?: return
            if (same.isNotEmpty() && same.all { it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 && it.isClearable }) same.forEach { s.cancelNotification(it.key) }
        } catch (_: Throwable) {}
    }

    fun removed(s: NotificationListenerService, sbn: StatusBarNotification) {
        seen[sbn.key]?.removedAt = System.currentTimeMillis()
        val l = NotifStore.reminders(s)
        if (l.any { it.key == sbn.key }) { NotifStore.setReminders(s, l.filter { it.key != sbn.key }); schedule(s) }
    }

    // ---------- przypominanie ----------

    private fun remind(ctx: Context, key: String, plan: NotifPlan, now: Long, row: Long) {
        // powiadomienie mogło zniknąć, zanim zapisała się historia
        if (seen[key]?.removedAt?.let { it > 0 } == true) return
        val r = NotifStore.Reminder(key, plan.rule?.id ?: return, now + plan.remindMin * 60_000L, plan.remindMax, row)
        NotifStore.setReminders(ctx, NotifStore.reminders(ctx).filter { it.key != key } + r)
        schedule(ctx)
    }

    private fun intent(ctx: Context) = PendingIntent.getBroadcast(ctx, 61, Intent(ctx, NotifAlarmReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val next = NotifStore.reminders(ctx).minOfOrNull { it.next }
        if (next == null || !NotifStore.opts(ctx).on) { am.cancel(intent(ctx)); return }
        val at = next.coerceAtLeast(System.currentTimeMillis() + 500)
        try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(ctx)) } catch (_: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent(ctx)) }
    }

    /** Budzik przypomnień. Bez dostępu do powiadomień nie wiadomo, czy wiadomość jeszcze wisi, więc spróbuj za chwilę. */
    fun alarm(ctx: Context, now: Long = System.currentTimeMillis()) {
        val list = NotifStore.reminders(ctx)
        if (list.isEmpty()) return
        val s = NotificationAccess.instance
        val active = try { s?.activeNotifications?.map { it.key }?.toSet() } catch (_: Throwable) { null }
        if (s == null || active == null) {
            if (NotificationAccess.allowed(ctx)) try { NotificationListenerService.requestRebind(NotificationAccess.component(ctx)) } catch (_: Throwable) {}
            NotifStore.setReminders(ctx, list.filter { it.next > now - 3_600_000 }.map { if (it.next <= now) it.copy(next = now + 60_000) else it }); schedule(ctx); return
        }
        val o = NotifStore.opts(ctx); val (dow, min) = NotifEngine.clock(now)
        var alert: NotifRule? = null; var key = ""
        val keep = ArrayList<NotifStore.Reminder>()
        for (r in list) {
            val rule = NotifStore.rule(ctx, r.rule)
            if (r.key !in active || rule == null || !rule.on || rule.remindMin <= 0 || !NotifEngine.inTime(rule, dow, min)) continue
            if (r.next > now) { keep += r; continue }
            alert = rule; key = r.key
            val nr = rule.remindMax - r.left + 1
            disk.execute { try { NotifHistory.get(ctx).append(r.row, "przypomnienie $nr z ${rule.remindMax.coerceAtLeast(nr)}") } catch (_: Throwable) {} }
            if (r.left > 1) keep += r.copy(next = now + rule.remindMin * 60_000L, left = r.left - 1)
        }
        NotifStore.setReminders(ctx, keep); schedule(ctx)
        alert?.let { rule ->
            val dnd = s.currentInterruptionFilter.let { it != NotificationListenerService.INTERRUPTION_FILTER_ALL && it != NotificationListenerService.INTERRUPTION_FILTER_UNKNOWN } && ranking(s, key)?.matchesInterruptionFilter() != true
            ring(ctx, if (rule.alert == NotifRule.OWN) rule.sound else o.sound, if (rule.alert == NotifRule.OWN) rule.vib else o.vib, NotifAlert.phone(ctx, dnd))
        }
    }

    private fun ring(ctx: Context, sound: String, vib: String, p: PhoneState) {
        if (p.dnd || p.ringer == 0) return
        if (sound != NotifRule.NO_SOUND && p.ringer == 2 && !p.inCall) NotifAlert.sound(ctx, sound)
        NotifAlert.vibrate(ctx, vib)
    }

    /** Moduł włączono albo wyłączono w ustawieniach. */
    fun switched(ctx: Context, on: Boolean) {
        seen.clear(); sounded.clear()
        if (!on) { NotifStore.setReminders(ctx, emptyList()); NotifAlert.stop() } else NotificationAccess.instance?.let { connected(it) }
        schedule(ctx)
        GuardLog.note(ctx, "Reguły powiadomień: " + if (on) "włączone" else "wyłączone")
    }

    /** Testy: poczekaj na zapis historii i zacznij od zera. */
    fun flush() { disk.submit {}.get() }
    fun reset() { flush(); seen.clear(); sounded.clear() }
}
