package com.pixelwidget

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** Ustawienia dyktafonu. */
object DictPrefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("pixelwidget_dict", Context.MODE_PRIVATE)
    val QUALITY = listOf("speech" to "Mowa", "high" to "Wysoka")
    fun quality(ctx: Context) = p(ctx).getString("quality", "speech")!!
    fun format(ctx: Context) = p(ctx).getString("format", "m4a")!!
    fun autoTranscribe(ctx: Context) = p(ctx).getBoolean("autoText", false)
    fun set(ctx: Context, k: String, v: Any) { val e = p(ctx).edit(); when (v) { is String -> e.putString(k, v); is Boolean -> e.putBoolean(k, v) }; e.apply() }
    fun marks(ctx: Context, name: String): List<Long> = p(ctx).getString("marks_$name", null)?.let { s ->
        try { JSONArray(s).let { a -> (0 until a.length()).map { a.getLong(it) } } } catch (_: Throwable) { null }
    } ?: emptyList()
    fun setMarks(ctx: Context, name: String, m: List<Long>) = p(ctx).edit().putString("marks_$name", JSONArray(m).toString()).apply()
}

/**
 * Dyktafon: nagrywanie z mikrofonu w tle (usługa pierwszoplanowa), pauza bez przerwy w pliku, znaczniki,
 * poziom dźwięku na żywo. Plik: Nagrania/PixelWidget/Dyktafon.
 */
class DictService : Service() {
    companion object {
        const val ACTION_START = "com.pixelwidget.dict.START"
        const val ACTION_PAUSE = "com.pixelwidget.dict.PAUSE"
        const val ACTION_RESUME = "com.pixelwidget.dict.RESUME"
        const val ACTION_MARK = "com.pixelwidget.dict.MARK"
        const val ACTION_STOP = "com.pixelwidget.dict.STOP"
        const val FOLDER = "Dyktafon"
        private const val CH = "dictaphone"
        private const val NID = 7501

        @Volatile var recording = false
            private set
        @Volatile var paused = false
            private set
        @Volatile var level = 0
            private set
        @Volatile var elapsedMs = 0L
            private set
        @Volatile var lastSaved: String? = null
        @Volatile var lastError: String? = null
        val marks = java.util.concurrent.CopyOnWriteArrayList<Long>()
        /** Ostatnie poziomy (do wykresu na żywo). */
        val wave = java.util.concurrent.ConcurrentLinkedDeque<Int>()

        fun send(ctx: Context, action: String) {
            val i = Intent(ctx, DictService::class.java).setAction(action)
            try {
                if (action == ACTION_START && Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (t: Throwable) { lastError = t.message }
        }
    }

    @Volatile private var running = false
    private var thread: Thread? = null
    private var file: AudioFile? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_PAUSE -> { paused = true; notif() }
            ACTION_RESUME -> { paused = false; notif() }
            ACTION_MARK -> { marks.add(elapsedMs); notif() }
            ACTION_STOP -> stopRec()
            else -> if (!recording) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startFg() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CH, "Dyktafon", NotificationManager.IMPORTANCE_LOW))
        if (Build.VERSION.SDK_INT >= 30) startForeground(NID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(NID, build())
    }

    @SuppressLint("MissingPermission")
    private fun start() {
        if (recording) return
        lastError = null
        try { startFg() } catch (t: Throwable) { lastError = "Brak zgody na mikrofon"; stopSelf(); return }
        val high = DictPrefs.quality(this) == "high"
        val rate = if (high) 48000 else 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(if (high) MediaRecorder.AudioSource.MIC else MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 4096) * 4)
        } catch (t: Throwable) { null }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) { lastError = "Mikrofon niedostępny"; rec?.release(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        val name = "Notatka " + SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date())
        val f = AudioFile(this, DictPrefs.format(this), rate, 1, FOLDER, name)
        try { f.open() } catch (t: Throwable) { lastError = t.message; rec.release(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        file = f
        marks.clear(); wave.clear()
        recording = true; paused = false; elapsedMs = 0; running = true
        notif()
        thread = Thread({
            val buf = ShortArray(rate / 20)
            val bytes = ByteArray(buf.size * 2)
            rec.startRecording()
            var lastNotif = 0L
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                var peak = 0
                for (i in 0 until n) { val v = buf[i].toInt(); peak = maxOf(peak, abs(v)); bytes[i * 2] = v.toByte(); bytes[i * 2 + 1] = (v shr 8).toByte() }
                level = peak
                if (!paused) {
                    f.write(bytes, n * 2)
                    elapsedMs = f.durationMs
                    wave.addLast(peak); while (wave.size > 120) wave.pollFirst()
                    if (elapsedMs - lastNotif > 15_000) { lastNotif = elapsedMs }
                }
            }
            try { rec.stop() } catch (_: Throwable) {}
            rec.release()
        }, "dict").apply { start() }
    }

    private fun stopRec() {
        if (!recording) { stopSelf(); return }
        running = false
        try { thread?.join(3000) } catch (_: Throwable) {}
        val f = file
        file = null
        val ok = try { f?.close() ?: false } catch (t: Throwable) { lastError = "Błąd zapisu: ${t.message}"; false }
        if (ok && f != null) {
            lastSaved = f.displayName
            lastError = null
            DictPrefs.setMarks(this, f.displayName, marks.toList())
        } else if (lastError == null) lastError = if (elapsedMs < 1000) "Nagranie było krótsze niż sekunda" else "Nie udało się zapisać pliku"
        recording = false; paused = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        if (ok && f != null && DictPrefs.autoTranscribe(this) && Transcriber.supported(this)) {
            val u = f.uri
            if (u != null) android.os.Handler(mainLooper).post {
                Transcriber.run(applicationContext, u, {}) { text, _ -> if (text != null) Transcriber.set(applicationContext, f.displayName, text) }
            }
        }
    }

    private fun pi(action: String, rc: Int) = PendingIntent.getService(this, rc, Intent(this, DictService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun build(): Notification {
        val b = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (paused) "❚❚ Dyktafon wstrzymany" else "● Dyktafon nagrywa")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, DictActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(!paused)
            .setWhen(System.currentTimeMillis() - elapsedMs)
        if (recording) {
            b.addAction(Notification.Action.Builder(null, if (paused) "▶ Wznów" else "❚❚ Pauza", pi(if (paused) ACTION_RESUME else ACTION_PAUSE, 1)).build())
            b.addAction(Notification.Action.Builder(null, "🔖 Znacznik", pi(ACTION_MARK, 2)).build())
            b.addAction(Notification.Action.Builder(null, "■ Zapisz", pi(ACTION_STOP, 3)).build())
        }
        return b.build()
    }

    private fun notif() { try { getSystemService(NotificationManager::class.java).notify(NID, build()) } catch (_: Throwable) {} }

    override fun onDestroy() {
        if (recording) stopRec()
        super.onDestroy()
    }
}

/** Kafelek „Dyktafon” w szybkich ustawieniach: start / zapis. */
class DictTileService : android.service.quicksettings.TileService() {
    override fun onStartListening() {
        val t = qsTile ?: return
        t.state = if (DictService.recording) android.service.quicksettings.Tile.STATE_ACTIVE else android.service.quicksettings.Tile.STATE_INACTIVE
        t.label = if (DictService.recording) "Zapisz notatkę" else "Dyktafon"
        t.updateTile()
    }

    override fun onClick() {
        if (DictService.recording) { DictService.send(this, DictService.ACTION_STOP); return }
        // start mikrofonu wymaga aplikacji na pierwszym planie → przez ekran dyktafonu (od razu nagrywa)
        val i = Intent(this, DictActivity::class.java).putExtra(DictActivity.EXTRA_QUICK, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}

/** Wspólny ekran listy nagrań z transkrypcją i wyszukiwaniem po treści (dyktafon i rozmowy). */
object RecordingsUi {
    fun meta(name: String, transcript: String?): String = transcript?.let { "\n“" + it.take(90) + (if (it.length > 90) "…" else "") + "”" } ?: ""
    @Suppress("unused") fun json(o: JSONObject) = o
}
