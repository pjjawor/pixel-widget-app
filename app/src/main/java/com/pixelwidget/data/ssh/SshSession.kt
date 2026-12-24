package com.pixelwidget.data.ssh

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.jcraft.jsch.Channel
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.Session
import com.pixelwidget.core.terminal.Term
import com.pixelwidget.core.terminal.TermKeys
import java.io.OutputStream
import java.util.concurrent.Executors

/** Jedna karta terminala: połączenie, emulator, wznawianie. Żyje w procesie aplikacji także po zamknięciu ekranu. */
class SshSession(private val app: Context, var profile: SshStore.Profile) {
    enum class State { CONNECTING, READY, CLOSED }

    val term = Term(80, 24)
    @Volatile var state = State.CONNECTING; private set
    @Volatile var error: String? = null; private set
    @Volatile var startedAt = 0L; private set
    @Volatile private var session: Session? = null
    @Volatile private var channel: Channel? = null
    @Volatile private var out: OutputStream? = null
    @Volatile private var closedByUser = false
    @Volatile private var gen = 0
    /** błędy przekierowań portów */
    @Volatile var tunnelInfo: String = ""; private set
    private val writer = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    /** zmiana stanu albo zawartości (wątek UI) */
    var onChange: (() -> Unit)? = null
    var onBell: (() -> Unit)? = null
    private var posted = false

    init {
        term.reply = { send(it) }
        term.onBell = { main.post { onBell?.invoke() } }
    }

    /** Odświeżenie widoku najwyżej raz na klatkę, niezależnie od liczby pakietów. */
    private fun changed() { synchronized(this) { if (posted) return; posted = true }; main.postDelayed({ synchronized(this) { posted = false }; onChange?.invoke() }, 12L) }

    fun start() { closedByUser = false; val g = ++gen; error = null; state = State.CONNECTING; changed(); Thread({ run(g) }, "ssh-${profile.id}").start() }

    private fun note(s: String, color: Int = 35) = term.feed("\u001b[0;${color}m$s\u001b[0m\r\n")

    private fun run(g: Int) {
        var attempt = 0
        while (g == gen && !closedByUser) {
            state = State.CONNECTING; changed()
            note(if (attempt == 0) "Łączę z ${profile.address}…" else "Ponowne łączenie (próba $attempt)…"); changed()
            var wasReady = false
            try {
                val s = Ssh.connect(app, profile, SshManager.ask)
                if (g != gen) { s.disconnect(); return }
                session = s
                openTunnels(s)
                val c: Channel = if (profile.tmux) (s.openChannel("exec") as ChannelExec).apply { setCommand(Ssh.TMUX_CMD); setPty(true); setPtyType("xterm-256color", term.cols, term.rows, 0, 0); try { setEnv("LANG", "C.UTF-8") } catch (_: Throwable) {} }
                    else (s.openChannel("shell") as ChannelShell).apply { setPtyType("xterm-256color", term.cols, term.rows, 0, 0); try { setEnv("LANG", "C.UTF-8") } catch (_: Throwable) {} }
                val inp = c.inputStream; val o = c.outputStream
                c.connect(15_000)
                if (g != gen) { s.disconnect(); return }
                channel = c; out = o; state = State.READY; startedAt = System.currentTimeMillis(); wasReady = true; attempt = 0
                SshStore.touch(app, profile.id); changed()
                greet(g, delayMs = 2000)   // zapas dla serwerów, które na początku nic nie piszą
                val buf = ByteArray(32 * 1024)
                var first = true
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    term.feed(buf, 0, n); changed()
                    if (first) { first = false; greet(g, delayMs = 200) }
                }
                // zwykłe wyjście z powłoki (exit) kończy sesję; zerwane połączenie — próbujemy dalej
                // (kod wyjścia potrafi przyjść chwilę po końcu danych)
                val wait = System.currentTimeMillis() + 2000
                while (c.exitStatus < 0 && s.isConnected && !c.isClosed && System.currentTimeMillis() < wait) Thread.sleep(20)
                val clean = c.exitStatus >= 0
                closeQuietly()
                if (clean || closedByUser) { if (g == gen) { state = State.CLOSED; error = null; note("\r\nSesja zakończona."); changed() }; return }
                throw java.io.IOException("Połączenie zerwane")
            } catch (t: Throwable) {
                closeQuietly()
                if (g != gen || closedByUser) return
                val m = Ssh.explain(t, profile)
                // zerwane w środku vima/htopa: wróć ze stanu pełnoekranowego
                if (wasReady) term.feed("\u001b[?1049l\u001b[?1000l\u001b[?1002l\u001b[?1003l\u001b[?2004l\u001b[?1l\u001b[?25h\u001b[r\u001b[999;1H")
                note("\r\n" + (if (wasReady) "Połączenie zerwane." else m), 31)
                val transient = t !is Ssh.Cancelled && (wasReady || attempt > 0) && !m.startsWith("Zły") && !m.startsWith("Serwer nie przyjął")
                if (!SshStore.opts(app).reconnect || !transient || attempt >= 6) { error = m; state = State.CLOSED; changed(); return }
                attempt++
                error = m; changed()
                val until = System.currentTimeMillis() + longArrayOf(1000, 2000, 4000, 8000, 15000, 30000)[attempt - 1]
                while (System.currentTimeMillis() < until && g == gen && !closedByUser) Thread.sleep(200)
            }
        }
    }

    @Volatile private var greeted: Channel? = null

    /** Komenda startowa i tekst czekający na połączenie — dopiero gdy powłoka się odezwie; wcześniej wpisane znaki potrafią zginąć. */
    private fun greet(g: Int, delayMs: Long) {
        main.postDelayed({
            val c = channel
            if (g != gen || c == null || greeted === c) return@postDelayed
            greeted = c
            if (profile.startup.isNotBlank()) send(profile.startup.trim().replace("\r\n", "\n").replace('\n', '\r') + "\r")
            pending?.let { pending = null; paste(it) }
        }, delayMs)
    }

    private fun openTunnels(s: Session) {
        val ok = ArrayList<String>(); val bad = ArrayList<String>()
        for (t in SshStore.tunnels(profile.tunnels)) try { s.setPortForwardingL("127.0.0.1", t.local, t.host, t.remote); ok += "$t" } catch (_: Throwable) { bad += "$t" }
        tunnelInfo = ok.joinToString(", ")
        if (ok.isNotEmpty()) note("Przekierowania: " + ok.joinToString(", "))
        if (bad.isNotEmpty()) note("Port zajęty, pominięto: " + bad.joinToString(", "), 33)
    }

    private fun closeQuietly() {
        val c = channel; val s = session; channel = null; session = null; out = null
        try { c?.disconnect() } catch (_: Throwable) {}
        try { s?.disconnect() } catch (_: Throwable) {}
    }

    fun close() { closedByUser = true; gen++; state = State.CLOSED; Thread { closeQuietly() }.start(); try { writer.shutdown() } catch (_: Throwable) {} }

    fun send(b: ByteArray) { try { writer.execute { try { out?.let { it.write(b); it.flush() } } catch (_: Throwable) {} } } catch (_: Throwable) {} }
    fun send(s: String) = send(s.toByteArray(Charsets.UTF_8))
    /** Wpisuje tekst w terminal teraz albo zaraz po połączeniu. */
    fun typeWhenReady(s: String) { if (state == State.READY) paste(s) else pending = s }
    @Volatile private var pending: String? = null
    fun paste(s: String) = send(TermKeys.paste(s, term.bracketedPaste))

    fun resize(cols: Int, rows: Int) {
        if (cols == term.cols && rows == term.rows) return
        term.resize(cols, rows)
        try { writer.execute { try { when (val c = channel) { is ChannelShell -> c.setPtySize(term.cols, term.rows, 0, 0); is ChannelExec -> c.setPtySize(term.cols, term.rows, 0, 0) } } catch (_: Throwable) {} } } catch (_: Throwable) {}
    }

    /** Aktywne połączenie do poleceń i plików (bez drugiego logowania). */
    fun live(): Session? = session?.takeIf { it.isConnected }

    /** Czy serwer właśnie pyta o hasło (wtedy nic nie zapisujemy w historii). */
    fun askingPassword(): Boolean = synchronized(term.lock) { term.row(term.cy)?.text(0, term.cx)?.let { PW.containsMatchIn(it.trimEnd()) } ?: false }

    companion object { private val PW = Regex("(password|passphrase|hasło|haslo|passcode|PIN|verification code|kod)[^:]{0,60}:$", RegexOption.IGNORE_CASE) }
}
