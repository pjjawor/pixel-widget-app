package com.pixelwidget

import android.graphics.Bitmap
import android.graphics.Canvas
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.settings.Block
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.data.weather.Day
import com.pixelwidget.data.weather.Slot
import com.pixelwidget.data.weather.Weather
import com.pixelwidget.domain.WeatherFacts
import com.pixelwidget.widget.render.BlockRenderer
import com.pixelwidget.widget.render.Renderer
import com.pixelwidget.widget.render.WeatherFx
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

/** Ciekawostki pogodowe, klatki animowanej ikony, klocek „Pogoda w skrócie” i ekran pogody. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class AnimFactsTest {

    private fun save(b: Bitmap, name: String) {
        val out = File("build/previews").apply { mkdirs() }
        FileOutputStream(File(out, name)).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun at(h: Int): Long {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Warsaw"))
        return Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 3, h, 5, 0) }.timeInMillis
    }

    private fun weather(now: Long, code: Int = 3) = Weather(
        tempC = 4.0, feelsC = 0.0, code = code, isDay = true, humidity = 80, windKmh = 14.0,
        sunriseMin = 7 * 60 + 41, sunsetMin = 15 * 60 + 33, tMaxC = 9.0, tMinC = 1.0,
        slots = emptyList(), fetchedAt = now,
        hourly = (11..30).map { Slot(it % 24, if (it <= 14) 4.0 + (it - 11) * 1.6 else 9.0 - (it - 14) * 0.6, if (it in 13..15) 61 else 3, it in 8..15, if (it in 13..15) 80 else 10) },
        days = listOf(Day(5, 3, 9.0, 1.0, 30), Day(6, 61, 6.0, -2.0, 80), Day(7, 0, 11.0, 0.0, 5), Day(1, 0, 8.0, -1.0, 10), Day(2, 2, 7.0, 2.0, 15), Day(3, 3, 6.0, 1.0, 20)),
        rainInMin = -1, uvMax = 1.0, aqi = 30,
    )

    @Test
    fun factsAreLocalAndUrgentFirst() {
        val now = at(11)
        val f = WeatherFacts.build(weather(now), false, now)
        println("Ciekawostki:\n" + f.joinToString("\n") { (if (it.urgent) "! " else "  ") + it.text })
        assertTrue(f.isNotEmpty())
        assertTrue("deszcz od 13:00 na początku", f.first().urgent && f.first().text.contains("13:00"))
        assertTrue(f.any { it.text.startsWith("Dziś najcieplej ok. 14:00") })
        assertTrue(f.any { it.text.contains("Najcieplej w tym tygodniu: sobota, 11°") })
        assertTrue(f.any { it.text.contains("Przymrozek jutro") })
        assertTrue(f.any { it.text.startsWith("Wschód 7:41") })
        assertEquals(emptyList<WeatherFacts.Fact>(), WeatherFacts.build(null))
    }

    @Test
    fun animatedIconFrames() {
        val app = RuntimeEnvironment.getApplication()
        val strip = Bitmap.createBitmap(6 * 150, 4 * 150, Bitmap.Config.ARGB_8888)
        val c = Canvas(strip)
        c.drawColor(0xFF1E2436.toInt())
        for ((row, code) in listOf(63, 0, 95, 73).withIndex()) {
            val pixelSpot = WeatherFx.Spot(android.graphics.RectF(0f, 0f, 96f, 96f), code, true, true, 4, 0xFF2A2140.toInt())
            val smoothSpot = WeatherFx.Spot(android.graphics.RectF(0f, 0f, 140f, 140f), code, true, false, 1, null)
            val (pf, pi) = WeatherFx.frames(pixelSpot, false)
            val (sf, si) = WeatherFx.frames(smoothSpot, false)
            assertEquals(6, pf.size); assertEquals(6, sf.size); assertTrue(pi in 100..500 && si in 100..500)
            // klatki muszą się różnić (coś się rusza)
            assertTrue("klatki $code takie same", !sf[0].sameAs(sf[3]))
            for (i in 0 until 3) c.drawBitmap(sf[i], (i * 150).toFloat(), (row * 150).toFloat(), null)
            for (i in 0 until 3) c.drawBitmap(Bitmap.createScaledBitmap(pf[i], 140, 140, false), ((3 + i) * 150).toFloat(), (row * 150).toFloat(), null)
        }
        assertTrue(!WeatherFx.animated(3, true))
        save(strip, "anim_weather_icons.png")
        // widget z animacją: główna ikona nie jest w tle, tylko w nakładce
        val now = at(11)
        val cfg = Config().also { it.applyTheme(Themes.byId("goth_sweet")) }
        val snap = Snapshot(nowMs = now, battery = 70, charging = false, alarmAt = 0L, eventTitle = null, eventAt = 0L, weather = weather(now, 63))
        WeatherFx.start()
        Renderer.renderFull(app, cfg, snap, 900, 400, 2.75f, false)
        val spot = WeatherFx.finish()
        assertTrue("ikona deszczu oddana do animacji", spot != null && spot.code == 63)
    }

    @Test
    fun factsBlockAndWeatherScreen() {
        val app = RuntimeEnvironment.getApplication()
        val now = System.currentTimeMillis()
        val d = app.resources.displayMetrics.density
        val cfg = Config().also { it.applyTheme(Themes.byId("modern")) }
        val snap = Snapshot(nowMs = now, battery = 70, charging = false, alarmAt = 0L, eventTitle = null, eventAt = 0L, weather = weather(now, 61))
        val blocks = listOf(Block(BlockType.CLOCK, 0, 0, 8, 5), Block(BlockType.WEATHER_NOW, 0, 5, 4, 6), Block(BlockType.WX_FACTS, 4, 5, 4, 6), Block(BlockType.WX_FACTS, 0, 11, 8, 3))
        val o = BlockRenderer.render(app, cfg, snap, blocks, 0, (360 * d).toInt(), (380 * d).toInt(), d, false, false)
        val bg = Bitmap.createBitmap(o.bitmap.width, o.bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(bg).apply { drawColor(0xFF2F3A5C.toInt()); drawBitmap(o.bitmap, 0f, 0f, null) }
        save(bg, "facts_block.png")
    }
}
