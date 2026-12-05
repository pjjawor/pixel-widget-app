package com.pixelwidget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject

/** Co się dzieje po dotknięciu fragmentu widgetu. */
object Actions {
    const val CLOCK = "clock"
    const val CALENDAR = "calendar"
    const val REFRESH = "refresh"
    const val SETTINGS = "settings"
    const val PET = "pet"
    const val WEATHER = "weather"
    const val NONE = "none"

    /** Akcje do wyboru w ustawieniach: (id, nazwa). Do tego dowolna aplikacja jako "app:<pakiet>". */
    val CHOICES = listOf(
        CLOCK to "Aplikacja zegara (budziki, stoper)",
        WEATHER to "Szczegóły pogody (dziś, jutro, tydzień, miesiąc)",
        CALENDAR to "Kalendarz",
        REFRESH to "Odśwież pogodę",
        PET to "Pogłaszcz Mochi",
        SETTINGS to "Ustawienia widgetu",
        NONE to "Nic",
    )

    fun label(ctx: Context, a: String): String {
        if (a.startsWith("app:")) return "Aplikacja: " + Shortcuts.appLabel(ctx, a.removePrefix("app:"))
        return CHOICES.firstOrNull { it.first == a }?.second ?: a
    }

    private fun flags() = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun rc(widgetId: Int, slot: Int) = (widgetId and 0xFFFFF) * 64 + slot

    fun activity(ctx: Context, i: Intent, widgetId: Int, slot: Int): PendingIntent =
        PendingIntent.getActivity(ctx, rc(widgetId, slot), i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags())

    /** Akcja w odbiorniku aplikacji (bez otwierania okna). */
    fun broadcast(ctx: Context, action: String, widgetId: Int, slot: Int, arg: String = ""): PendingIntent {
        val i = Intent(ctx, ActionReceiver::class.java)
            .setAction(ActionReceiver.ACTION)
            .setData(Uri.parse("pixelwidget://a/$widgetId/$slot"))
            .putExtra("what", action)
            .putExtra("arg", arg)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        return PendingIntent.getBroadcast(ctx, rc(widgetId, slot), i, flags())
    }

    fun settingsIntent(ctx: Context, widgetId: Int): Intent =
        Intent(ctx, SettingsActivity::class.java)
            .setData(Uri.parse("pixelwidget://settings/$widgetId"))
            .putExtra(SettingsActivity.EXTRA_EDIT_ID, widgetId)

    fun calendarIntent(): Intent {
        val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
            .appendPath(System.currentTimeMillis().toString()).build()
        return Intent(Intent.ACTION_VIEW).setData(uri)
    }

    /** PendingIntent dla akcji wybranej w ustawieniach; null = nic. */
    fun pending(ctx: Context, action: String, widgetId: Int, slot: Int): PendingIntent? = when {
        action == CLOCK -> activity(ctx, Intent(ctx, ClockLauncherActivity::class.java), widgetId, slot)
        action == CALENDAR -> activity(ctx, calendarIntent(), widgetId, slot)
        action == WEATHER -> activity(ctx, Intent(ctx, WeatherActivity::class.java), widgetId, slot)
        action == SETTINGS -> activity(ctx, settingsIntent(ctx, widgetId), widgetId, slot)
        action == REFRESH || action == PET -> broadcast(ctx, action, widgetId, slot)
        action.startsWith("app:") -> Shortcuts.intent(ctx, action)?.let { activity(ctx, it, widgetId, slot) }
        else -> null
    }
}

/** Skróty do aplikacji w panelu (ikony w stylu pixel art). */
object Shortcuts {
    fun list(cfg: Config): List<String> {
        val l = cfg.shortcuts.split('|').toMutableList()
        while (l.size < 6) l.add("")
        return l.take(6)
    }

    fun intent(ctx: Context, spec: String): Intent? {
        val pm = ctx.packageManager
        val i: Intent? = when (spec) {
            "default:camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "default:dialer" -> Intent(Intent.ACTION_DIAL)
            "default:sms" -> Telephony.Sms.getDefaultSmsPackage(ctx)?.let { pm.getLaunchIntentForPackage(it) }
                ?: Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            "default:maps" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS)
            "default:calc" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            "default:settings" -> Intent(Settings.ACTION_SETTINGS)
            else -> if (spec.startsWith("app:")) pm.getLaunchIntentForPackage(spec.removePrefix("app:")) else null
        }
        if (i == null) return null
        return try { if (pm.resolveActivity(i, 0) != null) i else null } catch (_: Throwable) { null }
    }

    fun appLabel(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) {
        pkg
    }

    fun label(ctx: Context, spec: String): String = when (spec) {
        "torch" -> "Latarka"
        "" -> "(puste)"
        "default:camera" -> "Aparat"
        "default:dialer" -> "Telefon"
        "default:sms" -> "Wiadomości"
        "default:maps" -> "Mapy"
        "default:calc" -> "Kalkulator"
        "default:settings" -> "Ustawienia"
        else -> appLabel(ctx, spec.removePrefix("app:"))
    }

    fun icon(ctx: Context, spec: String): Drawable? {
        if (spec == "torch" || spec.isEmpty()) return null
        val pm = ctx.packageManager
        return try {
            if (spec.startsWith("app:")) pm.getApplicationIcon(spec.removePrefix("app:"))
            else intent(ctx, spec)?.let { pm.resolveActivity(it, 0)?.loadIcon(pm) }
        } catch (_: Throwable) {
            null
        }
    }

    /** Ikona aplikacji zmniejszona do [n]×[n] (potem powiększana bez wygładzania = pixel art). */
    fun pixelIcon(ctx: Context, spec: String, n: Int): Bitmap? {
        val d = icon(ctx, spec) ?: return null
        return try {
            val big = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, 96, 96)
            d.draw(Canvas(big))
            Bitmap.createScaledBitmap(big, n, n, true)
        } catch (_: Throwable) {
            null
        }
    }
}

/** Lista zadań w panelu. */
/**
 * Lista zadań. Przechowywana w [SheetSync] (wpisy z id, gotowe do synchronizacji z Arkuszem Google);
 * ekran i widget pracują na prostej liście, a różnice zamieniają się w operacje na polach.
 */
object Todo {
    class Item(var text: String, var done: Boolean, val id: String = SyncCore.newId())

    fun load(ctx: Context): MutableList<Item> =
        SheetSync.list(ctx, "todo").map { Item(it.title, it.done, it.id) }.toMutableList()

    /** Zapis całej listy (różnice po id). Ekrany używają pojedynczych operacji niżej — nie nadpisują zmian z arkusza. */
    fun save(ctx: Context, items: List<Item>) = SheetSync.saveTodos(ctx, items)

    fun add(ctx: Context, text: String) = SheetSync.edit(ctx) { c, now, q ->
        val id = SyncCore.newId()
        val first = c.list("todo").minOfOrNull { it.order }
        c.set("todo", id, "title", text, now, q); c.set("todo", id, "done", "0", now, q)
        c.set("todo", id, "order", SyncCore.fmt(if (first == null) 0.0 else first - 1), now, q)
    }

    fun setDone(ctx: Context, id: String, done: Boolean) = SheetSync.edit(ctx) { c, now, q -> c.set("todo", id, "done", if (done) "1" else "0", now, q) }

    fun delete(ctx: Context, id: String) = SheetSync.edit(ctx) { c, now, q -> c.delete("todo", id, now, q) }

    /** Przesuwa zadanie o [by] pozycji (−1 = wyżej). */
    fun move(ctx: Context, id: String, by: Int) = SheetSync.edit(ctx) { c, now, q ->
        val ids = c.list("todo").map { it.id }.toMutableList()
        val i = ids.indexOf(id)
        if (i < 0) return@edit
        val j = (i + by).coerceIn(0, ids.size - 1)
        ids.removeAt(i); ids.add(j, id)
        c.reorder("todo", ids, now, q)
    }

    fun toggle(ctx: Context, index: Int) {
        val l = load(ctx)
        if (index in l.indices) setDone(ctx, l[index].id, !l[index].done)
    }
}

/** Dotknięcia, które nie otwierają okna: głaskanie Mochi, karmienie, lista zadań, muzyka, latarka. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val ctx = context.applicationContext
        val arg = intent.getStringExtra("arg") ?: ""
        when (intent.getStringExtra("what")) {
            Actions.REFRESH -> WeatherWorker.runNow(ctx)
            Actions.PET -> { MochiState.pet(ctx); later(ctx) }
            "feed" -> { MochiState.feed(ctx); later(ctx) }
            "todo" -> arg.toIntOrNull()?.let { Todo.toggle(ctx, it) }
            "task" -> TaskRepo.toggle(ctx, arg)
            "week" -> {
                val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
                val pr = ctx.getSharedPreferences(Config.widgetPrefs(id), Context.MODE_PRIVATE)
                val cur = pr.getInt("weekOffset", 0)
                pr.edit().putInt("weekOffset", when (arg) { "+1" -> cur + 1; "-1" -> cur - 1; else -> 0 }).apply()
            }
            "media" -> if (!MediaListener.control(ctx, arg)) Music.key(ctx, arg)
            "torch" -> Extras.toggleTorch(ctx)
            "talk_next" -> MochiTalk.next(ctx)
        }
        Updater.updateAll(ctx, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
        if (intent.getStringExtra("what") == "media") {
            // odtwarzacz potrzebuje chwili, żeby zmienić stan
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ Updater.updateAll(ctx) }, 900)
        }
    }

    /** Po reakcji Mochi wróć do zwykłego zachowania. */
    private fun later(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            ctx, 11, Intent(ctx, TickReceiver::class.java).setAction(Updater.ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.set(AlarmManager.RTC, System.currentTimeMillis() + MochiState.REACT_MS + 500, pi)
    }

    companion object {
        const val ACTION = "com.pixelwidget.ACTION"
    }
}
