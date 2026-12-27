package com.pixelwidget.data.notif

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** Reguły i ustawienia modułu (jadą w kopii ustawień) oraz jego stan na tym telefonie (nie jedzie). */
object NotifStore {
    const val PREFS = "pixelwidget_notifrules"
    private const val STATE = "pixelwidget_notifstate"

    private fun p(ctx: Context): SharedPreferences = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun st(ctx: Context): SharedPreferences = ctx.getSharedPreferences(STATE, Context.MODE_PRIVATE)

    // ---------- reguły ----------

    @Volatile private var parsed: Pair<String?, List<NotifRule>> = null to emptyList()

    fun rules(ctx: Context): List<NotifRule> {
        val s = p(ctx).getString("rules", null)
        parsed.let { if (it.first == s) return it.second }
        return NotifRule.list(s).also { parsed = s to it }
    }

    fun setRules(ctx: Context, l: List<NotifRule>) = p(ctx).edit().putString("rules", NotifRule.json(l)).apply()

    fun rule(ctx: Context, id: String): NotifRule? = rules(ctx).firstOrNull { it.id == id }

    /** Zapisuje zmienioną regułę w jej miejscu albo dodaje nową na początek listy (najważniejsza). */
    fun save(ctx: Context, r: NotifRule) {
        val l = rules(ctx)
        setRules(ctx, if (l.any { it.id == r.id }) l.map { if (it.id == r.id) r else it } else listOf(r) + l)
    }

    fun delete(ctx: Context, id: String) = setRules(ctx, rules(ctx).filter { it.id != id })

    fun move(ctx: Context, id: String, by: Int) {
        val l = rules(ctx).toMutableList()
        val i = l.indexOfFirst { it.id == id }
        if (i < 0 || i + by !in l.indices) return
        l.add(i + by, l.removeAt(i)); setRules(ctx, l)
    }

    // ---------- ustawienia ----------

    fun opts(ctx: Context): NotifOpts {
        val s = p(ctx); val d = NotifOpts()
        return NotifOpts(
            on = s.getBoolean("o_on", d.on), history = s.getBoolean("o_history", d.history), keepDays = s.getInt("o_keep", d.keepDays),
            takeover = s.getStringSet("o_takeover", null)?.toSet() ?: emptySet(), sound = s.getString("o_sound", d.sound) ?: "", vib = s.getString("o_vib", d.vib) ?: d.vib,
            burst = s.getInt("o_burst", d.burst), skip = s.getStringSet("o_skip", null)?.toSet() ?: emptySet(),
        )
    }

    fun saveOpts(ctx: Context, o: NotifOpts) {
        if (o.on && !p(ctx).getBoolean("o_on", false)) st(ctx).edit().putLong("onSince", System.currentTimeMillis()).apply()
        p(ctx).edit().putBoolean("o_on", o.on).putBoolean("o_history", o.history).putInt("o_keep", o.keepDays).putStringSet("o_takeover", o.takeover)
            .putString("o_sound", o.sound).putString("o_vib", o.vib).putInt("o_burst", o.burst).putStringSet("o_skip", o.skip).apply()
    }

    /** Od kiedy moduł jest włączony (wcześniejszych powiadomień nie wpisujemy do historii). */
    fun onSince(ctx: Context): Long = st(ctx).getLong("onSince", Long.MAX_VALUE)

    // ---------- stan: przetrwa ubicie aplikacji ----------

    private fun map(ctx: Context, name: String): MutableMap<String, Long> = try {
        val o = JSONObject(st(ctx).getString(name, "{}") ?: "{}")
        o.keys().asSequence().associateWith { o.getLong(it) }.toMutableMap()
    } catch (_: Throwable) { HashMap() }

    private fun put(ctx: Context, name: String, m: Map<String, Long>) = st(ctx).edit().putString(name, JSONObject(m).toString()).apply()

    /** Powiadomienie odłożone do chwili [until]. */
    fun snoozed(ctx: Context, key: String, until: Long, now: Long) = put(ctx, "snoozed", map(ctx, "snoozed").filterValues { it > now - DAY } + (key to until))

    /** Czy to powiadomienie właśnie wraca z odłożenia (pytanie zużywa wpis, więc następne z tym kluczem jest nowe). */
    fun takeSnoozed(ctx: Context, key: String, now: Long): Boolean {
        val m = map(ctx, "snoozed"); val until = m[key] ?: return false
        if (now < until - 10_000) return false
        m.remove(key); put(ctx, "snoozed", m)
        return now < until + DAY
    }

    fun lastReply(ctx: Context, conversation: String): Long = map(ctx, "replied")[conversation] ?: 0L
    fun replied(ctx: Context, conversation: String, now: Long) = put(ctx, "replied", map(ctx, "replied").filterValues { it > now - 7 * DAY } + (conversation to now))

    /** Przypomnienie: [next] = kiedy, [left] = ile jeszcze razy. */
    data class Reminder(val key: String, val rule: String, val next: Long, val left: Int, val row: Long = -1)

    fun reminders(ctx: Context): List<Reminder> = try {
        val o = JSONObject(st(ctx).getString("reminders", "{}") ?: "{}")
        o.keys().asSequence().map { k -> o.getJSONObject(k).let { Reminder(k, it.getString("r"), it.getLong("n"), it.getInt("l"), it.optLong("h", -1)) } }.toList()
    } catch (_: Throwable) { emptyList() }

    fun setReminders(ctx: Context, l: List<Reminder>) {
        val o = JSONObject()
        for (r in l) o.put(r.key, JSONObject().put("r", r.rule).put("n", r.next).put("l", r.left).put("h", r.row))
        st(ctx).edit().putString("reminders", o.toString()).apply()
    }

    private const val DAY = 86_400_000L
}
