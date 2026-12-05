package com.pixelwidget

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Dostęp do powiadomień: odczyt odtwarzanej muzyki (tytuł, wykonawca, okładka), sterowanie nią
 * i liczba powiadomień. Dodatkowo system sam podnosi tę usługę po ubiciu procesu, więc widgety
 * odżywają szybciej.
 */
class MediaListener : NotificationListenerService() {

    private val handler = Handler(Looper.getMainLooper())
    private val update = Runnable { Updater.updateAll(applicationContext) }
    private var msm: MediaSessionManager? = null
    private val controllers = ArrayList<MediaController>()

    private val cb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = later()
        override fun onMetadataChanged(metadata: MediaMetadata?) = later()
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        watch(list)
        later()
    }

    private fun later() {
        handler.removeCallbacks(update)
        handler.postDelayed(update, 600)
    }

    private fun watch(list: List<MediaController>?) {
        for (c in controllers) try { c.unregisterCallback(cb) } catch (_: Throwable) {}
        controllers.clear()
        list?.forEach { c ->
            try {
                c.registerCallback(cb, handler)
                controllers.add(c)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        try { AppGuard.learnFromActive(applicationContext) } catch (_: Throwable) {}
        try {
            val m = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            msm = m
            val cn = ComponentName(this, MediaListener::class.java)
            m.addOnActiveSessionsChangedListener(sessionsListener, cn, handler)
            watch(m.getActiveSessions(cn))
        } catch (_: Throwable) {
        }
        recount()
        Updater.ensureRunning(applicationContext)
    }

    override fun onListenerDisconnected() {
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Throwable) {}
        watch(null)
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        recount()
        if (sbn != null) try { AppGuard.notificationPosted(applicationContext, sbn) } catch (_: Throwable) {}
        // rozmowa w komunikatorze: nazwa rozmówcy z powiadomienia połączenia (do „Zawsze nagrywaj”)
        if (sbn != null && sbn.notification?.category == android.app.Notification.CATEGORY_CALL) try {
            CallRec.voipNotification(applicationContext, sbn.packageName, sbn.notification.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString())
        } catch (_: Throwable) {}
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = recount()

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: android.service.notification.NotificationListenerService.RankingMap?, reason: Int) {
        super.onNotificationRemoved(sbn, rankingMap, reason)
        // strażnik aplikacji: zniknęło stałe powiadomienie pilnowanej aplikacji → mogła zostać ubita
        if (sbn != null) try { AppGuard.notificationGone(applicationContext, sbn, reason) } catch (_: Throwable) {}
    }

    private fun recount() {
        val n = try {
            activeNotifications?.count { it.isClearable && !it.isOngoing && it.packageName != packageName } ?: 0
        } catch (_: Throwable) {
            0
        }
        if (n != notifCount) {
            notifCount = n
            later()
        }
    }

    companion object {
        @Volatile var notifCount = -1
        @Volatile var instance: MediaListener? = null

        /** Czy ta wersja aplikacji ma usługę powiadomień (tylko wersja „pełna”). */
        fun declared(ctx: Context): Boolean = try {
            ctx.packageManager.getServiceInfo(ComponentName(ctx, MediaListener::class.java), 0)
            true
        } catch (_: Throwable) {
            false
        }

        fun allowed(ctx: Context): Boolean {
            val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
            return flat.contains(ctx.packageName + "/")
        }

        private fun controller(ctx: Context): MediaController? {
            if (!allowed(ctx)) return null
            return try {
                val m = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
                val list = m.getActiveSessions(ComponentName(ctx, MediaListener::class.java))
                list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
            } catch (_: Throwable) {
                null
            }
        }

        private var artKey = ""
        private var artCache: Bitmap? = null

        /** Co teraz gra (albo jest zatrzymane), null gdy nic. */
        fun current(ctx: Context): MediaInfo? {
            val c = controller(ctx) ?: return null
            val md = c.metadata ?: return null
            val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return null
            val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
            val playing = c.playbackState?.state == PlaybackState.STATE_PLAYING
            val key = c.packageName + title + artist
            if (key != artKey) {
                artKey = key
                val big = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                artCache = try { big?.let { Bitmap.createScaledBitmap(it, 64, 64, true) } } catch (_: Throwable) { null }
            }
            return MediaInfo(title, artist, playing, c.packageName, artCache)
        }

        /** Sterowanie odtwarzaczem: "prev", "play", "next". Zwraca false, gdy brak dostępu lub odtwarzacza. */
        fun control(ctx: Context, what: String): Boolean {
            val c = controller(ctx) ?: return false
            val t = c.transportControls
            when (what) {
                "prev" -> t.skipToPrevious()
                "next" -> t.skipToNext()
                else -> if (c.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
            }
            return true
        }
    }
}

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
                Updater.updateAll(app)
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
