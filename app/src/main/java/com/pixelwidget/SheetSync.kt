package com.pixelwidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Rdzeń synchronizacji notatek i zadań z Arkuszem Google (bez Androida — testowany na prawdziwym skrypcie).
 *
 * Zasady (takie same jak w skrypcie `assets/sheets/notatki.gs`):
 *  - stan lokalny jest zawsze aktualny (działa bez sieci); każda zmiana to operacja na jednym polu z unikalnym opId,
 *  - kolejka operacji czeka na sieć; serwer zapisuje operację raz (powtórka po zerwanym połączeniu nic nie psuje),
 *  - pole po polu wygrywa późniejsza zmiana (ts, urządzenie, numer) — dwie szybkie zmiany różnych pól się nie gubią,
 *  - usunięcie jest ostateczne: późniejsza edycja z innego urządzenia nie przywraca wpisu,
 *  - zegar logiczny: nowy znacznik czasu nigdy nie jest mniejszy niż ostatnio widziany (także z innego telefonu).
 */
class SyncCore(val device: String) {
    class Stamp(val ts: Long, val dev: String, val seq: Long) {
        fun newerThan(o: Stamp?): Boolean = when {
            o == null -> true
            ts != o.ts -> ts > o.ts
            dev != o.dev -> dev > o.dev
            else -> seq > o.seq
        }
    }

    class Rec(val id: String, val kind: String) {
        val f = HashMap<String, String>()
        val t = HashMap<String, Stamp>()
        var deleted = false
        var last = 0L
        fun get(k: String) = f[k] ?: ""
        val order get() = f["order"]?.toDoubleOrNull() ?: 0.0
    }

    class Op(val opId: String, val id: String, val kind: String, val field: String, val value: String, val ts: Long)

    val recs = LinkedHashMap<String, Rec>()
    val queue = ArrayList<Op>()
    var since = 0L
    var clock = 0L

    private fun key(kind: String, id: String) = "$kind/$id"
    fun rec(kind: String, id: String): Rec? = recs[key(kind, id)]

    fun nextTs(now: Long): Long { clock = maxOf(now, clock + 1); return clock }

    /** Lista aktywnych wpisów danego rodzaju, w kolejności. */
    fun list(kind: String): List<Rec> = recs.values.filter { it.kind == kind && !it.deleted }.sortedWith(compareBy<Rec>({ it.order }, { it.id }))

    /** Zmiana lokalna jednego pola. [queueOps] — false, gdy synchronizacja wyłączona (tylko stan lokalny). */
    fun set(kind: String, id: String, field: String, value: String, now: Long, queueOps: Boolean = true) {
        val r = recs.getOrPut(key(kind, id)) { Rec(id, kind) }
        if (r.deleted) return
        if (r.f[field] == value && r.t.containsKey(field)) return
        val ts = nextTs(now)
        r.f[field] = value
        r.t[field] = Stamp(ts, device, Long.MAX_VALUE)   // lokalna, jeszcze bez numeru z serwera — wygrywa z echem samej siebie
        r.last = maxOf(r.last, ts)
        if (queueOps) queue += Op(newId(), id, kind, field, value, ts)
    }

    fun delete(kind: String, id: String, now: Long, queueOps: Boolean = true) {
        val r = recs.getOrPut(key(kind, id)) { Rec(id, kind) }
        if (r.deleted) return
        r.deleted = true
        val ts = nextTs(now)
        r.last = maxOf(r.last, ts)
        // operacje na usuniętym wpisie, które jeszcze nie poszły, są zbędne
        queue.removeAll { it.kind == kind && it.id == id }
        if (queueOps) queue += Op(newId(), id, kind, "_deleted", "1", ts)
    }

    /** Wszystkie aktywne wpisy jako operacje (pierwsze włączenie synchronizacji: wysyłamy to, co już jest w telefonie). */
    fun snapshotOps(now: Long) {
        for (r in recs.values) {
            if (r.deleted) { queue += Op(newId(), r.id, r.kind, "_deleted", "1", nextTs(now)); continue }
            for ((k, v) in r.f) queue += Op(newId(), r.id, r.kind, k, v, r.t[k]?.ts ?: nextTs(now))
        }
    }

    fun request(key: String, max: Int = 400): JSONObject {
        val ops = JSONArray()
        for (o in queue.take(max)) ops.put(JSONObject().put("opId", o.opId).put("id", o.id).put("kind", o.kind).put("field", o.field).put("value", o.value).put("ts", o.ts))
        return JSONObject().put("key", key).put("device", device).put("since", since).put("ops", ops)
    }

    /** Odpowiedź serwera: usuń potwierdzone operacje, nałóż zmiany z innych urządzeń. Zwraca liczbę zmian, które coś zmieniły. */
    fun handle(resp: JSONObject): Int {
        if (!resp.optBoolean("ok")) throw IllegalStateException(resp.optString("error", "błąd serwera"))
        val applied = HashSet<String>()
        resp.optJSONArray("applied")?.let { a -> for (i in 0 until a.length()) applied += a.optString(i) }
        queue.removeAll { it.opId in applied }
        var changed = 0
        val ch = resp.optJSONArray("changes") ?: JSONArray()
        for (i in 0 until ch.length()) {
            val c = ch.getJSONObject(i)
            if (applyRemote(c.optString("kind"), c.optString("id"), c.optString("field"), c.optString("value"), c.optLong("ts"), c.optString("device"), c.optLong("seq"))) changed++
        }
        since = maxOf(since, resp.optLong("seq", since))
        return changed
    }

    fun applyRemote(kind: String, id: String, field: String, value: String, ts: Long, dev: String, seq: Long): Boolean {
        if (kind.isEmpty() || id.isEmpty() || field.isEmpty()) return false
        clock = maxOf(clock, ts)
        val r = recs.getOrPut(key(kind, id)) { Rec(id, kind) }
        r.last = maxOf(r.last, ts)
        if (field == "_deleted") {
            if (value == "1" && !r.deleted) { r.deleted = true; queue.removeAll { it.kind == kind && it.id == id }; return true }
            return false
        }
        val st = Stamp(ts, dev, seq)
        // własna zmiana wraca z serwera z prawdziwym numerem — zastąp znacznik, wartość ta sama
        val cur = r.t[field]
        if (cur != null && cur.seq == Long.MAX_VALUE && cur.ts == ts && cur.dev == dev) { r.t[field] = st; return false }
        if (!st.newerThan(cur)) return false
        val was = r.f[field]
        r.f[field] = value
        r.t[field] = st
        return was != value
    }

    // ---------- zapis ----------

    fun toJson(): JSONObject {
        val a = JSONArray()
        for (r in recs.values) {
            val f = JSONObject(); for ((k, v) in r.f) f.put(k, v)
            val t = JSONObject(); for ((k, s) in r.t) t.put(k, JSONArray().put(s.ts).put(s.dev).put(s.seq))
            a.put(JSONObject().put("id", r.id).put("k", r.kind).put("f", f).put("t", t).put("d", r.deleted).put("l", r.last))
        }
        val q = JSONArray()
        for (o in queue) q.put(JSONObject().put("o", o.opId).put("id", o.id).put("k", o.kind).put("f", o.field).put("v", o.value).put("ts", o.ts))
        return JSONObject().put("recs", a).put("queue", q).put("since", since).put("clock", clock)
    }

    fun load(o: JSONObject) {
        recs.clear(); queue.clear()
        val a = o.optJSONArray("recs") ?: JSONArray()
        for (i in 0 until a.length()) {
            val j = a.getJSONObject(i)
            val r = Rec(j.getString("id"), j.getString("k"))
            j.optJSONObject("f")?.let { f -> for (k in f.keys()) r.f[k] = f.getString(k) }
            j.optJSONObject("t")?.let { t -> for (k in t.keys()) t.getJSONArray(k).let { s -> r.t[k] = Stamp(s.getLong(0), s.getString(1), s.getLong(2)) } }
            r.deleted = j.optBoolean("d"); r.last = j.optLong("l")
            recs["${r.kind}/${r.id}"] = r
        }
        val q = o.optJSONArray("queue") ?: JSONArray()
        for (i in 0 until q.length()) q.getJSONObject(i).let { queue += Op(it.getString("o"), it.getString("id"), it.getString("k"), it.getString("f"), it.getString("v"), it.getLong("ts")) }
        since = o.optLong("since"); clock = o.optLong("clock")
    }

    /**
     * Kolejność po zmianie listy: zostawia wartości, które już są rosnące, a przestawionym / nowym nadaje wartość
     * pomiędzy sąsiadami — przesunięcie jednego wpisu to jedna operacja, nie przenumerowanie całej listy.
     */
    fun reorder(kind: String, ids: List<String>, now: Long, queueOps: Boolean) {
        var lower: Double? = null
        for ((i, id) in ids.withIndex()) {
            val r = rec(kind, id) ?: continue
            val cur = r.f["order"]?.toDoubleOrNull()
            // najbliższy dalszy wpis z poprawną (większą od lower) kolejnością
            var upper: Double? = null
            for (j in i + 1 until ids.size) {
                val v = rec(kind, ids[j])?.f?.get("order")?.toDoubleOrNull() ?: continue
                if (lower == null || v > lower) { upper = v; break }
            }
            val ok = cur != null && (lower == null || cur > lower) && (upper == null || cur < upper)
            val v = if (ok) cur!! else when {
                lower == null && upper == null -> 0.0
                lower == null -> upper!! - 1.0
                upper == null -> lower + 1.0
                else -> (lower + upper) / 2.0
            }
            if (!ok) set(kind, id, "order", fmt(v), now, queueOps)
            lower = v
        }
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString().replace("-", "").substring(0, 16)
        fun fmt(d: Double): String = if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()
    }
}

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
            if (changed > 0) try { Updater.updateAll(ctx) } catch (_: Throwable) {}
            // w kolejce zostały kolejne operacje (ponad limit jednej paczki albo dopisane w trakcie) — następna runda
            if (sent < 400 && synchronized(lock) { core(ctx).queue.isEmpty() }) return null
        }
        return null
    }

    private fun post(ctx: Context, body: String): String {
        transport?.let { return it(url(ctx), body) }
        val c = URL(url(ctx)).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.requestMethod = "POST"; c.doOutput = true
        c.instanceFollowRedirects = true   // Apps Script odpowiada przekierowaniem 302 → GET na googleusercontent
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else (c.errorStream ?: c.inputStream)).bufferedReader().use { it.readText() }
        if (code !in 200..299) throw IllegalStateException("HTTP $code")
        if (!txt.trimStart().startsWith("{")) throw IllegalStateException("to nie jest adres skryptu (sprawdź, czy wdrożenie ma dostęp „Każdy”)")
        return txt
    }

    /** Test adresu: GET doGet → „pixelwidget-notatki”. */
    fun test(ctx: Context, u: String): String? = try {
        val c = URL(u.trim()).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 20_000; c.instanceFollowRedirects = true
        val txt = c.inputStream.bufferedReader().use { it.readText() }
        if (txt.contains("pixelwidget-notatki")) null else "Pod tym adresem nie ma skryptu Pixel Widget"
    } catch (t: Throwable) { "Nie mogę połączyć: ${t.message}" }

    /** Wczytaj stan od nowa (po imporcie kopii ustawień, w testach). */
    fun reload() { synchronized(lock) { core = null; coreOf = null } }
}
