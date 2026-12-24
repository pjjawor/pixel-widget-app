package com.pixelwidget.data.device

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.pixelwidget.core.WidgetRefresh
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Bateria połączonych urządzeń Bluetooth (słuchawki, zegarki, myszki…).
 *
 * Skąd bierzemy dane:
 *  - poziom, który Android sam zna (słuchawki: HFP/AVRCP; urządzenia BLE z usługą baterii),
 *  - komunikaty BATTERY_LEVEL_CHANGED,
 *  - dla zegarków i opasek BLE: odczyt standardowej usługi baterii (0x180F) przez GATT, gdy Android poziomu nie zna.
 *
 * Kto jest połączony: ukryte isConnected() bywa zablokowane, więc łączymy kilka źródeł — profile audio
 * (A2DP, zestaw słuchawkowy, LE Audio, aparat słuchowy), połączenia GATT/BLE oraz komunikaty ACL.
 */
object BtBattery {
    class Dev(val name: String, val level: Int, val kind: String, val address: String = "")

    private const val ACTION_BATT = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
    private const val EXTRA_BATT = "android.bluetooth.device.extra.BATTERY_LEVEL"
    private val levels = ConcurrentHashMap<String, Int>()
    private val connected: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** adresy podłączone wg profili audio (odświeżane przy rejestracji i co jakiś czas) */
    private val profileConnected: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private var receiver: BroadcastReceiver? = null
    private var profilesAt = 0L
    /** ostatnia próba odczytu baterii przez GATT dla adresu */
    private val gattTried = ConcurrentHashMap<String, Long>()
    private val gattBusy: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** urządzenia, których baterię znamy tylko z własnego odczytu GATT (trzeba ją co jakiś czas odświeżać) */
    private val gattSourced: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val main = Handler(Looper.getMainLooper())

    private val BAS_SERVICE: UUID = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private val BAS_LEVEL: UUID = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    /** Mi Band / Amazfit (starsze modele): informacje o baterii w usłudze producenta */
    private val MIBAND_BATT: UUID = UUID.fromString("00000006-0000-3512-2118-0009af100700")

    fun allowed(ctx: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun register(ctx: Context) {
        if (!allowed(ctx)) return
        val app = ctx.applicationContext
        refreshProfiles(app, force = true)
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                @Suppress("DEPRECATION")
                val d = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                val addr = try { d?.address } catch (_: Throwable) { null }
                when (i.action) {
                    ACTION_BATT -> if (addr != null) { val l = i.getIntExtra(EXTRA_BATT, -1); if (l >= 0) levels[addr] = l; connected.add(addr) }
                    BluetoothDevice.ACTION_ACL_CONNECTED -> if (addr != null) connected.add(addr)
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (addr != null) { connected.remove(addr); profileConnected.remove(addr); levels.remove(addr); gattSourced.remove(addr) }
                    else -> refreshProfiles(app, force = true)   // włączenie/wyłączenie Bluetooth, zmiana profilu
                }
                WidgetRefresh.redraw(app)
            }
        }
        val f = IntentFilter().apply {
            addAction(ACTION_BATT)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction("android.bluetooth.adapter.action.STATE_CHANGED")
            addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED")
            addAction("android.bluetooth.headset.profile.action.CONNECTION_STATE_CHANGED")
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

    /** Pyta profile audio, kto jest podłączony (odpowiedź przychodzi asynchronicznie). */
    @Suppress("MissingPermission")
    private fun refreshProfiles(ctx: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - profilesAt < 5 * 60_000L) return
        profilesAt = now
        val ad = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter ?: return
        try { if (!ad.isEnabled) { profileConnected.clear(); return } } catch (_: Throwable) { return }
        // 1 = HEADSET, 2 = A2DP, 21 = HEARING_AID, 22 = LE_AUDIO
        for (prof in intArrayOf(1, 2, 21, 22)) {
            try {
                ad.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                        try {
                            var added = false
                            for (d in proxy.connectedDevices) if (profileConnected.add(d.address)) added = true
                            if (added) WidgetRefresh.redraw(ctx)
                        } catch (_: Throwable) {
                        } finally {
                            try { ad.closeProfileProxy(profile, proxy) } catch (_: Throwable) {}
                        }
                    }
                    override fun onServiceDisconnected(profile: Int) {}
                }, prof)
            } catch (_: Throwable) {
            }
        }
    }

    /** Rodzaj urządzenia: klasa Bluetooth, a gdy jej brak (częste w BLE) — po nazwie. */
    private fun kindOf(d: BluetoothDevice, name: String): String {
        val byClass = try {
            when (d.bluetoothClass?.majorDeviceClass) {
                BluetoothClass.Device.Major.AUDIO_VIDEO -> "headphones"
                BluetoothClass.Device.Major.WEARABLE -> "watch"
                BluetoothClass.Device.Major.PERIPHERAL -> "mouse"
                BluetoothClass.Device.Major.PHONE -> "phone"
                BluetoothClass.Device.Major.COMPUTER -> "computer"
                else -> null
            }
        } catch (_: Throwable) { null }
        return byClass ?: kindByName(name)
    }

    fun kindByName(name: String): String {
        val n = name.lowercase()
        return when {
            Regex("watch|band|gear|amazfit|zepp|fitbit|garmin|huawei gt|mi smart|redmi watch|\\bgt ?\\d|forerunner|venu|fenix").containsMatchIn(n) -> "watch"
            Regex("bud|pod|ear|head|wh-|wf-|jbl|sony|bose|soundcore|qcy|freebuds|beats|jabra|sennheiser|speaker|głośnik|soundbar").containsMatchIn(n) -> "headphones"
            Regex("mouse|mysz|mx |keyboard|klawiat").containsMatchIn(n) -> "mouse"
            Regex("car|auto|toyota|skoda|vw|bmw|audi|ford|kia|hyundai|renault|opel|peugeot|seat").containsMatchIn(n) -> "car"
            else -> "bluetooth"
        }
    }

    /** Połączone urządzenia z baterią (gdy znana); najpierw te ze znanym poziomem. */
    @Suppress("MissingPermission")
    fun devices(ctx: Context): List<Dev> {
        if (!allowed(ctx)) return emptyList()
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return emptyList()
        val ad = bm.adapter ?: return emptyList()
        val out = ArrayList<Dev>()
        try {
            if (!ad.isEnabled) return emptyList()
            refreshProfiles(ctx.applicationContext)
            val gatt = try { bm.getConnectedDevices(BluetoothProfile.GATT).map { it.address }.toSet() } catch (_: Throwable) { emptySet() }
            val seen = HashSet<String>()
            val cands = (ad.bondedDevices ?: emptySet()).toMutableList()
            try { for (d in bm.getConnectedDevices(BluetoothProfile.GATT)) if (cands.none { it.address == d.address }) cands.add(d) } catch (_: Throwable) {}
            for (d in cands) {
                val addr = d.address
                if (!seen.add(addr)) continue
                val reflect = try { d.javaClass.getMethod("isConnected").invoke(d) as Boolean } catch (_: Throwable) { null }
                val isConn = reflect == true || addr in connected || addr in profileConnected || addr in gatt
                if (!isConn) continue
                val sys = try { d.javaClass.getMethod("getBatteryLevel").invoke(d) as Int } catch (_: Throwable) { -1 }
                val lvl = if (sys in 0..100) sys else levels[addr] ?: -1
                val name = try { d.alias ?: d.name } catch (_: Throwable) { null } ?: "Urządzenie"
                val kind = kindOf(d, name)
                if (kind == "phone") continue   // drugi telefon to nie akcesorium
                // zegarki i opaski BLE: Android często nie zna baterii — odczytujemy ją sami (i co 15 min odświeżamy)
                if (sys !in 0..100 && ((lvl < 0 && (addr in gatt || kind == "watch")) || addr in gattSourced)) readGattBattery(ctx.applicationContext, d)
                out.add(Dev(name, lvl, kind, addr))
            }
        } catch (_: Throwable) {
        }
        return out.sortedWith(compareByDescending<Dev> { it.level >= 0 }.thenBy { order(it.kind) }.thenBy { it.name })
    }

    private fun order(kind: String) = when (kind) { "headphones" -> 0; "watch" -> 1; "mouse" -> 2; "computer" -> 3; else -> 4 }

    /**
     * Jednorazowy odczyt baterii przez GATT (najwyżej co 15 min na urządzenie). Drugi klient GATT nie przerywa
     * połączenia aplikacji zegarka — zamykamy tylko własnego klienta.
     */
    @Suppress("MissingPermission")
    private fun readGattBattery(ctx: Context, d: BluetoothDevice) {
        val addr = d.address
        val now = System.currentTimeMillis()
        if (addr in gattBusy || now - (gattTried[addr] ?: 0L) < 15 * 60_000L) return
        gattTried[addr] = now
        gattBusy.add(addr)
        main.post {
            var g: BluetoothGatt? = null
            val done = Runnable {
                try { g?.close() } catch (_: Throwable) {}
                gattBusy.remove(addr)
            }
            val cb = object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    if (newState == BluetoothProfile.STATE_CONNECTED) { try { if (!gatt.discoverServices()) main.post(done) } catch (_: Throwable) { main.post(done) } }
                    else if (newState == BluetoothProfile.STATE_DISCONNECTED) main.post(done)
                }
                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    val ch = gatt.getService(BAS_SERVICE)?.getCharacteristic(BAS_LEVEL)
                        ?: gatt.services.asSequence().flatMap { it.characteristics.asSequence() }.firstOrNull { it.uuid == MIBAND_BATT }
                    if (ch == null) { main.post(done); return }
                    try { @Suppress("DEPRECATION") if (!gatt.readCharacteristic(ch)) main.post(done) } catch (_: Throwable) { main.post(done) }
                }
                @Deprecated("API < 33")
                override fun onCharacteristicRead(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
                    @Suppress("DEPRECATION") handleRead(ctx, addr, ch.uuid, ch.value, status)
                    main.post(done)
                }
                override fun onCharacteristicRead(gatt: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                    handleRead(ctx, addr, ch.uuid, value, status)
                    main.post(done)
                }
            }
            try {
                g = d.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
                if (g == null) done.run()
            } catch (_: Throwable) {
                done.run()
            }
            // bez odpowiedzi w 20 s — zamykamy
            main.postDelayed(done, 20_000L)
        }
    }

    private fun handleRead(ctx: Context, addr: String, uuid: UUID, v: ByteArray?, status: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS || v == null || v.isEmpty()) return
        val lvl = if (uuid == MIBAND_BATT) (if (v.size > 1) v[1].toInt() and 0xFF else -1) else v[0].toInt() and 0xFF
        if (lvl in 0..100) {
            gattSourced.add(addr)
            val changed = levels.put(addr, lvl) != lvl
            if (changed) WidgetRefresh.redraw(ctx)
        }
    }
}
