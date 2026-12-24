package com.pixelwidget.ui.mochi

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.pixelwidget.core.Colors
import com.pixelwidget.data.settings.Config
import com.pixelwidget.domain.mochi.Pose
import com.pixelwidget.ui.kit.Ui
import com.pixelwidget.widget.render.MochiArt
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/** Rekordy gier Mochi. */
object GameScores {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pixelwidget_games", Context.MODE_PRIVATE)
    fun best(ctx: Context, game: String) = p(ctx).getInt("best_$game", 0)
    /** Zapisuje wynik; true = nowy rekord. */
    fun submit(ctx: Context, game: String, score: Int): Boolean {
        if (score <= best(ctx, game)) return false
        p(ctx).edit().putInt("best_$game", score).apply(); return true
    }
    fun wins(ctx: Context) = p(ctx).getInt("pong_wins", 0) to p(ctx).getInt("pong_losses", 0)
    fun pongResult(ctx: Context, won: Boolean) {
        val k = if (won) "pong_wins" else "pong_losses"
        p(ctx).edit().putInt(k, p(ctx).getInt(k, 0) + 1).apply()
    }
}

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
        val v = GameView(this, g)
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

    // ---------- silnik gry ----------

    inner class GameView(ctx: Context, val kind: String) : View(ctx), Choreographer.FrameCallback {
        private var LW = 96
        private var LH = 160
        private var k = 4f
        private var buf: Bitmap? = null
        private var running = false
        private var last = 0L
        var paused = false
        private val p = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
        private val tp = Paint().apply { isAntiAlias = true; color = Color.WHITE; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); textAlign = Paint.Align.CENTER }
        private val cfg = Config.load(ctx)
        private val me = MochiArt.colors(cfg)
        // druga postać: inna sierść (różowa z kokardką), żeby było widać, kto jest kim
        private val other = MochiArt.Colors(me.out, MochiArt.furColor(if (MochiArt.fur == "pink") "mint" else "pink"), me.pink, 0xFF7AE0B8.toInt(), me.eye, me.blanket)
        private val rnd = Random(System.nanoTime())
        private var t = 0
        private var msg: String? = null
        private var msgUntil = 0L
        private var over = false

        // piłki: x, y, vx, vy
        private val balls = ArrayList<FloatArray>()

        // ----- Pong -----
        private var pA = 0f   // pozycja gracza A (dół / prawy) — środek deski
        private var pB = 0f   // gracz B (góra / lewy)
        private val padLen = 18f
        private var scoreA = 0
        private var scoreB = 0
        private var serveAt = 0L
        private var serveDir = 1f
        private val toWin = 5

        // ----- Arkanoid -----
        private var board = 0f
        private var boardW = 20f

        // ---- rosnąca trudność ----
        // Krzywa wykładnicza z sufitem: każdy „stopień” to stały procent szybciej (+6–7%), więc zmiana jest
        // odczuwalna, ale łagodna; sufit nie pozwala zrobić gry niegrywalnej. Po straconym życiu stopień spada
        // (krótka ulga). Arkanoid: stopień co 8 zbitych klocków. Pong: stopień co punkt + przyspieszanie w wymianie.
        private var arkTier = 0
        private var arkBroken = 0
        private val arkBase = 66f
        private fun arkSpeed() = arkBase * min(2.2f, Math.pow(1.065, arkTier.toDouble()).toFloat())
        private fun pongTier() = scoreA + scoreB
        private fun pongServe() = 55f * min(1.7f, Math.pow(1.07, pongTier().toDouble()).toFloat())
        private fun pongCap() = 150f * min(1.35f, Math.pow(1.04, pongTier().toDouble()).toFloat())
        private var speedFlashUntil = 0L

        /** Przeskalowanie prędkości wszystkich piłek do docelowej (bez zmiany kierunku). */
        private fun rescaleBalls(target: Float) {
            for (b in balls) {
                val sp = sqrt(b[2] * b[2] + b[3] * b[3])
                if (sp > 1f) { b[2] *= target / sp; b[3] *= target / sp }
            }
        }
        private var wideUntil = 0L
        private var slowUntil = 0L
        private var lives = 3
        private var score = 0
        private var level = 1
        private var stuck = true
        private val bricks = ArrayList<IntArray>()   // x, y, w, h, hp, color
        private val drops = ArrayList<FloatArray>()  // x, y, type
        private var recordShown = false

        // dotyk: wskaźnik → strefa (0 = A/prawy/dół, 1 = B/lewy, -1 = nic)
        private val zone = HashMap<Int, Int>()

        fun start() {
            if (running) return
            // testy (Robolectric): zegar stoi, a pętla klatek bez opóźnienia kręciłaby się bez końca
            if (android.os.Build.FINGERPRINT == "robolectric") return
            running = true; last = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }
        fun stop() { running = false }

        private val landscape get() = kind == "pong2"

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            if (w <= 0 || h <= 0) return
            if (landscape) { LH = 96; k = h / LH.toFloat(); LW = (w / k).toInt() }
            else { LW = 96; k = w / LW.toFloat(); LH = (h / k).toInt() }
            buf = Bitmap.createBitmap(LW, LH, Bitmap.Config.ARGB_8888)
            reset()
        }

        private fun reset() {
            balls.clear(); over = false; recordShown = false
            if (kind == "arkanoid") {
                board = LW / 2f; lives = 3; score = 0; level = 1; arkTier = 0; arkBroken = 0; buildLevel(); newBall()
            } else {
                pA = (if (landscape) LH else LW) / 2f; pB = pA; scoreA = 0; scoreB = 0
                serve(if (rnd.nextBoolean()) 1f else -1f)
            }
        }

        private fun say(s: String, ms: Long = 1400) { msg = s; msgUntil = System.currentTimeMillis() + ms }

        override fun doFrame(now: Long) {
            if (!running) return
            val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
            last = now
            if (!paused && !over && buf != null) {
                // kilka kroków fizyki na klatkę — szybka piłka nie przeskakuje przez deskę
                val n = 3
                repeat(n) { if (kind == "arkanoid") stepArk(dt / n) else stepPong(dt / n) }
            }
            t = ((System.currentTimeMillis() / 160) % 4).toInt()
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }

        // ================= Pong =================

        private fun serve(dir: Float) {
            balls.clear()
            serveDir = dir
            serveAt = System.currentTimeMillis() + 900
            val len = if (landscape) LW else LH
            val wid = if (landscape) LH else LW
            balls.add(floatArrayOf(if (landscape) len / 2f else wid / 2f, if (landscape) wid / 2f else len / 2f, 0f, 0f))
        }

        /** Oś „wzdłuż boiska”: w pionie y, w poziomie x. Gracz A: dół / prawy. */
        private fun stepPong(dt: Float) {
            val b = balls.firstOrNull() ?: return
            val along = if (landscape) LW.toFloat() else LH.toFloat()
            val across = if (landscape) LH.toFloat() else LW.toFloat()
            if (b[2] == 0f && b[3] == 0f) {
                if (System.currentTimeMillis() < serveAt) return
                val sp = pongServe()
                val ang = (rnd.nextFloat() - 0.5f) * 0.9f
                if (landscape) { b[2] = sp * serveDir; b[3] = sp * ang } else { b[3] = sp * serveDir; b[2] = sp * ang }
            }
            // komputer (solo): goni przewidywane miejsce, z ograniczoną szybkością i odrobiną błędu
            if (kind == "pong1") {
                val target = if (b[3] < 0) b[0] + (rnd.nextFloat() - 0.5f) * 4f else across / 2f
                // komputer też przyspiesza z każdym punktem (łagodnie, z sufitem — da się wygrać)
                val maxV = min(88f, 42f * Math.pow(1.07, pongTier().toDouble()).toFloat() + scoreA * 3f)
                pB += (target - pB).coerceIn(-maxV * dt, maxV * dt)
            }
            pA = pA.coerceIn(padLen / 2, across - padLen / 2); pB = pB.coerceIn(padLen / 2, across - padLen / 2)
            b[0] += b[2] * dt; b[1] += b[3] * dt
            // ściany boczne
            val (pos, vel) = if (landscape) 1 to 3 else 0 to 2
            if (b[pos] < 2f) { b[pos] = 2f; b[vel] = abs(b[vel]) }
            if (b[pos] > across - 2f) { b[pos] = across - 2f; b[vel] = -abs(b[vel]) }
            val a = if (landscape) b[0] else b[1]
            val va = if (landscape) b[2] else b[3]
            val c = if (landscape) b[1] else b[0]
            val lineA = along - 26f   // deska gracza A (nad Mochi)
            val lineB = 26f
            fun bounce(padCenter: Float, toward: Float) {
                val off = ((c - padCenter) / (padLen / 2)).coerceIn(-1f, 1f)
                val speed = min(pongCap(), sqrt(b[2] * b[2] + b[3] * b[3]) * 1.06f + 2f)
                val vAlong = speed * 0.85f * toward
                val vAcross = speed * 0.75f * off
                if (landscape) { b[2] = vAlong; b[3] = vAcross } else { b[3] = vAlong; b[2] = vAcross }
            }
            if (va > 0 && a >= lineA - 1.5f && a <= lineA + 3f && abs(c - pA) <= padLen / 2 + 2f) { bounce(pA, -1f); if (landscape) b[0] = lineA - 2f else b[1] = lineA - 2f }
            if (va < 0 && a <= lineB + 1.5f && a >= lineB - 3f && abs(c - pB) <= padLen / 2 + 2f) { bounce(pB, 1f); if (landscape) b[0] = lineB + 2f else b[1] = lineB + 2f }
            if (a > along + 4f) point(false)
            if (a < -4f) point(true)
        }

        private fun point(forA: Boolean) {
            if (forA) scoreA++ else scoreB++
            val names = if (landscape) ("Prawy" to "Lewy") else ("Ty" to "Komputer")
            if (scoreA >= toWin || scoreB >= toWin) {
                over = true
                val aWon = scoreA > scoreB
                if (kind == "pong1") GameScores.pongResult(context, aWon)
                say((if (aWon) names.first else names.second) + " wygrywa! · dotknij", 60_000)
                return
            }
            say((if (forA) "Punkt: ${names.first}!" else "Punkt: ${names.second}!") + " · szybciej ⚡", 1000)
            speedFlashUntil = System.currentTimeMillis() + 900
            serve(if (forA) -1f else 1f)
        }

        // ================= Arkanoid =================

        private fun buildLevel() {
            bricks.clear(); drops.clear()
            val cols = 8
            val bw = (LW - 4) / cols
            val rows = min(8, 4 + level)
            val palette = intArrayOf(0xFFFF5FA2.toInt(), 0xFFFFB45A.toInt(), 0xFFFFE066.toInt(), 0xFF7AE0B8.toInt(), 0xFF7AA7FF.toInt(), 0xFFB98BFF.toInt(), cfg.accentColor, 0xFFFF8F8F.toInt())
            for (r in 0 until rows) for (c in 0 until cols) {
                // kolejne poziomy: wzory z dziurami i twardsze klocki
                if (level % 3 == 2 && (r + c) % 4 == 0) continue
                if (level % 3 == 0 && c in 3..4 && r % 2 == 0) continue
                val hp = if (level >= 3 && r == 0) 2 else 1
                bricks += intArrayOf((LW - cols * bw) / 2 + c * bw, 14 + r * 6, bw - 1, 5, hp, palette[r % palette.size])
            }
        }

        private fun newBall() {
            stuck = true
            balls.clear()
            balls.add(floatArrayOf(board, LH - 30f, 0f, 0f))
        }

        private fun launch() {
            if (!stuck) return
            stuck = false
            val b = balls.firstOrNull() ?: return
            val sp = arkSpeed()
            b[2] = sp * (if (rnd.nextBoolean()) 0.5f else -0.5f); b[3] = -sp * 0.85f
        }

        private fun stepArk(dt: Float) {
            val now = System.currentTimeMillis()
            val bw = if (now < wideUntil) 32f else boardW
            board = board.coerceIn(bw / 2 + 1, LW - bw / 2 - 1)
            val by = LH - 28f   // deska nad głową Mochi
            if (stuck) { balls.firstOrNull()?.let { it[0] = board; it[1] = by - 3f }; return }
            val slow = if (now < slowUntil) 0.65f else 1f
            val it = balls.iterator()
            while (it.hasNext()) {
                val b = it.next()
                b[0] += b[2] * dt * slow; b[1] += b[3] * dt * slow
                if (b[0] < 2f) { b[0] = 2f; b[2] = abs(b[2]) }
                if (b[0] > LW - 2f) { b[0] = LW - 2f; b[2] = -abs(b[2]) }
                if (b[1] < 10f) { b[1] = 10f; b[3] = abs(b[3]) }
                // deska: kąt odbicia zależy od miejsca trafienia
                if (b[3] > 0 && b[1] >= by - 2f && b[1] <= by + 2f && abs(b[0] - board) <= bw / 2 + 1.5f) {
                    val off = ((b[0] - board) / (bw / 2)).coerceIn(-1f, 1f)
                    val sp = arkSpeed()
                    b[2] = sp * 0.8f * off; b[3] = -sqrt(max(400f, sp * sp - b[2] * b[2]))
                    b[1] = by - 2.5f
                }
                // klocki
                for (i in bricks.indices.reversed()) {
                    val k0 = bricks[i]
                    if (b[0] + 1 < k0[0] || b[0] - 1 > k0[0] + k0[2] || b[1] + 1 < k0[1] || b[1] - 1 > k0[1] + k0[3]) continue
                    // z której strony uderzyła: mniejsze zagłębienie decyduje
                    val dx = min(abs(b[0] - k0[0]), abs(b[0] - (k0[0] + k0[2])))
                    val dy = min(abs(b[1] - k0[1]), abs(b[1] - (k0[1] + k0[3])))
                    if (dx < dy) b[2] = -b[2] else b[3] = -b[3]
                    k0[4]--
                    if (k0[4] <= 0) {
                        bricks.removeAt(i); score += 10 * level + 2 * arkTier
                        arkBroken++
                        if (arkBroken % 8 == 0 && arkSpeed() < arkBase * 2.2f) {
                            arkTier++; rescaleBalls(arkSpeed())
                            speedFlashUntil = now + 900
                            if (msgUntil < now) say("Szybciej! ⚡", 800)
                        }
                        if (rnd.nextInt(100) < 14) drops += floatArrayOf(k0[0] + k0[2] / 2f, k0[1].toFloat(), rnd.nextInt(4).toFloat())
                    } else score += 2
                    break
                }
                if (b[1] > LH + 4f) it.remove()
            }
            // bonusy
            val di = drops.iterator()
            while (di.hasNext()) {
                val d = di.next()
                d[1] += 28f * dt
                if (d[1] >= by - 3f && d[1] <= by + 3f && abs(d[0] - board) <= bw / 2 + 2f) {
                    when (d[2].toInt()) {
                        0 -> { val src = balls.firstOrNull(); if (src != null) repeat(2) { n -> balls.add(floatArrayOf(src[0], src[1], src[2] * (if (n == 0) -1f else 0.6f) + 10f, -abs(src[3]))) }; say("× 3 piłki!") }
                        1 -> { wideUntil = System.currentTimeMillis() + 15_000; say("szeroka deska!") }
                        2 -> { slowUntil = System.currentTimeMillis() + 12_000; say("wolniej…") }
                        else -> { lives = min(5, lives + 1); say("+1 życie ♥") }
                    }
                    di.remove()
                } else if (d[1] > LH) di.remove()
            }
            if (balls.isEmpty()) {
                lives--
                if (lives <= 0) {
                    over = true
                    val rec = GameScores.submit(context, "arkanoid", score)
                    recordShown = rec
                    say(if (rec) "NOWY REKORD: $score! · dotknij" else "Koniec gry · $score pkt · dotknij", 60_000)
                } else {
                    // ulga po straconym życiu: o stopień wolniej
                    if (arkTier > 0) arkTier--
                    say("Zostało żyć: $lives"); newBall()
                }
            }
            if (bricks.isEmpty() && !over) { level++; say("Poziom $level!"); buildLevel(); newBall() }
        }

        // ================= rysowanie =================

        private fun f(cv: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) { p.color = color; cv.drawRect(x, y, x + w, y + h, p) }

        private fun mochi(cv: Canvas, x: Int, by: Int, col: MochiArt.Colors, upsideDown: Boolean, happy: Boolean, bow: Boolean) {
            val pose = Pose().apply { arms = "both_up"; eyes = if (happy) "happy" else "open"; mouth = if (happy) "open" else "w"; this.bow = bow; dy = if (t % 2 == 0) 0 else 1 }
            if (upsideDown) { cv.save(); cv.rotate(180f, x.toFloat(), by - 10f); MochiArt.draw(cv, x, by, t, pose, col); cv.restore() }
            else MochiArt.draw(cv, x, by, t, pose, col)
        }

        private fun ballPx(cv: Canvas, x: Float, y: Float) {
            f(cv, x - 1.5f, y - 2f, 3f, 4f, 0xFFFFFFFF.toInt()); f(cv, x - 2f, y - 1.5f, 4f, 3f, 0xFFFFFFFF.toInt())
            f(cv, x - 0.5f, y - 1.5f, 1f, 1f, 0xFFFF5FA2.toInt())
        }

        override fun onDraw(c: Canvas) {
            val b = buf ?: return
            val cv = Canvas(b)
            cv.drawColor(0xFF120D1A.toInt())
            // siatka w tle (retro)
            p.color = 0xFF1C1428.toInt()
            var gx = 0; while (gx < LW) { cv.drawRect(gx.toFloat(), 0f, gx + 1f, LH.toFloat(), p); gx += 8 }
            var gy = 0; while (gy < LH) { cv.drawRect(0f, gy.toFloat(), LW.toFloat(), gy + 1f, p); gy += 8 }
            val now = System.currentTimeMillis()
            // krótki błysk w kolorze motywu, gdy gra przyspiesza
            if (now < speedFlashUntil) { p.color = (cfg.accentColor and 0x00FFFFFF) or (((speedFlashUntil - now) * 60 / 900).toInt().coerceIn(0, 255) shl 24); cv.drawRect(0f, 0f, LW.toFloat(), LH.toFloat(), p) }
            if (kind == "arkanoid") {
                for (k0 in bricks) { f(cv, k0[0].toFloat(), k0[1].toFloat(), k0[2].toFloat(), k0[3].toFloat(), k0[5]); if (k0[4] > 1) f(cv, k0[0] + 1f, k0[1] + 1f, k0[2] - 2f, 1f, 0xFFFFFFFF.toInt()) else f(cv, k0[0].toFloat(), k0[1] + k0[3] - 1f, k0[2].toFloat(), 1f, 0x55000000) }
                for (d in drops) {
                    val col = intArrayOf(0xFFFF5FA2.toInt(), 0xFF7AA7FF.toInt(), 0xFF7AE0B8.toInt(), 0xFFFF6B6B.toInt())[d[2].toInt()]
                    f(cv, d[0] - 3f, d[1] - 2f, 6f, 4f, col); f(cv, d[0] - 1f, d[1] - 1f, 2f, 2f, 0xFFFFFFFF.toInt())
                }
                val bw = if (now < wideUntil) 32f else boardW
                val by = LH - 28f
                f(cv, board - bw / 2, by, bw, 2f, 0xFFC9A06A.toInt()); f(cv, board - bw / 2, by + 2f, bw, 1f, 0xFF7A5A3A.toInt())
                mochi(cv, board.toInt(), LH - 6, me, false, now < msgUntil && msg?.contains("!") == true, false)
                for (bl in balls) ballPx(cv, bl[0], bl[1])
            } else if (!landscape) {
                // deski + Mochi: Ty na dole, komputer (inna sierść, do góry nogami) na górze
                f(cv, pA - padLen / 2, LH - 26f, padLen, 2f, 0xFFC9A06A.toInt())
                f(cv, pB - padLen / 2, 24f, padLen, 2f, 0xFFC9A06A.toInt())
                mochi(cv, pA.toInt(), LH - 4, me, false, false, false)
                mochi(cv, pB.toInt(), 4 + 20, other, true, false, true)
                for (i in 0 until LW step 6) f(cv, i.toFloat(), LH / 2f, 3f, 1f, 0xFF3A2C4F.toInt())
                for (bl in balls) ballPx(cv, bl[0], bl[1])
            } else {
                // poziomo: deski pionowe, Mochi stoją obok (prawy = Ty, lewy = druga osoba z kokardką)
                f(cv, LW - 26f, pA - padLen / 2, 2f, padLen, 0xFFC9A06A.toInt())
                f(cv, 24f, pB - padLen / 2, 2f, padLen, 0xFFC9A06A.toInt())
                cv.save(); cv.rotate(-90f, LW - 12f, pA); MochiArt.draw(cv, (LW - 12f).toInt(), (pA + 10).toInt(), t, Pose().apply { arms = "both_up" }, me); cv.restore()
                cv.save(); cv.rotate(90f, 12f, pB); MochiArt.draw(cv, 12, (pB + 10).toInt(), t, Pose().apply { arms = "both_up"; bow = true }, other); cv.restore()
                for (i in 0 until LH step 6) f(cv, LW / 2f, i.toFloat(), 1f, 3f, 0xFF3A2C4F.toInt())
                // pasy sterowania (lewa i prawa część), środek bez dotyku
                p.color = 0x14FFFFFF; cv.drawRect(0f, 0f, LW * 0.38f, LH.toFloat(), p); cv.drawRect(LW * 0.62f, 0f, LW.toFloat(), LH.toFloat(), p)
                for (bl in balls) ballPx(cv, bl[0], bl[1])
            }
            c.drawBitmap(b, null, RectF(0f, 0f, LW * k, LH * k), p)
            // wynik i komunikaty w pełnej rozdzielczości
            val d = resources.displayMetrics.density
            tp.textSize = 20f * d
            tp.color = Color.WHITE
            when {
                kind == "arkanoid" -> {
                    tp.textAlign = Paint.Align.LEFT; c.drawText("♥".repeat(max(0, lives)), 10f * d, 26f * d, tp.apply { color = 0xFFFF6B8A.toInt() })
                    tp.textAlign = Paint.Align.RIGHT; tp.color = Color.WHITE; c.drawText("$score", width - 10f * d, 26f * d, tp)
                    tp.textAlign = Paint.Align.CENTER; tp.textSize = 13f * d; tp.color = 0xFFB8A9CC.toInt()
                    c.drawText("poz. $level · ⚡×${"%.1f".format(arkSpeed() / arkBase)} · rekord ${max(GameScores.best(context, "arkanoid"), if (over) score else 0)}", width / 2f, 24f * d, tp)
                    if (stuck && !over) { tp.textSize = 15f * d; tp.color = Color.WHITE; c.drawText("dotknij, żeby wypuścić piłkę", width / 2f, height * 0.62f, tp) }
                }
                !landscape -> {
                    tp.textAlign = Paint.Align.LEFT
                    c.drawText("$scoreB", 10f * d, height / 2f - 10f * d, tp.apply { color = 0xFFFFB3D1.toInt() })
                    c.drawText("$scoreA", 10f * d, height / 2f + 28f * d, tp.apply { color = Color.WHITE })
                    tp.textAlign = Paint.Align.CENTER
                }
                else -> {
                    tp.textAlign = Paint.Align.CENTER
                    c.drawText("$scoreB   :   $scoreA", width / 2f, 28f * d, tp)
                }
            }
            val m = if (now < msgUntil) msg else null
            if (m != null) {
                tp.textAlign = Paint.Align.CENTER; tp.textSize = 18f * d
                val w = tp.measureText(m) + 30f * d
                val h = 40f * d
                val bg = Paint().apply { color = 0xE0221833.toInt(); isAntiAlias = true }
                c.drawRoundRect(RectF(width / 2f - w / 2, height * 0.42f - h / 2, width / 2f + w / 2, height * 0.42f + h / 2), 14f * d, 14f * d, bg)
                tp.color = Color.WHITE
                c.drawText(m, width / 2f, height * 0.42f + tp.textSize * 0.35f, tp)
            }
        }

        // ================= dotyk =================

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val idx = e.actionIndex
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (over) { reset(); return true }
                    val x = e.getX(idx) / k
                    // strefa wybierana przy dotknięciu — palec nie „przejmie” deski drugiej osoby, nawet gdy zjedzie na środek
                    zone[e.getPointerId(idx)] = when {
                        !landscape -> 0
                        x > LW * 0.62f -> 0
                        x < LW * 0.38f -> 1
                        else -> -1
                    }
                    if (kind == "arkanoid") launch()
                    move(e)
                }
                MotionEvent.ACTION_MOVE -> move(e)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> zone.remove(e.getPointerId(idx))
            }
            return true
        }

        private fun move(e: MotionEvent) {
            for (i in 0 until e.pointerCount) {
                val z = zone[e.getPointerId(i)] ?: continue
                val x = e.getX(i) / k
                val y = e.getY(i) / k
                when {
                    kind == "arkanoid" -> board = x
                    !landscape -> if (z == 0) pA = x   // solo: cała szerokość steruje Twoją deską
                    z == 0 -> pA = y
                    z == 1 -> pB = y
                }
            }
        }
    }
}
