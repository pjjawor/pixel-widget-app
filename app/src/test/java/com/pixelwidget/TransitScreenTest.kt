package com.pixelwidget

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.transit.Geo
import com.pixelwidget.data.transit.MyStops
import com.pixelwidget.data.transit.NetBuilder
import com.pixelwidget.data.transit.Places
import com.pixelwidget.data.transit.ServiceDay
import com.pixelwidget.data.transit.Timetable
import com.pixelwidget.data.transit.TransitNet
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.ui.transit.TransitActivity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * Ekran Komunikacji na sztucznej sieci (kursy przez cały dzień, wokół dzisiejszej daty): ekran główny bez celu
 * i z wynikami, szczegóły połączenia, przejazd z „w pobliżu”, lista przystanków. Zrzuty do build/previews.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@org.robolectric.annotation.Config(sdk = [34], qualifiers = "xxhdpi")
class TransitScreenTest {
    init { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Warsaw")) }
    private val here = 52.4064 to 16.9252

    private fun net(): TransitNet {
        val b = NetBuilder()
        val stops = listOf(
            Triple("FR1", "Fredry", 52.4072 to 16.9230), Triple("FR2", "Fredry", 52.4070 to 16.9233),
            Triple("PW1", "Plac Wolności", 52.4083 to 16.9300), Triple("PW2", "Plac Wolności", 52.4085 to 16.9303),
            Triple("MT1", "Most Teatralny", 52.4108 to 16.9218),
            Triple("GL1", "Gwarna", 52.4040 to 16.9270),
            Triple("PB1", "Półwiejska", 52.4018 to 16.9310), Triple("RR1", "Rondo Rataje", 52.3960 to 16.9530),
            Triple("OL1", "Os. Lecha", 52.3900 to 16.9700), Triple("SO1", "Sołacz", 52.4280 to 16.9120),
        )
        for ((id, name, c) in stops) b.stop(id, name, id.takeLast(2).padStart(2, '0'), c.first, c.second)
        val (today, _) = ServiceDay.at(System.currentTimeMillis())
        val dates = (-3..3).map { Geo.ymdShift(today, it) }.toIntArray()
        val all = b.service("ALL", dates)
        val t16 = b.route("16", 0, 0); val t5 = b.route("5", 0, 0); val b174 = b.route("174", 3, 0); val t12 = b.route("12", 0, 0)
        var n = 0
        fun line(r: Int, path: List<String>, head: String, every: Int, gap: Int, offset: Int) {
            var t = offset                      // całą dobę — test nie zależy od pory uruchomienia
            while (t < 24 * 3600) {
                b.beginTrip("tr${n++}", r, all, head)
                for ((i, s) in path.withIndex().reversed()) { val x = t + i * gap; b.addStopTime(b.stopIdx(s), x, x, i + 1) }
                t += every
            }
        }
        line(t16, listOf("SO1", "MT1", "FR1", "PW1", "PB1", "RR1", "OL1"), "Os. Lecha", 600, 150, 120)
        line(t16, listOf("OL1", "RR1", "PB1", "PW2", "FR2", "MT1", "SO1"), "Sobieskiego", 600, 150, 420)
        line(t5, listOf("MT1", "FR1", "GL1", "PB1"), "Półwiejska", 720, 120, 60)
        line(t12, listOf("SO1", "MT1", "PW1", "RR1"), "Starołęka", 900, 180, 300)
        line(b174, listOf("GL1", "PW2", "SO1"), "Sołacz", 1200, 200, 500)
        val net = b.build()
        val bos = ByteArrayOutputStream(); NetBuilder.write(net, bos)
        return NetBuilder.read(bos.toByteArray())
    }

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

    private fun texts(v: View, out: MutableList<String> = ArrayList()): MutableList<String> {
        if (v is TextView) out += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
        return out
    }

    private fun all(v: View, out: MutableList<View> = ArrayList()): MutableList<View> {
        out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out)
        return out
    }

    /** Dotyka najbliższego klikalnego przodka tekstu spełniającego warunek. */
    private fun clickText(root: View, pred: (String) -> Boolean): Boolean {
        val tv = all(root).filterIsInstance<TextView>().firstOrNull { pred(it.text.toString()) } ?: return false
        var v: View? = tv
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        return v?.performClick() == true
    }

    /** Czeka na wątki w tle (sieć, odjazdy, wyszukiwanie) i główną pętlę. */
    private fun settle(until: () -> Boolean, ms: Long = 8000L) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (until()) break
            Thread.sleep(60)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun content(act: android.app.Activity): View =
        (act.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup).let { sw ->
            (0 until sw.childCount).map { sw.getChildAt(it) }.first { it is android.widget.ScrollView }.let { (it as ViewGroup).getChildAt(0) }
        }

    private fun prepare() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val lm = app.getSystemService(LocationManager::class.java)
        shadowOf(lm).setLastKnownLocation(LocationManager.GPS_PROVIDER, Location(LocationManager.GPS_PROVIDER).apply {
            latitude = here.first; longitude = here.second; accuracy = 12f; time = System.currentTimeMillis()
        })
        Timetable.setNetworkForTest(net())
        MyStops.save(app, listOf(Ztm.Group("Most Teatralny", listOf("MT1"))))
    }

    @After fun done() { Timetable.setNetworkForTest(null) }

    @Test
    fun homeWithoutDestination() {
        prepare()
        val app = RuntimeEnvironment.getApplication()
        val act = Robolectric.buildActivity(TransitActivity::class.java, Intent(app, TransitActivity::class.java)).setup().get()
        val root = content(act)
        settle({ texts(root).any { it.contains("· Fredry") || it.contains("· Plac Wolności") } })
        val t = texts(root)
        assertTrue("brak „Dokąd jedziesz?”", t.contains("Dokąd jedziesz?"))
        assertTrue("brak sekcji W pobliżu", t.contains("W pobliżu"))
        assertTrue("brak wierszy linii w pobliżu: $t", t.any { it.startsWith("🚶 ") })
        assertTrue("brak moich przystanków", t.contains("Most Teatralny"))
        shot(root, "transit_home.png")
        // dotknięcie wiersza linii → przejazd z listą przystanków
        assertTrue(clickText(root) { it.startsWith("🚶 ") })
        settle({ texts(root).any { it.contains("← tutaj") } })
        assertTrue("przejazd się nie otworzył", texts(root).any { it.contains("← tutaj") })
        shot(root, "transit_ride.png")
    }

    @Test
    fun homeWithRouteAndDetails() {
        prepare()
        val app = RuntimeEnvironment.getApplication()
        Places.addRecentRoute(app, Places.Place.my(), Places.Place(Places.ADDR, "Os. Lecha 40", "Poznań", 52.3905, 16.9695))
        val act = Robolectric.buildActivity(TransitActivity::class.java, Intent(app, TransitActivity::class.java)).setup().get()
        val root = content(act)
        settle({ texts(root).any { it.startsWith("Wyjdź") || it.startsWith("Odjazd") } }, 15000L)
        val t = texts(root)
        assertTrue("brak wyników: $t", t.any { it.startsWith("Wyjdź") || it.startsWith("Odjazd") })
        assertTrue("brak przyjazdu", t.any { it.startsWith("na miejscu ") })
        shot(root, "transit_results.png")
        assertTrue(clickText(root) { it.startsWith("Wyjdź") || it.startsWith("Odjazd") })
        settle({ texts(root).any { it.startsWith("🏁 Na miejscu") } })
        assertTrue("szczegóły się nie otworzyły", texts(root).any { it.startsWith("🏁 Na miejscu") })
        shot(root, "transit_journey_demo.png")
    }
}
