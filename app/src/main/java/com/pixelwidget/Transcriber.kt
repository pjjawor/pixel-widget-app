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
    fun get(ctx: Context, name: String): String? = p(ctx).getString(name, null)
    fun set(ctx: Context, name: String, text: String) = p(ctx).edit().putString(name, text).apply()
    fun all(ctx: Context): Map<String, String> = p(ctx).all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()

    class Job(val cancel: () -> Unit)

    /**
     * Uruchamia transkrypcję (wywołać na wątku UI). [onProgress] dostaje dotychczasowy tekst, [onDone] — wynik albo błąd.
     */
    fun run(ctx: Context, uri: Uri, onProgress: (String) -> Unit, onDone: (String?, String?) -> Unit): Job? {
        if (Build.VERSION.SDK_INT < 33) { onDone(null, "Transkrypcja wymaga Androida 13 lub nowszego"); return null }
        val pipe = ParcelFileDescriptor.createPipe()
        val read = pipe[0]
        val write = pipe[1]
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        // dekodowanie w tle → potok
        val dec = Thread {
            try {
                FileOutputStream(write.fileDescriptor).use { out -> decode(ctx, uri, out) { stopped.get() } }
            } catch (_: Throwable) {
            } finally { try { write.close() } catch (_: Throwable) {} }
        }
        val sr = if (offline(ctx) && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx) else SpeechRecognizer.createSpeechRecognizer(ctx)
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
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Brak internetu i pakietu offline"
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
                    else -> "Błąd rozpoznawania ($error)"
                })
            }
            override fun onResults(results: Bundle?) {
                results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { text.append(it).append(' ') }
                finish(null)
            }
            override fun onSegmentResults(segmentResults: Bundle) {
                segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let {
                    if (it.isNotBlank()) { text.append(it.trim()).append(". "); onProgress(text.toString()) }
                }
            }
            override fun onEndOfSegmentedSession() { finish(null) }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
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
    private fun decode(ctx: Context, uri: Uri, out: FileOutputStream, stop: () -> Boolean) {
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
        var pos = 0.0          // pozycja w próbkach źródła (resampling)
        val step = { srcRate / 16000.0 }
        val outBuf = java.io.ByteArrayOutputStream()
        fun emit(pcm: ShortArray, n: Int) {
            // n = liczba ramek; prosty resampling do 16 kHz i miks do mono
            val frames = n
            val s = step()
            while (pos < frames) {
                val i = pos.toInt()
                var v = 0
                for (c in 0 until ch) v += pcm[i * ch + c].toInt()
                v /= ch
                outBuf.write(v and 0xFF); outBuf.write((v shr 8) and 0xFF)
                pos += s
            }
            pos -= frames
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
