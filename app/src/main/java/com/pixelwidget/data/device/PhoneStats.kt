package com.pixelwidget.data.device

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import com.pixelwidget.core.WidgetRefresh
import java.util.Calendar

/** Dodatkowe dane do panelu: kroki, czas przed ekranem, latarka. */
object PhoneStats {
    private const val PREFS = "pixelwidget_extras"

    class Values(val steps: Int)

    fun read(ctx: Context): Values {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val day = p.getInt("steps_day", -1)
        val steps = if (day == dayKey()) p.getInt("steps_today", -1) else if (stepsAllowed(ctx) && hasStepSensor(ctx)) 0 else -1
        return Values(steps)
    }

    private fun dayKey(): Int {
        val c = Calendar.getInstance()
        return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
    }

    // ---------- kroki (czujnik krokomierza; liczy, gdy działa usługa trybu niezawodnego) ----------

    fun stepsAllowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    fun hasStepSensor(ctx: Context): Boolean =
        (ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null

    private var stepListener: SensorEventListener? = null

    fun startSteps(ctx: Context) {
        if (stepListener != null || !stepsAllowed(ctx)) return
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return
        val app = ctx.applicationContext
        val l = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) = onSteps(app, e.values[0].toLong())
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        // zbiorczo co kilka minut: prawie nie zużywa baterii
        if (sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL, 5 * 60 * 1_000_000)) stepListener = l
    }

    fun stopSteps(ctx: Context) {
        val l = stepListener ?: return
        (ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(l)
        stepListener = null
    }

    private fun onSteps(ctx: Context, total: Long) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = dayKey()
        var base = p.getLong("steps_base", -1L)
        val last = p.getLong("steps_last", -1L)
        val day = p.getInt("steps_day", -1)
        val e = p.edit()
        if (day != today) {
            // nowy dzień: punkt odniesienia = ostatni odczyt z wczoraj (albo bieżący)
            base = if (last in 0..total) last else total
            e.putInt("steps_day", today)
        } else if (base < 0 || total < base) {
            // restart telefonu zeruje licznik
            val before = p.getInt("steps_today", 0)
            base = total - before
        }
        val stepsToday = (total - base).coerceAtLeast(0).toInt()
        val old = p.getInt("steps_today", -1)
        e.putLong("steps_base", base).putLong("steps_last", total).putInt("steps_today", stepsToday).apply()
        if (stepsToday / 50 != old / 50) WidgetRefresh.redraw(ctx)
    }

    // ---------- czas przed ekranem (dostęp do danych o użyciu) ----------

    fun usageAllowed(ctx: Context): Boolean = try {
        val ops = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        else ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) {
        false
    }

    private var screenAt = 0L
    private var screenVal = -1

    fun screenMinutes(ctx: Context): Int {
        val now = System.currentTimeMillis()
        if (now - screenAt < 5 * 60 * 1000L) return screenVal
        screenAt = now
        screenVal = -1
        if (!usageAllowed(ctx)) return -1
        try {
            val um = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val start = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val home = ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                ?.activityInfo?.packageName
            val skip = setOf(home, "com.android.systemui", ctx.packageName)
            var ms = 0L
            for ((pkg, st) in um.queryAndAggregateUsageStats(start, now)) {
                if (pkg in skip) continue
                ms += if (Build.VERSION.SDK_INT >= 29) st.totalTimeVisible else st.totalTimeInForeground
            }
            screenVal = (ms / 60000L).toInt()
        } catch (_: Throwable) {
        }
        return screenVal
    }

    // ---------- latarka ----------

    @Volatile var torchOn = false
    private var torchCb: CameraManager.TorchCallback? = null

    private fun torchCamera(cm: CameraManager): String? = try {
        cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
    } catch (_: Throwable) {
        null
    }

    /** Śledzi stan latarki (także włączanej z innych miejsc). */
    fun watchTorch(ctx: Context) {
        if (torchCb != null) return
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val app = ctx.applicationContext
        val cb = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (torchOn != enabled) {
                    torchOn = enabled
                    WidgetRefresh.redraw(app)
                }
            }
        }
        try {
            cm.registerTorchCallback(cb, android.os.Handler(android.os.Looper.getMainLooper()))
            torchCb = cb
        } catch (_: Throwable) {
        }
    }

    fun toggleTorch(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return false
        val id = torchCamera(cm) ?: return false
        return try {
            cm.setTorchMode(id, !torchOn)
            torchOn = !torchOn
            true
        } catch (_: Throwable) {
            false
        }
    }
}
