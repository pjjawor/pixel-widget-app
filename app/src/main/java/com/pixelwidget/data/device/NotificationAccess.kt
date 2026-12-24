package com.pixelwidget.data.device

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService

/**
 * Dane z dostępu do powiadomień (tylko wersja „pełna”): licznik powiadomień i odtwarzana muzyka.
 * Samą usługą jest [com.pixelwidget.MediaListener]; tu jest to, z czego korzysta reszta aplikacji.
 */
object NotificationAccess {
    @Volatile var notifCount = -1
    @Volatile var instance: NotificationListenerService? = null

    /** Czy ta wersja aplikacji ma usługę powiadomień (tylko wersja „pełna”). */
    fun declared(ctx: Context): Boolean = try {
        ctx.packageManager.getServiceInfo(component(ctx), 0)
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
            val list = m.getActiveSessions(component(ctx))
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

    fun component(ctx: Context) = ComponentName(ctx, "com.pixelwidget.MediaListener")
}
