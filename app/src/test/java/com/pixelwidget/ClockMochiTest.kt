package com.pixelwidget

import android.graphics.Bitmap
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.calendar.Ev
import com.pixelwidget.data.calendar.Holidays
import com.pixelwidget.data.device.BatteryMood
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.device.MediaInfo
import com.pixelwidget.data.news.NewsItem
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.news.Rss
import com.pixelwidget.data.news.Wikipedia
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.weather.Day
import com.pixelwidget.data.weather.Slot
import com.pixelwidget.data.weather.Weather
import com.pixelwidget.domain.mochi.MochiBrain
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.domain.mochi.Talk
import com.pixelwidget.widget.PreviewOut
import com.pixelwidget.widget.WidgetViews
import com.pixelwidget.widget.render.BlockRenderer
import com.pixelwidget.widget.render.ClockMochi
import com.pixelwidget.widget.render.Fonts
import com.pixelwidget.widget.render.MochiWalk
import com.pixelwidget.widget.render.RenderDebug
import com.pixelwidget.widget.render.Renderer
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** Zegar z Mochi, dymki, nowe klocki i pilnowanie, żeby opis pogody nie był ucinany. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class ClockMochiTest {

    private fun save(b: Bitmap, name: String) {
        val out = File("build/previews").apply { mkdirs() }
        FileOutputStream(File(out, name)).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun drawViews(app: android.content.Context, rv: android.widget.RemoteViews, w: Int, h: Int): Bitmap {
        val view = rv.apply(app, android.widget.FrameLayout(app))
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bmp))
        return bmp
    }

    private fun weather(now: Long, code: Int = 3, rain: Int = -1) = Weather(
        tempC = 7.0, feelsC = 4.0, code = code, isDay = true, humidity = 80, windKmh = 12.0,
        sunriseMin = 6 * 60 + 58, sunsetMin = 15 * 60 + 33, tMaxC = 9.0, tMinC = 2.0,
        slots = listOf(Slot(15, 8.0, 61, true), Slot(18, 5.0, 2, false), Slot(21, 3.0, 0, false)),
        fetchedAt = now,
        hourly = (12..24).map { Slot(it % 24, 9.0 - (it - 12) * 0.5, 3, it < 16, 20) },
        days = listOf(Day(4, 3, 9.0, 2.0, 20), Day(5, 61, 12.0, 3.0, 70), Day(6, 0, 11.0, 1.0, 0)),
        rainInMin = rain, uvMax = 1.0, aqi = 34, pm25 = 12.0,
    )

    private fun snap(now: Long, code: Int = 3) = Snapshot(
        nowMs = now, battery = 64, charging = false, alarmAt = now + 18 * 3600_000L,
        eventTitle = "Spotkanie zespołu", eventAt = now + 3600_000L, weather = weather(now, code),
        events = listOf(Ev("Spotkanie zespołu", now + 3600_000L, false)), steps = 6420, screenMin = 135, notifCount = 3,
    )

    /** Pod baterią telefonu: słuchawki i zegarek z ikonami (pixel art w motywach pixel). */
    @Test
    fun accessoryBatteries() {
        val app = RuntimeEnvironment.getApplication()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 4, 9, 41, 0) }.timeInMillis
        val d = app.resources.displayMetrics.density
        val bt = listOf(BtBattery.Dev("Galaxy Buds2 Pro", 80, "headphones"), BtBattery.Dev("Redmi Watch 3", 23, "watch"), BtBattery.Dev("MX Master", -1, "mouse"))
        val s0 = snap(now)
        val s = Snapshot(s0.nowMs, 64, true, s0.alarmAt, s0.eventTitle, s0.eventAt, s0.weather, events = s0.events, bt = bt)
        assertEquals("headphones", BtBattery.kindByName("Galaxy Buds2 Pro"))
        assertEquals("watch", BtBattery.kindByName("Redmi Watch 3 Active"))
        assertEquals("watch", BtBattery.kindByName("Xiaomi Smart Band 8"))
        val bad = ArrayList<String>()
        for (tid in listOf("goth_sweet", "kawaii_pixel", "modern", "material_you", "pixel_retro")) {
            for ((kind, wh) in listOf(WidgetKind.CLOCK_MOCHI to (340 to 230), WidgetKind.CLOCK_MOCHI to (340 to 170), WidgetKind.CLOCK to (360 to 180))) {
                val cfg = Config().also { it.applyTheme(Themes.byId(tid)) }
                Config.defaultsFor(cfg, kind)
                val rv = WidgetViews.views(app, 0, kind, cfg, s, wh.first, wh.second)
                save(drawViews(app, rv, (wh.first * d).toInt(), (wh.second * d).toInt()), "accessories_${tid}_${kind.name.lowercase()}_${wh.second}.png")
                println("akcesoria $tid $kind ${wh.first}x${wh.second}: ${RenderDebug.accShown}")
                if (wh.second >= 180 && RenderDebug.accShown < 2) bad.add("$tid $kind ${wh.first}x${wh.second}: ${RenderDebug.accShown}")
            }
        }
        // wyłączone w ustawieniach — brak wiersza
        val off = Config().also { it.applyTheme(Themes.byId("modern")); it.showBtBattery = false }
        Config.defaultsFor(off, WidgetKind.CLOCK)
        WidgetViews.views(app, 0, WidgetKind.CLOCK, off, s, 360, 180)
        assertEquals(0, RenderDebug.accShown)
        assertTrue("Za mało akcesoriów na widgecie: $bad", bad.isEmpty())
    }

    /** „Pochmurno” i inne opisy muszą mieścić się w całości we wszystkich motywach, czcionkach i typowych rozmiarach. */
    @Test
    fun weatherDescriptionNeverCut() {
        val app = RuntimeEnvironment.getApplication()
        val now = System.currentTimeMillis()
        val d = app.resources.displayMetrics.density
        val bad = ArrayList<String>()
        val fonts = listOf("theme") + Fonts.all.map { it.id }
        for (t in Themes.all) for (f in fonts) for ((w, h) in listOf(250 to 110, 280 to 120, 320 to 130, 340 to 180)) for (code in intArrayOf(3, 2, 96, 56)) {
            val cfg = Config().also { it.applyTheme(t); it.fontId = f }
            val s = Snapshot(now, 64, false, 0L, null, 0L, weather(now, code))
            RenderDebug.lastDesc = "?"
            Renderer.renderFull(app, cfg, s, (w * d).toInt(), (h * d).toInt(), d, true)
            val got = RenderDebug.lastDesc
            if (got == null || got.endsWith("…")) bad += "${t.id}/$f/${w}x$h/kod $code → ${got ?: "(brak miejsca)"}"
        }
        File("build/previews").mkdirs()
        File("build/previews/desc_check.txt").writeText(if (bad.isEmpty()) "Wszystkie opisy w całości\n" else bad.joinToString("\n"))
        assert(bad.isEmpty()) { "Ucięte opisy (${bad.size}): " + bad.take(15).joinToString("; ") }
    }

    @Test
    fun renderClockMochi() {
        val app = RuntimeEnvironment.getApplication()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        val now = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 22, 14, 7, 0) }.timeInMillis
        val d = app.resources.displayMetrics.density
        NewsRepository.storeItems(app, "news", listOf(NewsItem("Sejm przyjął ustawę o cyfryzacji szkół; ministerstwo zapowiada laptopy dla czwartoklasistów", "PAP", "https://example.org")))
        val talks = listOf(
            Talk("Za 20 min zacznie padać — weź parasol! ☂", "weather", "Deszcz", 2, pose = "umbrella"),
            Talk("W 1963 roku w Dallas zamordowano prezydenta USA Johna F. Kennedy'ego.", "history", "22 listopada 1963", pose = "read"),
            Talk("Kapibara to największy żyjący gryzoń świata; żyje w Ameryce Południowej i świetnie pływa ♥", "facts", "Ciekawostka", pose = "read"),
            Talk("Wybiła 15:00!", "hour", "15:00", pose = "wave"),
        )
        val themes = listOf("goth_sweet", "dark_goth_kawaii", "modern", "kawaii_pixel", "material_you")
        for ((ti, tid) in themes.withIndex()) {
            val cfg = Config().also { it.applyTheme(Themes.byId(tid)) }
            Config.defaultsFor(cfg, WidgetKind.CLOCK_MOCHI)
            MochiTalk.override = talks[ti % talks.size]
            for ((pos, wh) in listOf("auto" to (340 to 170), "bottom" to (340 to 230), "right" to (340 to 150))) {
                if (pos != "auto" && tid !in setOf("goth_sweet", "modern")) continue
                cfg.mochiPos = pos
                val rv = WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, cfg, snap(now), wh.first, wh.second)
                save(drawViews(app, rv, (wh.first * d).toInt(), (wh.second * d).toInt()), "clockmochi_${tid}_$pos.png")
            }
        }
        // dymek w kolorach motywu, zegar po prawej, mała wersja 4×2 (250×110 dp)
        val cfg = Config().also { it.applyTheme(Themes.byId("goth_sweet")) }
        Config.defaultsFor(cfg, WidgetKind.CLOCK_MOCHI)
        cfg.bubbleStyle = "theme"; cfg.clockRight = true
        MochiTalk.override = talks[2]
        save(drawViews(app, WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, cfg, snap(now), 300, 150), (300 * d).toInt(), (150 * d).toInt()), "clockmochi_theme_right.png")
        val small = Config().also { it.applyTheme(Themes.byId("goth_sweet")) }
        save(drawViews(app, WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, small, snap(now), 250, 110), (250 * d).toInt(), (110 * d).toInt()), "clockmochi_small.png")
        // panel z nowymi klockami
        NewsRepository.storeItems(app, "rates", listOf(NewsItem("€ 4,46 zł ▲", "EUR"), NewsItem("$ 3,82 zł ▼", "USD"), NewsItem("£ 5,03 zł", "GBP"), NewsItem("CHF 4,71 zł", "CHF")))
        NewsRepository.storeItems(app, "news", listOf(
            NewsItem("Sejm przyjął ustawę o cyfryzacji szkół", "PAP"), NewsItem("Nowy rekord frekwencji w kinach w listopadzie", "RMF24"),
            NewsItem("Zima nadciąga: synoptycy zapowiadają pierwszy śnieg w weekend", "TVN24"), NewsItem("Polska reprezentacja wygrywa mecz towarzyski", "Onet"),
        ))
        MochiTalk.override = talks[1]
        val p = Layouts.PRESETS.first { it.id == "mochi_talk" }
        for (tid in listOf("goth_sweet", "modern")) {
            val g = Config().also { it.applyTheme(Themes.byId(tid)) }
            val o = BlockRenderer.render(app, g, snap(now), p.blocks, 0, (340 * d).toInt(), (520 * d).toInt(), d, false, false)
            save(PreviewOut(o.bitmap, o.frames, o.mochiRect, o.intervalMs).compose(0), "preset_mochi_talk_$tid.png")
        }
        // wszystkie motywy w typowym rozmiarze 4×2 (360×180 dp), z długą ciekawostką
        MochiTalk.override = Talk("Kapibara to największy żyjący gryzoń świata; żyje w Ameryce Południowej i świetnie pływa, a w wodzie potrafi spędzić nawet pięć minut ♥", "facts", "Ciekawostka: Kapibara", pose = "read", detail = "pełny tekst", source = "Wikipedia", link = "https://pl.wikipedia.org/wiki/Kapibara")
        for (t in Themes.all) {
            val c = Config().also { it.applyTheme(t) }
            Config.defaultsFor(c, WidgetKind.CLOCK_MOCHI)
            save(drawViews(app, WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, c, snap(now), 360, 180), (360 * d).toInt(), (180 * d).toInt()), "cm_all_${t.id}.png")
        }
        // spacer i fizyka (jedna klatka)
        val gc = Config().also { it.applyTheme(Themes.byId("goth_sweet")) }
        Config.defaultsFor(gc, WidgetKind.CLOCK_MOCHI)
        MochiWalk.walking = true; MochiWalk.x = -0.7f; MochiWalk.target = -1f; MochiWalk.step = 1
        save(drawViews(app, WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, gc, snap(now), 360, 180), (360 * d).toInt(), (180 * d).toInt()), "cm_walk.png")
        MochiWalk.walking = false; MochiWalk.x = 0.2f
        gc.clockScale = 130
        save(drawViews(app, WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, gc, snap(now), 360, 180), (360 * d).toInt(), (180 * d).toInt()), "cm_clock130.png")
        gc.clockScale = 70
        save(drawViews(app, WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, gc, snap(now), 360, 180), (360 * d).toInt(), (180 * d).toInt()), "cm_clock70.png")
        MochiTalk.override = null
    }

    /** Gotowe układy Zegara z Mochi w kwadratowym widgecie 4×4 (jak na Xiaomi) i w 4×2. */
    @Test
    fun renderLayoutPresets() {
        val app = RuntimeEnvironment.getApplication()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 1, 11, 37, 0) }.timeInMillis
        val d = app.resources.displayMetrics.density
        MochiTalk.override = Talk("Co dziś robimy?", "hour", "Mochi", pose = "wave")
        for ((i, p) in ClockMochi.PRESETS.withIndex()) {
            for ((w, h) in listOf(360 to 370, 360 to 180)) {
                val cfg = Config().also { it.applyTheme(Themes.byId("goth_sweet")) }
                Config.defaultsFor(cfg, WidgetKind.CLOCK_MOCHI)
                p.apply(cfg)
                val rv = WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, cfg, snap(now), w, h)
                save(drawViews(app, rv, (w * d).toInt(), (h * d).toInt()), "layout_${i}_${w}x$h.png")
            }
        }
        // godzina w czcionce pixel (rysowana) i systemowy zegar dla porównania
        for (mode in listOf("auto", "native")) {
            val cfg = Config().also { it.applyTheme(Themes.byId("goth_sweet")) }
            Config.defaultsFor(cfg, WidgetKind.CLOCK_MOCHI)
            cfg.clockMode = mode
            val rv = WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, cfg, snap(now), 360, 370)
            save(drawViews(app, rv, (360 * d).toInt(), (370 * d).toInt()), "clockmode_$mode.png")
        }
        MochiTalk.override = null
    }

    /** Silnik wypowiedzi bez internetu: święta, pełne godziny, zmiany pogody. */
    @Test
    fun talkEngine() {
        val app = RuntimeEnvironment.getApplication()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        MochiTalk.override = null
        val cfg = Config()
        val log = StringBuilder()
        // pełna godzina rano
        val morning = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 23, 7, 0, 30) }.timeInMillis
        val t1 = MochiTalk.current(app, cfg, snap(morning))
        log.append("7:00 → ${t1?.text}\n")
        assert(t1 != null && t1.cat == "hour") { "brak powitania o pełnej godzinie: $t1" }
        // zmiana pogody: pochmurno → deszcz
        MochiTalk.observe(app, snap(morning, 3))
        MochiTalk.observe(app, snap(morning + 60_000L, 61))
        val t2 = (0 until 4).map { MochiTalk.current(app, cfg, snap(morning + 3 * 60_000L + it * 2 * 60_000L, 61)) }
        log.append("zmiana → ${t2.joinToString(" | ") { it?.text ?: "-" }}\n")
        assert(t2.any { it?.text?.contains("padać") == true }) { "brak komunikatu o deszczu" }
        // święta (lokalnie)
        val hol = Holidays.upcoming(Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 9, 12, 0) }.timeInMillis, 14)
        log.append("święta: ${hol.joinToString { "${it.first}d ${it.second.name}" }}\n")
        assert(hol.any { it.second.name.contains("Niepodległości") && it.first == 2 })
        val easter = Holidays.forYear(2027).first { it.name == "Wielkanoc" }
        log.append("Wielkanoc 2027: dzień roku ${easter.doy}\n")
        assert(easter.doy == Calendar.getInstance().apply { set(2027, Calendar.MARCH, 28) }.get(Calendar.DAY_OF_YEAR))
        // parsowanie strony dnia z Wikipedii
        val wt = """
== Wydarzenia ==
=== W Polsce ===
* [[1918]] – W [[Lwów|Lwowie]] zakończyły się walki polsko-ukraińskie.<ref>przypis</ref>
=== Na świecie ===
* [[1963]] – W [[Dallas]] został zamordowany prezydent [[Stany Zjednoczone|USA]] [[John F. Kennedy]].
* [[1990]]:
** [[Margaret Thatcher]] ogłosiła rezygnację.
== Urodzili się ==
* [[1890]] – [[Charles de Gaulle]], francuski generał, polityk, prezydent Francji (zm. [[1970]])
== Zmarli ==
* [[1963]] – [[Aldous Huxley]], pisarz
""".trimIndent()
        val items = Wikipedia.parseDayPage(wt, "22 listopada")
        items.forEach { log.append("  ${it.title}: ${it.text}\n") }
        assert(items.size == 4) { "oczekiwano 4 pozycji, jest ${items.size}" }
        assert(items.any { it.text.startsWith("W Dallas został zamordowany prezydent USA John F. Kennedy") })
        assert(items.any { it.text.startsWith("Charles de Gaulle") && it.title.startsWith("Urodzeni") && !it.text.contains("zm.") })
        // RSS
        val rss = Rss.parse("""<rss><channel><title>X</title><item><title><![CDATA[Pierwszy &amp; ważny - Źródło]]></title><link>https://a.pl/1</link></item><item><title>Drugi nagłówek &quot;w cudzysłowie&quot; jest tutaj</title><link>https://a.pl/2</link></item></channel></rss>""")
        log.append("rss: ${rss.joinToString { it.text + " [" + it.title + "]" }}\n")
        assert(rss.size == 2 && rss[1].text.contains("\"w cudzysłowie\""))
        File("build/previews").mkdirs()
        File("build/previews/talk_engine.txt").writeText(log.toString())
    }
    /** Niska bateria: próg 20%, krok 4% — reakcje narastają, a każdy krok to nowe ostrzeżenie. */
    @Test
    fun batteryPanic() {
        val app = RuntimeEnvironment.getApplication()
        BatteryMood.save(app, 20, 4)
        check(BatteryMood.level(21, false) == 0) { "BatteryMood.level(21, false)" }
        check(BatteryMood.level(20, false) == 1) { "BatteryMood.level(20, false)" }
        check(BatteryMood.level(16, false) == 2) { "BatteryMood.level(16, false)" }
        check(BatteryMood.level(3, false) == 5) { "BatteryMood.level(3, false)" }
        check(BatteryMood.level(5, true) == 0) { "BatteryMood.level(5, true)" }
        check(BatteryMood.tier(19, false) == 1) { "BatteryMood.tier(19, false)" }
        check(BatteryMood.tier(11, false) == 2) { "BatteryMood.tier(11, false)" }
        check(BatteryMood.tier(4, false) == 3) { "BatteryMood.tier(4, false)" }
        val now = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 22, 14, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val d = app.resources.displayMetrics.density
        val cfg = Config().also { it.applyTheme(Themes.byId("goth_sweet")) }
        Config.defaultsFor(cfg, WidgetKind.CLOCK_MOCHI)
        MochiTalk.override = null
        for (b in intArrayOf(19, 11, 4)) {
            val s0 = snap(now)
            val sn = Snapshot(now, b, false, s0.alarmAt, s0.eventTitle, s0.eventAt, s0.weather, events = s0.events)
            val (scene, talk) = MochiBrain.decideFull(app, cfg, sn)
            println("bateria $b% → ${scene.anim} / ${scene.bubble} / ${talk?.text}")
            check(scene.anim == when (b) { 19 -> "worry"; 11 -> "panic"; else -> "panic2" }) { "bateria $b: ${scene.anim}" }
            save(drawViews(app, WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, cfg, sn, 340, 170), (340 * d).toInt(), (170 * d).toInt()), "clockmochi_battery_$b.png")
        }
        // tryb spokojny: bez paniki, tylko zmęczona Mochi
        BatteryMood.saveStyle(app, "calm")
        run {
            val s0 = snap(now)
            val sc = MochiBrain.decideFull(app, cfg, Snapshot(now, 3, false, s0.alarmAt, s0.eventTitle, s0.eventAt, s0.weather)).first
            check(sc.anim == "tired") { "spokojnie: ${sc.anim}" }
            save(drawViews(app, WidgetViews.views(app, 0, WidgetKind.CLOCK_MOCHI, cfg, Snapshot(now, 3, false, s0.alarmAt, s0.eventTitle, s0.eventAt, s0.weather), 340, 170), (340 * d).toInt(), (170 * d).toInt()), "clockmochi_battery_calm.png")
        }
        BatteryMood.saveStyle(app, "normal")
        // nowy krok → nowe ostrzeżenie w rozmowie
        val tp = app.getSharedPreferences("mochi_talk", android.content.Context.MODE_PRIVATE)
        val s0 = snap(now)
        MochiTalk.observe(app, Snapshot(now, 21, false, s0.alarmAt, s0.eventTitle, s0.eventAt, s0.weather))
        MochiTalk.observe(app, Snapshot(now + 60_000, 20, false, s0.alarmAt, s0.eventTitle, s0.eventAt, s0.weather))
        check(tp.getString("chg", "")!!.contains("20%"))
        MochiTalk.observe(app, Snapshot(now + 120_000, 16, false, s0.alarmAt, s0.eventTitle, s0.eventAt, s0.weather))
        check(tp.getString("chg", "")!!.contains("16%"))
    }

}

/** Natywna godzina (TextClock po złożeniu widgetu) nie może wchodzić na pogodę — w żadnym motywie i czcionce. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class ClockOverlapTest {
    private fun find(v: android.view.View, id: Int): android.view.View? = v.findViewById(id)

    @Test
    fun nativeClockStaysInItsColumn() {
        val app = RuntimeEnvironment.getApplication()
        val now = System.currentTimeMillis()
        val d = app.resources.displayMetrics.density
        val bad = ArrayList<String>()
        val log = StringBuilder()
        val fonts = listOf("theme") + Fonts.all.map { it.id }
        val samples = listOf("00:00", "08:48", "18:58", "23:59", "20:08", "11:11", "04:44", "22:22")
        val themes = Themes.all.filter { it.id in setOf("goth_sweet", "modern", "material_you", "pixel_retro") }
        for (kind in listOf(WidgetKind.CLOCK, WidgetKind.CLOCK_MOCHI)) for (t in themes) for (f in fonts) for ((w, h) in listOf(300 to 140, 360 to 180)) for (scale in intArrayOf(100, 130)) {
            val cfg = Config().also { it.applyTheme(t); it.fontId = f; it.clockScale = scale }
            Config.defaultsFor(cfg, kind)
            val s = Snapshot(now, 64, false, now + 9 * 3600_000L, null, 0L,
                Weather(7.0, 4.0, 3, true, 80, 12.0, 400, 950, 9.0, 2.0, emptyList(), now))
            RenderDebug.weatherLeft = 0f
            val rv = WidgetViews.views(app, 0, kind, cfg, s, w, h)
            val root = rv.apply(app, android.widget.FrameLayout(app))
            val wpx = (w * d).toInt(); val hpx = (h * d).toInt()
            root.measure(android.view.View.MeasureSpec.makeMeasureSpec(wpx, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(hpx, android.view.View.MeasureSpec.EXACTLY))
            root.layout(0, 0, wpx, hpx)
            val tv = find(root, R.id.clock_time) as? android.widget.TextView ?: continue
            if (tv.visibility != android.view.View.VISIBLE) continue
            val textW = samples.maxOf { tv.paint.measureText(it) }
            val right = tv.left + tv.paddingLeft + textW
            val limit = RenderDebug.weatherLeft
            if (limit > 0 && right > limit + 1f) bad += "${kind.name}/${t.id}/$f/${w}x$h/$scale%: godzina do ${right.toInt()} px, pogoda od ${limit.toInt()} px"
            // data
            val dv = find(root, R.id.clock_date) as? android.widget.TextView
            if (dv != null && dv.visibility == android.view.View.VISIBLE) {
                val dr = dv.left + dv.paddingLeft + dv.paint.measureText(dv.text.toString())
                if (limit > 0 && dr > limit + 1f) bad += "${kind.name}/${t.id}/$f/${w}x$h/$scale%: data „${dv.text}” do ${dr.toInt()} px, pogoda od ${limit.toInt()} px"
            }
        }
        log.append(if (bad.isEmpty()) "Godzina i data nigdzie nie wchodzą na pogodę\n" else bad.joinToString("\n"))
        File("build/previews").mkdirs()
        File("build/previews/clock_overlap.txt").writeText(log.toString())
        assert(bad.isEmpty()) { "Nakładanie (${bad.size}): " + bad.take(10).joinToString("; ") }
    }
}

/** Czytelność paneli: żaden napis nie może wychodzić poza swój klocek (raport + podglądy). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class PanelReadabilityTest {
    @Test
    fun textStaysInsideBlocks() {
        val app = RuntimeEnvironment.getApplication()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        val now = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 24, 13, 27, 0) }.timeInMillis
        val d = app.resources.displayMetrics.density
        val w = Weather(7.0, 4.0, 3, true, 80, 12.0, 418, 933, 9.0, 2.0,
            listOf(Slot(15, 8.0, 61, true), Slot(18, 5.0, 2, false), Slot(21, 3.0, 0, false)), now,
            hourly = (13..24).map { Slot(it % 24, 9.0 - (it - 13) * 0.5, 3, it < 16, 20) },
            days = listOf(Day(2, 3, 9.0, 2.0, 20), Day(3, 61, 12.0, 3.0, 70), Day(4, 0, 11.0, 1.0, 0), Day(5, 71, 1.0, -3.0, 80)),
            rainInMin = 38, uvMax = 1.0, aqi = 34, pm25 = 12.0)
        val snap = Snapshot(
            nowMs = now, battery = 64, charging = false, alarmAt = now + 17 * 3600_000L,
            eventTitle = "Spotkanie zespołu projektowego", eventAt = now + 3600_000L, weather = w,
            events = listOf(Ev("Spotkanie zespołu projektowego", now + 3600_000L, false), Ev("Call z klientem z Wrocławia", now + 3 * 3600_000L, false),
                Ev("Urodziny Oli", now + 20 * 3600_000L, true)),
            steps = 6420, screenMin = 135, notifCount = 3,
            media = MediaInfo("Ghost of the Wind", "Mgła", true, "com.spotify.music", null),
        )
        NewsRepository.storeItems(app, "news", listOf(NewsItem("Sejm przyjął ustawę o cyfryzacji szkół; ministerstwo zapowiada laptopy", "PAP"), NewsItem("Zima nadciąga: synoptycy zapowiadają pierwszy śnieg", "TVN24")))
        NewsRepository.storeItems(app, "rates", listOf(NewsItem("€ 4,46 zł ▲", "EUR"), NewsItem("$ 4,06 zł ▼", "USD")))
        MochiTalk.override = Talk("Kapibara to największy żyjący gryzoń świata; świetnie pływa ♥", "facts", "Ciekawostka")
        val fonts = listOf("theme") + Fonts.all.map { it.id }
        val themes = listOf("goth_sweet", "pixel_retro", "modern", "material_you", "sakura")
        val byKey = LinkedHashMap<String, Int>()
        val samples = LinkedHashMap<String, String>()
        var total = 0
        for (tid in themes) for (f in fonts) for (p in Layouts.PRESETS) for ((wd, hd) in listOf(360 to 560, 300 to 300)) {
            if (hd == 300 && f != "theme") continue
            val cfg = Config().also { it.applyTheme(Themes.byId(tid)); it.fontId = f }
            val o = BlockRenderer.render(app, cfg, snap, p.blocks, 0, (wd * d).toInt(), (hd * d).toInt(), d, true, true)
            for (line in o.overflow) {
                total++
                val block = line.substringBefore(":")
                val key = "$block | $f"
                byKey[key] = (byKey[key] ?: 0) + 1
                samples.putIfAbsent(key, "$tid/${p.id}/${wd}x$hd → $line")
            }
            if (f == "theme" && wd == 360) {
                val out = File("build/previews").apply { mkdirs() }
                FileOutputStream(File(out, "read_${tid}_${p.id}.png")).use { o.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
        MochiTalk.override = null
        val rep = StringBuilder("Przycięte napisy: $total\n\n")
        for ((k, n) in byKey.entries.sortedByDescending { it.value }) rep.append("$n × $k\n    np. ${samples[k]}\n")
        File("build/previews").mkdirs()
        File("build/previews/readability.txt").writeText(rep.toString())
    }

}
