package com.pixelwidget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * Spis sprzętu z Arkusza Google (skrypt `assets/sheets/inwentarz.gs`).
 *  - pobieranie całego spisu przy otwarciu skanera (gdy starszy niż 30 min) albo na „Odśwież”,
 *  - wyszukiwanie lokalne: kod kreskowy, PN, stary kod z prefiksem kategorii (np. KRZ-1235), nazwa,
 *  - zmiany (lokalizacja, uwagi, przekazanie osobie, do kasacji) idą do kolejki i od razu są widoczne w telefonie;
 *    wysyłka, gdy jest internet — każda z unikalnym id, więc powtórka po zerwanym połączeniu nie dubluje wpisu.
 */
object Inventory {
    private const val PREFS = "pixelwidget_inventory"
    private val lock = Any()
    private val exec = Executors.newSingleThreadExecutor()

    /** Transport do testów: (url, body albo null dla GET) → odpowiedź. */
    @Volatile var transport: ((String, String?) -> String)? = null

    /**
     * Pozycja spisu. Dane z arkusza (kody, nazwa, wartość, osoba, lokalizacja) są tylko do odczytu;
     * telefon zmienia: uwagi, akcję (zmiana miejsca / likwidacja), etap, adresata przeniesienia i nr protokołu.
     */
    class Item(
        val row: Int, val barcode: String, val pn: String, val legacy: String, val name: String, val value: String,
        val owner: String, val location: String, val notes: String, val status: String,
        val action: String = "", val stage: String = "", val target: String = "", val protocol: String = "", val changed: String = "",
    ) {
        val title get() = name.ifBlank { pn.ifBlank { barcode.ifBlank { legacy } } }
        fun with(field: String, v: String) = Item(row, barcode, pn, legacy, name, value, owner,
            if (field == "location") v else location, if (field == "notes") v else notes, status,
            if (field == "action") v else action, if (field == "stage") v else stage, if (field == "target") v else target,
            if (field == "protocol") v else protocol, changed)
        val moving get() = action.equals(MOVE, true)
        val disposal get() = action.equals(DISPOSE, true)
        /** Numer etapu w swojej ścieżce (0 = do zrobienia). */
        val stageNo get() = (if (moving) MOVE_STAGES else if (disposal) DISPOSE_STAGES else emptyList()).indexOfFirst { it.equals(stage, true) }.coerceAtLeast(0)
        val done get() = (moving && stageNo == MOVE_STAGES.size - 1) || (disposal && stageNo == DISPOSE_STAGES.size - 1)
        fun toJson(): JSONObject = JSONObject().put("row", row).put("barcode", barcode).put("pn", pn).put("legacy", legacy).put("name", name)
            .put("value", value).put("owner", owner).put("location", location).put("notes", notes).put("status", status)
            .put("action", action).put("stage", stage).put("target", target).put("protocol", protocol).put("changed", changed)
    }

    const val MOVE = "zmiana miejsca"
    const val DISPOSE = "likwidacja"
    val MOVE_STAGES = listOf("do przeniesienia", "przeniesiono")
    val DISPOSE_STAGES = listOf("do likwidacji", "dokumenty wysłane", "zlikwidowano")

    /** Wartość „450,00 zł” → 450.0 (do sum). */
    fun amount(v: String): Double = v.replace(Regex("[\\s ]|zł|PLN", RegexOption.IGNORE_CASE), "").replace(',', '.').toDoubleOrNull() ?: 0.0

    class Op(val opId: String, val row: Int, val pn: String, val barcode: String, val legacy: String, val name: String,
             val field: String, val value: String, val ts: Long, val from: String)

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun url(ctx: Context) = p(ctx).getString("url", "")!!
    fun enabled(ctx: Context) = url(ctx).isNotEmpty()
    fun key(ctx: Context): String = p(ctx).getString("key", null) ?: SyncCore.newId().also { p(ctx).edit().putString("key", it).apply() }
    fun fetchedAt(ctx: Context) = p(ctx).getLong("fetched", 0L)
    fun lastError(ctx: Context): String? = p(ctx).getString("error", null)
    fun people(ctx: Context): List<String> = try { JSONArray(p(ctx).getString("people", "[]")).let { a -> List(a.length()) { a.getString(it) } } } catch (_: Throwable) { emptyList() }
    fun columns(ctx: Context): Map<String, String> = try { JSONObject(p(ctx).getString("cols", "{}")).let { o -> o.keys().asSequence().associateWith { o.getString(it) } } } catch (_: Throwable) { emptyMap() }

    fun setUrl(ctx: Context, u: String) { p(ctx).edit().putString("url", u.trim()).remove("error").apply() }

    fun script(ctx: Context): String = try {
        ctx.assets.open("sheets/inwentarz.gs").bufferedReader().use { it.readText() }.replace("__KLUCZ__", key(ctx))
    } catch (_: Throwable) { "" }

    // ---------- dane ----------

    @Volatile private var cache: List<Item>? = null
    @Volatile private var cacheOf: android.content.SharedPreferences? = null

    private fun raw(ctx: Context): List<Item> {
        val prefs = p(ctx)
        cache?.let { if (cacheOf === prefs) return it }
        val list = try {
            val a = JSONArray(prefs.getString("items", "[]"))
            List(a.length()) { i -> a.getJSONObject(i).let { o ->
                Item(o.optInt("row"), o.optString("barcode"), o.optString("pn"), o.optString("legacy"), o.optString("name"), o.optString("value"),
                    o.optString("owner"), o.optString("location"), o.optString("notes"), o.optString("status"),
                    o.optString("action"), o.optString("stage"), o.optString("target"), o.optString("protocol"), o.optString("changed"))
            } }
        } catch (_: Throwable) { emptyList() }
        cache = list; cacheOf = prefs
        return list
    }

    fun queue(ctx: Context): MutableList<Op> = try {
        val a = JSONArray(p(ctx).getString("queue", "[]"))
        MutableList(a.length()) { i -> a.getJSONObject(i).let { o -> Op(o.getString("opId"), o.optInt("row"), o.optString("pn"), o.optString("barcode"), o.optString("legacy"), o.optString("name"), o.getString("field"), o.optString("value"), o.optLong("ts"), o.optString("from")) } }
    } catch (_: Throwable) { mutableListOf() }

    private fun saveQueue(ctx: Context, q: List<Op>) {
        val a = JSONArray()
        for (o in q) a.put(opJson(o))
        p(ctx).edit().putString("queue", a.toString()).apply()
    }

    private fun opJson(o: Op) = JSONObject().put("opId", o.opId).put("row", o.row).put("pn", o.pn).put("barcode", o.barcode).put("legacy", o.legacy)
        .put("name", o.name).put("field", o.field).put("value", o.value).put("ts", o.ts).put("from", o.from)

    /** Spis z nałożonymi zmianami, które jeszcze nie poszły (telefon pokazuje od razu stan po zmianie). */
    fun items(ctx: Context): List<Item> = synchronized(lock) {
        val q = queue(ctx)
        if (q.isEmpty()) return raw(ctx)
        raw(ctx).map { it0 -> var it = it0; for (o in q) if (same(it, o)) it = it.with(o.field, o.value); it }
    }

    private fun same(it: Item, o: Op) = (o.pn.isNotEmpty() && norm(o.pn) == norm(it.pn)) ||
        (o.pn.isEmpty() && o.barcode.isNotEmpty() && norm(o.barcode) == norm(it.barcode)) ||
        (o.pn.isEmpty() && o.barcode.isEmpty() && o.legacy.isNotEmpty() && norm(o.legacy) == norm(it.legacy))

    fun pending(ctx: Context) = queue(ctx).size

    /** Kody porównujemy bez spacji, myślników, kropek i ukośników, wielkość liter bez znaczenia. */
    fun norm(s: String) = s.uppercase().replace(Regex("[\\s\\-_./]"), "")

    /**
     * Zeskanowany / wpisany kod → pozycje. Kolejność: dokładny kod kreskowy, PN, stary kod (KRZ-1235 = KRZ1235 = krz 1235),
     * potem kod bez zer wiodących i sama liczba ze starego kodu (naklejka bywa bez prefiksu).
     */
    fun lookup(ctx: Context, code: String): List<Item> {
        val c = norm(code)
        if (c.isEmpty()) return emptyList()
        val all = items(ctx)
        fun f(pred: (Item) -> Boolean) = all.filter(pred)
        f { norm(it.barcode) == c }.let { if (it.isNotEmpty()) return it }
        f { norm(it.pn) == c }.let { if (it.isNotEmpty()) return it }
        f { norm(it.legacy) == c }.let { if (it.isNotEmpty()) return it }
        val nz = c.trimStart('0')
        if (nz.isNotEmpty()) f { norm(it.barcode).trimStart('0') == nz || norm(it.pn).trimStart('0') == nz }.let { if (it.isNotEmpty()) return it }
        // sama liczba z kodu z prefiksem kategorii (KRZ-1235 → 1235)
        if (c.all { it.isDigit() }) f { norm(it.legacy).replace(Regex("^[A-Z]+"), "").trimStart('0') == nz }.let { if (it.isNotEmpty()) return it }
        return emptyList()
    }

    /** Szukanie tekstem (nazwa, kody, osoba, lokalizacja). */
    fun search(ctx: Context, q: String, limit: Int = 100): List<Item> {
        val t = q.trim().lowercase()
        if (t.isEmpty()) return emptyList()
        val n = norm(q)
        return items(ctx).filter { it.name.lowercase().contains(t) || it.owner.lowercase().contains(t) || it.location.lowercase().contains(t) || it.target.lowercase().contains(t) ||
            (n.length >= 2 && (norm(it.pn).contains(n) || norm(it.barcode).contains(n) || norm(it.legacy).contains(n))) }.take(limit)
    }

    // ---------- zmiany ----------

    /** Zmiana jednego pola pozycji (notes, action, stage, target, protocol, location). */
    fun change(ctx: Context, it: Item, field: String, value: String) = change(ctx, it, mapOf(field to value))

    /** Kilka pól naraz (np. zmiana miejsca: akcja + etap + do kogo) — jedna wysyłka. */
    fun change(ctx: Context, it: Item, fields: Map<String, String>) {
        synchronized(lock) {
            val q = queue(ctx)
            for ((field, value) in fields) {
                val from = when (field) { "location" -> it.location; "notes" -> it.notes; "action" -> it.action; "stage" -> it.stage; "target" -> it.target; "protocol" -> it.protocol; else -> "" }
                if (from == value) continue
                q += Op(SyncCore.newId(), it.row, it.pn, it.barcode, it.legacy, it.name, field, value, System.currentTimeMillis(), from)
            }
            saveQueue(ctx, q)
        }
        exec.execute { send(ctx.applicationContext) }
    }

    /** Aktualny stan pozycji (z nałożonymi zmianami z kolejki). */
    fun fresh(ctx: Context, it: Item): Item = items(ctx).firstOrNull { x -> x.row == it.row && x.pn == it.pn && x.barcode == it.barcode } ?: it

    // ---------- sieć ----------

    private fun http(ctx: Context, u: String, body: String?): String {
        transport?.let { return it(u, body) }
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 60_000; c.instanceFollowRedirects = true
        if (body != null) {
            c.requestMethod = "POST"; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else (c.errorStream ?: c.inputStream)).bufferedReader().use { it.readText() }
        if (code !in 200..299) throw IllegalStateException("HTTP $code")
        if (!txt.trimStart().startsWith("{")) throw IllegalStateException("to nie jest adres skryptu (wdrożenie z dostępem „Każdy”?)")
        return txt
    }

    /** Pobiera spis (blokuje). Najpierw wysyła zaległe zmiany, żeby nie zniknęły z widoku. Zwraca null albo błąd. */
    fun fetch(ctx: Context): String? {
        if (!enabled(ctx)) return "Brak adresu arkusza"
        send(ctx)
        return try {
            val r = JSONObject(http(ctx, url(ctx) + (if (url(ctx).contains('?')) "&" else "?") + "action=data&key=" + URLEncoder.encode(key(ctx), "UTF-8"), null))
            if (!r.optBoolean("ok")) throw IllegalStateException(r.optString("error", "błąd"))
            synchronized(lock) {
                p(ctx).edit().putString("items", (r.optJSONArray("items") ?: JSONArray()).toString())
                    .putString("people", (r.optJSONArray("people") ?: JSONArray()).toString())
                    .putString("cols", (r.optJSONObject("cols") ?: JSONObject()).toString())
                    .putLong("fetched", System.currentTimeMillis()).remove("error").apply()
                cache = null
            }
            null
        } catch (t: Throwable) {
            val e = "Nie pobrano spisu: ${t.message ?: t.javaClass.simpleName}"
            p(ctx).edit().putString("error", e).apply(); e
        }
    }

    /** Wysyła kolejkę zmian (blokuje). */
    fun send(ctx: Context): String? {
        if (!enabled(ctx)) return null
        val q = synchronized(lock) { queue(ctx) }
        if (q.isEmpty()) return null
        return try {
            val ops = JSONArray(); for (o in q) ops.put(opJson(o))
            val body = JSONObject().put("key", key(ctx)).put("device", android.os.Build.MODEL ?: "telefon").put("ops", ops).toString()
            val r = JSONObject(http(ctx, url(ctx), body))
            if (!r.optBoolean("ok")) throw IllegalStateException(r.optString("error", "błąd"))
            val done = HashSet<String>()
            r.optJSONArray("applied")?.let { a -> for (i in 0 until a.length()) done += a.getString(i) }
            val notFound = ArrayList<String>()
            r.optJSONArray("results")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { o -> if (!o.optBoolean("ok") && o.optString("msg") == "nie znaleziono w spisie") notFound += o.optString("opId") } }
            synchronized(lock) {
                // zmiany zapisane w arkuszu: nanieś na lokalną kopię spisu (bez ponownego pobierania)
                val sent = q.filter { it.opId in done && it.opId !in notFound }
                if (sent.isNotEmpty()) {
                    val updated = raw(ctx).map { it0 -> var it = it0; for (o in sent) if (same(it, o)) it = it.with(o.field, o.value); it }
                    val a = JSONArray()
                    for (it in updated) a.put(it.toJson())
                    p(ctx).edit().putString("items", a.toString()).apply()
                    cache = null
                }
                saveQueue(ctx, queue(ctx).filter { it.opId !in done })
            }
            p(ctx).edit().remove("error").apply()
            if (notFound.isNotEmpty()) "${notFound.size} zmian nie trafiło — pozycji nie ma już w arkuszu" else null
        } catch (t: Throwable) {
            val e = "Zmiany czekają na internet (${t.message ?: t.javaClass.simpleName})"
            p(ctx).edit().putString("error", e).apply(); e
        }
    }

    /** Test adresu (GET bez parametrów → „pixelwidget-inwentarz”). */
    fun test(ctx: Context, u: String): String? = try {
        val txt = http(ctx, u.trim(), null)
        if (txt.contains("pixelwidget-inwentarz")) null else "Pod tym adresem nie ma skryptu inwentarza"
    } catch (t: Throwable) { "Nie mogę połączyć: ${t.message}" }

    fun reload() { cache = null; cacheOf = null }
}
