package com.pixelwidget

import android.content.ContentValues
import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Zapis nagrania dźwiękowego: M4A (AAC, domyślnie — otwiera się wszędzie), Opus (najmniejsze pliki) albo WAV.
 * Plik trafia do galerii/odtwarzaczy: Nagrania/PixelWidget/<folder> (Android 12+) albo Muzyka/PixelWidget/<folder>.
 * PCM podawany jako 16-bit little-endian, [channels] kanałów, [rate] Hz.
 */
class AudioFile(private val ctx: Context, val format: String, val rate: Int, val channels: Int, folder: String, baseName: String) {
    companion object {
        val FORMATS = listOf("m4a" to "M4A (polecany)", "opus" to "Opus (najmniejszy)", "wav" to "WAV (bez kompresji)")
        fun mime(f: String) = when (f) { "opus" -> "audio/ogg"; "wav" -> "audio/wav"; else -> "audio/mp4" }
        fun ext(f: String) = when (f) { "opus" -> "ogg"; "wav" -> "wav"; else -> "m4a" }
        fun relPath(folder: String) = (if (Build.VERSION.SDK_INT >= 31) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC) + "/PixelWidget/" + folder

        /** Nagrania z folderu (najnowsze najpierw). */
        fun list(ctx: Context, folder: String, limit: Int = 60): List<Item> {
            val out = ArrayList<Item>()
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.SIZE),
                        "${MediaStore.Audio.Media.RELATIVE_PATH} LIKE ?", arrayOf(relPath(folder) + "%"), "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use { c ->
                        while (c.moveToNext() && out.size < limit) out.add(Item(
                            android.content.ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                            c.getString(1) ?: "", c.getLong(2) * 1000, c.getLong(3), c.getLong(4)))
                    }
                } catch (_: Throwable) {}
            } else {
                val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "PixelWidget/$folder")
                for (f in (dir.listFiles() ?: emptyArray()).sortedByDescending { it.lastModified() }.take(limit))
                    out.add(Item(Uri.fromFile(f), f.name, f.lastModified(), 0, f.length()))
            }
            return out
        }

        /** Nagrania ekranu (Filmy/PixelWidget) — do wspólnego wyszukiwania w tekstach nagrań. */
        fun videos(ctx: Context, limit: Int = 60): List<Item> {
            val out = ArrayList<Item>()
            if (Build.VERSION.SDK_INT >= 29) try {
                ctx.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE),
                    "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?", arrayOf("Movies/PixelWidget%"), "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { c ->
                    while (c.moveToNext() && out.size < limit) out.add(Item(
                        android.content.ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)),
                        c.getString(1) ?: "", c.getLong(2) * 1000, c.getLong(3), c.getLong(4)))
                }
            } catch (_: Throwable) {}
            return out
        }

        fun delete(ctx: Context, u: Uri) {
            try { if (u.scheme == "file") File(u.path!!).delete() else ctx.contentResolver.delete(u, null, null) } catch (_: Throwable) {}
        }

        /** Usuwa nagrania starsze niż [days] dni (0 = nigdy). */
        fun prune(ctx: Context, folder: String, days: Int) {
            if (days <= 0) return
            val limit = System.currentTimeMillis() - days * 86_400_000L
            for (it in list(ctx, folder, 2000)) if (it.date in 1 until limit) delete(ctx, it.uri)
        }
    }

    class Item(val uri: Uri, val name: String, val date: Long, val durMs: Long, val size: Long)

    val displayName = "$baseName.${ext(format)}"
    var uri: Uri? = null
        private set
    private var file: File? = null
    private var pfd: ParcelFileDescriptor? = null
    private var muxer: MediaMuxer? = null
    private var codec: MediaCodec? = null
    private var track = -1
    private var started = false
    private var wav: RandomAccessFile? = null
    private var wavBytes = 0L
    private var frames = 0L
    var bytes = 0L
        private set
    val durationMs get() = frames * 1000 / rate

    fun open() {
        if (Build.VERSION.SDK_INT >= 29) {
            val cv = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.MIME_TYPE, mime(format))
                put(MediaStore.Audio.Media.RELATIVE_PATH, relPath(folderName))
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val u = ctx.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cv) ?: throw IllegalStateException("Brak miejsca na nagranie")
            uri = u
            pfd = ctx.contentResolver.openFileDescriptor(u, "rw")
        } else {
            val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_MUSIC), "PixelWidget/$folderName").apply { mkdirs() }
            file = File(dir, displayName)
            uri = Uri.fromFile(file)
        }
        when (format) {
            "wav" -> {
                val raf = if (pfd != null) RandomAccessFile("/proc/self/fd/${pfd!!.fd}", "rw") else RandomAccessFile(file, "rw")
                raf.setLength(0)
                raf.write(ByteArray(44))
                wav = raf
            }
            else -> {
                val opus = format == "opus" && Build.VERSION.SDK_INT >= 29
                val mimeType = if (opus) MediaFormat.MIMETYPE_AUDIO_OPUS else MediaFormat.MIMETYPE_AUDIO_AAC
                val f = MediaFormat.createAudioFormat(mimeType, rate, channels).apply {
                    setInteger(MediaFormat.KEY_BIT_RATE, if (opus) (if (channels == 2) 48_000 else 24_000) else (if (channels == 2) 128_000 else 64_000))
                    if (!opus) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768)
                }
                val c = MediaCodec.createEncoderByType(mimeType)
                c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                c.start()
                codec = c
                val outFmt = if (opus) MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                muxer = if (pfd != null) MediaMuxer(pfd!!.fileDescriptor, outFmt) else MediaMuxer(file!!.absolutePath, outFmt)
            }
        }
    }

    private val folderName = folder

    /** Dopisuje próbki PCM (16-bit LE). */
    fun write(pcm: ByteArray, len: Int) {
        if (len <= 0) return
        wav?.let { it.write(pcm, 0, len); wavBytes += len; frames += len / (2 * channels); bytes = wavBytes; return }
        val c = codec ?: return
        var off = 0
        while (off < len) {
            val idx = c.dequeueInputBuffer(10_000)
            if (idx < 0) { drain(false); continue }
            val buf = c.getInputBuffer(idx)!!
            buf.clear()
            val n = minOf(buf.remaining() / (2 * channels) * (2 * channels), len - off)
            buf.put(pcm, off, n)
            val pts = frames * 1_000_000L / rate
            c.queueInputBuffer(idx, 0, n, pts, 0)
            frames += n / (2 * channels)
            off += n
            drain(false)
        }
    }

    private fun drain(eos: Boolean) {
        val c = codec ?: return
        val m = muxer ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val idx = c.dequeueOutputBuffer(info, if (eos) 10_000 else 0)
            if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) { if (!eos) return else continue }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = m.addTrack(c.outputFormat); m.start(); started = true; continue }
            if (idx < 0) continue
            val ob = c.getOutputBuffer(idx)
            val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
            if (ob != null && info.size > 0 && !config && started) { m.writeSampleData(track, ob, info); bytes += info.size }
            c.releaseOutputBuffer(idx, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** Zamyka plik. Zwraca true, gdy nagranie ma treść (inaczej plik jest usuwany). */
    fun close(): Boolean {
        var ok = false
        try {
            wav?.let { raf ->
                val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                hdr.put("RIFF".toByteArray()).putInt((36 + wavBytes).toInt()).put("WAVE".toByteArray())
                hdr.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate)
                    .putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
                hdr.put("data".toByteArray()).putInt(wavBytes.toInt())
                raf.seek(0); raf.write(hdr.array()); raf.close()
                ok = wavBytes > rate   // > ~0,5 s
            }
            codec?.let { c ->
                val idx = c.dequeueInputBuffer(10_000)
                if (idx >= 0) c.queueInputBuffer(idx, 0, 0, frames * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(true)
                c.stop(); c.release()
                if (started) { muxer?.stop(); ok = frames > rate / 2 }
                muxer?.release()
            }
        } catch (_: Throwable) {}
        try { pfd?.close() } catch (_: Throwable) {}
        val u = uri
        if (u != null && Build.VERSION.SDK_INT >= 29 && u.scheme != "file") {
            if (ok) ctx.contentResolver.update(u, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
            else try { ctx.contentResolver.delete(u, null, null) } catch (_: Throwable) {}
        } else if (!ok) file?.delete()
        return ok
    }
}
