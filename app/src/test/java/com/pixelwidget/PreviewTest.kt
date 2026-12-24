package com.pixelwidget

import android.graphics.Bitmap
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.calendar.Calendars
import com.pixelwidget.data.calendar.Ev
import com.pixelwidget.data.device.MediaInfo
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.data.tasks.Todo
import com.pixelwidget.data.weather.Day
import com.pixelwidget.data.weather.Slot
import com.pixelwidget.data.weather.Weather
import com.pixelwidget.data.weather.WeatherDetailRepo
import com.pixelwidget.domain.mochi.Bands
import com.pixelwidget.domain.mochi.MochiBrain
import com.pixelwidget.domain.mochi.MochiState
import com.pixelwidget.nav.Extra
import com.pixelwidget.ui.weather.WeatherActivity
import com.pixelwidget.ui.weather.views.HourCell
import com.pixelwidget.ui.weather.views.RangeRowView
import com.pixelwidget.widget.PreviewOut
import com.pixelwidget.widget.WidgetViews
import com.pixelwidget.widget.render.BlockRenderer
import com.pixelwidget.widget.render.MochiFrames
import com.pixelwidget.widget.render.MochiPhysics
import com.pixelwidget.widget.render.Renderer
import com.pixelwidget.widget.render.WeatherArt
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** Renderuje podglądy wszystkich motywów w kilku rozmiarach do katalogu app/build/previews. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34])
class PreviewTest {

    private fun sampleWeather(now: Long) = Weather(
        tempC = 7.0, feelsC = 4.0, code = 3, isDay = true, humidity = 80, windKmh = 12.0,
        sunriseMin = 6 * 60 + 58, sunsetMin = 15 * 60 + 33, tMaxC = 9.0, tMinC = 2.0,
        slots = listOf(Slot(15, 8.0, 61, true), Slot(18, 5.0, 2, false), Slot(21, 3.0, 0, false)),
        fetchedAt = now,
    )

    @Test
    fun renderAllThemes() {
        val app = RuntimeEnvironment.getApplication()
        val out = File("build/previews").apply { mkdirs() }
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Europe/Warsaw")).apply {
            set(2026, Calendar.NOVEMBER, 18, 12, 27, 0)
        }
        val now = cal.timeInMillis
        val snap = Snapshot(
            nowMs = now, battery = 64, charging = false,
            alarmAt = now + 8 * 3600_000L, eventTitle = "Spotkanie zespołu", eventAt = now + 3600_000L,
            weather = sampleWeather(now),
        )
        val density = 2.75f
        val sizes = listOf("4x2" to (320 to 120), "3x2" to (230 to 120), "4x1" to (320 to 62), "5x3" to (380 to 180))
        for (t in Themes.all) {
            val cfg = Config().also { it.applyTheme(t) }
            for ((name, wh) in sizes) {
                val bmp = Renderer.render(app, cfg, snap, (wh.first * density).toInt(), (wh.second * density).toInt(), density)
                FileOutputStream(File(out, "${t.id}_$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    /** Sprawdza, że układ widgetu da się wczytać jako RemoteViews (launcher dopuszcza tylko wybrane klasy widoków). */
    @Test
    fun remoteViewsInflate() {
        val app = RuntimeEnvironment.getApplication()
        val cfg = Config().also { it.applyTheme(Themes.all[0]) }
        val snap = Snapshot(System.currentTimeMillis(), 64, false, 0L, null, 0L, null)
        val r = Renderer.renderFull(app, cfg, snap, 880, 330, 2.75f, true)
        val rv = WidgetViews.buildViews(app, cfg, r)
        val parent = android.widget.FrameLayout(app)
        val v = rv.apply(app, parent)
        org.junit.Assert.assertNotNull(v.findViewById<android.view.View>(R.id.zone_l_a))
        org.junit.Assert.assertNotNull(v.findViewById<android.view.View>(R.id.clock_time))
    }

    /** Renderuje widget tak, jak złoży go launcher: bitmapa + natywne TextClock. Pliki: native_<motyw>_<rozmiar>.png */
    @Test
    fun renderNativeClockWidgets() {
        val app = RuntimeEnvironment.getApplication()
        val out = File("build/previews").apply { mkdirs() }
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Europe/Warsaw")).apply { set(2026, Calendar.NOVEMBER, 18, 12, 27, 0) }
        val now = cal.timeInMillis
        val snap = Snapshot(
            nowMs = now, battery = 64, charging = false,
            alarmAt = now + 8 * 3600_000L, eventTitle = "Spotkanie zespołu", eventAt = now + 3600_000L,
            weather = sampleWeather(now),
        )
        val density = 2.75f
        val sizes = listOf("4x2" to (320 to 120), "4x1" to (320 to 62))
        for (t in Themes.all) {
            val cfg = Config().also { it.applyTheme(t) }
            for ((name, wh) in sizes) {
                val w = (wh.first * density).toInt()
                val h = (wh.second * density).toInt()
                val r = Renderer.renderFull(app, cfg, snap, w, h, density, true)
                val rv = WidgetViews.buildViews(app, cfg, r)
                val view = rv.apply(app, android.widget.FrameLayout(app))
                view.measure(
                    android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY),
                )
                view.layout(0, 0, w, h)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                view.draw(android.graphics.Canvas(bmp))
                FileOutputStream(File(out, "native_${t.id}_$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }

    private fun richSnap(now: Long, media: MediaInfo? = MediaInfo("Ghost of the Wind", "Mgła", true, "com.spotify.music", null), code: Int = 3, hour: Int = -1): Snapshot {
        val w = Weather(
            tempC = 7.0, feelsC = 4.0, code = code, isDay = hour !in 0..6, humidity = 80, windKmh = 12.0,
            sunriseMin = 6 * 60 + 58, sunsetMin = 15 * 60 + 33, tMaxC = 9.0, tMinC = 2.0,
            slots = listOf(Slot(15, 8.0, 61, true), Slot(18, 5.0, 2, false), Slot(21, 3.0, 0, false)),
            fetchedAt = now,
            hourly = (12..24).map { Slot(it % 24, 9.0 - (it - 12) * 0.5, listOf(3, 61, 61, 2, 0, 0, 1, 3, 45, 3, 71, 3, 0)[it - 12], it < 16, listOf(10, 60, 80, 40, 10, 0, 0, 5, 10, 20, 30, 10, 0)[it - 12]) },
            days = listOf(Day(4, 3, 9.0, 2.0, 20), Day(5, 61, 8.0, 3.0, 70), Day(6, 0, 11.0, 1.0, 0), Day(7, 71, 2.0, -3.0, 60), Day(1, 2, 5.0, 0.0, 10)),
            rainInMin = 35, uvMax = 1.0, aqi = 34, pm25 = 12.0,
            rain15 = listOf(0.0, 0.0, 0.3, 0.8, 1.2, 0.6, 0.2, 0.0, 0.0),
        )
        return Snapshot(
            nowMs = now, battery = 64, charging = false,
            alarmAt = now + 18 * 3600_000L, eventTitle = "Spotkanie zespołu", eventAt = now + 3600_000L,
            weather = w,
            events = listOf(
                Ev("Spotkanie zespołu", now + 3600_000L, false),
                Ev("Trening siłowy", now + 6 * 3600_000L, false),
                Ev("Urodziny Oli", now + 26 * 3600_000L, true),
                Ev("Dentysta", now + 50 * 3600_000L, false),
            ),
            media = media, steps = 6420, screenMin = 135, notifCount = 3, torchOn = false,
            calendarAllowed = true, mediaAllowed = true,
        )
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

    private fun save(b: Bitmap, name: String) {
        val out = File("build/previews").apply { mkdirs() }
        FileOutputStream(File(out, name)).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Wszystkie widgety z klocków + Mochi + pogoda we wszystkich motywach, złożone jak u launchera. */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "xxhdpi")
    fun renderOtherWidgets() {
        val app = RuntimeEnvironment.getApplication()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        val now = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 18, 12, 27, 0) }.timeInMillis
        Todo.save(app, listOf(Todo.Item("Kupić mleko", false), Todo.Item("Oddać książkę", true), Todo.Item("Zadzwonić do mamy", false), Todo.Item("Trening nóg", false), Todo.Item("Rachunki", false)))
        TaskRepo.saveLocalNote(app, -1, "Pomysł na prezent", "Płyta winylowa Mgły + kubek z nietoperzem")
        TaskRepo.saveLocalNote(app, -1, "Lista zakupów", "jajka, chleb, ser, kawa")
        val day = 24 * 3600_000L
        val monday = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 16, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        Calendars.override = listOf(
            Ev("Stand-up", monday + 9 * 3600_000L, false, monday + 10 * 3600_000L, 0xFF5B8CFF.toInt(), 1),
            Ev("Trening", monday + day + 18 * 3600_000L, false, monday + day + 19 * 3600_000L, 0xFF2FBF71.toInt(), 2),
            Ev("Spotkanie zespołu", now + 3600_000L, false, now + 2 * 3600_000L, 0xFF5B8CFF.toInt(), 3, "Sala B"),
            Ev("Call z klientem", now + 4 * 3600_000L, false, now + 5 * 3600_000L, 0xFFA77BFF.toInt(), 4),
            Ev("Urodziny Oli", monday + 3 * day, true, monday + 4 * day, 0xFFFF9F43.toInt(), 5),
            Ev("Dentysta", monday + 4 * day + 14 * 3600_000L, false, monday + 4 * day + 15 * 3600_000L, 0xFF5B8CFF.toInt(), 6),
            Ev("Wyjazd w góry", monday + 5 * day, true, monday + 7 * day, 0xFFFF9F43.toInt(), 7),
        )
        val snap0 = richSnap(now)
        val snap = Snapshot(snap0.nowMs, snap0.battery, snap0.charging, snap0.alarmAt, snap0.eventTitle, snap0.eventAt, snap0.weather,
            Calendars.query(app, now - 12 * 3600_000L, now + 14 * day, 40), snap0.media, snap0.steps, snap0.screenMin, snap0.notifCount,
            false, true, true, false)
        val d = app.resources.displayMetrics.density
        val kinds = listOf(
            WidgetKind.PANEL to (340 to 520), WidgetKind.MOCHI to (150 to 150), WidgetKind.WEATHER to (320 to 170),
            WidgetKind.DAY to (330 to 330), WidgetKind.WEEK to (340 to 250), WidgetKind.TASKS to (330 to 250),
            WidgetKind.BATTERY to (160 to 110), WidgetKind.MUSIC to (330 to 80), WidgetKind.TILES to (330 to 90),
            WidgetKind.TILE to (80 to 80),
        )
        for (t in Themes.all) {
            val cfg = Config().also { it.applyTheme(t) }
            Config.defaultsFor(cfg, WidgetKind.PANEL)
            for ((kind, wh) in kinds) {
                if (kind != WidgetKind.PANEL && kind != WidgetKind.WEEK && t.id !in setOf("goth_sweet", "modern", "dark_goth_kawaii", "material_you")) continue
                val rv = WidgetViews.views(app, 0, kind, cfg, snap, wh.first, wh.second)
                val bmp = drawViews(app, rv, (wh.first * d).toInt(), (wh.second * d).toInt())
                save(bmp, "${kind.name.lowercase()}_${t.id}.png")
            }
        }
        // zegar po prawej
        val cfg = Config().also { it.applyTheme(Themes.all[0]) }
        cfg.clockRight = true
        save(drawViews(app, WidgetViews.views(app, 0, WidgetKind.CLOCK, cfg, snap, 320, 120), (320 * d).toInt(), (120 * d).toInt()), "clock_right.png")
        // każdy gotowy układ w motywie goth sweet
        val g = Config().also { it.applyTheme(Themes.all[0]) }
        for (p in Layouts.PRESETS) {
            val o = BlockRenderer.render(app, g, snap, p.blocks, 0, (340 * d).toInt(), (480 * d).toInt(), d, false, false)
            save(PreviewOut(o.bitmap, o.frames, o.mochiRect, o.intervalMs).compose(0), "preset_${p.id}.png")
        }
        Calendars.override = null
    }

    /** Klatki animacji Mochi w różnych sytuacjach, sklejone w pasek: mochi_anim_<sytuacja>.png */
    @Test
    fun renderMochiScenes() {
        val app = RuntimeEnvironment.getApplication()
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        fun at(h: Int, dow: Int = Calendar.WEDNESDAY) = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 18, h, 27, 0); set(Calendar.DAY_OF_WEEK, dow)
        }.timeInMillis
        val cases = listOf(
            "metal" to richSnap(at(15)),
            "music" to richSnap(at(15), MediaInfo("Blinding Lights", "The Weeknd", true, "x", null)),
            "rain" to richSnap(at(15), null, 63),
            "snow" to richSnap(at(15), null, 73),
            "night" to richSnap(at(3), null, 0, 3),
            "idle" to richSnap(at(16), null, 2),
        )
        for (t in listOf(Themes.byId("goth_sweet"), Themes.byId("dark_goth_kawaii"), Themes.byId("modern"))) {
            val cfg = Config().also { it.applyTheme(t) }
            for ((name, snap) in cases) {
                val scene = MochiBrain.decide(cfg, snap, MochiState.load(app))
                val frames = MochiFrames.render(app, cfg, snap, scene, 412, 412, 2.75f, true)
                val strip = Bitmap.createBitmap(412 * frames.size, 412, Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(strip)
                c.drawColor(0xFF2A2140.toInt())
                frames.forEachIndexed { i, f -> c.drawBitmap(f, (i * 412).toFloat(), 0f, null) }
                save(strip, "mochi_anim_${t.id}_$name.png")
            }
        }
        // fizyka: przechylenie w prawo i zawroty głowy, potem do góry nogami
        app.getSharedPreferences(Config.PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean("mochiMotion", true).commit()
        run {
            val cfg = Config().also { it.applyTheme(Themes.byId("goth_sweet")) }
            val snap = richSnap(at(15), null)
            val sc = MochiBrain.decide(cfg, snap, MochiState.load(app))
            MochiPhysics.x = 0.9f
            MochiPhysics.dizzyUntil = System.currentTimeMillis() + 60_000
            val a = MochiFrames.render(app, cfg, snap, sc, 412, 412, 2.75f, true)[0]
            MochiPhysics.dizzyUntil = 0
            MochiPhysics.x = -0.6f
            MochiPhysics.upside = true
            val b = MochiFrames.render(app, cfg, snap, sc, 412, 412, 2.75f, true)[0]
            MochiPhysics.upside = false
            MochiPhysics.x = 0f
            val strip = Bitmap.createBitmap(824, 412, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(strip)
            c.drawColor(0xFF2A2140.toInt())
            c.drawBitmap(a, 0f, 0f, null); c.drawBitmap(b, 412f, 0f, null)
            save(strip, "mochi_physics.png")
        }
        app.getSharedPreferences(Config.PREFS, android.content.Context.MODE_PRIVATE).edit().putBoolean("mochiMotion", false).commit()
        // garderoba: czarne futerko, wiking, okulary
        MochiState.wardrobe(app, "Pyszczek", "black", "viking", "glasses", true, "on")
        run {
            val cfg = Config().also { it.applyTheme(Themes.byId("modern")) }
            val snap = richSnap(at(16), null, 2)
            val fr = MochiFrames.render(app, cfg, snap, MochiBrain.decide(cfg, snap, MochiState.load(app)), 412, 412, 2.75f, true)
            save(fr[0], "mochi_wardrobe.png")
        }
        MochiState.wardrobe(app, "Mochi", "lavender", "auto", "none", false, "auto")
        // reakcja na głaskanie i karmienie
        MochiState.pet(app)
        val cfg = Config()
        val snap = richSnap(at(15), null)
        val frames = MochiFrames.render(app, cfg, snap, MochiBrain.decide(cfg, snap, MochiState.load(app)), 412, 412, 2.75f, true)
        val strip = Bitmap.createBitmap(412 * frames.size, 412, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(strip)
        c.drawColor(0xFF2A2140.toInt())
        frames.forEachIndexed { i, f -> c.drawBitmap(f, (i * 412).toFloat(), 0f, null) }
        save(strip, "mochi_anim_pet.png")
        org.junit.Assert.assertEquals("black", Bands.genre("Ghost of the Wind", "Mgła"))
        org.junit.Assert.assertEquals("thrash", Bands.genre("Master of Puppets", "Metallica"))
        org.junit.Assert.assertNull(Bands.genre("Blinding Lights", "The Weeknd"))
    }

    /** Sztuczna prognoza w formacie Open-Meteo (od dzisiejszej północy). */
    private fun fakeDetailJson(): Triple<String, String, String> {
        val tz = TimeZone.getDefault()
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm", java.util.Locale.US).apply { timeZone = tz }
        val df = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = tz }
        val t0 = cal.timeInMillis
        fun arr(n: Int, g: (Int) -> Any) = org.json.JSONArray().apply { for (i in 0 until n) put(g(i)) }
        val H = 16 * 24
        fun temp(i: Int) = 4.0 + 5 * Math.sin((i % 24 - 9) / 24.0 * 2 * Math.PI) + (i / 24) * 0.4
        val codes = intArrayOf(3, 3, 2, 2, 1, 1, 2, 3, 61, 61, 63, 3, 2, 1, 0, 0, 1, 2, 3, 3, 45, 3, 3, 3)
        val hourly = org.json.JSONObject()
            .put("time", arr(H) { f.format(t0 + it * 3600_000L) })
            .put("temperature_2m", arr(H) { temp(it) })
            .put("apparent_temperature", arr(H) { temp(it) - 3 })
            .put("precipitation_probability", arr(H) { if (it % 24 in 13..17) 70 else 10 })
            .put("precipitation", arr(H) { if (it % 24 in 14..16) 0.6 + (it % 3) * 0.5 else 0.0 })
            .put("weather_code", arr(H) { if (it % 24 in 14..16) 63 else codes[it % 24] })
            .put("is_day", arr(H) { if (it % 24 in 7..15) 1 else 0 })
            .put("wind_speed_10m", arr(H) { 8.0 + (it % 24) })
            .put("wind_gusts_10m", arr(H) { 18.0 + (it % 24) * 1.5 })
            .put("wind_direction_10m", arr(H) { (200 + it * 7) % 360 })
            .put("relative_humidity_2m", arr(H) { 70 + it % 20 })
            .put("uv_index", arr(H) { if (it % 24 in 9..14) 1.5 else 0.0 })
            .put("cloud_cover", arr(H) { 40 + it % 60 })
            .put("pressure_msl", arr(H) { 1012.0 + it * 0.05 })
            .put("visibility", arr(H) { 24000.0 })
            .put("dew_point_2m", arr(H) { temp(it) - 3 })
        val m15 = org.json.JSONObject()
            .put("time", arr(192) { f.format(t0 + it * 15 * 60_000L) })
            .put("precipitation", arr(192) { val now = ((System.currentTimeMillis() - t0) / 900_000L).toInt(); if (it in now + 2..now + 6) 0.2 * (it - now) else 0.0 })
        val D = 16
        val daily = org.json.JSONObject()
            .put("time", arr(D) { df.format(t0 + it * 86400_000L) })
            .put("weather_code", arr(D) { intArrayOf(63, 3, 2, 0, 61, 71, 3, 2, 1, 61, 3, 0, 2, 3, 61, 3)[it] })
            .put("temperature_2m_max", arr(D) { 9.0 - it * 0.4 + (it % 3) })
            .put("temperature_2m_min", arr(D) { 1.0 - it * 0.3 })
            .put("apparent_temperature_max", arr(D) { 6.0 - it * 0.4 })
            .put("apparent_temperature_min", arr(D) { -2.0 - it * 0.3 })
            .put("precipitation_sum", arr(D) { if (it % 3 == 0) 4.2 else 0.0 })
            .put("precipitation_probability_max", arr(D) { if (it % 3 == 0) 80 else 15 })
            .put("precipitation_hours", arr(D) { if (it % 3 == 0) 4 else 0 })
            .put("wind_speed_10m_max", arr(D) { 25.0 + it })
            .put("wind_gusts_10m_max", arr(D) { 45.0 + it })
            .put("wind_direction_10m_dominant", arr(D) { 240 })
            .put("uv_index_max", arr(D) { 1.4 })
            .put("sunrise", arr(D) { f.format(t0 + it * 86400_000L + 7 * 3600_000L + 12 * 60_000L) })
            .put("sunset", arr(D) { f.format(t0 + it * 86400_000L + 15 * 3600_000L + 33 * 60_000L) })
            .put("daylight_duration", arr(D) { 8.35 * 3600 })
            .put("sunshine_duration", arr(D) { 2.5 * 3600 })
        val nowIdx = ((System.currentTimeMillis() - t0) / 3600_000L).toInt()
        val current = org.json.JSONObject().put("time", f.format(t0 + nowIdx * 3600_000L)).put("temperature_2m", temp(nowIdx))
            .put("apparent_temperature", temp(nowIdx) - 3).put("relative_humidity_2m", 81).put("dew_point_2m", 2.1).put("weather_code", 2)
            .put("is_day", 1).put("wind_speed_10m", 14.0).put("wind_gusts_10m", 31.0).put("wind_direction_10m", 250).put("pressure_msl", 1014.2)
            .put("cloud_cover", 64).put("visibility", 24000.0).put("uv_index", 0.8).put("precipitation", 0.0)
        val fc = org.json.JSONObject().put("current", current).put("hourly", hourly).put("minutely_15", m15).put("daily", daily).toString()
        val air = org.json.JSONObject().put("hourly", org.json.JSONObject()
            .put("time", arr(48) { f.format(t0 + it * 3600_000L) })
            .put("european_aqi", arr(48) { 28 + it % 10 }).put("pm2_5", arr(48) { 11.0 }).put("pm10", arr(48) { 18.0 })
            .put("nitrogen_dioxide", arr(48) { 21.0 }).put("ozone", arr(48) { 40.0 })
            .put("birch_pollen", arr(48) { 0.0 }).put("alder_pollen", arr(48) { 3.0 }).put("grass_pollen", arr(48) { 0.0 })
            .put("mugwort_pollen", arr(48) { 0.0 }).put("ragweed_pollen", arr(48) { 0.0 })).toString()
        val tdaily = org.json.JSONObject().put("time", arr(46) { df.format(t0 + it * 86400_000L) })
        for (m in 1..3) {
            tdaily.put("temperature_2m_max_member0$m", arr(46) { 6.0 - it * 0.1 + m })
            tdaily.put("temperature_2m_min_member0$m", arr(46) { -1.0 - it * 0.1 + m })
            tdaily.put("precipitation_sum_member0$m", arr(46) { if (it % 4 == 0) 2.0 * m else 0.0 })
        }
        val trend = org.json.JSONObject().put("daily", tdaily).toString()
        return Triple(fc, air, trend)
    }

    /** Ekran szczegółów pogody: trzy zakładki zapisane do PNG (weather_screen_<n>.png). */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "xxhdpi")
    fun renderWeatherScreen() {
        val app = RuntimeEnvironment.getApplication()
        val (fc, air, trend) = fakeDetailJson()
        WeatherDetailRepo.store(app, fc, air, trend, "Warszawa")
        val parsed = WeatherDetailRepo.load(app)
        org.junit.Assert.assertNotNull(parsed)
        org.junit.Assert.assertEquals(46, parsed!!.trend.size)
        fun shot(root: android.view.View, name: String, maxH: Int = Int.MAX_VALUE) {
            val w = 1080
            root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
            root.layout(0, 0, w, root.measuredHeight)
            val h = minOf(root.measuredHeight, maxH)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            c.drawColor(0xFF0D111C.toInt())
            root.draw(c)
            save(bmp, name)
        }
        fun all(v: android.view.View, out: MutableList<android.view.View> = ArrayList()): MutableList<android.view.View> {
            out += v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out)
            return out
        }
        val intent = android.content.Intent(app, WeatherActivity::class.java)
        val act = org.robolectric.Robolectric.buildActivity(WeatherActivity::class.java, intent).setup().get()
        // treść = dziecko ScrollView (pierwsze dziecko SwipeRefreshLayout to kółko ładowania)
        val content = act.findViewById<android.view.ViewGroup>(android.R.id.content)
        val sv = all(content).first { it is android.widget.ScrollView } as android.view.ViewGroup
        val root = sv.getChildAt(0)
        assertTrue("pusty ekran pogody", root.let { it.measure(android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY), 0); it.measuredHeight > 1000 })
        shot(root, "weather_screen_0.png")
        shot(root, "weather_screen_phone.png", 2340)     // to, co widać od razu na ekranie telefonu
        // dotknięcie godziny i dnia: szczegóły rozwijają się w miejscu
        val views = all(root)
        views.filterIsInstance<HourCell>().getOrNull(4)?.performClick()
        views.filterIsInstance<RangeRowView>().getOrNull(1)?.performClick()
        shot(root, "weather_screen_open.png")
        // otwarcie z widgetu prosto na prognozie dni / miesiącu nie może się wysypać
        for (tab in 1..2) org.robolectric.Robolectric.buildActivity(WeatherActivity::class.java,
            android.content.Intent(app, WeatherActivity::class.java).putExtra(Extra.WEATHER_TAB, tab)).setup().get()
    }

    /** Opis pogody w widgecie zegara nie może być ucięty (wąska kolumna). */
    @Test
    fun clockWeatherDescription() {
        val app = RuntimeEnvironment.getApplication()
        val now = System.currentTimeMillis()
        for (code in intArrayOf(2, 3, 81)) for (t in listOf(Themes.byId("goth_sweet"), Themes.byId("modern"), Themes.byId("pixel_retro"))) {
            val cfg = Config().also { it.applyTheme(t) }
            val base = richSnap(now, null, code)
            val w = base.weather!!
            val noRain = Weather(w.tempC, w.feelsC, code, true, w.humidity, w.windKmh, w.sunriseMin, w.sunsetMin, w.tMaxC, w.tMinC, w.slots, now, w.hourly, w.days, -1)
            val snap = Snapshot(now, 64, false, 0L, null, 0L, noRain)
            val bmp = Renderer.render(app, cfg, snap, 880, 330, 2.75f)
            save(bmp, "clock_desc_${t.id}_$code.png")
        }
    }

    /** Galeria nowych ikon pogody: wszystkie kody WMO, dzień/noc, ciemne i jasne tło. */
    @Test
    fun weatherIconGallery() {
        val codes = intArrayOf(0, 1, 2, 3, 45, 51, 55, 56, 61, 63, 65, 66, 71, 73, 75, 77, 80, 82, 85, 95, 99)
        val s = 120f
        val bmp = Bitmap.createBitmap((codes.size * s).toInt(), (s * 4).toInt(), Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val p = android.graphics.Paint()
        p.color = 0xFF0D111C.toInt(); c.drawRect(0f, 0f, bmp.width.toFloat(), s * 2, p)
        p.color = 0xFFF3F1EC.toInt(); c.drawRect(0f, s * 2, bmp.width.toFloat(), s * 4, p)
        for ((i, code) in codes.withIndex()) for (row in 0..3)
            WeatherArt.draw(c, code, row % 2 == 0, i * s + s * 0.08f, row * s + s * 0.08f, s * 0.84f)
        save(bmp, "weather_icons.png")
    }
}
