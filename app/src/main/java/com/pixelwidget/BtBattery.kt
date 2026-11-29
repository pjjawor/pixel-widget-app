package com.pixelwidget

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Bateria połączonych urządzeń Bluetooth (słuchawki, zegarki, myszki…). Android zna ją dla urządzeń,
 * które ją raportują (większość słuchawek; zegarki zależnie od modelu i aplikacji).
 */
object BtBattery {
    class Dev(val name: String, val level: Int, val kind: String)

    private const val ACTION_BATT = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
    private const val EXTRA_BATT = "android.bluetooth.device.extra.BATTERY_LEVEL"
    private val levels = HashMap<String, Int>()
    private val connected = HashSet<String>()
    private var receiver: BroadcastReceiver? = null

    fun allowed(ctx: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun register(ctx: Context) {
        if (receiver != null || !allowed(ctx)) return
        val app = ctx.applicationContext
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                @Suppress("DEPRECATION")
                val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                val addr = try { d.address } catch (_: Throwable) { return }
                when (i.action) {
                    ACTION_BATT -> { val l = i.getIntExtra(EXTRA_BATT, -1); if (l >= 0) levels[addr] = l; connected.add(addr) }
                    BluetoothDevice.ACTION_ACL_CONNECTED -> connected.add(addr)
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> { connected.remove(addr); levels.remove(addr) }
                }
                Updater.updateAll(app)
            }
        }
        val f = IntentFilter().apply {
            addAction(ACTION_BATT)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        try {
            ContextCompat.registerReceiver(app, r, f, ContextCompat.RECEIVER_EXPORTED)
            receiver = r
        } catch (_: Throwable) {
        }
    }

    fun unregister(ctx: Context) {
        val r = receiver ?: return
        try { ctx.applicationContext.unregisterReceiver(r) } catch (_: Throwable) {}
        receiver = null
    }

    private fun kindOf(d: BluetoothDevice): String = try {
        when (d.bluetoothClass?.majorDeviceClass) {
            BluetoothClass.Device.Major.AUDIO_VIDEO -> "headphones"
            BluetoothClass.Device.Major.WEARABLE -> "watch"
            BluetoothClass.Device.Major.PERIPHERAL -> "mouse"
            BluetoothClass.Device.Major.PHONE -> "phone"
            BluetoothClass.Device.Major.COMPUTER -> "computer"
            else -> "bluetooth"
        }
    } catch (_: Throwable) {
        "bluetooth"
    }

    /** Połączone urządzenia z baterią (gdy znana). */
    @Suppress("MissingPermission")
    fun devices(ctx: Context): List<Dev> {
        if (!allowed(ctx)) return emptyList()
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return emptyList()
        val ad = bm.adapter ?: return emptyList()
        val out = ArrayList<Dev>()
        try {
            if (!ad.isEnabled) return emptyList()
            for (d in ad.bondedDevices ?: emptySet()) {
                val isConn = try { d.javaClass.getMethod("isConnected").invoke(d) as Boolean } catch (_: Throwable) { d.address in connected }
                if (!isConn) continue
                var lvl = try { d.javaClass.getMethod("getBatteryLevel").invoke(d) as Int } catch (_: Throwable) { -1 }
                if (lvl < 0) lvl = levels[d.address] ?: -1
                val name = try { d.alias ?: d.name } catch (_: Throwable) { null } ?: "Urządzenie"
                out.add(Dev(name, lvl, kindOf(d)))
            }
        } catch (_: Throwable) {
        }
        return out.sortedByDescending { it.level }
    }
}
