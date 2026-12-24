package com.pixelwidget.data.ssh

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpProgressMonitor
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/** Pliki na serwerze (SFTP): lista, pobieranie, wysyłanie, zmiana nazwy, usuwanie. Blokuje — poza wątkiem UI. */
class SshFiles(s: Session) {
    class Entry(val name: String, val dir: Boolean, val link: Boolean, val size: Long, val mtime: Long, val perms: String)

    private val c = (s.openChannel("sftp") as ChannelSftp).apply { connect(12_000) }

    fun home(): String = c.home
    fun close() { try { c.disconnect() } catch (_: Throwable) {} }

    fun list(path: String): List<Entry> {
        val out = ArrayList<Entry>()
        for (o in c.ls(esc(path))) {
            val e = o as ChannelSftp.LsEntry
            if (e.filename == "." || e.filename == "..") continue
            var dir = e.attrs.isDir
            // dowiązanie do folderu zachowuje się jak folder
            if (e.attrs.isLink) dir = try { c.stat(esc(join(path, e.filename))).isDir } catch (_: Throwable) { false }
            out += Entry(e.filename, dir, e.attrs.isLink, e.attrs.size, e.attrs.mTime * 1000L, e.attrs.permissionsString)
        }
        return out.sortedWith(compareByDescending<Entry> { it.dir }.thenBy { it.name.lowercase() })
    }

    fun size(path: String): Long = c.stat(esc(path)).size
    fun exists(path: String): Boolean = try { c.stat(esc(path)); true } catch (_: Throwable) { false }

    /** Odczyt małego pliku; większy niż [max] → wyjątek „toobig”. */
    fun read(path: String, max: Int): ByteArray {
        if (size(path) > max) throw IllegalStateException("toobig")
        val o = ByteArrayOutputStream(); c.get(esc(path), o); return o.toByteArray()
    }

    fun write(path: String, data: ByteArray) = c.put(data.inputStream(), esc(path), ChannelSftp.OVERWRITE)
    fun mkdir(path: String) = c.mkdir(path)
    fun rename(a: String, b: String) = c.rename(esc(a), esc(b))

    fun delete(path: String, dir: Boolean) {
        // dowiązania usuwamy same, bez wchodzenia do środka
        if (!dir || try { c.lstat(esc(path)).isLink } catch (_: Throwable) { false }) { c.rm(esc(path)); return }
        for (e in list(path)) delete(join(path, e.name), e.dir && !e.link)
        c.rmdir(esc(path))
    }

    private class Mon(val total: Long, val f: (Long, Long) -> Boolean) : SftpProgressMonitor {
        var done = 0L; var stopped = false
        override fun init(op: Int, src: String?, dest: String?, max: Long) {}
        override fun count(n: Long): Boolean { done += n; if (!f(done, total)) stopped = true; return !stopped }
        override fun end() {}
    }

    /** [progress] zwraca false, żeby przerwać. Wynik: false = przerwano. */
    fun download(path: String, out: OutputStream, total: Long, progress: (Long, Long) -> Boolean): Boolean { val m = Mon(total, progress); c.get(esc(path), out, m); return !m.stopped }
    fun upload(inp: InputStream, path: String, total: Long, progress: (Long, Long) -> Boolean): Boolean { val m = Mon(total, progress); c.put(inp, esc(path), m, ChannelSftp.OVERWRITE); return !m.stopped }

    companion object {
        fun join(a: String, b: String) = if (a.endsWith("/")) a + b else "$a/$b"
        fun parent(p: String) = p.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
        /** Biblioteka traktuje * ? \ jak wzorce — w nazwach plików trzeba je oznaczyć. */
        fun esc(p: String) = p.replace("\\", "\\\\").replace("*", "\\*").replace("?", "\\?")
        fun human(b: Long): String = when { b < 1024 -> "$b B"; b < 1024 * 1024 -> "${b / 1024} KB"; b < 1024L * 1024 * 1024 -> String.format(java.util.Locale("pl"), "%.1f MB", b / 1048576.0); else -> String.format(java.util.Locale("pl"), "%.2f GB", b / 1073741824.0) }
        /** Dopisuje klucz publiczny do authorized_keys (raz, z właściwymi prawami). */
        fun installKeyCmd(pub: String) = "umask 077; mkdir -p ~/.ssh && touch ~/.ssh/authorized_keys && { grep -qxF ${Ssh.q(pub)} ~/.ssh/authorized_keys || { [ -s ~/.ssh/authorized_keys ] && [ -n \"\$(tail -c1 ~/.ssh/authorized_keys)\" ] && echo >> ~/.ssh/authorized_keys; echo ${Ssh.q(pub)} >> ~/.ssh/authorized_keys; }; } && chmod 700 ~/.ssh && chmod 600 ~/.ssh/authorized_keys"
    }
}
