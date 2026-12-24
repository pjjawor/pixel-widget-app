package com.pixelwidget.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Build
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.WidgetKind
import kotlin.math.roundToInt

/** Rozmiary widgetów w pikselach i pamięć, którą wolno zająć bitmapom. */
object WidgetSizes {
    fun sizeFor(ctx: Context, mgr: AppWidgetManager, id: Int, kind: WidgetKind = WidgetKind.CLOCK): Pair<Int, Int> {
        val o = mgr.getAppWidgetOptions(id)
        val land = ctx.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        var wDp = if (land) o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0) else o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        var hDp = if (land) o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) else o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
        var src = "min/max"
        // Android 12+: ekran główny podaje dokładne rozmiary (pionowo i poziomo) — bez nich obraz bywa rozciągany,
        // przez co jest nieostry, a natywna godzina nie trafia w swoje miejsce
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                @Suppress("DEPRECATION")
                val sizes = o.getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                val ok = sizes?.filter { it.width > 10f && it.height > 10f }
                if (!ok.isNullOrEmpty()) {
                    val pick = if (land) ok.minByOrNull { it.height / it.width } else ok.maxByOrNull { it.height / it.width }
                    if (pick != null) { wDp = pick.width.roundToInt(); hDp = pick.height.roundToInt(); src = "dokładny" }
                }
            } catch (_: Throwable) {
            }
        }
        if (wDp <= 0) wDp = kind.defW
        if (hDp <= 0) hDp = kind.defH
        try { ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit().putString("size_$id", "$wDp × $hDp dp ($src)").apply() } catch (_: Throwable) {}
        return Pair(wDp, hDp)
    }

    /** Część limitu pamięci obrazów na jeden wariant (przy kilku rozmiarach naraz każdy dostaje mniej). */
    // osobno dla każdego wątku: widgety rysują się w tle, podgląd w ustawieniach na wątku UI
    private val pxBudgetTL = ThreadLocal<Float>()

    internal var pxBudget: Float
        get() = pxBudgetTL.get() ?: 1f
        set(v) = pxBudgetTL.set(v)

    /**
     * Rozmiary, w jakich ekran główny faktycznie pokazuje widget (Android 12+: zwykle pion i poziom,
     * po zmianie rozmiaru — nowe). Każdy dostaje własny, dokładnie dopasowany widok — obraz nie jest
     * rozciągany do innego pola, więc tekst się nie zniekształca ani nie ucina.
     */
    internal fun exactSizes(mgr: AppWidgetManager, id: Int): List<android.util.SizeF> {
        if (Build.VERSION.SDK_INT < 31) return emptyList()
        return try {
            @Suppress("DEPRECATION")
            mgr.getAppWidgetOptions(id).getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                ?.filter { it.width > 10f && it.height > 10f }
                ?.distinctBy { it.width.roundToInt() * 10000 + it.height.roundToInt() }
                ?.take(4) ?: emptyList()
        } catch (_: Throwable) { emptyList() }
    }

    /** limit pikseli bitmapy tła (pamięć przekazywana do launchera) */
    internal fun maxPx(kind: WidgetKind) = when (kind) {
        WidgetKind.PANEL, WidgetKind.DAY, WidgetKind.WEEK, WidgetKind.TASKS -> 1_600_000
        WidgetKind.MOCHI -> 500_000
        WidgetKind.CLOCK_MOCHI, WidgetKind.CLOCK -> 1_800_000
        else -> 1_100_000
    }
}
