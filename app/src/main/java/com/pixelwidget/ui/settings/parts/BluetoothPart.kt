package com.pixelwidget.ui.settings.parts

import android.Manifest
import android.os.Build
import android.widget.LinearLayout
import com.pixelwidget.data.device.BtBattery

/** Baterie urządzeń Bluetooth. */
class BluetoothPart(host: SettingsHost) : SettingsPart(host) {
    fun bluetoothSection(root: LinearLayout) {
        if (host.kind?.blocks == true) root.addView(header("Baterie Bluetooth"))
        if (!BtBattery.allowed(a)) {
            root.addView(button("Zezwól na „Urządzenia w pobliżu” (słuchawki, zegarek)") {
                if (Build.VERSION.SDK_INT >= 31) ask(Manifest.permission.BLUETOOTH_CONNECT, SettingsHost.REQ_BT)
            })
        } else {
            val d = BtBattery.devices(a)
            root.addView(note(if (d.isEmpty()) "Brak połączonych urządzeń Bluetooth." else d.joinToString("\n") { "${it.name}: " + if (it.level >= 0) "${it.level}%" else "bateria nieznana" }))
        }
        root.addView(note("Słuchawki zwykle podają baterię. Zegarki zależnie od modelu (Wear OS tak; opaski Xiaomi/Amazfit przez swoje aplikacje zwykle nie)."))
    }
}
