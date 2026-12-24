package com.pixelwidget

import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.tasks.SheetSync
import com.pixelwidget.data.tasks.SyncCore
import com.pixelwidget.data.tasks.Todo
import java.io.File
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Prawdziwy skrypt Apps Script (assets/sheets, pliki .gs) w Rhino, z arkuszem w pamięci. */
class Gas(scriptPath: String, key: String) {
    private val scope: org.mozilla.javascript.Scriptable
    private fun <T> js(f: (org.mozilla.javascript.Context) -> T): T {
        // każde wywołanie we własnym kontekście bieżącego wątku (synchronizacja w tle działa na innym wątku)
        val cx = org.mozilla.javascript.Context.enter()
        try { cx.optimizationLevel = -1; cx.languageVersion = org.mozilla.javascript.Context.VERSION_ES6; return f(cx) }
        finally { org.mozilla.javascript.Context.exit() }
    }
    init {
        scope = js { cx -> cx.initStandardObjects() }
        val mock = javaClass.classLoader!!.getResource("gas_mock.js")!!.readText()
        js { cx -> cx.evaluateString(scope, mock, "gas_mock.js", 1, null) }
        val f = listOf(File(scriptPath), File("app/$scriptPath")).first { it.exists() }
        js { cx -> cx.evaluateString(scope, f.readText().replace("__KLUCZ__", key), f.name, 1, null) }
    }
    @Synchronized fun call(name: String, vararg args: Any?): String? = js { cx ->
        val fn = scope.get(name, scope) as org.mozilla.javascript.Function
        val r = fn.call(cx, scope, scope, args)
        if (r == null || r is org.mozilla.javascript.Undefined) null else org.mozilla.javascript.Context.toString(r)
    }
    fun post(body: String): String = call("__post", body)!!
    fun sheet(name: String): JSONArray? = call("__sheet", name)?.let { JSONArray(it) }
    fun close() {}
}

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class SheetSyncTest {
    private lateinit var gas: Gas
    private val key = "k123"

    @Before fun setUp() { gas = Gas("src/main/assets/sheets/notatki.gs", key) }
    @After fun tearDown() { gas.close(); SheetSync.transport = null; SheetSync.reload() }

    private fun sync(c: SyncCore) { c.handle(JSONObject(gas.post(c.request(key).toString()))) }
    private fun titles(c: SyncCore, kind: String = "todo") = c.list(kind).map { it.get("title") }
    private fun sheetTitles(tab: String = "Zadania"): List<String> {
        val a = gas.sheet(tab) ?: return emptyList()
        return (1 until a.length()).map { a.getJSONArray(it).optString(1) }
    }
    private fun state(c: SyncCore, kind: String = "todo") = c.list(kind).map { listOf(it.id, it.get("title"), it.get("done"), it.get("body")) }

    @Test fun addAndReceive() {
        val a = SyncCore("A"); val b = SyncCore("B")
        a.set("todo", "t1", "title", "Kupić mleko", 1000); a.set("todo", "t1", "done", "0", 1000); a.set("todo", "t1", "order", "0", 1000)
        sync(a); sync(b)
        assertEquals(listOf("Kupić mleko"), titles(b))
        assertEquals(listOf("Kupić mleko"), sheetTitles())
        assertTrue(a.queue.isEmpty())
    }

    @Test fun quickSuccessiveEditsDoNotOverwriteOtherFields() {
        val a = SyncCore("A"); val b = SyncCore("B")
        a.set("note", "n1", "title", "Plan", 1000); a.set("note", "n1", "body", "", 1000); sync(a); sync(b)
        // A szybko zmienia tytuł 3× i offline; B w tym czasie zmienia treść
        a.set("note", "n1", "title", "Plan 1", 2000); a.set("note", "n1", "title", "Plan 12", 2001); a.set("note", "n1", "title", "Plan 123", 2002)
        b.set("note", "n1", "body", "Treść z B", 2001)
        sync(b); sync(a); sync(b)
        assertEquals(state(a, "note"), state(b, "note"))
        assertEquals("Plan 123", a.rec("note", "n1")!!.get("title"))
        assertEquals("Treść z B", a.rec("note", "n1")!!.get("body"))
    }

    @Test fun laterEditOfSameFieldWins() {
        val a = SyncCore("A"); val b = SyncCore("B")
        a.set("todo", "t", "title", "x", 1000); sync(a); sync(b)
        a.set("todo", "t", "title", "z A", 3000)
        b.set("todo", "t", "title", "z B", 5000)
        sync(b); sync(a); sync(b)
        assertEquals("z B", a.rec("todo", "t")!!.get("title"))
        assertEquals("z B", b.rec("todo", "t")!!.get("title"))
        assertEquals(listOf("z B"), sheetTitles())
    }

    @Test fun addThenDeleteOfflineLeavesNothing() {
        val a = SyncCore("A"); val b = SyncCore("B")
        a.set("todo", "t", "title", "chwilowe", 1000); a.delete("todo", "t", 1001)
        assertEquals(1, a.queue.size)   // tylko nagrobek
        sync(a); sync(b)
        assertTrue(titles(b).isEmpty()); assertTrue(sheetTitles().isEmpty())
    }

    @Test fun deleteIsFinalEvenIfOtherDeviceEditsLater() {
        val a = SyncCore("A"); val b = SyncCore("B")
        a.set("todo", "t", "title", "x", 1000); sync(a); sync(b)
        a.delete("todo", "t", 2000)
        b.set("todo", "t", "title", "edytowane później", 9000)
        sync(a); sync(b); sync(a)
        assertTrue(titles(a).isEmpty()); assertTrue(titles(b).isEmpty()); assertTrue(sheetTitles().isEmpty())
        assertTrue(b.queue.isEmpty())
    }

    @Test fun lostResponseResendIsIdempotent() {
        val a = SyncCore("A")
        a.set("todo", "t", "title", "raz", 1000)
        gas.post(a.request(key).toString())   // serwer zapisał, odpowiedź zginęła
        sync(a)                                 // ponowna wysyłka tych samych operacji
        val log = gas.sheet("Zmiany")!!
        assertEquals(2, log.length())          // nagłówek + jedna operacja
        assertTrue(a.queue.isEmpty())
    }

    @Test fun reorderIsSingleOp() {
        val a = SyncCore("A")
        for ((i, id) in listOf("x", "y", "z").withIndex()) { a.set("todo", id, "title", id, 1000); a.set("todo", id, "order", "$i", 1000) }
        a.queue.clear()
        a.reorder("todo", listOf("z", "x", "y"), 2000, true)
        assertEquals(1, a.queue.size)
        assertEquals(listOf("z", "x", "y"), titles(a))
        a.reorder("todo", listOf("z", "y", "x"), 3000, true)
        assertEquals(listOf("z", "y", "x"), titles(a))
    }

    @Test fun sheetEditsReachPhones() {
        val a = SyncCore("A")
        a.set("todo", "t", "title", "z arkusza", 1000); a.set("todo", "t", "done", "0", 1000); sync(a)
        gas.call("__edit", "Zadania", 2, 3, true)
        // nowy wiersz dopisany ręcznie, bez id
        gas.call("__setRowJson", "Zadania", 3, JSONArray(listOf("", "dopisane w arkuszu", false, 5, "", "")).toString())
        gas.call("__edit", "Zadania", 3, 2, "dopisane w arkuszu")
        sync(a)
        assertEquals("1", a.rec("todo", "t")!!.get("done"))
        assertTrue(titles(a).contains("dopisane w arkuszu"))
        val rows = gas.sheet("Zadania")!!
        for (i in 1 until rows.length()) assertTrue(rows.getJSONArray(i).optString(0).isNotEmpty())
    }

    @Test fun wrongKeyIsRejected() {
        val r = JSONObject(gas.post(JSONObject().put("key", "zły").put("ops", JSONArray()).toString()))
        assertFalse(r.optBoolean("ok"))
    }

    @Test fun persistenceRoundTrip() {
        val a = SyncCore("A")
        a.set("todo", "t", "title", "x", 1000); a.delete("todo", "u", 1001); a.since = 7
        val b = SyncCore("A"); b.load(JSONObject(a.toJson().toString()))
        assertEquals(a.toJson().toString(), b.toJson().toString())
    }

    /** Losowe zmiany na 3 urządzeniach, losowa kolejność synchronizacji i zgubione odpowiedzi → na końcu wszędzie to samo. */
    @Test fun randomizedConvergence() {
        repeat(6) { round ->
            val g = Gas("src/main/assets/sheets/notatki.gs", key)
            val rnd = Random(round * 31 + 7)
            val devs = listOf(SyncCore("A"), SyncCore("B"), SyncCore("C"))
            val ids = (1..8).map { "r$it" }
            var t = 1000L
            fun syncG(c: SyncCore, lose: Boolean) { val r = g.post(c.request(key).toString()); if (!lose) c.handle(JSONObject(r)) }
            repeat(250) {
                val c = devs[rnd.nextInt(3)]
                t += rnd.nextLong(0, 40)
                val id = ids[rnd.nextInt(ids.size)]
                when (rnd.nextInt(10)) {
                    0 -> c.delete("todo", id, t)
                    1, 2 -> syncG(c, lose = rnd.nextInt(5) == 0)
                    3 -> c.reorder("todo", c.list("todo").map { it.id }.shuffled(rnd), t, true)
                    4 -> c.set("todo", id, "done", if (rnd.nextBoolean()) "1" else "0", t)
                    else -> c.set("todo", id, "title", "v$it", t)
                }
            }
            repeat(3) { for (c in devs) syncG(c, false) }
            val ref = state(devs[0])
            for (c in devs) { assertEquals("runda $round", ref, state(c)); assertTrue(c.queue.isEmpty()) }
            val sheet = g.sheet("Zadania")
            val sheetIds = if (sheet == null) emptyList() else (1 until sheet.length()).map { sheet.getJSONArray(it).optString(0) }
            assertEquals(ref.map { it[0] }.toSet(), sheetIds.toSet())
            g.close()
        }
    }

    /** Aplikacja: lista zadań z ekranu → kolejka → arkusz (także duże paczki, w kilku rundach). */
    @Test fun appStoreSyncsThroughTransport() {
        val ctx = RuntimeEnvironment.getApplication()
        SheetSync.reload()
        SheetSync.transport = { _, body -> gas.post(body) }
        ctx.getSharedPreferences("pixelwidget_sheetsync", 0).edit().putString("key", key).apply()
        val items = (1..450).map { Todo.Item("zadanie $it", it % 3 == 0) }
        Todo.save(ctx, items)
        SheetSync.setUrl(ctx, "https://example.invalid/exec")
        assertEquals(null, SheetSync.syncNow(ctx))
        assertEquals(0, SheetSync.pendingCount(ctx))
        assertEquals(450, sheetTitles().size)
        // szybkie zmiany: odhacz, przestaw, usuń — jedna synchronizacja
        val l = Todo.load(ctx)
        assertEquals("zadanie 1", l[0].text)
        l[0].done = true; val moved = l.removeAt(10); l.add(0, moved); l.removeAt(5)
        Todo.save(ctx, l)
        assertEquals(null, SheetSync.syncNow(ctx))
        val after = sheetTitles()
        assertEquals(449, after.size)
        assertEquals("zadanie 11", after[0])
        assertEquals(Todo.load(ctx).map { it.text }, after)
        // notatki: nowa na górze, edycja, usunięcie
        val id = SheetSync.saveNote(ctx, null, "Notatka", "treść")
        SheetSync.saveNote(ctx, id, "Notatka 2", "treść 2")
        SheetSync.saveNote(ctx, null, "Druga", "")
        assertEquals(null, SheetSync.syncNow(ctx))
        assertEquals(listOf("Druga", "Notatka 2"), sheetTitles("Notatki"))
        SheetSync.deleteNote(ctx, id)
        assertEquals(null, SheetSync.syncNow(ctx))
        assertEquals(listOf("Druga"), sheetTitles("Notatki"))
    }
}
