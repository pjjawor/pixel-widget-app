package com.pixelwidget.data.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.pixelwidget.core.WidgetRefresh
import com.pixelwidget.data.settings.Config
import kotlin.math.max

/**
 * Reakcje Mochi na niską baterię. Ustawienia (globalne): próg ostrzegania (domyślnie 20%, 0 = wyłączone)
 * i krok (domyślnie co 4%). Poziom 0 = w porządku; 1, 2, 3… = ile kroków poniżej progu.
 * Natężenie 0..1 rośnie, im niżej bateria: 0–⅓ zmartwienie, ⅓–⅔ alarm, powyżej ⅔ panika.
 */
object BatteryMood {
    private const val K_WARN = "batWarn"
    private const val K_STEP = "batStep"
    @Volatile var warn = 20; private set
    @Volatile var step = 4; private set
    /** calm = tylko smutna minka i dymek, normal = krótkie wybuchy paniki, crazy = panika bez przerwy */
    @Volatile var style = "normal"; private set
    private var loaded = false

    /** do kiedy trwa bieżący wybuch paniki (ok. 12 s po przekroczeniu kroku albo włączeniu ekranu) */
    @Volatile var burstUntil = 0L; private set
    private var lastLevel = 0
    private const val BURST_MS = 12_000L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun load(ctx: Context) {
        val p = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        warn = p.getInt(K_WARN, 20).coerceIn(0, 100)
        step = p.getInt(K_STEP, 4).coerceIn(1, 50)
        style = p.getString("batStyle", "normal")!!
        loaded = true
    }

    fun ensure(ctx: Context) { if (!loaded) load(ctx) }

    fun save(ctx: Context, warn: Int, step: Int) {
        ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit()
            .putInt(K_WARN, warn.coerceIn(0, 100)).putInt(K_STEP, step.coerceIn(1, 50)).apply()
        load(ctx)
    }

    fun saveStyle(ctx: Context, s: String) {
        ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit().putString("batStyle", s).apply()
        load(ctx)
    }

    fun bursting(now: Long = System.currentTimeMillis()) = now < burstUntil

    /** Krótki wybuch paniki; po nim widget wraca do spokojnej, zmęczonej Mochi. */
    fun startBurst(ctx: Context) {
        if (style != "normal") return
        val app = ctx.applicationContext
        burstUntil = System.currentTimeMillis() + BURST_MS
        main.postDelayed({ try { WidgetRefresh.redraw(app) } catch (_: Throwable) {} }, BURST_MS + 500L)
    }

    /** Wołane przy rysowaniu Mochi: nowy przekroczony krok = wybuch paniki. */
    fun observe(ctx: Context, battery: Int, charging: Boolean) {
        val l = level(battery, charging)
        if (l == lastLevel) return
        // poziom zapamiętany na stałe: restart procesu aplikacji nie wywołuje ponownej paniki
        val p = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)
        val saved = p.getInt("batLastLvl", 0)
        if (l > saved && l > 0) startBurst(ctx)
        lastLevel = l
        if (l != saved) p.edit().putInt("batLastLvl", l).apply()
    }

    /** Ekran włączony przy niskiej baterii: Mochi przypomina się krótkim wybuchem. */
    fun onScreenOn(ctx: Context) {
        ensure(ctx)
        val (b, c) = read(ctx)
        if (tier(b, c) >= 2) startBurst(ctx)
    }

    /**
     * Czy Mochi może teraz chodzić i z jaką „nerwowością” (-1 = nie chodzi, żeby oszczędzać baterię).
     * Spokojnie: przy niskiej baterii w ogóle nie chodzi. Normalnie: biega tylko w trakcie wybuchu,
     * poza nim przy alarmie i panice siedzi. Szaleńczo: biega cały czas.
     */
    fun walkTier(ctx: Context): Int {
        val t = currentTier(ctx)
        if (t == 0) return 0
        return when (style) {
            "crazy" -> t
            "calm" -> -1
            else -> if (bursting()) t else if (t >= 2) -1 else 1
        }
    }

    /** 0 = bez reakcji, 1.. = numer kroku poniżej progu (przy samym progu już 1). */
    fun level(battery: Int, charging: Boolean): Int {
        if (warn <= 0 || charging || battery !in 0..100 || battery > warn) return 0
        return (warn - battery) / max(1, step) + 1
    }

    /** 0..1 — jak mocno Mochi ma reagować. */
    fun intensity(battery: Int, charging: Boolean): Float {
        if (level(battery, charging) == 0) return 0f
        val frac = (warn - battery).toFloat() / max(1, warn)
        return (0.15f + 0.85f * frac).coerceIn(0f, 1f).let { if (battery <= 5) 1f else it }
    }

    /** 0 brak, 1 zmartwienie, 2 alarm, 3 panika */
    fun tier(battery: Int, charging: Boolean): Int {
        val i = intensity(battery, charging)
        return when { i <= 0f -> 0; i < 0.34f -> 1; i < 0.67f -> 2; else -> 3 }
    }

    /** Odczyt baterii bez rejestrowania odbiornika (sticky broadcast), z pamięcią na 30 s. */
    private var cacheAt = 0L
    private var cache = -1 to false
    fun read(ctx: Context): Pair<Int, Boolean> {
        val now = System.currentTimeMillis()
        if (now - cacheAt < 30_000L) return cache
        val i: Intent? = try { ctx.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Throwable) { null }
        if (i != null) {
            val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val pct = if (lvl >= 0 && sc > 0) lvl * 100 / sc else -1
            cache = pct to (st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL)
            cacheAt = now
        }
        return cache
    }

    fun currentTier(ctx: Context): Int { ensure(ctx); val (b, c) = read(ctx); return tier(b, c) }

    /** Teksty: im niżej, tym bardziej dramatycznie. */
    fun bubble(battery: Int, tier: Int, seed: Long): String {
        val l = when (tier) {
            1 -> listOf("bateria $battery%…", "podładujesz mnie? $battery%", "$battery%… robię się słaba", "głodna prądu: $battery%")
            2 -> listOf("BATERIA $battery%! ⚡", "ŁADOWARKA! $battery%!", "$battery%!! szybko!", "prąąądu! $battery%")
            else -> listOf("AAA! $battery%!!!", "GASNĘ! $battery%!!", "RATUNKU! $battery%!", "ŁADOWARKA!!! $battery%", "$battery%!! PANIKA!")
        }
        return l[((seed % l.size + l.size) % l.size).toInt()]
    }

    /** Czy Mochi akurat szaleje (styl „szaleńczo” albo trwa krótki wybuch paniki). */
    fun wild(now: Long = System.currentTimeMillis()) = style == "crazy" || (style == "normal" && bursting(now))

    fun talkText(battery: Int, tier: Int): String = if (!wild()) {
        if (tier >= 3) "Bateria $battery% — podłącz ładowarkę." else "Bateria $battery% — warto podładować."
    } else when (tier) {
        1 -> "$battery% baterii — podładuj mnie!"
        2 -> "Już $battery%! ⚡ Szukaj ładowarki!"
        else -> "AAA! $battery%!!! ŁADOWARKA!!!"
    }

    /** Czy pokazać scenę baterii w tej chwili (zmartwienie co trzecie 30 s, alarm co drugie, panika zawsze). */
    fun showNow(tier: Int, now: Long): Boolean {
        val slot = now / 30_000L
        return when (tier) { 0 -> false; 1 -> slot % 3 == 0L; 2 -> slot % 2 == 0L; else -> true }
    }
}
