package com.pixelwidget.widget.tiles

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.ThemeSpec
import com.pixelwidget.data.settings.Themes
import com.pixelwidget.data.settings.WidgetKind
import com.pixelwidget.nav.Extra
import com.pixelwidget.nav.Screen
import com.pixelwidget.widget.render.Icons

/**
 * Narzędzia aplikacji: każde można otworzyć, przejść do jego ustawień albo dodać skrót na ekran
 * (ikona-widget w stylu motywu, skrót systemowy, skrót w menu ikony aplikacji).
 */
object Tools {
    /**
     * [page] = podstrona ustawień narzędzia (SettingsActivity).
     */
    class Tool(val id: String, val name: String, val glyph: String, val desc: String, val page: String?,
               /** widoczne w siatce narzędzi (false = to ustawienie, dostępne w „Ustawieniach”, a jako ikona/skrót dalej działa) */
               val hub: Boolean = true,
               /** funkcja eksperymentalna (w fazie testów) — oznaczona w siatce i na ekranie narzędzia */
               val beta: Boolean = false)

    val ALL: List<Tool> = listOf(
        Tool("transit", "Trasa i odjazdy", "directions_bus", "Skąd → dokąd, odjazdy z przystanków, rozkład dnia", "transit"),
        Tool("map", "Mapa pojazdów", "map", "Tramwaje i autobusy ZTM na żywo", "transit"),
        Tool("weather", "Pogoda", "wb_cloudy", "Prognoza godzinowa, opady, ciekawostki pogodowe", "location"),
        Tool("todo", "Zadania", "checklist", "Lista zadań", "tasks"),
        Tool("notes", "Notatka", "edit_note", "Szybka notatka", "tasks"),
        Tool("today", "Dziś", "today", "Najważniejsze na dziś: pogoda, co ubrać, plan, odjazdy, święta", null),
        Tool("news", "Wiadomości", "newspaper", "Nagłówki z kraju i Poznania, czytanie bez reklam", "news"),
        Tool("ssh", "Klient SSH", "terminal", "Terminal, serwery, zapisane komendy, pliki (SFTP)", null),
        Tool("net", "Sieć", "lan", "Wi‑Fi i IP, ping, porty, DNS, skan sieci, Wake‑on‑LAN", null),
        Tool("notif", "Reguły powiadomień", "notifications_active", "Własne dźwięki, ukrywanie, przypominanie, odpowiedzi, historia", null, beta = true),
        Tool("callrec", "Nagrywanie rozmów", "phone_in_talk", "Telefon, WhatsApp, Messenger — Ty i rozmówca", "callrec", beta = true),
        Tool("screenrec", "Nagrywanie ekranu", "videocam", "Obraz z dźwiękiem telefonu, mikrofonu albo obu", "screenrec", beta = true),
        Tool("recorder", "Dyktafon", "mic", "Notatki głosowe, znaczniki, zamiana na tekst po polsku", "recorder", beta = true),
        Tool("mochi", "Pokój Mochi", "pets", "Zabawa z Mochi", "mochi"),
        Tool("guard", "Strażnik aplikacji", "shield", "Pilnuje, żeby Sync i aplikacja zegarka działały", "guard", hub = false),
        Tool("sync", "Kopia ustawień", "backup", "Eksport i import ustawień do pliku — np. na nowy telefon", "sync", hub = false),
        Tool("style", "Ikona i tapeta", "palette", "Ikona aplikacji i tapeta w stylu motywu", "style", hub = false),
    )

    fun byId(id: String): Tool? = ALL.firstOrNull { it.id == id }

    /** Intent otwierający narzędzie (także dla skrótów systemowych — stąd jawna akcja). */
    fun intent(ctx: Context, id: String): Intent {
        val t = byId(id)
        val i = when (id) {
            "transit" -> Screen.TRANSIT.intent(ctx)
            "weather" -> Screen.WEATHER.intent(ctx)
            "map" -> Screen.VEHICLE_MAP.intent(ctx)
            "notes" -> Screen.NOTE.intent(ctx)
            "todo" -> Screen.TODO.intent(ctx)
            "mochi" -> Screen.MOCHI_ROOM.intent(ctx)
            "screenrec" -> Screen.SCREEN_REC.intent(ctx)
            "callrec" -> Screen.CALL_REC.intent(ctx)
            "recorder" -> Screen.DICT.intent(ctx)
            "net" -> Screen.NET.intent(ctx)
            "ssh" -> Screen.SSH.intent(ctx)
            "notif" -> Screen.NOTIF_RULES.intent(ctx)
            "news" -> Screen.NEWS.intent(ctx)
            "today" -> Screen.TODAY.intent(ctx)
            else -> Screen.SETTINGS.intent(ctx).apply {
                if (t?.page != null) putExtra(Extra.OPEN, t.page)
            }
        }
        return i.setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Intent ustawień narzędzia (null = brak osobnych ustawień). */
    fun settingsIntent(ctx: Context, id: String): Intent? {
        if (id == "screenrec") return Screen.SCREEN_REC.intent(ctx).putExtra(Extra.SETTINGS, true)
        if (id == "callrec") return Screen.CALL_REC.intent(ctx).putExtra("settings", true)
        if (id == "recorder") return Screen.DICT.intent(ctx).putExtra("settings", true)
        if (id == "ssh") return Screen.SSH.intent(ctx).putExtra("tab", 3)
        if (id == "notif") return Screen.NOTIF_RULES.intent(ctx).putExtra("tab", 2)
        if (id == "today") return Screen.TODAY.intent(ctx).putExtra("edit", true)
        val p = byId(id)?.page ?: return null
        return Screen.SETTINGS.intent(ctx).putExtra("open", p).setAction(Intent.ACTION_VIEW)
    }

    // ---------- ikony w stylu motywu ----------

    /**
     * Ikona narzędzia [n]×[n] w stylu motywu [th]. [adaptive] = pełne tło do maskowania przez launcher
     * (glif w bezpiecznym środku 66%); inaczej zaokrąglony kafelek.
     */
    fun icon(ctx: Context, id: String, th: ThemeSpec, n: Int, adaptive: Boolean): Bitmap {
        val t = byId(id)
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val bg = (th.bg and 0x00FFFFFF) or (0xFF shl 24)
        p.color = bg
        if (adaptive) c.drawRect(0f, 0f, n.toFloat(), n.toFloat(), p)
        else c.drawRoundRect(RectF(0f, 0f, n.toFloat(), n.toFloat()), n * 0.24f, n * 0.24f, p)
        // delikatna ramka w kolorze akcentu (w pixel arcie: schodkowa)
        val inset = if (adaptive) n * 0.17f else n * 0.06f
        val area = n - inset * 2
        if (th.pixel) {
            val px = (area / 18f).coerceAtLeast(1f)
            p.isAntiAlias = false
            p.color = th.accent2
            // rogi-piksele: dwa małe akcenty jak w motywach pixel
            c.drawRect(inset, inset, inset + px * 2, inset + px, p)
            c.drawRect(inset, inset, inset + px, inset + px * 2, p)
            c.drawRect(n - inset - px * 2, n - inset - px, n - inset, n - inset, p)
            c.drawRect(n - inset - px, n - inset - px * 2, n - inset, n - inset, p)
        }
        val glyphSize = (area * 0.68f).toInt().coerceAtLeast(8)
        val spec = if (id == "mochi") "mochi" else "mi:" + (t?.glyph ?: "apps")
        val g = if (th.pixel) {
            // pixel art: glif narysowany w niskiej rozdzielczości, powiększony bez wygładzania
            val low = Icons.render(ctx, spec, 28, th.accent, th.text, true, mochiCfg = Config.load(ctx))
            low?.let { Bitmap.createScaledBitmap(it, glyphSize, glyphSize, false) }
        } else Icons.render(ctx, spec, glyphSize, th.accent, null, false, mochiCfg = Config.load(ctx))
        if (g != null) {
            val gp = Paint().apply { isFilterBitmap = !th.pixel }
            c.drawBitmap(g, (n - g.width) / 2f, (n - g.height) / 2f, gp)
        }
        return b
    }

    fun theme(ctx: Context): ThemeSpec = Themes.byId(Config.load(ctx).themeId)

    // ---------- skróty ----------

    /** Skrót systemowy na ekranie głównym (launcher może pokazać mały znaczek aplikacji). */
    fun pinShortcut(ctx: Context, id: String): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return false
        if (!sm.isRequestPinShortcutSupported) return false
        val t = byId(id) ?: return false
        val info = ShortcutInfo.Builder(ctx, "tool_$id")
            .setShortLabel(t.name.take(25))
            .setLongLabel(t.name)
            .setIcon(Icon.createWithAdaptiveBitmap(icon(ctx, id, theme(ctx), 216, true)))
            .setIntent(intent(ctx, id))
            .build()
        return try { sm.requestPinShortcut(info, null) } catch (_: Throwable) { false }
    }

    /** Ikona-widget 1×1 (kafelek) z narzędziem — wygląda jak ikona, bez znaczka; działa na każdym launcherze. */
    fun pinWidget(ctx: Context, id: String, label: Boolean = true): Boolean {
        val am = AppWidgetManager.getInstance(ctx)
        if (Build.VERSION.SDK_INT < 26 || !am.isRequestPinAppWidgetSupported) return false
        val cb = PendingIntent.getBroadcast(
            ctx, id.hashCode(),
            Intent(ctx, ToolPinReceiver::class.java).putExtra("tool", id).putExtra("label", label),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        )
        return try {
            am.requestPinAppWidget(ComponentName(ctx, WidgetKind.TILE.provider), Bundle(), cb)
        } catch (_: Throwable) { false }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pixelwidget_tools", Context.MODE_PRIVATE)

    /** Narzędzia w menu po przytrzymaniu ikony aplikacji (najwyżej 4). */
    fun favorites(ctx: Context): List<String> =
        (prefs(ctx).getString("fav", null) ?: "transit,weather,notes,map").split(',').filter { byId(it) != null }

    fun toggleFavorite(ctx: Context, id: String): Boolean {
        val f = favorites(ctx).toMutableList()
        val on = if (id in f) { f.remove(id); false } else { f.add(0, id); true }
        prefs(ctx).edit().putString("fav", f.take(4).joinToString(",")).apply()
        publishDynamic(ctx)
        return on
    }

    /** Odświeża skróty w menu ikony aplikacji (także po zmianie motywu — ikony w jego stylu). */
    fun publishDynamic(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
            val th = theme(ctx)
            val max = sm.maxShortcutCountPerActivity.coerceAtMost(4)
            val list = favorites(ctx).mapNotNull { byId(it) }.take(max).mapIndexed { i, t ->
                ShortcutInfo.Builder(ctx, "dyn_${t.id}")
                    .setShortLabel(t.name.take(25))
                    .setIcon(Icon.createWithAdaptiveBitmap(icon(ctx, t.id, th, 216, true)))
                    .setIntent(intent(ctx, t.id))
                    .setRank(i)
                    .build()
            }
            sm.dynamicShortcuts = list
            // skróty przypięte wcześniej: odśwież ikony do bieżącego motywu
            val pinned = sm.pinnedShortcuts.filter { it.id.startsWith("tool_") }.mapNotNull { s ->
                val id = s.id.removePrefix("tool_")
                val t = byId(id) ?: return@mapNotNull null
                ShortcutInfo.Builder(ctx, s.id).setShortLabel(t.name.take(25))
                    .setIcon(Icon.createWithAdaptiveBitmap(icon(ctx, id, th, 216, true))).setIntent(intent(ctx, id)).build()
            }
            if (pinned.isNotEmpty()) sm.updateShortcuts(pinned)
        } catch (_: Throwable) {
        }
    }
}
