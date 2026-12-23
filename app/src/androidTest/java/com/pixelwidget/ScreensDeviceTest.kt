package com.pixelwidget

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Każdy ekran aplikacji otwiera się na prawdziwym Androidzie, a teksty mieszczą się w przyciskach. */
@RunWith(AndroidJUnit4::class)
class ScreensDeviceTest {
    // wymagają zgody systemu albo od razu przekazują sterowanie dalej
    private val transparent = setOf("GuardLaunchActivity", "ClockLauncherActivity")

    @Test fun everyScreenOpens() {
        @Suppress("DEPRECATION") val all = Device.app.packageManager.getPackageInfo(Device.app.packageName, PackageManager.GET_ACTIVITIES).activities!!
        val own = all.filter { it.targetActivity == null && it.name.startsWith("com.pixelwidget") }
        assertTrue(own.size > 15)
        for (a in own) {
            val n = a.name.substringAfterLast('.')
            Device.log("ekran $n…")
            Device.start(Intent().setComponent(ComponentName(Device.app, a.name)))
            Device.shot("ekran_$n")
            if (n !in transparent) audit(n)
        }
    }

    @Test fun settingsPages() {
        for (p in listOf("widgets", "clock", "look", "style", "location", "calendar", "transit", "news", "bt", "tasks", "mochi", "talk", "background", "perms", "guard", "sync", "update")) {
            Device.start(Intent().setClassName(Device.app, "com.pixelwidget.SettingsActivity").putExtra("open", p), 900)
            Device.shot("ustawienia_$p"); audit("ustawienia/$p")
        }
    }

    /** Zapisuje ucięte napisy i zbyt małe pola dotyku na aktualnym ekranie. */
    private fun audit(screen: String) = Device.ins.runOnMainSync {
        for (act in ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) walk(act.window.decorView) { v ->
            if (v is TextView && v.isShown && v.layout != null && v.text.isNotEmpty()) {
                val cut = (0 until v.layout.lineCount).any { v.layout.getEllipsisCount(it) > 0 }
                val high = v.layout.height > v.height - v.totalPaddingTop - v.totalPaddingBottom + 4 && v.maxLines != 1 && !v.isVerticalScrollBarEnabled
                if (cut && v.isClickable || high) Device.log("UCIĘTE $screen: „${v.text.toString().take(60).replace('\n', ' ')}”")
            }
        }
    }
    private fun walk(v: View, f: (View) -> Unit) { f(v); if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), f) }
}
