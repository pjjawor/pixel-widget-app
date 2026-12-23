package com.pixelwidget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Wszystkie widgety dodane do prawdziwego hosta (tak jak robi to pulpit telefonu). */
@RunWith(AndroidJUnit4::class)
class WidgetsDeviceTest {
    private fun texts(v: View): String = if (v is TextView) v.text.toString() else if (v is ViewGroup) (0 until v.childCount).joinToString(" ") { texts(v.getChildAt(it)) } else ""

    @Test fun everyWidgetShowsUp() {
        val app = Device.app; val m = AppWidgetManager.getInstance(app)
        Device.sh("appwidget grantbind --package ${app.packageName} --user 0")
        val host = AppWidgetHost(app, 4242); Device.ins.runOnMainSync { host.startListening() }
        val bad = ArrayList<String>()
        try {
            val mine = m.installedProviders.filter { it.provider.packageName == app.packageName }; assertTrue(mine.size >= 13)
            for (info in mine) {
                val n = info.provider.className.substringAfterLast('.'); val id = host.allocateAppWidgetId()
                if (!m.bindAppWidgetIdIfAllowed(id, info.provider)) { bad += "$n: brak zgody"; continue }
                for ((k, size) in listOf(info.minWidth.coerceAtLeast(300) to info.minHeight.coerceAtLeast(120), 720 to 480, 1000 to 1200).withIndex()) {
                    val d = app.resources.displayMetrics.density; val w = maxOf(size.first, (info.minWidth)).toInt(); val h = maxOf(size.second, info.minHeight).toInt()
                    m.updateAppWidgetOptions(id, Bundle().apply { putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, (w / d).toInt()); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, (w / d).toInt()); putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, (h / d).toInt()); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, (h / d).toInt()) })
                    var v: AppWidgetHostView? = null; Device.ins.runOnMainSync { v = host.createView(app, id, info) }
                    Thread.sleep(2500)
                    Device.ins.runOnMainSync {
                        val x = v!!; x.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); x.layout(0, 0, w, h)
                        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(0xFF30405A.toInt()); x.draw(c); Device.save(b, "widget_${n}_$k")
                        val t = texts(x); val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h); val colors = px.toHashSet().size
                        if (x.childCount == 0 || t.contains("problem", true) && t.contains("widget", true) || colors < 12) bad += "$n/$k: pusty albo błąd ($colors kolorów, „${t.take(50)}”)" else Device.log("OK widget $n ${w}x$h, kolorów $colors")
                    }
                }
                host.deleteAppWidgetId(id)
            }
        } finally { Device.ins.runOnMainSync { host.stopListening() }; host.deleteHost() }
        bad.forEach { Device.log("BŁĄD widget $it") }; assertTrue(bad.toString(), bad.isEmpty())
    }
}
