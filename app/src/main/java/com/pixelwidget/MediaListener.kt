package com.pixelwidget

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.pixelwidget.data.device.NotificationAccess
import com.pixelwidget.system.AppGuard
import com.pixelwidget.system.notif.NotifRunner
import com.pixelwidget.system.recording.VoipCalls
import com.pixelwidget.widget.Updater
import com.pixelwidget.widget.WidgetTicker

/**
 * Dostęp do powiadomień: odczyt odtwarzanej muzyki (tytuł, wykonawca, okładka), sterowanie nią
 * liczba powiadomień i reguły powiadomień ([NotifRunner]). Dodatkowo system sam podnosi tę usługę po ubiciu procesu, więc widgety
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
        NotificationAccess.instance = this
        try { AppGuard.learnFromActive(applicationContext) } catch (_: Throwable) {}
        try {
            val m = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            msm = m
            val cn = ComponentName(this, MediaListener::class.java)
            m.addOnActiveSessionsChangedListener(sessionsListener, cn, handler)
            watch(m.getActiveSessions(cn))
        } catch (_: Throwable) {
        }
        try { NotifRunner.connected(this) } catch (_: Throwable) {}
        recount()
        WidgetTicker.ensureRunning(applicationContext)
    }

    override fun onListenerDisconnected() {
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Throwable) {}
        watch(null)
        if (NotificationAccess.instance === this) NotificationAccess.instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        recount()
        // reguły powiadomień: własne dźwięki, ukrywanie, przypominanie, historia
        if (sbn != null) try { NotifRunner.posted(this, sbn) } catch (_: Throwable) {}
        if (sbn != null) try { AppGuard.notificationPosted(applicationContext, sbn) } catch (_: Throwable) {}
        // rozmowa w komunikatorze: nazwa rozmówcy z powiadomienia połączenia (do „Zawsze nagrywaj”)
        if (sbn != null && sbn.notification?.category == android.app.Notification.CATEGORY_CALL) try {
            VoipCalls.voipNotification(applicationContext, sbn.packageName, sbn.notification.extras?.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString())
        } catch (_: Throwable) {}
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = recount()

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: android.service.notification.NotificationListenerService.RankingMap?, reason: Int) {
        super.onNotificationRemoved(sbn, rankingMap, reason)
        if (sbn != null) try { NotifRunner.removed(this, sbn) } catch (_: Throwable) {}
        // strażnik aplikacji: zniknęło stałe powiadomienie pilnowanej aplikacji → mogła zostać ubita
        if (sbn != null) try { AppGuard.notificationGone(applicationContext, sbn, reason) } catch (_: Throwable) {}
    }

    private fun recount() {
        val n = try {
            activeNotifications?.count { it.isClearable && !it.isOngoing && it.packageName != packageName } ?: 0
        } catch (_: Throwable) {
            0
        }
        if (n != NotificationAccess.notifCount) {
            NotificationAccess.notifCount = n
            later()
        }
    }
}
