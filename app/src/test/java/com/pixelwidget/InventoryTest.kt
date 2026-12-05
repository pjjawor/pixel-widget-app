package com.pixelwidget

import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Inwentaryzacja: prawdziwy skrypt inwentarz.gs (Rhino) + klient [Inventory]. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class InventoryTest {
    private lateinit var gas: Gas
    private val key = "inv-key"
    private val ctx get() = RuntimeEnvironment.getApplication()
    private var offline = false

    private fun row(vararg v: Any) = JSONArray(v.toList()).toString()

    @Before fun setUp() {
        gas = Gas("src/main/assets/sheets/inwentarz.gs", key)
        val head = row("Lp.", "Nazwa", "PN", "Kod kreskowy", "Stary kod", "Wartość", "Osoba")
        gas.call("__setRowJson", "Sprzęt", 1, head)
        gas.call("__setRowJson", "Sprzęt", 2, row(1, "Krzesło obrotowe", "UAM/123", "5901234123457", "KRZ-1235", "450,00", "Jan Kowalski"))
        gas.call("__setRowJson", "Sprzęt", 3, row(2, "Monitor Dell P2419H", "UAM/124", "5901234123464", "", "899,00", "Anna Nowak"))
        gas.call("__setRowJson", "Sprzęt", 4, row(3, "Laptop Lenovo", "UAM/125", "", "", "3999,00", ""))
        gas.call("__setRowJson", "Pracownicy", 1, row("Imię i nazwisko"))
        gas.call("__setRowJson", "Pracownicy", 2, row("Piotr Jaworski"))
        gas.call("__setRowJson", "Pracownicy", 3, row("Anna Nowak"))
        Inventory.reload()
        Inventory.transport = { url, body ->
            if (offline) throw java.io.IOException("brak sieci")
            if (body == null) gas.call("__getQuery", url.substringAfter('?', ""))!! else gas.post(body)
        }
        ctx.getSharedPreferences("pixelwidget_inventory", 0).edit().putString("key", key).apply()
        Inventory.setUrl(ctx, "https://script.google.com/macros/s/x/exec")
    }

    @After fun tearDown() { gas.close(); Inventory.transport = null; Inventory.reload() }

    @Test fun fetchDetectsColumnsAndPeople() {
        assertEquals(null, Inventory.fetch(ctx))
        assertEquals(3, Inventory.items(ctx).size)
        val cols = Inventory.columns(ctx)
        assertEquals("PN", cols["pn"]); assertEquals("Kod kreskowy", cols["barcode"]); assertEquals("Stary kod", cols["legacy"])
        assertEquals("Nazwa", cols["name"]); assertEquals("Osoba", cols["owner"]); assertEquals("Wartość", cols["value"])
        val people = Inventory.people(ctx)
        assertTrue(people.containsAll(listOf("Piotr Jaworski", "Anna Nowak", "Jan Kowalski")))
        assertEquals(1, people.count { it == "Anna Nowak" })
    }

    @Test fun lookupByEveryKindOfCode() {
        Inventory.fetch(ctx)
        assertEquals("Krzesło obrotowe", Inventory.lookup(ctx, "5901234123457").single().name)
        assertEquals("Monitor Dell P2419H", Inventory.lookup(ctx, "uam 124").single().name)
        assertEquals("Krzesło obrotowe", Inventory.lookup(ctx, "krz1235").single().name)
        assertEquals("Krzesło obrotowe", Inventory.lookup(ctx, "KRZ-1235").single().name)
        assertEquals("Krzesło obrotowe", Inventory.lookup(ctx, "1235").single().name)
        assertTrue(Inventory.lookup(ctx, "999").isEmpty())
        assertEquals(1, Inventory.search(ctx, "dell").size)
        assertEquals(1, Inventory.search(ctx, "nowak").size)
    }

    @Test fun changesReachSheetOnceAndCreateColumns() {
        Inventory.fetch(ctx)
        val chair = Inventory.lookup(ctx, "UAM/123").single()
        offline = true
        Inventory.change(ctx, chair, "owner", "Piotr Jaworski")
        Inventory.change(ctx, chair, "location", "Sala 112")
        Inventory.change(ctx, chair, "status", "do kasacji")
        Thread.sleep(300)
        // bez sieci: zmiany widać od razu w telefonie, czekają w kolejce
        assertEquals(3, Inventory.pending(ctx))
        val local = Inventory.lookup(ctx, "UAM/123").single()
        assertEquals("Piotr Jaworski", local.owner); assertEquals("Sala 112", local.location); assertTrue(local.disposal)
        offline = false
        assertEquals(null, Inventory.send(ctx))
        assertEquals(0, Inventory.pending(ctx))
        val sheet = gas.sheet("Sprzęt")!!
        val head = sheet.getJSONArray(0)
        val hs = (0 until head.length()).map { head.optString(it) }
        assertTrue(hs.contains("Lokalizacja")); assertTrue(hs.contains("Status"))
        val r = sheet.getJSONArray(1)
        assertEquals("Piotr Jaworski", r.optString(6))
        assertEquals("Sala 112", r.optString(hs.indexOf("Lokalizacja")))
        assertEquals("do kasacji", r.optString(hs.indexOf("Status")))
        val log = gas.sheet("Zmiany z telefonu")!!
        assertEquals(4, log.length())
        assertEquals("Jan Kowalski", log.getJSONArray(1).optString(9))   // „było”
        // po ponownym pobraniu stan z arkusza zgadza się z telefonem
        assertEquals(null, Inventory.fetch(ctx))
        val fresh = Inventory.lookup(ctx, "UAM/123").single()
        assertEquals("Sala 112", fresh.location); assertEquals("Piotr Jaworski", fresh.owner)
    }

    @Test fun resendIsIdempotentAndFindsMovedRows() {
        Inventory.fetch(ctx)
        val mon = Inventory.lookup(ctx, "UAM/124").single()
        assertEquals(3, mon.row)
        // ktoś dopisał wiersz nad monitorem — numer wiersza w telefonie jest już nieaktualny
        gas.call("__insertRowAt", "Sprzęt", 2, row(0, "Biurko", "UAM/100", "", "", "700", ""))
        offline = true
        Inventory.change(ctx, mon, "notes", "pęknięta obudowa")
        Thread.sleep(300)
        val q = Inventory.queue(ctx)
        offline = false
        // ta sama paczka dwa razy (zgubiona odpowiedź)
        val body = org.json.JSONObject().put("key", key).put("device", "test").put("ops", JSONArray().put(org.json.JSONObject()
            .put("opId", q[0].opId).put("row", q[0].row).put("pn", q[0].pn).put("barcode", q[0].barcode).put("field", "notes").put("value", "pęknięta obudowa"))).toString()
        gas.post(body)
        assertEquals(null, Inventory.send(ctx))
        val sheet = gas.sheet("Sprzęt")!!
        val hs = (0 until sheet.getJSONArray(0).length()).map { sheet.getJSONArray(0).optString(it) }
        assertEquals("pęknięta obudowa", sheet.getJSONArray(3).optString(hs.indexOf("Uwagi")))   // monitor jest teraz w wierszu 4
        assertEquals("", sheet.getJSONArray(1).optString(hs.indexOf("Uwagi")))
        assertEquals(2, gas.sheet("Zmiany z telefonu")!!.length())
    }

    @Test fun missingItemIsReportedAndDropped() {
        Inventory.fetch(ctx)
        val lap = Inventory.lookup(ctx, "UAM/125").single()
        gas.call("__setRowJson", "Sprzęt", 4, row("", "", "", "", "", "", ""))   // pozycję usunięto z arkusza
        Inventory.change(ctx, lap, "location", "Magazyn")
        Thread.sleep(500)
        val e = Inventory.send(ctx)
        assertEquals(0, Inventory.pending(ctx))
        assertNotNull(gas.sheet("Zmiany z telefonu"))
        assertTrue(e == null || e.contains("nie ma"))
    }
}
