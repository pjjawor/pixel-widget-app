package com.pixelwidget

import android.app.Application
import android.content.Context
import android.provider.Settings
import com.pixelwidget.data.settings.Config
import com.pixelwidget.system.GuardModules
import com.pixelwidget.system.recording.CallEngine
import com.pixelwidget.system.recording.WirelessDebugging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** Wyłączone debugowanie bezprzewodowe zostaje wyłączone: w tle aplikacja go nie rusza. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class WirelessDebuggingTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private fun setting(k: String) = Settings.Global.getInt(app.contentResolver, k, 0)

    @Before fun pairedWithDebuggingOff() {
        shadowOf(app).grantPermissions("android.permission.WRITE_SECURE_SETTINGS")
        app.getSharedPreferences("pixelwidget_callrec", Context.MODE_PRIVATE).edit().putBoolean("paired", true).commit()
        Settings.Global.putInt(app.contentResolver, "adb_wifi_enabled", 0)
        Settings.Global.putInt(app.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0)
    }

    @Test fun backgroundLeavesItOff() {
        assertFalse(CallEngine.ensure(app))
        assertEquals(0, setting("adb_wifi_enabled"))
        assertEquals(0, setting(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED))
        assertTrue(CallEngine.lastError.orEmpty().contains("Połącz"))
    }

    @Test fun guardDoesNotRepairIt() = assertNull(GuardModules.modules(app).first { it.id == "callhelper" }.fix)

    @Test fun buttonTurnsItOn() {
        assertTrue(WirelessDebugging.turnOn(app))
        assertEquals(1, setting("adb_wifi_enabled"))
    }
}
