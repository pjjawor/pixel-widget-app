package com.pixelwidget

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kafelek skrótu: ikona + akcja + podpis + kolor. W pełni konfigurowalny.
 *
 * Akcje:
 *  app:<pakiet>      otwiera aplikację
 *  url:<adres>       otwiera stronę (albo link aplikacji, np. https://open.spotify.com/…)
 *  tel:<numer>       wybiera numer
 *  sms:<numer>       nowy SMS
 *  maps:<miejsce>    nawigacja / wyszukiwanie w mapach
 *  settings:<co>     ekran ustawień (wifi, bluetooth, display, sound, battery, location, apps, notifications)
 *  uri:<cokolwiek>   dowolny link/intent (spotify:playlist:…, intent:…)
 *  torch             latarka
 *  mochi:room|feed|pet   Mochi
 *  note:new, task:new    nowa notatka / zadanie
 *  default:camera|dialer|sms|maps|calc|settings
 */
class Tile(
    var icon: String = "mi:apps",
    var action: String = "",
    var label: String = "",
    /** 0 = kolor motywu */
    var color: Int = 0,
    var showLabel: Boolean = true,
) {
    fun json(): JSONObject = JSONObject().put("i", icon).put("a", action).put("l", label).put("c", color).put("s", showLabel)

    companion object {
        fun from(o: JSONObject) = Tile(o.optString("i", "mi:apps"), o.optString("a"), o.optString("l"), o.optInt("c", 0), o.optBoolean("s", true))
    }
}

object Tiles {
    val ACTION_TYPES = listOf(
        "app" to "Aplikacja",
        "url" to "Strona internetowa",
        "tel" to "Zadzwoń pod numer",
        "sms" to "SMS do",
        "maps" to "Nawigacja / miejsce",
        "settings" to "Ustawienia telefonu",
        "uri" to "Własny link (np. spotify:…)",
        "torch" to "Latarka",
        "mochi:room" to "Pokój Mochi (zabawa)",
        "mochi:feed" to "Nakarm Mochi",
        "note:new" to "Nowa notatka",
        "task:new" to "Nowe zadanie",
        "default:camera" to "Aparat",
        "ssh" to "SSH: połącz z serwerem",
        "sshrun" to "SSH: uruchom komendę",
    ) + Tools.ALL.filter { it.ready }.map { "tool:" + it.id to "Narzędzie: " + it.name } + listOf("none" to "Nic")

    val SETTINGS = listOf(
        "wifi" to "Wi-Fi", "bluetooth" to "Bluetooth", "display" to "Ekran", "sound" to "Dźwięk",
        "battery" to "Bateria", "location" to "Lokalizacja", "apps" to "Aplikacje", "notifications" to "Powiadomienia",
        "data" to "Dane komórkowe", "hotspot" to "Hotspot", "nfc" to "NFC", "main" to "Ustawienia",
    )

    fun defaults(): MutableList<Tile> = mutableListOf(
        Tile("mi:flashlight_on", "torch", "Latarka"),
        Tile("app", "default:camera", "Aparat"),
        Tile("app", "default:dialer", "Telefon"),
        Tile("app", "default:sms", "SMS"),
        Tile("app", "default:maps", "Mapy"),
        Tile("mochi", "mochi:room", "Mochi"),
        Tile("mi:wifi", "settings:wifi", "Wi-Fi"),
        Tile("mi:public", "url:https://www.google.com", "Google"),
    )

    /** Kafelki widgetu (każdy widget ma własne). */
    fun load(ctx: Context, widgetId: Int): MutableList<Tile> {
        val s = ctx.getSharedPreferences(if (widgetId > 0) Config.widgetPrefs(widgetId) else Config.PREFS, Context.MODE_PRIVATE)
            .getString("tiles", null)
        if (s == null) {
            // migracja ze starych skrótów panelu
            val old = Config.load(ctx).shortcuts.split('|')
            if (old.any { it.isNotEmpty() } && old != listOf("torch", "default:camera", "default:dialer", "default:sms", "default:maps", "default:calc")) {
                return old.map { sp ->
                    when {
                        sp == "torch" -> Tile("mi:flashlight_on", "torch", "Latarka")
                        sp.isEmpty() -> Tile("mi:add", "none", "")
                        else -> Tile("app", sp, Shortcuts.label(ctx, sp))
                    }
                }.toMutableList()
            }
            return defaults()
        }
        return try {
            val a = JSONArray(s)
            MutableList(a.length()) { Tile.from(a.getJSONObject(it)) }
        } catch (_: Throwable) {
            defaults()
        }
    }

    fun save(ctx: Context, widgetId: Int, tiles: List<Tile>) {
        val a = JSONArray()
        tiles.forEach { a.put(it.json()) }
        ctx.getSharedPreferences(if (widgetId > 0) Config.widgetPrefs(widgetId) else Config.PREFS, Context.MODE_PRIVATE)
            .edit().putString("tiles", a.toString()).apply()
    }

    fun typeOf(action: String): String = when {
        action.isEmpty() || action == "none" -> "none"
        action.startsWith("default:") -> if (action == "default:camera") "default:camera" else "app"
        action.contains(':') && !action.startsWith("mochi:") && !action.startsWith("note:") && !action.startsWith("task:") && !action.startsWith("tool:") -> action.substringBefore(':')
        else -> action
    }

    fun describe(ctx: Context, action: String): String {
        val v = action.substringAfter(':', "")
        return when (typeOf(action)) {
            "app" -> Shortcuts.label(ctx, action)
            "url" -> v.removePrefix("https://").removePrefix("http://")
            "tel" -> "tel. $v"
            "sms" -> "SMS $v"
            "maps" -> "mapa: $v"
            "settings" -> SETTINGS.firstOrNull { it.first == v }?.second ?: v
            "uri" -> v
            "none" -> "nic"
            "ssh" -> "SSH: " + (SshStore.profile(ctx, v)?.title ?: "serwer usunięty")
            "sshrun" -> "SSH: " + (SshStore.snippets(ctx).firstOrNull { it.id == v.substringAfter('|') }?.name ?: "komenda usunięta") + " → " + (SshStore.profile(ctx, v.substringBefore('|'))?.title ?: "?")
            else -> ACTION_TYPES.firstOrNull { it.first == action }?.second ?: action
        }
    }

    /** Intent do otwarcia (null = akcja w tle lub brak). */
    fun intent(ctx: Context, action: String): Intent? {
        val v = action.substringAfter(':', "")
        if (action.startsWith("tool:")) return Tools.intent(ctx, v)
        return try {
            when (typeOf(action)) {
                "app" -> Shortcuts.intent(ctx, action)
                "default:camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                "url" -> Intent(Intent.ACTION_VIEW, Uri.parse(if (v.contains("://")) v else "https://$v"))
                "tel" -> Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(v)))
                "sms" -> Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(v)))
                "maps" -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(v)))
                "uri" -> if (v.startsWith("intent:")) Intent.parseUri(v, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, Uri.parse(v))
                "settings" -> Intent(
                    when (v) {
                        "wifi" -> Settings.ACTION_WIFI_SETTINGS
                        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                        "display" -> Settings.ACTION_DISPLAY_SETTINGS
                        "sound" -> Settings.ACTION_SOUND_SETTINGS
                        "battery" -> Intent.ACTION_POWER_USAGE_SUMMARY
                        "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                        "apps" -> Settings.ACTION_APPLICATION_SETTINGS
                        "notifications" -> "android.settings.ALL_APPS_NOTIFICATION_SETTINGS"
                        "data" -> Settings.ACTION_DATA_ROAMING_SETTINGS
                        "hotspot" -> "android.settings.TETHER_SETTINGS"
                        "nfc" -> Settings.ACTION_NFC_SETTINGS
                        else -> Settings.ACTION_SETTINGS
                    }
                )
                "ssh" -> SshTermActivity.intent(ctx, v)
                "sshrun" -> SshRunActivity.intent(ctx, v.substringBefore('|'), v.substringAfter('|'))
                "mochi:room" -> Intent(ctx, MochiRoomActivity::class.java)
                "note:new" -> Intent(ctx, NoteActivity::class.java)
                "task:new" -> Intent(ctx, TodoActivity::class.java)
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Akcja wykonywana w tle (bez okna): latarka, karmienie, głaskanie. */
    fun isBackground(action: String) = action == "torch" || action == "mochi:feed" || action == "mochi:pet"

    /** Ikona aplikacji dla kafelka z ikoną "app". */
    fun appIcon(ctx: Context, action: String): android.graphics.Bitmap? {
        val d = when (typeOf(action)) {
            "app" -> Shortcuts.icon(ctx, action)
            else -> intent(ctx, action)?.let { i -> try { ctx.packageManager.resolveActivity(i, 0)?.loadIcon(ctx.packageManager) } catch (_: Throwable) { null } }
        } ?: return null
        return try {
            val b = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 96, 96)
            d.draw(android.graphics.Canvas(b))
            b
        } catch (_: Throwable) {
            null
        }
    }
}
