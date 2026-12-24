package com.pixelwidget.data.device

import android.content.Context
import com.pixelwidget.core.WidgetRefresh

/**
 * Muzyka bez dostępu do powiadomień (wersja zwykła): sterowanie klawiszami multimediów (działa z każdym
 * odtwarzaczem) i tytuł z rozgłoszeń, które wysyła część odtwarzaczy (Spotify: Ustawienia → „Stan transmisji
 * urządzenia” / Device Broadcast Status).
 */
object Music {
    private const val PREFS = "pixelwidget_music"
    private val ACTIONS = listOf(
        "com.spotify.music.metadatachanged", "com.spotify.music.playbackstatechanged",
        "com.android.music.metachanged", "com.android.music.playstatechanged",
        "com.miui.player.metachanged", "com.miui.player.playstatechanged",
        "com.sec.android.app.music.metachanged", "com.htc.music.metachanged",
        "com.amazon.mp3.metachanged", "deezer.android.app.metachanged",
        "com.andrew.apollo.metachanged", "fm.last.android.metachanged",
    )

    private var receiver: android.content.BroadcastReceiver? = null

    fun register(ctx: Context) {
        if (receiver != null) return
        val app = ctx.applicationContext
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: android.content.Intent) {
                val a = i.action ?: return
                val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                val title = i.getStringExtra("track") ?: i.getStringExtra("title")
                val artist = i.getStringExtra("artist")
                if (title != null) p.putString("title", title).putString("artist", artist ?: "")
                if (i.hasExtra("playing")) p.putBoolean("playing", i.getBooleanExtra("playing", false))
                else if (i.hasExtra("isPlaying")) p.putBoolean("playing", i.getBooleanExtra("isPlaying", false))
                val pkg = when {
                    a.startsWith("com.spotify.music") -> "com.spotify.music"
                    a.startsWith("com.miui.player") -> "com.miui.player"
                    a.startsWith("deezer") -> "deezer.android.app"
                    else -> ""
                }
                p.putString("pkg", pkg).putLong("at", System.currentTimeMillis()).apply()
                WidgetRefresh.redraw(app)
            }
        }
        val f = android.content.IntentFilter()
        ACTIONS.forEach { f.addAction(it) }
        try {
            androidx.core.content.ContextCompat.registerReceiver(app, r, f, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
            receiver = r
        } catch (_: Throwable) {
        }
    }

    fun unregister(ctx: Context) {
        val r = receiver ?: return
        try { ctx.applicationContext.unregisterReceiver(r) } catch (_: Throwable) {}
        receiver = null
    }

    fun current(ctx: Context): MediaInfo? {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        val active = try { am.isMusicActive } catch (_: Throwable) { false }
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val title = p.getString("title", null)
        val fresh = System.currentTimeMillis() - p.getLong("at", 0L) < 6 * 3600_000L
        if (title != null && fresh) return MediaInfo(title, p.getString("artist", "")!!, active, p.getString("pkg", "")!!, null)
        return if (active) MediaInfo("Coś gra ♪", "", true, "", null) else null
    }

    /** Klawisz multimediów do aktywnego odtwarzacza: "prev", "play", "next". */
    fun key(ctx: Context, what: String) {
        val code = when (what) {
            "prev" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "next" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
            else -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        try {
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
        } catch (_: Throwable) {
        }
    }
}
