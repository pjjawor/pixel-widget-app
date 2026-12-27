package com.pixelwidget.system.notif

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.pixelwidget.core.Format
import com.pixelwidget.data.notif.PhoneState

/** Dźwięk, wibracja i czytanie na głos. */
object NotifAlert {
    val VIBRATIONS = listOf("short" to "Krótka", "double" to "Podwójna", "long" to "Długa", "pulse" to "Pulsująca", "none" to "Bez wibracji")
    private fun pattern(id: String): LongArray? = when (id) {
        "short" -> longArrayOf(0, 220); "double" -> longArrayOf(0, 150, 120, 150); "long" -> longArrayOf(0, 900); "pulse" -> longArrayOf(0, 300, 200, 300, 200, 300, 200, 300)
        else -> null
    }

    private val attrs: AudioAttributes get() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val main = Handler(Looper.getMainLooper())
    private var playing: Ringtone? = null

    fun phone(ctx: Context, dnd: Boolean): PhoneState {
        val am = ctx.getSystemService(AudioManager::class.java)
        return PhoneState(
            dnd = dnd,
            ringer = when (am.ringerMode) { AudioManager.RINGER_MODE_SILENT -> 0; AudioManager.RINGER_MODE_VIBRATE -> 1; else -> 2 },
            inCall = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION,
            headphones = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEADPHONES },
        )
    }
    // TYPE_BLE_HEADSET (26) jest w SDK od Androida 12, numer jest stały
    private val HEADPHONES = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, 26)

    /** "" = domyślny dźwięk powiadomień. Zwraca false, gdy nic nie dało się zagrać. */
    fun sound(ctx: Context, uri: String): Boolean {
        val def = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        for (u in listOfNotNull(uri.takeIf { it.isNotEmpty() }?.let { Uri.parse(it) }, def)) try {
            val r = RingtoneManager.getRingtone(ctx.applicationContext, u) ?: continue
            r.audioAttributes = attrs
            stop(); playing = r; r.play()
            return true
        } catch (_: Throwable) {}
        return false
    }
    fun stop() { try { playing?.stop() } catch (_: Throwable) {}; playing = null }

    fun soundName(ctx: Context, uri: String): String = when (uri) {
        "" -> "domyślny"
        "none" -> "bez dźwięku"
        else -> try { RingtoneManager.getRingtone(ctx, Uri.parse(uri))?.getTitle(ctx) ?: "wybrany" } catch (_: Throwable) { "wybrany" }
    }

    /** Wibracja jako „powiadomienie” — tylko taką Android przepuszcza z tła. */
    @Suppress("DEPRECATION") @SuppressLint("MissingPermission")
    fun vibrate(ctx: Context, id: String) {
        val p = pattern(id) ?: return
        try { ctx.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(p, -1), attrs) } catch (_: Throwable) {}
    }

    // ---------- czytanie na głos ----------

    private var tts: TextToSpeech? = null
    private var ready = false
    private val waiting = ArrayList<String>()
    private var left = 0
    private val off = Runnable { shutdown() }
    private val media: AudioAttributes get() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var focus: AudioFocusRequest? = null

    /** Czyta po polsku; muzyka w tym czasie cichnie. Kolejne wiadomości czekają na swoją kolej. */
    fun speak(ctx: Context, text: String) = main.post {
        main.removeCallbacks(off); main.postDelayed(off, 120_000)
        try { ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pixelwidget:czytanie").acquire(30_000) } catch (_: Throwable) {}
        if (waiting.size < 5) waiting += text
        if (tts == null) tts = TextToSpeech(ctx.applicationContext) { s ->
            main.post {
                val t = tts ?: return@post
                if (s != TextToSpeech.SUCCESS) { shutdown(); return@post }
                try { t.setLanguage(Format.PL) } catch (_: Throwable) {}
                t.setAudioAttributes(media)
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) = finished(ctx)
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) = finished(ctx)
                    override fun onStop(id: String?, interrupted: Boolean) = finished(ctx)
                })
                ready = true; flush(ctx)
            }
        } else flush(ctx)
    }

    private fun flush(ctx: Context) {
        val t = tts ?: return
        if (!ready) return
        for (w in waiting) {
            if (focus == null) try {
                val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(media).setOnAudioFocusChangeListener {}.build()
                ctx.getSystemService(AudioManager::class.java).requestAudioFocus(f); focus = f
            } catch (_: Throwable) {}
            if (t.speak(w, TextToSpeech.QUEUE_ADD, Bundle(), "n" + System.nanoTime()) == TextToSpeech.SUCCESS) left++
        }
        waiting.clear()
        if (left == 0) release(ctx)
    }

    private fun finished(ctx: Context) { main.post { left = (left - 1).coerceAtLeast(0); if (left == 0) { release(ctx); main.removeCallbacks(off); main.postDelayed(off, 60_000) } } }
    private fun release(ctx: Context) { focus?.let { try { ctx.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) } catch (_: Throwable) {} }; focus = null }
    private fun shutdown() { try { tts?.shutdown() } catch (_: Throwable) {}; tts = null; ready = false; waiting.clear(); left = 0 }
}
