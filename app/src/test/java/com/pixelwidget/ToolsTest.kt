package com.pixelwidget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/** Narzędzia: siatka, ikony w motywach, skróty z kafelka, ikona aplikacji, tapety i synchronizacja ustawień. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class ToolsTest {

    private fun save(b: Bitmap, name: String) {
        val out = File("build/previews").apply { mkdirs() }
        FileOutputStream(File(out, name)).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shot(root: View, name: String, maxH: Int = 6000) {
        val w = 1080
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        root.layout(0, 0, w, root.measuredHeight)
        val h = minOf(root.measuredHeight, maxH).coerceAtLeast(10)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Ui.BG)
        root.draw(c)
        save(bmp, name)
    }

    private fun settings(app: Context, extra: Pair<String, String>? = null): View {
        val i = Intent(app, SettingsActivity::class.java)
        if (extra != null) i.putExtra(extra.first, extra.second)
        val act = Robolectric.buildActivity(SettingsActivity::class.java, i).setup().get()
        val sv = act.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
        return sv.getChildAt(0)
    }

    private fun texts(v: View, out: MutableList<String> = ArrayList()): MutableList<String> {
        if (v is android.widget.TextView) out += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
        return out
    }

    @Test
    fun toolIconsInEveryTheme() {
        val app = RuntimeEnvironment.getApplication()
        val n = 144
        val themes = Themes.all
        val sheet = Bitmap.createBitmap(Tools.ALL.size * (n + 12) + 12, themes.size * (n + 12) + 12, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawColor(0xFF2A2A2A.toInt())
        for ((r, th) in themes.withIndex()) for ((i, t) in Tools.ALL.withIndex()) {
            val b = Tools.icon(app, t.id, th, n, adaptive = false)
            // glif naprawdę narysowany: w środku ikony są piksele inne niż tło
            val bg = b.getPixel(4, n / 2)
            var differ = 0
            for (y in n / 4 until n * 3 / 4 step 3) for (x in n / 4 until n * 3 / 4 step 3) if (b.getPixel(x, y) != bg) differ++
            assertTrue("pusta ikona ${t.id} w ${th.id}", differ > 8)
            c.drawBitmap(b, 12f + i * (n + 12), 12f + r * (n + 12), null)
        }
        save(sheet, "tools_icons.png")
        // ikona adaptacyjna (skróty): pełne tło do maski launchera
        val a = Tools.icon(app, "transit", Themes.byId("goth_sweet"), 216, adaptive = true)
        assertEquals(255, android.graphics.Color.alpha(a.getPixel(1, 1)))
    }

    @Test
    fun tileActionsOpenTools() {
        val app = RuntimeEnvironment.getApplication()
        assertEquals(TransitActivity::class.java.name, Tiles.intent(app, "tool:transit")?.component?.className)
        assertEquals(WeatherActivity::class.java.name, Tiles.intent(app, "tool:weather")?.component?.className)
        val sync = Tiles.intent(app, "tool:sync")!!
        assertEquals(SettingsActivity::class.java.name, sync.component?.className)
        assertEquals("sync", sync.getStringExtra("open"))
        assertEquals(CallRecActivity::class.java.name, Tiles.intent(app, "tool:callrec")?.component?.className)
        assertTrue(Tiles.ACTION_TYPES.any { it.first == "tool:transit" })
        assertEquals("Narzędzie: Trasa i odjazdy", Tiles.describe(app, "tool:transit"))
        // dodanie ikony-widgetu: kafelek ustawiony na narzędzie
        val rcv = ToolPinReceiver()
        rcv.onReceive(app, Intent().putExtra("tool", "map").putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 4242))
        val tiles = Tiles.load(app, 4242)
        assertEquals("tool:map", tiles.first().action)
        assertEquals("Mapa pojazdów", tiles.first().label)
    }

    @Test
    fun settingsHubAndToolPages() {
        val app = RuntimeEnvironment.getApplication()
        val hub = settings(app)
        val t = texts(hub)
        assertTrue("brak siatki narzędzi", t.contains("Narzędzia") && t.contains("Nagrywanie rozmów") && t.contains("Trasa i odjazdy"))
        shot(hub, "tools_hub.png", 2340)
        // przegląd: grupy ustawień z wartościami, bez duplikatów narzędzi-ustawień w siatce
        assertTrue("brak grup", listOf("Widgety", "Wygląd", "Dane w widgetach", "Telefon", "Kopia i aktualizacja").all { it in t })
        assertEquals("Kopia ustawień tylko raz", 1, t.count { it == "Kopia ustawień" })
        shot(hub, "settings_hub_full.png")
        // wyszukiwarka: pojedyncze opcje ze ścieżką
        fun find(v: View): android.widget.EditText? = if (v is android.widget.EditText) v else if (v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) } else null
        val et = find(hub)!!
        et.setText("tapeta")
        val st = texts(hub)
        assertTrue("brak wyniku: $st", st.contains("Tapeta w stylu motywu") && st.contains("Wygląd › Ikona aplikacji i tapeta"))
        shot(hub, "settings_search.png")
        et.setText("wifi")
        assertTrue("brak „Wi‑Fi po restarcie”", texts(hub).any { it.startsWith("Wi") && it.contains("restarcie") })
        et.setText("")
        val callrec = Robolectric.buildActivity(CallRecActivity::class.java, Intent(app, CallRecActivity::class.java)).setup().get()
        val crRoot = (callrec.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(0)
        val ct = texts(crRoot)
        assertTrue("brak kreatora", ct.any { it.contains("debugowanie bezprzewodowe") || it.contains("Debugowanie bezprzewodowe") })
        assertTrue("brak reguł", ct.contains("WhatsApp") && ct.contains("Messenger"))
        shot(crRoot, "callrec.png")
        val sync = settings(app, "open" to "sync")
        assertTrue(texts(sync).any { it.contains("Eksportuj") })
        shot(sync, "tools_sync.png")
        val style = settings(app, "open" to "style")
        assertTrue(texts(style).any { it.contains("Ikona aplikacji") })
        shot(style, "tools_style.png")
    }

    @Test
    fun screenRecorderScreen() {
        val app = RuntimeEnvironment.getApplication()
        val i = Intent(app, ScreenRecActivity::class.java).putExtra(ScreenRecActivity.EXTRA_SETTINGS, true)
        val act = Robolectric.buildActivity(ScreenRecActivity::class.java, i).setup().get()
        val root = (act.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(0)
        val t = texts(root)
        assertTrue("brak przycisku", t.contains("Nagrywaj"))
        assertTrue("brak wyboru dźwięku", t.contains("Tylko dźwięk telefonu") && t.any { it.startsWith("Wszystko") })
        assertTrue("brak ustawień", t.any { it.contains("Rozdzielczość") })
        shot(root, "screenrec.png")
        assertEquals(ScreenRecActivity::class.java.name, Tools.intent(app, "screenrec").component?.className)
        assertTrue(Tools.byId("screenrec")!!.ready)
    }

    private fun screen(cls: Class<out android.app.Activity>, name: String, vararg must: String): List<String> {
        val app = RuntimeEnvironment.getApplication()
        val act = Robolectric.buildActivity(cls, Intent(app, cls)).setup().get()
        val root = (act.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).getChildAt(0)
        val t = texts(root)
        for (m in must) assertTrue("$name: brak „$m”", t.any { it.contains(m) })
        shot(root, "$name.png")
        return t
    }

    @Test
    fun stage4Tools() {
        val app = RuntimeEnvironment.getApplication()
        for (id in listOf("recorder", "net", "scanner", "callrec", "screenrec")) assertTrue("$id gotowe", Tools.byId(id)!!.ready)
        screen(DictActivity::class.java, "dictaphone", "Nagraj notatkę", "Notatki")
        screen(NetActivity::class.java, "net_tools", "Informacje", "Połączenie", "Publiczne IP")
        Assets.save(app, listOf(
            Asset("a1", "UAM-001234", "UAM-001234", "Monitor Dell P2419H", "s. 107", "ok", "", "", System.currentTimeMillis()),
            Asset("a2", "590123412345", "IT/22/17", "Drukarka HP M404", "s. 012", "repair", "zacina papier; \"pilne\"", "", System.currentTimeMillis()),
        ))
        screen(ScannerActivity::class.java, "scanner", "zeskanuj kod", "Monitor Dell P2419H", "Do naprawy")
        val csv = Assets.csv(Assets.all(app))
        assertTrue(csv.startsWith("\uFEFFData;Kod;Nr inwentarzowy"))
        assertTrue("cudzysłowy w CSV", csv.contains("\"zacina papier; \"\"pilne\"\"\""))
        assertEquals("a2", Assets.byCode(app, "IT/22/17")?.id)
    }

    @Test
    fun appIconVariantsAndWallpapers() {
        val app = RuntimeEnvironment.getApplication()
        val ids = listOf("") + Themes.all.map { it.id }
        val n = 160
        val sheet = Bitmap.createBitmap(ids.size * (n + 16) + 16, n + 32, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawColor(0xFF3A3A3A.toInt())
        for ((i, id) in ids.withIndex()) {
            val b = AppStyle.iconPreview(app, id, n)
            assertNotNull("brak ikony $id", b)
            c.drawBitmap(b!!, 16f + i * (n + 16), 16f, null)
        }
        save(sheet, "app_icons.png")
        // przełączanie ikony: zawsze dokładnie jedna włączona
        AppStyle.setIcon(app, "goth_sweet")
        assertEquals("goth_sweet", AppStyle.currentIcon(app))
        AppStyle.setIcon(app, "")
        assertEquals("", AppStyle.currentIcon(app))
        val w = 360
        val h = 780
        val walls = listOf("goth_sweet", "kawaii_pixel", "dark_goth_kawaii", "sakura", "pixel_retro", "modern", "material_you")
        val ws = Bitmap.createBitmap(walls.size * (w + 16) + 16, h + 32, Bitmap.Config.ARGB_8888)
        val wc = Canvas(ws)
        wc.drawColor(0xFF3A3A3A.toInt())
        for ((i, id) in walls.withIndex()) wc.drawBitmap(AppStyle.wallpaper(Themes.byId(id), w, h), 16f + i * (w + 16), 16f, null)
        save(ws, "wallpapers.png")
    }

    @Test
    fun syncRoundTrip() {
        val app = RuntimeEnvironment.getApplication()
        val cfg = Config.load(app)
        cfg.applyTheme(Themes.byId("sakura"))
        cfg.city = "Poznań"
        cfg.save(app)
        app.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit().putString("render_err_7", "x").putString("size_7", "4x2").apply()
        app.getSharedPreferences("pixelwidget_places", Context.MODE_PRIVATE).edit().putString("routes", "[1,2]").apply()
        app.getSharedPreferences("pixelwidget_ztm", Context.MODE_PRIVATE).edit().putString("groups", "G").putLong("rtAt", 5L).apply()
        app.getSharedPreferences("pixelwidget_guard", Context.MODE_PRIVATE).edit().putString("apps", "com.resilio.sync").putLong("ok_x", 1L).apply()
        val j = SyncStore.export(app)
        val prefs = j.getJSONObject("prefs")
        val conf = prefs.getJSONObject(Config.PREFS)
        assertEquals("sakura", conf.getJSONObject("themeId").getString("v"))
        assertTrue("stan urządzenia nie może jechać", !conf.has("render_err_7") && !conf.has("size_7"))
        assertTrue(prefs.getJSONObject("pixelwidget_ztm").has("groups") && !prefs.getJSONObject("pixelwidget_ztm").has("rtAt"))
        assertTrue("strażnik domyślnie lokalny", !prefs.has("pixelwidget_guard"))
        // „drugi telefon”: czyste ustawienia → import
        for (f in listOf(Config.PREFS, "pixelwidget_places", "pixelwidget_ztm")) app.getSharedPreferences(f, Context.MODE_PRIVATE).edit().clear().commit()
        val other = org.json.JSONObject(j.toString()).put("deviceId", "other1").put("device", "Xiaomi testowy")
        val s = SyncStore.summary(other)!!
        assertEquals("Xiaomi testowy", s.device)
        assertTrue(s.groups.contains("look") && s.groups.contains("data"))
        val n = SyncStore.import(app, other, setOf("look", "data"))
        assertTrue(n > 10)
        assertEquals("sakura", Config.load(app).themeId)
        assertEquals("Poznań", Config.load(app).city)
        assertEquals("[1,2]", app.getSharedPreferences("pixelwidget_places", Context.MODE_PRIVATE).getString("routes", null))
        assertEquals("G", app.getSharedPreferences("pixelwidget_ztm", Context.MODE_PRIVATE).getString("groups", null))
        // tylko wybrane grupy
        app.getSharedPreferences("pixelwidget_places", Context.MODE_PRIVATE).edit().clear().commit()
        SyncStore.import(app, other, setOf("look"))
        assertEquals(null, app.getSharedPreferences("pixelwidget_places", Context.MODE_PRIVATE).getString("routes", null))
        assertTrue(SyncStore.fileName(app).startsWith("pixel-widget-") && SyncStore.fileName(app).endsWith(".json"))
    }
}
