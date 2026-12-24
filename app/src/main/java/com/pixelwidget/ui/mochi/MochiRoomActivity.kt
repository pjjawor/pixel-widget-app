package com.pixelwidget.ui.mochi

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.pixelwidget.nav.Screen
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.ui.kit.WardrobeDialog
import com.pixelwidget.ui.mochi.room.RoomView
import com.pixelwidget.widget.Updater
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Pokój Mochi: pełna fizyka w 60 klatkach na sekundę.
 *  - grawitacja z akcelerometru: przechyl telefon, a Mochi spadnie na ścianę, sufit albo podłogę,
 *  - złap Mochi palcem i rzuć nim albo potrząśnij telefonem — dla Mochi to frajda („jupi!”, „nyaha!”),
 *    przy mocnych odbiciach telefon lekko wibruje; kilka odbić z rzędu = COMBO, a od 4 — TURBO:
 *    Mochi przez chwilę sama skacze po ścianach i robi salta (jak w Icy Tower), w tle serduszka/gwiazdki
 *    i światła w kolorze motywu,
 *  - dotknięcie = głaskanie, bardzo długie trzęsienie = wesołe zawroty głowy,
 *  - piłka do zabawy (Mochi ją goni i kopie), jedzenie do miski, światło (Mochi śpi po ciemku).
 */
class MochiRoomActivity : Activity(), SensorEventListener {
    private lateinit var room: RoomView
    private val world get() = room.world
    private var sm: SensorManager? = null
    private val shakes = ArrayList<Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = Ui(this)
        room = RoomView(this)
        val bar = ui.hbox().apply { setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(10)) }
        fun action(icon: String, name: String, run: () -> Unit) = bar.addView(ui.vbox().apply {
            background = ui.touchBg(Ui.CARD2, 14); minimumHeight = ui.dp(60); gravity = android.view.Gravity.CENTER
            contentDescription = name
            fun line(s: String, size: Float) = addView(ui.text(s, size, lines = 1).apply { textAlignment = TextView.TEXT_ALIGNMENT_CENTER })
            line(icon, 20f); line(name, 12f)
            setOnClickListener { ui.tick(it); run() }
        }, ui.weight().apply { leftMargin = ui.dp(3); rightMargin = ui.dp(3) })
        action("⚽", "Piłka") { world.spawnBall() }
        action("🍙", "Jedzenie") { world.food() }
        action("💡", "Światło") { world.night = !world.night }
        action("🎀", "Ubranka") { WardrobeDialog(this) { room.reloadLook() }.show() }
        action("🎮", "Gry") { startActivity(Screen.MOCHI_GAMES.intent(this)) }
        setContentView(ui.vbox().apply {
            setBackgroundColor(Ui.BG)
            addView(room, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(bar)
        })
        sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    }

    override fun onResume() {
        super.onResume()
        sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        room.start()
    }

    override fun onPause() {
        sm?.unregisterListener(this)
        room.stop()
        Updater.updateAll(this)
        super.onPause()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val (ax, ay, az) = e.values
        // wygładzona grawitacja w płaszczyźnie ekranu (x w prawo, y w dół)
        world.gx = world.gx * 0.8f + (-ax / G) * 0.2f
        world.gy = world.gy * 0.8f + (ay / G) * 0.2f
        val extra = abs(sqrt(ax * ax + ay * ay + az * az) - G)
        if (extra > 11f) {
            val now = System.currentTimeMillis()
            shakes.add(now)
            shakes.removeAll { now - it > 900 }
            if (shakes.size >= 4) { world.party(); shakes.clear() }
            world.jolt(-ax * 6f, ay * 6f, extra)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private companion object { const val G = 9.81f }
}
