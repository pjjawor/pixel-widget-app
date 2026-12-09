package com.pixelwidget

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.view.WindowManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Ustawienia nagrywania ekranu. */
object ScreenRecPrefs {
    private const val P = "pixelwidget_rec"
    private fun p(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)

    /** Dźwięk: telefon + mikrofon / tylko telefon / tylko mikrofon / bez dźwięku. */
    val AUDIO = listOf("all" to "Wszystko: Ty, rozmówca i dźwięki telefonu", "system_mic" to "Telefon + mikrofon (bez rozmówcy)", "system" to "Tylko dźwięk telefonu", "mic" to "Tylko mikrofon", "none" to "Bez dźwięku")
    val RES = listOf("native" to "Pełna", "1080" to "1080p", "720" to "720p")
    val QUALITY = listOf("high" to "Wysoka", "normal" to "Normalna", "small" to "Mały plik")

    fun audio(ctx: Context) = p(ctx).getString("audio", "all")!!.let { if (it == "videocall") "all" else it }
    /** Czy tryb chce głosu rozmówcy (przez proces pomocniczy nagrywania rozmów). */
    fun wantsPeer(mode: String) = mode == "all" || mode == "videocall"
    fun res(ctx: Context) = p(ctx).getString("res", "1080")!!
    fun quality(ctx: Context) = p(ctx).getString("quality", "high")!!
    fun fps(ctx: Context) = p(ctx).getInt("fps", 30)
    fun countdown(ctx: Context) = p(ctx).getInt("countdown", 3)
    fun bubble(ctx: Context) = p(ctx).getBoolean("bubble", true)
    fun stopOnScreenOff(ctx: Context) = p(ctx).getBoolean("screenOff", false)
    /** Po zapisaniu od razu zamień mowę na tekst (w tle). */
    fun autoText(ctx: Context) = p(ctx).getBoolean("autoText", false)

    fun set(ctx: Context, k: String, v: Any) {
        val e = p(ctx).edit()
        when (v) { is String -> e.putString(k, v); is Int -> e.putInt(k, v); is Boolean -> e.putBoolean(k, v) }
        e.apply()
    }

    // „wideorozmowa”: dźwięk z procesu pomocniczego (jak przy nagrywaniu rozmów); gdy niedostępny — zwykły telefon + mikrofon
    fun usesMic(mode: String) = mode == "system_mic" || mode == "mic" || wantsPeer(mode)
    fun usesSystem(mode: String) = mode == "system_mic" || mode == "system" || wantsPeer(mode)
}

/**
 * Silnik nagrywania: wirtualny ekran → koder H.264 (powierzchnia), dźwięk telefonu (AudioPlaybackCapture)
 * i/lub mikrofon → miks → AAC, wszystko do MP4. Pauza: wstrzymuje zapis i przesuwa znaczniki czasu, więc film
 * nie ma dziury. Wywołania z wątku usługi; kodery działają na własnych wątkach.
 */
class ScreenRecording(
    private val ctx: Context,
    private val projection: MediaProjection,
    private val audioMode: String,
    resPref: String,
    qualityPref: String,
    private val fps: Int,
) {
    val width: Int
    val height: Int
    private val dpi: Int
    private val bitrate: Int

    private lateinit var muxer: MediaMuxer
    private var pfd: ParcelFileDescriptor? = null
    var uri: Uri? = null
        private set
    var file: File? = null
        private set
    var displayName = ""
        private set

    private var video: MediaCodec? = null
    private var display: VirtualDisplay? = null
    private var audio: MediaCodec? = null
    private var sysRec: AudioRecord? = null
    private var micRec: AudioRecord? = null
    /** Wideorozmowa: Twój mikrofon (L) + dźwięk rozmowy z komunikatora (P) z procesu pomocniczego. */
    private var helper: CallEngine.Stream? = null
    /** Tryb wideorozmowy przełączony na zwykły dźwięk (proces pomocniczy niedostępny). */
    var helperFallback: String? = null
        private set

    private val lock = Object()
    private var videoTrack = -1
    private var audioTrack = -1
    private var muxerStarted = false
    @Volatile private var running = false
    @Volatile var paused = false
        private set
    private var baseUs = 0L
    @Volatile private var pausedUs = 0L
    private var pauseStartUs = 0L
    private var lastVideoPts = -1L
    private var lastAudioPts = -1L
    private var gotKey = false
    @Volatile var bytesWritten = 0L
        private set
    @Volatile var error: String? = null
        private set
    private var vThread: Thread? = null
    private var aThread: Thread? = null

    private val sampleRate = 48000

    init {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val (sw, sh) = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else ctx.resources.displayMetrics.let { it.widthPixels to it.heightPixels }
        dpi = ctx.resources.displayMetrics.densityDpi
        val short = min(sw, sh)
        val target = when (resPref) { "720" -> 720; "1080" -> 1080; else -> short }.coerceAtMost(short)
        var scale = target.toFloat() / short
        var w = even16((sw * scale).roundToInt())
        var h = even16((sh * scale).roundToInt())
        // koder musi obsłużyć ten rozmiar (wiele koderów H.264 ma limit ~1920 na dłuższym boku)
        val caps = avcCaps()
        if (caps != null) {
            var guard = 0
            while (!caps.isSizeSupported(w, h) && guard++ < 20) {
                scale *= 0.9f
                w = even16((sw * scale).roundToInt()); h = even16((sh * scale).roundToInt())
            }
        }
        width = w; height = h
        val factor = when (qualityPref) { "small" -> 0.05f; "normal" -> 0.09f; else -> 0.15f }
        var br = (w * h * fps * factor).toInt().coerceIn(1_500_000, 40_000_000)
        caps?.bitrateRange?.let { br = br.coerceIn(it.lower, it.upper) }
        bitrate = br
    }

    private fun even16(v: Int) = max(16, v / 16 * 16)

    private fun avcCaps(): MediaCodecInfo.VideoCapabilities? = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
            ?.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)?.videoCapabilities
    } catch (_: Throwable) { null }

    /** Plik wynikowy: Filmy/PixelWidget (galeria go widzi); na starszych Androidach — folder aplikacji. */
    private fun openOutput() {
        displayName = "Ekran " + SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date()) + ".mp4"
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/PixelWidget")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val u = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv) ?: throw IllegalStateException("Brak miejsca na nagranie")
            uri = u
            val fd = ctx.contentResolver.openFileDescriptor(u, "rw") ?: throw IllegalStateException("Nie mogę otworzyć pliku")
            pfd = fd
            muxer = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } else {
            val dir = File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES), "PixelWidget").apply { mkdirs() }
            val f = File(dir, displayName)
            file = f
            muxer = MediaMuxer(f.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        openOutput()
        // --- obraz ---
        val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            // nieruchomy ekran też daje klatki (ciągła oś czasu, poprawne przewijanie)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / max(1, fps / 2))
        }
        val v = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        v.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = v.createInputSurface()
        v.start()
        video = v
        // --- dźwięk ---
        if (ScreenRecPrefs.wantsPeer(audioMode)) {
            // komunikatory i zwykłe rozmowy blokują nagrywanie rozmówcy — proces pomocniczy (powłoka) ma do niego dostęp.
            // W trakcie zwykłej rozmowy telefonicznej: źródła rozmowy (wg autotestu), poza nią: mikrofon + cały dźwięk telefonu.
            val gsm = CallRec.inGsmCall()
            val (l, r) = if (!gsm) "mic" to "play" else when (CallRecPrefs.gsmStrategy(ctx)) { "updown" -> "up" to "down"; "mic" -> "mic" to "play"; else -> "call" to "play" }
            helper = try { if (CallEngine.paired(ctx) && CallEngine.ensure(ctx)) CallEngine.stream(ctx, l, r, sampleRate) else null } catch (_: Throwable) { null }
            // bez procesu pomocniczego: zwykły dźwięk telefonu + mikrofon (powiadomienie pokazuje, że rozmówcy nie będzie)
        }
        val wantSys = helper == null && ScreenRecPrefs.usesSystem(audioMode) && Build.VERSION.SDK_INT >= 29
        val wantMic = helper == null && ScreenRecPrefs.usesMic(audioMode)
        if (wantSys) sysRec = try { buildSystemRecord() } catch (t: Throwable) { null }
        if (wantMic) micRec = try { buildMicRecord(echoCancel = sysRec != null) } catch (t: Throwable) { null }
        if (sysRec != null || micRec != null || helper != null) {
            val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 160_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            val a = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            a.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            a.start()
            audio = a
        }
        baseUs = System.nanoTime() / 1000L
        running = true
        display = projection.createVirtualDisplay("PixelWidgetRec", width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null)
        vThread = Thread({ drainVideo() }, "rec-video").apply { start() }
        if (audio != null) {
            sysRec?.startRecording()
            micRec?.startRecording()
            aThread = Thread({ if (helper != null) helperLoop() else audioLoop() }, "rec-audio").apply { start() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun buildSystemRecord(): AudioRecord? {
        if (Build.VERSION.SDK_INT < 29) return null
        val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord.Builder().setAudioFormat(fmt).setBufferSizeInBytes(max(min, 4096) * 4).setAudioPlaybackCaptureConfig(cfg).build()
        return if (r.state == AudioRecord.STATE_INITIALIZED) r else { r.release(); null }
    }

    @SuppressLint("MissingPermission")
    private fun buildMicRecord(echoCancel: Boolean): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // Dźwięk telefonu nagrywamy bezpośrednio, więc to, co mikrofon słyszy z głośnika, dałoby echo (podwójny dźwięk).
        // Źródło „komunikacja głosowa” ma wbudowane usuwanie echa z głośnika; dokładamy też systemowe efekty AEC/NS.
        val src = if (echoCancel) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
        val r = AudioRecord(src, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, 2048) * 4)
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return null }
        if (echoCancel) {
            try { if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) android.media.audiofx.AcousticEchoCanceler.create(r.audioSessionId)?.enabled = true } catch (_: Throwable) {}
            try { if (android.media.audiofx.NoiseSuppressor.isAvailable()) android.media.audiofx.NoiseSuppressor.create(r.audioSessionId)?.enabled = true } catch (_: Throwable) {}
        }
        return r
    }

    private fun nowUs() = System.nanoTime() / 1000L

    fun pause() {
        if (paused || !running) return
        pauseStartUs = nowUs()
        paused = true
    }

    fun resume() {
        if (!paused) return
        pausedUs += nowUs() - pauseStartUs
        paused = false
        // po wznowieniu zaczynamy od klatki kluczowej (czyste przejście)
        try { video?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (_: Throwable) {}
    }

    /** Czas nagrania bez pauz (ms). */
    fun elapsedMs(): Long {
        if (!running && baseUs == 0L) return 0
        val end = if (paused) pauseStartUs else nowUs()
        return ((end - baseUs - pausedUs) / 1000L).coerceAtLeast(0)
    }

    private fun maybeStartMuxer() {
        if (muxerStarted || videoTrack < 0) return
        if (audio != null && audioTrack < 0) return
        muxer.start()
        muxerStarted = true
        try { video?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (_: Throwable) {}
    }

    private fun drainVideo() {
        val v = video ?: return
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                val idx = v.dequeueOutputBuffer(info, 10_000)
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!running) { /* czekamy na EOS */ } ; continue }
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    synchronized(lock) { videoTrack = muxer.addTrack(v.outputFormat); maybeStartMuxer() }
                    continue
                }
                if (idx < 0) continue
                val buf = v.getOutputBuffer(idx)
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (buf != null && info.size > 0 && !config && !paused) {
                    synchronized(lock) {
                        if (muxerStarted) {
                            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            if (key) gotKey = true
                            val pts = info.presentationTimeUs - baseUs - pausedUs
                            if (gotKey && pts > lastVideoPts && pts >= 0) {
                                info.presentationTimeUs = pts
                                muxer.writeSampleData(videoTrack, buf, info)
                                lastVideoPts = pts
                                bytesWritten += info.size
                            }
                        }
                    }
                }
                v.releaseOutputBuffer(idx, false)
                if (eos) break
            }
        } catch (t: Throwable) {
            if (running) error = "obraz: ${t.message}"
        }
    }

    private fun audioLoop() {
        val a = audio ?: return
        val frames = 1024
        val sys = sysRec
        val mic = micRec
        val sysBuf = ShortArray(frames * 2)
        val micBuf = ShortArray(frames)
        val out = ShortArray(frames * 2)
        var micGain = 1f
        val info = MediaCodec.BufferInfo()
        var eosSent = false
        try {
            while (true) {
                if (!eosSent) {
                    // tempo nadaje mikrofon (daje próbki zawsze); dźwięk telefonu bywa cichy/przerywany, więc czytamy go bez czekania
                    var nSys = 0
                    var nMic = 0
                    val n: Int
                    if (mic != null) {
                        nMic = mic.read(micBuf, 0, micBuf.size)
                        if (sys != null && nMic > 0) nSys = sys.read(sysBuf, 0, nMic * 2, AudioRecord.READ_NON_BLOCKING)
                        n = max(0, nMic)
                    } else if (sys != null) {
                        nSys = sys.read(sysBuf, 0, sysBuf.size)
                        n = max(0, nSys / 2)
                    } else n = 0
                    if (n > 0 && !paused) {
                        // poziomy: jeśli telefon gra głośno, a mikrofon jest dużo cichszy — to echo z głośnika, nie głos
                        var sysPeak = 0; var micPeak = 0
                        if (sys != null) for (i in 0 until minOf(n * 2, max(0, nSys))) sysPeak = max(sysPeak, kotlin.math.abs(sysBuf[i].toInt()))
                        for (i in 0 until minOf(n, max(0, nMic))) micPeak = max(micPeak, kotlin.math.abs(micBuf[i].toInt()))
                        val target = if (sys != null && sysPeak > 2500 && micPeak < sysPeak / 2) 0.2f else 1f
                        micGain += (target - micGain) * (if (target < micGain) 0.6f else 0.08f)
                        for (i in 0 until n) {
                            val s0 = if (sys != null && i * 2 + 1 < nSys) sysBuf[i * 2].toInt() else 0
                            val s1 = if (sys != null && i * 2 + 1 < nSys) sysBuf[i * 2 + 1].toInt() else 0
                            val m = if (i < nMic) (micBuf[i] * micGain).toInt() else 0
                            out[i * 2] = (s0 + m).coerceIn(-32768, 32767).toShort()
                            out[i * 2 + 1] = (s1 + m).coerceIn(-32768, 32767).toShort()
                        }
                        val durUs = n * 1_000_000L / sampleRate
                        var pts = nowUs() - durUs - baseUs - pausedUs
                        if (pts <= lastAudioPts) pts = lastAudioPts + 1
                        lastAudioPts = pts
                        val inIdx = a.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val ib = a.getInputBuffer(inIdx)!!
                            ib.clear()
                            val bytes = n * 4
                            ib.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(out, 0, n * 2)
                            a.queueInputBuffer(inIdx, 0, bytes, max(0, pts), 0)
                        }
                    } else if (n <= 0) {
                        Thread.sleep(5)
                    }
                    if (!running) {
                        val inIdx = a.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) { a.queueInputBuffer(inIdx, 0, 0, max(0, lastAudioPts + 1), MediaCodec.BUFFER_FLAG_END_OF_STREAM); eosSent = true }
                    }
                }
                // wyjście kodera
                while (true) {
                    val idx = a.dequeueOutputBuffer(info, if (eosSent) 10_000 else 0)
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        synchronized(lock) { audioTrack = muxer.addTrack(a.outputFormat); maybeStartMuxer() }
                        continue
                    }
                    if (idx < 0) continue
                    val buf = a.getOutputBuffer(idx)
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buf != null && info.size > 0 && !config) synchronized(lock) {
                        if (muxerStarted) { muxer.writeSampleData(audioTrack, buf, info); bytesWritten += info.size }
                    }
                    a.releaseOutputBuffer(idx, false)
                    if (eos) return
                }
            }
        } catch (t: Throwable) {
            if (running) error = "dźwięk: ${t.message}"
        }
    }

    /** Dźwięk z procesu pomocniczego: stereo 16 bit (L = Ty, P = rozmówca) → miks na oba kanały → AAC. */
    private fun helperLoop() {
        val a = audio ?: return
        val st = helper ?: return
        val frames = 1024
        val inBuf = ByteArray(frames * 4)
        val out = ShortArray(frames * 2)
        val info = MediaCodec.BufferInfo()
        var eosSent = false
        try {
            while (true) {
                if (!eosSent) {
                    var got = 0
                    try {
                        while (got < inBuf.size && running) {
                            val n = st.input.read(inBuf, got, inBuf.size - got)
                            if (n < 0) break
                            got += n
                        }
                    } catch (_: Throwable) { if (running) Thread.sleep(5) }
                    val n = got / 4
                    if (n > 0 && !paused && running) {
                        for (i in 0 until n) {
                            val l = (inBuf[i * 4].toInt() and 0xFF) or (inBuf[i * 4 + 1].toInt() shl 8)
                            val r = if (st.channels == 2) (inBuf[i * 4 + 2].toInt() and 0xFF) or (inBuf[i * 4 + 3].toInt() shl 8) else 0
                            val v = (l + r).coerceIn(-32768, 32767).toShort()
                            out[i * 2] = v; out[i * 2 + 1] = v
                        }
                        val durUs = n * 1_000_000L / sampleRate
                        var pts = nowUs() - durUs - baseUs - pausedUs
                        if (pts <= lastAudioPts) pts = lastAudioPts + 1
                        lastAudioPts = pts
                        val inIdx = a.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val ib = a.getInputBuffer(inIdx)!!
                            ib.clear()
                            ib.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(out, 0, n * 2)
                            a.queueInputBuffer(inIdx, 0, n * 4, max(0, pts), 0)
                        }
                    } else if (n == 0) Thread.sleep(5)
                    if (!running) {
                        val inIdx = a.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) { a.queueInputBuffer(inIdx, 0, 0, max(0, lastAudioPts + 1), MediaCodec.BUFFER_FLAG_END_OF_STREAM); eosSent = true }
                    }
                }
                while (true) {
                    val idx = a.dequeueOutputBuffer(info, if (eosSent) 10_000 else 0)
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        synchronized(lock) { audioTrack = muxer.addTrack(a.outputFormat); maybeStartMuxer() }
                        continue
                    }
                    if (idx < 0) continue
                    val buf = a.getOutputBuffer(idx)
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buf != null && info.size > 0 && !config) synchronized(lock) {
                        if (muxerStarted) { muxer.writeSampleData(audioTrack, buf, info); bytesWritten += info.size }
                    }
                    a.releaseOutputBuffer(idx, false)
                    if (eos) return
                }
            }
        } catch (t: Throwable) {
            if (running) error = "dźwięk rozmowy: ${t.message}"
        }
    }

    /** Kończy nagranie i zapisuje plik. Zwraca true, gdy powstał film. */
    fun stop(): Boolean {
        if (!running) return false
        if (paused) resume()
        running = false
        try { video?.signalEndOfInputStream() } catch (_: Throwable) {}
        // odblokuj czytanie z procesu pomocniczego (helperLoop czeka na dane)
        try { helper?.socket?.shutdownInput() } catch (_: Throwable) {}
        try { vThread?.join(3000) } catch (_: Throwable) {}
        try { aThread?.join(3000) } catch (_: Throwable) {}
        try { display?.release() } catch (_: Throwable) {}
        for (r in listOf(sysRec, micRec)) try { r?.stop(); r?.release() } catch (_: Throwable) {}
        try { helper?.socket?.close() } catch (_: Throwable) {}
        for (c in listOf(video, audio)) try { c?.stop(); c?.release() } catch (_: Throwable) {}
        var ok = false
        synchronized(lock) {
            try { if (muxerStarted) { muxer.stop(); ok = lastVideoPts > 0 } } catch (_: Throwable) {}
            try { muxer.release() } catch (_: Throwable) {}
        }
        try { pfd?.close() } catch (_: Throwable) {}
        try { projection.stop() } catch (_: Throwable) {}
        val u = uri
        if (u != null && Build.VERSION.SDK_INT >= 29) {
            if (ok) ctx.contentResolver.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            else try { ctx.contentResolver.delete(u, null, null) } catch (_: Throwable) {}
        } else if (!ok) file?.delete()
        return ok
    }

    /** Czy dźwięk telefonu faktycznie jest nagrywany (Android 10+). */
    val hasSystemAudio get() = sysRec != null || helper != null
    val hasMic get() = micRec != null || helper != null
}
