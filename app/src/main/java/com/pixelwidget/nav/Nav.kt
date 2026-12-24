package com.pixelwidget.nav

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.pixelwidget.data.calendar.Calendars
import com.pixelwidget.data.news.NewsItem
import com.pixelwidget.data.news.NewsStore
import com.pixelwidget.domain.mochi.Talk

/** Nazwy danych przekazywanych między ekranami. */
object Extra {
    const val EDIT_ID = "com.pixelwidget.EDIT_ID"
    const val ASK = "com.pixelwidget.ASK"
    const val WEATHER_TAB = "com.pixelwidget.WX_TAB"
    const val NOTE_INDEX = "com.pixelwidget.NOTE_INDEX"
    const val LAYOUT_ID = "com.pixelwidget.LAYOUT_ID"
    const val QUICK = "quick"
    const val SETTINGS = "settings"
    const val TALK = "talk"
    const val PROFILE = "profile"
    const val COMMAND = "cmd"
    const val RAW_COMMAND = "raw"
    const val TRIP = "trip"
    const val STOP = "stop"
    const val ADD_STOP = "add"
    const val TRANSIT_TAB = "tab"
    const val NEARBY = "nearby"
    const val GO_HOME = "home"
    const val RIDE_TRIP = "rideTrip"
    const val RIDE_POS = "ridePos"
    const val RIDE_SCHED = "rideSched"
    /** podstrona ustawień do otwarcia */
    const val OPEN = "open"
}

/** Wejścia na ekrany, które potrzebują danych. */
object Nav {
    fun news(ctx: Context, item: NewsItem? = null, tab: Int = 0): Intent =
        Screen.NEWS.intent(ctx).putExtra("tab", tab).apply { if (item != null) putExtra("item", NewsStore.toJson(item).toString()) }

    fun talk(ctx: Context, t: Talk?): Intent = Screen.TALK.intent(ctx).apply { if (t != null) putExtra(Extra.TALK, t.toJson().toString()) }

    fun sshTerminal(ctx: Context, profile: String): Intent = Screen.SSH_TERM.intent(ctx).setAction(Intent.ACTION_VIEW)
        .putExtra(Extra.PROFILE, profile).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun sshRun(ctx: Context, profile: String, snippet: String): Intent = Screen.SSH_RUN.intent(ctx).setAction(Intent.ACTION_VIEW)
        .putExtra(Extra.PROFILE, profile).putExtra("snippet", snippet).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun sshFiles(ctx: Context, profile: String): Intent = Screen.SSH_FILES.intent(ctx).putExtra(Extra.PROFILE, profile)

    /** Ustawienia konkretnego widgetu. */
    fun widgetSettings(ctx: Context, widgetId: Int): Intent = Screen.SETTINGS.intent(ctx)
        .setData(Uri.parse("pixelwidget://settings/$widgetId")).putExtra(Extra.EDIT_ID, widgetId)

    /** Dokąd prowadzi dotknięcie wiersza „Dziś” ([com.pixelwidget.domain.Today.Line.go]); null — donikąd. */
    fun today(ctx: Context, go: String): Intent? = when (go) {
        "weather" -> Screen.WEATHER.intent(ctx)
        "transit" -> Screen.TRANSIT.intent(ctx)
        "tasks" -> Screen.TODO.intent(ctx)
        "calendar" -> Calendars.todayIntent()
        "news" -> news(ctx)
        else -> null
    }
}
