package com.pixelwidget.system

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.pixelwidget.core.Text
import com.pixelwidget.data.settings.Config
import com.pixelwidget.data.settings.WidgetMemory
import com.pixelwidget.data.settings.Widgets
import com.pixelwidget.data.tasks.SheetSync
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.tiles.Tools
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Kopia ustawień do pliku (eksport / import), np. przy przenosinach na nowy telefon.
 * Wzory widgetów (wygląd każdego rodzaju) jadą razem z ustawieniami — nowy widget na drugim telefonie od razu
 * wygląda tak samo. Rzeczy przypisane do urządzenia (stan, pamięć podręczna, identyfikatory widgetów) zostają lokalne.
 */
object SyncStore {
    private const val PREFS = "pixelwidget_sync"
    const val FORMAT = 1

    /** Grupy, które można wyłączyć z synchronizacji. */
    val GROUPS = listOf(
        "look" to "Wygląd i układy widgetów",
        "data" to "Lokalizacja, przystanki, trasy, wiadomości",
        "mochi" to "Mochi (imię, szafa, gadanie)",
        "notes" to "Notatki i zadania (lokalne)",
        "guard" to "Strażnik aplikacji (lista aplikacji)",
        "tools" to "Narzędzia (skróty, nagrywanie)",
    )

    /** Plik ustawień → grupa i dozwolone klucze (null = wszystkie poza [DENY]). */
    private class Rule(val group: String, val allow: Regex?)

    private val DENY = Regex("^(seen.*|render_err_.*|size_.*|kind_.*|xm.*|installedAt|customFontPath|customFontName|.*[Ee]rr.*|last.*|.*At|at_.*|cache.*)$")

    private fun rule(file: String): Rule? = when {
        file == Config.PREFS -> Rule("look", null)
        file.startsWith("pixelwidget_tpl_") -> Rule("look", null)
        file == "pixelwidget_places" || file == "pixelwidget_planner" || file == "pixelwidget_map" -> Rule("data", null)
        file == "pixelwidget_ztm" -> Rule("data", Regex("^(groups|planner|wNearby)$"))
        file == "mochi_net" -> Rule("data", Regex("^(newsSrc|newsUrl|wLines|wMeta|wMute|locCustom|locFilter|loc_.*|src_.*)$"))
        file == "pixelwidget_news" -> Rule("data", Regex("^(mode|text|saved)$"))
        file == "pixelwidget_mochi" -> Rule("mochi", Regex("^(name|bow|eyewear|fur|hat|scarf)$"))
        file == "mochi_talk" -> Rule("mochi", Regex("^(on|every|offset|wKind|c_.*)$"))
        file == "pixelwidget_todo" -> Rule("notes", Regex("^(items)$"))
        file == "pixelwidget_sheetsync" -> Rule("notes", Regex("^(state|url|key|migrated)$"))
        file == "pixelwidget_tasks" -> Rule("notes", Regex("^(localNotes|notesList|googleTasks|notesGoogle|notesKeep)$"))
        file == "pixelwidget_guard" -> Rule("guard", Regex("^(on|apps|mode|homeNow|refreshAlways|refreshUnknown|refreshMin|unlockFallback)$"))
        file == "pixelwidget_tools" || file == "pixelwidget_rec" -> Rule("tools", null)
        file == "pixelwidget_callrec" -> Rule("tools", Regex("^(mode|src_.*|format|split|bubble|keep|skip|always|autoText|gsm)$"))
        file == "pixelwidget_dict" -> Rule("tools", Regex("^(quality|format|autoText)$"))
        // reguły i ustawienia; historia i stan (przypomnienia, odłożone) zostają na telefonie
        file == "pixelwidget_notifrules" -> Rule("tools", Regex("^(rules|o_.*)$"))
        // serwery i komendy bez haseł i kluczy prywatnych (te są w sejfie, którego kopia nie obejmuje)
        file == "pixelwidget_ssh" -> Rule("tools", Regex("^(profiles|snippets|o_.*)$"))
        file == "pixelwidget_today" -> Rule("look", Regex("^(order|off_.*|counts)$"))
        file == "pixelwidget_wxui" -> Rule("look", null)
        file == "pixelwidget_net" -> Rule("tools", Regex("^(wol|ports)$"))
        else -> null
    }

    private fun p(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun groupOn(ctx: Context, g: String): Boolean = p(ctx).getBoolean("g_$g", g != "guard")
    fun setGroup(ctx: Context, g: String, on: Boolean) = p(ctx).edit().putBoolean("g_$g", on).apply()

    fun deviceName(ctx: Context): String {
        val custom = p(ctx).getString("name", null)
        if (!custom.isNullOrBlank()) return custom
        val n = try { Settings.Global.getString(ctx.contentResolver, "device_name") } catch (_: Throwable) { null }
        return n?.takeIf { it.isNotBlank() } ?: (Build.MANUFACTURER.replaceFirstChar { it.uppercase() } + " " + Build.MODEL)
    }

    /** Stały identyfikator tej instalacji (żeby nie proponować wczytania własnego pliku). */
    fun deviceId(ctx: Context): String {
        val sp = p(ctx)
        return sp.getString("id", null) ?: java.util.UUID.randomUUID().toString().take(8).also { sp.edit().putString("id", it).apply() }
    }

    private fun slug(s: String) = Text.plain(s)
        .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "telefon" }

    fun fileName(ctx: Context) = "pixel-widget-" + slug(deviceName(ctx)) + "-" + deviceId(ctx) + ".json"

    // ---------- eksport / import (JSON) ----------

    private fun prefsFiles(ctx: Context): List<String> {
        val dir = File(ctx.applicationInfo.dataDir, "shared_prefs")
        val names = (dir.list() ?: emptyArray()).filter { it.endsWith(".xml") }.map { it.removeSuffix(".xml") }.toMutableSet()
        names += listOf(Config.PREFS, "pixelwidget_places", "pixelwidget_planner", "pixelwidget_ztm", "pixelwidget_tools")
        return names.sorted()
    }

    private fun enc(v: Any?): JSONObject? = when (v) {
        is String -> JSONObject().put("t", "s").put("v", v)
        is Int -> JSONObject().put("t", "i").put("v", v)
        is Long -> JSONObject().put("t", "l").put("v", v)
        is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
        is Boolean -> JSONObject().put("t", "b").put("v", v)
        is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
        else -> null
    }

    private fun put(e: SharedPreferences.Editor, k: String, o: JSONObject) {
        when (o.optString("t")) {
            "s" -> e.putString(k, o.optString("v"))
            "i" -> e.putInt(k, o.optInt("v"))
            "l" -> e.putLong(k, o.optLong("v"))
            "f" -> e.putFloat(k, o.optDouble("v").toFloat())
            "b" -> e.putBoolean(k, o.optBoolean("v"))
            "ss" -> { val a = o.optJSONArray("v") ?: JSONArray(); e.putStringSet(k, (0 until a.length()).map { a.optString(it) }.toSet()) }
        }
    }

    /** Wszystkie ustawienia do zsynchronizowania (bez stanu urządzenia). */
    fun export(ctx: Context, groups: Set<String>? = null): JSONObject {
        // wzory widgetów: zapamiętaj aktualny wygląd każdego widgetu na ekranie jako wzór jego rodzaju
        try { for ((id, _) in Widgets.all(ctx)) WidgetMemory.remember(ctx, id) } catch (_: Throwable) {}
        val files = JSONObject()
        for (f in prefsFiles(ctx)) {
            val r = rule(f) ?: continue
            if (groups != null && r.group !in groups) continue
            if (groups == null && !groupOn(ctx, r.group)) continue
            val all = ctx.getSharedPreferences(f, Context.MODE_PRIVATE).all
            val o = JSONObject()
            for ((k, v) in all) {
                if (r.allow != null) { if (!r.allow.matches(k)) continue } else if (DENY.matches(k)) continue
                if (v is String && v.length > 200_000) continue   // pamięć podręczna, nie ustawienie
                enc(v)?.let { o.put(k, it) }
            }
            if (o.length() > 0) files.put(f, o)
        }
        return JSONObject()
            .put("app", "pixel-widget").put("format", FORMAT)
            .put("device", deviceName(ctx)).put("deviceId", deviceId(ctx))
            .put("at", System.currentTimeMillis())
            .put("prefs", files)
    }

    class Summary(val device: String, val deviceId: String, val at: Long, val groups: List<String>)

    fun summary(j: JSONObject): Summary? {
        if (j.optString("app") != "pixel-widget") return null
        val files = j.optJSONObject("prefs") ?: return null
        val gs = files.keys().asSequence().mapNotNull { rule(it)?.group }.toSortedSet().toList()
        return Summary(j.optString("device", "?"), j.optString("deviceId"), j.optLong("at"), gs)
    }

    /** Wczytuje ustawienia (tylko zaznaczone grupy); klucze spoza pliku zostają bez zmian. Zwraca liczbę ustawień. */
    fun import(ctx: Context, j: JSONObject, groups: Set<String>): Int {
        val files = j.optJSONObject("prefs") ?: return 0
        var n = 0
        for (f in files.keys()) {
            val r = rule(f) ?: continue
            if (r.group !in groups) continue
            val o = files.optJSONObject(f) ?: continue
            val e = ctx.getSharedPreferences(f, Context.MODE_PRIVATE).edit()
            for (k in o.keys()) {
                if (r.allow != null) { if (!r.allow.matches(k)) continue } else if (DENY.matches(k)) continue
                put(e, k, o.optJSONObject(k) ?: continue); n++
            }
            e.commit()
        }
        p(ctx).edit().putLong("imported_" + j.optString("deviceId"), j.optLong("at")).apply()
        SheetSync.reload()
        // nowy wygląd: widgety bez własnych ustawień biorą wzory; wszystkie przerysuj
        try { Updater.reloadAll(ctx) } catch (_: Throwable) {}
        try { Tools.publishDynamic(ctx) } catch (_: Throwable) {}
        return n
    }

    fun readUri(ctx: Context, uri: Uri): JSONObject? = try {
        ctx.contentResolver.openInputStream(uri)?.use { JSONObject(it.readBytes().toString(Charsets.UTF_8)) }
    } catch (_: Throwable) { null }

    fun writeUri(ctx: Context, uri: Uri): Boolean = try {
        ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(export(ctx).toString(1).toByteArray()) } != null
    } catch (_: Throwable) { false }

    fun date(ms: Long): String = SimpleDateFormat("d MMM, HH:mm", Locale("pl")).format(Date(ms))

}
