package com.pixelwidget.ui.mochi

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.ui.mochi.games.Arkanoid
import com.pixelwidget.ui.mochi.games.GameScores
import com.pixelwidget.ui.mochi.games.GameView
import com.pixelwidget.ui.mochi.games.Pong

/**
 * Gry w pokoju Mochi, w stylu retro (piksele):
 *  - Pong: sam (Ty na dole, komputer na górze) albo we dwoje na poziomym ekranie — każdy steruje tylko w swoim pasie
 *    (lewa część ekranu = lewy gracz, prawa = prawy; środek nic nie robi), krótkie mecze do 5 punktów;
 *  - Arkanoid: Mochi nosi deskę, piłka zbija klocki, spadają bonusy (3 piłki, szersza deska, wolniej, życie), 3 życia, rekord.
 */
class MochiGamesActivity : Activity() {
    private lateinit var ui: Ui
    private var game: GameView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        try { window.statusBarColor = Color.parseColor("#120D1A"); window.navigationBarColor = Color.parseColor("#120D1A") } catch (_: Throwable) {}
        val g = intent.getStringExtra("game")
        if (g != null) start(g) else menu()
    }

    private fun menu() {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        game?.stop(); game = null
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(18), ui.dp(22), ui.dp(18), ui.dp(24)); setBackgroundColor(Color.parseColor("#120D1A")) }
        root.addView(ui.title("Gry z Mochi"))
        root.addView(ui.hint("Krótkie partie w stylu retro."), ui.lp(4))
        val (w, l) = GameScores.wins(this)
        fun card(icon: String, title: String, sub: String, f: () -> Unit) = root.addView(ui.row(icon, title, sub, "▶", f), ui.lp(10))
        card("🏓", "Pong — sam", "Ty na dole, komputer na górze · do 5 pkt" + if (w + l > 0) " · wygrane $w : $l" else "") { start("pong1") }
        card("👥", "Pong — we dwoje", "Ekran poziomo: Ty po prawej, druga osoba po lewej · każdy steruje tylko w swoim pasie") { start("pong2") }
        card("🧱", "Arkanoid", "Mochi nosi deskę · bonusy · 3 życia · rekord: ${GameScores.best(this, "arkanoid")}") { start("arkanoid") }
        root.addView(ui.hint("Sterowanie: przesuwaj palcem. W Arkanoidzie dotknij, żeby wypuścić piłkę."), ui.lp(16))
        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#120D1A")); addView(root) })
    }

    private fun start(g: String) {
        requestedOrientation = if (g == "pong2") ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val v = GameView(this, when (g) { "arkanoid" -> Arkanoid(this); "pong2" -> Pong(this, duo = true); else -> Pong(this, duo = false) })
        game = v
        val frame = FrameLayout(this)
        frame.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(frame)
        v.start()
    }

    override fun onPause() { super.onPause(); game?.paused = true; game?.stop() }
    override fun onResume() { super.onResume(); game?.start() }

    @Deprecated("API 33+ też obsługuje")
    override fun onBackPressed() {
        if (game != null && intent.getStringExtra("game") == null) menu() else @Suppress("DEPRECATION") super.onBackPressed()
    }
}
