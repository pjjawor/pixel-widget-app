package com.pixelwidget.data.notif

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * Historia powiadomień: baza tylko w tym telefonie, w katalogu pomijanym przez kopie zapasowe Androida
 * (mogą tu być kody i prywatne rozmowy). Funkcje blokują — wołać poza wątkiem interfejsu, z wyjątkiem krótkich odczytów ekranu.
 */
class NotifHistory private constructor(ctx: Context) : SQLiteOpenHelper(ctx, File(ctx.noBackupFilesDir, "notif_history.db").path, null, 1) {
    data class Row(val id: Long, val key: String, val pkg: String, val app: String, val title: String, val text: String, val sender: String, val chat: String, val group: Boolean, val canReply: Boolean,
                   val at: Long, val rule: String, val outcome: String) {
        fun event() = NotifEvent(key, pkg, app, title, text, sender, chat, group, at, canReply = canReply)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE n(id INTEGER PRIMARY KEY AUTOINCREMENT, k TEXT NOT NULL, pkg TEXT NOT NULL, app TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL, sender TEXT NOT NULL, chat TEXT NOT NULL, " +
            "grp INTEGER NOT NULL, rep INTEGER NOT NULL, at INTEGER NOT NULL, rule TEXT NOT NULL, outcome TEXT NOT NULL, find TEXT NOT NULL)")
        db.execSQL("CREATE INDEX n_at ON n(at)")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { db.execSQL("DROP TABLE IF EXISTS n"); onCreate(db) }

    @Synchronized fun add(e: NotifEvent, rule: String, outcome: String, keepDays: Int): Long {
        val id = writableDatabase.insert("n", null, ContentValues().apply {
            put("k", e.key); put("pkg", e.pkg); put("app", e.app); put("title", e.title.take(300)); put("body", e.text.take(4000)); put("sender", e.sender.take(200)); put("chat", e.chat.take(200))
            put("grp", if (e.group) 1 else 0); put("rep", if (e.canReply) 1 else 0); put("at", e.at); put("rule", rule); put("outcome", outcome)
            put("find", NotifEngine.norm("${e.app} ${e.title} ${e.sender} ${e.chat} ${e.text}").take(5000))
        })
        if (id % 50 == 0L) prune(keepDays, e.at)
        return id
    }

    @Synchronized fun append(id: Long, more: String) { if (id > 0) writableDatabase.execSQL("UPDATE n SET outcome = CASE WHEN outcome = '' THEN ? ELSE outcome || ' · ' || ? END WHERE id = ?", arrayOf<Any>(more, more, id)) }

    @Synchronized fun has(key: String, at: Long): Boolean = readableDatabase.rawQuery("SELECT 1 FROM n WHERE k = ? AND at >= ? LIMIT 1", arrayOf(key, at.toString())).use { it.moveToFirst() }

    /** Usuwa wpisy starsze niż [keepDays] dni i ponad limit [max]. */
    @Synchronized fun prune(keepDays: Int, now: Long = System.currentTimeMillis(), max: Int = MAX) {
        writableDatabase.delete("n", "at < ?", arrayOf((now - keepDays * 86_400_000L).toString()))
        writableDatabase.execSQL("DELETE FROM n WHERE id NOT IN (SELECT id FROM n ORDER BY at DESC, id DESC LIMIT $max)")
    }

    @Synchronized fun clear() { writableDatabase.delete("n", null, null) }
    @Synchronized fun delete(id: Long) { writableDatabase.delete("n", "id = ?", arrayOf(id.toString())) }
    @Synchronized fun deleteApp(pkg: String) { writableDatabase.delete("n", "pkg = ?", arrayOf(pkg)) }

    /** Najnowsze pierwsze; [query] — każde słowo musi wystąpić. */
    @Synchronized fun search(query: String = "", pkg: String? = null, limit: Int = 100): List<Row> {
        val where = ArrayList<String>(); val args = ArrayList<String>()
        if (pkg != null) { where += "pkg = ?"; args += pkg }
        for (w in NotifEngine.norm(query).split(' ').filter { it.isNotEmpty() }) { where += "find LIKE ? ESCAPE '\\'"; args += "%" + w.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" }
        return readableDatabase.query("n", null, where.joinToString(" AND ").ifEmpty { null }, args.toTypedArray(), null, null, "at DESC, id DESC", limit.toString()).use { c -> buildList { while (c.moveToNext()) add(row(c)) } }
    }

    /** Aplikacje z historii od najczęstszej: pakiet, nazwa. */
    @Synchronized fun apps(limit: Int = 12): List<Pair<String, String>> =
        readableDatabase.rawQuery("SELECT pkg, MAX(app) FROM n GROUP BY pkg ORDER BY COUNT(*) DESC, pkg LIMIT $limit", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0) to c.getString(1)) } }

    @Synchronized fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM n", null).use { it.moveToFirst(); it.getInt(0) }

    private fun row(c: Cursor): Row {
        fun s(n: String) = c.getString(c.getColumnIndexOrThrow(n)) ?: ""
        fun l(n: String) = c.getLong(c.getColumnIndexOrThrow(n))
        return Row(l("id"), s("k"), s("pkg"), s("app"), s("title"), s("body"), s("sender"), s("chat"), l("grp") == 1L, l("rep") == 1L, l("at"), s("rule"), s("outcome"))
    }

    companion object {
        const val MAX = 5000
        @Volatile private var one: NotifHistory? = null
        fun get(ctx: Context): NotifHistory = one ?: synchronized(this) { one ?: NotifHistory(ctx.applicationContext).also { one = it } }
        /** Testy: każdy dostaje świeżą bazę. */
        fun reset() = synchronized(this) { one?.close(); one = null }
    }
}
