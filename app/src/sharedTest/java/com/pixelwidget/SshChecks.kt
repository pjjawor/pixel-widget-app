package com.pixelwidget

import android.content.Context
import com.pixelwidget.data.ssh.Ssh
import com.pixelwidget.data.ssh.SshAsk
import com.pixelwidget.data.ssh.SshFiles
import com.pixelwidget.data.ssh.SshManager
import com.pixelwidget.data.ssh.SshSession
import com.pixelwidget.data.ssh.SshStore
import com.pixelwidget.data.ssh.Vault
import javax.crypto.KeyGenerator

/** Sprawdzenia klienta SSH na prawdziwym serwerze OpenSSH (wspólne dla testów JVM i testów na emulatorze). */
object SshChecks {
    private class Ask(var trust: Boolean = true, var answers: MutableList<String?> = mutableListOf(), var save: Boolean = false) : SshAsk {
        var trustAsked = 0; var secretAsked = 0; var lastOld: String? = null
        override fun trust(host: String, type: String, fingerprint: String, old: String?): Boolean { trustAsked++; lastOld = old; check(fingerprint.startsWith("SHA256:")); return trust }
        override fun secret(title: String, prompt: String, echo: Boolean, canSave: Boolean): SshAsk.Answer? { secretAsked++; return answers.removeFirstOrNull()?.let { SshAsk.Answer(it, save) } }
    }

    private fun waitFor(what: String, ms: Long = 15000, c: () -> Boolean) { val t = System.currentTimeMillis(); while (!c()) { check(System.currentTimeMillis() - t < ms) { "timeout: $what" }; Thread.sleep(30) } }

    /** Jak [waitFor], ale przepuszcza też kolejkę głównego wątku (testy bez telefonu mają ją zatrzymaną). */
    private fun settle(what: String, c: () -> Boolean) = waitFor(what) { idleMain(); c() }
    var idleMain: () -> Unit = {}

    fun run(ctx: Context, host: String, port: Int, user: String, pass: String, realVault: Boolean = false, log: (String) -> Unit) {
        // na telefonie/emulatorze klucz pochodzi z prawdziwego Android Keystore
        Vault.testKey = if (realVault) null else KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val base = SshStore.Profile(id = "t1", name = "Test", host = host, port = port, user = user)
        SshStore.saveProfile(ctx, base)

        // 1. nowy serwer: odmowa → brak połączenia i brak zapisu
        val no = Ask(trust = false)
        try { Ssh.connect(ctx, base, no); error("odmowa klucza nie zadziałała") } catch (t: IllegalStateException) { check(t.message == "hostrefused") { "$t" } }
        check(SshStore.hosts(ctx).isEmpty())
        // 2. zgoda, hasło wpisane ręcznie i zapisane dopiero po sukcesie
        val a = Ask(answers = mutableListOf("zle-haslo", pass), save = true)
        val s = Ssh.connect(ctx, base, a)
        check(a.trustAsked == 1 && a.secretAsked == 2) { "pytania: ${a.trustAsked}/${a.secretAsked}" }
        check(Vault.text(ctx, base.secretId) == pass) { "hasło nie zapisane" }
        check(!SshStore.p(ctx).all.toString().contains(pass)) { "hasło jawnie w ustawieniach!" }
        log("logowanie hasłem, szyfr ${s.getConfig("cipher.c2s").take(20)}…, klucz ${SshStore.hosts(ctx).first().type}")
        // 3. polecenia: wyjście, błąd, kod, duże wyjście, limit czasu, polskie znaki
        Ssh.exec(s, "echo żółw; echo zle >&2; exit 3").let { check(it.out == "żółw\n" && it.err == "zle\n" && it.code == 3) { "${it.out}|${it.err}|${it.code}" } }
        Ssh.exec(s, "head -c 3000000 /dev/zero | tr '\\0' x").let { check(it.cut && it.out.length == 256 * 1024 && it.code == 0) { "${it.out.length} ${it.code}" } }
        Ssh.exec(s, "sleep 20", 700).let { check(it.code == 124 && it.ms < 3000) }
        val st = Ssh.parseStats(Ssh.exec(s, Ssh.STATS_CMD).out)
        check(st.memTotal > 100_000 && st.diskTotal > 1000 && st.cpus > 0 && st.uptimeSec > 0) { "statystyki: ${st.memTotal} ${st.diskTotal} ${st.cpus}" }
        log("stan: ${st.host}, ${st.os}, działa ${st.uptime()}, CPU ${st.loadPct}%, RAM ${st.memPct}%, dysk ${st.diskPct}%")
        // 4. SFTP
        val f = SshFiles(s); val home = f.home()
        f.write("$home/pw_test ą.txt", "zażółć\n".toByteArray()); check(f.list(home).any { it.name == "pw_test ą.txt" && it.size == 11L && !it.dir }) { f.list(home).joinToString { it.name + it.size } }
        check(String(f.read("$home/pw_test ą.txt", 1000)) == "zażółć\n")
        f.mkdir("$home/pw_dir"); f.rename("$home/pw_test ą.txt", "$home/pw_dir/x.txt"); check(f.list("$home/pw_dir").single().name == "x.txt")
        val big = ByteArray(2_000_000) { (it * 31).toByte() }; var prog = 0L
        f.upload(big.inputStream(), "$home/pw_dir/big.bin", big.size.toLong()) { d, _ -> prog = d; true }; check(prog == big.size.toLong()) { "postęp $prog" }
        val o = java.io.ByteArrayOutputStream(); f.download("$home/pw_dir/big.bin", o, big.size.toLong()) { _, _ -> true }; check(o.toByteArray().contentEquals(big))
        f.delete("$home/pw_dir", true); check(f.list(home).none { it.name == "pw_dir" }); f.close()
        log("SFTP: zapis, odczyt, zmiana nazwy, 2 MB w obie strony, usuwanie folderu")
        // 5. klucze: wygenerowany Ed25519 i RSA — dodaj na serwerze i zaloguj
        for (type in listOf("ed25519", "rsa")) {
            val k = Ssh.generate(type, "pixel@test"); check(k.pub.startsWith("ssh-")) { k.pub }
            val key = SshStore.Key("k$type", type, k.type, k.pub, false); check(SshStore.addKey(ctx, key, k.private, null))
            Ssh.exec(s, SshFiles.installKeyCmd(k.pub)).let { check(it.ok) { it.err } }
            Ssh.exec(s, SshFiles.installKeyCmd(k.pub)); check(Ssh.exec(s, "grep -cF ${Ssh.q(k.pub)} ~/.ssh/authorized_keys").out.trim() == "1") { "klucz dodany dwa razy" }
            val ask = Ask(); val ks = Ssh.connect(ctx, base.copy(id = "t2", auth = "key", keyId = key.id), ask)
            check(ask.secretAsked == 0 && ask.trustAsked == 0); check(Ssh.exec(ks, "whoami").out.trim() == user); ks.disconnect()
            // import tego samego klucza
            val im = Ssh.import(k.private, null, "x"); check(im.pub.split(' ')[1] == k.pub.split(' ')[1]) { "import: ${im.pub}" }
            log("klucz ${k.type}: wygenerowany, zainstalowany, logowanie bez hasła, import")
        }
        // 6. klucz serwera się zmienił → ostrzeżenie z poprzednim odciskiem
        val h = SshStore.hosts(ctx).first(); SshStore.forget(ctx, h.name)
        val fake = Ssh.generate("ed25519", "x").pub.split(' ')[1]; SshStore.trust(ctx, h.name, h.type, fake)
        val ch = Ask(trust = false)
        try { Ssh.connect(ctx, base, ch); error("zmieniony klucz przepuszczony") } catch (t: IllegalStateException) { check(t.message == "hostchanged" && ch.lastOld != null) { "$t" } }
        SshStore.forget(ctx, h.name); SshStore.trust(ctx, h.name, h.type, h.key)
        // 7. pełna sesja terminala: rozmiar, vim-owe przełączanie ekranu, przekierowanie portu, zerwanie i powrót
        SshManager.ui = null
        val term = SshSession(ctx, base.copy(tunnels = "45871:localhost:$port", startup = "export PW_X=start_ok"))
        term.term.resize(100, 30); term.start()
        waitFor("terminal") { term.state == SshSession.State.READY }; settle("polecenie startowe") { "PW_X=start_ok" in term.term.screenText() }
        term.send("echo \$PW_X-\$(tput cols)x\$(tput lines)-\$TERM\r"); waitFor("rozmiar") { "start_ok-100x30-xterm-256color" in term.term.screenText() }
        term.resize(70, 20); term.send("clear; echo R\$(stty size)\r"); waitFor("resize") { "R20 70" in term.term.screenText() }
        java.net.Socket("127.0.0.1", 45871).use { check(it.getInputStream().bufferedReader().readLine().startsWith("SSH-2.0")) }
        term.send("read -s -p 'Password: ' X\r"); waitFor("pytanie o hasło") { term.askingPassword() }; term.send("tajne\r"); waitFor("po haśle") { !term.askingPassword() }
        term.live()!!.disconnect(); waitFor("wykrycie zerwania") { term.state != SshSession.State.READY }
        waitFor("ponowne połączenie", 20000) { term.state == SshSession.State.READY }
        term.send("exit\r"); waitFor("koniec") { term.state == SshSession.State.CLOSED && term.error == null }; term.close()
        log("terminal: rozmiar, zmiana rozmiaru, przekierowanie portu, wykrycie hasła, ponowne łączenie, wyjście")
        // 8. tmux: sesja przetrwa rozłączenie
        if (Ssh.exec(s, "command -v tmux").ok) {
            Ssh.exec(s, "tmux kill-session -t pixel")
            val t1 = SshSession(ctx, base.copy(tmux = true)); t1.start(); waitFor("tmux") { t1.state == SshSession.State.READY && "pixel" in t1.term.screenText() }
            t1.send("echo zostaje\$((40+2))\r"); waitFor("tmux echo") { "zostaje42" in t1.term.screenText() }; t1.close(); Thread.sleep(500)
            val t2 = SshSession(ctx, base.copy(tmux = true)); t2.start(); waitFor("tmux wznowienie") { "zostaje42" in t2.term.screenText() }; t2.close()
            Ssh.exec(s, "tmux kill-session -t pixel"); log("tmux: sesja wznowiona po rozłączeniu")
        }
        s.disconnect()
        // 9. komunikaty błędów
        for ((pr, w) in listOf(base.copy(id = "z1", port = 1) to "odrzucił", base.copy(id = "z2", host = "nie-ma-takiego.invalid") to "Nie znam")) {
            val m = try { Ssh.connect(ctx, pr, Ask()); "" } catch (t: Throwable) { Ssh.explain(t, pr) }; check(w in m) { "komunikat: $m" }
        }
        Vault.put(ctx, "pw_z3", "zle"); val z = base.copy(id = "z3")
        try { Ssh.connect(ctx, z, Ask(answers = mutableListOf("a", "b", "c", "d", "e", "f"))); error("złe hasło przeszło") } catch (t: Throwable) { check("Zły login" in Ssh.explain(t, z)) { Ssh.explain(t, z) + " / " + t } }
        check(Vault.text(ctx, "pw_z3") == "zle")
        log("błędy: zamknięty port, zła nazwa, złe hasło — czytelne komunikaty")
    }
}
