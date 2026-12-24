package com.pixelwidget.data.settings

import android.content.Context
import android.content.SharedPreferences

/**
 * Pamięć ustawień widgetów: każdy zapis ustawień (wygląd, układ klocków) zapamiętuje je jako wzór dla danego
 * rodzaju widgetu — także przy usuwaniu widgetu. Nowo dodany widget tego rodzaju startuje od wzoru,
 * a nie od ustawień domyślnych (np. po usunięciu i ponownym dodaniu widgetu nic nie trzeba ustawiać od nowa).
 * Istniejące widgety nie są nigdy nadpisywane.
 */
object WidgetMemory {
    private const val SEEN = "seenWidgets"
    private const val SEEN_INIT = "seenInit"

    private fun tpl(ctx: Context, kind: WidgetKind) = ctx.getSharedPreferences("pixelwidget_tpl_${kind.name}", Context.MODE_PRIVATE)
    private fun g(ctx: Context) = ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE)

    /** Ustawienia widgetu [id]; jeśli to nowy widget — najpierw przejmuje zapamiętany wzór. */
    fun prefs(ctx: Context, id: Int, kind: WidgetKind?): SharedPreferences {
        adopt(ctx, id, kind)
        return ctx.getSharedPreferences(Config.widgetPrefs(id), Context.MODE_PRIVATE)
    }

    /** Pierwsze zetknięcie z widgetem [id]: nowy i pusty → kopiuje wzór jego rodzaju. Idempotentne. */
    fun adopt(ctx: Context, id: Int, kind0: WidgetKind? = null) {
        if (id <= 0) return
        val gp = g(ctx)
        val seen = gp.getStringSet(SEEN, emptySet())!!
        if (id.toString() in seen) return
        val e = gp.edit()
        if (!gp.getBoolean(SEEN_INIT, false)) {
            // pierwsze uruchomienie tej funkcji: istniejące widgety są „stare” — nic im nie zmieniamy
            val all = Widgets.all(ctx).map { it.first.toString() }.toMutableSet()
            all += id.toString()
            e.putBoolean(SEEN_INIT, true).putStringSet(SEEN, all).apply()
            return
        }
        val kind = kind0 ?: Widgets.kindOf(ctx, id)
        val w = ctx.getSharedPreferences(Config.widgetPrefs(id), Context.MODE_PRIVATE)
        if (!w.contains("themeId") && !w.contains("layout")) {
            val t = tpl(ctx, kind).all
            if (t.isNotEmpty()) {
                val we = w.edit()
                for ((k, v) in t) put(we, k, v)
                we.commit()
            }
        }
        e.putStringSet(SEEN, seen + id.toString()).apply()
    }

    /** Zapamiętaj ustawienia widgetu [id] jako wzór jego rodzaju. */
    fun remember(ctx: Context, id: Int, kind0: WidgetKind? = null) {
        if (id <= 0) return
        val kind = kind0 ?: Widgets.kindOf(ctx, id)
        val w = ctx.getSharedPreferences(Config.widgetPrefs(id), Context.MODE_PRIVATE).all
        if (w.isEmpty()) return
        val te = tpl(ctx, kind).edit().clear()
        for ((k, v) in w) put(te, k, v)
        te.apply()
    }

    fun hasTemplate(ctx: Context, kind: WidgetKind) = tpl(ctx, kind).all.isNotEmpty()

    @Suppress("UNCHECKED_CAST")
    private fun put(e: SharedPreferences.Editor, k: String, v: Any?) {
        if (k.startsWith("size_")) return
        when (v) {
            is String -> e.putString(k, v)
            is Int -> e.putInt(k, v)
            is Long -> e.putLong(k, v)
            is Float -> e.putFloat(k, v)
            is Boolean -> e.putBoolean(k, v)
            is Set<*> -> e.putStringSet(k, v as Set<String>)
        }
    }
}
