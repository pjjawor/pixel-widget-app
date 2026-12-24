package com.pixelwidget.data.tasks

import android.content.Context
import com.pixelwidget.core.Http
import com.pixelwidget.core.WidgetRefresh
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** Synchronizacja notatek i zadań w aplikacji: magazyn w preferencjach, kolejka, wysyłka w tle. */
object SheetSync {
    private const val PREFS = "pixelwidget_sheetsync"
    private val lock = Any()
    private var core: SyncCore? = null
    private var coreOf: android.content.SharedPreferences? = null
    private val exec = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var pending: java.util.concurrent.ScheduledFuture<*>? = null

    /** Transport do testów (zamiast HTTP). */
    @Volatile var transport: ((String, String) -> String)? = null

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun url(ctx: Context) = p(ctx).getString("url", "")!!
    fun enabled(ctx: Context) = url(ctx).isNotEmpty()
    fun key(ctx: Context): String = p(ctx).getString("key", null) ?: SyncCore.newId().also { p(ctx).edit().putString("key", it).apply() }
    fun lastSync(ctx: Context) = p(ctx).getLong("lastSync", 0L)
    fun lastError(ctx: Context): String? = p(ctx).getString("error", null)
    fun pendingCount(ctx: Context) = synchronized(lock) { core(ctx).queue.size }

    private fun device(ctx: Context): String = p(ctx).getString("device", null)
        ?: ("${android.os.Build.MODEL}-${SyncCore.newId().take(4)}").replace(' ', '_').also { p(ctx).edit().putString("device", it).apply() }

    private fun core(ctx: Context): SyncCore {
        val prefs = p(ctx)
        core?.let { if (coreOf === prefs) return it }
        coreOf = prefs
        val c = SyncCore(device(ctx))
        try { p(ctx).getString("state", null)?.let { c.load(JSONObject(it)) } } catch (_: Throwable) {}
        core = c
        migrate(ctx, c)
        return c
    }

    private fun persist(ctx: Context, c: SyncCore) { p(ctx).edit().putString("state", c.toJson().toString()).apply() }

    /** Dawne listy (zadania i notatki zapisane po indeksach) → wpisy z id. Raz. */
    private fun migrate(ctx: Context, c: SyncCore) {
        if (p(ctx).getBoolean("migrated", false)) return
        val now = System.currentTimeMillis()
        try {
            val old = ctx.getSharedPreferences("pixelwidget_todo", Context.MODE_PRIVATE).getString("items", null)
            if (old != null) {
                val a = JSONArray(old)
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i); val id = SyncCore.newId()
                    c.set("todo", id, "title", o.optString("t"), now, false); c.set("todo", id, "done", if (o.optBoolean("d")) "1" else "0", now, false)
                    c.set("todo", id, "order", i.toString(), now, false)
                }
            }
            val notes = ctx.getSharedPreferences("pixelwidget_tasks", Context.MODE_PRIVATE).getString("localNotes", null)
            if (notes != null) {
                val a = JSONArray(notes)
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i); val id = SyncCore.newId()
                    c.set("note", id, "title", o.optString("t"), o.optLong("at", now), false); c.set("note", id, "body", o.optString("b"), o.optLong("at", now), false)
                    c.set("note", id, "order", i.toString(), now, false)
                }
            }
        } catch (_: Throwable) {}
        persist(ctx, c)
        p(ctx).edit().putBoolean("migrated", true).apply()
    }

    // ---------- odczyt / zapis z aplikacji ----------

    class Item(val id: String, val title: String, val done: Boolean, val body: String, val at: Long)

    fun list(ctx: Context, kind: String): List<Item> = synchronized(lock) {
        core(ctx).list(kind).map { Item(it.id, it.get("title"), it.get("done") == "1", it.get("body"), it.last) }
    }

    /** Zmiany w jednej transakcji: zapis, kolejka, wysyłka po chwili (kilka szybkich zmian = jedno połączenie). */
    fun edit(ctx: Context, f: (SyncCore, Long, Boolean) -> Unit) {
        synchronized(lock) {
            val c = core(ctx)
            f(c, System.currentTimeMillis(), enabled(ctx))
            persist(ctx, c)
        }
        if (enabled(ctx)) schedule(ctx, 2000)
    }

    /** Zapis całej listy zadań (z ekranu): różnice po id → operacje na polach. */
    fun saveTodos(ctx: Context, items: List<Todo.Item>) = edit(ctx) { c, now, q ->
        val keep = items.map { it.id }.toSet()
        for (r in c.list("todo")) if (r.id !in keep) c.delete("todo", r.id, now, q)
        for (it in items) {
            c.set("todo", it.id, "title", it.text, now, q)
            c.set("todo", it.id, "done", if (it.done) "1" else "0", now, q)
        }
        c.reorder("todo", items.map { it.id }, now, q)
    }

    /**
     * Zapis notatki. [origTitle]/[origBody] — wartości z chwili otwarcia: zapisujemy tylko pola, które użytkownik zmienił,
     * więc zmiana treści na innym urządzeniu w tym czasie nie zostanie nadpisana starą wersją.
     */
    fun saveNote(ctx: Context, id: String?, title: String, body: String, top: Boolean = true, origTitle: String? = null, origBody: String? = null): String {
        val nid = id ?: SyncCore.newId()
        edit(ctx) { c, now, q ->
            val isNew = c.rec("note", nid) == null
            if (isNew || origTitle == null || title != origTitle) c.set("note", nid, "title", title, now, q)
            if (isNew || origBody == null || body != origBody) c.set("note", nid, "body", body, now, q)
            if (isNew) {
                val first = c.list("note").filter { it.id != nid }.minOfOrNull { it.order }
                c.set("note", nid, "order", SyncCore.fmt(if (first == null) 0.0 else if (top) first - 1 else first + 1), now, q)
            }
        }
        return nid
    }

    fun deleteNote(ctx: Context, id: String) = edit(ctx) { c, now, q -> c.delete("note", id, now, q) }

    // ---------- konfiguracja ----------

    fun setUrl(ctx: Context, u: String) {
        val clean = u.trim()
        val was = enabled(ctx)
        p(ctx).edit().putString("url", clean).remove("error").apply()
        if (clean.isNotEmpty() && !was) synchronized(lock) {
            // pierwsze włączenie: wszystko, co już jest w telefonie, idzie do arkusza; zmiany z arkusza od początku
            val c = core(ctx)
            c.queue.clear(); c.since = 0
            c.snapshotOps(System.currentTimeMillis())
            persist(ctx, c)
        }
        if (clean.isNotEmpty()) schedule(ctx, 0)
    }

    /** Treść skryptu z kluczem tej instalacji — do wklejenia w Apps Script. */
    fun script(ctx: Context): String = try {
        ctx.assets.open("sheets/notatki.gs").bufferedReader().use { it.readText() }.replace("__KLUCZ__", key(ctx))
    } catch (_: Throwable) { "" }

    // ---------- wysyłka ----------

    fun schedule(ctx: Context, delayMs: Long) {
        if (!enabled(ctx)) return
        val app = ctx.applicationContext
        pending?.cancel(false)
        pending = exec.schedule(Runnable { syncNow(app) }, delayMs, TimeUnit.MILLISECONDS)
    }

    /** Z minutowego alarmu: zaległe zmiany po minucie od ostatniej próby, a co 10 min — pobranie zmian z arkusza. */
    fun periodic(ctx: Context) {
        if (!enabled(ctx)) return
        val now = System.currentTimeMillis()
        val last = p(ctx).getLong("lastTry", 0L)
        if ((pendingCount(ctx) > 0 && now - last > 60_000L) || now - last > 10 * 60_000L) schedule(ctx, 0)
    }

    /** Synchronizacja (blokuje; wołać w tle). Zwraca null albo opis błędu. */
    fun syncNow(ctx: Context): String? {
        if (!enabled(ctx)) return "Synchronizacja wyłączona"
        p(ctx).edit().putLong("lastTry", System.currentTimeMillis()).apply()
        var rounds = 0
        while (rounds++ < 5) {
            val (reqTxt, sent) = synchronized(lock) { val c = core(ctx); c.request(key(ctx)).toString() to c.queue.size.coerceAtMost(400) }
            val resp = try { post(ctx, reqTxt) } catch (t: Throwable) {
                val e = "Brak połączenia z arkuszem: ${t.message ?: t.javaClass.simpleName}"
                p(ctx).edit().putString("error", e).apply()
                return e
            }
            val changed = try {
                synchronized(lock) { val c = core(ctx); val n = c.handle(JSONObject(resp)); persist(ctx, c); n }
            } catch (t: Throwable) {
                val e = "Arkusz odpowiedział błędem: ${t.message}"
                p(ctx).edit().putString("error", e).apply()
                return e
            }
            p(ctx).edit().putLong("lastSync", System.currentTimeMillis()).remove("error").apply()
            if (changed > 0) try { WidgetRefresh.redraw(ctx) } catch (_: Throwable) {}
            // w kolejce zostały kolejne operacje (ponad limit jednej paczki albo dopisane w trakcie) — następna runda
            if (sent < 400 && synchronized(lock) { core(ctx).queue.isEmpty() }) return null
        }
        return null
    }

    private fun post(ctx: Context, body: String): String {
        transport?.let { return it(url(ctx), body) }
        // Apps Script odpowiada przekierowaniem 302 → GET na googleusercontent
        val txt = Http.text(url(ctx), headers = mapOf("Content-Type" to Http.JSON), method = "POST", body = body, readMs = 30_000)
        if (!txt.trimStart().startsWith("{")) throw IllegalStateException("to nie jest adres skryptu (sprawdź, czy wdrożenie ma dostęp „Każdy”)")
        return txt
    }

    /** Test adresu: GET doGet → „pixelwidget-notatki”. */
    fun test(ctx: Context, u: String): String? = try {
        val txt = Http.text(u.trim())
        if (txt.contains("pixelwidget-notatki")) null else "Pod tym adresem nie ma skryptu Pixel Widget"
    } catch (t: Throwable) { "Nie mogę połączyć: ${t.message}" }

    /** Wczytaj stan od nowa (po imporcie kopii ustawień, w testach). */
    fun reload() { synchronized(lock) { core = null; coreOf = null } }
}
