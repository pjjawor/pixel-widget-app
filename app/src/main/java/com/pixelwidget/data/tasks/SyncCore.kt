package com.pixelwidget.data.tasks

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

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
