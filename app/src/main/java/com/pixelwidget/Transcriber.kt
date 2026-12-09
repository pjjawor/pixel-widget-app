package com.pixelwidget

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.FileOutputStream

/**
 * Transkrypcja nagrania po polsku przez systemowe rozpoznawanie mowy (Android 13+): plik jest dekodowany do PCM
 * 16 kHz mono i podawany rozpoznawaniu jako źródło dźwięku. Gdy telefon ma pakiet offline (Google: „Rozpoznawanie
 * mowy offline” → polski), działa bez internetu; inaczej może użyć usługi Google.
 */
object Transcriber {
    fun supported(ctx: Context) = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(ctx)
    fun offline(ctx: Context) = Build.VERSION.SDK_INT >= 31 && try { SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) } catch (_: Throwable) { false }

    private fun p(ctx: Context) = ctx.getSharedPreferences("pixelwidget_transcripts", Context.MODE_PRIVATE)
    private fun opts(ctx: Context) = ctx.getSharedPreferences("pixelwidget_transcribe_opts", Context.MODE_PRIVATE)
    /** Dokładniejsze rozpoznawanie przez internet (duży model Google), gdy jest sieć; bez sieci — pakiet na telefonie. */
    fun online(ctx: Context) = opts(ctx).getBoolean("online", true)
    fun setOnline(ctx: Context, v: Boolean) = opts(ctx).edit().putBoolean("online", v).apply()

    private fun networkUp(ctx: Context): Boolean = try {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    } catch (_: Throwable) { false }
    fun get(ctx: Context, name: String): String? = p(ctx).getString(name, null)
    fun set(ctx: Context, name: String, text: String) = p(ctx).edit().putString(name, text).apply()
    fun all(ctx: Context): Map<String, String> = p(ctx).all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()

    class Job(val cancel: () -> Unit)

    /**
     * Uruchamia transkrypcję (wywołać na wątku UI). [onProgress] dostaje dotychczasowy tekst, [onDone] — wynik albo błąd.
     */
    fun run(ctx: Context, uri: Uri, onProgress: (String) -> Unit, onDone: (String?, String?) -> Unit): Job? = run(ctx, uri, -1, true, onProgress, onDone)

    /** Błąd zwracany, gdy potrzebny byłby model na telefonie, a nie było na niego zgody ([allowLocal] = false). */
    const val NEEDS_LOCAL = "\u0000local"

    /** Czy transkrypcja teraz poszłaby słabszym modelem na telefonie (brak internetu albo wyłączona opcja „przez internet”). */
    fun willUseLocal(ctx: Context) = !(online(ctx) && networkUp(ctx))

    /** Liczba kanałów dźwięku w pliku (2 = np. rozmowa nagrana osobno: Ty / rozmówca). */
    fun channels(ctx: Context, uri: Uri): Int = try {
        val ex = MediaExtractor(); ex.setDataSource(ctx, uri, null)
        var ch = 1
        for (t in 0 until ex.trackCount) { val f = ex.getTrackFormat(t); if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); break } }
        ex.release(); ch
    } catch (_: Throwable) { 1 }

    /**
     * Pełna transkrypcja. [split] — plik stereo „Ty (lewy) / rozmówca (prawy)”: każda strona osobno, z podpisami.
     */
    fun runFull(ctx: Context, uri: Uri, split: Boolean, allowLocal: Boolean, onProgress: (String) -> Unit, onDone: (String?, String?) -> Unit): Job? {
        if (!split) return run(ctx, uri, -1, allowLocal, onProgress, onDone)
        var cur: Job? = null
        var cancelled = false
        cur = run(ctx, uri, 0, allowLocal, { p -> onProgress("Ty: $p") }) { me, err1 ->
            if (cancelled) { onDone(null, "Przerwano"); return@run }
            if (err1 == NEEDS_LOCAL) { onDone(null, NEEDS_LOCAL); return@run }
            cur = run(ctx, uri, 1, allowLocal, { p -> onProgress("Ty: ${me ?: "—"}\n\nRozmówca: $p") }) { other, err2 ->
                if (err2 == NEEDS_LOCAL) { onDone(null, NEEDS_LOCAL); return@run }
                if (me == null && other == null) onDone(null, err1 ?: err2)
                else onDone("🗣 Ty:\n${me ?: "(nic nie rozpoznano)"}\n\n👤 Rozmówca:\n${other ?: "(nic nie rozpoznano)"}", null)
            }
        }
        return Job { cancelled = true; cur?.cancel?.invoke() }
    }

    // ---------- kolejka w tle (automatycznie po nagraniu) ----------
    // Bez internetu kolejka czeka (nie używa po cichu słabszego modelu): powiadomienie pozwala zrobić to lokalnie.

    private class Task(val uri: Uri, val name: String, val split: Boolean)
    private val queue = java.util.ArrayDeque<Task>()
    private var busy = false
    private var waiting = false
    private var localOk = false
    private var netCb: android.net.ConnectivityManager.NetworkCallback? = null
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private const val NOTIF_WAIT = 7411
    const val ACTION_LOCAL = "com.pixelwidget.TRANSCRIBE_LOCAL"

    /** Dopisuje nagranie do kolejki transkrypcji w tle (po kolei, jedno naraz). Wynik trafia do wspólnych tekstów. */
    fun enqueue(ctx: Context, uri: Uri, name: String, split: Boolean = false) {
        if (!supported(ctx)) return
        val app = ctx.applicationContext
        main.post {
            queue.add(Task(uri, name, split))
            if (!busy && !waiting) next(app)
            else if (waiting) waitNotice(app)
        }
    }

    /** Z powiadomienia: „zrób lokalnie” dla nagrań czekających na internet. */
    fun processLocally(ctx: Context) {
        val app = ctx.applicationContext
        main.post { localOk = true; stopWaiting(app); if (!busy) next(app) }
    }

    private fun next(app: Context) {
        val t = queue.poll()
        if (t == null) { busy = false; localOk = false; return }
        if (!localOk && willUseLocal(app)) { queue.addFirst(t); busy = false; startWaiting(app); return }
        busy = true
        val job = runFull(app, t.uri, t.split, localOk, {}) { text, err ->
            main.post {
                if (text != null) set(app, t.name, if (localOk) "⚠ Rozpoznane modelem na telefonie (bez internetu) — może zawierać błędy.\n\n$text" else text)
                if (err == NEEDS_LOCAL) { queue.addFirst(t); busy = false; startWaiting(app) } else next(app)
            }
        }
        if (job == null) main.post { next(app) }
    }

    private fun startWaiting(app: Context) {
        if (waiting) { waitNotice(app); return }
        waiting = true
        waitNotice(app)
        try {
            val cm = app.getSystemService(android.net.ConnectivityManager::class.java)
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(n: android.net.Network, c: android.net.NetworkCapabilities) {
                    if (c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) && online(app))
                        main.post { if (waiting) { stopWaiting(app); if (!busy) next(app) } }
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            netCb = cb
        } catch (_: Throwable) {}
    }

    private fun stopWaiting(app: Context) {
        waiting = false
        netCb?.let { try { app.getSystemService(android.net.ConnectivityManager::class.java).unregisterNetworkCallback(it) } catch (_: Throwable) {} }
        netCb = null
        try { app.getSystemService(android.app.NotificationManager::class.java).cancel(NOTIF_WAIT) } catch (_: Throwable) {}
    }

    private fun waitNotice(app: Context) {
        // bez osobnego powiadomienia (jedno stałe powiadomienie aplikacji) — kolejka po prostu czeka na internet
        @Suppress("UNREACHABLE_CODE") if (true) return
        try {
            val nm = app.getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(android.app.NotificationChannel("pixelwidget_transcribe", "Transkrypcja", android.app.NotificationManager.IMPORTANCE_LOW))
            val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            val local = android.app.PendingIntent.getBroadcast(app, 31, Intent(app, TranscribeReceiver::class.java).setAction(ACTION_LOCAL), flags)
            val net = android.app.PendingIntent.getActivity(app, 32, Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
            val n = android.app.Notification.Builder(app, "pixelwidget_transcribe")
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Transkrypcja czeka na internet (${queue.size})")
                .setStyle(android.app.Notification.BigTextStyle().bigText("Bez internetu zostałby użyty słabszy model na telefonie — tekst może mieć więcej błędów. Zamienię na tekst sam, gdy wróci internet."))
                .setContentText("Bez internetu tekst może mieć więcej błędów")
                .addAction(android.app.Notification.Action.Builder(null, "Włącz internet", net).build())
                .addAction(android.app.Notification.Action.Builder(null, "Mimo to lokalnie", local).build())
                .setOnlyAlertOnce(true)
                .build()
            nm.notify(NOTIF_WAIT, n)
        } catch (_: Throwable) {}
    }

    /** [allowLocal] = false: zamiast cicho przejść na słabszy model na telefonie zwraca błąd [NEEDS_LOCAL]. */
    fun run(ctx: Context, uri: Uri, channel: Int, allowLocal: Boolean, onProgress: (String) -> Unit, onDone: (String?, String?) -> Unit): Job? {
        if (Build.VERSION.SDK_INT < 33) { onDone(null, "Transkrypcja wymaga Androida 13 lub nowszego"); return null }
        val useOnline = online(ctx) && networkUp(ctx)
        if (!useOnline) {
            if (!allowLocal) { onDone(null, NEEDS_LOCAL); return null }
            return runOnce(ctx, uri, channel, false, onProgress, onDone)
        }
        // najpierw dokładniejszy model w sieci; gdy sieć zawiedzie, ponownie na telefonie
        var cur: Job? = null
        var cancelled = false
        cur = runOnce(ctx, uri, channel, true, onProgress) { text, err ->
            if (text == null && !cancelled && err != null && err.startsWith("NET")) {
                if (allowLocal) cur = runOnce(ctx, uri, channel, false, onProgress, onDone) else onDone(null, NEEDS_LOCAL)
            }
            else onDone(text, err?.removePrefix("NET"))
        }
        return Job { cancelled = true; cur?.cancel?.invoke() }
    }

    private fun runOnce(ctx: Context, uri: Uri, channel: Int, net: Boolean, onProgress: (String) -> Unit, onDone: (String?, String?) -> Unit): Job? {
        val pipe = ParcelFileDescriptor.createPipe()
        val read = pipe[0]
        val write = pipe[1]
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        // dekodowanie w tle → potok
        val dec = Thread {
            try {
                FileOutputStream(write.fileDescriptor).use { out -> decode(ctx, uri, out, channel) { stopped.get() } }
            } catch (_: Throwable) {
            } finally { try { write.close() } catch (_: Throwable) {} }
        }
        val sr = if (!net && offline(ctx)) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) else SpeechRecognizer.createSpeechRecognizer(ctx)
        val text = StringBuilder()
        var finished = false
        fun finish(err: String?) {
            if (finished) return
            finished = true
            stopped.set(true)
            try { sr.destroy() } catch (_: Throwable) {}
            try { read.close() } catch (_: Throwable) {}
            val t = text.toString().trim()
            onDone(t.ifEmpty { null }, if (t.isEmpty()) (err ?: "Nic nie rozpoznano") else null)
        }
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                finish(when (error) {
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Brak polskiego pakietu rozpoznawania mowy — pobierz go w ustawieniach Google (Rozpoznawanie mowy offline)"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS, SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
                        if (net) "NETBłąd sieci" else "Brak internetu i pakietu offline"
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
                    else -> if (net) "NETBłąd rozpoznawania ($error)" else "Błąd rozpoznawania ($error)"
                })
            }
            override fun onResults(results: Bundle?) {
                results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { text.append(it).append(' ') }
                finish(null)
            }
            override fun onSegmentResults(segmentResults: Bundle) {
                segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let {
                    if (it.isNotBlank()) {
                        val seg = it.trim()
                        text.append(seg.replaceFirstChar { c -> c.uppercaseChar() })
                        text.append(if (seg.last() in ".?!…") " " else ". ")
                        onProgress(text.toString())
                    }
                }
            }
            override fun onEndOfSegmentedSession() { finish(null) }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !net)
            // interpunkcja i wielkie litery, model nastawiony na jakość (nie szybkość)
            putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        }
        dec.start()
        try { sr.startListening(i) } catch (t: Throwable) { finish("Nie mogę uruchomić rozpoznawania: ${t.message}") }
        return Job { finish("Przerwano") }
    }

    /** Dekoduje plik do PCM 16 kHz mono 16-bit. */
    private fun decode(ctx: Context, uri: Uri, out: FileOutputStream, channel: Int, stop: () -> Boolean) {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var track = -1
        for (t in 0 until ex.trackCount) if (ex.getTrackFormat(t).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = t; break }
        if (track < 0) return
        ex.selectTrack(track)
        val fmt = ex.getTrackFormat(track)
        val mime = fmt.getString(MediaFormat.KEY_MIME)!!
        var srcRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val raw = mime == MediaFormat.MIMETYPE_AUDIO_RAW
        val codec = if (raw) null else MediaCodec.createDecoderByType(mime).apply { configure(fmt, null, null, 0); start() }
        val info = MediaCodec.BufferInfo()
        var inEos = false
        val rs = Resampler()
        val outBuf = java.io.ByteArrayOutputStream()
        fun emit(pcm: ShortArray, n: Int) {
            // wybór kanału albo miks do mono, potem filtr + zmiana częstotliwości + wyrównanie głośności
            val mono = FloatArray(n)
            for (i in 0 until n) {
                mono[i] = if (channel in 0 until ch && ch > 1) pcm[i * ch + channel].toFloat()
                else { var v = 0f; for (c in 0 until ch) v += pcm[i * ch + c]; v / ch }
            }
            rs.push(mono, srcRate) { v -> outBuf.write(v and 0xFF); outBuf.write((v shr 8) and 0xFF) }
            if (outBuf.size() > 32000) { out.write(outBuf.toByteArray()); outBuf.reset() }
        }
        try {
            if (raw) {
                val bb = java.nio.ByteBuffer.allocate(65536)
                while (!stop()) {
                    val n = ex.readSampleData(bb, 0)
                    if (n < 0) break
                    val sa = ShortArray(n / 2)
                    bb.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(sa)
                    emit(sa, sa.size / ch)
                    ex.advance()
                }
            } else {
                val c = codec!!
                while (!stop()) {
                    if (!inEos) {
                        val idx = c.dequeueInputBuffer(10_000)
                        if (idx >= 0) {
                            val ib = c.getInputBuffer(idx)!!
                            val n = ex.readSampleData(ib, 0)
                            if (n < 0) { c.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEos = true }
                            else { c.queueInputBuffer(idx, 0, n, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val o = c.dequeueOutputBuffer(info, 10_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val of = c.outputFormat
                        srcRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        continue
                    }
                    if (o >= 0) {
                        val ob = c.getOutputBuffer(o)
                        if (ob != null && info.size > 0) {
                            ob.position(info.offset); ob.limit(info.offset + info.size)
                            val sa = ShortArray(info.size / 2)
                            ob.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(sa)
                            emit(sa, sa.size / ch)
                        }
                        c.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
            if (outBuf.size() > 0) out.write(outBuf.toByteArray())
        } finally {
            try { codec?.stop(); codec?.release() } catch (_: Throwable) {}
            ex.release()
        }
    }
}

/**
 * Przygotowanie dźwięku dla rozpoznawania mowy: filtr dolnoprzepustowy (okienkowany sinc — bez niego zmiana
 * 48/44,1 kHz → 16 kHz daje zniekształcenia, które rozpoznawanie „słyszy” jako słowa), interpolacja liniowa
 * do 16 kHz, filtr górnoprzepustowy (buczenie, szum niskich tonów) i powolne wyrównanie głośności
 * (ciche rozmowy telefoniczne → poziom, którego oczekuje model; bez podbijania ciszy i szumu).
 */
internal class Resampler(private val outRate: Int = 16000) {
    private var rate = 0
    private var taps = FloatArray(0)
    private var ring = FloatArray(1)
    private var head = 0
    private var filled = 0
    private var pos = 0.0
    private var prev = 0f
    private var hpX = 0f
    private var hpY = 0f
    private var env = 0f
    private var gain = 1f

    private fun design(r: Int) {
        rate = r
        if (r <= outRate) { taps = floatArrayOf(1f); return }
        val fc = 0.45f * outRate / r  // cięcie tuż pod 8 kHz (względem częstotliwości źródła)
        val half = 24
        taps = FloatArray(2 * half + 1) { i ->
            val k = i - half
            val sinc = if (k == 0) 2 * fc else (Math.sin(2 * Math.PI * fc * k) / (Math.PI * k)).toFloat()
            val w = (0.42 - 0.5 * Math.cos(2 * Math.PI * i / (2 * half)) + 0.08 * Math.cos(4 * Math.PI * i / (2 * half))).toFloat()
            sinc * w
        }
        val sum = taps.sum(); for (i in taps.indices) taps[i] /= sum
    }

    fun push(x: FloatArray, srcRate: Int, out: (Int) -> Unit) {
        if (srcRate != rate) { design(srcRate); ring = FloatArray(taps.size); head = 0; filled = 0; pos = 0.0 }
        val step = srcRate.toDouble() / outRate
        val n = taps.size
        for (v in x) {
            ring[head] = v; head = (head + 1) % n
            if (filled < n) { filled++; if (filled < n) continue }
            var y = 0f
            var j = head  // najstarsza próbka
            for (k in 0 until n) { y += taps[k] * ring[j]; j++; if (j == n) j = 0 }
            // filtrowana próbka y: interpolacja liniowa między prev a y
            while (pos < 1.0) {
                val s = prev + (y - prev) * pos.toFloat()
                out(level(s))
                pos += step
            }
            pos -= 1.0
            prev = y
        }
    }

    private fun level(s0: Float): Int {
        // górnoprzepustowy ~80 Hz
        val hp = 0.969f * (hpY + s0 - hpX); hpX = s0; hpY = hp
        // obwiednia: szybki atak, wolne opadanie
        val a = Math.abs(hp)
        env = if (a > env) env + 0.02f * (a - env) else env + 0.0002f * (a - env)
        // cel: obwiednia ~ 3000 (ok. −20 dBFS); bez podbijania ciszy (env < 150) i najwyżej ×10
        val target = if (env < 150f) gain else (3000f / env).coerceIn(0.5f, 10f)
        gain += 0.0005f * (target - gain)
        val v = hp * gain
        // miękkie ograniczenie zamiast przesterowania
        val lim = 32000f * Math.tanh((v / 32000f).toDouble()).toFloat()
        return lim.toInt().coerceIn(-32768, 32767)
    }
}

/** Akcja z powiadomienia „Transkrypcja czeka na internet”. */
class TranscribeReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Transcriber.ACTION_LOCAL) Transcriber.processLocally(context)
    }
}
