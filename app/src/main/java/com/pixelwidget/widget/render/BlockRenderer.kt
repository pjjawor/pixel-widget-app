package com.pixelwidget.widget.render

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import com.pixelwidget.core.Colors
import com.pixelwidget.core.Format
import com.pixelwidget.core.GeoFix
import com.pixelwidget.data.Snapshot
import com.pixelwidget.data.calendar.Calendars
import com.pixelwidget.data.calendar.Ev
import com.pixelwidget.data.device.BtBattery
import com.pixelwidget.data.news.NewsItem
import com.pixelwidget.data.news.NewsRepository
import com.pixelwidget.data.settings.Block
import com.pixelwidget.data.settings.BlockType
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.Layouts
import com.pixelwidget.data.settings.TalkPrefs
import com.pixelwidget.data.settings.TapAction
import com.pixelwidget.data.tasks.TaskRepo
import com.pixelwidget.data.transit.Planner
import com.pixelwidget.data.transit.Ztm
import com.pixelwidget.data.weather.WeatherCodes
import com.pixelwidget.data.weather.WeatherRepo
import com.pixelwidget.domain.Today
import com.pixelwidget.domain.WeatherFacts
import com.pixelwidget.domain.mochi.MochiBrain
import com.pixelwidget.domain.mochi.MochiScene
import com.pixelwidget.domain.mochi.MochiState
import com.pixelwidget.domain.mochi.MochiTalk
import com.pixelwidget.domain.mochi.Talk
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Nav
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.Actions
import com.pixelwidget.widget.tiles.Tile
import com.pixelwidget.widget.tiles.Tiles
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Co robi dotknięcie jednej komórki siatki (32 strefy w układzie widgetu). */
typealias CellFn = (ctx: Context, widgetId: Int, slot: Int) -> PendingIntent?

class BlockOut(
    val bitmap: Bitmap,
    val clock: ClockPlacement?,
    /** prostokąt pokoju Mochi w pikselach bitmapy (null = brak Mochi) */
    val mochiRect: RectF?,
    val frames: List<Bitmap>,
    val intervalMs: Int,
    val cells: Array<CellFn?>,
    val scene: MochiScene?,
    /** dokładne strefy dotyku (piksele bitmapy) zbudowane z kratek siatki */
    val zones: List<Pair<RectF, CellFn>> = emptyList(),
    /** do testów: napisy przycięte do swojego klocka */
    val overflow: List<String> = emptyList(),
)

/** Rysuje widget złożony z klocków. Każdy klocek dostaje swój prostokąt i komórki dotyku. */
object BlockRenderer {
    private val pl = Format.PL

    // ---------- akcje komórek ----------
    private fun act(i: () -> Intent?): CellFn = { ctx, id, slot -> i()?.let { Actions.activity(ctx, it, id, slot) } }
    private fun bc(what: String, arg: String = ""): CellFn = { ctx, id, slot -> Actions.broadcast(ctx, what, id, slot, arg) }
    private fun cfgAction(a: String): CellFn = { ctx, id, slot -> Actions.pending(ctx, a, id, slot) }

    fun render(
        ctx: Context, cfg: Config, snap: Snapshot, blocks: List<Block>, widgetId: Int,
        wPx: Int, hPx: Int, density: Float, nativeClock: Boolean, mochiInBitmap: Boolean,
    ): BlockOut {
        val g = Px(ctx, cfg, wPx, hPx, density)
        g.background()
        // siatka dotyku (kratki 8×16 na całej powierzchni)
        val cw = g.W / Layouts.COLS
        val ch = g.H / Layouts.ROWS
        // wygląd: równe odstępy między kartami i od brzegu widgetu (z ramką motywu)
        val gut = max(if (g.pixel) 3f else 1f, g.dp(6f))
        val frame = if (cfg.bgAlpha > 0) (if (g.pixel) 1f else max(1f, g.dp(1f))) else 0f
        val m = gut + frame
        val vcw = (g.W - 2 * m + gut) / Layouts.COLS
        val vch = (g.H - 2 * m + gut) / Layouts.ROWS
        val cells = arrayOfNulls<CellFn>(Layouts.COLS * Layouts.ROWS)
        fun setCells(b: Block, f: CellFn) { for (r in b.y until b.y + b.h) for (c in b.x until b.x + b.w) cells[r * Layouts.COLS + c] = f }
        fun setCell(c: Int, r: Int, f: CellFn) { if (c in 0 until Layouts.COLS && r in 0 until Layouts.ROWS) cells[r * Layouts.COLS + c] = f }

        var clock: ClockPlacement? = null
        var clockDone = false
        var mochiRect: RectF? = null
        var scene: MochiScene? = null
        val single = blocks.size == 1
        var tilesUsed = 0
        for (b in blocks.sortedBy { it.y * 10 + it.x }) {
            // prostokąt klocka (logiczny) i wnętrze
            val bx = m + b.x * vcw
            val by = m + b.y * vch
            val bw = b.w * vcw - gut
            val bh = b.h * vch - gut
            // margines wewnętrzny: stały (10 dp), mniejszy tylko w bardzo małych klockach, zawsze ponad ramką karty
            val pad = max(if (g.pixel) 3f else g.dp(5f), min(g.dp(10f), min(bw, bh) * 0.14f))
            val ix = bx + pad
            val iy = by + pad
            val iw = bw - 2 * pad
            val ih = bh - 2 * pad
            val carded = !(single && cfg.bgAlpha > 0) && b.type != BlockType.CLOCK && b.type != BlockType.TILES
            if (carded) g.blockCard(bx, by, bw, bh)
            // wszystko, co klocek narysuje, zostaje w jego karcie
            g.beginBlock(b.type.name, bx, by, bw, bh)
            when (b.type) {
                BlockType.CLOCK -> {
                    val p = clockBlock(g, cfg, snap, ix, iy, iw, ih, nativeClock && !clockDone)
                    if (!clockDone) { clock = p; clockDone = true }
                    setCells(b, cfgAction(cfg.tapClock))
                }
                BlockType.MOCHI -> {
                    room(g, cfg, snap, bx, by, bw, bh)
                    mochiRect = RectF(bx * g.scale, by * g.scale, (bx + bw) * g.scale, (by + bh) * g.scale)
                    setCells(b, bc(TapAction.PET))
                    setCell(b.x + b.w - 1, b.y + b.h - 1, bc("feed"))
                    if (b.w >= 2 * Layouts.FINE) setCell(b.x, b.y + b.h - 1, act { Screen.MOCHI_ROOM.intent(ctx) })
                }
                BlockType.DATE -> { dateBlock(g, cfg, snap, bx, by, bw, bh); setCells(b, act { Calendars.todayIntent() }) }
                BlockType.WEATHER_NOW -> { weatherNow(g, cfg, snap, ix, iy, iw, ih, rainElsewhere = blocks.any { it.type == BlockType.RAIN }); setCells(b, cfgAction(cfg.tapWeather)) }
                BlockType.HOURLY -> { hourly(g, cfg, snap, ix, iy, iw, ih); setCells(b, cfgAction(cfg.tapWeather)) }
                BlockType.DAYS -> { days(g, cfg, snap, ix, iy, iw, ih); setCells(b, wxTab(1, cfg)) }
                BlockType.RAIN -> { rain(g, cfg, snap, ix, iy, iw, ih); setCells(b, cfgAction(cfg.tapWeather)) }
                BlockType.AGENDA -> {
                    val rows = agenda(ctx, g, cfg, snap, ix, iy, iw, ih)
                    setCells(b, if (snap.calendarAllowed) act { Calendars.todayIntent() } else act { Nav.widgetSettings(ctx, widgetId).putExtra(Extra.ASK, "calendar") })
                    // komórka trafiona w wydarzenie otwiera to wydarzenie
                    for (r in b.y until b.y + b.h) {
                        val cy = (r + 0.5f) * ch
                        val ev = rows.firstOrNull { abs(it.first - cy) < ch * 0.5f }?.second ?: continue
                        val f = act { Calendars.openEvent(ev) }
                        for (c in b.x until b.x + b.w) setCell(c, r, f)
                    }
                }
                BlockType.WEEK -> {
                    val (start, _) = week(ctx, g, cfg, snap, widgetId, ix, iy, iw, ih)
                    setCells(b, act { Calendars.openDay(start) })
                    // dni: kolumna komórki → dzień tygodnia
                    val dayFns = Array(7) { day -> act { Calendars.openDay(start + day * 24L * 3600_000L + 9 * 3600_000L) } }
                    val head = max(1, Layouts.FINE)
                    for (r in b.y + head until b.y + b.h) for (c in b.x until b.x + b.w) {
                        val day = (((c - b.x) + 0.5f) / b.w * 7f).toInt().coerceIn(0, 6)
                        setCell(c, r, dayFns[day])
                    }
                    // nagłówek: ‹ poprzedni, środek = bieżący tydzień, › następny
                    val prev = bc("week", "-1"); val next = bc("week", "+1"); val now = bc("week", "0")
                    val side = max(1, b.w / 4)
                    for (r in b.y until b.y + min(head, b.h)) for (c in b.x until b.x + b.w) setCell(c, r, when {
                        c < b.x + side -> prev
                        c >= b.x + b.w - side -> next
                        else -> now
                    })
                }
                BlockType.TASKS -> {
                    val keys = tasks(ctx, g, cfg, snap, b, ix, iy, iw, ih, ch)
                    setCells(b, act { Screen.TODO.intent(ctx) })
                    for ((r, key) in keys) { val f = bc("task", key); for (c in b.x until b.x + b.w) setCell(c, r, f) }
                }
                BlockType.NOTES -> {
                    val rows = notes(ctx, g, cfg, b, ix, iy, iw, ih, ch)
                    setCells(b, act { Screen.NOTE.intent(ctx) })
                    for ((r, idx) in rows) {
                        val f = act {
                            if (idx >= 0) Screen.NOTE.intent(ctx).putExtra(Extra.NOTE_INDEX, idx)
                            else TaskRepo.openKeep(ctx) ?: Screen.NOTE.intent(ctx)
                        }
                        for (c in b.x until b.x + b.w) setCell(c, r, f)
                    }
                }
                BlockType.STATS -> { stats(g, cfg, snap, ix, iy, iw, ih); setCells(b, act { Intent(Intent.ACTION_POWER_USAGE_SUMMARY) }) }
                BlockType.BATTERY -> {
                    battery(ctx, g, cfg, snap, ix, iy, iw, ih)
                    setCells(b, if (BtBattery.allowed(ctx)) act { Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS) }
                    else act { Nav.widgetSettings(ctx, widgetId).putExtra(Extra.ASK, "bluetooth") })
                }
                BlockType.MUSIC -> {
                    val btns = music(g, cfg, snap, b, ix, iy, iw, ih, cw)
                    val open: CellFn = act {
                        val m = snap.media
                        when {
                            m == null && snap.mediaDeclared && !snap.mediaAllowed -> Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                            m != null && m.pkg.isNotEmpty() -> ctx.packageManager.getLaunchIntentForPackage(m.pkg)
                            else -> null
                        } ?: Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
                    }
                    setCells(b, open)
                    val mfn = HashMap<String, CellFn>()
                    for ((col, what) in btns) {
                        val f = mfn.getOrPut(what) { bc("media", what) }
                        if (col >= 0) for (r in b.y until b.y + b.h) setCell(col, r, f)
                        else { val c = -col - 1; val rows = max(1, b.h / 3); for (r in b.y + b.h - rows until b.y + b.h) setCell(c, r, f) }
                    }
                }
                BlockType.TALK -> {
                    val shown = talkBlock(ctx, g, cfg, snap, ix, iy, iw, ih)
                    // dotknięcie: pełna treść ze źródłem (tam też „Następny temat”)
                    setCells(b, act { Nav.talk(ctx, shown) })
                }
                BlockType.NEWS, BlockType.LOCAL_NEWS -> {
                    val local = b.type == BlockType.LOCAL_NEWS
                    val rows = newsBlock(ctx, g, cfg, ix, iy, iw, ih, local)
                    setCells(b, act { Nav.news(ctx, tab = if (local) 1 else 0) })
                    // cały obszar nagłówka (wszystkie jego linie) otwiera tę wiadomość — wcześniej tylko środek
                    for (r in b.y until b.y + b.h) {
                        val cy = (r + 0.5f) * ch
                        val item = rows.firstOrNull { cy >= it.top - g.dp(4f) && cy <= it.bottom + g.dp(4f) }?.item ?: continue
                        val f = act { Nav.news(ctx, item, if (local) 1 else 0) }
                        for (c in b.x until b.x + b.w) setCell(c, r, f)
                    }
                }
                BlockType.DEPARTURES -> {
                    val dr = departuresBlock(ctx, g, cfg, ix, iy, iw, ih)
                    // zawsze świeży ekran (CLEAR_TASK), żeby nie wracał poprzedni stan wyszukiwarki
                    fun tr(): Intent = Screen.TRANSIT.intent(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    val nearbyI = { tr().putExtra(Extra.NEARBY, true) }
                    // tło widgetu i nagłówki: wyszukiwarka „Skąd → Dokąd” (ostatnia trasa)
                    setCells(b, act { tr().putExtra(Extra.TRANSIT_TAB, "plan") })
                    // cały wiersz odjazdu (każda kratka, którą wiersz pokrywa w większości) → ten konkretny kurs;
                    // wcześniej tylko jedna kratka przy znaczniku ›, przez co dotknięcie często trafiało obok
                    for (r in b.y until b.y + b.h) {
                        val top = r * ch; val bot = top + ch
                        val row = dr.rows.maxByOrNull { minOf(bot, it.mid + it.h / 2) - maxOf(top, it.mid - it.h / 2) }
                            ?.takeIf { minOf(bot, it.mid + it.h / 2) - maxOf(top, it.mid - it.h / 2) >= ch * 0.4f } ?: continue
                        val d = row.dep
                        val nd = row.net
                        val f = when {
                            d != null -> act { tr().putExtra(Extra.TRIP, d.trip.id).putExtra(Extra.STOP, d.stopId) }
                            nd != null -> act { tr().putExtra(Extra.RIDE_TRIP, nd.trip).putExtra(Extra.RIDE_POS, nd.pos).putExtra(Extra.RIDE_SCHED, nd.sched) }
                            else -> continue
                        }
                        for (c in b.x until b.x + b.w) setCell(c, r, f)
                    }
                    // przycisk 📍 w nagłówku (prawy górny róg klocka): przystanki w pobliżu z GPS
                    if (dr.pinX >= 0f) {
                        val c0 = (dr.pinX / cw).toInt().coerceIn(b.x, b.x + b.w - 1)
                        val r0 = (dr.pinY / ch).toInt().coerceIn(b.y, b.y + b.h - 1)
                        for (c in c0 until b.x + b.w) setCell(c, r0, act(nearbyI))
                    }
                    // wyszukiwarka połączeń: lewy górny róg nagłówka
                    if (dr.planX >= 0f) {
                        val r0 = (dr.pinY / ch).toInt().coerceIn(b.y, b.y + b.h - 1)
                        val c1 = (dr.planX / cw).toInt().coerceIn(b.x, b.x + b.w - 1)
                        val cPin = (dr.pinX / cw).toInt().coerceIn(b.x, b.x + b.w - 1)
                        for (c in c1 until maxOf(c1 + 1, cPin)) setCell(c, r0, act { tr().putExtra(Extra.TRANSIT_TAB, "plan") })
                    }
                }
                BlockType.TODAY -> {
                    todayBlock(ctx, g, cfg, snap, ix, iy, iw, ih)
                    setCells(b, act { Screen.TODAY.intent(ctx) })
                }
                BlockType.WX_FACTS -> {
                    factsBlock(g, cfg, snap, ix, iy, iw, ih)
                    setCells(b, act { Screen.WEATHER.intent(ctx) })
                }
                BlockType.RATES -> {
                    ratesBlock(ctx, g, cfg, ix, iy, iw, ih)
                    setCells(b, act { Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://nbp.pl/statystyka-i-sprawozdawczosc/kursy/")) })
                }
                BlockType.TILES -> {
                    val map = tiles(ctx, g, cfg, snap, b, widgetId, bx, by, bw, bh, vcw, vch, tilesUsed)
                    tilesUsed += map.values.distinct().size
                    val tfn = HashMap<Tile, CellFn>()
                    for ((cell, tile) in map) {
                        val (c, r) = cell
                        setCell(c, r, tfn.getOrPut(tile) { tileFn(ctx, tile, widgetId) })
                    }
                }
            }
            g.endBlock()
        }
        if (cfg.showGear) g.gear()
        val bmp = g.finish()
        // klatki Mochi
        var frames: List<Bitmap> = emptyList()
        var interval = 0
        val mr = mochiRect
        if (mr != null && cfg.showMascot) {
            val sc = MochiBrain.decideFull(ctx, cfg, snap).first
            scene = sc
            frames = MochiFrames.render(ctx, cfg, snap, sc, mr.width().roundToInt(), mr.height().roundToInt(), density, true)
            interval = sc.intervalMs
            if (mochiInBitmap && frames.isNotEmpty()) {
                // starszy Android: Mochi wtopiony w tło (bez animacji)
                android.graphics.Canvas(bmp).drawBitmap(frames[0], null, mr, Paint().apply { isFilterBitmap = false })
                frames = emptyList()
            }
        }
        return BlockOut(bmp, clock, mr, frames, interval, cells, scene, zonesFrom(cells, wPx, hPx), g.overflow.toList())
    }

    /**
     * Łączy sąsiednie kratki z tą samą akcją w prostokąty (piksele bitmapy) — strefy dotyku
     * ustawiane dokładnie na klockach (Android 12+).
     */
    fun zonesFrom(cells: Array<CellFn?>, wPx: Int, hPx: Int, max: Int = 64): List<Pair<RectF, CellFn>> {
        val C = Layouts.COLS; val R = Layouts.ROWS
        val used = BooleanArray(C * R)
        val out = ArrayList<Pair<RectF, CellFn>>()
        val cw = wPx.toFloat() / C; val ch = hPx.toFloat() / R
        for (r in 0 until R) for (c in 0 until C) {
            val i = r * C + c
            val f = cells[i] ?: continue
            if (used[i]) continue
            var w = 1
            while (c + w < C && !used[r * C + c + w] && cells[r * C + c + w] === f) w++
            var h = 1
            fun rowOk(rr: Int) = (c until c + w).all { !used[rr * C + it] && cells[rr * C + it] === f }
            while (r + h < R && rowOk(r + h)) h++
            for (rr in r until r + h) for (cc in c until c + w) used[rr * C + cc] = true
            out += RectF(c * cw, r * ch, (c + w) * cw, (r + h) * ch) to f
        }
        // za dużo stref: łączymy najmniejsze z sąsiadami tej samej akcji nie da się — zostawiamy największe
        return if (out.size <= max) out else out.sortedByDescending { it.first.width() * it.first.height() }.take(max)
    }

    /** Klocek „dni” otwiera od razu zakładkę Tydzień. */
    private fun wxTab(tab: Int, cfg: Config): CellFn = if (cfg.tapWeather == TapAction.WEATHER)
        { ctx, id, slot -> Actions.activity(ctx, Screen.WEATHER.intent(ctx).putExtra(Extra.WEATHER_TAB, tab), id, slot) }
    else cfgAction(cfg.tapWeather)

    private fun tileFn(ctx: Context, t: Tile, widgetId: Int): CellFn = when {
        t.action == "torch" -> bc("torch")
        t.action == "mochi:feed" -> bc("feed")
        t.action == "mochi:pet" -> bc(TapAction.PET)
        t.action.isEmpty() || t.action == "none" -> act { Nav.widgetSettings(ctx, widgetId) }
        else -> act { Tiles.intent(ctx, t.action) }
    }

    // ================= klocki =================

    private fun greeting(hour: Int): String = when (hour) {
        in 5..9 -> "Dzień dobry!"
        in 10..17 -> "Miłego dnia!"
        in 18..21 -> "Dobry wieczór!"
        else -> "Dobranoc…"
    }

    private fun clockBlock(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float, nativeClock: Boolean): ClockPlacement? {
        val cal = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
        val dateFmt = if (cfg.dateFull) "EEEE, d MMMM" else "EEE, d MMM"
        val scaleF = cfg.clockScale / 100f
        val tSize = min(g.fit("00:00", w, h * 0.55f * scaleF / g.capRatio(true), g.dp(14f), true), g.dp(90f) * scaleF)
        val dSize = min(g.fit("środa, 30 września", w, g.dp(16f), g.dp(9f)), max(g.dp(9f), tSize * 0.36f))
        val sSize = min(g.dp(12f), dSize)
        var cy = y
        var placement: ClockPlacement? = null
        val showDate = cfg.showDate && cy + g.cap(tSize, true) + g.dp(8f) + g.cap(dSize) <= y + h + 1
        if (nativeClock) {
            val tp = g.clockPos(x, cy, tSize, true)
            cy += g.cap(tSize, true) + g.dp(9f)
            val dp = g.clockPos(x, cy, dSize, false)
            placement = ClockPlacement(tSize * g.scale, tp[0], tp[1], if (cfg.use24h) "HH:mm" else "h:mm", cfg.textColor,
                showDate, dSize * g.scale, dp[0], dp[1], dateFmt, cfg.accentColor)
        } else {
            g.text(SimpleDateFormat(if (cfg.use24h) "HH:mm" else "h:mm", g.locale).format(Date(snap.nowMs)), x, cy, tSize, cfg.textColor, big = true)
            cy += g.cap(tSize, true) + g.dp(9f)
            if (showDate) g.text(g.ellipsize(SimpleDateFormat(dateFmt, g.locale).format(Date(snap.nowMs)), dSize, w), x, cy, dSize, cfg.accentColor)
        }
        if (showDate) cy += g.cap(dSize) + g.dp(8f)
        // zamiast stałego „Miłego dnia!”: zmieniająca się co minutę ciekawostka z prognozy (pilne częściej)
        if (cy + g.cap(sSize) <= y + h) {
            // tylko te, które mieszczą się w całości (w jednym albo dwóch wierszach) — nic nie jest ucinane
            val rows = if (cy + g.cap(sSize) * 2.6f + (if (cfg.showAlarm && snap.alarmAt > 0) g.cap(sSize) + g.dp(7f) else 0f) <= y + h) 2 else 1
            fun lines(t: String) = TextWrap.wrap({ q -> g.width(q, sSize) }, t, w, 4)
            val fits = WeatherFacts.build(snap.weather, cfg.fahrenheit, snap.nowMs).filter { f -> lines(f.text).let { l -> l.size <= rows && l.none { q -> q.endsWith("…") } } }
            val fact = WeatherFacts.current(fits, snap.nowMs)
            val out = lines(fact?.text ?: greeting(cal.get(Calendar.HOUR_OF_DAY)))
            if (out.size <= rows && out.none { it.endsWith("…") }) {
                for (q in out) { g.text(q, x, cy, sSize, if (fact?.urgent == true) cfg.accentColor else g.withAlpha(cfg.textColor, 215)); cy += g.cap(sSize) * 1.6f }
                cy += g.dp(7f) - g.cap(sSize) * 0.6f
            }
        }
        if (cfg.showAlarm && snap.alarmAt > 0 && cy + g.cap(sSize) <= y + h) {
            g.icon(g.cfgCtx, "mi:alarm", x, cy - g.dp(1.5f), g.cap(sSize) + g.dp(3f), cfg.accentColor)
            val same = Calendar.getInstance().apply { timeInMillis = snap.alarmAt }.get(Calendar.DAY_OF_YEAR) == cal.get(Calendar.DAY_OF_YEAR)
            val t = (if (same) "" else SimpleDateFormat("EEE ", g.locale).format(Date(snap.alarmAt))) + Format.clock(snap.alarmAt, cfg.use24h)
            g.text(t, x + g.cap(sSize) + g.dp(7f), cy, sSize, cfg.textColor)
        }
        return placement
    }

    /** Pokój Mochi: ściana, okno z pogodą, podłoga (Mochi i miska są w klatkach animacji). */
    fun room(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
        g.card(x, y, w, h, g.withAlpha(cfg.accent2Color, 38), if (g.pixel) g.withAlpha(cfg.accentColor, 170) else null, if (g.pixel) 0f else g.dp(4f + cfg.radius * 6f))
        val floorY = y + h - g.dp(10f)
        g.rect(x + g.dp(3f), floorY, w - g.dp(6f), max(1f, g.dp(2f)), g.withAlpha(cfg.accentColor, 120))
        val ws = min(w * 0.2f, h * 0.24f)
        val wx = x + w - ws - g.dp(10f)
        val wy = y + h * 0.40f
        val day = snap.weather?.isDay ?: true
        g.rect(wx - 1, wy - 1, ws + 2, ws + 2, cfg.accentColor)
        g.rect(wx, wy, ws, ws, if (day) 0xFF8FC9FF.toInt() else 0xFF1B1840.toInt())
        if (snap.weather != null) g.weatherIcon(snap.weather.code, day, wx + ws * 0.1f, wy + ws * 0.1f, ws * 0.8f, fx = true)
        g.rect(wx + ws / 2 - 0.5f, wy, 1f, ws, g.withAlpha(cfg.accentColor, 200))
        g.rect(wx, wy + ws / 2 - 0.5f, ws, 1f, g.withAlpha(cfg.accentColor, 200))
    }

    /** Kartka z kalendarza: pasek z dniem tygodnia, duża liczba, miesiąc. */
    private fun dateBlock(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
        val d = Date(snap.nowMs)
        val band = h * 0.26f
        g.card(x, y, w, h, g.withAlpha(cfg.textColor, if (g.lum(cfg.bgColor) < 0.5f) 22 else 40), if (g.pixel) cfg.accentColor else null, if (g.pixel) 0f else g.dp(4f + cfg.radius * 6f))
        g.rect(x + (if (g.pixel) 2f else 0f), y + (if (g.pixel) 2f else 0f), w - (if (g.pixel) 4f else 0f), band, cfg.accentColor)
        val ws = g.font(12f, band * 0.5f / g.capRatio(false))
        g.text(SimpleDateFormat("EEEE", g.locale).format(d).let { g.ellipsize(it, ws, w - g.dp(6f)) }, x + w / 2, y + (band - g.cap(ws)) / 2, ws, g.lum(cfg.accentColor).let { if (it > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt() }, Paint.Align.CENTER)
        val num = SimpleDateFormat("d", g.locale).format(d)
        val ns = g.fit(num, w * 0.7f, (h - band) * 0.5f / g.capRatio(true), g.dp(14f), true)
        g.text(num, x + w / 2, y + band + (h - band) * 0.18f, ns, cfg.textColor, Paint.Align.CENTER, big = true)
        val month = SimpleDateFormat("LLLL", g.locale).format(d)
        val ms = min(g.font(11f, (h - band) * 0.16f / g.capRatio(false)), g.fit(month, w - g.dp(8f), g.dp(14f), g.dp(7f)))
        g.text(month, x + w / 2, y + h - ms * 0.72f - g.dp(7f), ms, cfg.accentColor, Paint.Align.CENTER)
    }

    private fun weatherNow(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float, rainElsewhere: Boolean = false) {
        val wx = snap.weather
        if (wx == null) { g.skeleton(x, y, w, h, 3, cfg.textColor); return }
        val compact = h < g.dp(56f)
        val iconS = min(if (compact) h else h * 0.58f, w * 0.38f)
        g.weatherIcon(wx.code, wx.isDay, x, y, iconS, fx = true)
        val tStr = Format.temp(wx.tempC, cfg.fahrenheit)
        val ts = min(g.fit(tStr, w - iconS - g.dp(6f), iconS * 0.8f / g.capRatio(true), g.dp(12f), true), g.dp(44f))
        g.text(tStr, x + iconS + g.dp(6f), y + (iconS - g.cap(ts, true)) / 2, ts, cfg.textColor, big = true)
        if (compact) return
        val s = g.font(11f, (h - iconS) * 0.3f / g.capRatio(false))
        var cy = y + iconS + g.dp(6f)
        // deszcz tylko raz: jeśli w widgecie jest klocek „Opady na 2 godziny”, tu zostaje sam opis pogody
        val rainHere = cfg.showRain && !rainElsewhere && wx.rainInMin >= 0
        val line1 = when {
            rainHere && wx.rainInMin == 0 -> "☂ pada teraz"
            rainHere && wx.rainInMin in 1..180 -> if (g.width("☂ deszcz za ${wx.rainInMin} min", s) <= w) "☂ deszcz za ${wx.rainInMin} min" else if (g.width("☂ za ${wx.rainInMin} min", s) <= w) "☂ za ${wx.rainInMin} min" else "☂ ${wx.rainInMin} min"
            else -> WeatherCodes.describe(wx.code)
        }
        g.text(g.ellipsize(line1, s, w), x, cy, s, if (rainHere && wx.rainInMin in 0..180) 0xFF7AB8FF.toInt() else cfg.accentColor)
        cy += g.cap(s) + g.dp(6f)
        if (cy + g.cap(s) <= y + h) {
            var tx = x
            tx += g.text("${Format.temp(wx.tMinC, cfg.fahrenheit)}/${Format.temp(wx.tMaxC, cfg.fahrenheit)}", tx, cy, s, g.withAlpha(cfg.textColor, 190)) + g.dp(6f)
            val aqiTxt = "AQI ${wx.aqi}"
            if (cfg.showAir && wx.aqi >= 0 && tx + g.dp(8f) + g.width(aqiTxt, s) <= x + w) {
                val col = WeatherRepo.airColor(wx.aqi)
                g.rect(tx, cy - g.dp(1f), g.dp(5f), g.cap(s) + g.dp(2f), col)
                g.text("AQI ${wx.aqi}", tx + g.dp(8f), cy, s, col)
            }
        }
    }

    private fun hourly(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
        val wx = snap.weather ?: return
        val n = max(2, min(8, (w / g.dp(36f)).toInt()))
        val hrs = wx.hourly.drop(1).take(n)
        if (hrs.isEmpty()) return
        val cwid = w / hrs.size
        val ls = g.font(10.5f, h * 0.16f / g.capRatio(false))
        val icon = min(cwid * 0.66f, h - g.cap(ls) * 2 - g.dp(10f))
        for ((i, sl) in hrs.withIndex()) {
            val cx = x + cwid * i + cwid / 2
            g.text(String.format(Locale.US, "%02d", sl.hour), cx, y, ls, g.withAlpha(cfg.textColor, 190), Paint.Align.CENTER)
            g.weatherIcon(sl.code, sl.isDay, cx - icon / 2, y + g.cap(ls) + g.dp(4f), icon)
            val ty = y + g.cap(ls) + g.dp(7f) + icon
            g.text(Format.temp(sl.tempC, cfg.fahrenheit), cx, ty, ls, cfg.textColor, Paint.Align.CENTER)
            if (sl.pop >= 30 && ty + g.cap(ls) * 2 + g.dp(3f) <= y + h)
                g.text("${sl.pop}%", cx, ty + g.cap(ls) + g.dp(3f), ls * 0.85f, 0xFF7AB8FF.toInt(), Paint.Align.CENTER)
        }
    }

    private fun days(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
        val wx = snap.weather ?: return
        val names = arrayOf("", "nd", "pn", "wt", "śr", "cz", "pt", "sb")
        val n = max(2, min(5, (w / g.dp(46f)).toInt()))
        val ds = wx.days.drop(1).take(n)
        if (ds.isEmpty()) return
        val cwid = w / ds.size
        val ls = g.font(10.5f, h * 0.16f / g.capRatio(false))
        val icon = min(cwid * 0.6f, h - g.cap(ls) * 2 - g.dp(10f))
        for ((i, d) in ds.withIndex()) {
            val cx = x + cwid * i + cwid / 2
            g.text(names[d.dayOfWeek], cx, y, ls, cfg.accentColor, Paint.Align.CENTER)
            g.weatherIcon(d.code, true, cx - icon / 2, y + g.cap(ls) + g.dp(4f), icon)
            g.text(g.ellipsize("${Format.temp(d.maxC, cfg.fahrenheit)}/${Format.temp(d.minC, cfg.fahrenheit)}", ls, cwid - g.dp(2f)), cx, y + g.cap(ls) + g.dp(7f) + icon, ls, cfg.textColor, Paint.Align.CENTER)
        }
    }

    /** Opady co 15 minut na najbliższe 2 godziny: słupki + opis. */
    private fun rain(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
        val wx = snap.weather
        val s = g.font(11f, h * 0.22f / g.capRatio(false))
        val r = wx?.rain15 ?: emptyList()
        val title = when {
            wx == null -> "Opady: brak danych"
            wx.rainInMin == 0 -> {
                val stop = r.indexOfFirst { it < 0.1 }
                if (stop > 0) "Pada · przestanie za ~${stop * 15} min" else "Pada"
            }
            wx.rainInMin > 0 -> "Deszcz za ${wx.rainInMin} min"
            else -> "Bez opadów przez 2 h"
        }
        g.icon(g.cfgCtx, "mi:water_drop", x, y - g.dp(1f), g.cap(s) + g.dp(3f), 0xFF7AB8FF.toInt())
        g.text(g.ellipsize(title, s, w - g.cap(s) - g.dp(6f)), x + g.cap(s) + g.dp(6f), y, s, cfg.textColor)
        val top = y + g.cap(s) + g.dp(6f)
        val bh = y + h - top - g.cap(s) - g.dp(4f)
        if (bh < g.dp(6f) || r.isEmpty()) return
        val n = min(9, r.size)
        val bw = w / n
        val maxV = max(1.0, r.take(n).maxOrNull() ?: 1.0)
        for (i in 0 until n) {
            val v = r[i]
            val fh = if (v < 0.05) max(1f, g.dp(1.5f)) else max(g.dp(3f), (bh * (v / maxV)).toFloat())
            g.rect(x + i * bw + bw * 0.15f, top + bh - fh, bw * 0.7f, fh, if (v < 0.05) g.withAlpha(cfg.textColor, 60) else 0xFF7AB8FF.toInt())
        }
        val ls = s * 0.85f
        for ((i, lbl) in listOf(0 to "teraz", 4 to "+1 h", 8 to "+2 h")) {
            if (i >= n) continue
            g.text(lbl, x + i * bw + bw / 2, top + bh + g.dp(3f), ls, g.withAlpha(cfg.textColor, 170), Paint.Align.CENTER)
        }
    }

    /** Plan: wydarzenia pogrupowane po dniach. Zwraca środki wierszy (logicznie) z wydarzeniami. */
    private fun agenda(ctx: Context, g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float): List<Pair<Float, Ev>> {
        val out = ArrayList<Pair<Float, Ev>>()
        val hs = g.font(12f, h * 0.3f / g.capRatio(false))
        g.icon(ctx, "mi:event", x, y - g.dp(1.5f), g.cap(hs) + g.dp(3f), cfg.accentColor)
        g.text("Plan", x + g.cap(hs) + g.dp(7f), y, hs, cfg.accentColor)
        var cy = y + g.cap(hs) + g.dp(8f)
        val s = g.font(11.5f, h * 0.22f / g.capRatio(false))
        val rowH = g.cap(s) + g.dp(8f)
        if (!snap.calendarAllowed) {
            g.text(g.ellipsize("Dotknij, by pokazać kalendarz", s, w), x, cy, s, cfg.textColor)
            return out
        }
        val evs = snap.events
        if (evs.isEmpty()) {
            g.text("Wolne! ♥ Brak wydarzeń", x, cy, s, g.withAlpha(cfg.textColor, 190))
            return out
        }
        val today = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
        val timeW = g.width(if (cfg.use24h) "00:00" else "00:00 pm", s) + g.dp(8f)
        var lastDay = -1
        for (ev in evs) {
            val ec = Calendar.getInstance().apply { timeInMillis = ev.begin }
            val dd = ec.get(Calendar.DAY_OF_YEAR) - today.get(Calendar.DAY_OF_YEAR) + 365 * (ec.get(Calendar.YEAR) - today.get(Calendar.YEAR))
            val dayKey = ec.get(Calendar.YEAR) * 1000 + ec.get(Calendar.DAY_OF_YEAR)
            if (dayKey != lastDay && dd > 0) {
                if (cy + g.cap(s) * 2 + g.dp(8f) > y + h) break
                val lbl = when (dd) { 1 -> "Jutro"; else -> SimpleDateFormat("EEEE, d MMM", g.locale).format(Date(ev.begin)) }
                g.text(lbl, x, cy, s * 0.9f, cfg.accentColor)
                cy += g.cap(s) + g.dp(6f)
            }
            lastDay = dayKey
            if (cy + g.cap(s) > y + h) break
            val col = if (ev.color != 0) (ev.color or 0xFF000000.toInt()) else cfg.accent2Color
            val barH = if (!ev.allDay && w - timeW - g.dp(8f) < max(g.dp(64f), w * 0.42f)) g.cap(s * 0.8f) + g.dp(4f) + g.cap(s) else g.cap(s)
            g.rect(x, cy - g.dp(1.5f), max(1f, g.dp(3f)), barH + g.dp(3f), col)
            val soon = !ev.allDay && ev.begin - snap.nowMs in 0..3_600_000L
            val now = !ev.allDay && ev.begin <= snap.nowMs && ev.end > snap.nowMs
            val tStr = when { ev.allDay -> "cały dzień"; now -> "teraz"; else -> Format.clock(ev.begin, cfg.use24h) }
            val tx = x + g.dp(8f)
            // szeroka czcionka: godzina nad tytułem, żeby tytuł miał całą szerokość
            val stacked = w - timeW - g.dp(8f) < max(g.dp(64f), w * 0.42f)
            val rowTop = cy
            if (ev.allDay) {
                g.text(g.ellipsize(ev.title, s, w - g.dp(8f)), tx, cy, s, cfg.textColor)
            } else if (stacked) {
                val ts2 = s * 0.8f
                if (cy + g.cap(ts2) + g.dp(4f) + g.cap(s) > y + h) break
                g.text(tStr, tx, cy, ts2, if (soon || now) soonCol(g, cfg) else g.withAlpha(cfg.textColor, 190))
                cy += g.cap(ts2) + g.dp(4f)
                g.text(g.ellipsize(ev.title, s, w - g.dp(8f)), tx, cy, s, cfg.textColor)
            } else {
                g.text(tStr, tx, cy, s, if (soon || now) soonCol(g, cfg) else g.withAlpha(cfg.textColor, 190))
                g.text(g.ellipsize(ev.title + if (ev.location.isNotBlank() && w > g.dp(200f)) " · ${ev.location}" else "", s, w - timeW - g.dp(8f)), tx + timeW, cy, s, cfg.textColor)
            }
            out.add((rowTop + cy + g.cap(s)) / 2 to ev)
            cy += rowH
        }
        return out
    }

    /** Tydzień: 7 kolumn z wydarzeniami w kolorach kalendarzy, strzałki ‹ › zmieniają tydzień. */
    private fun week(ctx: Context, g: Px, cfg: Config, snap: Snapshot, widgetId: Int, x: Float, y: Float, w: Float, h: Float): Pair<Long, Long> {
        val off = if (widgetId > 0) ctx.getSharedPreferences(Config.widgetPrefs(widgetId), Context.MODE_PRIVATE).getInt("weekOffset", 0) else 0
        val cal = Calendar.getInstance(pl).apply {
            timeInMillis = snap.nowMs
            firstDayOfWeek = Calendar.MONDAY
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            while (get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) add(Calendar.DAY_OF_YEAR, -1)
            add(Calendar.WEEK_OF_YEAR, off)
        }
        val start = cal.timeInMillis
        val endCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 7) }
        val end = endCal.timeInMillis
        val hs = g.font(12f, h * 0.12f / g.capRatio(false))
        val last = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 6) }
        val range = if (cal.get(Calendar.MONTH) == last.get(Calendar.MONTH))
            "${cal.get(Calendar.DAY_OF_MONTH)}–${SimpleDateFormat("d MMM", g.locale).format(last.time)}"
        else "${SimpleDateFormat("d MMM", g.locale).format(cal.time)} – ${SimpleDateFormat("d MMM", g.locale).format(last.time)}"
        val title = "$range · tydz. ${cal.get(Calendar.WEEK_OF_YEAR)}" + if (off == 0) "" else if (off > 0) " (+$off)" else " ($off)"
        g.text("‹", x, y, hs * 1.2f, cfg.accentColor)
        g.text("›", x + w, y, hs * 1.2f, cfg.accentColor, Paint.Align.RIGHT)
        g.text(g.ellipsize(title, hs, w - g.dp(40f)), x + w / 2, y, hs, cfg.textColor, Paint.Align.CENTER)
        if (!snap.calendarAllowed) {
            g.text("Dotknij ustawień, by pokazać kalendarz", x, y + g.cap(hs) + g.dp(12f), hs * 0.9f, cfg.textColor)
            return start to end
        }
        val evs = Calendars.query(ctx, start, end, 80)
        val top = y + g.cap(hs) + g.dp(8f)
        val colW = w / 7f
        val ds = g.font(10.5f, colW * 0.32f / g.capRatio(false))
        val names = arrayOf("pn", "wt", "śr", "cz", "pt", "sb", "nd")
        val todayKey = Calendar.getInstance().let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
        val es = g.font(9.5f, colW * 0.24f / g.capRatio(false))
        val chipH = g.cap(es) * 2 + g.dp(6f)
        for (d in 0 until 7) {
            val dc = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, d) }
            val cx = x + colW * d
            val isToday = dc.get(Calendar.YEAR) * 1000 + dc.get(Calendar.DAY_OF_YEAR) == todayKey
            val headH = g.cap(ds) * 2 + g.dp(8f)
            if (isToday) g.card(cx + g.dp(1f), top - g.dp(2f), colW - g.dp(2f), headH, cfg.accentColor, null, g.dp(6f))
            val tc = if (isToday) (if (g.lum(cfg.accentColor) > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt()) else g.withAlpha(cfg.textColor, 190)
            g.text(names[d], cx + colW / 2, top + g.dp(1f), ds, tc, Paint.Align.CENTER)
            g.text(dc.get(Calendar.DAY_OF_MONTH).toString(), cx + colW / 2, top + g.cap(ds) + g.dp(4f), ds, if (isToday) tc else cfg.textColor, Paint.Align.CENTER, big = true)
            if (d > 0) g.rect(cx, top + headH, max(1f, g.dp(0.8f)), y + h - top - headH, g.withAlpha(cfg.textColor, 30))
            // wydarzenia dnia
            val dayStart = dc.timeInMillis
            val dayEnd = dayStart + 24L * 3600_000L
            val list = evs.filter { it.begin < dayEnd && it.end > dayStart }
            var ey = top + headH + g.dp(4f)
            var shown = 0
            for (ev in list) {
                if (ey + chipH > y + h) break
                val col = if (ev.color != 0) (ev.color or 0xFF000000.toInt()) else cfg.accent2Color
                g.card(cx + g.dp(1.5f), ey, colW - g.dp(3f), chipH, g.withAlpha(col, 210), null, g.dp(3f))
                val fg = if (g.lum(col) > 0.62f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt()
                val line1 = if (ev.allDay) "" else SimpleDateFormat("H:mm", g.locale).format(Date(ev.begin))
                g.text(g.ellipsize(if (line1.isEmpty()) ev.title else line1, es, colW - g.dp(5f)), cx + g.dp(3f), ey + g.dp(2.5f), es, fg)
                g.text(g.ellipsize(if (line1.isEmpty()) "" else ev.title, es, colW - g.dp(5f)), cx + g.dp(3f), ey + g.cap(es) + g.dp(4.5f), es, fg)
                ey += chipH + g.dp(3f)
                shown++
            }
            if (list.size > shown) g.text("+${list.size - shown}", cx + colW / 2, min(ey, y + h - g.cap(es)), es, cfg.accentColor, Paint.Align.CENTER)
        }
        return start to end
    }

    private fun checkbox(g: Px, cfg: Config, x: Float, y: Float, box: Float, done: Boolean) {
        val bw = max(1f, g.dp(1.3f))
        val bc = g.withAlpha(cfg.textColor, 190)
        if (g.pixel) {
            g.rect(x, y, box, bw, bc); g.rect(x, y + box - bw, box, bw, bc); g.rect(x, y, bw, box, bc); g.rect(x + box - bw, y, bw, box, bc)
            if (done) g.rect(x + bw, y + bw, box - 2 * bw, box - 2 * bw, cfg.accentColor)
        } else {
            if (done) g.card(x, y, box, box, cfg.accentColor, null, box * 0.3f)
            else g.card(x, y, box, box, android.graphics.Color.TRANSPARENT, bc, box * 0.3f)
            if (done) g.glyph(Icons.typeface(g.cfgCtx), Icons.glyph(g.cfgCtx, "check") ?: "", x + box / 2, y + box / 2, box * 0.9f,
                if (g.lum(cfg.accentColor) > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt())
        }
    }

    /** Dla wierszy siatki: jeśli w wierszu jest dokładnie jedna pozycja listy, dotknięcie trafia w nią. */
    private fun <T> rowsToItems(b: Block, ch: Float, centers: List<Pair<Float, T>>): List<Pair<Int, T>> {
        val out = ArrayList<Pair<Int, T>>()
        for (r in b.y until b.y + b.h) {
            val inRow = centers.filter { it.first >= r * ch && it.first < (r + 1) * ch }
            if (inRow.size == 1) out.add(r to inRow[0].second)
        }
        return out
    }

    /** Zadania: nagłówek, potem lista z kratkami. Zwraca (wiersz siatki, klucz zadania). */
    private fun tasks(ctx: Context, g: Px, cfg: Config, snap: Snapshot, b: Block, x: Float, y: Float, w: Float, h: Float, ch: Float): List<Pair<Int, String>> {
        val items = TaskRepo.tasks(ctx)
        val google = TaskRepo.googleTasks(ctx) && TaskRepo.signedIn(ctx)
        val s = g.font(12f, h * 0.3f / g.capRatio(false))
        val done = items.count { it.done }
        g.icon(ctx, if (google) "mi:task_alt" else "mi:checklist", x, y - g.dp(1.5f), g.cap(s) + g.dp(3f), cfg.accentColor)
        // nagłówek nie może nachodzić na „+”
        val plusW = g.width("+", s * 1.25f) + g.dp(8f)
        val hx = x + g.cap(s) + g.dp(7f)
        val cnt = if (items.isNotEmpty()) "  ${items.size - done}" else ""
        val headTxt = (if (google) "Google Tasks" else "Zadania") + cnt
        g.text(if (g.width(headTxt, s) <= x + w - plusW - hx) headTxt else g.ellipsize(if (google) "Google$cnt" else "Zadania$cnt".trim(), s, x + w - plusW - hx), hx, y, s, cfg.accentColor)
        g.text("+", x + w, y, s * 1.25f, cfg.accentColor, Paint.Align.RIGHT)
        var cy = y + g.cap(s) + g.dp(11f)
        if (items.isEmpty()) {
            val lines = TextWrap.wrap({ t -> g.width(t, s) }, "Dotknij +, aby dodać", w, 2)
            for (l in lines) { if (cy + g.cap(s) > y + h + 1) break; g.text(l, x, cy, s, g.withAlpha(cfg.textColor, 170)); cy += g.cap(s) * 1.8f }
            return emptyList()
        }
        // odstęp między pozycjami: równo rozłożone, ale co najmniej ~22 dp na pozycję
        val rowH = max(g.cap(s) + g.dp(12f), min(g.dp(30f), ch * 0.55f))
        val centers = ArrayList<Pair<Float, String>>()
        var i = 0
        while (i < items.size && cy + g.cap(s) <= y + h + 1) {
            val it = items[i]
            val box = g.cap(s) + g.dp(3f)
            checkbox(g, cfg, x, cy - g.dp(1.5f), box, it.done)
            val dueStr = if (it.due > 0 && !it.done) " · " + SimpleDateFormat("d.MM", g.locale).format(Date(it.due)) else ""
            g.text(g.ellipsize(it.title + dueStr, s, w - box - g.dp(26f)), x + box + g.dp(8f), cy, s,
                if (it.done) g.withAlpha(cfg.textColor, 165) else cfg.textColor, strike = it.done)
            centers.add(cy + g.cap(s) / 2 to it.key)
            cy += rowH
            i++
        }
        if (items.size > i) g.text("+${items.size - i}", x + w, cy - rowH, s * 0.9f, g.withAlpha(cfg.textColor, 150), Paint.Align.RIGHT)
        return rowsToItems(b, ch, centers)
    }

    /** Notatki: nagłówek + notatki (tytuł i początek treści). Zwraca (wiersz siatki, indeks notatki lokalnej albo -1). */
    private fun notes(ctx: Context, g: Px, cfg: Config, b: Block, x: Float, y: Float, w: Float, h: Float, ch: Float): List<Pair<Int, Int>> {
        val google = TaskRepo.notesGoogle(ctx) && TaskRepo.signedIn(ctx)
        val keep = TaskRepo.notesKeep(ctx)
        val list = TaskRepo.notes(ctx)
        val s = g.font(12f, h * 0.3f / g.capRatio(false))
        g.icon(ctx, "mi:sticky_note_2", x, y - g.dp(1.5f), g.cap(s) + g.dp(3f), cfg.accentColor)
        val src = listOfNotNull(if (google) "Tasks" else null, if (keep) "Keep" else null).joinToString(" + ")
        g.text(g.ellipsize("Notatki" + if (src.isNotEmpty()) " · $src" else "", s, w - g.dp(30f)), x + g.cap(s) + g.dp(7f), y, s, cfg.accentColor)
        g.text("+", x + w, y, s * 1.25f, cfg.accentColor, Paint.Align.RIGHT)
        var cy = y + g.cap(s) + g.dp(11f)
        if (list.isEmpty()) {
            if (cy + g.cap(s) <= y + h + 1) g.text(g.ellipsize(if (keep) "Dotknij +: notatka trafi do Keep" else "Dotknij +, aby napisać", s, w), x, cy, s, g.withAlpha(cfg.textColor, 170))
            return emptyList()
        }
        val centers = ArrayList<Pair<Float, Int>>()
        for (n in list) {
            val body = n.notes.replace('\n', ' ')
            val two = body.isNotBlank()
            val need = g.cap(s) + (if (two) g.cap(s) * 0.88f + g.dp(6f) else 0f)
            if (cy + need > y + h + 1) break
            g.rect(x, cy - g.dp(1f), max(1f, g.dp(2.5f)), need + g.dp(2f), g.withAlpha(cfg.accent2Color, 200))
            g.text(g.ellipsize(n.title, s, w - g.dp(9f)), x + g.dp(8f), cy, s, cfg.textColor)
            if (two) g.text(g.ellipsize(body, s * 0.88f, w - g.dp(9f)), x + g.dp(8f), cy + g.cap(s) + g.dp(6f), s * 0.88f, g.withAlpha(cfg.textColor, 160))
            centers.add(cy + need / 2 to if (n.key.startsWith("n:")) n.key.removePrefix("n:").toInt() else -1)
            cy += need + g.dp(12f)
        }
        return rowsToItems(b, ch, centers)
    }

    private fun stats(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
        val s = g.font(11f, h * 0.12f / g.capRatio(false) + g.dp(4f))
        val barH = max(g.dp(5f), if (g.pixel) 3f else 0f)
        val rowH = g.cap(s) + g.dp(4f) + barH + g.dp(7f)
        var cy = y
        fun row(label: String, frac: Float, color: Int) {
            if (cy + rowH - g.dp(6f) > y + h) return
            g.text(g.ellipsize(label, s, w), x, cy, s, cfg.textColor)
            g.bar(x, cy + g.cap(s) + g.dp(4f), w, barH, frac, color)
            cy += rowH
        }
        val cal = Calendar.getInstance().apply { timeInMillis = snap.nowMs }
        if (snap.battery >= 0) row("Bateria ${snap.battery}%" + if (snap.charging) " ⚡" else "", snap.battery / 100f, batColor(cfg, snap.battery, snap.charging))
        if (snap.steps >= 0) row(String.format(g.locale, "Kroki %,d", snap.steps).replace(',', ' '), snap.steps / 10000f, okCol(g, cfg))
        if (snap.screenMin >= 0) row("Ekran ${snap.screenMin / 60}h ${snap.screenMin % 60}m", snap.screenMin / 300f, if (snap.screenMin > 240) 0xFFFF9F43.toInt() else cfg.accent2Color)
        val minOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        row("Dzień ${minOfDay * 100 / 1440}%", minOfDay / 1440f, cfg.accent2Color)
        if (cy + g.cap(s) <= y + h) {
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            val toWeekend = when (dow) { Calendar.SATURDAY, Calendar.SUNDAY -> 0; else -> Calendar.SATURDAY - dow }
            g.text(g.ellipsize("tydz. ${cal.get(Calendar.WEEK_OF_YEAR)}" + if (toWeekend == 0) " · weekend ♥" else " · weekend za $toWeekend", s, w), x, cy, s, g.withAlpha(cfg.textColor, 180))
        }
    }

    private fun batColor(cfg: Config, lvl: Int, charging: Boolean) = when {
        charging -> 0xFF50E3A4.toInt()
        lvl in 0..15 -> 0xFFFF4D5E.toInt()
        lvl in 16..30 -> 0xFFFFC043.toInt()
        else -> cfg.accentColor
    }

    /** Baterie: telefon i połączone urządzenia Bluetooth. */
    private fun battery(ctx: Context, g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
        val devs = ArrayList<Triple<String, String, Int>>()
        devs.add(Triple("mi:smartphone", "Telefon" + if (snap.charging) " ⚡" else "", snap.battery))
        for (d in BtBattery.devices(ctx)) devs.add(Triple(when (d.kind) {
            "headphones" -> "mi:headphones"; "watch" -> "mi:watch"; "mouse" -> "mi:mouse"; "computer" -> "mi:laptop"; else -> "mi:bluetooth"
        }, d.name, d.level))
        val n = devs.size
        val wide = w > g.dp(150f) && h < g.dp(90f) && n > 1
        if (wide) {
            // obok siebie: ikona, procent, pasek
            val colW = w / n
            val s = g.font(11f, h * 0.2f / g.capRatio(false))
            for ((i, d) in devs.withIndex()) {
                val cx = x + colW * i
                val ic = min(h * 0.38f, colW * 0.4f)
                g.icon(ctx, d.first, cx + (colW - ic) / 2, y, ic, cfg.textColor)
                val pct = if (d.third >= 0) "${d.third}%" else "—"
                g.text(pct, cx + colW / 2, y + ic + g.dp(5f), s, cfg.textColor, Paint.Align.CENTER, big = true)
                g.bar(cx + colW * 0.15f, y + ic + g.cap(s) + g.dp(10f), colW * 0.7f, max(g.dp(4f), 2f), max(0, d.third) / 100f, batColor(cfg, d.third, false))
            }
        } else {
            val hintH = if (devs.size == 1 && !BtBattery.allowed(ctx) && h > g.dp(70f)) g.dp(18f) else 0f
            val avail = h - hintH
            val rowH = min(avail / max(1, min(n, 4)), g.dp(46f))
            val s = g.font(11.5f, rowH * 0.36f / g.capRatio(false))
            val top0 = y + (avail - rowH * min(n, 4)) / 2
            for ((i, d) in devs.take(4).withIndex()) {
                val top = top0 + rowH * i
                val ic = min(rowH * 0.62f, g.dp(22f))
                g.icon(ctx, d.first, x, top + (rowH - ic) / 2 - g.dp(2f), ic, cfg.textColor)
                val tx = x + ic + g.dp(7f)
                val pct = if (d.third >= 0) "${d.third}%" else "—"
                g.text(pct, x + w, top + g.dp(2f), s, cfg.textColor, Paint.Align.RIGHT, big = true)
                g.text(g.ellipsize(d.second, s, w - (tx - x) - g.width(pct, s, true) - g.dp(6f)), tx, top + g.dp(2f), s, g.withAlpha(cfg.textColor, 200))
                g.bar(tx, top + g.cap(s) + g.dp(7f), x + w - tx, max(g.dp(4f), 2f), max(0, d.third) / 100f, batColor(cfg, d.third, i == 0 && snap.charging))
            }
        }
        if (devs.size == 1 && !BtBattery.allowed(ctx) && h > g.dp(70f))
            g.text(g.ellipsize("Dotknij, by pokazać słuchawki i zegarek", g.dp(10f), w), x, y + h - g.cap(g.dp(10f)), g.dp(10f), g.withAlpha(cfg.textColor, 160))
    }

    /** Muzyka: okładka, tytuł i przyciski w kolumnach siatki. Zwraca (kolumna siatki, akcja). */
    private fun music(g: Px, cfg: Config, snap: Snapshot, b: Block, x: Float, y: Float, w: Float, h: Float, cw: Float): List<Pair<Int, String>> {
        val m = snap.media
        val F = Layouts.FINE
        val bwc = max(1, b.w / F)   // szerokość w dużych polach
        val tallCheck = h > g.dp(70f)
        val btn = when {
            bwc == 1 -> listOf("play")
            bwc == 2 -> listOf("play", "next")
            bwc == 3 && !tallCheck -> listOf("play", "next")
            bwc >= 4 && !tallCheck -> listOf("play", "next")
            else -> listOf("prev", "play", "next")
        }
        // każdy przycisk zajmuje jedno duże pole (F kratek)
        val bcols = min(b.w, btn.size * F)
        val per = max(1, bcols / btn.size)
        val firstBtnCol = b.x + b.w - per * btn.size
        val textRight = firstBtnCol * cw - g.dp(4f)
        val tall = h > g.dp(70f)
        val art = if (bwc >= 2) min(h, if (tall) h * 0.62f else h) else 0f
        if (art > 0f) {
            if (m?.art != null) g.image(m.art, x, y, art, art)
            else {
                g.card(x, y, art, art, g.withAlpha(cfg.accent2Color, 90), null, g.dp(6f))
                g.icon(g.cfgCtx, "mi:music_note", x + art * 0.2f, y + art * 0.2f, art * 0.6f, cfg.textColor)
            }
        }
        val (t1, t2) = when {
            m != null -> m.title to (if (m.artist.isNotEmpty()) m.artist else if (m.playing) "gra" else "pauza")
            snap.mediaDeclared && !snap.mediaAllowed -> "Muzyka" to "dotknij, by dać dostęp"
            else -> "Nic nie gra" to "dotknij, by otworzyć odtwarzacz"
        }
        val s = g.font(12f, h * 0.25f / g.capRatio(false))
        if (bwc >= 2) {
            val tx = x + art + g.dp(8f)
            val tw = (if (!tall) textRight else x + w) - tx
            val ty = if (tall) y + g.dp(2f) else y + (h - g.cap(s) * 2 - g.dp(6f)) / 2
            g.text(g.ellipsize(t1, s, tw), tx, ty, s, cfg.textColor)
            g.text(g.ellipsize(t2, s * 0.9f, tw), tx, ty + g.cap(s) + g.dp(6f), s * 0.9f, g.withAlpha(cfg.textColor, 170))
        }
        // przyciski
        val by = if (tall && bwc >= 2) y + art + (h - art) / 2 else y + h / 2
        val bs = min(g.dp(9f), min(cw * per * 0.22f, (if (tall) h - art else h) * 0.3f))
        val col = cfg.accentColor
        for ((i, what) in btn.withIndex()) {
            val c0 = firstBtnCol + i * per
            val cx = if (tall && bwc >= 2) x + w * (i + 0.5f) / btn.size else (c0 + per / 2f) * cw
            when (what) {
                "prev" -> { g.triangle(cx + bs * 0.2f, by, bs, -1, col); g.rect(cx - bs * 0.9f, by - bs, max(1f, bs * 0.3f), bs * 2, col) }
                "play" -> if (m?.playing == true) {
                    g.rect(cx - bs * 0.7f, by - bs, bs * 0.5f, bs * 2, col); g.rect(cx + bs * 0.2f, by - bs, bs * 0.5f, bs * 2, col)
                } else g.triangle(cx, by, bs, 1, col)
                "next" -> { g.triangle(cx - bs * 0.2f, by, bs, 1, col); g.rect(cx + bs * 0.6f, by - bs, max(1f, bs * 0.3f), bs * 2, col) }
            }
        }
        if (tall && bwc >= 2) {
            // przyciski w dolnym pasie: dolne wiersze siatki dzielone na trzy części
            val out = ArrayList<Pair<Int, String>>()
            for (c in b.x until b.x + b.w) {
                val third = (((c - b.x) + 0.5f) / b.w * btn.size).toInt().coerceIn(0, btn.size - 1)
                out.add(-(c + 1) to btn[third])   // ujemna kolumna = tylko dolne wiersze
            }
            return out
        }
        return btn.flatMapIndexed { i, wh -> (0 until per).map { k -> (firstBtnCol + i * per + k) to wh } }
    }

    /** Dymek Mochi: temat (mała linijka) i wypowiedź zawinięta w tyle wierszy, ile się zmieści. */
    private fun talkBlock(ctx: Context, g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float): Talk? {
        val t = MochiTalk.current(ctx, cfg, snap)
        val ts = g.font(10f, h * 0.2f / g.capRatio(false))
        val head = "♥ " + (t?.title?.takeIf { it.isNotBlank() } ?: MochiState.load(ctx).name)
        g.text(g.ellipsize(head, ts, w), x, y, ts, cfg.accentColor)
        val top = y + g.cap(ts) + g.dp(8f)
        val text = t?.text ?: if (TalkPrefs.on(ctx)) "Mochi myśli, co powiedzieć…" else "Mochi milczy (włącz „Mochi mówi” w ustawieniach)."
        var s = g.font(13f, (y + h - top) * 0.5f / g.capRatio(false))
        var lines: List<String>
        while (true) {
            val lineH = g.cap(s) * 1.75f
            val maxLines = max(1, ((y + h - top + g.cap(s) * 0.75f) / lineH).toInt())
            lines = TextWrap.wrap({ str -> g.width(str, s) }, text, w, maxLines)
            if (lines.isEmpty() || !lines.last().endsWith("…") || s <= g.dp(10f)) break
            s = max(g.dp(10f), s - g.dp(0.5f))
        }
        var cy = top
        for (l in lines) { g.text(l, x, cy, s, cfg.textColor); cy += g.cap(s) * 1.75f }
        return t
    }

    // kolory stanów czytelne na jasnym i ciemnym tle
    private fun light(g: Px, cfg: Config) = g.lum(cfg.bgColor) > 0.6f && cfg.bgAlpha > 40
    private fun soonCol(g: Px, cfg: Config) = if (light(g, cfg)) 0xFFB06A00.toInt() else 0xFFFFD84D.toInt()
    private fun okCol(g: Px, cfg: Config) = if (light(g, cfg)) 0xFF13815A.toInt() else 0xFF50E3A4.toInt()
    private fun warnCol(g: Px, cfg: Config) = if (light(g, cfg)) 0xFFB35A00.toInt() else 0xFFFFB45A.toInt()
    private fun badCol(g: Px, cfg: Config) = if (light(g, cfg)) 0xFFC0263A.toInt() else 0xFFFF6B7A.toInt()

    /** Wynik rysowania odjazdów: wiersze (środek, odjazd z moich przystanków albo null = „w pobliżu”) i miejsca przycisków. */
    /** Wiersz w widgecie: środek (y) i to, co otwiera znacznik › (odjazd z moich przystanków albo kurs z „w pobliżu”). */
    private class DepRow(val mid: Float, val h: Float, val dep: Ztm.Departure?, val net: Planner.NetDep?)
    private class DepRows(val rows: List<DepRow>, val pinX: Float, val pinY: Float, val planX: Float, val nearbyDefault: Boolean)

    /** Wiersz odjazdu: znaczek linii, kierunek, czas (zielony = na żywo) i opóźnienie. */
    private fun depLine(g: Px, cfg: Config, x: Float, w: Float, mid: Float, s: Float, rowH: Float,
                        line: String, color: Int, tram: Boolean, head: String, wait: String, delay: String?, live: Boolean, canceled: Boolean,
                        chevron: Boolean = true) {
        // znacznik › po prawej: „dotknij wiersza, żeby zobaczyć ten kurs” (nagłówek i tło otwierają wyszukiwarkę)
        val chW = if (chevron) g.dp(14f) else 0f
        if (chevron) {
            val cs = s * 0.95f
            g.card(x + w - chW + g.dp(2f), mid - g.cap(cs) / 2 - g.dp(4f), chW - g.dp(2f), g.cap(cs) + g.dp(8f), g.withAlpha(cfg.textColor, 34), null, if (g.pixel) 0f else g.dp(5f))
            g.text("›", x + w - chW / 2 + g.dp(1f), mid - g.cap(cs) / 2, cs, cfg.accentColor, Paint.Align.CENTER)
        }
        @Suppress("NAME_SHADOWING") val w = w - chW - (if (chevron) g.dp(4f) else 0f)
        val bs = s * 0.92f
        val bw = max(g.width("000", bs, true), g.width(line, bs, true)) + g.dp(10f)
        val bh = min(rowH - g.dp(5f), g.cap(bs) + g.dp(10f))
        g.card(x, mid - bh / 2, bw, bh, color, null, if (g.pixel) 0f else g.dp(if (tram) 4f else 9f))
        g.text(g.ellipsize(line, bs, bw - g.dp(4f), true), x + bw / 2, mid - g.cap(bs, true) / 2, bs, Colors.onColor(color), Paint.Align.CENTER, big = true)
        val ww = g.width(wait, s, true)
        val timeCol = if (canceled) g.withAlpha(cfg.textColor, 120) else if (live) okCol(g, cfg) else cfg.textColor
        g.text(wait, x + w, mid - g.cap(s, true) / 2, s, timeCol, Paint.Align.RIGHT, big = true)
        var rightUsed = ww
        if (delay != null) {
            val ds = s * 0.72f
            val dw = g.width(delay, ds)
            g.text(delay, x + w - ww - g.dp(5f), mid - g.cap(ds) / 2, ds, if (delay.startsWith("+")) warnCol(g, cfg) else okCol(g, cfg), Paint.Align.RIGHT)
            rightUsed += dw + g.dp(5f)
        }
        val hx = x + bw + g.dp(7f)
        val hw = w - bw - g.dp(7f) - rightUsed - g.dp(7f)
        if (hw > g.dp(20f)) g.text(g.ellipsize(head, s, hw), hx, mid - g.cap(s) / 2, s, if (canceled) g.withAlpha(cfg.textColor, 120) else cfg.textColor, strike = canceled)
    }

    /**
     * Odjazdy ZTM: najbliższy przystanek (z ostatniej dokładnej pozycji, gdy włączone) i moje przystanki.
     * W nagłówku przycisk 📍 (przystanki w pobliżu z GPS) i 🧭 (wyszukiwarka połączeń).
     */
    private fun departuresBlock(ctx: Context, g: Px, cfg: Config, x: Float, y: Float, w: Float, h: Float): DepRows {
        val out = ArrayList<DepRow>()
        val groups = Ztm.groups(ctx)
        val ts = g.font(10.5f, h * 0.12f / g.capRatio(false))
        val now = System.currentTimeMillis()
        // najbliższy przystanek: sieć wczytana w pamięci + pozycja nie starsza niż 45 min
        val net = if (Ztm.widgetNearby(ctx)) (Ztm.netCached() ?: if (Ztm.hasNet(ctx)) Ztm.net(ctx) else null) else null
        val fix = if (net != null) (try { GeoFix.quick(ctx, 20 * 60_000L, 150f) } catch (_: Throwable) { null } ?: GeoFix.saved(ctx, 45 * 60_000L)) else null
        // najbliższy przystanek — chyba że to jeden z moich (wtedy i tak jest niżej)
        val near = if (net != null && fix != null) Planner.nearbyStops(net, fix.lat, fix.lon, 700.0, 1).firstOrNull()?.takeIf { n -> groups.none { it.name == n.first } } else null
        // przyciski w nagłówku: 🧭 wyszukiwarka i 📍 w pobliżu (ikony, ok. 1,5 wysokości tekstu)
        val iconS = g.cap(ts) + g.dp(5f)
        val pinW = iconS * 2 + g.dp(14f)
        val pinX = x + w - pinW
        g.icon(g.cfgCtx, "mi:directions", x + w - iconS * 2 - g.dp(10f), y - g.dp(2.5f), iconS, cfg.accentColor)
        g.icon(g.cfgCtx, "mi:my_location", x + w - iconS, y - g.dp(2.5f), iconS, cfg.accentColor)
        if (groups.isEmpty() && near == null) {
            g.text("Odjazdy ZTM", x, y, ts, cfg.accentColor)
            val s = g.font(12f, h * 0.15f / g.capRatio(false))
            val msg = when {
                !Ztm.hasStatic(ctx) -> "Dotknij, by pobrać rozkład — pokażę odjazdy na żywo i połączenia."
                else -> "Dotknij 📍, by zobaczyć przystanki w pobliżu, albo dodaj swoje przystanki."
            }
            val lines = TextWrap.wrap({ t -> g.width(t, s) }, msg, w, 3)
            var cy = y + g.cap(ts) + g.dp(10f)
            for (l in lines) { g.text(l, x, cy, s, cfg.textColor); cy += g.cap(s) * 1.8f }
            return DepRows(out, x + w - iconS - g.dp(4f), y, pinX, true)
        }
        val live = Ztm.rtAge() in 0..150_000L
        val s = g.font(13f, h * 0.1f / g.capRatio(false))
        val rowH = max(g.cap(s) * 2.3f, g.dp(24f))
        var cy = y
        val sections = (if (near != null) 1 else 0) + groups.size
        var first = true
        fun headerLine(name: String) {
            val liveTxt = if (live) "● na żywo" else "rozkład"
            val reserve = if (first) pinW + g.dp(6f) else 0f
            val lw = g.width(liveTxt, ts)
            g.text(g.ellipsize(name, ts, w - lw - reserve - g.dp(8f)), x, cy, ts, cfg.accentColor)
            g.text(liveTxt, x + w - reserve, cy, ts, if (live) okCol(g, cfg) else g.withAlpha(cfg.textColor, 150), Paint.Align.RIGHT)
            cy += g.cap(ts) + g.dp(7f)
            first = false
        }
        fun perFor(isLast: Boolean): Int {
            val room = ((y + h - cy) / rowH).toInt()
            return if (sections > 1) maxOf(1, minOf(room, if (isLast) room else maxOf(2, room / sections))) else room
        }
        if (near != null && net != null) {
            val (name, ids, m) = near
            val walk = Math.ceil(Planner.walkSec(m, Planner.loadOpts(ctx).walkSpeed) / 60.0).toInt().coerceAtLeast(1)
            val full = "$name · $walk min pieszo"
            headerLine(if (g.width(full, ts) + g.width("● na żywo", ts) + pinW + g.dp(14f) <= w) full else name)
            val per = perFor(groups.isEmpty())
            val deps = Planner.departures(net, ids, now, per, 1)
            if (deps.isEmpty()) { g.text(g.ellipsize("Brak odjazdów do 90 min", s, w), x, cy + (rowH - g.cap(s)) / 2, s, g.withAlpha(cfg.textColor, 160)); cy += rowH }
            for (d in deps) {
                if (cy + rowH > y + h + g.dp(1f)) break
                val mid = cy + rowH / 2
                val m2 = ((d.time - now) / 60_000L).toInt()
                val wait = when { m2 <= 0 -> "teraz"; m2 < 60 -> "$m2 min"; else -> android.text.format.DateFormat.format("HH:mm", d.time).toString() }
                val dl = d.delay?.let { v -> val mm = Math.round(v / 60f); when { abs(v) < 45 -> null; mm > 0 -> "+$mm"; else -> "$mm" } }
                depLine(g, cfg, x, w, mid, s, rowH, Planner.lineOf(net, d.pat), Planner.colorOf(net, d.pat), Planner.isTram(net, d.pat), net.patHead[d.pat], wait, dl, d.live, d.canceled)
                out += DepRow(mid, rowH, null, d)
                cy += rowH
            }
            cy += g.dp(4f)
        }
        for (grp in groups) {
            if (cy + g.cap(ts) + rowH > y + h + g.dp(2f)) break
            headerLine(grp.name)
            val per = perFor(grp === groups.last())
            val deps = Ztm.departures(ctx, grp, now, per)
            if (deps.isEmpty()) {
                if (Ztm.index(ctx) == null) g.skeleton(x, cy, w, rowH * 3, 3, cfg.textColor)
                else g.text(g.ellipsize("Brak odjazdów do 2 h", s, w), x, cy + (rowH - g.cap(s)) / 2, s, g.withAlpha(cfg.textColor, 190))
                cy += rowH
            }
            for (d in deps) {
                if (cy + rowH > y + h + g.dp(1f)) break
                val mid = cy + rowH / 2
                depLine(g, cfg, x, w, mid, s, rowH, d.trip.line, Ztm.lineColor(d.trip), Ztm.isTram(d.trip), d.trip.head, Ztm.fmtWait(d, now), Ztm.fmtDelay(d), d.live, d.canceled)
                out += DepRow(mid, rowH, d, null)
                cy += rowH
            }
            cy += g.dp(4f)
        }
        return DepRows(out, x + w - iconS - g.dp(4f), y, pinX, near != null && groups.isEmpty())
    }

    /** Nagłówki wiadomości; zwraca (środek wiersza, link). */
    private class NewsRow(val top: Float, val bottom: Float, val item: NewsItem)

    private fun newsBlock(ctx: Context, g: Px, cfg: Config, x: Float, y: Float, w: Float, h: Float, local: Boolean = false): List<NewsRow> {
        val ts = g.font(10.5f, h * 0.1f / g.capRatio(false))
        g.icon(g.cfgCtx, "mi:newspaper", x, y - g.dp(1.5f), g.cap(ts) + g.dp(3f), cfg.accentColor)
        val key = if (local) "local" else "news"
        // nagłówek: tytuł + kiedy pobrano (po prawej, przygaszone)
        val fetched = NewsRepository.lastFetch(ctx, key)
        val now = System.currentTimeMillis()
        val ageTxt = if (fetched > 0L) NewsRepository.ago(fetched, now) else ""
        val aw = if (ageTxt.isNotEmpty()) g.width(ageTxt, ts * 0.9f) else 0f
        val tx = x + g.cap(ts) + g.dp(8f)
        g.text(g.ellipsize(if (local) "Poznań i okolice" else "Wiadomości", ts, w - (tx - x) - aw - g.dp(8f)), tx, y, ts, cfg.accentColor)
        if (ageTxt.isNotEmpty() && aw < w * 0.45f) g.text(ageTxt, x + w, y + (g.cap(ts) - g.cap(ts * 0.9f)), ts * 0.9f, g.withAlpha(cfg.textColor, 140), Paint.Align.RIGHT)
        val items = NewsRepository.widgetItems(ctx, local)
        var cy = y + g.cap(ts) + g.dp(10f)
        val out = ArrayList<NewsRow>()
        if (items.isEmpty()) {
            val err = NewsRepository.lastError(ctx, key)
            val msg = when {
                err != null && fetched == 0L -> "Brak połączenia — spróbuję za chwilę"
                else -> if (local) "Pobieram wiadomości z Poznania…" else "Pobieram nagłówki…"
            }
            val ms = g.font(12f, h * 0.09f / g.capRatio(false))
            if (err == null || fetched > 0L) { g.skeleton(x, cy, w, y + h - cy, 4, cfg.textColor); return out }
            for (l in TextWrap.wrap({ t -> g.width(t, ms) }, msg, w, 2)) { g.text(l, x, cy, ms, g.withAlpha(cfg.textColor, 200)); cy += g.cap(ms) * 1.8f }
            return out
        }
        val s = g.font(12f, h * 0.09f / g.capRatio(false))
        val lineH = g.cap(s) * 1.7f
        val meta = NewsRepository.wMeta(ctx)
        val ms = s * 0.78f
        val maxL = NewsRepository.wLines(ctx)
        for (item in items) {
            if (cy + g.cap(s) > y + h) break
            // ile linii się zmieści (ostatni nagłówek może być krótszy, ale nigdy nie wychodzi poza klocek)
            var fit = 1
            while (fit < maxL && cy + lineH * fit + g.cap(s) <= y + h) fit++
            val lines = TextWrap.wrap({ str -> g.width(str, s) }, item.text, w - g.dp(9f), fit)
            val metaTxt = if (meta) listOf(item.source, NewsRepository.ago(item.at, now)).filter { it.isNotEmpty() }.joinToString(" · ") else ""
            val textBottom = cy + lineH * (lines.size - 1) + g.cap(s)
            val showMeta = metaTxt.isNotEmpty() && textBottom + g.dp(5f) + g.cap(ms) <= y + h
            val barH = (if (showMeta) textBottom + g.dp(5f) + g.cap(ms) else textBottom) - cy + g.dp(2f)
            g.rect(x, cy - g.dp(1f), max(1f, g.dp(2.5f)), barH, g.withAlpha(cfg.accent2Color, 200))
            var ly = cy
            for (l in lines) { g.text(l, x + g.dp(8f), ly, s, cfg.textColor); ly += lineH }
            if (showMeta) g.text(g.ellipsize(metaTxt, ms, w - g.dp(9f)), x + g.dp(8f), textBottom + g.dp(5f), ms, g.withAlpha(cfg.textColor, 150))
            out += NewsRow(cy, cy + barH, item)
            cy += barH + g.dp(7f)
        }
        return out
    }

    /**
     * Pogoda w skrócie: pilne na górze w kolorze akcentu, reszta zmienia się co minutę (kolejne ciekawostki),
     * żeby klocek nie był za każdym razem taki sam.
     */
    private fun factsBlock(g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
        val all = WeatherFacts.build(snap.weather, cfg.fahrenheit, snap.nowMs)
        val ts = g.font(10.5f, h * 0.16f / g.capRatio(false))
        val s = g.font(13f, h * 0.17f / g.capRatio(false))
        // nagłówek tylko wtedy, gdy pod nim zmieszczą się co najmniej dwie ciekawostki
        val withHead = h >= g.cap(ts) + g.dp(9f) + g.cap(s) * 3.2f
        var cy = y
        if (withHead) { g.text("Pogoda w skrócie", x, y, ts, cfg.accentColor); cy += g.cap(ts) + g.dp(9f) }
        else cy += max(0f, (h - g.cap(s) * 2.9f) / 2f).coerceAtMost(g.dp(4f))
        if (all.isEmpty()) { g.skeleton(x, cy, w, y + h - cy, 2, cfg.textColor); return }
        val urgent = all.filter { it.urgent }
        val rest = all.filterNot { it.urgent }
        val slots = max(1, ((y + h - cy + g.cap(s) * 0.85f) / (g.cap(s) * 1.85f)).toInt())
        val start = if (rest.isEmpty()) 0 else ((snap.nowMs / 60_000L) % rest.size).toInt()
        val shown = (urgent + List(rest.size) { rest[(start + it) % rest.size] }).take(slots)
        for (f in shown) {
            if (cy + g.cap(s) > y + h) break
            g.rect(x, cy + g.cap(s) * 0.25f, g.dp(3f), g.cap(s) * 0.6f, if (f.urgent) cfg.accentColor else g.withAlpha(cfg.textColor, 120))
            val col = if (f.urgent) cfg.accentColor else cfg.textColor
            // zawija się do wolnych wierszy zamiast ucinać; w wąskim klocku lepiej jedna cała informacja niż trzy ucięte
            val lines = TextWrap.wrap({ t -> g.width(t, s) }, f.text, w - g.dp(9f), max(1, ((y + h - cy) / (g.cap(s) * 1.7f)).toInt()).coerceAtMost(3))
            for (l in lines) { g.text(l, x + g.dp(9f), cy, s, col); cy += g.cap(s) * 1.7f }
            cy += g.cap(s) * 0.15f
        }
    }

    /** „Dziś”: najprostsze informacje, jedna pod drugą; zawijane, nigdy nie wychodzą poza klocek. */
    private fun todayBlock(ctx: Context, g: Px, cfg: Config, snap: Snapshot, x: Float, y: Float, w: Float, h: Float) {
        val ts = g.font(10.5f, h * 0.12f / g.capRatio(false)); val s = g.font(13f, h * 0.13f / g.capRatio(false))
        var cy = y
        if (h >= g.cap(ts) + g.dp(9f) + g.cap(s) * 3.2f) { g.text("Dziś", x, y, ts, cfg.accentColor); cy += g.cap(ts) + g.dp(9f) }
        val list = Today.lines(ctx, snap, widget = true)
        if (list.isEmpty()) { g.skeleton(x, cy, w, y + h - cy, 3, cfg.textColor); return }
        val ic = g.cap(s) + g.dp(5f); val tx = x + ic + g.dp(6f); val lh = g.cap(s) * 1.7f
        for (l in list) {
            val fit = ((y + h - cy - g.cap(s)) / lh).toInt() + 1
            if (cy + g.cap(s) > y + h || fit < 1) break
            val lines = TextWrap.wrap({ t -> g.width(t, s) }, l.short.ifEmpty { l.text }, w - (tx - x), fit.coerceAtMost(2))
            g.icon(g.cfgCtx, "mi:" + l.icon, x, cy - g.dp(2.5f), ic, if (l.urgent) cfg.accentColor else cfg.accent2Color)
            for (q in lines) { g.text(q, tx, cy, s, cfg.textColor); cy += lh }
            cy += g.dp(4f)
        }
    }

    private fun ratesBlock(ctx: Context, g: Px, cfg: Config, x: Float, y: Float, w: Float, h: Float) {
        val ts = g.font(10.5f, h * 0.14f / g.capRatio(false))
        g.text("Kursy NBP", x, y, ts, cfg.accentColor)
        val r = NewsRepository.rates(ctx)
        var cy = y + g.cap(ts) + g.dp(10f)
        if (r.isEmpty()) {
            if (NewsRepository.lastError(ctx, "rates") == null) g.skeleton(x, cy, w, y + h - cy, 3, cfg.textColor)
            else g.text(g.ellipsize("Brak połączenia — spróbuję później", ts, w), x, cy, ts, g.withAlpha(cfg.textColor, 200))
            return
        }
        val s = g.font(13f, (y + h - cy) / r.size * 0.55f / g.capRatio(false))
        for (item in r) {
            if (cy + g.cap(s) > y + h) break
            val col = when { item.text.endsWith("▲") -> okCol(g, cfg); item.text.endsWith("▼") -> badCol(g, cfg); else -> cfg.textColor }
            g.text(g.ellipsize(item.text, s, w), x, cy, s, col)
            cy += g.cap(s) * 1.9f
        }
    }

    /** Kafelki: siatka w komórkach klocka. Zwraca komórki → kafelek. */
    private fun tiles(ctx: Context, g: Px, cfg: Config, snap: Snapshot, b: Block, widgetId: Int, x: Float, y: Float, w: Float, h: Float, cw: Float, ch: Float, start: Int = 0): Map<Pair<Int, Int>, Tile> {
        // kolejne klocki kafelków pokazują kolejne kafelki z listy (nie w kółko te same)
        val list = Tiles.load(ctx, widgetId).let { if (start < it.size) it.drop(start) else it }
        // kafelek ok. 72 dp; liczba kolumn/wierszy musi dzielić komórki klocka
        fun pick(cells: Int, size: Float): Int {
            val want = max(1f, size / g.dp(72f))
            return (1..cells).filter { cells % it == 0 }.minByOrNull { abs(it - want) } ?: 1
        }
        val cols = pick(b.w, w)
        val rows = pick(b.h, h)
        val tw = w / cols
        val th = h / rows
        val out = HashMap<Pair<Int, Int>, Tile>()
        var i = 0
        // pojedyncza ikona narzędzia/aplikacji: wygląda jak zwykła ikona — kafelek, a pod nim podpis (jak w launcherze)
        val single = list.size == 1 || (rows * cols == 1)
        if (single && list.isNotEmpty() && list[0].showLabel && list[0].label.isNotBlank() && w >= g.dp(40f) && h >= g.dp(48f)) {
            val t = list[0]
            val ls = g.dp(11.5f).coerceAtMost(h * 0.16f)
            val s = min(w * 0.78f, h - g.cap(ls) * 2.6f - g.dp(4f))
            val bx = x + (w - s) / 2
            val by = y + (h - s - g.cap(ls) * 2.4f) / 2
            val fill = if (t.color != 0) t.color else g.withAlpha(cfg.textColor, if (g.lum(cfg.bgColor) < 0.5f) 26 else 40)
            g.card(bx, by, s, s, fill, if (g.pixel) cfg.accentColor else null, if (g.pixel) 0f else s * (0.22f + cfg.radius * 0.03f))
            val iconS = s * 0.62f
            val fg = if (t.color != 0) (if (g.lum(t.color) > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt()) else cfg.textColor
            val appIcon = if (t.icon == "app") Tiles.appIcon(ctx, t.action) else null
            g.icon(ctx, t.icon, bx + (s - iconS) / 2, by + (s - iconS) / 2, iconS, if (t.color != 0) fg else cfg.accentColor, appIcon)
            val txt = g.ellipsize(t.label, ls, w - g.dp(2f))
            val ty = by + s + g.cap(ls) * 0.9f
            // cień pod podpisem, żeby był czytelny na każdej tapecie (jak podpisy ikon w launcherze)
            g.text(txt, x + w / 2 + g.dp(0.8f), ty + g.dp(0.8f), ls, 0x99000000.toInt(), Paint.Align.CENTER)
            g.text(txt, x + w / 2, ty, ls, 0xFFFFFFFF.toInt(), Paint.Align.CENTER)
            for (rr in 0 until b.h) for (cc in 0 until b.w) out[(b.x + cc) to (b.y + rr)] = t
            return out
        }
        for (r in 0 until rows) for (c in 0 until cols) {
            val t = list.getOrNull(i++) ?: continue
            val tx = x + c * tw
            val ty = y + r * th
            val gap = g.dp(3f)
            val s = min(tw, th) - 2 * gap
            val bx = tx + (tw - s) / 2
            val by = ty + (th - s) / 2
            val fill = if (t.color != 0) t.color else g.withAlpha(cfg.textColor, if (g.lum(cfg.bgColor) < 0.5f) 26 else 40)
            val on = t.action == "torch" && snap.torchOn
            g.card(bx, by, s, s, if (on) 0xFFFFE27A.toInt() else fill, if (g.pixel) cfg.accentColor else null, if (g.pixel) 0f else s * (0.12f + cfg.radius * 0.05f))
            val label = t.showLabel && t.label.isNotBlank() && s > g.dp(52f)
            val ls = min(g.dp(10f), s * 0.14f)
            val iconS = if (label) s * 0.5f else s * 0.62f
            val fg = if (t.color != 0) (if (g.lum(t.color) > 0.6f) 0xFF1A1420.toInt() else 0xFFFFFFFF.toInt()) else if (on) 0xFF3B2A4A.toInt() else cfg.textColor
            val iy = by + (if (label) s * 0.14f else (s - iconS) / 2)
            val appIcon = if (t.icon == "app") Tiles.appIcon(ctx, t.action) else null
            g.icon(ctx, t.icon, bx + (s - iconS) / 2, iy, iconS, if (t.color != 0) fg else cfg.accentColor, appIcon)
            if (label) g.text(g.ellipsize(t.label, ls, s - g.dp(6f)), bx + s / 2, by + s - g.cap(ls) - s * 0.1f, ls, fg, Paint.Align.CENTER)
            // komórki siatki pod tym kafelkiem
            for (rr in 0 until b.h / rows) for (cc in 0 until b.w / cols) out[(b.x + c * (b.w / cols) + cc) to (b.y + r * (b.h / rows) + rr)] = t
        }
        return out
    }
}
