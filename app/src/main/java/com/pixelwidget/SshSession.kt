package com.pixelwidget

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.jcraft.jsch.Channel
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Pytania w trakcie łączenia (nowy serwer, hasło, kod 2FA). Wywoływane z wątku sieciowego; odpowiedź blokuje. */
interface SshAsk {
    /** [old] = poprzedni odcisk, gdy klucz serwera się ZMIENIŁ (możliwe podsłuchiwanie). */
    fun trust(host: String, type: String, fingerprint: String, old: String?): Boolean
    /** Tekst wpisany przez użytkownika albo null (rezygnacja). [save] = czy pokazać „zapamiętaj”. */
    fun secret(title: String, prompt: String, echo: Boolean, canSave: Boolean): Answer?
    class Answer(val text: String, val save: Boolean)
}

/** Połączenie: konfiguracja biblioteki, uwierzytelnianie, sprawdzanie klucza serwera. Bez interfejsu — testowalne. */
object Ssh {
    class Cancelled : Exception("Anulowano")

    /** Na Androidzie nowoczesne algorytmy (ed25519, curve25519, chacha20) daje Bouncy Castle — wskazujemy je jawnie. */
    private val setup by lazy {
        JSch.setConfig("xdh", "com.jcraft.jsch.bc.XDH")
        JSch.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519")
        JSch.setConfig("ssh-ed448", "com.jcraft.jsch.bc.SignatureEd448")
        JSch.setConfig("keypairgen.eddsa", "com.jcraft.jsch.bc.KeyPairGenEdDSA")
        JSch.setConfig("keypairgen_fromprivate.eddsa", "com.jcraft.jsch.bc.KeyPairGenEdDSA")
        JSch.setConfig("kex", "curve25519-sha256,curve25519-sha256@libssh.org,ecdh-sha2-nistp256,ecdh-sha2-nistp384,ecdh-sha2-nistp521," +
            "diffie-hellman-group-exchange-sha256,diffie-hellman-group16-sha512,diffie-hellman-group18-sha512,diffie-hellman-group14-sha256")
        true
    }

    private const val LEGACY_KEX = ",diffie-hellman-group-exchange-sha1,diffie-hellman-group14-sha1,diffie-hellman-group1-sha1"

    fun jsch(): JSch { check(setup); return JSch() }

    fun fingerprint(key: ByteArray): String =
        "SHA256:" + java.util.Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key))

    private class Repo(val ctx: Context, val ask: SshAsk) : HostKeyRepository {
        var refused = false; var changed = false
        private fun typeOf(k: ByteArray): String { val n = ((k[0].toInt() and 255) shl 24) or ((k[1].toInt() and 255) shl 16) or ((k[2].toInt() and 255) shl 8) or (k[3].toInt() and 255); return String(k, 4, n.coerceIn(0, k.size - 4)) }
        override fun check(host: String, key: ByteArray): Int {
            val b64 = java.util.Base64.getEncoder().encodeToString(key); val type = typeOf(key)
            val known = SshStore.hosts(ctx).filter { it.name == host }
            if (known.any { it.key == b64 }) return HostKeyRepository.OK
            val same = known.firstOrNull { it.type == type }
            // znany serwer, ale inny rodzaj klucza: to też nowy klucz — pytamy jak o zmianę
            val old = (same ?: known.firstOrNull())?.let { fingerprint(java.util.Base64.getDecoder().decode(it.key)) }
            changed = old != null
            return if (ask.trust(host, type, fingerprint(key), old)) {
                if (old != null) SshStore.forget(ctx, host)
                SshStore.trust(ctx, host, type, b64); HostKeyRepository.OK
            } else { refused = true; HostKeyRepository.NOT_INCLUDED }
        }
        override fun add(hostkey: HostKey, ui: UserInfo?) {}
        override fun remove(host: String, type: String?) {}
        override fun remove(host: String, type: String?, key: ByteArray?) {}
        override fun getKnownHostsRepositoryID() = "PixelWidget"
        override fun getHostKey(): Array<HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<HostKey> =
            SshStore.hosts(ctx).filter { (host == null || it.name == host) && (type == null || it.type == type) }
                .mapNotNull { try { HostKey(it.name, java.util.Base64.getDecoder().decode(it.key)) } catch (_: Throwable) { null } }.toTypedArray()
    }

    private class Info(val ctx: Context, val pr: SshStore.Profile, val ask: SshAsk) : UserInfo, UIKeyboardInteractive {
        var cancelled = false; var pw: String? = null; private var toSave: String? = null
        override fun getPassphrase(): String? = pw
        override fun getPassword(): String? = pw
        override fun promptPassword(m: String): Boolean {
            val a = ask.secret(pr.title, "Hasło użytkownika ${pr.user}", false, pr.auth != "ask") ?: run { cancelled = true; return false }
            pw = a.text; toSave = if (a.save) a.text else null; return true
        }
        override fun promptPassphrase(m: String): Boolean {
            val a = ask.secret(pr.title, "Hasło do klucza", false, false) ?: run { cancelled = true; return false }
            pw = a.text; return true
        }
        override fun promptYesNo(m: String) = false
        override fun showMessage(m: String) {}
        override fun promptKeyboardInteractive(dest: String, name: String, instr: String, prompt: Array<String>, echo: BooleanArray): Array<String>? {
            val out = Array(prompt.size) { "" }
            for (i in prompt.indices) {
                val isPw = prompt[i].contains("assword", true) || prompt[i].contains("hasło", true)
                val a = ask.secret(pr.title, listOf(name, instr, prompt[i]).filter { it.isNotBlank() }.joinToString("\n").trim().trimEnd(':'), echo[i], isPw && pr.auth != "ask")
                    ?: run { cancelled = true; return null }
                out[i] = a.text; if (isPw && a.save) toSave = a.text
            }
            return out
        }
        /** Hasło zapisujemy dopiero, gdy serwer je przyjął. */
        fun commit() { toSave?.let { Vault.put(ctx, pr.secretId, it) } }
    }

    /** Nawiązuje połączenie (blokuje). Rzuca [Cancelled] po rezygnacji albo wyjątek z opisem dla [explain]. */
    fun connect(ctx: Context, pr: SshStore.Profile, ask: SshAsk, timeoutMs: Int = 15000): Session {
        val j = jsch()
        if (pr.auth == "key") {
            val k = SshStore.key(ctx, pr.keyId) ?: throw IllegalStateException("nokey")
            val prv = Vault.get(ctx, k.secretId) ?: throw IllegalStateException("nokey")
            j.addIdentity(k.name, prv, null, Vault.get(ctx, k.passId))
        }
        val s = j.getSession(pr.user.ifBlank { "root" }, pr.host, pr.port)
        val repo = Repo(ctx, ask); val info = Info(ctx, pr, ask)
        s.hostKeyRepository = repo
        s.setConfig("StrictHostKeyChecking", "yes")
        s.setConfig("PreferredAuthentications", if (pr.auth == "key") "publickey,keyboard-interactive,password" else "password,keyboard-interactive,publickey")
        s.setConfig("NumberOfPasswordPrompts", "3")
        if (pr.legacy) {
            s.setConfig("kex", JSch.getConfig("kex") + LEGACY_KEX)
            s.setConfig("server_host_key", JSch.getConfig("server_host_key") + ",ssh-rsa,ssh-dss")
            s.setConfig("PubkeyAcceptedAlgorithms", JSch.getConfig("PubkeyAcceptedAlgorithms") + ",ssh-rsa")
            for (d in listOf("cipher.s2c", "cipher.c2s")) s.setConfig(d, JSch.getConfig(d) + ",aes128-cbc,aes192-cbc,aes256-cbc,3des-cbc")
        }
        if (pr.auth == "password") Vault.get(ctx, pr.secretId)?.let { s.setPassword(it) }
        s.userInfo = info
        s.setServerAliveInterval(25_000); s.serverAliveCountMax = 3
        try { s.connect(timeoutMs) } catch (t: Throwable) {
            try { s.disconnect() } catch (_: Throwable) {}
            if (info.cancelled) throw Cancelled()
            if (repo.refused) throw IllegalStateException(if (repo.changed) "hostchanged" else "hostrefused")
            throw t
        }
        info.commit()
        return s
    }

    /** Błąd po ludzku: co się stało i co zrobić. */
    fun explain(t: Throwable, pr: SshStore.Profile? = null): String {
        val chain = generateSequence(t) { it.cause }.take(6).toList()
        val m = chain.joinToString(" | ") { (it.message ?: "") + " " + it.javaClass.simpleName }
        val port = pr?.port ?: 22
        return when {
            t is Cancelled -> "Anulowano."
            "nokey" in m -> "Wybrany klucz nie istnieje w telefonie. Wskaż klucz w edycji profilu."
            "hostchanged" in m -> "Klucz serwera się zmienił i nie został zaakceptowany."
            "hostrefused" in m -> "Klucz serwera nie został zaakceptowany."
            "UnknownHost" in m -> "Nie znam takiego adresu: ${pr?.host ?: ""}. Sprawdź nazwę albo internet."
            "refused" in m -> "Serwer odrzucił połączenie na porcie $port. Czy usługa SSH działa?"
            "Auth fail" in m || "Auth cancel" in m || "USERAUTH fail" in m || "Too many authentication" in m -> if (pr?.auth == "key") "Serwer nie przyjął klucza. Dodaj klucz publiczny do ~/.ssh/authorized_keys." else "Zły login albo hasło."
            "Algorithm negotiation" in m -> "Serwer używa starych szyfrów. Włącz „Stary serwer” w opcjach profilu."
            "timeout" in m.lowercase() || "timed out" in m.lowercase() || "NoRouteToHost" in m || "unreachable" in m.lowercase() -> "Serwer nie odpowiada (${pr?.host ?: ""}:$port). Czy jest włączony i w tej samej sieci?"
            "invalid privatekey" in m.lowercase() -> "Nie da się odczytać klucza prywatnego."
            "SSH-" in m || "invalid server's version" in m -> "Pod tym adresem nie działa serwer SSH."
            else -> (t.message ?: t.javaClass.simpleName).substringAfter(": ").take(160)
        }
    }

    class ExecResult(val out: String, val err: String, val code: Int, val ms: Long, val cut: Boolean = false) { val ok get() = code == 0 }

    /** Wykonuje polecenie bez terminala i czeka na wynik (najwyżej [timeoutMs], najwyżej 256 KB wyjścia). */
    fun exec(s: Session, cmd: String, timeoutMs: Long = 30_000L): ExecResult {
        val t0 = System.currentTimeMillis()
        val c = s.openChannel("exec") as ChannelExec
        c.setCommand(cmd)
        val err = Limited(64 * 1024); c.setErrStream(err)
        c.setInputStream(null)
        // wyjście wprost z wątku sesji (strumień potokowy Javy budzi się co sekundę — przy dużym wyjściu byłoby bardzo wolno)
        val out = Limited(256 * 1024); c.setOutputStream(out)
        var timedOut = false
        try {
            c.connect(10_000)
            while (!c.isClosed) {
                if (System.currentTimeMillis() - t0 > timeoutMs) { timedOut = true; break }
                if (!s.isConnected) throw java.io.IOException("Połączenie zerwane")
                Thread.sleep(10)
            }
            return ExecResult(out.toString(), err.toString() + if (timedOut) "\n(przerwano po ${timeoutMs / 1000} s)" else "", if (timedOut) 124 else c.exitStatus, System.currentTimeMillis() - t0, out.cut)
        } finally { try { c.disconnect() } catch (_: Throwable) {} }
    }

    private class Limited(val max: Int) : OutputStream() {
        private val b = ByteArrayOutputStream(); var cut = false
        override fun write(x: Int) { if (b.size() < max) b.write(x) else cut = true }
        override fun write(a: ByteArray, off: Int, len: Int) { val n = minOf(len, max - b.size()); if (n > 0) b.write(a, off, n); if (n < len) cut = true }
        override fun toString(): String = b.toString("UTF-8")
    }

    // ---------- klucze ----------

    class NewKey(val private: ByteArray, val pub: String, val type: String)

    fun generate(type: String, comment: String): NewKey {
        val k = if (type == "rsa") KeyPair.genKeyPair(jsch(), KeyPair.RSA, 4096) else KeyPair.genKeyPair(jsch(), KeyPair.ED25519)
        val prv = ByteArrayOutputStream(); val pub = ByteArrayOutputStream()
        if (type == "rsa") k.writePrivateKey(prv) else k.writeOpenSSHv1PrivateKey(prv, null)
        k.writePublicKey(pub, comment)
        val r = NewKey(prv.toByteArray(), pub.toString("UTF-8").trim(), if (type == "rsa") "RSA 4096" else "Ed25519")
        k.dispose(); return r
    }

    /** Czyta klucz prywatny (OpenSSH, PEM, PuTTY). null hasła przy zaszyfrowanym kluczu → wyjątek „needpass”, złe → „badpass”. */
    fun import(private: ByteArray, pass: String?, comment: String): NewKey {
        val text = String(private).replace("\r\n", "\n").trim() + "\n"
        if ("PUBLIC KEY" in text || text.startsWith("ssh-")) throw IllegalArgumentException("public")
        val k = KeyPair.load(jsch(), text.toByteArray(), null)
        if (k.isEncrypted) { if (pass.isNullOrEmpty()) throw IllegalArgumentException("needpass"); if (!k.decrypt(pass)) throw IllegalArgumentException("badpass") }
        val pub = ByteArrayOutputStream(); k.writePublicKey(pub, comment)
        val type = when (k.keyType) { KeyPair.RSA -> "RSA ${k.keySize}"; KeyPair.ED25519 -> "Ed25519"; KeyPair.ED448 -> "Ed448"; KeyPair.ECDSA -> "ECDSA"; KeyPair.DSA -> "DSA"; else -> "klucz" }
        k.dispose(); return NewKey(text.toByteArray(), pub.toString("UTF-8").trim(), type)
    }

    // ---------- stan serwera ----------

    class Stats(val host: String, val os: String, val uptimeSec: Long, val load: Double, val cpus: Int, val memUsed: Long, val memTotal: Long,
                val diskUsed: Long, val diskTotal: Long, val tempC: Double, val users: Int, val updates: Int, val reboot: Boolean) {
        val memPct get() = if (memTotal > 0) (100 * memUsed / memTotal).toInt() else -1
        val diskPct get() = if (diskTotal > 0) (100 * diskUsed / diskTotal).toInt() else -1
        val loadPct get() = if (cpus > 0 && load >= 0) (100 * load / cpus).toInt() else -1
        fun uptime(): String { val d = uptimeSec / 86400; val h = uptimeSec / 3600 % 24; val m = uptimeSec / 60 % 60; return if (uptimeSec < 0) "?" else if (d > 0) "$d d $h h" else if (h > 0) "$h h $m min" else "$m min" }
    }

    const val STATS_CMD = "LC_ALL=C; echo host=\$(hostname 2>/dev/null); [ -r /etc/os-release ] && . /etc/os-release && echo \"os=\$PRETTY_NAME\"; " +
        "echo up=\$(cut -d. -f1 /proc/uptime 2>/dev/null); echo load=\$(cut -d' ' -f1 /proc/loadavg 2>/dev/null); echo cpus=\$(grep -c ^processor /proc/cpuinfo 2>/dev/null); " +
        "awk '/^MemTotal/{t=\$2}/^MemAvailable/{a=\$2}END{if(t)print \"mem=\" (t-a) \" \" t}' /proc/meminfo 2>/dev/null; " +
        "df -Pk / 2>/dev/null | awk 'NR==2{print \"disk=\" \$3 \" \" (\$3+\$4)}'; " +
        "for z in /sys/class/thermal/thermal_zone*/temp; do [ -r \"\$z\" ] && echo temp=\$(cat \"\$z\" 2>/dev/null) && break; done; echo users=\$(who 2>/dev/null | wc -l); " +
        "[ -r /var/lib/update-notifier/updates-available ] && echo upd=\$(grep -oE '^[0-9]+' /var/lib/update-notifier/updates-available | head -1); [ -e /var/run/reboot-required ] && echo reboot=1; true"

    fun parseStats(out: String): Stats {
        val m = out.lines().filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
        fun two(k: String): Pair<Long, Long> { val a = (m[k] ?: "").split(' '); return (a.getOrNull(0)?.toDoubleOrNull()?.toLong() ?: 0L) to (a.getOrNull(1)?.toDoubleOrNull()?.toLong() ?: 0L) }
        val (mu, mt) = two("mem"); val (du, dt) = two("disk")
        val temp = m["temp"]?.toDoubleOrNull()?.let { if (it > 1000) it / 1000 else it } ?: -1.0
        return Stats(m["host"] ?: "", m["os"] ?: "", m["up"]?.toLongOrNull() ?: -1L, m["load"]?.toDoubleOrNull() ?: -1.0, m["cpus"]?.toIntOrNull() ?: 0, mu, mt, du, dt, temp,
            m["users"]?.toIntOrNull() ?: 0, m["upd"]?.toIntOrNull() ?: 0, m["reboot"] == "1")
    }

    /** Czy port odpowiada: czas w ms albo −1. */
    fun reach(host: String, port: Int, timeoutMs: Int = 2500): Int = try {
        val t = System.nanoTime(); java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, port), timeoutMs) }; ((System.nanoTime() - t) / 1_000_000).toInt().coerceAtLeast(1)
    } catch (_: Throwable) { -1 }

    /** Cytowanie argumentu dla powłoki. */
    fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    const val TMUX_CMD = "if command -v tmux >/dev/null 2>&1; then exec tmux new-session -A -s pixel; else echo 'Brak tmux na serwerze - zwykla sesja.'; exec \"\${SHELL:-sh}\" -l; fi"
}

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
                if (profile.startup.isNotBlank()) send((profile.startup.trim().replace("\r\n", "\n").replace('\n', '\r') + "\r").toByteArray())
                pending?.let { q -> pending = null; Handler(Looper.getMainLooper()).postDelayed({ paste(q) }, 700) }
                val buf = ByteArray(32 * 1024)
                while (true) { val n = inp.read(buf); if (n < 0) break; term.feed(buf, 0, n); changed() }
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

/** Wszystkie otwarte sesje i pytania do użytkownika (ekran, który jest akurat na wierzchu, odpowiada). */
object SshManager {
    val sessions = java.util.concurrent.CopyOnWriteArrayList<SshSession>()

    fun open(ctx: Context, pr: SshStore.Profile): SshSession { val s = SshSession(ctx.applicationContext, pr); sessions += s; s.start(); return s }
    fun close(s: SshSession) { s.close(); sessions.remove(s) }
    /** Profil zapisany albo jednorazowy z szybkiego połączenia. */
    fun find(ctx: Context, id: String): SshStore.Profile? = SshStore.profile(ctx, id) ?: sessions.firstOrNull { it.profile.id == id }?.profile ?: SshTermActivity.temp?.takeIf { it.id == id }
    fun forProfile(id: String) = sessions.filter { it.profile.id == id && it.state != SshSession.State.CLOSED }

    /** Ekran odpowiadający na pytania (ustawiany w onResume). */
    @Volatile var ui: SshAskUi? = null

    val ask = object : SshAsk {
        override fun trust(host: String, type: String, fingerprint: String, old: String?): Boolean = wait { u, f -> u.askTrust(host, type, fingerprint, old) { f.complete(it) } } ?: false
        override fun secret(title: String, prompt: String, echo: Boolean, canSave: Boolean): SshAsk.Answer? = wait { u, f -> u.askSecret(title, prompt, echo, canSave) { f.complete(it) } }
    }

    private fun <T> wait(show: (SshAskUi, CompletableFuture<T?>) -> Unit): T? {
        // ekran może się właśnie przełączać — chwilę poczekaj
        var u = ui; var k = 0
        while (u == null && k++ < 30) { Thread.sleep(100); u = ui }
        val scr = u ?: return null
        val f = CompletableFuture<T?>()
        Handler(Looper.getMainLooper()).post { try { show(scr, f) } catch (_: Throwable) { f.complete(null) } }
        return try { f.get(3, TimeUnit.MINUTES) } catch (_: Throwable) { null }
    }

    /** Uruchamia [work] na połączeniu z profilem: używa otwartej sesji albo łączy się na chwilę. Blokuje. */
    fun <T> withSession(ctx: Context, pr: SshStore.Profile, work: (Session) -> T): T {
        sessions.firstOrNull { it.profile.id == pr.id && it.live() != null }?.live()?.let { return work(it) }
        val s = Ssh.connect(ctx.applicationContext, pr, ask)
        try { return work(s) } finally { try { s.disconnect() } catch (_: Throwable) {} }
    }
}

interface SshAskUi {
    fun askTrust(host: String, type: String, fingerprint: String, old: String?, done: (Boolean) -> Unit)
    fun askSecret(title: String, prompt: String, echo: Boolean, canSave: Boolean, done: (SshAsk.Answer?) -> Unit)
}
