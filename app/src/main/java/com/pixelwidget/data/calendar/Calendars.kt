package com.pixelwidget.data.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.pixelwidget.data.settings.Config
import java.util.TimeZone

/**
 * Kalendarze z telefonu: Google (konto Google) i Microsoft (Outlook z włączonym „Synchronizuj kalendarze”,
 * albo konto Exchange). Użytkownik wybiera, które pokazywać.
 */
object Calendars {
    class Cal(val id: Long, val name: String, val account: String, val accountType: String, val color: Int, val visible: Boolean) {
        val provider: String get() = providerOf(accountType)
    }

    fun providerOf(type: String): String = when {
        type.contains("google", true) -> "Google"
        type.contains("outlook", true) || type.contains("microsoft", true) || type.contains("exchange", true) || type.contains("office", true) -> "Microsoft"
        type.contains("samsung", true) -> "Samsung"
        type.contains("local", true) -> "Telefon"
        else -> "Inny"
    }

    fun allowed(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun list(ctx: Context): List<Cal> {
        if (!allowed(ctx)) return emptyList()
        val out = ArrayList<Cal>()
        try {
            ctx.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(
                    CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                    CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE,
                    CalendarContract.Calendars.CALENDAR_COLOR, CalendarContract.Calendars.VISIBLE,
                ),
                null, null, CalendarContract.Calendars.ACCOUNT_NAME + " ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    out.add(Cal(c.getLong(0), c.getString(1) ?: "?", c.getString(2) ?: "", c.getString(3) ?: "", c.getInt(4), c.getInt(5) == 1))
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** Wybrane kalendarze (puste = wszystkie widoczne). */
    fun selected(ctx: Context): Set<Long> =
        ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).getString("calendars", "")!!
            .split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

    fun setSelected(ctx: Context, ids: Set<Long>) {
        ctx.getSharedPreferences(Config.PREFS, Context.MODE_PRIVATE).edit().putString("calendars", ids.joinToString(",")).apply()
    }

    /** Tylko do testów/podglądów: zamiast prawdziwego kalendarza. */
    @JvmField var override: List<Ev>? = null

    /** Wydarzenia w przedziale [from, to), posortowane. */
    fun query(ctx: Context, from: Long, to: Long, limit: Int): List<Ev> {
        override?.let { o -> return o.filter { it.end > from && it.begin < to }.take(limit) }
        if (!allowed(ctx)) return emptyList()
        val sel = selected(ctx)
        val list = ArrayList<Ev>()
        try {
            val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(b, from)
            ContentUris.appendId(b, to)
            val where = if (sel.isEmpty()) CalendarContract.Instances.VISIBLE + "=1"
            else CalendarContract.Instances.CALENDAR_ID + " IN (" + sel.joinToString(",") + ")"
            ctx.contentResolver.query(
                b.build(),
                arrayOf(
                    CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                    CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.DISPLAY_COLOR,
                    CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.EVENT_LOCATION,
                    CalendarContract.Instances.CALENDAR_ID,
                ),
                where, null, CalendarContract.Instances.BEGIN + " ASC"
            )?.use { c ->
                while (c.moveToNext() && list.size < limit) {
                    val allDay = c.getInt(3) == 1
                    var begin = c.getLong(1)
                    var end = c.getLong(2)
                    if (allDay) {
                        // całodniowe: czas w UTC, przeliczamy na lokalny początek dnia
                        val tz = TimeZone.getDefault()
                        begin -= tz.getOffset(begin)
                        end -= tz.getOffset(end)
                    }
                    if (end <= from) continue
                    list.add(Ev(c.getString(0) ?: "(bez tytułu)", begin, allDay, end, c.getInt(4), c.getLong(5), c.getString(6) ?: "", c.getLong(7)))
                }
            }
        } catch (_: Throwable) {
        }
        return list.sortedWith(compareBy({ it.begin }, { if (it.allDay) 0 else 1 }))
    }

    fun openEvent(ev: Ev): Intent =
        if (ev.id > 0) Intent(Intent.ACTION_VIEW).setData(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, ev.id))
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, ev.begin).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, ev.end)
        else todayIntent()

    fun openDay(ms: Long): Intent =
        Intent(Intent.ACTION_VIEW).setData(CalendarContract.CONTENT_URI.buildUpon().appendPath("time").appendPath(ms.toString()).build())

    fun newEvent(): Intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)

    @Suppress("unused")
    private fun uri(s: String) = Uri.parse(s)

    /** Systemowy kalendarz otwarty na dziś. */
    fun todayIntent(): Intent = Intent(Intent.ACTION_VIEW)
        .setData(CalendarContract.CONTENT_URI.buildUpon().appendPath("time").appendPath(System.currentTimeMillis().toString()).build())
}
