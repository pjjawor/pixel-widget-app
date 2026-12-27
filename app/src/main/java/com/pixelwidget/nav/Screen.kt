package com.pixelwidget.nav

import android.content.Context
import android.content.Intent

/**
 * Ekrany aplikacji. Widgety, usługi i inne ekrany otwierają je przez tę listę zamiast odwoływać się do klas
 * (dzięki temu warstwy niżej nie zależą od interfejsu). Zgodność nazw sprawdza ArchitectureTest.
 */
enum class Screen(cls: String) {
    SETTINGS("ui.settings.SettingsActivity"),
    LAYOUT_EDITOR("ui.settings.LayoutEditorActivity"),
    CLOCK_LAUNCHER("ui.settings.ClockLauncherActivity"),
    WEATHER("ui.weather.WeatherActivity"),
    TRANSIT("ui.transit.TransitActivity"),
    VEHICLE_MAP("ui.transit.VehicleMapActivity"),
    NEWS("ui.news.NewsActivity"),
    TODAY("ui.today.TodayActivity"),
    TODO("ui.tasks.TodoActivity"),
    NOTE("ui.tasks.NoteActivity"),
    MOCHI_ROOM("ui.mochi.MochiRoomActivity"),
    MOCHI_GAMES("ui.mochi.MochiGamesActivity"),
    TALK("ui.mochi.TalkActivity"),
    SSH("ui.ssh.SshActivity"),
    SSH_TERM("ui.ssh.SshTermActivity"),
    SSH_RUN("ui.ssh.SshRunActivity"),
    SSH_FILES("ui.ssh.SshFilesActivity"),
    CALL_REC("ui.recording.CallRecActivity"),
    SCREEN_REC("ui.recording.ScreenRecActivity"),
    DICT("ui.recording.DictActivity"),
    NET("ui.net.NetActivity"),
    NOTIF_RULES("ui.notif.NotifActivity"),
    GUARD_LAUNCH("ui.guard.GuardLaunchActivity"),
    ;

    val className = "com.pixelwidget.$cls"

    fun intent(ctx: Context): Intent = Intent().setClassName(ctx.packageName, className)
}
